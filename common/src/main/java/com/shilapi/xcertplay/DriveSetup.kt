package com.shilapi.xcertplay

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import com.shilapi.xcertplay.orchestration.MfiTarget
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode

/** The second phone is local to this head unit and to the chosen primary phone. */
object DriveSetup {
    private const val BACKUP = "startup_second_phone"
    private const val OWNER = "startup_primary_phone"
    private const val ADAPTIVE = "startup_reduce_video"
    private fun prefs(app: Context) = app.getSharedPreferences("diplay", Context.MODE_PRIVATE)

    @JvmStatic fun adaptive(app: Context) = prefs(app).getBoolean(ADAPTIVE, true)
    @JvmStatic fun adaptive(app: Context, value: Boolean) {
        prefs(app).edit().putBoolean(ADAPTIVE, value).apply()
    }

    @JvmStatic fun backup(app: Context): String? {
        val p = prefs(app)
        val main = DiPlayPreferences.phoneAddress(app) ?: return null
        return if (main == p.getString(OWNER, null)) p.getString(BACKUP, null) else null
    }

    @JvmStatic fun setBackup(app: Context, address: String?) {
        val main = DiPlayPreferences.phoneAddress(app)
        val editor = prefs(app).edit().remove(OWNER).remove(BACKUP)
        if (main != null && address != null && main != address) {
            editor.putString(OWNER, main).putString(BACKUP, address)
        }
        editor.apply()
    }

    @JvmStatic fun bonded(app: Context): Map<String, String> {
        val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyMap()
        return try {
            adapter.bondedDevices.orEmpty().associate { it.address to (it.name ?: "已配对设备") }
                .toList().sortedBy { it.second }.toMap()
        } catch (_: SecurityException) {
            emptyMap()
        }
    }

    internal fun target(app: Context, policy: SilentStartPolicy): String {
        val main = checkNotNull(DiPlayPreferences.phoneAddress(app))
        if (!DiPlayPreferences.autoConnectWireless(app)) return main
        val second = backup(app) ?: return main
        return policy.phone(main, second, bonded(app).keys)
    }

    // Only fixed messages enter the copyable report.
    @JvmStatic fun checklist(app: Context): String {
        val output = mutableListOf<String>()
        fun granted(permission: String) = app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        if (AirPlayPersistence.loadMfiTarget(app) == MfiTarget.LOCAL &&
            !DiPlayBootstrap.hasLocalIdentity(app) && app.assets.list("offline-mfi").isNullOrEmpty()) {
            output += "打开连接设置，导入本机配对资料"
        }
        if (DiPlayPreferences.autoConnectWireless(app)) {
            val enabled = try {
                app.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
            } catch (_: SecurityException) { false }
            val main = DiPlayPreferences.phoneAddress(app)
            if (!enabled) output += "请开启车机蓝牙并允许访问"
            if (main == null) output += "在蓝牙中配对，再选择常用 iPhone"
            else if (enabled && main !in bonded(app)) output += "未找到原来的 iPhone，请重新选择"
            if (AirPlayPersistence.loadWirelessHotspotMode(app) == WirelessHotspotMode.EXISTING_WIFI) {
                if (AirPlayPersistence.loadExistingWifiSsid(app).isBlank()) output += "在连接设置中保存共用的 Wi-Fi"
                else if (!SilentCarPlay.savedWifiReady(app)) output += "等待车机接入已保存的 Wi-Fi，请确认手机也已入网"
            }
        } else output += "有线模式下请接入 iPhone 并确认 USB 授权"
        if (!granted(Manifest.permission.RECORD_AUDIO)) output += "打开 CarPlay 并允许麦克风权限"
        if (AirPlayPersistence.loadLocationReportingEnabled(app) &&
            !granted(Manifest.permission.ACCESS_FINE_LOCATION)) output += "位置共享已开启，请允许定位或关闭共享"
        if (AirPlayPersistence.loadLauncherBubble(app) && !LauncherBubble.permitted(app))
            output += "返回桌面需要悬浮窗权限，可在显示选项中授权"
        return if (output.isEmpty()) "本机准备就绪。请在 iPhone 上确认首次连接。"
            else output.mapIndexed { i, step -> "${i+1}.  $step" }.joinToString("\n")
    }
}
