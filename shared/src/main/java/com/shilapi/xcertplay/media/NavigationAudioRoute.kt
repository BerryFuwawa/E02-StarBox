package com.shilapi.xcertplay.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.media.AudioRouting

/** Classify only the route reported by Android for the playing navigation track. */
object NavigationAudioRoute {
    private const val FLYME_NAVIGATION_BUS = "bus4_NAV_GUIDANCE"
    private const val PREFIX = "Navigation audio route: "

    private enum class State {
        STARTED, NAVIGATION_BUS, MEDIA_BUS, OTHER_BUS, OTHER_OUTPUT,
        FOCUS_GRANTED, FOCUS_DENIED, FOCUS_RELEASED, FOCUS_RELEASE_FAILED,
        PREFERRED_BUS_ACCEPTED, PREFERRED_BUS_REJECTED, PREFERRED_BUS_UNAVAILABLE,
    }

    @JvmStatic
    fun event(message: String): String? = when (message) {
        "Flyme assistant: preferred" -> "SIRI_AUDIO_PREFERRED"
        "Flyme assistant: system" -> "SIRI_AUDIO_SYSTEM"
        "Flyme assistant: focus granted" -> "SIRI_AUDIO_FOCUS_GRANTED"
        "Flyme assistant: focus denied" -> "SIRI_AUDIO_FOCUS_DENIED"
        "Flyme assistant: started" -> "SIRI_AUDIO_STARTED"
        "Flyme assistant: vr" -> "SIRI_AUDIO_VR_BUS"
        "Flyme assistant: media" -> "SIRI_AUDIO_MEDIA_BUS"
        "Flyme assistant: other" -> "SIRI_AUDIO_OTHER_OUTPUT"
        "Flyme assistant: closed" -> "SIRI_AUDIO_CLOSED"
        "Flyme call: preferred" -> "CALL_AUDIO_PREFERRED"
        "Flyme call: system" -> "CALL_AUDIO_SYSTEM"
        "Flyme call: focus granted" -> "CALL_AUDIO_FOCUS_GRANTED"
        "Flyme call: focus denied" -> "CALL_AUDIO_FOCUS_DENIED"
        "Flyme call: started" -> "CALL_AUDIO_STARTED"
        "Flyme call: phone" -> "CALL_AUDIO_PHONE_BUS"
        "Flyme call: media" -> "CALL_AUDIO_MEDIA_BUS"
        "Flyme call: other" -> "CALL_AUDIO_OTHER_OUTPUT"
        "Flyme call: closed" -> "CALL_AUDIO_CLOSED"
        "Flyme call: mic ready" -> "CALL_AUDIO_MIC_READY"
        "Flyme call: mic failed" -> "CALL_AUDIO_MIC_FAILED"
        else -> State.entries.firstOrNull { message == PREFIX + it.name }?.let { "NAV_AUDIO_${it.name}" }
    }

    @JvmStatic
    fun routeMessage(type: Int, address: String): String {
        val state = if (type != AudioDeviceInfo.TYPE_BUS) State.OTHER_OUTPUT else when (address) {
            FLYME_NAVIGATION_BUS -> State.NAVIGATION_BUS
            "bus0_MEDIA" -> State.MEDIA_BUS
            else -> State.OTHER_BUS
        }
        return PREFIX + state.name
    }

    @JvmStatic
    fun listener(report: (String) -> Unit): AudioRouting.OnRoutingChangedListener = listener({ true }, report)

    @JvmStatic
    fun listener(active: () -> Boolean, report: (String) -> Unit): AudioRouting.OnRoutingChangedListener {
        val lock = Any()
        var previous: String? = null
        return AudioRouting.OnRoutingChangedListener { routing ->
            synchronized(lock) {
                val device = runCatching { if (active()) routing.routedDevice else null }.getOrNull()
                    ?: return@synchronized
                val current = routeMessage(device.type, device.address)
                if (current != previous) {
                    previous = current
                    report(current)
                }
            }
        }
    }

    fun automaticNavigationAttributes(context: Context?): AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(if (isFlymeHeadUnit(context)) AudioAttributes.CONTENT_TYPE_UNKNOWN
            else AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    fun isFlymeHeadUnit(context: Context?): Boolean =
        context?.packageName == "com.e02.rootconsole" && Build.MODEL == "P145" &&
            Build.DEVICE == "IHU039G" && Build.VERSION.SDK_INT == 28

    // A false result can be retried when the device becomes available; null means the car does not use this path.
    fun preferFlymeBus(context: Context?, track: AudioRouting, report: (String) -> Unit): Boolean? {
        if (context == null || !isFlymeHeadUnit(context)) return null

        val state = try {
            val manager = context.getSystemService(AudioManager::class.java)
            val bus = manager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull {
                it.isSink && it.type == AudioDeviceInfo.TYPE_BUS && it.address == FLYME_NAVIGATION_BUS
            }
            when {
                bus == null -> State.PREFERRED_BUS_UNAVAILABLE
                track.setPreferredDevice(bus) -> State.PREFERRED_BUS_ACCEPTED
                else -> State.PREFERRED_BUS_REJECTED
            }
        } catch (_: RuntimeException) {
            State.PREFERRED_BUS_REJECTED
        }
        report(PREFIX + state.name)
        return state == State.PREFERRED_BUS_ACCEPTED
    }

    internal fun focusRequested(granted: Boolean, report: (String) -> Unit) =
        report(PREFIX + (if (granted) State.FOCUS_GRANTED else State.FOCUS_DENIED).name)

    internal fun focusReleased(released: Boolean, report: (String) -> Unit) =
        report(PREFIX + (if (released) State.FOCUS_RELEASED else State.FOCUS_RELEASE_FAILED).name)

    internal fun started(report: (String) -> Unit) = report(PREFIX + State.STARTED.name)
}
