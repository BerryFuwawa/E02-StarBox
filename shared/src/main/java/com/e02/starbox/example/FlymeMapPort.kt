package com.e02.starbox.example

import android.app.Application
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.IBinder
import com.e02.starbox.example.CarPlayLiveNavigation.Focus
import com.e02.starbox.example.CarPlayLiveNavigation.Guide
import com.e02.starbox.example.CarPlayLiveNavigation.Unavailable
import java.lang.reflect.Proxy

/** Reset any map registration left by a previous process before handling a new route. */
open class StarboxApplication : Application() {
    /** The embedded host can supply a read-only snapshot through its authorized service. */
    open fun readFactoryGuidance(): String? = null

    override fun onCreate() {
        super.onCreate()
        StarboxMapService.discoverable(this, false)
    }
}

/** P145 map discovery. A start intent never supplies directions or starts a phone connection. */
class StarboxMapService : Service() {
    companion object {
        // P145 also reads ServiceInfo.enabled, which reflects the manifest on Android 9.
        fun discoverable(app: Context, enabled: Boolean) {
            val component = ComponentName(app.packageName, StarboxMapService::class.java.name)
            val pm = app.packageManager
            val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            if (pm.getComponentEnabledSetting(component) != state)
                pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
        }
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        stopSelfResult(startId)
        return START_NOT_STICKY
    }
}

/** Uses only classes visible to this application through the optional system SDK. */
internal class FlymeMapPort(private val app: Context,
    private val loader: ClassLoader = FlymeMapPort::class.java.classLoader!!
) : CarPlayLiveNavigation.Port {
    private val identity = app.packageName
    private val vendor = identity.hashCode()
    private val map = api("MapAPI")
    private val nav = api("NaviAPI")
    private val readyType = type("com.ecarx.eas.sdk.ECarXApiClient\$Callback")
    private val model = type("com.ecarx.sdk.navi.model.base.NaviBaseModel")
    private val error = type("com.ecarx.sdk.navi.model.base.NaviErrorModel")
    private val mapInfo = type(MAP + "model.MapClientInfo")
    private val listener = type(MAP + "interfaces.IMapEventListener")
    private val callback = type(MAP + "interfaces.IMapAPICallback")
    private val guideType = type(MAP + "model.response.GuidingInfoModel")
    private val lanesType = type(MAP + "model.response.LanesInfo")
    private val endType = type(MAP + "model.response.GuideStateModel")
    private val itemType = type(MAP + "model.base.LaneItem")
    private val clients = java.lang.reflect.Array.newInstance(type(MAP + "interfaces.IBaseMapClient"), 1)
    private var initialized = false
    private var registering = false
    @Volatile private var mapReady = false
    @Volatile private var navReady = false
    @Volatile private var closed = false
    @Volatile private var cancelled = false
    @Volatile private var events: Any? = null
    @Volatile private var current: Any? = null

    private fun type(name: String) = Class.forName(name, false, loader)
    private fun api(name: String) = type("com.ecarx.eas.framework.sdk.navi." + name)
        .getMethod("get", Context::class.java).invoke(null, app) ?: throw Unavailable("NO_SDK")

    private fun proxy(kind: Class<*>, call: (String, Array<out Any?>) -> Any?): Any =
        Proxy.newProxyInstance(kind.classLoader, arrayOf(kind)) { self, method, args ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(self)
                "equals" -> self === args?.firstOrNull()
                "toString" -> identity
                else -> call(method.name, args ?: emptyArray())
            }
        }

    private fun init(api: Any, ready: (Boolean) -> Unit) {
        val bridge = proxy(readyType) { name, args ->
            if (!closed && name == "onAPIReady") ready(args.firstOrNull() == true)
            null
        }
        api.javaClass.getMethod("init", Context::class.java, readyType).invoke(api, app, bridge)
    }

    private fun handle(name: String, args: Array<out Any?>): Any? {
        if (name == "setMapEventListener") {
            if (!closed) events = args.firstOrNull()
            return null
        }
        if (name == "cancelNavi" || name == "exitMap") cancelled = true
        val receiver = args.lastOrNull()?.takeIf(callback::isInstance)
        val info = current
        if (name == "getGuideInfo" && info != null && receiver != null && !closed && !cancelled) {
            callback.getMethod("onSuccess", model).invoke(receiver, info)
        } else if (receiver != null || name == "invokeMapAPI") {
            val request = args.firstOrNull()?.takeIf(model::isInstance) ?: model.getConstructor().newInstance()
            val failure = error.getConstructor(model).newInstance(request)
            error.getMethod("setErrorCode", INT).invoke(failure, -1000)
            if (receiver == null) return failure
            callback.getMethod("onFail", error).invoke(receiver, failure)
        }
        return null
    }

    private fun register() {
        val source = mapInfo.getConstructor().newInstance()
        model.getMethod("setPackageName", String::class.java).invoke(source, identity)
        java.lang.reflect.Array.set(clients, 0, proxy(type(MAP + "interfaces.IMapClient"), ::handle))
        val register = map.javaClass.getMethod("registerMapClient", mapInfo, clients.javaClass)
        StarboxMapService.discoverable(app, true)
        registering = true
        val result = register.invoke(map, source, clients)
        if (!mapInfo.isInstance(result) || model.getMethod("getPackageName").invoke(result) != identity ||
            model.getMethod("getMapVendor").invoke(result) != vendor) throw Unavailable("REGISTER_REJECTED")
        E02PlayDiagnostics.dailyState("REGISTERED")
    }

    override fun focus(): Focus {
        if (!initialized) {
            initialized = true
            init(map) { mapReady = it }
            init(nav) { navReady = it }
        }
        if (cancelled) return Focus.CANCELLED
        if (!mapReady || !navReady) return Focus.CONNECTING
        val focus = readFocus()
        if (focus.waitingForStatus) return if (registering) Focus.UNKNOWN else focus
        if (focus != Focus.IDLE && !registering || focus == Focus.OTHER) return focus
        if (!registering) {
            register()
            return Focus.CONNECTING
        }
        return if (events == null) Focus.CONNECTING else focus
    }

    private fun readFocus(): Focus {
        val result = nav.javaClass.getMethod("getNaviStatus").invoke(nav) ?: return Focus.UNCONFIRMED
        if (error.isInstance(result)) throw Unavailable("STATUS_REJECTED")
        val status = result.javaClass.getMethod("getNaviStatus").invoke(result) ?: return Focus.UNCONFIRMED
        val state = status.javaClass.getMethod("getGuideStatus").invoke(status)
        val owner = status.javaClass.getMethod("getGuideStatusVendor").invoke(status)
        return when (state) {
            -1 -> Focus.INITIALIZING
            0, 1 -> if (owner == vendor) Focus.OWN else Focus.OTHER
            2, 3 -> Focus.IDLE
            else -> Focus.UNCONFIRMED
        }
    }

    private fun event(name: String, parameter: Class<*>, value: Any) {
        val target = events ?: throw Unavailable("NO_LISTENER")
        listener.getMethod(name, parameter).invoke(target, value)
    }

    override fun start() = event("onMapStatusChanged", INT, 16)

    override fun invalidateGuide() { current = null }

    override fun guidance(value: Guide) {
        val info = guideType.getConstructor().newInstance()
        guideType.getMethod("setGuideType", INT).invoke(info, 0)
        guideType.getMethod("setTurnIconId", INT).invoke(info, value.turn)
        guideType.getMethod("setNextTurnDistance", INT).invoke(info, value.metres)
        guideType.getMethod("setCurrentRoadName", String::class.java).invoke(info, value.currentRoad)
        guideType.getMethod("setNextRoadName", String::class.java).invoke(info, value.nextRoad)
        value.remaining?.let { guideType.getMethod("setRemainDistance", INT).invoke(info, it) }
        event("onGuideInfoChanged", guideType, info)
        current = info
    }

    override fun lanes(icons: List<Int>) {
        val row = lanesType.getConstructor().newInstance()
        val items = icons.mapIndexed { index, icon ->
            val lane = itemType.getConstructor().newInstance()
            itemType.getMethod("setLaneIndex", INT).invoke(lane, index)
            itemType.getMethod("setLaneIconId", INT).invoke(lane, icon)
            lane
        }
        lanesType.getMethod("setLaneItemList", List::class.java).invoke(row, items)
        lanesType.getMethod("setLanesEnabled", Boolean::class.javaPrimitiveType).invoke(row, items.isNotEmpty())
        event("onLanesInfoChanged", lanesType, row)
    }

    override fun end(arrived: Boolean) {
        current = null
        if (readFocus() == Focus.OTHER) return
        try {
            try {
                lanes(emptyList())
            } finally {
                val state = endType.getConstructor().newInstance()
                endType.getMethod("setState", INT).invoke(state, if (arrived) 2 else 1)
                event("onGuideEndChanged", endType, state)
            }
        } finally {
            event("onMapStatusChanged", INT, 17)
        }
    }

    override fun close() {
        closed = true
        current = null
        events = null
        try {
            if (registering) {
                try {
                    map.javaClass.getMethod("unregisterMapClient", clients.javaClass).invoke(map, clients)
                } finally {
                    StarboxMapService.discoverable(app, false)
                }
            }
        } finally {
            try {
                map.javaClass.getMethod("release").invoke(map)
            } finally {
                nav.javaClass.getMethod("release").invoke(nav)
            }
        }
    }

    companion object {
        private const val MAP = "com.ecarx.eas.mapsdk."
        private val INT = Integer.TYPE
    }
}
