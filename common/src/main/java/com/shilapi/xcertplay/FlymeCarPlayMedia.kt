package com.shilapi.xcertplay

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.DeadObjectException
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.os.SystemClock
import com.e02.starbox.example.E02PlayDiagnostics
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.media.CarPlayNowPlaying
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Connects the phone's media session to P145's native card and steering controls. */
internal class FlymeCarPlayMedia private constructor(
    private val app: Context,
    private val mediaUid: Int,
    private val transport: (Int) -> Unit,
) : ServiceConnection {
    companion object {
        private const val FACTORY_MEDIA_PACKAGE = "ecarx.xsf.mediacenter"
        @Volatile private var active: FlymeCarPlayMedia? = null
        @JvmStatic fun cardStatus(): String = active?.let {
            when {
                it.closed -> "已释放"
                it.reconnecting -> "正在重连"
                it.unavailable -> "未接入"
                it.yielded -> "其他音源"
                it.focusOwner != null && it.cardReady -> "已接入"
                it.attempted -> "等待回执"
                else -> "等待播放"
            }
        } ?: "等待播放"
        @JvmStatic fun controlsStatus(): String = active?.let {
            if (it.focusOwner != null && !it.closed) "已接管" else "未接管"
        } ?: "未接管"
        private const val FACTORY_MEDIA_VERSION = "2.5.0.ota7.(e02)(26052121)(565a773)"
        private val worker = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "starbox-flyme-media").apply { isDaemon = true }
        }

        private fun endpoint() = Intent().setComponent(ComponentName(
            "com.ecarx.sdk.openapi", "com.ecarx.sdk.openapi.support.v4.EASFrameworkService"))

        @Suppress("DEPRECATION")
        private fun supportedMediaUid(context: Context): Int? {
            if (!StarboxCarPlay.embedded(context) || Build.MODEL != "P145" ||
                Build.DEVICE != "IHU039G" || Build.VERSION.SDK_INT != 28) return null
            val media = try {
                context.packageManager.getPackageInfo(FACTORY_MEDIA_PACKAGE, 0)
            } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                return null
            }
            return if (media.versionName == FACTORY_MEDIA_VERSION) media.applicationInfo?.uid else null
        }

        fun create(context: Context, transport: (Int) -> Unit): FlymeCarPlayMedia? {
            val uid = supportedMediaUid(context) ?: return null
            return FlymeCarPlayMedia(context.applicationContext, uid, transport).also { active = it }
        }

        /** Called off the UI thread. No music registration, focus change or source update. */
        @JvmStatic fun checkSources(context: Context): String {
            val app = context.applicationContext
            if (supportedMediaUid(app) == null) return "当前版本不支持检查原厂音乐"
            val connected = CountDownLatch(1)
            val connection = object : ServiceConnection {
                @Volatile var gateway: IBinder? = null
                override fun onServiceConnected(name: ComponentName, service: IBinder) {
                    gateway = service
                    connected.countDown()
                }
                override fun onServiceDisconnected(name: ComponentName) {
                    gateway = null
                    connected.countDown()
                }
                override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)
                override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
            }
            try {
                if (!app.bindService(endpoint(), connection, 0)) return "原厂媒体服务尚未连接"
                try {
                    if (!connected.await(3, TimeUnit.SECONDS)) return "等待原厂媒体服务超时"
                    val gateway = connection.gateway ?: return "原厂媒体服务连接已断开"
                    val config = FlymeMediaPort.readCatalog(gateway) ?: return "原厂未返回音源列表"
                    return FlymeSourceCatalog(app.packageName, 0).describe(config)
                } finally {
                    app.unbindService(connection)
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return "检查已中断"
            } catch (_: SecurityException) {
                return "车机未允许读取音源列表"
            } catch (_: RemoteException) {
                return "原厂媒体服务暂时未返回列表"
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private data class Card(val info: CarPlayNowPlaying, val bitmap: android.graphics.Bitmap?,
                            val base: Long? = info.elapsedMillis, val since: Long = SystemClock.elapsedRealtime()) {
        fun position(now: Long): Long? {
            val offset = base ?: return null
            val elapsed = offset + if (info.playing) (now - since).coerceAtLeast(0L) else 0L
            return elapsed.coerceAtMost(info.durationMillis?.takeIf { it > 0L } ?: Long.MAX_VALUE)
        }

        fun withUpdate(next: CarPlayNowPlaying, image: android.graphics.Bitmap?): Card {
            val now = SystemClock.elapsedRealtime()
            val changedSong = !info.title.isNullOrBlank() && next.title != info.title
            val offset = when {
                next.elapsedMillis != info.elapsedMillis -> next.elapsedMillis
                changedSong -> 0L
                else -> position(now)
            }
            return Card(next, image, offset, now)
        }
    }
    @Volatile private var card = Card(CarPlayNowPlaying(), null)
    private val track get() = card.info
    val playing get() = track.playing
    private val art = FlymeCardArt(app)
    private val sourceCatalog = FlymeSourceCatalog(app.packageName, app.applicationInfo.icon)
    private var publishedCover: android.net.Uri? = null
    @Volatile private var closed = false
    @Volatile private var focusOwner: FlymeMediaPresses? = null
    val controls get() = if (closed) null else focusOwner
    @Volatile private var yielded = false
    @Volatile private var handoff: Any? = null
    private var awaitingOwner = false
    private var phonePaused = false
    var musicOwnershipChanged: ((Boolean, () -> Boolean) -> Unit)? = null
    @Volatile private var waitingForInitialPlayback = false
    @Volatile private var connectionGeneration = 0L
    @Volatile private var reconnecting = false
    private var deferredGateway: IBinder? = null
    @Volatile private var attempted = false
    @Volatile private var cardReady = false
    @Volatile private var unavailable = false
    private var bound = false
    private var port: FlymeMediaPort? = null
    private var ownership: FlymeMediaOwnership? = null
    private var published: CarPlayNowPlaying? = null
    private var lastProgress: Long? = null
    private val progressTick = Runnable {
        val ticket = focusOwner ?: return@Runnable
        worker.execute {
            if (ticket !== focusOwner || !currentConnection(portGeneration)) return@execute
            val factory = port ?: return@execute
            try {
                val selected = card
                if (cardReady && selected.info.playing) progress(factory, selected)
            } catch (error: Exception) {
                failConnection(portGeneration, error)
            }
        }
    }
    private class FocusReadback(val initialSource: String?)
    private var pendingFocusReadback: FocusReadback? = null
    private var portGeneration = 0L

    @JvmOverloads
    fun update(playback: CarPlayNowPlaying, mediaStarted: Boolean, artwork: android.graphics.Bitmap? = null) {
        if (closed) return
        val resumed = !playing && playback.playing
        card = card.withUpdate(playback, artwork)
        if (resumed) synchronized(this) {
            deferredGateway?.let {
                deferredGateway = null
                connectMedia(it, connectionGeneration)
            }
        }
        if (!attempted && mediaStarted && playback.playing) {
            attempted = true
            bound = runCatching { app.bindService(endpoint(), this, 0) }.getOrDefault(false)
            if (!bound) note("FLYME_MEDIA_UNAVAILABLE")
        }
        if (playingCanStartFactoryMedia() || focusOwner != null) worker.execute {
            startFactoryMediaIfPlaying()
            publish()
        }
    }

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        connectMedia(service, connectionGeneration)
    }

    private fun connectMedia(service: IBinder, generation: Long, attempt: Int = 0) {
        worker.execute {
            if (!currentConnection(generation)) return@execute
            try {
                val factory = FlymeMediaPort(service, mediaUid, app.packageName, {
                    val view = card
                    view.info.copy(elapsedMillis = view.position(SystemClock.elapsedRealtime()))
                },
                    { forward(generation, it) },
                    { onFactoryFocusChanged(generation, it) },
                    { currentConnection(generation) && selectSource(generation) })
                // EAS keeps its binding when only the separate P145 music process exits.
                factory.watchExit {
                    if (loseMedia(generation, "FLYME_MEDIA_CENTER_DIED")) {
                        retryMedia(service, generation + 1, 0)
                    }
                }
                if (!currentConnection(generation)) {
                    factory.stopWatching()
                    return@execute
                }
                port = factory
                portGeneration = generation
                reconnecting = false
                unavailable = false
                val registration = FlymeMediaOwnership(factory, app.packageName)
                ownership = registration
                waitingForInitialPlayback = true
                if (generation != 0L && sourceCatalog.offered && !track.playing) {
                    // Restore selectability only for a projection that already published a real card.
                    if (registration.offerPaused()) {
                        note("FLYME_MEDIA_REGISTERED")
                        onFactoryFocusChanged(generation, factory.currentSource())
                        if (currentConnection(generation)) sourceCatalog.recheck(factory::sourceConfig)?.let(::note)
                    } else note("FLYME_MEDIA_DECLINED")
                } else startFactoryMediaIfPlaying()
            } catch (error: Exception) {
                if (error is RemoteException && port == null) retryMedia(service, generation, attempt + 1)
                else failConnection(generation, error)
            }
        }
    }

    @Synchronized
    private fun retryMedia(service: IBinder, generation: Long, attempt: Int) {
        if (!currentConnection(generation)) return
        if (attempt > 3) {
            reconnecting = false
            deferredGateway = service
            note("FLYME_MEDIA_UNAVAILABLE")
            return
        }
        reconnecting = true
        main.postDelayed({
            if (currentConnection(generation) && service.isBinderAlive)
                connectMedia(service, generation, attempt)
        }, 500L shl attempt)
    }

    override fun onServiceDisconnected(name: ComponentName) {
        // Android will reconnect the gateway through this binding.
        loseMedia(connectionGeneration, "WHEEL_DISCONNECTED")
    }

    @Synchronized
    private fun loseMedia(generation: Long, event: String): Boolean {
        if (!currentConnection(generation)) return false
        connectionGeneration++
        reconnecting = true
        deferredGateway = null
        main.removeCallbacks(progressTick)
        pendingFocusReadback = null
        if (focusOwner != null) awaitingOwner = true
        focusOwner = null
        yielded = true
        cardReady = false
        waitingForInitialPlayback = false
        worker.execute {
            port?.stopWatching()
            port = null
            ownership = null
            published = null
            art.close()
        }
        note(event)
        return true
    }
    override fun onBindingDied(name: ComponentName) = close()
    override fun onNullBinding(name: ComponentName) = close()

    fun yieldedToAnotherSource() = yielded

    private fun currentConnection(generation: Long) = !closed && connectionGeneration == generation

    private fun failConnection(generation: Long, error: Exception) {
        if (!currentConnection(generation)) return
        note("FLYME_MEDIA_FAILED")
        if (error !is DeadObjectException) main.post { if (currentConnection(generation)) close() }
    }

    private fun playingCanStartFactoryMedia() = waitingForInitialPlayback && track.playing && !closed

    // Runs on the worker. Keep the same binding if iPhone playback pauses during startup.
    private fun startFactoryMediaIfPlaying() {
        val generation = portGeneration
        if (!playingCanStartFactoryMedia() || !currentConnection(generation)) return
        val factory = port ?: return
        val registration = ownership ?: return
        var readback: FocusReadback? = null
        try {
            // Registration can report the old source before a play request has even been made.
            val start = registration.requestPlay({ currentConnection(generation) && track.playing }, generation != 0L) {
                readback = beginFocusReadback(it)
            }
            when (start) {
                FlymeMediaOwnership.Start.WAITING_FOR_PLAYBACK -> Unit
                FlymeMediaOwnership.Start.FOREIGN_SOURCE_SELECTED -> {
                    waitingForInitialPlayback = false
                    note("FLYME_MEDIA_REGISTERED")
                    onFactoryFocusChanged(generation, factory.currentSource())
                }
                FlymeMediaOwnership.Start.ACCEPTED -> {
                    waitingForInitialPlayback = false
                    note("FLYME_MEDIA_REGISTERED")
                    readback?.let { readFactoryFocus(factory, it) }
                }
                FlymeMediaOwnership.Start.DECLINED -> {
                    readback?.let { finishFocusReadback(it) }
                    waitingForInitialPlayback = false
                    note("FLYME_MEDIA_DECLINED")
                    main.post { if (currentConnection(generation)) close() }
                }
            }
            if (generation != 0L && currentConnection(generation) &&
                (start == FlymeMediaOwnership.Start.ACCEPTED || start == FlymeMediaOwnership.Start.FOREIGN_SOURCE_SELECTED)) {
                sourceCatalog.recheck(factory::sourceConfig)?.let(::note)
            }
        } catch (error: Exception) {
            readback?.let { finishFocusReadback(it) }
            waitingForInitialPlayback = false
            failConnection(generation, error)
        }
    }

    // Only a new pause-to-play edge on the phone can return control without a factory selection.
    @Synchronized
    fun phonePlaybackChanged(playing: Boolean) {
        val ticket = handoff ?: return
        if (closed) return
        if (!playing) {
            phonePaused = true
        } else if (phonePaused) {
            phonePaused = false
            selectSource(connectionGeneration, ticket)
        }
    }

    private fun selectSource(generation: Long, resume: Any? = null): Boolean {
        // The media center calls this synchronously. Request focus only after acknowledging selection.
        worker.execute {
            val factory = port ?: return@execute
            val registration = ownership ?: return@execute
            fun valid() = currentConnection(generation) && (resume == null || handoff === resume)
            if (!valid() || !registration.isRegistered || waitingForInitialPlayback && !sourceCatalog.offered) return@execute
            try {
                val owner = factory.currentSource()
                if (!valid()) return@execute
                if (owner == app.packageName) {
                    waitingForInitialPlayback = false
                    onFactoryFocusChanged(generation, owner)
                } else {
                    // A delayed QQ notification after a phone resume can still name the old source.
                    // Explicit picker selections must yield to the next factory callback.
                    val readback = beginFocusReadback(if (resume != null) owner else null)
                    if (registration.reclaimFocus(owner) { valid() }) {
                        waitingForInitialPlayback = false
                        readFactoryFocus(factory, readback)
                    } else {
                        finishFocusReadback(readback)
                        note("FLYME_MEDIA_DECLINED")
                    }
                }
            } catch (error: Exception) {
                failConnection(generation, error)
            }
        }
        return true
    }

    @Synchronized
    private fun beginFocusReadback(initialSource: String?) =
        FocusReadback(initialSource).also { pendingFocusReadback = it }

    @Synchronized
    private fun finishFocusReadback(readback: FocusReadback): Boolean {
        if (pendingFocusReadback !== readback) return false
        pendingFocusReadback = null
        return true
    }

    @Synchronized
    private fun onFactoryFocusChanged(generation: Long, owner: String?) {
        if (!currentConnection(generation)) return
        // Registration may report its original source after requestPlay. Keep the bounded,
        // read-only confirmation for that source while leaving the keys with its owner.
        if (!owner.isNullOrBlank() && owner != "null" &&
            (owner == app.packageName || owner != pendingFocusReadback?.initialSource)) {
            pendingFocusReadback = null
        }
        focusChanged(owner)
    }

    private fun readFactoryFocus(factory: FlymeMediaPort, readback: FocusReadback, retriesLeft: Int = 3) {
        synchronized(this) {
            if (closed || pendingFocusReadback !== readback) return
        }
        val owner = factory.currentSource()
        synchronized(this) {
            if (closed || pendingFocusReadback !== readback) return
            focusChanged(owner)
            when {
                owner == app.packageName -> pendingFocusReadback = null
                retriesLeft == 0 -> {
                    pendingFocusReadback = null
                    note("FLYME_MEDIA_FOCUS_UNCONFIRMED")
                }
                else -> main.postDelayed({
                    worker.execute {
                        try {
                            readFactoryFocus(factory, readback, retriesLeft - 1)
                        } catch (_: Exception) {
                            if (finishFocusReadback(readback)) note("FLYME_MEDIA_FOCUS_UNCONFIRMED")
                        }
                    }
                }, 250L)
            }
        }
    }

    @Synchronized
    private fun focusChanged(owner: String?) {
        if (closed) return
        val nowOwns = owner == app.packageName
        val owned = focusOwner != null
        val acquired = nowOwns && !owned
        if (!nowOwns) {
            focusOwner = null
            main.removeCallbacks(progressTick)
            if (owned) awaitingOwner = true
            if (awaitingOwner && !owner.isNullOrBlank() && owner != "null") {
                awaitingOwner = false
                val ticket = Any()
                handoff = ticket
                phonePaused = !playing
                main.post {
                    if (!closed && handoff === ticket) {
                        musicOwnershipChanged?.invoke(false) { !closed && handoff === ticket }
                    }
                }
            }
        }
        if (!nowOwns && !yielded && (owned || (!owner.isNullOrBlank() && owner != "null"))) {
            yielded = true
            note("FLYME_MEDIA_YIELDED")
            worker.execute { if (focusOwner == null) art.close() }
        } else if (acquired) {
            yielded = false
            note("FLYME_MEDIA_FOCUSED")
        }
        if (acquired) {
            awaitingOwner = false
            cardReady = false
            unavailable = false
            val presses = FlymeMediaPresses()
            focusOwner = presses
            if (handoff != null) {
                handoff = null
                main.post {
                    if (!closed && focusOwner === presses) {
                        musicOwnershipChanged?.invoke(true) { !closed && focusOwner === presses }
                    }
                }
            }
        }
        if (acquired) worker.execute {
            published = null
            lastProgress = null
            publish()
        }
    }

    private fun forward(generation: Long, command: Int): Boolean {
        if (!currentConnection(generation)) return false
        val acceptedFocus = focusOwner ?: return false
        main.post {
            if (currentConnection(generation) && focusOwner === acceptedFocus) transport(command)
        }
        return true
    }

    private fun publish() {
        val factory = port ?: return
        val generation = portGeneration
        val owner = focusOwner ?: return
        if (!currentConnection(generation)) return
        val selected = card
        val snapshot = selected.info
        try {
            val cover = art.select(selected.bitmap)
            if (card !== selected || !currentConnection(generation) || focusOwner !== owner) return
            if (published?.copy(elapsedMillis = snapshot.elapsedMillis) != snapshot || publishedCover != cover) {
                // A subscriber can resolve the publisher while handling the very first card.
                val picker = sourceCatalog.offer(owner, factory::sourceConfig)
                picker?.let(::note)
                // The picker can finish rebuilding after the initial registration or card write.
                if (picker != null && picker != "FLYME_MEDIA_SOURCE_UNSUPPORTED") {
                    main.postDelayed({
                        worker.execute {
                            if (currentConnection(generation) && focusOwner === owner && port === factory)
                                sourceCatalog.confirm(owner, factory::sourceConfig)?.let(::note)
                        }
                    }, 2_000L)
                }
                if (card !== selected || !currentConnection(generation) || focusOwner !== owner) return
                if (!factory.publish(snapshot, cover)) {
                    published = null
                    note("FLYME_MEDIA_CARD_DECLINED")
                    return
                }
                if (focusOwner !== owner) return
                if (!cardReady || published == null) note("FLYME_MEDIA_CARD_PUBLISHED")
                lastProgress = null
                publishedCover = cover
                published = snapshot
            }
            if (focusOwner === owner && card === selected) progress(factory, selected)
        } catch (error: Exception) {
            failConnection(generation, error)
        }
    }

    private fun progress(factory: FlymeMediaPort, selected: Card) {
        main.removeCallbacks(progressTick)
        val position = selected.position(SystemClock.elapsedRealtime()) ?: return
        if (position != lastProgress) {
            factory.publishProgress(position)
            lastProgress = position
        }
        if (selected.info.playing && selected.info.durationMillis != position &&
            focusOwner != null && !closed) main.postDelayed(progressTick, 1000L)
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        deferredGateway = null
        main.removeCallbacks(progressTick)
        if (active === this) active = null
        note("WHEEL_DISCONNECTED")
        pendingFocusReadback = null
        focusOwner = null
        val unbind = bound
        bound = false
        worker.execute {
            try {
                when (ownership?.release()) {
                    FlymeMediaOwnership.Release.PREVIOUS_RESTORED -> note("FLYME_MEDIA_RESTORED")
                    FlymeMediaOwnership.Release.PREVIOUS_UNCONFIRMED -> note("FLYME_MEDIA_RESTORE_UNCONFIRMED")
                    FlymeMediaOwnership.Release.SOURCE_CHANGED -> note("FLYME_MEDIA_RELEASE_OTHER_SOURCE")
                    FlymeMediaOwnership.Release.NO_PREVIOUS_SOURCE -> note("FLYME_MEDIA_RELEASE_NO_PREVIOUS")
                    FlymeMediaOwnership.Release.SOURCE_UNCHANGED -> note("FLYME_MEDIA_SOURCE_UNCHANGED")
                    FlymeMediaOwnership.Release.UNREGISTER_DECLINED -> note("FLYME_MEDIA_RELEASE_FAILED")
                    else -> Unit
                }
            } catch (error: Exception) {
                note("FLYME_MEDIA_RELEASE_FAILED")
            } finally {
                port?.let {
                    it.stopWatching()
                    sourceCatalog.release(it::sourceConfig)?.let(::note)
                }
                art.close()
                port = null
                ownership = null
                if (unbind) main.post { app.unbindService(this) }
            }
        }
    }

    private fun note(event: String) {
        when (event) {
            "FLYME_MEDIA_CARD_PUBLISHED" -> cardReady = true
            "FLYME_MEDIA_UNAVAILABLE", "FLYME_MEDIA_CARD_DECLINED", "FLYME_MEDIA_DECLINED",
            "FLYME_MEDIA_FOCUS_UNCONFIRMED", "FLYME_MEDIA_FAILED" -> {
                cardReady = false
                unavailable = true
            }
        }
        E02PlayDiagnostics.recordWheel(event)
    }
}

/** Owned by a single focus grant. CarPlayMediaKeys serializes delivery across all three inputs. */
internal class FlymeMediaPresses {
    private class Press(val button: Int, val time: Long, input: String) {
        val inputs = mutableSetOf(input)
        fun matches(other: Int): Boolean = button == other ||
            (button == CarPlayMediaButton.PLAY_PAUSE && isExplicit(other)) ||
            (other == CarPlayMediaButton.PLAY_PAUSE && isExplicit(button))

        private fun isExplicit(key: Int) = key == CarPlayMediaButton.PLAY || key == CarPlayMediaButton.PAUSE
    }

    private val pending = mutableListOf<Press>()

    fun mirrored(button: Int, input: String, now: Long): Boolean {
        pending.removeAll { now - it.time >= 150L }
        val press = pending.firstOrNull { input !in it.inputs && it.matches(button) } ?: return false
        press.inputs.add(input)
        return true
    }

    fun accepted(button: Int, input: String, now: Long) {
        pending.add(Press(button, now, input))
    }
}
