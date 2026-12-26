package com.e02.rootconsole;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

final class UpgradePermissionCheck {
    static void open(Activity activity, Runnable openOverlay, Runnable openBackground, Runnable openRoot) {
        LinearLayout content = Design.column(activity);
        TextView status = Design.text(activity, "", 18);
        content.addView(status);
        Design.addButton(content, Design.button(activity, "悬浮窗授权设置", openOverlay));
        Design.addButton(content, Design.button(activity, "星匣应用权限", () -> openApplicationPermissions(activity)));
        Design.addButton(content, Design.button(activity, "打开星匣通知设置", () -> openNotifications(activity)));
        refresh(activity, status);
        AlertDialog dialog = Design.show(new AlertDialog.Builder(activity).setTitle("升级后检查")
                .setView(Design.scroll(activity, content))
                .setNeutralButton("重新检查", null)
                .setNegativeButton("关闭", null));

        Design.addButton(content, Design.button(activity, "打开后台活跃", () -> {
            dialog.dismiss();
            openBackground.run();
        }));
        Design.addButton(content, Design.button(activity, "打开授权与ADB", () -> {
            dialog.dismiss();
            openRoot.run();
        }));

        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> refresh(activity, status));
    }

    private static void refresh(Activity activity, TextView status) {
        RuntimePolicy.Snapshot preferences = RuntimeSettings.snapshot(activity);
        String microphone = activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                ? "麦克风权限已允许" : "麦克风权限未允许";
        String overlay = Settings.canDrawOverlays(activity) ? "悬浮窗权限已允许" : "悬浮窗权限未允许";
        String auxiliary = auxiliaryState(SystemKeepAlive.requested(activity), SystemKeepAlive.enabled(activity),
                SystemKeepAliveService.connected());
        String boot = bootState(activity, preferences.autoStart);
        String background = backgroundState(activity);
        NotificationManager notifications = activity.getSystemService(NotificationManager.class);
        String notices = notificationState(notifications);
        String statusBar = statusBarState(activity, notifications);
        String[] results = {boot, background, microphone, overlay, auxiliary, notices, statusBar};
        status.setText(String.join("\n", results)
                + "\n\nRoot 请到「授权与ADB」重新检测。开机自启需在下一次开机确认。");
        for (String result : results) {
            OperationLog.status(activity.getFilesDir(), "升级后检查", result);
        }
    }

    private static String bootState(Activity activity, boolean selected) {
        if (!RuntimeSettings.healthy(activity)) return "开机自启设置暂无法读取";
        if (!selected) return "开机自启设置已关闭";
        try {
            if (activity.checkSelfPermission(Manifest.permission.RECEIVE_BOOT_COMPLETED)
                    != PackageManager.PERMISSION_GRANTED) return "系统未允许星匣接收开机通知";
            Intent boot = new Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(activity.getPackageName());
            for (ResolveInfo entry : activity.getPackageManager().queryBroadcastReceivers(boot, 0)) {
                if (entry.activityInfo != null && StartupReceiver.class.getName().equals(entry.activityInfo.name)) {
                    return "开机自启已开启，系统登记正常";
                }
            }
            return "开机自启已开启，系统未登记星匣开机入口";
        } catch (RuntimeException unavailable) {
            return "开机自启已开启，系统开机入口暂无法读取";
        }
    }

    private static String backgroundState(Activity activity) {
        ActivityManager manager = activity.getSystemService(ActivityManager.class);
        if (manager == null) return "系统后台限制暂无法读取";
        try {
            return manager.isBackgroundRestricted()
                    ? "系统限制星匣在后台运行，可从星匣应用权限进入应用详情核对"
                    : "Android 未报告后台运行限制";
        } catch (RuntimeException unavailable) {
            return "系统后台限制暂无法读取";
        }
    }

    private static String notificationState(NotificationManager manager) {
        if (manager == null) return "星匣通知状态暂无法读取";
        try {
            if (!manager.areNotificationsEnabled()) return "系统已关闭星匣通知";
            NotificationChannel channel = manager.getNotificationChannel(ConsoleService.SESSION_CHANNEL);
            if (channel == null) return "星匣后台通知尚未注册";
            return channel.getImportance() == NotificationManager.IMPORTANCE_NONE
                    ? "系统已关闭星匣后台通知" : "星匣后台通知已允许";
        } catch (RuntimeException unavailable) {
            return "星匣通知状态暂无法读取";
        }
    }

    private static String statusBarState(Activity activity, NotificationManager manager) {
        if (!StatusBarEntry.selected(activity)) return "状态栏入口设置已关闭";
        if (!StatusBarEntry.wanted(activity)) return "状态栏入口等待后台活跃";
        try {
            if (!StatusBarEntry.componentEnabled(activity)) return "状态栏入口组件未启用";
            switch (ConsoleService.statusEntryPresence(activity, manager, true)) {
                case PRESENT: return "状态栏入口已发布，请点击图标核对";
                case ABSENT: return "状态栏入口尚未发布";
                default: return "状态栏入口状态暂无法读取";
            }
        } catch (RuntimeException unavailable) {
            return "状态栏入口状态暂无法读取";
        }
    }

    private static String auxiliaryState(boolean wanted, boolean permitted, boolean bound) {
        if (!wanted) return "系统辅助保活未开启";
        if (!permitted) return "系统辅助保活未检测到授权";
        return bound ? "系统辅助保活已绑定" : "系统辅助保活尚未绑定";
    }

    private static void openApplicationPermissions(Activity activity) {
        Intent settings = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", activity.getPackageName(), null));
        try {
            activity.startActivity(settings);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            OperationLog.status(activity.getFilesDir(), "升级后检查", "应用权限页面不可用");
            Toast.makeText(activity, "请从车机应用管理打开星匣权限设置。", Toast.LENGTH_LONG).show();
        }
    }

    private static void openNotifications(Activity activity) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName()));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            OperationLog.status(activity.getFilesDir(), "升级后检查", "通知设置页面不可用");
            openApplicationPermissions(activity);
        }
    }
}
