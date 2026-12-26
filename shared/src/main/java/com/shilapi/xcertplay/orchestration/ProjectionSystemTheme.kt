package com.shilapi.xcertplay.orchestration

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import java.io.Closeable
import java.util.concurrent.Executor

/** Follows the application configuration for as long as the embedded projection owns a session. */
internal class ProjectionSystemTheme<Session : Any>(
    private val application: Context,
    private val commands: Executor,
    private val activeSession: () -> Session?,
    private val send: (Session, Boolean, String) -> Unit,
) : ComponentCallbacks, Closeable {
    private class Request<Session>(val session: Session, val night: Boolean)

    @Volatile private var started = false
    @Volatile private var requested: Request<Session>? = null
    private var lastReportedNight: Boolean? = null

    @Synchronized
    fun start() {
        if (started) return
        started = true
        application.registerComponentCallbacks(this)
        refresh("projection-start")
    }

    override fun onConfigurationChanged(config: Configuration) {
        refresh("application-configuration", config.uiMode)
    }

    override fun onLowMemory() = Unit

    @Synchronized
    fun refresh(source: String, uiMode: Int = application.resources.configuration.uiMode) {
        if (!started) return
        when (uiMode and Configuration.UI_MODE_NIGHT_MASK) {
            Configuration.UI_MODE_NIGHT_YES -> lastReportedNight = true
            Configuration.UI_MODE_NIGHT_NO -> lastReportedNight = false
        }
        val session = activeSession()
        if (session == null) {
            requested = null
            return
        }
        val night = lastReportedNight ?: return
        val previous = requested
        if (previous?.session === session && previous.night == night) return

        val update = Request(session, night)
        requested = update
        commands.execute {
            if (requested === update && activeSession() === session) send(session, night, source)
        }
    }

    @Synchronized
    override fun close() {
        if (!started) return
        started = false
        application.unregisterComponentCallbacks(this)
        requested = null
        lastReportedNight = null
    }
}
