package com.e02.rootconsole;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** App preferences supported by the owner's settings backup. */
public final class UserSettingReference {
    public static final String KEEP_ALIVE = "后台保活";
    public static final String AUTOSTART = "开机自启";
    public static final String OVERLAY = "保活悬浮窗";
    public static final String INVISIBLE = "无感悬浮窗";
    public static final String STATUS_BAR = "状态栏保活";
    public static final String REMOTE_WEB = "网页回传";
    public static final String REMOTE_ADB = "远程 ADB";
    public static final String REMOTE_AUTO = "打开时启动内网穿透";
    public static final String CLIPBOARD = "同步其他应用剪贴板";
    public static final String UPDATE = "打开时检查更新";

    private enum RemoteOption {
        WEB(REMOTE_WEB, "console", true),
        ADB(REMOTE_ADB, "adb", false),
        AUTO(REMOTE_AUTO, "autoOnOpen", false);

        final String label, key;
        final boolean defaultValue;

        RemoteOption(String label, String key, boolean defaultValue) {
            this.label = label;
            this.key = key;
            this.defaultValue = defaultValue;
        }
    }

    private UserSettingReference() {}

    public static Map<String, String> current(Context c) {
        Map<String, String> values = new LinkedHashMap<>();
        RuntimePolicy.Snapshot lifecycle = RuntimeSettings.snapshot(c);
        boolean readable = RuntimeSettings.healthy(c);
        values.put(KEEP_ALIVE, readable ? value(lifecycle.keepAlive) : "无法判断");
        values.put(AUTOSTART, readable ? value(lifecycle.autoStart) : "无法判断");
        values.put(OVERLAY, value(c.getSharedPreferences("connection", 0).getBoolean("overlay", true)));
        values.put(INVISIBLE, value(c.getSharedPreferences("connection", 0).getBoolean("invisibleOverlay", false)));
        values.put(STATUS_BAR, value(StatusBarEntry.selected(c)));
        SharedPreferences remote = c.getSharedPreferences("remote", 0);
        for (RemoteOption option : RemoteOption.values()) {
            values.put(option.label, value(remote.getBoolean(option.key, option.defaultValue)));
        }
        values.put(CLIPBOARD, value(c.getSharedPreferences("phone", 0).getBoolean("crossClipboard", false)));
        values.put(UPDATE, value(c.getSharedPreferences("updates", 0).getBoolean("auto", true)));
        return values;
    }

    public static Map<String, String> restore(Context c, Map<String, Boolean> choices) {
        Map<String, String> failures = new LinkedHashMap<>();
        boolean lifecycleChanged = false;
        if (choices.containsKey(KEEP_ALIVE) || choices.containsKey(AUTOSTART)) {
            RuntimePolicy.Snapshot state = RuntimeSettings.snapshot(c);
            lifecycleChanged = RuntimeSettings.configure(c, choices.getOrDefault(KEEP_ALIVE, state.keepAlive),
                    choices.getOrDefault(AUTOSTART, state.autoStart), state.parkedRemote);
            if (lifecycleChanged) {
                if (choices.containsKey(KEEP_ALIVE)) SystemKeepAlive.syncOptions(c);
                RuntimeRecovery.cancel();
            } else {
                for (String key : new String[]{KEEP_ALIVE, AUTOSTART})
                    if (choices.containsKey(key)) failures.put(key, "设置未保存");
            }
        }
        restoreChoice(c, choices, failures, OVERLAY, "connection", "overlay", true);
        restoreChoice(c, choices, failures, INVISIBLE, "connection", "invisibleOverlay", false);
        restoreChoice(c, choices, failures, CLIPBOARD, "phone", "crossClipboard", false);
        restoreChoice(c, choices, failures, UPDATE, "updates", "auto", true);
        restoreRemote(c, choices, failures);
        if (choices.containsKey(STATUS_BAR)) {
            if (!StatusBarEntry.select(c, choices.get(STATUS_BAR))) failures.put(STATUS_BAR, StatusBarEntry.error);
        } else if (lifecycleChanged && !StatusBarEntry.sync(c)) {
            failures.put(STATUS_BAR, StatusBarEntry.error);
        }
        return failures;
    }

    private static void restoreRemote(Context c, Map<String, Boolean> choices, Map<String, String> failures) {
        if (!choices.containsKey(REMOTE_WEB) && !choices.containsKey(REMOTE_ADB)
                && !choices.containsKey(REMOTE_AUTO)) return;
        SharedPreferences prefs = c.getSharedPreferences("remote", 0);
        synchronized (RemoteService.class) {
            boolean busy = RemoteService.running || RemoteStartController.preparing()
                    || prefs.getBoolean("resumeRequested", false);
            boolean imported = prefs.getInt("mode", 0) != 0;
            Map<RemoteOption, Boolean> before = new EnumMap<>(RemoteOption.class);
            SharedPreferences.Editor edit = prefs.edit();
            for (RemoteOption option : RemoteOption.values()) {
                if (!choices.containsKey(option.label)) continue;
                if (busy) {
                    failures.put(option.label, "连接正在运行或恢复，请停止连接后再恢复这项设置");
                } else if (imported && option != RemoteOption.AUTO) {
                    failures.put(option.label, "当前使用导入配置，通道由该配置决定");
                } else {
                    before.put(option, prefs.contains(option.key) ? prefs.getBoolean(option.key, option.defaultValue) : null);
                    edit.putBoolean(option.key, choices.get(option.label));
                }
            }
            if (!before.isEmpty() && !edit.commit()) {
                SharedPreferences.Editor rollback = prefs.edit();
                for (Map.Entry<RemoteOption, Boolean> item : before.entrySet()) {
                    RemoteOption option = item.getKey();
                    if (item.getValue() == null) rollback.remove(option.key);
                    else rollback.putBoolean(option.key, item.getValue());
                    failures.put(option.label, "设置未保存");
                }
                rollback.commit();
            }
        }
    }

    private static void restoreChoice(Context c, Map<String, Boolean> choices, Map<String, String> failures,
                                      String label, String group, String key, boolean defaultValue) {
        if (!choices.containsKey(label)) return;
        SharedPreferences prefs = c.getSharedPreferences(group, 0);
        boolean before = prefs.getBoolean(key, defaultValue);
        if (!prefs.edit().putBoolean(key, choices.get(label)).commit()) {
            prefs.edit().putBoolean(key, before).commit();
            failures.put(label, "设置未保存");
        }
    }

    private static String value(boolean enabled) { return enabled ? "开" : "关"; }
}
