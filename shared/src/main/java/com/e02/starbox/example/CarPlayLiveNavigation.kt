package com.e02.starbox.example

import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** The map SDK and the parked test have independent lifetimes. All changes run on the route worker. */
internal class CarPlayLiveNavigation(
    private val worker: ScheduledExecutorService,
    private val open: () -> Port,
    private val report: (String) -> Unit,
    private val now: () -> Long = System::nanoTime,
) {
    data class Markers @JvmOverloads constructor(
        val status: Int, val seconds: Int, val camera: String?, val expiresAt: Long,
        val lightExpiresAt: Long = expiresAt,
        val lightDirection: Int = 8,
    ) {
        // A repeated digit ages from its last change. A visible camera ages from its last frame.
        fun currentAt(now: Long): Markers? = when {
            now >= expiresAt -> null
            status == 0 || now < lightExpiresAt -> this
            camera == null -> null
            else -> copy(status = 0, seconds = 0, lightExpiresAt = expiresAt)
        }
    }
    data class Guide @JvmOverloads constructor(val junction: Long, val turn: Int, val metres: Int, val currentRoad: String,
                     val nextRoad: String, val remaining: Int?, val lanes: List<Int> = emptyList(),
                     val markers: Markers? = null, val remainingSeconds: Int? = null) {
        fun currentAt(now: Long): Guide {
            val current = markers?.currentAt(now)
            return if (current === markers) this else copy(markers = current)
        }
    }
    enum class Focus {
        CONNECTING, INITIALIZING, UNCONFIRMED, IDLE, OWN, OTHER, CANCELLED, UNKNOWN;
        val waitingForStatus get() = this == INITIALIZING || this == UNCONFIRMED
    }
    interface Port {
        fun focus(): Focus
        fun connectionTimeout(): String = "STATUS_UNKNOWN"
        fun start()
        fun guidance(value: Guide)
        fun invalidateGuide()
        fun lanes(icons: List<Int>)
        fun end(arrived: Boolean)
        fun close()
    }
    class Unavailable(val reason: String) : Exception(reason)

    private var port: Port? = null
    private var timer: ScheduledFuture<*>? = null
    private var suppressed = false
    private var began = false
    private var deadline = 0L
    private var statusCheckAt: Long? = null
    private var bindDelay = STATUS_INTERVAL
    private var lastDistance = 0L
    private var sampledDistanceAt: Long? = null
    private var wanted: Guide? = null
    private var sent: Guide? = null
    private var status = ""
    private var pictureExpires: Long? = null
    private var turnExpires: Long? = null
    private var cleanupFailed = false
    val dashboardSession: Any? get() = port.takeUnless { suppressed }
    val visualSession: Any? get() = dashboardSession.takeIf { sent != null }

    private fun state(value: String) {
        if (status != value) {
            status = value
            report(value)
        }
    }

    // Keep the selected source while the phone completes a junction. Never replay the old turn.
    fun holdTurn(until: Long) {
        if (suppressed) return
        val previous = sent ?: return update(null, null)
        // A pull from the instrument panel can arrive before the phone completes this turn.
        if (turnExpires == null) port?.invalidateGuide()
        turnExpires = until
        pictureExpires = null
        wanted = previous.copy(lanes = emptyList(), markers = null)
        poll()
    }

    fun update(guide: Guide?, measuredAt: Long?, visualExpiry: Long? = null) {
        if (suppressed) return
        turnExpires = null
        if (guide == null || measuredAt == null || now() - measuredAt >= MAX_AGE ||
            guide.currentRoad.isBlank() && (guide.remaining ?: 0) <= 0) {
            if (timer != null) release(false)
            state(if (guide != null && measuredAt != null) "NEED_ROUTE" else "WAITING")
            return
        }
        lastDistance = measuredAt
        pictureExpires = visualExpiry
        wanted = guide
        if (timer == null) {
            timer = worker.scheduleWithFixedDelay(::poll, 500, 500, TimeUnit.MILLISECONDS)
            state("CONNECTING")
        }
        if (sent != guide) poll()
    }

    internal fun poll() {
        if (wanted == null) return
        if (now() - lastDistance >= MAX_AGE || turnExpires?.let { now() >= it } == true) {
            release(false)
            state("EXPIRED")
            return
        }
        if (pictureExpires?.let { now() >= it } == true) {
            wanted = wanted?.copy(lanes = emptyList())
            pictureExpires = null
        }
        if (statusCheckAt?.let { now() < it } == true) return
        val guide = wanted?.currentAt(now()) ?: return
        wanted = guide
        attempt {
            val sdk = port ?: open().also {
                port = it
                deadline = now() + CONNECT_TIMEOUT
                statusCheckAt = null
                state("CONNECTING")
            }
            val owner = sdk.focus()
            // A pending Android binding can deliver the first callback after the status deadline.
            // Keep that binding, without extending selection or listener timeouts.
            val pendingGateway = !began && owner == Focus.CONNECTING &&
                sdk.connectionTimeout() == "GATEWAY_UNAVAILABLE"
            if (statusCheckAt != null && !pendingGateway && !owner.waitingForStatus) {
                statusCheckAt = null
                if (owner == Focus.CONNECTING) {
                    // Registration has its own listener deadline after a late idle reply.
                    deadline = now() + CONNECT_TIMEOUT
                    state("CONNECTING")
                }
            }
            when (owner) {
                Focus.INITIALIZING, Focus.UNCONFIRMED ->
                    waitForService(if (owner == Focus.INITIALIZING) "WAITING_STATUS" else "WAITING_UNCONFIRMED")
                Focus.OTHER, Focus.CANCELLED -> {
                    suppressed = true
                    release(false, other = owner == Focus.OTHER)
                    state("YIELDED")
                }
                Focus.CONNECTING, Focus.UNKNOWN -> {
                    if (pendingGateway) waitForService("WAITING_GATEWAY")
                    else if (sent != null || now() >= deadline) {
                        throw Unavailable(if (owner == Focus.CONNECTING) sdk.connectionTimeout() else "STATUS_UNKNOWN")
                    }
                }
                Focus.IDLE -> when {
                    !began -> {
                        began = true
                        deadline = now() + SELECT_TIMEOUT
                        sdk.start()
                        state("AWAIT_SELECTION")
                    }
                    sent != null -> {
                        suppressed = true
                        release(false)
                        state("YIELDED")
                    }
                    now() >= deadline -> throw Unavailable("NOT_SELECTED")
                }
                Focus.OWN -> {
                    // The prior tunnel's one-way stop can still be reflected in the OEM status cache.
                    // Only an idle status followed by our own start can authorize this registration.
                    if (!began) {
                        if (now() >= deadline) throw Unavailable("PREVIOUS_SESSION")
                        return@attempt
                    }
                    val old = sent
                    if (old != guide) {
                        val withdraw = old != null && old.lanes.isNotEmpty() &&
                            (old.junction != guide.junction || guide.lanes.isEmpty())
                        if (withdraw) sdk.lanes(emptyList())
                        if (turnExpires == null) sdk.guidance(guide)
                        if (guide.lanes.isNotEmpty() && (withdraw || old?.lanes != guide.lanes))
                            sdk.lanes(guide.lanes)
                        sent = guide
                    }
                    if (turnExpires != null) {
                        state("WAITING_JUNCTION")
                    } else {
                        state(if (guide.lanes.isEmpty()) "SUBMITTED" else "SUBMITTED_LANES")
                        val before = old?.takeIf { it.junction == guide.junction }?.markers
                        val markers = guide.markers
                        if (markers != null && markers.status != 0 && markers.status != before?.status)
                            report("LIGHT_SUBMITTED")
                        if (markers?.camera != null && markers.camera != before?.camera)
                            report("CAMERA_SUBMITTED")
                        // Use the phone measurement timestamp. Polling alone cannot renew a sample.
                        val previous = sampledDistanceAt
                        if (previous == null || lastDistance - previous >= SAMPLE_INTERVAL) {
                            sampledDistanceAt = lastDistance
                            if (previous != null) report("DISTANCE_REFRESHED")
                        }
                    }
                }
            }
        }
    }

    private fun waitForService(event: String) {
        val time = now()
        statusCheckAt = time
        if (time >= deadline) {
            statusCheckAt = time + STATUS_INTERVAL
            state(event)
        }
    }

    fun pauseForTest() {
        suppressed = true
        release(false)
        state("WAITING")
    }

    fun stop(arrived: Boolean = false) {
        release(arrived)
        suppressed = cleanupFailed
        state("STOPPED")
    }

    private fun attempt(action: () -> Unit) {
        try {
            action()
        } catch (failure: Exception) {
            blocked(when (failure) {
                is Unavailable -> failure.reason
                is ClassNotFoundException -> "NO_SDK"
                is NoSuchMethodException -> "SDK_VERSION"
                is SecurityException -> "DENIED"
                else -> if (failure.cause is SecurityException) "DENIED" else "SDK_FAILURE"
            })
        } catch (failure: LinkageError) {
            blocked("SDK_VERSION")
        }
    }

    private fun blocked(reason: String) {
        if (reason == "GATEWAY_UNAVAILABLE" && port == null) {
            statusCheckAt = now() + bindDelay
            bindDelay = minOf(bindDelay * 2, MAX_BIND_DELAY)
            state("WAITING_GATEWAY")
            return
        }
        suppressed = true
        release(false)
        state(reason)
    }

    private fun release(arrived: Boolean, other: Boolean = false) {
        timer?.cancel(false)
        timer = null
        bindDelay = STATUS_INTERVAL
        val sdk = port
        port = null
        sampledDistanceAt = null
        statusCheckAt = null
        sent = null
        wanted = null
        turnExpires = null
        val started = began
        began = false
        if (sdk != null) {
            try {
                try {
                    if (started && !other) sdk.end(arrived)
                } finally {
                    sdk.close()
                }
            } catch (failure: Exception) {
                cleanupFailed = true
                suppressed = true
                report("RELEASE_FAILED")
            } catch (failure: LinkageError) {
                cleanupFailed = true
                suppressed = true
                report("RELEASE_FAILED")
            }
        }
    }

    companion object {
        private const val MAX_AGE = 15_000_000_000L
        private const val SAMPLE_INTERVAL = 10_000_000_000L
        private const val CONNECT_TIMEOUT = 8_000_000_000L
        private const val STATUS_INTERVAL = 3_000_000_000L
        private const val MAX_BIND_DELAY = 30_000_000_000L
        private const val SELECT_TIMEOUT = 4_000_000_000L
    }
}
