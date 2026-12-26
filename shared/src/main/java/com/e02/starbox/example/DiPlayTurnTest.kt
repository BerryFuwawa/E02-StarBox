package com.e02.starbox.example

import android.os.Bundle
import android.os.RemoteException
import com.shilapi.xcertplay.glance.CarPlayGlance
import java.util.UUID
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** A user-started physical guidance session. Run start and stop on [worker], a single thread. */
class DiPlayTurnTest(
    private val client: NavigationClient,
    private val worker: ScheduledExecutorService,
    private val nanoTime: () -> Long = System::nanoTime,
    private val report: (Bundle) -> Unit,
) {
    private val guidance = DiPlayGuidance(client)
    private data class Turn(val type: Int, val side: Int, val road: String, val metres: Int,
                            val row: DiPlayLaneState.Row?)
    internal class VisualOutput(var row: DiPlayLaneState.Row?, var observedAt: Long, val currentJunction: () -> Boolean) {
        var nativeOnly = false

        fun currentRow(now: Long): DiPlayLaneState.Row? =
            row?.takeIf { now - observedAt < VISUAL_LANE_AGE_NANOS && currentJunction() }
    }
    private class Output(val id: String, val receipts: Receipts, val distanceExpired: (() -> Boolean)?)
    private class Receipts(val projection: String?) : NavigationClient.Listener {
        val attempt = projection?.let { UUID.randomUUID().toString().replace("-", "") }

        fun note(event: String) = E02PlayDiagnostics.note(event, projection, attempt)

        private val reported = mutableSetOf<String>()
        private var lanesVisible = false
        private var laneRevision = -1L

        @Synchronized override fun result(result: Bundle) {
            val code = result.getString("code", "")
            if (projection != null && isOutputReceipt(code) && reported.add(code)) {
                note(code)
            }
            val laneCount = result.getInt("confirmedLaneCount", -1)
            val revision = result.getLong("revision", -1)
            if (laneCount < 0 || revision <= laneRevision) return
            laneRevision = revision
            val visible = laneCount > 0
            if (visible != lanesVisible) {
                lanesVisible = visible
                note(if (visible) "LANE_ROW_DISPLAYED" else "LANE_ROW_CLEARED")
            }
        }
    }

    private var frameSource: DiPlayLaneState? = null
    private var visualOutput: VisualOutput? = null
    private val activeLanes: DiPlayLaneState?
        get() = frameSource?.takeIf { client.hasLaneSession() }
    private var readTurn: () -> CarPlayGlance.Snapshot = CarPlayGlance::snapshot
    private var last: Turn? = null
    private var continuous = false
    private var pendingDashboard: (() -> Unit)? = null
    private var lastSubmissionNanos = 0L
    private var timer: ScheduledFuture<*>? = null
    @Volatile private var session: Output? = null
    private var lastOutput: Output? = null

    fun start(lanes: DiPlayLaneState? = null, source: () -> CarPlayGlance.Snapshot = CarPlayGlance::snapshot) =
        startSession(lanes, lanes != null, Receipts(null), finiteTest = true, source = source)

    internal fun recordVisualRejection(trace: String?, event: String) {
        val receipts = Receipts(trace)
        receipts.note("VISUAL_LANE_TEST_REQUESTED")
        receipts.note(event)
    }

    internal fun startPhone(input: DiPlayLaneState, includeLanes: Boolean, trace: String?,
                            finiteTest: Boolean = true, source: () -> CarPlayGlance.Snapshot,
                            distanceExpired: () -> Boolean, visual: VisualOutput? = null,
                            onMissingLanes: (() -> Unit)? = null): Boolean {
        val previous = session
        val receipts = Receipts(trace)
        input.sourceDiagnostic()?.let(receipts::note)
        val request = when {
            visual != null && finiteTest -> "VISUAL_LANE_TEST_REQUESTED"
            finiteTest && includeLanes -> "LANE_TEST_REQUESTED"
            finiteTest -> "TURN_TEST_REQUESTED"
            includeLanes -> "LANE_OUTPUT_REQUESTED"
            else -> "TURN_OUTPUT_REQUESTED"
        }
        receipts.note(request)
        startSession(input, includeLanes, receipts, finiteTest, source, distanceExpired, visual, onMissingLanes)
        return session != null && session !== previous
    }

    private fun startSession(input: DiPlayLaneState?, includeLanes: Boolean, receipts: Receipts,
                             finiteTest: Boolean, source: () -> CarPlayGlance.Snapshot,
                             distanceExpired: (() -> Boolean)? = null, visual: VisualOutput? = null,
                             onMissingLanes: (() -> Unit)? = null) = withService(receipts) {
        if (session != null || client.currentSessionId().isNotEmpty()) {
            // The service may have finished before the receiver's next refresh.
            val previous = client.check()
            val code = when {
                previous.getString("code") == "DISCONNECTED" -> "DISCONNECTED"
                client.currentSessionId().isEmpty() -> null
                previous.getString("phase") == "RESTORING" -> "ENDING"
                previous.getString("phase") == "RECOVERY_REQUIRED" -> "RECOVERY_REQUIRED"
                else -> "BUSY"
            }
            if (code != null) {
                reportProjectionResult(NavigationClient.error(code), receipts)
                return@withService
            }
            detach()
        }
        val initial = source()
        val maneuver = initial.maneuverType
        if (!initial.connected || maneuver == null) {
            reportProjectionResult(NavigationClient.error("NO_CURRENT_TURN"), receipts)
            return@withService
        }
        if (DiPlayGuidance.turn(maneuver, initial.drivingSide) == null) {
            reportProjectionResult(NavigationClient.error("UNSUPPORTED_MANEUVER"), receipts)
            return@withService
        }
        if (finiteTest && includeLanes && visual == null && input?.hasCurrentRow() != true) {
            val code = if (input?.hasUnsupportedCurrentRow() == true) "UNSUPPORTED_LANES"
                       else "NO_CURRENT_LANES"
            reportProjectionResult(NavigationClient.error(code), receipts)
            onMissingLanes?.invoke()
            return@withService
        }
        val reply = client.beginObservedPhysicalSession(includeLanes, finiteTest, receipts)
        val id = reply.getString("sessionId", "")
        if (reply.getBoolean("terminal", false) || id.isEmpty()) {
            reportProjectionResult(reply, receipts)
            return@withService
        }
        val ticket = Output(id, receipts, distanceExpired)
        session = ticket
        lastOutput = ticket
        continuous = !finiteTest
        pendingDashboard = onMissingLanes.takeIf { continuous && includeLanes && visual == null }
        frameSource = input
        visualOutput = visual
        readTurn = source
        timer = worker.scheduleWithFixedDelay({
            if (session === ticket) {
                val visual = visualOutput
                val clearVisual = continuous && last?.row != null &&
                    visual != null && !visual.nativeOnly && visual.currentRow(nanoTime()) == null
                refresh(allowUpdate = clearVisual || !continuous && (activeLanes == null || visual != null),
                    omitLanes = clearVisual)
            }
        }, 1, 1, TimeUnit.SECONDS)
        refresh()
    }

    private fun reportProjectionResult(reply: Bundle, receipts: Receipts?) {
        val code = reply.getString("code", "")
        // The session observer already owns the receipts that it receives with a session ID.
        val observed = reply.getString("sessionId", "").isNotEmpty() && isOutputReceipt(code)
        if (receipts?.projection == null || observed || code.isEmpty()) {
            report(reply)
            return
        }
        receipts.note(code)
        report(Bundle(reply).apply { putBoolean(DIAGNOSTIC_RECORDED, true) })
    }

    /** May be called from the receiver thread, alongside its existing widget listener. */
    fun onSnapshotChanged(snapshot: CarPlayGlance.Snapshot) {
        val ticket = session ?: return
        worker.execute {
            if (session !== ticket) return@execute
            if (frameSource == null) {
                if (!snapshot.connected || snapshot.maneuverType == null) stop() else refresh()
            }
        }
    }

    /** Refresh after both turn and lane state have consumed the same input frame. */
    fun onGuidanceChanged(lanes: DiPlayLaneState, snapshot: CarPlayGlance.Snapshot,
                          holdingPreviousTurn: Boolean, freshInstruction: Boolean = false,
                          heldLanesObsolete: Boolean = false, awaitingLinkDistance: Boolean = false) {
        if (session != null && frameSource === lanes) {
            // A replacement link may describe a new junction before it supplies that junction's distance.
            val clearHeldLanes = heldLanesObsolete && activeLanes != null
            if (awaitingLinkDistance && snapshot.maneuverType != null && !clearHeldLanes) return
            if (!continuous && visualOutput != null) {
                refresh()
                return
            }
            // Once the next junction is selected, withdraw the old lanes while its distance is pending.
            refresh(snapshot, allowUpdate = clearHeldLanes || !holdingPreviousTurn || activeLanes?.hasCurrentRow() != true,
                freshInstruction = freshInstruction && !holdingPreviousTurn, omitLanes = clearHeldLanes)
        }
    }

    internal fun attachVisual(lanes: DiPlayLaneState, output: VisualOutput): Boolean {
        if (!continuous || activeLanes !== lanes || session == null) return false
        visualOutput = output
        refresh()
        return visualOutput === output && !output.nativeOnly
    }

    internal fun laneSession(lanes: DiPlayLaneState): Any? =
        session?.takeIf { continuous && activeLanes === lanes && last != null }

    internal fun updateVisual(output: VisualOutput, row: DiPlayLaneState.Row?): Boolean {
        if (visualOutput !== output || output.nativeOnly || session == null) return false
        output.row = row
        output.observedAt = nanoTime()
        refresh()
        return visualOutput === output && !output.nativeOnly
    }

    internal fun onRouteEnded(lanes: DiPlayLaneState) {
        if (frameSource === lanes) stop(reason = NavigationClient.EndReason.CARPLAY_ROUTE_ENDED)
    }

    private fun refresh(snapshot: CarPlayGlance.Snapshot = readTurn(),
                        allowUpdate: Boolean = true, freshInstruction: Boolean = false,
                        omitLanes: Boolean = false) = withService {
        val type = snapshot.maneuverType
        if (!snapshot.connected || type == null) {
            val output = session
            if (output?.distanceExpired?.invoke() == true) {
                output.receipts.note("GUIDANCE_DISTANCE_EXPIRED")
            }
            stop()
            return@withService
        }
        val lanes = activeLanes
        val nativeRow = if (omitLanes) null else lanes?.current()
        val visual = visualOutput
        if (visual != null && !visual.nativeOnly && nativeRow != null) {
            // Keep the session and its original deadline. Later screen captures no longer own the row.
            visual.nativeOnly = true
            visual.row = null
            session?.receipts?.note("NATIVE_LANES_TAKEOVER")
        }
        val row = if (visual == null || visual.nativeOnly) nativeRow
                  else if (omitLanes) null else visual.currentRow(nanoTime())
        val turn = Turn(type, snapshot.drivingSide, snapshot.road, snapshot.distanceMeters, row)
        val changed = allowUpdate && turn != last
        val renew = continuous && freshInstruction && nanoTime() - lastSubmissionNanos >= RENEW_AFTER_NANOS
        val reply = if (changed || renew) {
            if (omitLanes || visual != null && !visual.nativeOnly) {
                guidance.updateRow(true, type, turn.side, turn.road, turn.metres, row, true)
            } else {
                guidance.update(true, type, turn.side, turn.road, turn.metres, lanes, continuous || last != null)
            }
        } else {
            client.check()
        }
        val code = reply.getString("code", "")
        val stopping = reply.getBoolean("terminal", false) || reply.getString("sourceReason") != null
            || reply.getString("phase", "") in setOf("RESTORING", "RECOVERY_REQUIRED")
            || code == "DISCONNECTED" || code == "NO_SESSION"
        if (stopping) {
            detach()
        } else {
            if ((changed || renew) && code in setOf("QUEUED", "DISPLAY_CONFIRMED")) {
                last = turn
                lastSubmissionNanos = nanoTime()
                if (row == null && !omitLanes && lanes != null && !lanes.hasCurrentRow() && visual == null) {
                    val start = pendingDashboard
                    pendingDashboard = null
                    start?.invoke()
                }
            }
        }
        if (stopping || changed) report(reply)
    }

    fun stop(manual: Boolean = false, reason: NavigationClient.EndReason = NavigationClient.EndReason.STOPPED) {
        val output = session ?: return
        if (manual) output.receipts.note("STOP_REQUESTED")
        detach()
        withService(output.receipts) {
            val reply = try {
                client.end(reason)
            } catch (missingReply: RemoteException) {
                // An asynchronous terminal result can arrive even when the method reply is lost.
                when (client.currentSessionId()) {
                    output.id -> client.end(reason)
                    "" -> client.check()
                    else -> throw missingReply
                }
            }
            reportProjectionResult(reply, output.receipts)
        }
    }

    internal fun closeReceiver() {
        worker.execute {
            stop()
            closeAfterRestore(remainingChecks = 5)
        }
    }

    private fun closeAfterRestore(remainingChecks: Int) {
        val pendingId = client.currentSessionId()
        if (pendingId.isNotEmpty()) {
            val receipts = lastOutput?.takeIf { it.id == pendingId }?.receipts
            val reply = try {
                client.check()
            } catch (_: RemoteException) {
                NavigationClient.error("DISCONNECTED")
            }
            val phase = reply.getString("phase", "")
            if ((phase == "RESTORING" || reply.getString("code") == "DISCONNECTED") && remainingChecks > 0) {
                worker.schedule({ closeAfterRestore(remainingChecks - 1) }, 1, TimeUnit.SECONDS)
                return
            }
            if (reply.getBoolean("terminal", false) || phase == "RECOVERY_REQUIRED") {
                reportProjectionResult(reply, receipts)
            } else {
                reportProjectionResult(NavigationClient.error("RECOVERY_UNCONFIRMED"), receipts)
            }
        }
        client.close()
        worker.shutdown()
    }

    private fun detach() {
        session?.receipts?.let { E02PlayDiagnostics.detached(it.projection, it.attempt) }
        session = null
        pendingDashboard = null
        frameSource = null
        visualOutput = null
        readTurn = CarPlayGlance::snapshot
        timer?.cancel(false)
        timer = null
        last = null
        continuous = false
    }

    private inline fun withService(receipts: Receipts? = session?.receipts, action: () -> Unit) {
        try {
            action()
        } catch (failure: RemoteException) {
            detach()
            reportProjectionResult(NavigationClient.error("DISCONNECTED"), receipts)
        }
    }

    companion object {
        internal const val DIAGNOSTIC_RECORDED = "carPlayDiagnosticRecorded"
        private val RENEW_AFTER_NANOS = TimeUnit.SECONDS.toNanos(5)
        private val VISUAL_LANE_AGE_NANOS = TimeUnit.MILLISECONDS.toNanos(2500)
        private val OUTPUT_RECEIPTS = setOf("DISPLAY_CONFIRMED", "RESTORED", "FAILED", "CANCELLED",
                                           "RECOVERY_REQUIRED", "RECOVERY_UNCONFIRMED")

        internal fun isOutputReceipt(code: String): Boolean = code in OUTPUT_RECEIPTS
    }
}
