package com.shilapi.xcertplay

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.e02.starbox.example.E02PlayDiagnostics
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException

private val artworkReaders = mapOf(
    "ecarx.xsf.mediacenter" to "FLYME_MEDIA_ARTWORK_CENTER",
    "com.flyme.auto.launcher" to "FLYME_MEDIA_ARTWORK_LAUNCHER",
    "com.flyme.auto.mediacontrol" to "FLYME_MEDIA_ARTWORK_CONTROL",
    "com.android.systemui" to "FLYME_MEDIA_ARTWORK_SYSTEMUI",
)

/** Only the active P145 card and the app icon are exposed, with per-URI read grants. */
class FlymeArtworkProvider : ContentProvider() {
    internal class Image(val uri: Uri, val bytes: ByteArray) {
        private val readers = mutableSetOf<String>()

        @Synchronized
        fun readBy(caller: String?) {
            if (readers.add("FLYME_MEDIA_ARTWORK_READ"))
                E02PlayDiagnostics.recordWheel("FLYME_MEDIA_ARTWORK_READ")
            val event = artworkReaders[caller] ?: return
            if (readers.add(event)) E02PlayDiagnostics.recordWheel(event)
        }
    }

    companion object {
        private const val BASE = "content://com.e02.rootconsole.carplay.artwork/"
        internal val logoUri = Uri.parse(BASE + "starbox.png")
        @Volatile internal var active: Image? = null

        internal fun encode(bitmap: Bitmap): Image? {
            val bytes = ByteArrayOutputStream()
            if (bitmap.isRecycled || !bitmap.compress(Bitmap.CompressFormat.JPEG, 90, bytes)) return null
            return Image(Uri.parse(BASE + SystemClock.elapsedRealtimeNanos() + ".jpg"), bytes.toByteArray())
        }
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = when (uri) {
        logoUri -> "image/png"
        active?.uri -> "image/jpeg"
        else -> null
    }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read only")
        val image = active?.takeIf { it.uri == uri }
        val bytes = when {
            image != null -> image.bytes
            uri == logoUri -> StarboxCarPlay.logoPng(requireNotNull(context))
            else -> throw FileNotFoundException("Artwork expired")
        }
        // ContentProvider identifies the reader on the incoming thread, before openPipeHelper.
        val reader = if (image == null) null else callingPackage
        return openPipeHelper(uri, if (image == null) "image/png" else "image/jpeg", null, bytes) {
            pipe, _, _, _, data ->
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe).use { it.write(data) }
                image?.readBy(reader)
            } catch (_: IOException) {
                E02PlayDiagnostics.recordWheel("FLYME_MEDIA_ARTWORK_INTERRUPTED")
            }
        }
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int =
        throw UnsupportedOperationException()
}

/** Called only on the serialized media worker, never on the audio or Binder thread. */
internal class FlymeCardArt(private val app: Context) {
    private val readers by lazy {
        artworkReaders.keys.filter {
            val info = try { app.packageManager.getApplicationInfo(it, 0) }
            catch (_: android.content.pm.PackageManager.NameNotFoundException) { null }
            info != null && (it == "ecarx.xsf.mediacenter" || info.flags and ApplicationInfo.FLAG_SYSTEM != 0)
        }
    }
    private var logoGranted = false
    private var current: FlymeArtworkProvider.Image? = null
    private var source: Bitmap? = null

    private fun grant(uri: Uri) {
        for (reader in readers) {
            try {
                app.grantUriPermission(reader, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                E02PlayDiagnostics.recordWheel("FLYME_MEDIA_ARTWORK_DENIED")
            }
        }
    }

    fun select(bitmap: Bitmap?): Uri {
        if (!logoGranted) {
            grant(FlymeArtworkProvider.logoUri)
            logoGranted = true
        }
        if (source !== bitmap) {
            val next = bitmap?.let(FlymeArtworkProvider::encode)
            clearCover()
            source = bitmap
            if (next != null) {
                current = next
                FlymeArtworkProvider.active = next
                grant(next.uri)
                E02PlayDiagnostics.recordWheel("FLYME_MEDIA_ARTWORK_READY")
            }
        }
        return current?.uri ?: FlymeArtworkProvider.logoUri
    }

    private fun clearCover() {
        source = null
        val old = current ?: return
        if (FlymeArtworkProvider.active === old) FlymeArtworkProvider.active = null
        current = null
        app.revokeUriPermission(old.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun close() {
        clearCover()
        if (logoGranted) {
            app.revokeUriPermission(FlymeArtworkProvider.logoUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            logoGranted = false
        }
    }
}
