package com.shilapi.xcertplay

import android.content.Context
import com.shilapi.xcertplay.airplay.AirPlayIdentity
import com.shilapi.xcertplay.mfi.LocalMfiAuthenticationClient
import com.shilapi.xcertplay.orchestration.MfiTarget
import java.io.File
import java.security.MessageDigest

/** Keeps an existing local identity and uses the bundled identity on a fresh install. */
internal object DiPlayBootstrap {
    @Volatile private var ready = false

    @Synchronized fun ensure(context: Context, mfiTarget: MfiTarget) {
        if (mfiTarget != MfiTarget.LOCAL) return
        if (ready) return
        val target = File(context.noBackupFilesDir, LocalMfiAuthenticationClient.DIRECTORY)
        val previous = recoverInterruptedReplacement(target)
        if (!target.exists()) {
            installLocal(context) { name -> StarboxLocalPairing.openBundledFile(context, name) }
            return
        }
        LocalMfiAuthenticationClient.load(target)
        previous.deleteRecursively()
        AirPlayPersistence.saveDebugLogsEnabled(context, false)
        ready = true
    }

    fun hasLocalIdentity(context: Context): Boolean =
        File(context.noBackupFilesDir, LocalMfiAuthenticationClient.DIRECTORY).exists() ||
            File(context.noBackupFilesDir, "offline-mfi-previous").exists()

    private fun recoverInterruptedReplacement(target: File): File {
        val previous = File(target.parentFile, "offline-mfi-previous")
        if (!target.exists() && previous.exists()) {
            check(previous.renameTo(target)) { "Could not recover the previous local authentication" }
        }
        return previous
    }

    @Synchronized fun installLocal(context: Context, replaceExisting: Boolean = false, open: (String) -> java.io.InputStream) {
        val target = File(context.noBackupFilesDir, LocalMfiAuthenticationClient.DIRECTORY)
        val previous = recoverInterruptedReplacement(target)
        check(replaceExisting || !target.exists()) { "Local authentication is already installed" }
        val staging = File(context.noBackupFilesDir, "offline-mfi-staging")
        staging.deleteRecursively()
        check(staging.mkdirs()) { "Could not prepare local authentication" }
        staging.setReadable(false, false); staging.setReadable(true, true)
        staging.setExecutable(false, false); staging.setExecutable(true, true)
        try {
            for (name in listOf("identity.pk8", "certificate.p7b")) {
                val file = File(staging, name)
                open(name).use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(1024)
                        var remaining = 16 * 1024
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            require(read <= remaining) { "Local identity file is too large" }
                            output.write(buffer, 0, read)
                            remaining -= read
                        }
                    }
                }
                file.setReadable(false, false); file.setReadable(true, true)
                file.setWritable(false, false); file.setWritable(true, true)
            }
            LocalMfiAuthenticationClient.load(staging)
            if (replaceExisting) check(!StarboxCarPlay.hasSession()) { "CarPlay is active" }
            ready = false
            if (target.exists()) {
                check(previous.deleteRecursively() && target.renameTo(previous)) { "Could not retain the previous local authentication" }
            }
            if (!staging.renameTo(target)) {
                recoverInterruptedReplacement(target)
                error("Could not install local authentication")
            }
            previous.deleteRecursively()
            AirPlayPersistence.saveDebugLogsEnabled(context, false)
            ready = true
        } finally {
            staging.deleteRecursively()
        }
    }

    fun deviceId(identity: AirPlayIdentity): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(identity.publicKey).take(6).toByteArray()
        bytes[0] = ((bytes[0].toInt() and 0xfc) or 0x02).toByte()
        return bytes.joinToString(":") { "%02X".format(it.toInt() and 0xff) }
    }
}

internal enum class DefaultConnectionMode(val key: String) {
    LAST_USED("last_used"), WIRELESS("wireless"), USB("usb");

    fun wireless(lastUsedWireless: Boolean): Boolean = when (this) {
        LAST_USED -> lastUsedWireless
        WIRELESS -> true
        USB -> false
    }

    companion object {
        fun fromKey(key: String?): DefaultConnectionMode = entries.firstOrNull { it.key == key } ?: LAST_USED
    }
}

internal object DiPlayPreferences {
    private fun prefs(context: Context) = context.getSharedPreferences("diplay", Context.MODE_PRIVATE)
    fun phoneAddress(context: Context): String? = prefs(context).getString("phone_address", null)
    fun phoneName(context: Context): String = prefs(context).getString("phone_name", null) ?: "Your iPhone"
    fun savePhone(context: Context, address: String, name: String) {
        prefs(context).edit().putString("phone_address", address).putString("phone_name", name).apply()
    }
    fun defaultConnectionMode(context: Context) =
        DefaultConnectionMode.fromKey(prefs(context).getString("default_connection_mode", null))
    fun saveDefaultConnectionMode(context: Context, mode: DefaultConnectionMode) {
        prefs(context).edit().putString("default_connection_mode", mode.key).apply()
    }
    fun autoConnectWireless(context: Context) =
        defaultConnectionMode(context).wireless(AirPlayPersistence.loadWirelessEnabled(context))
    fun autoConnect(context: Context) = prefs(context).getBoolean("auto_connect", false)
    fun saveAutoConnect(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("auto_connect", value).apply()
        if (!value) SilentCarPlay.cancel()
    }
    fun connectOnPhoneBluetooth(context: Context) = prefs(context).getBoolean("connect_on_phone_bluetooth", false)
    fun saveConnectOnPhoneBluetooth(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("connect_on_phone_bluetooth", value).apply()
    }
}
