package com.e02.starbox.example

import com.shilapi.xcertplay.glance.CarPlayGlance
import com.shilapi.xcertplay.hud.BydHudRouteState
import com.shilapi.xcertplay.iap2.body.Iap2BodyReader
import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import com.shilapi.xcertplay.iap2.wire.Iap2ProtocolException
import java.util.concurrent.ScheduledExecutorService

object E02PlayDiagnostics {
    @JvmStatic fun recordSetup(localAuthentication: Boolean, loaded: Boolean) {
        note(when {
            !loaded -> "SETUP_AUTH_UNAVAILABLE"
            localAuthentication -> "SETUP_LOCAL_READY"
            else -> "SETUP_EXTERNAL_PENDING"
        })
    }

    @JvmStatic fun recordUsbAccessoryCheck(event: String) = note(event)

    @JvmStatic fun recordWheel(event: String) = note(event)

    @JvmStatic fun recordAppearance(night: Boolean, outcome: String) =
        note("CARPLAY_APPEARANCE_${if (night) "DARK" else "LIGHT"}_$outcome")

    @JvmStatic fun recordNavigationAudioRoute(event: String) = note(event)

    @JvmStatic fun recordLocalSetupFailure(missing: Boolean) =
        note(if (missing) "SETUP_LOCAL_MISSING" else "SETUP_LOCAL_LOAD_FAILED")

    enum class LocalPairingIssue { FOLDER_REQUIRED, STORAGE_UNAVAILABLE, FILES_MISSING, IMPORT_FAILED }

    @JvmStatic fun recordLocalPairingIssue(issue: LocalPairingIssue) = note("PAIRING_${issue.name}")

    private var projection: String? = null
    private var attempt: String? = null
    private var output: String? = null
    private var stopped = false
    private var guidance: String? = null
    private var expiresAt = 0L
    private var daily: String? = null

    @Synchronized internal fun dailyState(event: String) {
        if (daily == "待确认清除" && event != "CONNECTING") return
        daily = when (event) {
            "STATUS_UNREPORTED", "IDLE_CONFIRMED", "REGISTERED", "DISTANCE_REFRESHED",
            "LIGHT_SUBMITTED", "CAMERA_SUBMITTED" -> daily
            "WAITING_JUNCTION" -> "等待路口信息"
            "CONNECTING" -> "连接地图服务"
            "WAITING_GATEWAY" -> "等待车机地图服务连接"
            "WAITING_STATUS" -> "等待车机确认导航状态"
            "WAITING_UNCONFIRMED" -> "等待原厂确认导航状态"
            "AWAIT_SELECTION" -> "等待原厂选中"
            "SUBMITTED" -> "已提交转向"
            "SUBMITTED_LANES" -> "已提交转向和车道"
            "NO_SDK" -> "缺少地图 SDK"
            "GATEWAY_UNAVAILABLE" -> "原厂地图服务未连接"
            "NO_LISTENER" -> "原厂导航监听未就绪"
            "SDK_VERSION" -> "地图 SDK 不兼容"
            "REGISTER_REJECTED" -> "地图来源未获确认"
            "STATUS_REJECTED", "STATUS_UNKNOWN" -> "无法确认导航来源"
            "DENIED" -> "地图接口未授权"
            "NEED_ROUTE" -> "等待道路或全程距离"
            "YIELDED" -> "已让出导航"
            "NOT_SELECTED" -> "原厂未选中星匣"
            "PREVIOUS_SESSION" -> "上次导航尚未结束"
            "RELEASE_FAILED" -> "待确认清除"
            "WAITING", "EXPIRED", "STOPPED" -> null
            else -> "地图接口异常"
        }
        note("MAP_" + event, projection)
    }

    @JvmStatic @Synchronized fun navigationStatus(): String {
        if (output == "待确认清除") return "待确认清除"
        if (output == null) daily?.let { return it }
        if (guidance == null || System.nanoTime() >= expiresAt) return "等待导航信息"
        return output ?: guidance!!
    }

    @Synchronized internal fun guidance(trace: String?, ready: Boolean, lanes: Boolean, remaining: Long) {
        if (trace == null || trace != projection) return
        guidance = when {
            !ready -> null
            lanes -> "已收转向和车道"
            else -> "已收转向"
        }
        expiresAt = System.nanoTime() + remaining
    }

    @Synchronized internal fun detached(trace: String?, token: String?) {
        if (token == null || token != attempt || projection != trace) return
        stopped = true
        if (output != "待确认清除") output = null
    }

    @Synchronized private fun receipt(event: String, trace: String, token: String?) {
        if (event == "PROJECTION_ACTIVE" || event == "PROJECTION_ENDED" && trace == projection) {
            projection = trace.takeIf { event == "PROJECTION_ACTIVE" }
            daily = null
            guidance = null
            output = null
            attempt = null
        }
        if (projection != trace) return
        if (event == "ROUTE_SOURCE_CHANGED" || event == "ROUTE_ENDED") {
            guidance = null
            output = null
        }
        if (token == null) return
        if (event.endsWith("_REQUESTED") && event != "STOP_REQUESTED" && output != "驻车投送中") {
            attempt = token
            stopped = false
            output = null
        } else if (token == attempt) {
            when (event) {
                "DISPLAY_CONFIRMED" -> if (!stopped) output = "驻车投送中"
                "RECOVERY_REQUIRED", "RECOVERY_UNCONFIRMED" -> output = "待确认清除"
                "STOP_REQUESTED", "GUIDANCE_DISTANCE_EXPIRED" -> output = null
                "RESTORED", "FAILED", "CANCELLED", "DISCONNECTED" -> {
                    output = null
                    attempt = null
                }
            }
        }
    }

    internal fun note(event: String, trace: String? = null, outputAttempt: String? = null) {
        if (trace != null) receipt(event, trace, outputAttempt)
    }
}

/** Shares the turn test's single worker. Each phone connection owns its own lane descriptions. */
class DiPlayNavigationInput(
    private val test: DiPlayTurnTest,
    private val worker: ScheduledExecutorService,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private data class HeldTurn(
        val snapshot: CarPlayGlance.Snapshot,
        val since: Long,
        val maneuverIndex: Int?,
        val laneGroup: Int,
        var lanesObsolete: Boolean = false,
    )
    private enum class RouteUpdate { INVALID, DETAILS, GUIDANCE, ENDED }
    internal enum class OutputReadiness {
        NO_LINK, WAITING_FOR_INSTRUCTION, WAITING_FOR_MANEUVER, UNSUPPORTED_TURN, TURN_READY, LANES_READY,
    }
    enum class DashboardFrame { CAPTURE_FAILED, OTHER_LAYOUT, AMAP_SPLIT, AMAP_FITTED, AMAP_FULL }

    class VisualAnchor internal constructor(
        internal val phone: Phone, val snapshot: CarPlayGlance.Snapshot, internal val epoch: Long,
        internal val capturedAt: Long,
        internal val session: Any? = null,
        val sampleOnly: Boolean = false,
    ) {
        // Distance changes within a single maneuver. A new slot, road or direction needs a fresh pair.
        fun follows(previous: VisualAnchor): Boolean =
            !sampleOnly && !previous.sampleOnly && phone === previous.phone && session === previous.session &&
                epoch == previous.epoch && capturedAt > previous.capturedAt &&
                capturedAt - previous.capturedAt < MARKER_AGE &&
                snapshot.road == previous.snapshot.road && snapshot.maneuverType == previous.snapshot.maneuverType &&
                snapshot.drivingSide == previous.snapshot.drivingSide &&
                snapshot.distanceMeters in 1..previous.snapshot.distanceMeters
    }

    private var current: Phone? = null
    internal var live: CarPlayLiveNavigation? = null

    internal fun recordLifecycle(event: String, trace: String) = worker.execute {
        E02PlayDiagnostics.note(event, trace)
    }

    fun openPhone(displayComponent: Int, trace: String? = null, activate: Boolean = true): Phone {
        val phone = Phone(displayComponent, trace)
        if (activate) phone.activate()
        return phone
    }

    inner class Phone internal constructor(displayComponent: Int, private val trace: String?) {
        private val lanes = DiPlayLaneState(displayComponent)
        private val route = BydHudRouteState(nanoTime)
        private var maneuverIndex: Int? = null
        private var distanceMetres: Int? = null
        private var guidanceUpdatedAt: Long? = null
        private var currentRoad = ""
        private var awaitingDistanceAfterHandoff = false
        private var heldTurn: HeldTurn? = null
        private var visualEpoch = 0L
        private var withdrawnAt: Long? = null
        private var picture: Pair<VisualAnchor, DiPlayLaneState.Row>? = null
        private var lastFullMap = false
        private var lastMarkers: Pair<VisualAnchor, CarPlayLiveNavigation.Markers>? = null
        private var confirmedMarkers: CarPlayLiveNavigation.Markers? = null
        private var lastChange = 0L
        private var visualTrial: Pair<VisualAnchor, DiPlayTurnTest.VisualOutput>? = null
        private val observedEvents = mutableSetOf<String>()
        private var closed = false

        internal fun activate() = worker.execute {
            if (closed || current === this) return@execute
            if (current != null) {
                live?.stop()
                test.stop()
            }
            current = this
            publishRoute()
        }

        internal fun awaitDistanceAfterHandoff() = worker.execute {
            if (!closed) {
                if (!awaitingDistanceAfterHandoff) {
                    if (heldTurn == null) {
                        heldTurn = completeTurn()?.let { HeldTurn(it, nanoTime(), maneuverIndex, lanes.currentGroup()) }
                    }
                    distanceMetres = null
                    lanes.clearRows()
                }
                awaitingDistanceAfterHandoff = true
                if (current === this) live?.update(null, null)
                visualEpoch++
            }
        }

        internal fun captureVisualAnchor(previous: VisualAnchor?, done: (VisualAnchor?) -> Unit) = worker.execute {
            val snapshot = when {
                current !== this || lanes.hasCurrentRow() || withdrawnAt == visualEpoch -> null
                previous == null -> currentJunction()
                else -> liveVisualInstruction(previous)
            }
            done(snapshot?.let { VisualAnchor(this, it, visualEpoch, nanoTime()) })
        }

        internal fun scanAnchor(ticket: Any?, daily: Boolean, done: (Any?, VisualAnchor?) -> Unit) = worker.execute {
            val active = if (daily) live?.dashboardSession else test.laneSession(lanes)
            if (current !== this || active == null || ticket != null && active !== ticket) {
                done(null, null)
                return@execute
            }
            val snapshot = currentJunction()?.takeIf {
                it.distanceMeters > 0 && if (daily) {
                    it.maneuverType?.let { type -> dailyTurn(type, it.drivingSide) } != null
                } else {
                    !lanes.hasCurrentRow() && withdrawnAt != visualEpoch &&
                        it.maneuverType?.let { type -> DiPlayGuidance.turn(type, it.drivingSide) } != null
                }
            }
            val sampleOnly = daily && live?.visualSession == null
            done(active, snapshot?.let { VisualAnchor(this, it, visualEpoch, nanoTime(), active, sampleOnly) })
        }

        @JvmOverloads
        internal fun dailyVisual(anchor: VisualAnchor, direction: String?, row: DiPlayLaneState.Row?,
                                 status: Int, seconds: Int, camera: String?, frame: DashboardFrame? = null,
                                 lightDirection: Int = 8) = worker.execute {
            if (anchor.sampleOnly || anchor.session == null || live?.visualSession !== anchor.session ||
                current !== this || anchor.phone !== this || anchor.epoch != visualEpoch) return@execute
            val turn = currentJunction() ?: return@execute
            val type = turn.maneuverType ?: return@execute
            val icon = dailyTurn(type, turn.drivingSide) ?: return@execute
            if (turn.road != anchor.snapshot.road || icon !=
                anchor.snapshot.maneuverType?.let { dailyTurn(it, anchor.snapshot.drivingSide) }) return@execute
            if (turn.distanceMeters !in 1..anchor.snapshot.distanceMeters ||
                nanoTime() - anchor.capturedAt >= PICTURE_AGE) return@execute
            val match = when (icon) {
                104 -> "slight_left"
                105 -> "slight_right"
                115 -> "arrive"
                111, 112, 117, 118, in 121..140 -> "roundabout"
                else -> DiPlayGuidance.turn(type, turn.drivingSide)
            }
            // Record only the first occurrence of each stage on this route. A read alone
            // does not mean a confirmed pair was accepted or submitted to the OEM.
            if (frame != null) {
                observe("DASHBOARD_" + frame.name)
                if (direction != null) observe("DASHBOARD_LANES_READ")
                if (row != null && direction != match) observe("DASHBOARD_TURN_MISMATCH")
                if (status != 0) observe("DASHBOARD_LIGHT_READ")
                if (camera != null) observe("DASHBOARD_CAMERA_READ")
            }
            confirmMarkers(anchor, status, seconds, camera, lightDirection, frame == DashboardFrame.AMAP_FULL)
            picture = if (!lanes.hasCurrentRow() && !lanes.hasUnsupportedCurrentRow() && withdrawnAt != visualEpoch &&
                row != null && match != null && match == direction) anchor to row else null
            publishRoute()
        }

        // Consecutive rendered frames only. Never count down locally or recycle the phone turn as a light arrow.
        private fun confirmMarkers(anchor: VisualAnchor, status: Int, seconds: Int, camera: String?,
                                   lightDirection: Int, fullMap: Boolean) {
            val at = anchor.capturedAt
            val old = lastMarkers?.takeIf { lastFullMap == fullMap && anchor.follows(it.first) }?.second
            lastFullMap = fullMap
            val sample = CarPlayLiveNavigation.Markers(status, seconds, camera, at + MARKER_AGE, lightDirection = lightDirection)
            if (old == null || status != old.status || lightDirection != old.lightDirection || seconds != old.seconds) lastChange = at
            lastMarkers = anchor to sample
            val light = old != null && status == old.status && (status == 2 || status == 5) &&
                lightDirection == old.lightDirection && (lightDirection == 8 || lightDirection == 1 || lightDirection == 2) &&
                seconds in 1..199 && old.seconds - seconds in 0..2 && at - lastChange < MARKER_AGE
            val visible = camera?.takeIf { it == old?.camera }
            confirmedMarkers = when {
                light -> sample.copy(camera = visible, lightExpiresAt = minOf(sample.expiresAt, lastChange + MARKER_AGE))
                visible != null -> sample.copy(status = 0, seconds = 0)
                else -> null
            }
        }

        internal fun outputReadiness(done: (OutputReadiness) -> Unit) = worker.execute {
            if (current !== this) {
                done(OutputReadiness.NO_LINK)
                return@execute
            }
            val snapshot = currentJunction()
            val maneuver = snapshot?.maneuverType
            done(when {
                maneuver == null && maneuverIndex != null && distanceMetres != null && route.currentApple() == null ->
                    OutputReadiness.WAITING_FOR_MANEUVER
                maneuver == null -> OutputReadiness.WAITING_FOR_INSTRUCTION
                DiPlayGuidance.turn(maneuver, snapshot.drivingSide) == null -> OutputReadiness.UNSUPPORTED_TURN
                lanes.hasCurrentRow() -> OutputReadiness.LANES_READY
                else -> OutputReadiness.TURN_READY
            })
        }

        private fun currentJunction(): CarPlayGlance.Snapshot? =
            if (closed || heldTurn != null || awaitingDistanceAfterHandoff) null else completeTurn()

        private fun liveVisualInstruction(anchor: VisualAnchor): CarPlayGlance.Snapshot? {
            if (current !== this || anchor.phone !== this || anchor.epoch != visualEpoch) return null
            val original = anchor.snapshot
            val turn = original.maneuverType?.let { DiPlayGuidance.turn(it, original.drivingSide) } ?: return null
            return currentJunction()?.takeIf {
                it.road == original.road && it.maneuverType?.let { type -> DiPlayGuidance.turn(type, it.drivingSide) } == turn
            }
        }

        internal fun startVisual(anchor: VisualAnchor, direction: String, row: DiPlayLaneState.Row,
                                 finiteTest: Boolean, accepted: (Boolean) -> Unit) = worker.execute {
            val turn = anchor.snapshot.maneuverType?.let { DiPlayGuidance.turn(it, anchor.snapshot.drivingSide) }
            val rejection = when {
                nanoTime() - anchor.capturedAt >= GUIDANCE_MAX_AGE_NANOS -> "VISUAL_LANE_SAMPLE_EXPIRED"
                withdrawnAt == visualEpoch -> "VISUAL_LANE_GUIDANCE_CHANGED"
                anchor.session != null && (anchor.session !== test.laneSession(lanes) ||
                    currentJunction()?.distanceMeters != anchor.snapshot.distanceMeters) -> "VISUAL_LANE_GUIDANCE_CHANGED"
                liveVisualInstruction(anchor) == null -> "VISUAL_LANE_GUIDANCE_CHANGED"
                lanes.hasCurrentRow() -> "VISUAL_LANE_NATIVE_AVAILABLE"
                turn != direction -> "VISUAL_LANE_DIRECTION_MISMATCH"
                else -> null
            }
            if (rejection != null) {
                if (anchor.session == null) test.recordVisualRejection(trace, rejection)
                accepted(false)
                return@execute
            }
            live?.pauseForTest()
            val output = DiPlayTurnTest.VisualOutput(row, nanoTime()) {
                val latest = liveVisualInstruction(anchor)
                withdrawnAt != visualEpoch && latest != null &&
                    (anchor.session == null || latest.distanceMeters == anchor.snapshot.distanceMeters)
            }
            val source = if (finiteTest) ({ liveVisualInstruction(anchor) ?: WAITING_FOR_TURN }) else ::snapshot
            val started = (!finiteTest && test.attachVisual(lanes, output)) ||
                (anchor.session == null && test.startPhone(lanes, includeLanes = true, trace = trace, finiteTest = finiteTest,
                source = source,
                distanceExpired = ::guidanceExpired,
                visual = output))
            if (started) visualTrial = anchor to output
            accepted(started)
        }

        internal fun updateVisual(anchor: VisualAnchor, direction: String?, row: DiPlayLaneState.Row?,
                                  accepted: (Boolean) -> Unit) = worker.execute {
            val trial = visualTrial?.takeIf { it.first === anchor }
            val instruction = liveVisualInstruction(anchor)
            if (trial == null || instruction == null || withdrawnAt == visualEpoch) {
                accepted(false)
                return@execute
            }
            val turn = instruction.maneuverType?.let { DiPlayGuidance.turn(it, instruction.drivingSide) }
            val active = test.updateVisual(trial.second, row.takeIf { turn != null && direction == turn })
            if (!active) visualTrial = null
            accepted(active)
        }

        private fun observe(event: String) {
            if (observedEvents.add(event)) E02PlayDiagnostics.note(event, trace)
        }

        private fun measuredTurn(): CarPlayGlance.Snapshot? {
            if (guidanceUpdatedAt == null || guidanceExpired()) return null
            val metres = distanceMetres ?: return null
            val turn = route.currentApple() ?: return null
            return CarPlayGlance.Snapshot(
                connected = true, maneuverType = turn.type, drivingSide = turn.drivingSide,
                distanceMeters = metres, road = turn.road,
            )
        }

        private fun completeTurn(): CarPlayGlance.Snapshot? {
            val turn = measuredTurn() ?: return null
            // The parked output commits a changed arrow through a change in its distance field.
            val previous = heldTurn?.snapshot ?: return turn
            val previousType = previous.maneuverType ?: return turn
            val direction = turn.maneuverType?.let { DiPlayGuidance.turn(it, turn.drivingSide) }
            if (previous.distanceMeters == turn.distanceMeters && direction != null &&
                DiPlayGuidance.turn(previousType, previous.drivingSide) != direction) return null
            return turn
        }

        private fun snapshot(): CarPlayGlance.Snapshot = completeTurn()
            ?: heldTurn?.takeUnless { guidanceExpired() || expired(it) }?.snapshot ?: WAITING_FOR_TURN

        private fun expired(turn: HeldTurn): Boolean = nanoTime() - turn.since >= TURN_GAP_NANOS

        private fun distanceExpired(receivedAt: Long) = nanoTime() - receivedAt >= GUIDANCE_MAX_AGE_NANOS

        private fun guidanceExpired(): Boolean = guidanceUpdatedAt?.let(::distanceExpired) == true

        private fun publishRoute() {
            val target = live ?: return
            if (lanes.awaitingRoute() || awaitingDistanceAfterHandoff || guidanceExpired()) {
                target.update(null, null)
                return
            }
            val instruction = route.currentApple()
            val distance = distanceMetres
            val icon = instruction?.let { dailyTurn(it.type, it.drivingSide) ?: return target.update(null, null) }
            // A new slot, its description and measured distance can arrive in separate messages.
            if (distance == Int.MAX_VALUE) return target.update(null, null)
            if (instruction == null || distance == null || icon == null) {
                val gap = heldTurn
                if (gap == null) target.update(null, null)
                else target.holdTurn(gap.since + TURN_GAP_NANOS)
                return
            }
            if (lanes.current() != null || lanes.hasUnsupportedCurrentRow() || withdrawnAt == visualEpoch ||
                picture?.first?.let { it.session !== target.visualSession || it.epoch != visualEpoch ||
                    nanoTime() - it.capturedAt >= PICTURE_AGE } == true) picture = null
            val markers = confirmedMarkers?.takeIf {
                lastMarkers?.first?.let { it.session === target.visualSession && it.epoch == visualEpoch } == true
            }?.currentAt(nanoTime())
            val row = lanes.current() ?: picture?.second
            val icons = if (row == null) emptyList() else try {
                com.e02.rootconsole.NavigationLaneCodec.encode(row.backgrounds(), row.recommendations()).drop(1)
            } catch (unsupported: IllegalArgumentException) {
                observe("LANE_GUIDANCE_UNSUPPORTED")
                emptyList()
            }
            val remaining = instruction.remainingMeters?.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
            val seconds = instruction.remainingSeconds?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
            target.update(CarPlayLiveNavigation.Guide(visualEpoch, icon, distance, currentRoad,
                instruction.road.takeUnless { it == currentRoad }.orEmpty(), remaining, icons, markers, seconds), guidanceUpdatedAt,
                picture?.first?.let { it.capturedAt + PICTURE_AGE })
        }

        /** Call after DiPlay has processed the same frame in CarPlayController.onRouteFrame. */
        fun onFrame(frame: Iap2Frame) {
            val event = when (frame.messageId) {
                0x5201 -> "ROUTE_FRAME"
                0x5202 -> "TURN_FRAME"
                0x5204 -> "LANE_FRAME"
                else -> return
            }
            val receivedAt = nanoTime()
            worker.execute {
                if (closed) return@execute
                val payload = frame.payload
                val address = lanes.displayAddress(payload)
                if (frame.messageId == 0x5204) {
                    observe("LANE_WIRE_RECEIVED")
                    when (address) {
                        DiPlayLaneState.DisplayAddress.OTHER_DISPLAY -> observe("LANE_WIRE_OTHER_DISPLAY")
                        DiPlayLaneState.DisplayAddress.MALFORMED -> observe("LANE_WIRE_MALFORMED")
                        DiPlayLaneState.DisplayAddress.UNTAGGED -> if (payload.isNotEmpty()) {
                            observe("LANE_WIRE_UNTAGGED")
                            return@execute
                        }
                        DiPlayLaneState.DisplayAddress.THIS_DISPLAY -> Unit
                    }
                }
                if (address == DiPlayLaneState.DisplayAddress.OTHER_DISPLAY ||
                    address == DiPlayLaneState.DisplayAddress.MALFORMED) return@execute
                val guidanceExpired = guidanceExpired()
                if (guidanceExpired || heldTurn?.let(::expired) == true) {
                    if (current === this) {
                        test.onGuidanceChanged(lanes, WAITING_FOR_TURN, holdingPreviousTurn = false)
                    }
                    if (guidanceExpired) {
                        guidanceUpdatedAt = null
                        distanceMetres = null
                        lanes.clearRows()
                        visualEpoch++
                    }
                    heldTurn = null
                }
                val routeUpdate = if (frame.messageId == 0x5201) {
                    applyRoute(frame, receivedAt).also { if (it == RouteUpdate.INVALID) return@execute }
                } else {
                    if (frame.messageId == 0x5202) applyManeuver(frame)
                    else if (lanes.accept(frame.messageId, payload, heldTurn?.laneGroup ?: -1) ==
                        DiPlayLaneState.RouteChange.LANES_WITHDRAWN) {
                        heldTurn?.lanesObsolete = true
                        withdrawnAt = visualEpoch
                    }
                    RouteUpdate.DETAILS
                }
                if (frame.messageId == 0x5201) {
                    lanes.sourceDiagnostic()?.let(::observe)
                }
                if (routeUpdate == RouteUpdate.ENDED) {
                    test.onRouteEnded(lanes)
                    return@execute
                }
                if (heldTurn != null && completeTurn() != null) heldTurn = null
                val current = snapshot()
                if (!lanes.awaitingRoute() || current.maneuverType != null) {
                    observe(event)
                    if (current.maneuverType != null && heldTurn == null) {
                        if (lanes.currentRowSelected()) observe("LANE_SELECTION_ACTIVE")
                        if (lanes.hasCurrentRow()) observe("LANE_GUIDANCE_READY")
                        if (lanes.hasUnsupportedCurrentRow()) observe("LANE_GUIDANCE_UNSUPPORTED")
                    }
                }
                if (this@DiPlayNavigationInput.current === this) {
                    publishRoute()
                    val junction = currentJunction()
                    val ready = junction?.maneuverType?.let { DiPlayGuidance.turn(it, junction.drivingSide) } != null
                    val age = guidanceUpdatedAt?.let { nanoTime() - it } ?: GUIDANCE_MAX_AGE_NANOS
                    E02PlayDiagnostics.guidance(trace, ready, ready && lanes.hasCurrentRow(), GUIDANCE_MAX_AGE_NANOS - age)
                    test.onGuidanceChanged(lanes, current, holdingPreviousTurn = heldTurn != null,
                        freshInstruction = routeUpdate == RouteUpdate.GUIDANCE && !awaitingDistanceAfterHandoff,
                        heldLanesObsolete = heldTurn?.lanesObsolete == true,
                        awaitingLinkDistance = awaitingDistanceAfterHandoff)
                }
            }
        }

        private fun applyManeuver(frame: Iap2Frame) {
            val emptySelection = maneuverIndex == null
            val pendingTurn = heldTurn?.takeIf {
                !it.lanesObsolete && (emptySelection ||
                    awaitingDistanceAfterHandoff && it.maneuverIndex == maneuverIndex)
            }
            if (emptySelection && pendingTurn != null) {
                val describedSlot = try {
                    Iap2BodyReader.of(frame).optionalU16(1)
                } catch (invalid: Iap2ProtocolException) {
                    return
                }
                if (describedSlot != pendingTurn.maneuverIndex) {
                    route.accept(frame.messageId, frame.payload)
                    return
                }
            }
            // The daily source can already have a new turn at the same distance as the parked one.
            val previous = measuredTurn() ?: pendingTurn?.snapshot
            route.accept(frame.messageId, frame.payload)
            val previousType = previous?.maneuverType ?: return
            val updated = route.currentApple() ?: return
            val direction = dailyTurn(updated.type, updated.drivingSide) ?: return
            val previousDirection = dailyTurn(previousType, previous.drivingSide)
            val previousRoad = previous.road.trim()
            val updatedRoad = updated.road.trim()
            val roadReplaced = previousRoad.isNotEmpty() && updatedRoad.isNotEmpty() && previousRoad != updatedRoad
            if (direction == previousDirection && !roadReplaced) return

            // A reused slot can contain a new road even when the direction is unchanged.
            if (pendingTurn == null) {
                heldTurn = HeldTurn(heldTurn?.snapshot ?: previous, nanoTime(), maneuverIndex,
                    lanes.currentGroup(), lanesObsolete = true)
                lanes.invalidateSelectedRow()
            } else {
                // Leave the pending selection and its cached descriptions for the next measured turn.
                pendingTurn.lanesObsolete = true
            }
            distanceMetres = null
            visualEpoch++
        }

        private fun applyRoute(frame: Iap2Frame, receivedAt: Long): RouteUpdate {
            try {
                val fields = Iap2BodyReader.of(frame)
                val selection = fields.optionalU16List(0x0d)
                val measured = fields.optionalU32(0x0a)
                val road = fields.optionalString(3)
                val arrived = fields.optionalU8(1) == 2 && route.currentApple()?.let {
                    dailyTurn(it.type, it.drivingSide) == 115
                } == true
                val previousLaneGroup = lanes.currentGroup()
                val change = lanes.accept(frame.messageId, frame.payload)
                if (change == DiPlayLaneState.RouteChange.LANES_WITHDRAWN) {
                    heldTurn?.lanesObsolete = true
                } else if (change != DiPlayLaneState.RouteChange.UNCHANGED) {
                    visualEpoch++
                    if (observedEvents.isNotEmpty()) {
                        val boundary = if (change == DiPlayLaneState.RouteChange.REPLACED)
                            "ROUTE_SOURCE_CHANGED" else "ROUTE_ENDED"
                        E02PlayDiagnostics.note(boundary, trace)
                        observedEvents.clear()
                    }
                    route.clear()
                    currentRoad = ""
                    if (current === this) live?.stop(arrived)
                    maneuverIndex = null
                    distanceMetres = null
                    guidanceUpdatedAt = null
                    heldTurn = null
                    if (change == DiPlayLaneState.RouteChange.UNAVAILABLE) return RouteUpdate.ENDED
                }
                val next = selection?.firstOrNull()
                if (road != null) currentRoad = road.trim()
                if (selection != null && (next == null || next != maneuverIndex)) {
                    visualEpoch++
                    // A short gap within the same route must not pair the next turn with the old distance.
                    // Repeated partial updates keep the original time limit.
                    if (heldTurn == null) {
                        heldTurn = completeTurn()?.let { HeldTurn(it, nanoTime(), maneuverIndex, previousLaneGroup) }
                    }
                    val held = heldTurn
                    if (held != null && next != null && held.maneuverIndex != null && next != held.maneuverIndex) {
                        held.lanesObsolete = true
                    }
                    maneuverIndex = next
                    distanceMetres = null
                }
                // Withdrawing a row invalidates pictures, not the current turn or its test deadline.
                if (change == DiPlayLaneState.RouteChange.LANES_WITHDRAWN) withdrawnAt = visualEpoch
                route.accept(frame.messageId, frame.payload)
                // Repeating the selected slot without a distance does not refresh the instruction.
                if (measured != null && maneuverIndex != null && !distanceExpired(receivedAt)) {
                    val nextDistance = measured.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    if (nextDistance == 0 || nextDistance > (distanceMetres ?: Int.MAX_VALUE)) {
                        picture = null
                        lastMarkers = null
                        confirmedMarkers = null
                    }
                    distanceMetres = nextDistance
                    awaitingDistanceAfterHandoff = false
                    guidanceUpdatedAt = receivedAt
                    return RouteUpdate.GUIDANCE
                }
                return RouteUpdate.DETAILS
            } catch (invalid: Iap2ProtocolException) {
                return RouteUpdate.INVALID
            }
        }

        private fun testSource(): () -> CarPlayGlance.Snapshot {
            // A held instruction belongs to the running test and cannot start a new one.
            if (heldTurn != null || awaitingDistanceAfterHandoff) return { WAITING_FOR_TURN }
            return ::snapshot
        }

        fun startOutput(includeLanes: Boolean, finiteTest: Boolean = true,
                        onMissingLanes: (() -> Unit)? = null) = worker.execute {
            if (current !== this) return@execute
            live?.pauseForTest()
            test.startPhone(lanes, includeLanes, trace, finiteTest, testSource(), ::guidanceExpired,
                onMissingLanes = onMissingLanes)
        }

        fun startTurnTest() = startOutput(includeLanes = false)

        fun startLaneTest() = startOutput(includeLanes = true)

        fun stopTest() = worker.execute {
            if (current !== this) return@execute
            test.stop(manual = true)
        }

        fun close() = worker.execute {
            if (closed) return@execute
            closed = true
            if (current === this) {
                E02PlayDiagnostics.guidance(trace, false, false, 0L)
                live?.stop()
                current = null
                test.stop()
            }
        }
    }

    private companion object {
        // P145 MapGuideInfo uses the factory TBT icons. The parked API has a smaller vocabulary.
        fun dailyTurn(type: Int, drivingSide: Int): Int? = when (type) {
            13, 22, 49, 52 -> 104
            14, 23, 50, 53 -> 105
            47 -> 106
            48 -> 107
            12 -> 115
            6, 7, in 28..37 -> when {
                drivingSide !in 0..1 -> null
                type == 6 -> if (drivingSide == 0) 111 else 117
                type == 7 -> if (drivingSide == 0) 112 else 118
                // Counterclockwise exits 1..10 use 121..130, clockwise exits use 131..140.
                else -> (if (drivingSide == 0) 120 else 130) + (type - 27)
            }
            else -> when (DiPlayGuidance.turn(type, drivingSide)) {
                "left" -> 102
                "right" -> 103
                "uturn" -> 108
                "straight" -> 109
                "arrive" -> 115
                else -> null
            }
        }

        const val MARKER_AGE = 1_600_000_000L
        const val PICTURE_AGE = 2_500_000_000L
        const val TURN_GAP_NANOS = 3_000_000_000L
        const val GUIDANCE_MAX_AGE_NANOS = 15_000_000_000L
        val WAITING_FOR_TURN = CarPlayGlance.Snapshot(connected = true)
    }
}
