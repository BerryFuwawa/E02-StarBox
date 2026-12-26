package com.e02.starbox.example

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import android.os.SystemClock
import com.e02.starbox.example.CarPlayLiveNavigation.Focus
import com.e02.starbox.example.CarPlayLiveNavigation.Guide
import com.e02.starbox.example.CarPlayLiveNavigation.Unavailable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Only the unreported (-1) guide status is eligible for an independent idle check. */
internal class P145IdleConfirmation(private val sample: () -> String?, private val now: () -> Long) {
    private var firstIdle: Long? = null
    val awaitingSecondSample get() = firstIdle != null

    fun resolve(raw: Focus, reread: () -> Focus): Focus {
        if (raw != Focus.INITIALIZING) {
            firstIdle = null
            return raw
        }
        val first = firstIdle
        if (first != null && now() - first < 300L) return raw
        val observation = sample()
        firstIdle = null
        if (observation == "OEM_ACTIVE") return Focus.OTHER
        if (observation != "OEM_IDLE") return raw
        val current = now()
        firstIdle = current
        // Normal polling is 500 ms, or 3 s after a long wait. Discard stale observations.
        if (first == null || current - first > 4000L) return raw
        val latest = reread()
        if (latest == Focus.INITIALIZING) return Focus.IDLE
        firstIdle = null
        return latest
    }
}

/** P145 OTA7 application client. The OEM gateway decides whether this package may register. */
internal class P145EasMapPort @JvmOverloads constructor(
    private val app: Context, private val navigationUid: Int,
    readGuidance: () -> String? = { (app.applicationContext as? StarboxApplication)?.readFactoryGuidance() }
) :
    CarPlayLiveNavigation.Port, ServiceConnection {
    companion object {
        private const val API = "com.ecarx.sdk.openapi"
        private const val NAVIGATION = "ecarx.naviservice"
        private const val EAS = "com.ecarx.eas.framework.sdk.IEASFrameworkService"
        private const val RESULT = "com.ecarx.sdk.openapi.msg.SupportServiceRetMessage"
        private const val CLIENT = "com.ecarx.eas.mapsdk.IMapClientInterface"
        private const val LISTENER = "com.ecarx.eas.mapsdk.IMapEventListenerInterface"
        private const val CALLBACK = "com.ecarx.eas.mapsdk.IMapAPICallbackInterface"
        private const val READ_STATUS = "invokeNaviAPI"
        private const val REGISTER = "registerMapClient"
        private const val REMOVE = "unregisterMapClient"
        private val endpoint = ComponentName(API, "$API.support.v4.EASFrameworkService")

        @JvmStatic fun supported() =
            Build.MODEL == "P145" && Build.DEVICE == "IHU039G" && Build.VERSION.SDK_INT == 28

        @JvmStatic fun checkNavigation(context: Context): String = try {
            val port = open(context.applicationContext)
            try { port.inspectStatus() } finally { port.close() }
        } catch (e: Unavailable) {
            when (e.reason) {
                "SDK_VERSION" -> "当前原厂导航版本暂不支持"
                "GATEWAY_UNAVAILABLE" -> "未连接到原厂导航服务"
                else -> "原厂导航未返回有效状态"
            }
        } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
            "未找到原厂导航服务"
        } catch (e: SecurityException) {
            "车机未允许读取导航状态"
        } catch (e: RemoteException) {
            "原厂导航服务连接已断开"
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            "检查已中断"
        }

        fun open(app: Context): P145EasMapPort {
            val pm = app.packageManager
            val nav = pm.getPackageInfo(NAVIGATION, 0)
            if (nav.versionName != "2.5.0.ota7.(P145)(26052121)(5fcf81b)" ||
                pm.getPackageInfo(API, 0).versionName != "2.5.0.ota7.(normal)(26052121)(18ea91d)")
                throw Unavailable("SDK_VERSION")
            val port = P145EasMapPort(app, nav.applicationInfo!!.uid)
            try {
                port.bound = app.bindService(Intent().setComponent(endpoint), port, 0)
            } finally {
                if (!port.bound) app.unbindService(port)
            }
            if (!port.bound) throw Unavailable("GATEWAY_UNAVAILABLE")
            return port
        }
    }

    private val identity = app.packageName
    private val connected = CountDownLatch(1)
    private var bound = false
    private var advertised = false
    private var registered = false
    private var startRequested = false
    private var reportedUnknown = false
    private val idle = P145IdleConfirmation(readGuidance, SystemClock::elapsedRealtime)
    @Volatile private var closed = false
    @Volatile private var cancelled = false
    @Volatile private var disconnected = false
    @Volatile private var gateway: IBinder? = null
    @Volatile private var listener: IBinder? = null
    @Volatile private var current: Guide? = null

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        if (!closed && !disconnected && name == endpoint) gateway = service
        connected.countDown()
    }

    override fun onServiceDisconnected(name: ComponentName) {
        disconnected = true
        gateway = null
        connected.countDown()
        listener = null
        current = null
    }

    override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
    override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)

    private val client = object : Binder() {
        init { attachInterface(null, CLIENT) }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == IBinder.INTERFACE_TRANSACTION) return super.onTransact(code, data, reply, flags)
            if (closed || disconnected || Binder.getCallingUid() != navigationUid) return false
            data.enforceInterface(CLIENT)
            when (code) {
                3 -> listener = data.readStrongBinder()
                4, 18 -> { // cancelNavi, exitMap
                    cancelled = true
                    current = null
                }
                7 -> {
                    if (cancelled || data.readInt() != 1) return false
                    val id = P145MapMessage.guideRequest(data)
                    val callback = data.readStrongBinder() ?: return false
                    val guide = current?.currentAt(System.nanoTime())
                    send(callback, CALLBACK, if (guide == null) 2 else 1) {
                        writeInt(1)
                        if (guide == null) P145MapMessage.guideUnavailable(this, id)
                        else P145MapMessage.guide(this, guide, id)
                    }
                }
                else -> return false
            }
            return true
        }
    }

    private inline fun <T> parcel(use: Parcel.() -> T): T {
        val p = Parcel.obtain()
        return try { p.use() } finally { p.recycle() }
    }

    private fun <T> call(method: String, reason: String, decode: (Parcel) -> T): T {
        val service = gateway ?: throw Unavailable("GATEWAY_UNAVAILABLE")
        if (service.interfaceDescriptor != EAS) throw Unavailable("SDK_VERSION")
        val status = method == READ_STATUS
        val body = if (method == REMOVE) byteArrayOf() else parcel {
            if (status) P145MapMessage.statusRequest(this, identity)
            else P145MapMessage.registration(this, identity)
            marshall()
        }
        // Unregister takes the application's package as StringMsg field 1 in the attachment.
        val attachment = if (method == REMOVE) {
            val name = identity.toByteArray(Charsets.UTF_8)
            byteArrayOf(10, name.size.toByte()) + name
        } else byteArrayOf()
        val bytes = parcel {
            val request = this
            writeInterfaceToken(EAS)
            writeInt(1)
            writeString("navi")
            writeString(if (status) "master" else "mapapi")
            writeString(method)
            writeByteArray(body)
            writeByteArray(attachment)
            if (!status) writeStrongBinder(client)
            parcel {
                if (!service.transact(if (status) 4 else 6, request, this, 0)) throw Unavailable(reason)
                readException()
                if (readInt() != 1 || readInt() != 200) throw Unavailable(reason)
                readString()
                createByteArray()
                if (readString() != RESULT || readInt() != 200) throw Unavailable(reason)
                readString()
                createByteArray()?.takeIf { it.isNotEmpty() } ?: throw Unavailable(reason)
            }
        }
        return parcel {
            unmarshall(bytes, 0, bytes.size)
            setDataPosition(0)
            decode(this)
        }
    }

    private fun readStatus() = call(READ_STATUS, "STATUS_REJECTED") {
        P145MapMessage.status(it, identity)
    }

    /** Runs off the main thread. Unlike focus(), this must never register a map source. */
    fun inspectStatus(): String {
        if (!connected.await(3, TimeUnit.SECONDS) || disconnected) throw Unavailable("GATEWAY_UNAVAILABLE")
        var status = readStatus()
        fun checked() = idle.resolve(status.focus) {
            status = readStatus()
            status.focus
        }
        var focus = checked()
        if (focus == Focus.INITIALIZING && idle.awaitingSecondSample) {
            Thread.sleep(300L)
            status = readStatus()
            focus = checked()
        }
        val label = when (focus) {
            Focus.IDLE -> if (status.guide == -1) "车机两次确认无导航，地图未报告状态" else "原厂导航空闲"
            Focus.OWN -> "原厂已选中星匣"
            Focus.OTHER -> if (status.guide == -1) "车机已有导航，地图未报告状态" else "其他地图正在引导"
            Focus.INITIALIZING -> "地图未报告引导状态，无法确认空闲"
            else -> "原厂导航状态未确认"
        }
        return "$label（${status.guide}）"
    }

    override fun connectionTimeout() = when {
        gateway == null -> "GATEWAY_UNAVAILABLE"
        registered && listener == null -> "NO_LISTENER"
        else -> "STATUS_UNKNOWN"
    }

    override fun focus(): Focus {
        if (cancelled) return Focus.CANCELLED
        if (disconnected) throw Unavailable("GATEWAY_UNAVAILABLE")
        if (gateway == null) return Focus.CONNECTING
        val raw = readStatus().focus
        if (!reportedUnknown && raw == Focus.INITIALIZING) {
            reportedUnknown = true
            E02PlayDiagnostics.dailyState("STATUS_UNREPORTED")
        }
        // Once started only the map service can select this client. An idle sample never authorizes a turn.
        val owner = if (startRequested || registered && listener == null) raw
            else idle.resolve(raw) { readStatus().focus }
        if (cancelled) return Focus.CANCELLED
        if (disconnected) throw Unavailable("GATEWAY_UNAVAILABLE")
        if (owner.waitingForStatus) return if (registered) Focus.UNKNOWN else owner
        if (owner == Focus.OTHER) return owner
        if (!registered) {
            if (owner != Focus.IDLE) return owner
            if (raw == Focus.INITIALIZING) E02PlayDiagnostics.dailyState("IDLE_CONFIRMED")
            StarboxMapService.discoverable(app, true)
            advertised = true
            call(REGISTER, "REGISTER_REJECTED") { P145MapMessage.confirmRegistration(it, identity) }
            registered = true
            E02PlayDiagnostics.dailyState("REGISTERED")
            return Focus.CONNECTING
        }
        val events = listener ?: return Focus.CONNECTING
        if (!events.isBinderAlive || events.interfaceDescriptor != LISTENER) throw Unavailable("NO_LISTENER")
        return owner
    }

    private fun send(service: IBinder, descriptor: String, code: Int, write: Parcel.() -> Unit) = parcel {
        writeInterfaceToken(descriptor)
        write()
        if (!service.transact(code, this, null, IBinder.FLAG_ONEWAY))
            throw RemoteException("Map event unavailable")
    }

    private fun event(code: Int, write: Parcel.() -> Unit) =
        send(listener ?: throw Unavailable("NO_LISTENER"), LISTENER, code, write)

    override fun start() {
        startRequested = true
        event(2) { writeInt(16) }
    }

    override fun invalidateGuide() { current = null }

    override fun guidance(value: Guide) {
        if (cancelled) throw Unavailable("YIELDED")
        event(5) {
            writeInt(1)
            P145MapMessage.guide(this, value)
        }
        current = value
    }

    override fun lanes(icons: List<Int>) = event(16) {
        writeInt(1)
        P145MapMessage.lanes(this, icons)
    }

    override fun end(arrived: Boolean) {
        current = null
        when (readStatus().focus) {
            Focus.OTHER -> return
            Focus.OWN, Focus.IDLE -> Unit
            else -> throw Unavailable("RELEASE_FAILED")
        }
        try {
            try {
                lanes(emptyList())
            } finally {
                event(41) {
                    writeInt(1)
                    P145MapMessage.end(this, arrived)
                }
            }
        } finally {
            event(2) { writeInt(17) }
        }
    }

    override fun close() {
        closed = true
        current = null
        try {
            if (registered || listener != null)
                call(REMOVE, "RELEASE_FAILED", P145MapMessage::confirmRemoval)
        } finally {
            listener = null
            try {
                if (advertised) StarboxMapService.discoverable(app, false)
            } finally {
                if (bound) app.unbindService(this)
            }
        }
    }
}
