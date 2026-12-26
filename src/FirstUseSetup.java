package com.e02.rootconsole;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

final class FirstUseSetup {
    private static final String LOG_MODULE = "保活设置";
    static final String RESULT_STATE = "starbox.firstUseResult";
    private final MainActivity activity;
    private final Consumer<Runnable> enableRoot;
    private final Consumer<Consumer<String>> enableSystemKeepAlive;
    private final Runnable refreshOptions;
    private final BooleanSupplier openOverlaySettings;
    private AlertDialog dialog;
    private TextView statusBarStatus;
    private TextView overlayStatus;
    private Button notificationSettings;
    private boolean running;
    private boolean waitingForPermission;
    private String attempt = "-";
    private String savedSettingsNote = "";
    private String auxiliarySettingsNote = "";
    private String resultNote;
    private String shownSystemState;
    private String shownRootState;

    FirstUseSetup(MainActivity activity, Consumer<Runnable> enableRoot,
            Consumer<Consumer<String>> enableSystemKeepAlive, Runnable refreshOptions,
            BooleanSupplier openOverlaySettings) {
        this.activity = activity;
        this.enableRoot = enableRoot;
        this.enableSystemKeepAlive = enableSystemKeepAlive;
        this.refreshOptions = refreshOptions;
        this.openOverlaySettings = openOverlaySettings;
    }

    void offer() {
        if (!RiskNotice.accepted(activity) || running || showing()) return;
        attempt = OperationLog.begin(LOG_MODULE, "保活向导");
        dialog = Design.show(new AlertDialog.Builder(activity)
                .setTitle("设置星匣保活")
                .setMessage("车机启动或自然唤醒后，自动恢复已开启的服务。请在驻车时设置。\n\n"
                        + "将开启后台保活、开机自启、状态栏入口和无感悬浮窗，并申请独立 Root 和系统辅助授权。")
                .setOnCancelListener(d -> log("保活向导", OperationLog.Result.CANCELLED))
                .setNegativeButton("稍后设置", (d, w) -> log("保活向导", OperationLog.Result.CANCELLED))
                .setPositiveButton("一键启用", (d, w) -> start()));
    }

    boolean showing() {
        return dialog != null && dialog.isShowing();
    }

    private void start() {
        if (running) return;
        running = true;
        log("一键启用保活", OperationLog.Result.STARTED);
        boolean saved = RuntimeSettings.configure(activity, true, true, RuntimeSettings.snapshot(activity).parkedRemote);
        logSaved("后台与自启选项", saved);
        if (!saved) {
            finish("后台保活设置未保存，请重试。");
            return;
        }
        boolean overlaySaved = activity.getSharedPreferences("connection", 0).edit()
                .putBoolean("overlay", true).putBoolean("invisibleOverlay", true).commit();
        boolean statusSaved = StatusBarEntry.select(activity, true);
        logSaved("无感悬浮窗选项", overlaySaved);
        logSaved("状态栏入口选项", statusSaved);
        refreshOptions.run();
        savedSettingsNote = (overlaySaved ? "" : "悬浮窗选项未保存。\n")
                + (statusSaved ? "" : "状态栏入口选项未保存。\n");
        connectRoot();
    }

    private boolean rootReady() {
        return RootAccess.independentlyAuthorized() && RuntimeSettings.automaticRootAllowed(activity);
    }

    private void retryRecovery(String action) {
        if (running) return;
        running = true;
        log(action, OperationLog.Result.STARTED);
        if (showing()) dialog.dismiss();
        connectRoot();
    }

    private void connectRoot() {
        boolean auxiliarySaved = SystemKeepAlive.requested(activity) && SystemKeepAlive.automatic(activity)
                || SystemKeepAlive.prepare(activity);
        logSaved("系统辅助保活选项", auxiliarySaved);
        auxiliarySettingsNote = auxiliarySaved ? "" : "系统辅助保活设置未保存，请重试。\n";
        dialog = Design.show(new AlertDialog.Builder(activity)
                .setTitle("正在检查独立授权")
                .setMessage("如果车机显示授权提示，请按屏幕提示操作。")
                .setCancelable(false));
        enableRoot.accept(this::setupSystemKeepAlive);
    }

    private void setupSystemKeepAlive() {
        if (!running || activity.isFinishing() || activity.isDestroyed()) return;
        boolean available = rootReady();
        log("独立授权检查", available ? OperationLog.Result.SUCCEEDED : OperationLog.Result.FAILED);
        if (!available) {
            finish(savedSettingsNote + auxiliarySettingsNote + "独立 Root 暂不可用。"
                    + (auxiliarySettingsNote.isEmpty() ? "可以先完成系统辅助授权，再重试独立 Root。" : ""));
            return;
        }
        if ("已启用".equals(SystemKeepAlive.state(activity))) finish(savedSettingsNote);
        else {
            dialog.setTitle("正在启用系统辅助保活");
            enableSystemKeepAlive.accept(result -> finish(savedSettingsNote + result));
        }
    }

    private void finish(String note) {
        running = false;
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (showing()) dialog.dismiss();
        showResult(note);
    }

    private void showResult(String note) {
        RuntimePolicy.Snapshot state = RuntimeSettings.snapshot(activity);
        boolean overlayAllowed = Settings.canDrawOverlays(activity);
        SharedPreferences options = activity.getSharedPreferences("connection", 0);
        boolean invisibleEnabled = state.keepAlive && options.getBoolean("overlay", true)
                && options.getBoolean("invisibleOverlay", false);
        boolean needsOverlay = invisibleEnabled && !overlayAllowed;
        resultNote = note;
        shownSystemState = SystemKeepAlive.state(activity);
        boolean needsSystemPermission = "授权待恢复".equals(shownSystemState);
        boolean needsSystemBinding = "等待系统绑定".equals(shownSystemState);
        boolean independentRoot = rootReady();
        boolean healthy = RuntimeSettings.healthy(activity);
        boolean needsWakeUpdate = healthy && state.keepAlive && "恢复服务待更新".equals(shownSystemState);
        boolean needsRoot = state.keepAlive && !independentRoot && !needsWakeUpdate;
        shownRootState = rootStatus(state, healthy, independentRoot);
        PowerManager power = activity.getSystemService(PowerManager.class);
        boolean exemptFromBatteryOptimization = power != null && power.isIgnoringBatteryOptimizations(activity.getPackageName());
        LinearLayout content = Design.column(activity);
        int inset = Design.dp(activity, 24);
        content.setPadding(inset, 0, inset, 0);
        String next = needsWakeUpdate ? "请先更新恢复服务" : needsSystemPermission ? "下一步，完成系统辅助授权"
                : needsOverlay ? "下一步，允许星匣显示悬浮窗" : needsRoot ? "请重试独立授权"
                : needsSystemBinding ? "请检查系统绑定" : null;
        if (next != null) {
            TextView prompt = Design.text(activity, next, 21);
            prompt.setTextColor(Design.ACCENT);
            content.addView(prompt);
        }
        LinearLayout groups = new LinearLayout(activity);
        LinearLayout services = Design.column(activity);
        LinearLayout permissions = Design.column(activity);
        groups.addView(services, new LinearLayout.LayoutParams(0, -2, 1));
        groups.addView(permissions, new LinearLayout.LayoutParams(0, -2, 1));
        content.addView(groups);
        addStatus(services, "后台保活 · " + (!healthy ? "暂无法读取" : state.keepAlive ? "已开启" : "未开启"),
                !healthy ? Design.YELLOW : state.keepAlive ? Design.GREEN : Design.RED);
        addStatus(services, "开机自启 · " + (!healthy ? "暂无法读取" : state.autoStart ? "已开启" : "未开启"),
                !healthy ? Design.YELLOW : state.autoStart ? Design.GREEN : Design.RED);
        statusBarStatus = Design.text(activity, "", 18);
        services.addView(statusBarStatus);
        addStatus(services, "电池优化 · " + (power == null ? "暂无法读取" : exemptFromBatteryOptimization ? "已忽略" : "未忽略"),
                power == null ? Design.YELLOW : exemptFromBatteryOptimization ? Design.GREEN : Design.MUTED);
        addStatus(permissions, "系统辅助保活 · " + shownSystemState,
                "已启用".equals(shownSystemState) ? Design.GREEN : "未启用".equals(shownSystemState) ? Design.RED : Design.YELLOW);
        overlayStatus = Design.text(activity, "", 18);
        permissions.addView(overlayStatus);
        addStatus(permissions, shownRootState,
                !healthy ? Design.YELLOW : independentRoot ? Design.GREEN : state.rootAllowed ? Design.YELLOW : Design.RED);
        notificationSettings = Design.button(activity, "打开星匣通知设置", this::requestNotificationSettings);
        Design.addButton(content, notificationSettings);
        if (!note.isEmpty()) content.addView(Design.text(activity, note, 18));
        if (needsWakeUpdate) {
            Design.addButton(content, Design.button(activity, "更新恢复服务",
                    () -> retryRecovery("更新恢复服务")));
        }
        if (needsSystemBinding) {
            Design.addButton(content, Design.button(activity, "检查系统绑定", this::requestSystemPermission));
        }
        Design.addButton(content, Design.button(activity, "电池优化设置",
                this::requestBatterySettings));
        AlertDialog.Builder result = new AlertDialog.Builder(activity).setTitle("保活设置结果")
                .setView(Design.scroll(activity, content));
        int actions = (needsOverlay ? 1 : 0) + (needsSystemPermission ? 1 : 0) + (needsRoot ? 1 : 0);
        if (actions > 0 && actions < 3) result.setNegativeButton("稍后授权", null);
        if (needsSystemPermission) result.setPositiveButton("系统辅助授权", (d, w) -> requestSystemPermission());
        if (needsOverlay) {
            if (needsSystemPermission) result.setNeutralButton("悬浮窗授权", (d, w) -> requestOverlayPermission());
            else result.setPositiveButton("悬浮窗授权", (d, w) -> requestOverlayPermission());
        }
        if (needsRoot) {
            if (actions == 3) result.setNegativeButton("重试独立授权", (d, w) -> retryRecovery("重试独立授权"));
            else if (actions == 2) result.setNeutralButton("重试独立授权", (d, w) -> retryRecovery("重试独立授权"));
            else result.setPositiveButton("重试独立授权", (d, w) -> retryRecovery("重试独立授权"));
        }
        if (actions == 0) result.setPositiveButton("完成", null);
        dialog = Design.show(result);
        TextView status = statusBarStatus;
        dialog.setOnDismissListener(d -> {
            if (statusBarStatus == status) {
                statusBarStatus = null;
                overlayStatus = null;
                notificationSettings = null;
            }
        });
        refreshWindowStatuses();
    }

    void refreshLiveStatus() {
        if (statusBarStatus == null || !showing()) return;
        RuntimePolicy.Snapshot state = RuntimeSettings.snapshot(activity);
        boolean healthy = RuntimeSettings.healthy(activity);
        if (!SystemKeepAlive.state(activity).equals(shownSystemState)
                || !rootStatus(state, healthy, rootReady()).equals(shownRootState)) {
            finish(resultNote);
            return;
        }
        refreshWindowStatuses();
    }

    private static String rootStatus(RuntimePolicy.Snapshot state, boolean healthy, boolean independentRoot) {
        return "独立 Root 授权 · " + (!healthy ? "暂无法读取" : independentRoot ? "可用"
                : state.rootAllowed ? "等待恢复" : "未开启");
    }

    private void refreshWindowStatuses() {
        RuntimePolicy.Snapshot state = RuntimeSettings.snapshot(activity);
        SharedPreferences options = activity.getSharedPreferences("connection", 0);
        boolean healthy = RuntimeSettings.healthy(activity);
        Design.StatusEntryState statusBar = Design.StatusEntryState.read(activity, healthy);
        updateStatus(statusBarStatus, "状态栏入口 · " + statusBar.label, statusBar.color);
        notificationSettings.setVisibility(statusBar == Design.StatusEntryState.BLOCKED ? View.VISIBLE : View.GONE);
        boolean enabled = state.keepAlive && options.getBoolean("overlay", true)
                && options.getBoolean("invisibleOverlay", false);
        boolean permitted = enabled && Settings.canDrawOverlays(activity);
        boolean attached = permitted && ConsoleService.overlayAttached(true);
        String label = "无感悬浮窗 · " + (!healthy ? "暂无法读取" : !enabled ? "未开启"
                : !permitted ? "等待系统授权" : attached ? "已生效" : "等待窗口显示");
        updateStatus(overlayStatus, label, !healthy ? Design.YELLOW : !enabled ? Design.RED
                : attached ? Design.GREEN : Design.YELLOW);
    }

    private void addStatus(LinearLayout content, String label, int color) {
        TextView text = Design.text(activity, "", 18);
        content.addView(text);
        updateStatus(text, label, color);
    }

    private void updateStatus(TextView text, String label, int color) {
        if (label.contentEquals(text.getText())) return;
        text.setText(label);
        Design.setStatusDot(text, color, false);
        log(label, OperationLog.Result.STATE);
    }

    private void requestBatterySettings() {
        boolean opened = openBatterySettings(activity);
        log("打开电池优化设置", opened ? OperationLog.Result.DISPATCHED : OperationLog.Result.FAILED);
        if (opened) waitingForPermission = true;
        else finish("请在车机的电池或应用管理中查看星匣的电池优化设置。");
    }

    private void requestNotificationSettings() {
        String packageName = activity.getPackageName();
        NotificationManager manager = activity.getSystemService(NotificationManager.class);
        boolean channelBlocked = manager != null && manager.areNotificationsEnabled();
        boolean opened = channelBlocked && startSystemSettings(activity,
                new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, ConsoleService.SESSION_CHANNEL));
        if (!opened) {
            opened = startSystemSettings(activity, new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName));
        }
        if (!opened) {
            opened = startSystemSettings(activity, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)));
        }
        log("打开星匣通知设置", opened ? OperationLog.Result.DISPATCHED : OperationLog.Result.FAILED);
        if (opened) waitingForPermission = true;
        else finish(savedSettingsNote + auxiliarySettingsNote + "请在车机的应用管理中允许星匣后台通知。");
    }

    private void requestOverlayPermission() {
        if (Settings.canDrawOverlays(activity)) {
            activity.refreshFirstUsePermissions();
            finish(savedSettingsNote);
            return;
        }
        waitingForPermission = openOverlaySettings.getAsBoolean();
        log("打开悬浮窗授权", waitingForPermission ? OperationLog.Result.DISPATCHED : OperationLog.Result.FAILED);
        if (!waitingForPermission) {
            // The permission button dismisses its dialog after this callback returns.
            activity.getWindow().getDecorView().post(() -> finish(savedSettingsNote
                    + "车机无法打开悬浮窗授权页面。请在车机权限管理中允许星匣显示悬浮窗。"));
        }
    }

    static boolean openBatterySettings(Activity activity) {
        PowerManager power = activity.getSystemService(PowerManager.class);
        if (power != null && !power.isIgnoringBatteryOptimizations(activity.getPackageName())) {
            Intent request = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.fromParts("package", activity.getPackageName(), null));
            if (startSystemSettings(activity, request)) return true;
        }
        return startSystemSettings(activity, new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
    }

    private static boolean startSystemSettings(Activity activity, Intent intent) {
        try {
            activity.startActivity(intent);
            return true;
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    private void requestSystemPermission() {
        try {
            activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            log("打开系统辅助授权", OperationLog.Result.DISPATCHED);
            waitingForPermission = true;
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            log("打开系统辅助授权", OperationLog.Result.FAILED);
            finish("请在车机权限管理中检查星匣的辅助保活授权。");
        }
    }

    void saveResult(Bundle state) {
        if (!running && !waitingForPermission && (statusBarStatus == null || !showing())) return;
        Bundle result = new Bundle();
        result.putString("attempt", attempt);
        result.putString("settingsNote", savedSettingsNote);
        result.putString("auxiliaryNote", auxiliarySettingsNote);
        state.putBundle(RESULT_STATE, result);
    }

    void restoreResult(Bundle result) {
        attempt = result.getString("attempt", "-");
        savedSettingsNote = result.getString("settingsNote", "");
        auxiliarySettingsNote = result.getString("auxiliaryNote", "");
        waitingForPermission = true;
    }

    void resumed() {
        if (!waitingForPermission) return;
        waitingForPermission = false;
        activity.refreshFirstUsePermissions();
        finish(savedSettingsNote + auxiliarySettingsNote);
    }

    void close() {
        running = false;
        if (showing()) dialog.dismiss();
    }

    private void logSaved(String action, boolean saved) {
        log(action, saved ? OperationLog.Result.SUCCEEDED : OperationLog.Result.FAILED);
    }

    private void log(String action, OperationLog.Result result) {
        OperationLog.event(attempt, LOG_MODULE, action, result, 0);
    }
}
