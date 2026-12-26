package com.shilapi.xcertplay.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.shilapi.xcertplay.compat.AudioFocusRequestCompat

/** The attributes the navigation renderer plays with, for a focus request made before its track exists. */
internal fun navigationRouteAttributes(navigationChannel: Int, context: Context? = null): AudioAttributes =
    LegacyAudioFallback.attributes(navigationChannel)
        ?: NavigationAudioRoute.automaticNavigationAttributes(if (navigationChannel == 0) context else null)

/** One temporary request per spoken burst, shared by all navigation tracks of this sink. */
internal class NavigationPromptFocus(
    context: Context?,
    private val promptFocusEnabled: Boolean,
    private val audioFocusEnabled: Boolean,
    private val attributes: () -> AudioAttributes,
    private val report: (String) -> Unit = {},
    private val releaseDelayMillis: Long = RELEASE_DELAY_MILLIS,
    private val timeoutMillis: Long = TIMEOUT_MILLIS,
    private val trackPrompts: Boolean = false,
) {
    private val manager = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        runCatching { report("Audio: navigation prompt focus change=$change") }
    }
    private var request: AudioFocusRequestCompat? = null
    private var pendingRelease: Runnable? = null
    private var skipReported = false
    private var closed = false
    private var playbackUntil = 0L
    private var priorityVoices = 0

    @Synchronized fun beginPriorityVoice() {
        priorityVoices++
        playbackUntil = 0L
        release("priority voice")
    }

    @Synchronized fun endPriorityVoice() { priorityVoices-- }

    /** A playing P145 track is enough even without a duck/unduck pair. Only the first
     * frame of a prompt may request focus. Further writes just extend the buffered tail. */
    @Synchronized
    fun onPlayback(bufferedMillis: Long) {
        if (closed || !trackPrompts || priorityVoices > 0 || NavigationPlayback.snapshot().priorityVoiceActive) return
        val now = android.os.SystemClock.uptimeMillis()
        val newPrompt = now >= playbackUntil
        playbackUntil = maxOf(playbackUntil, now + bufferedMillis + releaseDelayMillis)
        if (!newPrompt) return
        val manager = manager ?: return
        if (request == null && !requestFocus(manager)) return
        scheduleRelease("playback", playbackUntil - now)
    }

    @Synchronized
    fun onDuck() {
        if (closed || priorityVoices > 0 || !promptFocusEnabled) return
        if (!audioFocusEnabled) {
            if (!skipReported) {
                skipReported = true
                runCatching { report("Audio: navigation prompt focus skipped audioFocus=off") }
            }
            return
        }
        val manager = manager ?: return
        if (request == null && !requestFocus(manager)) return
        // Each duck restarts the timeout, and a duck right after an unduck keeps the same request.
        scheduleRelease("timeout", timeoutMillis)
    }

    /** The prompt's last audio is still in DiPlay's buffers when the iPhone sends unduckAudio. */
    @Synchronized
    fun onUnduck() {
        if (closed || request == null) return
        scheduleRelease("unduck", releaseDelayMillis)
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        release("closed")
    }

    private fun requestFocus(manager: AudioManager): Boolean {
        val routeAttributes = attributes()
        val next = AudioFocusRequestCompat(
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, routeAttributes, listener, handler,
        )
        val result = runCatching { next.request(manager) }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        val granted = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted) request = next else runCatching { next.abandon(manager) }
        if (trackPrompts) NavigationAudioRoute.focusRequested(granted, report)
        val line = "Audio: navigation prompt focus requested gain=${AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK} " +
            "usage=${routeAttributes.usage} contentType=${routeAttributes.contentType} granted=$result"
        Log.i(TAG, line)
        runCatching { report(line) }
        return granted
    }

    private fun scheduleRelease(reason: String, delayMillis: Long) {
        cancelRelease()
        val task = object : Runnable {
            override fun run() {
                synchronized(this@NavigationPromptFocus) {
                    if (pendingRelease === this) {
                        val remaining = playbackUntil - android.os.SystemClock.uptimeMillis()
                        if (remaining > 0) handler.postDelayed(this, remaining) else release(reason)
                    }
                }
            }
        }
        pendingRelease = task
        handler.postDelayed(task, delayMillis)
    }

    private fun cancelRelease() {
        pendingRelease?.let(handler::removeCallbacks)
        pendingRelease = null
    }

    private fun release(reason: String) {
        cancelRelease()
        val held = request ?: return
        request = null
        val result = manager?.let { runCatching { held.abandon(it) }.getOrNull() }
        if (trackPrompts) NavigationAudioRoute.focusReleased(result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED, report)
        val line = "Audio: navigation prompt focus released reason=$reason result=$result"
        Log.i(TAG, line)
        runCatching { report(line) }
    }

    internal companion object {
        const val TAG = "DiPlay-AudioFocus"
        /** Covers the playout delay after unduckAudio and joins back-to-back prompts. */
        const val RELEASE_DELAY_MILLIS = 1_000L
        /** Longest hold without unduckAudio; reported prompts lasted up to about 15 s. */
        const val TIMEOUT_MILLIS = 30_000L
    }
}
