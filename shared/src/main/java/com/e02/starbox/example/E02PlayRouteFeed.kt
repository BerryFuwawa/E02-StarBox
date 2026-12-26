package com.e02.starbox.example

import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import java.util.UUID

/** Keeps the active navigation link until its replacement owns the picture and is ready. */
class E02PlayRouteFeed(private val input: DiPlayNavigationInput) {
    private var current: Link? = null
    private var pending: Link? = null
    private var activeProjection: Projection? = null

    internal class Projection(val owner: Any) {
        val trace = UUID.randomUUID().toString().replace("-", "")
    }

    @Synchronized
    fun projectionStarted(projection: Any) {
        val previous = activeProjection
        if (previous?.owner === projection) return
        if (previous != null) projectionEnded(previous.owner, "REPLACED")
        val active = pending?.projection?.takeIf { it.owner === projection } ?: Projection(projection)
        activeProjection = active
        input.recordLifecycle("PROJECTION_ACTIVE", active.trace)
        promoteReadyLink()
    }

    @Synchronized
    fun projectionEnded(projection: Any, cause: String? = null) {
        current?.takeIf { it.projection.owner === projection }?.close()
        pending?.takeIf { it.projection.owner === projection }?.close()
        val active = activeProjection
        if (active != null && active.owner === projection) {
            activeProjection = null
            if (cause != null) input.recordLifecycle("PROJECTION_END_$cause", active.trace)
            input.recordLifecycle("PROJECTION_ENDED", active.trace)
        }
    }

    @Synchronized
    fun openLink(projection: Any): Link {
        val owner = activeProjection?.takeIf { it.owner === projection }
            ?: pending?.projection?.takeIf { it.owner === projection }
            ?: Projection(projection)
        pending?.close()
        input.recordLifecycle("TUNNEL_OPENED", owner.trace)
        // DiPlay reports readiness before forwarding route frames on a replacement link.
        val phone = if (current?.projection === owner) null else openPhone(owner)
        return Link(owner, phone).also { pending = it }
    }

    private fun openPhone(owner: Projection) =
        input.openPhone(NAVIGATION_DISPLAY_COMPONENT, owner.trace, activate = false)

    private fun promoteReadyLink() {
        val replacement = pending?.takeIf { it.ready && it.projection === activeProjection } ?: return
        val previous = current
        if (previous != null && previous.projection === replacement.projection) {
            replacement.phone = previous.phone
            // Keep the running output, but a new request needs a distance from this link.
            replacement.phone?.awaitDistanceAfterHandoff()
            input.recordLifecycle("TUNNEL_REPLACED", previous.projection.trace)
        } else {
            previous?.close()
        }
        val phone = replacement.phone ?: openPhone(replacement.projection).also { replacement.phone = it }
        pending = null
        current = replacement
        phone.activate()
    }

    @Synchronized
    internal fun outputReadiness(done: (DiPlayNavigationInput.OutputReadiness) -> Unit) {
        val phone = current?.phone
        if (phone == null) done(DiPlayNavigationInput.OutputReadiness.NO_LINK)
        else phone.outputReadiness(done)
    }

    @Synchronized
    fun startOutput(includeLanes: Boolean, finiteTest: Boolean = true,
                    onMissingLanes: (() -> Unit)? = null): Boolean {
        val phone = current?.phone ?: return false
        phone.startOutput(includeLanes, finiteTest, onMissingLanes)
        return true
    }

    fun startTurnTest() = startOutput(includeLanes = false)

    fun startLaneTest() = startOutput(includeLanes = true)

    @Synchronized
    fun captureVisualAnchor(projection: Any, previous: DiPlayNavigationInput.VisualAnchor? = null,
                            done: (DiPlayNavigationInput.VisualAnchor?) -> Unit) {
        val phone = current?.takeIf { it.projection.owner === projection }?.phone
        if (phone == null) done(null) else phone.captureVisualAnchor(previous, done)
    }

    @Synchronized
    fun scanAnchor(projection: Any, ticket: Any?, done: (Any?, DiPlayNavigationInput.VisualAnchor?) -> Unit) {
        val phone = current?.takeIf { it.projection.owner === projection }?.phone
        if (phone == null) done(null, null) else phone.scanAnchor(ticket, false, done)
    }

    @Synchronized
    fun dailyAnchor(projection: Any, done: (Any?, DiPlayNavigationInput.VisualAnchor?) -> Unit) {
        val phone = current?.takeIf { it.projection.owner === projection }?.phone
        if (phone == null) done(null, null) else phone.scanAnchor(null, true, done)
    }

    @Synchronized
    @JvmOverloads
    fun dailyVisual(projection: Any, anchor: DiPlayNavigationInput.VisualAnchor,
                    turn: String?, actions: IntArray?, recommendations: IntArray?,
                    status: Int = 0, seconds: Int = 0, camera: String? = null,
                    frame: DiPlayNavigationInput.DashboardFrame? = null, lightDirection: Int = 8) {
        val phone = current?.takeIf { it.projection.owner === projection }?.phone ?: return
        val row = if (actions != null && recommendations != null) DiPlayLaneState.Row(actions, recommendations) else null
        phone.dailyVisual(anchor, turn, row, status, seconds, camera, frame, lightDirection)
    }

    @Synchronized
    fun startVisual(projection: Any, anchor: DiPlayNavigationInput.VisualAnchor,
                    turn: String, actions: IntArray, recommendations: IntArray,
                    finiteTest: Boolean = true, accepted: (Boolean) -> Unit) {
        val phone = current?.takeIf { it.projection.owner === projection }?.phone
        if (phone == null) accepted(false)
        else phone.startVisual(anchor, turn, DiPlayLaneState.Row(actions, recommendations), finiteTest, accepted)
    }

    @Synchronized
    fun updateVisual(projection: Any, anchor: DiPlayNavigationInput.VisualAnchor,
                     turn: String?, actions: IntArray?, recommendations: IntArray?, accepted: (Boolean) -> Unit) {
        val phone = current?.takeIf { it.projection.owner === projection }?.phone
        val row = if (actions != null && recommendations != null) DiPlayLaneState.Row(actions, recommendations) else null
        if (phone == null) accepted(false) else phone.updateVisual(anchor, turn, row, accepted)
    }

    @Synchronized
    fun stopTest() {
        current?.phone?.stopTest()
    }

    @Synchronized
    fun close() {
        activeProjection?.let { projectionEnded(it.owner, "LOCAL") }
        pending?.close()
    }

    enum class TunnelEnd(val event: String) {
        CLEANUP("TUNNEL_CLOSED"),
        TIMEOUT("TUNNEL_TIMEOUT"),
        CHANNEL_ENDED("TUNNEL_CHANNEL_ENDED"),
        WORKER_ERROR("TUNNEL_WORKER_ERROR"),
    }

    inner class Link internal constructor(
        internal val projection: Projection,
        internal var phone: DiPlayNavigationInput.Phone?,
    ) : AutoCloseable {
        internal var ready = false
            private set

        fun onFrame(frame: Iap2Frame) = synchronized(this@E02PlayRouteFeed) {
            if (current === this || pending === this) phone?.onFrame(frame)
        }

        fun onReady() = synchronized(this@E02PlayRouteFeed) {
            if (pending !== this || ready) return@synchronized
            ready = true
            input.recordLifecycle("TUNNEL_READY", projection.trace)
            promoteReadyLink()
        }

        override fun close() = end(TunnelEnd.CLEANUP)

        fun end(cause: TunnelEnd) = synchronized(this@E02PlayRouteFeed) {
            if (current !== this && pending !== this) return@synchronized
            if (current === this) current = null
            if (pending === this) pending = null
            input.recordLifecycle(cause.event, projection.trace)
            phone?.close()
        }
    }

    private companion object {
        const val NAVIGATION_DISPLAY_COMPONENT = 42
    }
}
