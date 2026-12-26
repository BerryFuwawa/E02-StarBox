package com.e02.starbox.example

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.RemoteException
import android.view.View
import android.widget.Toast
import java.util.concurrent.Executors

/** The OEM map source and the separate parked diagnostics share one route parser. */
class E02PlayNavigation(context: Context) : AutoCloseable {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var closed = false
    private var lastMessage: String? = null
    private var lastEvent: String? = null
    private val client = NavigationClient(app, ::showResult)
    private val turnTest = DiPlayTurnTest(client, worker, report = ::showResult)
    val routeFeed = E02PlayRouteFeed(DiPlayNavigationInput(turnTest, worker).also {
        it.live = CarPlayLiveNavigation(worker, {
            if (P145EasMapPort.supported())
                P145EasMapPort.open(app)
            else FlymeMapPort(app)
        }, E02PlayDiagnostics::dailyState)
    })

    @Synchronized
    internal fun recordConnectionStage(event: String) {
        if (!closed) worker.execute { E02PlayDiagnostics.note(event) }
    }

    @Synchronized
    fun prepareVisualTrial(): E02PlayRouteFeed? =
        routeFeed.takeIf { !closed && client.connect() }

    @Synchronized
    fun show(activity: Activity, offerSample: ((Boolean) -> Unit)? = null) {
        if (closed) return
        if (!client.connect()) {
            showMessage("请先在星匣开启导航投送。", true)
            return
        }
        val titles = arrayOf("申请转向权限", "申请车道权限", "驻车持续投送转向", "驻车持续投送转向和车道",
            "测试转向（15 秒）", "测试转向和车道（15 秒）", "停止投送")
        AlertDialog.Builder(activity)
            .setTitle("CarPlay 导航投送")
            .setItems(titles) { _, action ->
                if (closed) return@setItems
                when (action) {
                    0 -> request(client::requestPhysicalAccess)
                    1 -> request(client::requestLaneAccess)
                    2, 3, 4, 5 -> {
                        val finiteTest = action >= 4
                        val includeLanes = action == 3 || action == 5
                        confirmOutput(activity, offerSample?.let { offer -> { offer(finiteTest) } },
                            includeLanes, finiteTest)
                    }
                    6 -> routeFeed.stopTest()
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun confirmOutput(activity: Activity, offerSample: (() -> Unit)?, includeLanes: Boolean,
                              finiteTest: Boolean) {
        val description = if (finiteTest) "请保持驻车。测试使用 iPhone 当前导航内容，最多 15 秒。"
        else "请保持驻车。投送 iPhone 当前路线，导航结束、连接中断或离开 P 档时停止。"
        val builder = AlertDialog.Builder(activity)
            .setTitle("仪表与 HUD")
            .setMessage(description)
            .setNegativeButton("取消", null)
            .setPositiveButton(if (finiteTest) "开始测试" else "开始投送") { _, _ ->
                if (closed) return@setPositiveButton
                lastMessage = null
                lastEvent = null
                val sample: (() -> Unit)? = offerSample?.let { offer ->
                    {
                        main.post {
                            if (!closed && !activity.isFinishing && !activity.isDestroyed) offer()
                        }
                    }
                }
                val started = routeFeed.startOutput(includeLanes, finiteTest, sample)
                if (!started) showMessage("请先连接 CarPlay。", true, "NO_TUNNEL")
            }
        val sample = offerSample.takeIf { includeLanes }
        if (!finiteTest) builder.setNeutralButton("申请转向权限", null)
        val confirmation = builder.create()
        confirmation.show()
        if (!finiteTest) watchOutputReadiness(activity, confirmation, description, includeLanes, sample)
    }

    private fun watchOutputReadiness(activity: Activity, dialog: AlertDialog, description: String,
                                     includeLanes: Boolean, offerSample: (() -> Unit)?) {
        val start = dialog.getButton(DialogInterface.BUTTON_POSITIVE).apply { isEnabled = false }
        val action = dialog.getButton(DialogInterface.BUTTON_NEUTRAL).apply {
            visibility = View.GONE
            isEnabled = false
        }
        var lastReadiness: Pair<DiPlayNavigationInput.OutputReadiness, String?>? = null
        var requesting = false
        var pendingAccess: String? = null
        val refresh = object : Runnable {
            override fun run() {
                if (closed || !dialog.isShowing || activity.isDestroyed) return
                routeFeed.outputReadiness { state ->
                    val ready = state == DiPlayNavigationInput.OutputReadiness.TURN_READY ||
                        state == DiPlayNavigationInput.OutputReadiness.LANES_READY
                    val access = if (state == DiPlayNavigationInput.OutputReadiness.NO_LINK) null else try {
                        client.readOutputAccess(includeLanes)
                    } catch (_: RemoteException) {
                        "DISCONNECTED"
                    }
                    main.post {
                        if (closed || !dialog.isShowing || activity.isDestroyed) return@post
                        if (pendingAccess != access) pendingAccess = null
                        val readiness = state to access
                        if (lastReadiness != readiness) {
                            lastReadiness = readiness
                            val accessHint = when (access) {
                                "CONNECTING" -> "正在连接星匣导航服务。"
                                "DISCONNECTED", "NOT_ENABLED", "PHYSICAL_DISABLED" ->
                                    "请在星匣「导航投送 → 应用接入」开启导航投送。"
                                "NOT_APPROVED" -> if (pendingAccess == access)
                                    "已提交转向权限申请。请在星匣「导航投送 → 应用接入」确认。"
                                    else "请先申请转向权限，并在星匣「应用接入」确认。"
                                "LANES_NOT_APPROVED" -> if (pendingAccess == access)
                                    "已提交车道权限申请。请在星匣「导航投送 → 应用接入」确认。"
                                    else "请先申请车道权限，并在星匣「应用接入」确认。"
                                "UPDATE_STARBOX" -> "当前星匣版本没有对应的导航接口。"
                                else -> null
                            }
                            val hint = accessHint ?: when (state) {
                                DiPlayNavigationInput.OutputReadiness.NO_LINK -> "请先连接 CarPlay。"
                                DiPlayNavigationInput.OutputReadiness.WAITING_FOR_INSTRUCTION ->
                                    "请在 iPhone 开始导航，等转向和距离出现。"
                                DiPlayNavigationInput.OutputReadiness.WAITING_FOR_MANEUVER ->
                                    "已收到距离，正在等待当前路口的转向数据。收到后即可开始投送。"
                                DiPlayNavigationInput.OutputReadiness.UNSUPPORTED_TURN ->
                                    "当前转向暂不支持，等下一条指引。"
                                DiPlayNavigationInput.OutputReadiness.TURN_READY ->
                                    when {
                                        offerSample != null -> "转向已就绪。手机未提供车道时，将自动识别 CarPlay 导航卡。"
                                        includeLanes -> "转向已就绪。收到推荐车道后会一并显示。"
                                        else -> "转向已就绪。"
                                    }
                                DiPlayNavigationInput.OutputReadiness.LANES_READY ->
                                    if (includeLanes) "转向和车道已就绪。" else "转向已就绪。"
                            }
                            val waitingForInstruction = accessHint != null &&
                                state == DiPlayNavigationInput.OutputReadiness.WAITING_FOR_INSTRUCTION
                            val detail = if (waitingForInstruction) "$hint\n请在 iPhone 开始导航，等转向和距离出现。" else hint
                            dialog.setMessage("$description\n\n$detail")
                            val approved = accessHint == null
                            start.isEnabled = approved && ready
                            val authorization = access == "NOT_APPROVED" || access == "LANES_NOT_APPROVED"
                            val pending = authorization && pendingAccess == access
                            action.text = when {
                                pending -> "等待星匣确认"
                                access == "NOT_APPROVED" -> "申请转向权限"
                                else -> "申请车道权限"
                            }
                            action.visibility = if (authorization) View.VISIBLE else View.GONE
                            action.isEnabled = authorization && !requesting && !pending
                            action.setOnClickListener {
                                if (closed) return@setOnClickListener
                                if (authorization) {
                                    requesting = true
                                    action.isEnabled = false
                                    request(if (access == "NOT_APPROVED") client::requestPhysicalAccess else client::requestLaneAccess) { reply ->
                                        if (!dialog.isShowing || activity.isDestroyed) return@request
                                        requesting = false
                                        if (reply?.getString("code") == "PENDING_USER_APPROVAL") pendingAccess = access
                                        lastReadiness = null
                                        main.removeCallbacks(this)
                                        main.post(this)
                                    }
                                }
                            }
                        }
                        main.postDelayed(this, 350L)
                    }
                }
            }
        }
        dialog.setOnDismissListener { main.removeCallbacks(refresh) }
        refresh.run()
    }

    @Synchronized
    private fun request(action: () -> Bundle, onResult: ((Bundle?) -> Unit)? = null) {
        if (closed) return
        lastMessage = null
        lastEvent = null
        worker.execute {
            val reply = try {
                action().also(::showResult)
            } catch (_: RemoteException) {
                showMessage("星匣导航服务连接中断。")
                null
            }
            if (onResult != null) main.post { if (!closed) onResult(reply) }
        }
    }

    private fun showResult(reply: Bundle) {
        val code = when (val reason = reply.getString("sourceReason")) {
            "UNSUPPORTED_LANES", "UNSUPPORTED_MANEUVER", "BUSY", "ROOT_OUTPUT_UNAVAILABLE",
            "RECOVERY_REQUIRED", "ROOT_OUTPUT_UPDATE_REQUIRED" -> reason
            else -> reply.getString("code", "")
        }
        val message = when (code) {
            "PENDING_USER_APPROVAL", "OPEN_PREVIEW_FIRST" -> "请到星匣确认导航授权。"
            "APPROVED" -> "已取得授权。"
            "NO_CURRENT_TURN" -> "等待 iPhone 发来转向指引。请确认手机正在导航。"
            "NO_CURRENT_LANES" -> "地图暂未传来可用的车道数据。若画面上有推荐车道，可以框选测试。"
            "UNSUPPORTED_LANES" -> "当前车机无法直接显示这组车道。可框选中控上的车道，或单独测试转向。"
            "UNSUPPORTED_MANEUVER" -> "仪表和 HUD 暂不支持这类转向，请等下一条指引。"
            "CONNECTING" -> "正在连接星匣，请稍后重试。"
            "DISCONNECTED", "NOT_ENABLED", "PHYSICAL_DISABLED" -> "请检查星匣的导航投送设置。"
            "NOT_APPROVED", "LANES_NOT_APPROVED" ->
                "请在星匣确认对应的导航投送授权。"
            "BUSY" -> "仪表和 HUD 已有投送，请先结束现有投送。"
            "ENDING" -> "上一轮正在清除，请稍后再试。"
            "UPDATE_STARBOX" -> "当前星匣版本没有对应的导航接口。"
            "DISPLAY_CONFIRMED" -> "星匣已确认导航数据，请查看仪表和 HUD。"
            "FAILED" -> "显示未能开始，请检查驻车、星匣授权和原厂导航。"
            "ROOT_OUTPUT_UNAVAILABLE" -> "星匣当前授权无法投送到仪表和 HUD。"
            "ROOT_OUTPUT_UPDATE_REQUIRED" -> "导航服务待更新。请在星匣的「后台活跃 → 系统辅助保活」启用并修复。"
            "PHYSICAL_LANES_UNAVAILABLE" -> "当前星匣未启用仪表和 HUD 车道投送。"
            "CANCELLED" -> "本次导航投送已取消。"
            "RESTORED" -> when (reply.getString("cause")) {
                "EXPIRED" -> "已到时停止投送，请确认仪表和 HUD 是否清除。"
                "STOPPED" -> "已停止投送，请确认仪表和 HUD 是否清除。"
                "CARPLAY_ROUTE_ENDED" -> "手机已结束导航，请确认仪表和 HUD 是否清除。"
                else -> "请确认仪表和 HUD 上的投送内容是否清除。"
            }
            "RECOVERY_REQUIRED", "RECOVERY_UNCONFIRMED" -> "显示恢复待确认，请查看星匣。"
            else -> return
        }
        val recordedByTest = reply.getBoolean(DiPlayTurnTest.DIAGNOSTIC_RECORDED, false) ||
            (reply.getString("sessionId", "").isNotEmpty() && DiPlayTurnTest.isOutputReceipt(code))
        showMessage(message, event = if (recordedByTest) null else code)
    }

    private fun showMessage(message: String, repeat: Boolean = false, event: String? = null) = main.post {
        if (event != null && (repeat || lastEvent != event)) {
            lastEvent = event
            E02PlayDiagnostics.note(event)
        }
        if (!closed && (repeat || lastMessage != message)) {
            lastMessage = message
            Toast.makeText(app, message, Toast.LENGTH_SHORT).show()
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        routeFeed.close()
        turnTest.closeReceiver()
    }
}
