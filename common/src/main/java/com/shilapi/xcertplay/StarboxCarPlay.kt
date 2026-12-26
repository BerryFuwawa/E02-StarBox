package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager
import android.util.Log
import com.e02.starbox.example.E02PlayDiagnostics
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.orchestration.ManualHotspotValidation
import com.shilapi.xcertplay.orchestration.MfiTarget
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicLong
import java.util.function.BooleanSupplier

/** Hosts the receiver under the existing Starbox service and branding. */
object StarboxCarPlay {

    internal fun embedded(context: Context) = context.packageName == "com.e02.rootconsole"

    @JvmStatic fun hasSession() = CarPlayBackgroundSession.hasSession()

    enum class ServiceState { STOPPED, CONNECTING, CONNECTED, STOPPING }

    @Volatile private var stoppedByUser = false
    private val connectionGeneration = AtomicLong()

    @JvmStatic fun serviceState(): ServiceState = if (SilentCarPlay.waiting) ServiceState.CONNECTING
        else CarPlayBackgroundSession.serviceState()
    @JvmStatic fun wifiChanged() = SilentCarPlay.wifiChanged()
    @JvmStatic fun connectionHint(context: Context): String = when {
        SilentCarPlay.waiting -> SilentCarPlay.progress
        stoppedByUser -> "已停止自动重连，打开 CarPlay 可重新连接"
        DiPlayPreferences.autoConnectWireless(context) && existingWifiSetupNeeded(context) ->
            "请在连接设置中保存车机和 iPhone 共用的 Wi-Fi"
        DiPlayPreferences.phoneAddress(context).isNullOrBlank() ->
            "首次使用请打开 CarPlay，按提示授权并配对 iPhone"
        context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED ->
            "请打开 CarPlay 并允许麦克风权限"
        else -> "打开 CarPlay，连接你的 iPhone。"
    }

    @JvmStatic fun awaitingStartup() = SilentCarPlay.waiting
    @JvmStatic fun startupEnabled(context: Context) = autoConnectionAllowed() &&
        DiPlayPreferences.autoConnect(context) && !DiPlayPreferences.phoneAddress(context).isNullOrBlank()

    @JvmStatic fun allowManualConnection() { stoppedByUser = false }

    internal fun autoConnectionAllowed() = !stoppedByUser

    internal fun connectionGeneration() = connectionGeneration.get()

    internal fun connectionAllowed(generation: Long) =
        autoConnectionAllowed() && generation == connectionGeneration()

    @JvmStatic fun stopFromStarbox() {
        stoppedByUser = true
        SilentCarPlay.cancel()
        connectionGeneration.incrementAndGet()
        CarPlayBackgroundSession.stop()
    }

    internal fun authenticationSetupError(context: Context, target: MfiTarget): Int? {
        val failure = runCatching { DiPlayBootstrap.ensure(context, target) }.exceptionOrNull()
        if (target == MfiTarget.LOCAL && failure != null) {
            val missing = failure is StarboxLocalPairing.MissingFiles
            E02PlayDiagnostics.recordLocalSetupFailure(missing)
            return if (missing) R.string.starbox_offline_pairing_missing
            else R.string.starbox_offline_pairing_unreadable
        }
        E02PlayDiagnostics.recordSetup(target == MfiTarget.LOCAL, failure == null)
        return if (failure == null) null else R.string.setup_error_auth
    }

    internal fun existingWifiSetupNeeded(context: Context) =
        embedded(context) && AirPlayPersistence.loadWirelessHotspotMode(context) == WirelessHotspotMode.EXISTING_WIFI &&
            ManualHotspotValidation.error(
                AirPlayPersistence.loadExistingWifiSsid(context),
                AirPlayPersistence.loadExistingWifiPassphrase(context),
            ) != null

    private fun canAutoConnect(context: Context, running: BooleanSupplier) =
        running.asBoolean && autoConnectionAllowed() && !hasSession() && DiPlayPreferences.autoConnect(context) &&
            !DiPlayPreferences.phoneAddress(context).isNullOrBlank() &&
            !(DiPlayPreferences.autoConnectWireless(context) && existingWifiSetupNeeded(context))

    @JvmStatic fun prepare(context: Context, running: BooleanSupplier) {
        val app = context.applicationContext
        val generation = connectionGeneration()
        if (!canAutoConnect(app, running)) return
        val target = AirPlayPersistence.loadMfiTarget(app)
        if (authenticationSetupError(app, target) != null || !canAutoConnect(app, running)) return
        SilentCarPlay.prepare(app, generation, running)
    }

    @JvmStatic fun stop() { SilentCarPlay.cancel(); CarPlayBackgroundSession.stop() }

    const val DESKTOP_LABEL = "桌面"

    internal fun logoPng(context: Context) = iconPng(context.applicationInfo.loadIcon(context.packageManager))

    internal fun desktopPng(context: Context) = iconPng(requireNotNull(context.getDrawable(R.drawable.ic_carplay_desktop)))

    private fun iconPng(logo: android.graphics.drawable.Drawable): ByteArray {
        val size = 120
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        logo.setBounds(0, 0, size, size)
        logo.draw(Canvas(bitmap))
        return ByteArrayOutputStream().use { bytes ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)
            bytes.toByteArray()
        }.also { bitmap.recycle() }
    }

    @Suppress("DEPRECATION")
    internal fun currentWifiName(context: Context): String? {
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java) ?: return null
        val info = try {
            wifi.connectionInfo
        } catch (_: SecurityException) {
            return null
        } ?: return null
        if (info.supplicantState != SupplicantState.COMPLETED) return null
        return wifiName(info.ssid)
    }

    internal fun wifiName(ssid: String?): String? = ssid?.removeSurrounding("\"")
        ?.takeIf { it.isNotBlank() && !it.equals("<unknown ssid>", ignoreCase = true) }
}
