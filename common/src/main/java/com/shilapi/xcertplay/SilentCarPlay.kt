package com.shilapi.xcertplay

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.shilapi.xcertplay.airplay.AirPlaySession
import com.shilapi.xcertplay.airplay.AirPlayTcpAccepted
import com.shilapi.xcertplay.orchestration.WirelessStartupListener
import com.shilapi.xcertplay.SilentStartPolicy.Stage
import com.shilapi.xcertplay.orchestration.CarPlayController
import com.shilapi.xcertplay.orchestration.CarPlayStatus
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import java.util.function.BooleanSupplier

/** Only the service initiates this path. Ownership passes to the screen on adoption. */
internal object SilentCarPlay {
    private const val TAG = "E02CarPlay"
    private const val EXTRA = "com.e02.rootconsole.SILENT_SESSION"
    private val main = Handler(Looper.getMainLooper())
    private var pending: Startup? = null
    private var sequence = 0L
    fun wifiChanged() {
        main.post {
            pending?.networkChanged()
            CarPlayScreen.current()?.wifiChanged()
        }
    }

    @Volatile var waiting = false
        private set
    @Volatile var progress = ""
        private set


    @Suppress("DEPRECATION")
    fun savedWifiReady(context: Context): Boolean {
        val app = context.applicationContext
        val info = try {
            app.getSystemService(WifiManager::class.java)?.connectionInfo
        } catch (_: SecurityException) { null } ?: return false
        return SilentStartPolicy.wifiReady(AirPlayPersistence.loadExistingWifiSsid(app),
            StarboxCarPlay.wifiName(info.ssid), info.supplicantState == SupplicantState.COMPLETED, info.ipAddress != 0)
    }

    fun prepare(app: Context, generation: Long, running: BooleanSupplier) {
        main.post {
            if (pending != null || CarPlayBackgroundSession.hasSession() || CarPlayScreen.current() != null ||
                !StarboxCarPlay.connectionAllowed(generation) || !running.asBoolean || !DiPlayPreferences.autoConnect(app)) return@post
            pending = Startup(app, generation, running)
            waiting = true
            pending?.begin()
        }
    }

    fun cancel() {
        if (Looper.myLooper() == main.looper) pending?.stop()
        else main.post { pending?.stop() }
    }

    fun validLaunch(intent: Intent): Boolean {
        if (!intent.hasExtra(EXTRA)) return true
        val ticket = intent.getLongExtra(EXTRA, 0L)
        intent.removeExtra(EXTRA)
        val start = pending ?: return false
        val attempt = start.attempt ?: return false
        if (ticket != attempt.ticket || !start.allowed() || !start.available() || !attempt.ready()) return false
        AirPlayPersistence.saveWirelessEnabled(start.app, checkNotNull(attempt.link).wireless)
        return true
    }

    fun adopted(controller: CarPlayController): Boolean {
        val start = pending ?: return false
        if (start.attempt?.link?.controller !== controller) return false
        start.finish()
        return true
    }

    private class Startup(val app: Context, val generation: Long, val running: BooleanSupplier) : Runnable {
        private val policy = SilentStartPolicy()
        var attempt: Attempt? = null
        private var listening = false
        private var closing = false
        private var wakeAfterClose = false
        private val phoneEvents = object : BroadcastReceiver() {
            @Suppress("DEPRECATION")
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
                if (Build.VERSION.SDK_INT >= 31 && app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                    != PackageManager.PERMISSION_GRANTED) return
                val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                phoneConnected(device.address)
            }
        }

        fun begin() {
            if (DiPlayPreferences.autoConnectWireless(app)) {
                val filter = IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED)
                try {
                    if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(phoneEvents, filter, Context.RECEIVER_EXPORTED)
                    else app.registerReceiver(phoneEvents, filter)
                    listening = true
                } catch (e: SecurityException) {
                    Log.w(TAG, "Bluetooth events unavailable; keeping timed retries")
                }
            }
            run()
        }

        private var wifiAvailable = false

        fun networkChanged() {
            if (!allowed() || !DiPlayPreferences.autoConnectWireless(app) ||
                AirPlayPersistence.loadWirelessHotspotMode(app) != WirelessHotspotMode.EXISTING_WIFI) return
            val ready = available()
            if (!ready) wifiAvailable = false
            else if (!wifiAvailable) {
                if (closing) wakeAfterClose = true else run()
            }
        }

        fun phoneConnected(address: String) {
            if (!allowed() || attempt != null || !DiPlayPreferences.autoConnectWireless(app) ||
                !SilentStartPolicy.matchesPhone(DiPlayPreferences.phoneAddress(app), address) &&
                !SilentStartPolicy.matchesPhone(DriveSetup.backup(app), address)) return
            // An ACL notification can arrive while the previous controller still owns the sockets.
            if (closing) wakeAfterClose = true
            else run()
        }

        fun allowed() = pending === this && running.asBoolean && StarboxCarPlay.connectionAllowed(generation) &&
            DiPlayPreferences.autoConnect(app) && !DiPlayPreferences.phoneAddress(app).isNullOrBlank()

        private var blocked = ""
        private fun waitFor(message: String): Boolean {
            blocked = message
            return false
        }
        fun available() = try { prerequisites() } catch (_: SecurityException) { waitFor("请检查系统连接权限") }

        @Suppress("DEPRECATION")
        private fun prerequisites(): Boolean {
            if (app.getSystemService(PowerManager::class.java)?.isInteractive != true) return waitFor("等待车机屏幕唤醒")
            fun granted(p: String) = app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
            if (!granted(Manifest.permission.RECORD_AUDIO) ||
                (AirPlayPersistence.loadLocationReportingEnabled(app) && !granted(Manifest.permission.ACCESS_FINE_LOCATION))) return waitFor("首次连接请打开 CarPlay，允许所需权限")
            if (!DiPlayPreferences.autoConnectWireless(app)) {
                val usb = app.getSystemService(android.hardware.usb.UsbManager::class.java) ?: return waitFor("等待 USB 设备")
                return (usb.deviceList.values.any { it.vendorId == 0x05ac && usb.hasPermission(it) } &&
                    android.net.VpnService.prepare(app) == null) || waitFor("请连接 USB 并确认授权")
            }
            val mode = AirPlayPersistence.loadWirelessHotspotMode(app)
            if (!WirelessPermissions.required(mode, Build.VERSION.SDK_INT).all(::granted)) return waitFor("请在连接设置中确认无线权限")
            if (app.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled != true) return waitFor("等待车机蓝牙开启")
            if (mode != WirelessHotspotMode.EXISTING_WIFI) return true
            return savedWifiReady(app) || waitFor("等待已保存的 Wi-Fi 连接并获取地址")
        }

        fun advance(stage: Stage) = policy.advance(SystemClock.elapsedRealtime(), stage)

        override fun run() {
            if (pending !== this) return
            main.removeCallbacks(this)
            val current = attempt
            if (current == null && (CarPlayBackgroundSession.hasSession() || CarPlayScreen.current() != null)) {
                finish()
                return
            }
            val allowed = allowed()
            val prerequisites = allowed && available()
            wifiAvailable = prerequisites
            val session = current?.link?.controller?.activeAirPlaySession()
            when (policy.next(SystemClock.elapsedRealtime(), allowed, prerequisites, current != null,
                    session != null, current?.ready() == true, current?.failed == true)) {
                SilentStartPolicy.Action.STOP -> stop()
                SilentStartPolicy.Action.WAIT -> {
                    progress = if (prerequisites) policy.progress() else blocked
                    if (current != null && session != null && !session.hasRenderedMainFrame) {
                        val sink = current.link?.sink
                        if (policy.requestPicture(SystemClock.elapsedRealtime(), sink?.mainStreamReady() == true)) {
                            Log.i(TAG, "Silent CarPlay: request picture " + current.videoState())
                            sink?.requestMainPicture()
                        }
                    }
                    main.postDelayed(this, if (current == null) 4_000 else 1_000)
                }
                SilentStartPolicy.Action.CONNECT -> {
                    progress = policy.progress()
                    Log.i(TAG, "Silent CarPlay: connecting")
                    val address = DriveSetup.target(app, policy)
                    val next = Attempt(this, ++sequence, address)
                    attempt = next
                    try {
                        val adaptive = DriveSetup.adaptive(app)
                        val light = policy.lighterVideo(address, adaptive)
                        val fps = policy.frameRate(address, AirPlayPersistence.loadFps(app), adaptive)
                        val link = app.prepareProjection(next, next::status, address, fps, light)
                        next.link = link
                        val display = link.display
                        CarPlayBackgroundSession.store(link.controller, link.sink, display.windowWidth, display.windowHeight,
                            next, display) { complete -> main.post { next.close(complete) } }
                        ContextCompat.startForegroundService(app, Intent(app, DiPlaySessionService::class.java))
                        link.controller.start()
                        main.postDelayed(this, 1_000)
                    } catch (e: Exception) {
                        Log.w(TAG, "Silent connection unavailable: ${e.javaClass.simpleName}")
                        retry()
                    }
                }
                SilentStartPolicy.Action.RETRY -> retry()
                SilentStartPolicy.Action.PRESENT -> {
                    progress = policy.progress()
                    val active = checkNotNull(current)
                    if (!active.ready()) return retry()
                    Log.i(TAG, "Silent CarPlay: present " + active.videoState())
                    try {
                        app.startActivity(CarPlayScreen.intent(app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            .putExtra(EXTRA, active.ticket))
                        main.postDelayed(this, 1_000)
                    } catch (e: RuntimeException) {
                        Log.w(TAG, "Cannot present CarPlay: ${e.javaClass.simpleName}")
                        retry()
                    }
                }
            }
        }

        fun finish() {
            if (pending !== this) return
            pending = null
            waiting = false
            progress = ""
            if (listening) {
                app.unregisterReceiver(phoneEvents)
                listening = false
            }
            main.removeCallbacks(this)
            attempt = null
        }

        fun stop() {
            val owned = attempt?.let(CarPlayBackgroundSession::isOwner) == true
            finish()
            if (owned) CarPlayBackgroundSession.stop()
        }

        private fun retry() {
            val old = attempt
            if (old != null) policy.ended(old.phone, old.link != null && available())
            if (old != null) Log.i(TAG, "Silent CarPlay: closing " + old.videoState())
            attempt = null
            main.removeCallbacks(this)
            val delay = policy.retryDelay(SystemClock.elapsedRealtime())
            progress = "连接暂时中断，稍后自动重试"
            Log.i(TAG, "Silent CarPlay: retry in ${delay / 1000}s")
            if (old != null && CarPlayBackgroundSession.isOwner(old)) {
                closing = true
                CarPlayBackgroundSession.stop {
                    closing = false
                    if (pending === this) main.postDelayed(this, if (wakeAfterClose) 0L else delay)
                    wakeAfterClose = false
                }
            } else main.postDelayed(this, delay)
        }
    }

    private class Attempt(val start: Startup, val ticket: Long, val phone: String) : WirelessStartupListener {
        var link: StartupProjection? = null
        @Volatile var failed = false
        override val wantsTrace = false
        fun ready(): Boolean = !failed && CarPlayBackgroundSession.isOwner(this) &&
            CarPlayBackgroundSession.serviceState() == StarboxCarPlay.ServiceState.CONNECTING &&
            link?.controller?.activeAirPlaySession()?.hasRenderedMainFrame == true

        override val phoneJoinTimeoutMillis = SilentStartPolicy.PHONE_JOIN_MS

        private fun signal(stage: Stage? = null) {
            main.post {
                if (start.attempt !== this) return@post
                if (stage != null && link?.wireless == true)
                    start.advance(stage)
                start.run()
            }
        }

        override fun onWifiConfigurationSent() = signal(Stage.CONFIG_SENT)
        override fun onStartSessionSent() = signal(Stage.WAITING_FOR_PHONE)
        override fun onTcpAccepted(event: AirPlayTcpAccepted) = signal(Stage.HANDSHAKE)
        fun videoState(): String {
            val projection = link ?: return "preparing"
            val sink = projection.sink
            val counts = sink.liveVideoCounters()
            return "session=${projection.controller.activeAirPlaySession() != null} stream=${sink.mainStreamReady()} " +
                "config=${sink.mainConfigured()} input=${sink.mainVideoReceived} rendered=${counts?.rendered ?: 0}"
        }
        override fun onSessionActive(session: AirPlaySession) {
            Log.i(TAG, "Silent CarPlay: session active")
            signal(Stage.VIDEO)
        }
        override fun onVideoFrameRendered(session: AirPlaySession) = signal()
        override fun onSessionEnded(session: AirPlaySession) {
            failed = true
            signal()
        }
        fun status(value: CarPlayStatus) {
            when (value) {
                is CarPlayStatus.Failed, is CarPlayStatus.ControlEnded -> {
                    failed = true
                    signal()
                }
                is CarPlayStatus.HotspotReady -> if (CarPlayBackgroundSession.isOwner(this)) {
                    CarPlayBackgroundSession.hotspotReady = value
                }
                else -> Unit
            }
        }

        fun close(complete: () -> Unit) {
            if (start.attempt === this) start.finish()
            val old = checkNotNull(link)
            CarPlayBackgroundSession.clear(old.controller)
            kotlin.concurrent.thread(name = "CarPlay-startup-close") {
                try {
                    old.controller.close()
                    old.controller.awaitClosed(5_000L)
                } finally {
                    old.sink.close()
                    start.app.stopService(Intent(start.app, DiPlaySessionService::class.java))
                    main.post { complete() }
                }
            }
        }
    }
}
