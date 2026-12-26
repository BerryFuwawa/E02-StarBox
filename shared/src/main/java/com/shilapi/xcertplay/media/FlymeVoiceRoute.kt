package com.shilapi.xcertplay.media

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRouting

/** One playing P145 track. An accepted preference and the observed output are independent. */
internal class FlymeVoiceRoute(
    private val context: Context,
    private val channel: AudioChannel,
    private val report: (String) -> Unit,
) {
    private var previous: String? = null
    private var retried = false

    private val target = when (channel) {
        AudioChannel.PHONE -> "bus1_PHONE"
        AudioChannel.ASSISTANT -> "bus2_VR"
        else -> null
    }
    val label = if (channel == AudioChannel.ASSISTANT) "Flyme assistant" else "Flyme call"

    fun prefer(track: AudioRouting) {
        if (target == null) {
            NavigationAudioRoute.preferFlymeBus(context, track, report)
            return
        }
        val accepted = try {
            val device = context.getSystemService(AudioManager::class.java)
                ?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull {
                    it.isSink && it.type == AudioDeviceInfo.TYPE_BUS && it.address == target
                }
            device != null && track.setPreferredDevice(device)
        } catch (_: RuntimeException) {
            false
        }
        report(if (accepted) "$label: preferred" else "$label: system")
    }

    @Synchronized
    fun observe(track: AudioRouting, device: AudioDeviceInfo?) {
        if (device == null) return
        val bus = if (device.type == AudioDeviceInfo.TYPE_BUS) device.address else ""
        if (target != null) {
            val event = when (bus) {
                target -> if (channel == AudioChannel.PHONE) "Flyme call: phone" else "Flyme assistant: vr"
                "bus0_MEDIA" -> "$label: media"
                else -> "$label: other"
            }
            if (previous != event) {
                previous = event
                report(event)
            }
        }
        // A preferred device may be accepted before play(), yet the live track stays on media.
        // Retry once on that specific mismatch. Never move a Bluetooth or external output.
        if (bus == (target ?: "bus4_NAV_GUIDANCE")) {
            retried = false
            return
        }
        if (retried || bus != "bus0_MEDIA") return
        retried = true
        prefer(track)
    }
}
