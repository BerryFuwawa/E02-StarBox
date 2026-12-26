package com.shilapi.xcertplay

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import com.e02.starbox.example.E02PlayDiagnostics
import com.geely.lib.oneosapi.input.IInputListener
import com.geely.lib.oneosapi.input.IInputManager
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.network.GeelyHeadUnit
import com.shilapi.xcertplay.orchestration.CarPlayController

internal object GeelyWheelKeys {
    private val handler = Handler(Looper.getMainLooper())
    private var session: GeelyWheelSession? = null
    private var owner: CarPlayController? = null

    fun start(context: Context, controller: CarPlayController, voiceOnly: Boolean = false) {
        if (!GeelyHeadUnit.detected && !StarboxCarPlay.embedded(context)) return
        val app = context.applicationContext
        handler.post {
            if (owner === controller) return@post
            session?.close()
            owner = controller
            session = GeelyWheelSession(app, handler,
                { AirPlayPersistence.loadCarBluetoothAudio(app) },
                { index -> CarPlayMediaKeys.onExternalMediaKey(controller, index) },
                { onWritten -> CarPlayMediaKeys.onExternalSiriKey(controller, onWritten) },
                E02PlayDiagnostics::recordWheel, voiceOnly).also { it.open() }
        }
    }

    fun stop() {
        handler.post {
            session?.close()
            session = null
            owner = null
        }
    }
}

/** Owns the ordinary input subscription for a single projection, on the main handler. */
internal class GeelyWheelSession(
    private val context: Context,
    private val handler: Handler,
    private val bluetoothAudio: () -> Boolean,
    private val media: (Int) -> Unit,
    private val siri: ((Boolean) -> Unit) -> Boolean,
    private val report: (String) -> Unit,
    private val voiceOnly: Boolean = false,
) {
    private var connection: Connection? = null
    private var closed = false
    private var consecutiveRetries = 0

    fun open() {
        if (closed || connection != null) return
        val next = Connection()
        connection = next
        val service = Intent().setComponent(ComponentName("com.geely.inputservice", "com.geely.inputservice.InputService"))
        try {
            if (!context.bindService(service, next, Context.BIND_AUTO_CREATE)) {
                failed(next, "WHEEL_SERVICE_UNAVAILABLE")
            }
        } catch (_: SecurityException) {
            failed(next, "WHEEL_BIND_DENIED")
        }
    }

    fun close() {
        closed = true
        connection?.let { retire(it) }
    }

    private fun retire(old: Connection) {
        connection = null
        val registered = old.listener
        old.listener = null
        if (registered != null) {
            try {
                old.manager?.unregisterListener(registered, context.packageName)
            } catch (_: RemoteException) {
                // A stopped input service has already lost the registration.
            } catch (_: SecurityException) {
                report("WHEEL_UNREGISTER_DENIED")
            }
        }
        try {
            context.unbindService(old)
        } catch (_: IllegalArgumentException) {
            // Some firmware does not keep a dispatcher after denying the bind.
        }
    }

    private fun failed(old: Connection, reason: String, reconnect: Boolean = false) {
        if (connection !== old) return
        retire(old)
        report(reason)
        if (reconnect && consecutiveRetries < 2) {
            consecutiveRetries++
            handler.postDelayed(::open, 3_000)
        }
    }

    private inner class Connection : ServiceConnection {
        var manager: IInputManager? = null
        var listener: IInputListener? = null

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            if (connection !== this) return
            val input = IInputManager.Stub.asInterface(service)
            val useVoiceOnly = voiceOnly || bluetoothAudio()
            val codes = GeelyWheelKeyCodes.registeredCodes(useVoiceOnly)
            val candidate = object : IInputListener.Stub() {
                override fun onKeyCodeEvent(keyCode: Int, event: Int, softKeyFunction: Int) {}
                override fun onHoldingPressStarted(keyCode: Int, softKeyFunction: Int) {}
                override fun onHoldingPressStopped(keyCode: Int, softKeyFunction: Int) {}
                override fun onDoubleClick(keyCode: Int, softKeyFunction: Int) {}

                override fun onShortClick(keyCode: Int, softKeyFunction: Int) {
                    handler.post {
                        if (listener !== this || keyCode !in codes || bluetoothAudio()) return@post
                        when (keyCode) {
                            GeelyWheelKeyCodes.KEY_PLAY_PAUSE -> dispatch("WHEEL_PLAY_PAUSE", CarPlayMediaButton.PLAY_PAUSE)
                            GeelyWheelKeyCodes.KEY_NEXT -> dispatch("WHEEL_NEXT", CarPlayMediaButton.NEXT)
                            GeelyWheelKeyCodes.KEY_PREVIOUS -> dispatch("WHEEL_PREVIOUS", CarPlayMediaButton.PREVIOUS)
                        }
                    }
                }

                override fun onLongPressTriggered(keyCode: Int, softKeyFunction: Int) {
                    handler.post {
                        if (listener !== this || keyCode != GeelyWheelKeyCodes.KEY_VOICE_ASSIST) return@post
                        val queued = siri { written ->
                            report(if (written) "WHEEL_SIRI_SENT" else "WHEEL_SIRI_NOT_SENT")
                        }
                        if (!queued) report("WHEEL_SIRI_NOT_SENT")
                    }
                }
            }
            try {
                input.registerListener(candidate, context.packageName, codes)
            } catch (_: SecurityException) {
                failed(this, "WHEEL_REGISTER_DENIED")
                return
            } catch (_: RemoteException) {
                failed(this, "WHEEL_REGISTER_FAILED", reconnect = true)
                return
            }
            manager = input
            listener = candidate
            consecutiveRetries = 0
            report(if (useVoiceOnly) "WHEEL_VOICE_ONLY" else "WHEEL_REGISTERED")
        }

        private fun dispatch(event: String, index: Int) {
            report(event)
            media(index)
        }

        override fun onNullBinding(name: ComponentName) = failed(this, "WHEEL_SERVICE_UNAVAILABLE")

        override fun onServiceDisconnected(name: ComponentName) =
            failed(this, "WHEEL_DISCONNECTED", reconnect = true)

        override fun onBindingDied(name: ComponentName) =
            failed(this, "WHEEL_DISCONNECTED", reconnect = true)
    }
}
