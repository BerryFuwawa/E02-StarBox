package com.e02.starbox.preview;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.e02.rootconsole.Design;
import com.e02.rootconsole.StarboxStyle;
import com.e02.starbox.example.E02PlayDiagnostics;
import com.e02.starbox.example.P145EasMapPort;
import com.shilapi.xcertplay.FlymeCarPlayMedia;
import com.shilapi.xcertplay.AirPlayPersistence;
import com.shilapi.xcertplay.DiPlayPreferences;
import com.shilapi.xcertplay.LauncherBubble;
import com.shilapi.xcertplay.StarboxCarPlay;
import com.shilapi.xcertplay.DriveSetup;

final class StarboxCarPlayQuickSettings {
    private static final String ACTIVITY = "com.shilapi.xcertplay.DiPlayActivity";
    private static final String FIRST_OPEN = "asked_auto_start";
    private static final int ACTION_TEXT_SIZE_SP = 22;

    private static TextView indicator(Activity host, LinearLayout parent, String title) {
        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = Design.text(host, title, 20);
        label.setTextColor(Design.TEXT);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        TextView value = Design.text(host, "", 20);
        value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        row.addView(value);
        parent.addView(row, new LinearLayout.LayoutParams(-1, Design.dp(host, 58)));
        return value;
    }

    private static void show(TextView view, String value, int color) {
        if (value.contentEquals(view.getText()) && view.getCurrentTextColor() == color) return;
        view.setTextColor(color);
        view.setText(value);
    }

    private static int navigationColor(String value) {
        switch (value) {
            case "已提交转向":
            case "已提交转向和车道":
            case "驻车投送中":
                return Design.GREEN;
            case "等待导航信息":
            case "等待路口信息":
            case "等待道路或全程距离":
            case "等待原厂选中":
            case "连接地图服务":
            case "已让出导航":
                return Design.MUTED;
            case "已收转向":
            case "已收转向和车道":
                return Design.ACCENT;
            case "待确认清除":
            case "地图接口异常":
            case "原厂导航监听未就绪":
                return Design.RED;
            default:
                return Design.YELLOW;
        }
    }

    static Runnable connection(Activity host, LinearLayout content) {
        CheckBox autoStart = new CheckBox(host);
        autoStart.setText("开机随星匣启动 CarPlay");
        autoStart.setTextSize(18);
        Design.toggle(autoStart);
        StarboxStyle.option(autoStart,"power");
        autoStart.setChecked(DiPlayPreferences.INSTANCE.autoConnect(host));
        autoStart.setOnCheckedChangeListener((button, enabled) -> {
            DiPlayPreferences.INSTANCE.saveAutoConnect(host, enabled);
            preferences(host).edit().putBoolean(FIRST_OPEN, true).apply();
        });
        Button open = Design.button(host, "打开 CarPlay", () -> firstOpen(host, autoStart));
        open.setTextSize(ACTION_TEXT_SIZE_SP);
        Design.actionColor(open, true);
        int icon = host.getResources().getIdentifier("ic_sidebar_carplay", "drawable", host.getPackageName());
        if (icon != 0) {
            Drawable image = host.getDrawable(icon);
            int size = Design.dp(host, 24);
            image.setBounds(0, 0, size, size);
            image.mutate().setTint(StarboxStyle.INK);
            open.setCompoundDrawablesRelative(image, null, null, null);
            open.setCompoundDrawablePadding(Design.dp(host, 8));
        }
        TextView status = Design.text(host, "", 30);
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        int diameter = Design.dp(host, 14);
        dot.setBounds(0, 0, diameter, diameter);
        status.setCompoundDrawablesRelative(dot, null, null, null);
        status.setCompoundDrawablePadding(Design.dp(host, 14));
        LinearLayout head = new LinearLayout(host);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout labels = Design.column(host);
        head.addView(labels, new LinearLayout.LayoutParams(0,-2,1));
        labels.addView(status);
        TextView hint = Design.text(host, "", 19);
        hint.setPadding(0, Design.dp(host, 8), 0, Design.dp(host, 8));
        labels.addView(hint);
        android.widget.ImageView preview = new android.widget.ImageView(host);
        preview.setImageResource(host.getResources().getIdentifier("starlake_link","drawable",host.getPackageName()));
        head.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            int visibility = r-l < Design.dp(host, 580) ? View.GONE : View.VISIBLE;
            if (preview.getVisibility()!=visibility) preview.setVisibility(visibility);
        });
        head.addView(preview,new LinearLayout.LayoutParams(Design.dp(host,218),Design.dp(host,144)));
        head.setMinimumHeight(Design.dp(host,178));
        content.addView(head,new LinearLayout.LayoutParams(-1,-2));
        Runnable[] refresh = new Runnable[1];
        Button stop = Design.button(host, "停止 CarPlay 服务", () -> {
            AlertDialog confirm = Design.show(new AlertDialog.Builder(host)
                    .setTitle("停止 CarPlay？")
                    .setMessage("本次连接将结束。再次打开 CarPlay 后才能重新连接。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("停止服务", (dialog, which) -> {
                        StarboxCarPlay.stopFromStarbox();
                        refresh[0].run();
                    }));
            Design.actionColor(confirm.getButton(AlertDialog.BUTTON_POSITIVE), false);
        });
        stop.setTextSize(ACTION_TEXT_SIZE_SP);
        Design.actionColor(stop, false);
        LinearLayout actions = new LinearLayout(host);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            boolean compact = r-l < Design.dp(host, 510);
            int mode = compact ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL;
            if (mode==actions.getOrientation()) return;
            actions.setOrientation(mode);
            int h = Design.dp(host, compact ? 58 : 72);
            open.setLayoutParams(new LinearLayout.LayoutParams(compact ? -1 : 0,h,compact ? 0 : 2));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(compact ? -1 : 0,h,compact ? 0 : 1);
            lp.setMarginStart(compact ? 0 : Design.dp(host,12));
            lp.topMargin = compact ? Design.dp(host,8) : 0;
            stop.setLayoutParams(lp);
        });
        actions.setGravity(Gravity.CENTER_VERTICAL);
        int buttonHeight = Design.dp(host, 72);
        actions.addView(open, new LinearLayout.LayoutParams(0, buttonHeight, 2));
        LinearLayout.LayoutParams stopLayout = new LinearLayout.LayoutParams(0, buttonHeight, 1);
        stopLayout.setMarginStart(Design.dp(host, 12));
        actions.addView(stop, stopLayout);
        content.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout links = Design.column(host);
        int inset = Design.dp(host, 18);
        links.setPadding(0, inset, 0, inset);
        TextView music = indicator(host, links, "原厂媒体中心");
        TextView keys = indicator(host, links, "方向盘按键");
        TextView navigation = indicator(host, links, "仪表与 HUD");
        content.addView(links);
        LinearLayout.LayoutParams divider = new LinearLayout.LayoutParams(-1, Design.dp(host, 1));
        divider.setMargins(0, inset, 0, Design.dp(host, 8));
        View line = new View(host);
        line.setBackgroundColor(Design.LINE);
        content.addView(line, divider);
        content.addView(autoStart, new LinearLayout.LayoutParams(-1, Design.dp(host, 64)));
        content.addView(Design.text(host, "后台等待网络和 iPhone，收到投影画面后自动打开。", 17));
        StarboxStyle.link(content, Design.button(host, "连接设置", () -> settings(host, "connection")), "wifi");
        StarboxStyle.link(content, Design.button(host, "常用 iPhone", () -> phones(host)), "wifi");
        StarboxStyle.link(content, Design.button(host, "连接检查", () -> setup(host)), "shield");
        refresh[0] = new Runnable() {
            private StarboxCarPlay.ServiceState last;
            private String lastHint = "";

            @Override public void run() {
                StarboxCarPlay.ServiceState state = StarboxCarPlay.serviceState();
                boolean online = state == StarboxCarPlay.ServiceState.CONNECTED;
                if (online) {
                    String card = FlymeCarPlayMedia.cardStatus();
                    String controls = FlymeCarPlayMedia.controlsStatus();
                    String route = E02PlayDiagnostics.navigationStatus();
                    show(music, card, "已接入".equals(card) ? Design.GREEN
                            : "未接入".equals(card) ? Design.YELLOW : Design.MUTED);
                    show(keys, controls, "已接管".equals(controls) ? Design.GREEN : Design.MUTED);
                    show(navigation, route, navigationColor(route));
                }
                String guidance = state==StarboxCarPlay.ServiceState.STOPPED || StarboxCarPlay.awaitingStartup()
                        ? StarboxCarPlay.connectionHint(host) : "";
                if (last == state && lastHint.equals(guidance)) return;
                lastHint = guidance;
                last = state;
                links.setVisibility(online ? View.VISIBLE : View.GONE);
                dot.setColor(online ? StarboxStyle.MINT : state==StarboxCarPlay.ServiceState.CONNECTING ? Design.YELLOW : Design.MUTED);
                open.setText(online ? "返回 CarPlay" : "打开 CarPlay");
                switch (state) {
                    case CONNECTING:
                        status.setText("等待 iPhone 连接");
                        hint.setText(StarboxCarPlay.awaitingStartup() ? guidance
                                : "请在 iPhone 上确认 CarPlay 连接请求。");
                        break;
                    case CONNECTED:
                        status.setText("iPhone 已连接");
                        hint.setText("可返回 CarPlay 播放音乐或开始导航。");
                        break;
                    case STOPPING:
                        status.setText("正在停止 CarPlay");
                        hint.setText("正在结束本次连接，请稍候。");
                        break;
                    case STOPPED:
                        status.setText("CarPlay 已关闭");
                        hint.setText(guidance);
                        break;
                }
                stop.setVisibility(state == StarboxCarPlay.ServiceState.STOPPED ? View.GONE : View.VISIBLE);
                stop.setEnabled(state == StarboxCarPlay.ServiceState.CONNECTING || online);
                open.setEnabled(state != StarboxCarPlay.ServiceState.STOPPING);
            }
        };
        refresh[0].run();
        return refresh[0];
    }

    static void settings(Activity host, LinearLayout content) {
        AirPlayPersistence settings = AirPlayPersistence.INSTANCE;
        check(host, content, "隐藏状态栏", settings.loadHideTopBar(host),
                enabled -> settings.saveHideTopBar(host, enabled));
        check(host, content, "隐藏导航栏", settings.loadHideBottomBar(host),
                enabled -> settings.saveHideBottomBar(host, enabled));
        check(host, content, "首帧超时后降低画质重试", DriveSetup.adaptive(host),
                enabled -> DriveSetup.adaptive(host, enabled));
        boolean bubble = settings.loadLauncherBubble(host);
        Button permission = Design.button(host, "允许显示悬浮窗", () -> overlayPermission(host));
        permission.setVisibility(bubble && !LauncherBubble.INSTANCE.permitted(host) ? View.VISIBLE : View.GONE);
        check(host, content, "桌面显示 CarPlay 悬浮窗", bubble, enabled -> {
            settings.saveLauncherBubble(host, enabled);
            boolean needsPermission = enabled && !LauncherBubble.INSTANCE.permitted(host);
            permission.setVisibility(needsPermission ? View.VISIBLE : View.GONE);
            if (!enabled) LauncherBubble.INSTANCE.onAppScreenShown();
            else if (needsPermission) overlayPermission(host);
        });
        StarboxStyle.link(content, permission, "shield");
        StarboxStyle.link(content, Design.button(host, "显示设置", () -> settings(host, "display")), "display");
        StarboxStyle.link(content, Design.button(host, "音频设置", () -> settings(host, "audio")), "sound");
    }

    private static void overlayPermission(Activity host) {
        if (LauncherBubble.INSTANCE.permitted(host)) return;
        Intent request = new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:" + host.getPackageName()));
        try {
            host.startActivity(request);
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            android.widget.Toast.makeText(host, "请在车机应用管理中允许星匣显示悬浮窗",
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private static void check(Activity host, LinearLayout content, String title, boolean value,
            java.util.function.Consumer<Boolean> save) {
        CheckBox toggle = new CheckBox(host);
        toggle.setText(title);
        toggle.setTextSize(18);
        Design.toggle(toggle);
        StarboxStyle.option(toggle,title.equals("隐藏状态栏")?"top":title.equals("隐藏导航栏")?"bottom":
                title.startsWith("桌面")?"window":"route");
        toggle.setChecked(value);
        toggle.setOnCheckedChangeListener((button, checked) -> save.accept(checked));
        content.addView(toggle, new LinearLayout.LayoutParams(-1, Design.dp(host, 72)));
    }

    private static void phones(Activity host) {
        String primary = DiPlayPreferences.INSTANCE.phoneAddress(host);
        String secondary = DriveSetup.backup(host);
        java.util.Map<String, String> devices = DriveSetup.bonded(host);
        String first = primary == null ? "未选择" : DiPlayPreferences.INSTANCE.phoneName(host);
        String other = secondary == null ? "未启用" : devices.getOrDefault(secondary, "未找到配对记录");
        Design.show(new AlertDialog.Builder(host).setTitle("常用 iPhone")
                .setMessage("首选    " + first + "\n备用    " + other
                        + "\n\n开机优先连接首选手机。蓝牙连接失败后才尝试备用手机，等待热点期间不会换机。更改在下次连接时生效。")
                .setNegativeButton("关闭", null)
                .setNeutralButton("选择首选", (d,w) -> selectPhone(host, false))
                .setPositiveButton("设置备用", (d,w) -> selectPhone(host, true)));
    }

    private static void selectPhone(Activity host, boolean backup) {
        String primary = DiPlayPreferences.INSTANCE.phoneAddress(host);
        if (backup && primary == null) {
            android.widget.Toast.makeText(host,"请先选择首选 iPhone", android.widget.Toast.LENGTH_SHORT).show();
            selectPhone(host, false);
            return;
        }
        java.util.Map<String,String> devices = DriveSetup.bonded(host);
        java.util.List<String> addresses = new java.util.ArrayList<>(devices.keySet());
        if (backup) addresses.remove(primary);
        java.util.List<String> labels = new java.util.ArrayList<>();
        for (String address : addresses) {
            String name = devices.get(address);
            labels.add(java.util.Collections.frequency(devices.values(), name) > 1
                    ? name + " · " + address.substring(Math.max(0, address.length()-5)) : name);
        }
        if (backup) labels.add("不使用备用手机");
        AlertDialog.Builder dialog = new AlertDialog.Builder(host)
                .setTitle(backup ? "选择备用 iPhone" : "选择首选 iPhone")
                .setNegativeButton("取消", null)
                .setNeutralButton("连接设置", (d,w) -> settings(host, "connection"));
        if (labels.isEmpty()) dialog.setMessage("请先打开蓝牙，在连接设置中配对 iPhone。");
        else dialog.setItems(labels.toArray(new String[0]), (d, i) -> {
            if (backup) DriveSetup.setBackup(host, i == addresses.size() ? null : addresses.get(i));
            else {
                String address = addresses.get(i);
                if (!address.equals(primary)) DriveSetup.setBackup(host, null);
                DiPlayPreferences.INSTANCE.savePhone(host, address, devices.get(address));
            }
            phones(host);
        });
        Design.show(dialog);
    }

    private static void setup(Activity host) {
        String step = DriveSetup.checklist(host);
        Design.show(new AlertDialog.Builder(host).setTitle("连接检查")
                .setMessage(step)
                .setNegativeButton("关闭", null)
                .setPositiveButton("连接设置", (d,w) -> settings(host, "connection")));
    }

    private static void firstOpen(Activity host, CheckBox autoStart) {
        SharedPreferences preferences = preferences(host);
        if (preferences.getBoolean(FIRST_OPEN, false) || DiPlayPreferences.INSTANCE.autoConnect(host)) {
            preferences.edit().putBoolean(FIRST_OPEN, true).apply();
            open(host);
            return;
        }
        Design.show(new AlertDialog.Builder(host)
                .setTitle("开机随星匣启动 CarPlay？")
                .setMessage("星匣会在后台等待 Wi-Fi 和已配对的 iPhone。收到 CarPlay 画面后自动打开，连接失败时不弹窗。")
                .setNegativeButton("暂不开启", (d, w) -> {
                    preferences.edit().putBoolean(FIRST_OPEN, true).apply();
                    open(host);
                })
                .setPositiveButton("开启并继续", (d, w) -> {
                    autoStart.setChecked(true);
                    open(host);
                }));
    }

    private static SharedPreferences preferences(Activity host) {
        return host.getSharedPreferences("feature-ui", 0);
    }

    private static Intent entry(Activity host) {
        return new Intent().setClassName(host.getPackageName(), ACTIVITY);
    }

    private static void open(Activity host) {
        StarboxCarPlay.allowManualConnection();
        host.startActivity(entry(host));
    }

    private static void settings(Activity host, String category) {
        host.startActivity(entry(host).putExtra("page", "settings").putExtra("starbox_settings", category));
    }
}
