package com.e02.starbox.preview;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import com.e02.rootconsole.Design;
import com.e02.rootconsole.OperationLog;
import com.e02.rootconsole.PhoneCompanion;
import com.e02.rootconsole.UserSettingReference;
import com.e02.starbox.preview.MediaPreferenceBackup.Option;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

public final class MediaSettingsDialog {
    private static final int SAVE_FILE = 161;
    private static final int OPEN_FILE = 162;
    private static final int SAVE_APK = 163;
    private static final int SAVE_RECOVERY = 164;
    private final Activity activity;
    private final Runnable refreshSettings;

    private MediaSettingsDialog(Activity activity, Runnable refreshSettings) {
        this.activity = activity;
        this.refreshSettings = refreshSettings;
    }

    public static void open(Activity activity, Runnable refreshSettings) {
        open(activity, refreshSettings, null);
    }

    public static void open(Activity activity, Runnable refreshSettings, Runnable checkUpgrade) {
        MediaSettingsDialog page = new MediaSettingsDialog(activity, refreshSettings);
        LinearLayout content = Design.column(activity);
        content.addView(Design.text(activity, "系统升级前，建议把恢复包另存到手机、电脑或 U 盘。", 17));
        AlertDialog dialog = Design.show(new AlertDialog.Builder(activity).setTitle("设置备份")
                .setView(Design.scroll(activity, content))
                .setPositiveButton("复制备份", (d, w) -> page.copy())
                .setNeutralButton("从备份恢复", (d, w) -> page.paste())
                .setNegativeButton("关闭", null));
        Design.addButton(content, Design.button(activity, "保存恢复包", () -> {
            if (page.pickApk(true)) dialog.dismiss();
        }));
        Design.addButton(content, Design.button(activity, "从文件恢复", () -> {
            if (page.pickFile(false)) dialog.dismiss();
        }));
        Design.addButton(content, Design.button(activity, "发送到手机助手", page::sendToPhone));
        Design.addButton(content, Design.button(activity, "发送恢复包到手机", page::sendRecoveryToPhone));
        Design.addButton(content, Design.button(activity, "保存备份文件", () -> {
            if (page.pickFile(true)) dialog.dismiss();
        }));
        Design.addButton(content, Design.button(activity, "保存当前安装包", () -> {
            if (page.pickApk(false)) dialog.dismiss();
        }));
        if (checkUpgrade != null) {
            Design.addButton(content, Design.button(activity, "升级后检查", () -> {
                dialog.dismiss();
                checkUpgrade.run();
            }));
        }
    }

    private boolean pickFile(boolean save) {
        Intent intent = new Intent(save ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(save ? "application/json" : "*/*");
        if (save) intent.putExtra(Intent.EXTRA_TITLE, RecoveryArchive.SETTINGS);
        try {
            activity.startActivityForResult(intent, save ? SAVE_FILE : OPEN_FILE);
            return true;
        } catch (ActivityNotFoundException unavailable) {
            fileStatus("车机没有可用的文件选择器，请使用手机助手或剪贴板。");
            return false;
        }
    }

    private boolean pickApk(boolean recovery) {
        if (installedApk() == null) {
            backupSaveFailed(recovery, "当前安装无法导出为单个安装包，请使用原安装文件。");
            return false;
        }
        String versionedName = "E02-Starbox";
        try {
            String version = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
            if (version != null && version.matches("[0-9A-Za-z][0-9A-Za-z.-]{0,63}")) {
                versionedName += "-v" + version;
            }
        } catch (PackageManager.NameNotFoundException unavailable) {
            // The installed file is still readable from ApplicationInfo.
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(recovery ? "application/zip" : "application/vnd.android.package-archive")
                .putExtra(Intent.EXTRA_TITLE, versionedName + (recovery ? "-恢复包.zip" : ".apk"));
        try {
            activity.startActivityForResult(intent, recovery ? SAVE_RECOVERY : SAVE_APK);
            return true;
        } catch (ActivityNotFoundException unavailable) {
            backupSaveFailed(recovery, "车机没有可用的文件选择器，请保留原安装文件。");
            return false;
        }
    }

    private File installedApk() {
        ApplicationInfo application = activity.getApplicationInfo();
        if (application.splitSourceDirs != null && application.splitSourceDirs.length != 0) return null;
        File apk = new File(application.sourceDir);
        return apk.isFile() && apk.canRead() ? apk : null;
    }

    public static void fileResult(Activity activity, int request, int result, Intent data, Runnable refreshSettings) {
        if (request == SAVE_APK || request == SAVE_RECOVERY) {
            boolean recovery = request == SAVE_RECOVERY;
            MediaSettingsDialog dialog = new MediaSettingsDialog(activity, refreshSettings);
            if (result == Activity.RESULT_CANCELED) {
                OperationLog.status(activity.getFilesDir(), "软件设置", recovery ? "已取消保存恢复包" : "已取消保存安装包");
            } else if (result == Activity.RESULT_OK && data != null && data.getData() != null) {
                if (recovery) dialog.saveRecovery(data.getData());
                else dialog.saveApk(data.getData());
            } else {
                dialog.backupSaveFailed(recovery, "未取得保存位置，请重新选择。");
            }
            return;
        }
        if ((request != SAVE_FILE && request != OPEN_FILE) || result != Activity.RESULT_OK
                || data == null || data.getData() == null) return;
        MediaSettingsDialog dialog = new MediaSettingsDialog(activity, refreshSettings);
        if (request == SAVE_FILE) dialog.saveFile(data.getData());
        else dialog.openFile(data.getData());
    }

    private void saveRecovery(Uri document) {
        byte[] settings = new JSONObject(backup()).toString().getBytes(StandardCharsets.UTF_8);
        fileStatus("正在保存并核对恢复包。");
        new Thread(() -> {
            try {
                File installer = installedApk();
                if (installer == null) throw new IOException("Installed APK unavailable");
                ContentResolver resolver = activity.getContentResolver();
                RecoveryArchive.saveVerified(installer, settings,
                        () -> resolver.openOutputStream(document, "wt"), () -> resolver.openInputStream(document));
            } catch (IOException | SecurityException error) {
                backupSaveFailed(true, "恢复包保存失败或核对未通过，请重新选择位置保存。");
                return;
            }
            OperationLog.status(activity.getFilesDir(), "软件设置", "恢复包已保存并核对");
            fileStatus("已保存并核对安装包和设置。");
        }, "starbox-recovery-save").start();
    }

    private void saveApk(Uri document) {
        fileStatus("正在保存并核对安装包。");
        new Thread(() -> {
            try {
                File source = installedApk();
                if (source == null) throw new IOException("Installed APK unavailable");
                ContentResolver resolver = activity.getContentResolver();
                byte[] buffer = new byte[64 * 1024];
                try (InputStream input = new FileInputStream(source);
                     OutputStream output = resolver.openOutputStream(document, "wt")) {
                    if (output == null) throw new IOException("No APK destination");
                    for (int count; (count = input.read(buffer)) != -1; ) output.write(buffer, 0, count);
                }
                try (InputStream original = new FileInputStream(source);
                     InputStream saved = resolver.openInputStream(document)) {
                    if (saved == null) throw new IOException("Cannot read exported APK");
                    DataInputStream readback = new DataInputStream(saved);
                    byte[] written = new byte[buffer.length];
                    for (int count; (count = original.read(buffer)) != -1; ) {
                        readback.readFully(written, 0, count);
                        for (int index = 0; index < count; index++) {
                            if (buffer[index] != written[index]) throw new IOException("APK readback differs");
                        }
                    }
                    if (readback.read() != -1) throw new IOException("Extra bytes in exported APK");
                }
            } catch (IOException | SecurityException error) {
                backupSaveFailed(false, "安装包未通过完整性检查，请重新保存。");
                return;
            }
            OperationLog.status(activity.getFilesDir(), "软件设置", "当前安装包已保存并核对");
            fileStatus("当前安装包已保存并核对。");
        }, "starbox-apk-save").start();
    }

    private void backupSaveFailed(boolean recovery, String message) {
        OperationLog.status(activity.getFilesDir(), "软件设置", recovery ? "恢复包保存未完成" : "安装包备份未完成");
        fileStatus(message);
    }

    private void saveFile(Uri document) {
        byte[] bytes = new JSONObject(backup()).toString().getBytes(StandardCharsets.UTF_8);
        new Thread(() -> {
            try (OutputStream stream = activity.getContentResolver().openOutputStream(document, "wt")) {
                if (stream == null) throw new IOException("No backup destination");
                stream.write(bytes);
            } catch (IOException | SecurityException error) {
                fileStatus("保存备份文件失败，请重新选择保存位置。");
                return;
            }
            OperationLog.status(activity.getFilesDir(), "软件设置", "设置备份文件已保存");
            fileStatus("已保存星匣设置备份");
        }, "starbox-settings-save").start();
    }

    private void openFile(Uri document) {
        new Thread(() -> {
            Map<Option, String> requested;
            try (InputStream stream = activity.getContentResolver().openInputStream(document)) {
                if (stream == null) throw new IOException("No backup file");
                requested = readRequested(RecoveryArchive.readSettings(stream));
            } catch (IOException | SecurityException error) {
                fileStatus("无法读取备份文件，请重新选择。");
                return;
            } catch (JSONException invalid) {
                fileStatus("请选择完整的星匣设置备份文件。");
                return;
            } catch (IllegalArgumentException invalid) {
                fileStatus(invalid.getMessage());
                return;
            }
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed()) preview(requested);
            });
        }, "starbox-settings-open").start();
    }

    private void fileStatus(String message) {
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed())
                Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
        });
    }

    private Map<Option, String> current() {
        MediaRuntime media = MediaRuntime.get(activity);
        AirPlayRuntime apple = AirPlayRuntime.get(activity);
        MirrorDisplaySettings display = apple.displaySettings();
        Map<Option, String> result = new EnumMap<>(Option.class);
        result.put(Option.CAST, media.autoStart() ? "开" : "关");
        result.put(Option.MIRROR, AirPlayService.autoStart(activity) ? "开" : "关");
        result.put(Option.PIN, apple.requiresPin() ? "开" : "关");
        result.put(Option.SIZE, display.resolution);
        result.put(Option.FPS, Integer.toString(display.fps));
        result.put(Option.MICROPHONE, media.audio.mode());
        Map<String, String> appSettings = UserSettingReference.current(activity);
        for (Option option : Option.values()) {
            if (option.appOption) result.put(option, appSettings.get(option.label));
        }
        CarPlayPreferenceBackup.read(activity, result);
        CarPlayTuningBackup.read(activity, result);
        return result;
    }

    private Map<String, String> backup() {
        Map<String, String> data = new LinkedHashMap<>();
        for (Map.Entry<Option, String> item : current().entrySet()) {
            data.put(item.getKey().label, item.getValue());
        }
        return data;
    }

    private void sendToPhone() {
        boolean offered = PhoneCompanion.offerSettingsBackup(new JSONObject(backup()).toString());
        String status = offered ? "设置备份已交给手机助手" : "手机助手未连接，设置备份未发送";
        OperationLog.status(activity.getFilesDir(), "软件设置", status);
        Toast.makeText(activity, offered ? "请在手机助手点击「下载设置备份」" : "请先配对手机助手", Toast.LENGTH_LONG).show();
    }

    private void sendRecoveryToPhone() {
        File installer = installedApk();
        if (installer == null) {
            fileStatus("未能读取完整安装包，请使用「保存设置备份」。");
            return;
        }
        byte[] settings = new JSONObject(backup()).toString().getBytes(StandardCharsets.UTF_8);
        if (PhoneCompanion.connected()) fileStatus("正在准备恢复包。");
        PhoneCompanion.prepareRecoveryArchive(activity.getApplicationContext(), destination ->
                RecoveryArchive.saveVerified(installer, settings,
                        () -> new FileOutputStream(destination), () -> new FileInputStream(destination)),
                this::fileStatus);
    }

    private void copy() {
        Map<String, String> data = backup();
        ClipboardManager clipboard = (ClipboardManager)activity.getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("星匣设置", new JSONObject(data).toString()));
        OperationLog.status(activity.getFilesDir(), "软件设置", "设置备份已复制");
        Toast.makeText(activity, "已复制 " + data.size() + " 项设置", Toast.LENGTH_SHORT).show();
    }

    private void paste() {
        EditText input = new EditText(activity);
        Design.input(input, "星匣设置备份", false);
        input.setSingleLine(false);
        input.setMaxLines(5);
        input.setHint("在此粘贴备份内容");
        AlertDialog dialog = Design.show(new AlertDialog.Builder(activity).setTitle("从备份恢复")
                .setView(input).setPositiveButton("查看改动", null).setNegativeButton("取消", null));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                Map<Option, String> requested = readRequested(input.getText().toString());
                dialog.dismiss();
                preview(requested);
            } catch (JSONException invalid) {
                input.setError("请粘贴完整的星匣设置备份");
            } catch (IllegalArgumentException invalid) {
                input.setError(invalid.getMessage());
            }
        });
    }

    private static Map<Option, String> readRequested(String text) throws JSONException {
        JSONObject json = new JSONObject(text.trim());
        Map<String, Object> data = new LinkedHashMap<>();
        for (Option option : Option.values()) {
            if (json.has(option.label)) data.put(option.label, json.get(option.label));
        }
        Map<Option, String> requested = MediaPreferenceBackup.read(data);
        if (requested.isEmpty()) throw new IllegalArgumentException("备份中没有可核对的设置");
        return requested;
    }

    private void preview(Map<Option, String> requested) {
        Map<Option, String> before = current();
        Map<Option, String> changes = MediaPreferenceBackup.changes(before, requested);
        if (changes.isEmpty()) {
            Toast.makeText(activity, "备份中可核对的设置均已一致", Toast.LENGTH_LONG).show();
            return;
        }
        StringBuilder review = new StringBuilder();
        for (Map.Entry<Option, String> item : changes.entrySet()) {
            Option key = item.getKey();
            review.append(key.label).append("　").append(key.display(before.get(key)))
                    .append(" → ").append(key.display(item.getValue())).append('\n');
        }
        if (changes.containsKey(Option.CARPLAY_SCALE) || changes.containsKey(Option.CARPLAY_FPS)) {
            review.append("\nCarPlay 画质设置在下次连接时生效。\n");
        }
        if (changes.containsKey(Option.CARPLAY_WIFI_MODE)) {
            review.append("\nCarPlay 连接方式在下次打开 CarPlay 时使用。需要时请重新填写 Wi-Fi 密码。\n");
        }
        if (changes.keySet().stream().anyMatch(Option::remote)) {
            review.append("\n内网穿透这里只恢复开关。服务器配置请在「内网穿透」页核对。若恢复了打开时启动，下次打开星匣时生效。\n");
        }
        Design.show(new AlertDialog.Builder(activity).setTitle("恢复 " + changes.size() + " 项星匣设置")
                .setMessage(review.toString().trim()).setPositiveButton("恢复", (d, w) -> {
                    Map<Option, String> now = current();
                    for (Option option : requested.keySet()) {
                        if (!before.get(option).equals(now.get(option))) {
                            preview(requested);
                            return;
                        }
                    }
                    restore(changes);
                }).setNegativeButton("取消", null));
    }

    private void restore(Map<Option, String> changes) {
        MediaRuntime media = MediaRuntime.get(activity);
        AirPlayRuntime apple = AirPlayRuntime.get(activity);
        StringBuilder message = new StringBuilder();
        Map<String, Boolean> appChanges = new LinkedHashMap<>();
        for (Map.Entry<Option, String> item : changes.entrySet()) {
            Option key = item.getKey();
            String value = item.getValue();
            if (key.appOption) {
                appChanges.put(key.label, "开".equals(value));
                continue;
            }
            try {
                switch (key) {
                    case CAST: media.autoStart("开".equals(value)); break;
                    case MIRROR: AirPlayService.autoStart(activity, "开".equals(value)); break;
                    case PIN: apple.setPinRequired("开".equals(value)); break;
                    case FPS:
                    case SIZE:
                        if (key == Option.FPS && changes.containsKey(Option.SIZE)) break;
                        MirrorDisplaySettings d = apple.displaySettings();
                        apple.displaySettings(changes.getOrDefault(Option.SIZE, d.resolution),
                                changes.getOrDefault(Option.FPS, Integer.toString(d.fps)));
                        break;
                    case MICROPHONE: media.audio.mode(value); break;
                    case CARPLAY_SCALE: CarPlayPreferenceBackup.restoreScale(activity, value); break;
                    case CARPLAY_FPS: CarPlayPreferenceBackup.restoreRate(activity, value); break;
                    case CARPLAY_WIFI_MODE: CarPlayPreferenceBackup.restoreWifiMode(activity, value); break;
                    case CARPLAY_AUTO_CONNECT: CarPlayPreferenceBackup.restoreAutoConnect(activity, value); break;
                    default: CarPlayTuningBackup.restore(activity, key, value); break;
                }
            } catch (IOException | IllegalStateException error) {
                message.append(key.label).append("　").append(error.getMessage()).append('\n');
            }
        }
        Map<String, String> appFailures = UserSettingReference.restore(activity, appChanges);
        if (!appChanges.isEmpty()) refreshSettings.run();
        for (Map.Entry<String, String> failure : appFailures.entrySet()) {
            message.append(failure.getKey()).append("　").append(failure.getValue()).append('\n');
        }
        Map<Option, String> remaining = MediaPreferenceBackup.changes(current(), changes);
        for (Option option : changes.keySet()) {
            if (appFailures.containsKey(option.label)) remaining.put(option, changes.get(option));
        }
        OperationLog.status(activity.getFilesDir(), "软件设置",
                remaining.isEmpty() && message.length() == 0 ? "设置恢复已核对" : "设置恢复未完成");
        if (remaining.isEmpty() && message.length() == 0) {
            String restored = "已恢复并核对 " + changes.size() + " 项星匣设置";
            Toast.makeText(activity, restored, Toast.LENGTH_LONG).show();
            return;
        }
        for (Option option : remaining.keySet()) message.append("\n待恢复　").append(option.label);
        AlertDialog.Builder result = new AlertDialog.Builder(activity).setTitle("恢复未完成")
                .setMessage(message.toString().trim()).setNegativeButton("关闭", null);
        if (!remaining.isEmpty()) result.setPositiveButton("重新核对", (d, w) -> preview(remaining));
        Design.show(result);
    }
}
