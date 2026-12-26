package com.e02.rootconsole;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Local failures only. Do not show diagnostic payloads from older builds. */
final class OperationLogPanel {
    static void show(Activity host) {
        File dir = host.getFilesDir();
        TextView text = Design.text(host, "正在读取…", 18);
        int pad = Design.dp(host, 22);
        text.setPadding(pad, pad, pad, pad);
        android.widget.LinearLayout body = Design.column(host);
        body.addView(text);
        AlertDialog dialog = Design.show(new AlertDialog.Builder(host)
                .setTitle("最近问题")
                .setView(Design.scroll(host, body))
                .setNegativeButton("关闭", null)
                .setNeutralButton("清空记录", (d, w) -> confirmClear(host, dir)));
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            String result;
            try {
                result = summary(dir);
            } catch (IOException error) {
                result = "暂时无法读取，请稍后重试。";
            }
            String message = result;
            main.post(() -> {
                if (dialog.isShowing()) text.setText(message);
            });
        }, "LocalProblems").start();
    }

    private static String summary(File dir) throws IOException {
        SimpleDateFormat date = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
        StringBuilder out = new StringBuilder();
        int count = 0;
        for (String[] row : OperationLog.read(dir)) {
            boolean timeout = "TIMEOUT".equals(row[7]);
            if (!timeout && !"FAILED".equals(row[7])) continue;
            if ("执行命令".equals(row[6])) continue;
            if (count++ == 20) break;
            if (out.length() > 0) out.append("\n\n");
            String action = OperationLabels.name(row[6]);
            if (action.startsWith("正在") || action.startsWith("开始")) action = action.substring(2);
            out.append(date.format(new Date(Long.parseLong(row[0])))).append("   ")
                    .append(OperationLabels.name(row[5])).append(" · ")
                    .append(action);
            if (!action.endsWith("超时") && !action.endsWith("失败")) out.append(timeout ? "超时" : "失败");
        }
        return out.length() == 0 ? "近期没有失败或超时记录。" : out.toString();
    }

    private static void confirmClear(Activity host, File dir) {
        Design.show(new AlertDialog.Builder(host).setTitle("清空本机记录？")
                .setMessage("已保存的设置和授权将保留。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", (d, w) -> new Thread(() -> {
                    OperationLog.clear(dir);
                    boolean cleared = OperationLog.files(dir).length == 0;
                    for (String name : new String[]{"app-events.log", "wake-observer-events",
                            "root-transport-events", "navigation-output-events", "startup-events", "audio-last-session.json",
                            "frpc/runtime.log", "adb-network.log", "bridge.log"}) {
                        File f = new File(dir, name);
                        if (f.exists() && !f.delete()) cleared = false;
                    }
                    String feedback = cleared ? "记录已清空" : "部分记录无法清理，请稍后重试";
                    host.runOnUiThread(() -> android.widget.Toast.makeText(host, feedback, 0).show());
                }, "ClearProblems").start()));
    }
}
