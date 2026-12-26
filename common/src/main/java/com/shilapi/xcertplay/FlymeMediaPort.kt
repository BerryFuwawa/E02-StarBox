package com.shilapi.xcertplay

import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import android.net.Uri
import com.shilapi.xcertplay.media.CarPlayNowPlaying

/** The P145 media-center contract used by the factory SDK's ordinary music client. */
internal class FlymeMediaPort(
    private val gateway: IBinder,
    private val mediaUid: Int,
    private val ownPackage: String,
    private val readPlayback: () -> CarPlayNowPlaying,
    private val onCommand: (Int) -> Boolean,
    private val onFocusChanged: (String?) -> Unit,
    private val onSourceSelected: () -> Boolean,
) : FlymeMediaOwnership.Provider {
    companion object {
        private const val EAS = "com.ecarx.eas.framework.sdk.IEASFrameworkService"
        private const val EAS_RESULT = "com.ecarx.sdk.openapi.msg.SupportServiceRetMessage"
        private const val MEDIA = "ecarx.xsf.mediacenter.IMediaCenterSvc"
        private const val CLIENT = "ecarx.xsf.mediacenter.IMusicClient"
        private const val PLAYBACK = "ecarx.xsf.mediacenter.IMusicPlaybackInfo"
        private const val SOURCE_MUSIC = 6
        private const val REGISTER_IN_MUSIC = 19
        private const val UNREGISTER_MUSIC = 4
        private const val REQUEST_PLAY = 5
        private const val PUBLISH_PLAYBACK = 6
        private const val SOURCE_LIST = 7
        private const val SELECT_SOURCE = 8
        private const val PROGRESS = 10
        private const val QUERY_FOCUS = 42

        fun readCatalog(gateway: IBinder): ByteArray? = gatewayCall(
            gateway, "media_session_controller", "getAppSourceConfig", byteArrayOf(8, 0), null
        ) { createByteArray() }

        private fun <T> gatewayCall(
            gateway: IBinder, module: String, method: String, body: ByteArray, attachment: IBinder?, result: Parcel.() -> T,
        ): T {
            check(gateway.interfaceDescriptor == EAS)
            val transaction = if (attachment == null) 4 else 6
            return transact(gateway, EAS, transaction, {
                writeInt(1)
                writeString("mediacenter")
                writeString(module)
                writeString(method)
                writeByteArray(body)
                writeByteArray(byteArrayOf())
                if (attachment != null) writeStrongBinder(attachment)
            }) {
                if (dataSize() > 65536 || readInt() != 1 || readInt() != 200) {
                    throw RemoteException("Factory media gateway rejected request")
                }
                readString()
                createByteArray()
                if (readString() != EAS_RESULT || readInt() != 200) {
                    throw RemoteException("Factory media center rejected request")
                }
                readString()
                result()
            }
        }

        private fun <T> transact(
            service: IBinder,
            descriptor: String,
            code: Int,
            write: Parcel.() -> Unit,
            read: Parcel.() -> T,
        ): T {
            val request = Parcel.obtain()
            val response = Parcel.obtain()
            try {
                request.writeInterfaceToken(descriptor)
                request.write()
                if (!service.transact(code, request, response, 0)) throw RemoteException("Unsupported media request")
                response.readException()
                return response.read()
            } finally {
                request.recycle()
                response.recycle()
            }
        }
    }

    private val media = (eas("getMainBinder")
        ?: throw RemoteException("Media-center service unavailable")).also {
        check(it.interfaceDescriptor == MEDIA)
    }
    private var token: IBinder? = null

    private var death: IBinder.DeathRecipient? = null

    fun watchExit(onExit: () -> Unit) {
        val observer = IBinder.DeathRecipient { onExit() }
        media.linkToDeath(observer, 0)
        death = observer
    }

    fun stopWatching() {
        death?.let { media.unlinkToDeath(it, 0) }
        death = null
    }

    override fun register(): Boolean {
        // P145 registerMusic(1) delegates with an empty package. The focus token needs our real owner.
        token = transact(media, MEDIA, REGISTER_IN_MUSIC, {
            writeString(ownPackage)
            writeStrongBinder(client)
        }) { readStrongBinder() }
        return token != null
    }

    override fun currentSource(): String? = mediaCall(QUERY_FOCUS) { readString() }

    override fun requestFocus(): Boolean = mediaCall(REQUEST_PLAY) { readInt() != 0 }

    override fun advertiseMusicSource() = mediaCall(SOURCE_LIST, { writeIntArray(intArrayOf(SOURCE_MUSIC)) }) { }

    override fun requestPlay(): Boolean = requestFocus().also { accepted ->
        if (accepted) {
            advertiseMusicSource()
            mediaCall(SELECT_SOURCE, { writeInt(SOURCE_MUSIC) }) { }
        }
    }

    @Volatile private var playback: Playback? = null

    // P145 queries the client before choosing play or pause, even between card publications.
    private fun currentPlayback(): Playback {
        val current = readPlayback()
        val last = playback
        val cover = if (last != null && last.cover == FlymeArtworkProvider.active?.uri &&
            last.music.copy(playing = current.playing, elapsedMillis = current.elapsedMillis) == current
        ) last.cover else FlymeArtworkProvider.logoUri
        return Playback(current, cover)
    }

    fun publish(): Boolean = publish(readPlayback(), FlymeArtworkProvider.logoUri)

    fun publish(info: CarPlayNowPlaying, cover: Uri): Boolean {
        val next = Playback(info, cover)
        val accepted = mediaCall(PUBLISH_PLAYBACK, { writeStrongBinder(next) }) { readInt() != 0 }
        if (accepted) playback = next
        return accepted
    }

    fun publishProgress(position: Long) = mediaCall(PROGRESS, { writeLong(position) }) { }

    override fun abandon() { eas("abandonPlayFocus", checkNotNull(token)) }

    override fun unregister(): Boolean = try {
        mediaCall(UNREGISTER_MUSIC) { readInt() != 0 }
    } finally {
        token = null
    }

    private fun eas(method: String, attachment: IBinder? = null): IBinder? =
        gatewayCall(gateway, "MediaCenterAPI", method, "NoParam".toByteArray(Charsets.US_ASCII), attachment) {
            createByteArray()
            readStrongBinder()
        }

    fun sourceConfig(method: String, body: ByteArray): ByteArray? =
        gatewayCall(gateway, "media_session_controller", method, body, null) { createByteArray() }

    private fun <T> mediaCall(code: Int, write: Parcel.() -> Unit = {}, read: Parcel.() -> T): T =
        transact(media, MEDIA, code, {
            writeStrongBinder(checkNotNull(token))
            write()
        }, read)

    private val client = object : Binder() {
        init { attachInterface(null, CLIENT) }
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) return super.onTransact(code, data, reply, flags)
            if (getCallingUid() != mediaUid || reply == null) return false
            data.enforceInterface(CLIENT)
            reply.writeNoException()
            when (code) {
                1, 2, 3, 4 -> reply.writeInt(if (onCommand(code)) 1 else 0)
                8 -> reply.writeInt(if (data.readInt() == SOURCE_MUSIC && onSourceSelected()) 1 else 0)
                10 -> reply.writeStrongBinder(currentPlayback())
                11 -> reply.writeIntArray(intArrayOf(SOURCE_MUSIC))
                12 -> reply.writeInt(SOURCE_MUSIC)
                13 -> reply.writeLong(readPlayback().elapsedMillis ?: 0L)
                14, 28 -> reply.writeInt(0) // This projection has no browsable queue.
                17 -> {
                    val source = data.readInt()
                    val targetPackage = data.readString()
                    reply.writeInt(if (source == SOURCE_MUSIC && targetPackage == ownPackage && onSourceSelected()) 1 else 0)
                }
                25 -> onFocusChanged(data.readString())
                29 -> reply.writeStrongBinder(null)
                33 -> data.readInt() // operationType describes the input. The command follows separately.
                else -> return false
            }
            return true
        }
    }

    private inner class Playback(val music: CarPlayNowPlaying, val cover: Uri) : Binder() {
        init { attachInterface(null, PLAYBACK) }
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) return super.onTransact(code, data, reply, flags)
            if (getCallingUid() != mediaUid || reply == null) return false
            data.enforceInterface(PLAYBACK)
            reply.writeNoException()
            when (code) {
                2 -> reply.writeString(music.title ?: "CarPlay")
                3 -> reply.writeString(music.artist.orEmpty())
                4 -> reply.writeString(music.album.orEmpty())
                7 -> reply.writeLong(music.durationMillis ?: 0L)
                9 -> reply.writeInt(SOURCE_MUSIC)
                11 -> reply.writeInt(if (music.playing) 1 else 0)
                16 -> {
                    reply.writeInt(1)
                    cover.writeToParcel(reply, 0)
                }
                24 -> reply.writeString(music.title.orEmpty() + "\u001f" + music.artist.orEmpty())
                25 -> reply.writeString("星匣 CarPlay")
                26 -> reply.writeString(FlymeArtworkProvider.logoUri.toString())
                27 -> reply.writeString(ownPackage)
                35 -> reply.writeString("music")
                5, 6, 12, 14, 30 -> reply.writeString("")
                // The iPhone does not supply a browsable queue or adjacent covers.
                1, 8, 10, 13, 15, 17, 18, 19, 20, 21, 22, 23, 28, 29, 31, 32, 33, 34 ->
                    reply.writeInt(0)
                else -> return false
            }
            return true
        }
    }
}
