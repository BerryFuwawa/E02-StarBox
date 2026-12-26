package com.e02.starbox.preview;

import com.e02.rootconsole.UserSettingReference;
import java.util.LinkedHashMap;
import java.util.Map;

final class MediaPreferenceBackup {
    enum Option {
        CAST("视频投送自启", "开", "关"),
        MIRROR("Apple 镜像自启", "开", "关"),
        PIN("镜像需要连接码", "开", "关"),
        SIZE("镜像分辨率", "720p", "1080p"),
        FPS("镜像帧率", "30", "60"),
        MICROPHONE("喊麦模式", "java80", "java40", "java40split", "native"),
        KEEP_ALIVE("后台保活"),
        AUTOSTART("开机自启"),
        OVERLAY("保活悬浮窗"),
        INVISIBLE("无感悬浮窗"),
        STATUS_BAR("状态栏保活"),
        REMOTE_WEB(UserSettingReference.REMOTE_WEB),
        REMOTE_ADB(UserSettingReference.REMOTE_ADB),
        REMOTE_AUTO(UserSettingReference.REMOTE_AUTO),
        CLIPBOARD("同步其他应用剪贴板"),
        UPDATE("打开时检查更新"),
        CARPLAY_SCALE("CarPlay 分辨率比例", CarPlayPreferenceBackup.allowedScales()),
        CARPLAY_FPS("CarPlay 帧率", CarPlayPreferenceBackup.allowedRates()),
        CARPLAY_WIFI_MODE("CarPlay Wi-Fi 连接方式", CarPlayPreferenceBackup.allowedWifiModes()),
        CARPLAY_AUTO_CONNECT("CarPlay 随星匣启动自动连接", "开", "关"),
        CARPLAY_HIDE_TOP_BAR("CarPlay 隐藏状态栏", "开", "关"),
        CARPLAY_HIDE_BOTTOM_BAR("CarPlay 隐藏导航栏", "开", "关"),
        CARPLAY_SMOOTH_VIDEO("CarPlay 流畅视频", "开", "关"),
        CARPLAY_DIRECT_VIDEO("CarPlay 直接视频输出", "开", "关"),
        CARPLAY_NO_SAFE_AREA("CarPlay 忽略显示安全区", "开", "关"),
        CARPLAY_BUFFERED_MUSIC("CarPlay 缓冲音乐", "开", "关"),
        CARPLAY_ADVANCED_AUDIO("CarPlay 高级音频通道映射", "开", "关"),
        CARPLAY_NAVIGATION_CHANNEL("CarPlay 导航音频流", CarPlayTuningBackup.allowedNavigationChannels()),
        CARPLAY_WIRELESS_BUFFER("CarPlay 无线音乐缓冲", CarPlayTuningBackup.allowedBuffers()),
        CARPLAY_WIRED_BUFFER("CarPlay USB 音乐缓冲", CarPlayTuningBackup.allowedBuffers()),
        CARPLAY_RETRY_QUALITY("CarPlay 首帧超时降低画质", "开", "关"),
        CARPLAY_BUBBLE("CarPlay 桌面悬浮窗", "开", "关");

        final String label;
        final String[] choices;
        final boolean appOption;

        Option(String label, String... choices) {
            this.label = label;
            this.choices = choices;
            this.appOption = false;
        }

        Option(String label) {
            this.label = label;
            this.choices = new String[]{"开", "关"};
            this.appOption = true;
        }

        String display(String value) {
            if (this == FPS || this == CARPLAY_FPS) return value + " 帧";
            if (this == CARPLAY_SCALE) return value + "%";
            if (this == CARPLAY_WIFI_MODE) return CarPlayPreferenceBackup.displayWifiMode(value);
            if (this == CARPLAY_NAVIGATION_CHANNEL) return "0".equals(value) ? "自动" : "通道 " + value;
            if (this == CARPLAY_WIRELESS_BUFFER || this == CARPLAY_WIRED_BUFFER) return value + " 毫秒";
            if (this == MICROPHONE) {
                switch (value) {
                    case "java80": return "标准";
                    case "java40": return "精简";
                    case "java40split": return "精简 · 连续供声";
                    case "native": return "原生";
                    default: break;
                }
            }
            return value;
        }

        boolean remote() { return this == REMOTE_WEB || this == REMOTE_ADB || this == REMOTE_AUTO; }
    }

    static Map<Option, String> read(Map<String, ?> data) {
        Map<Option, String> result = new LinkedHashMap<>();
        for (Option option : Option.values()) {
            Object value = data.get(option.label);
            if (!data.containsKey(option.label) || "无记录".equals(value) || "无法判断".equals(value)) continue;
            boolean valid = false;
            for (String choice : option.choices) valid |= choice.equals(value);
            if (!valid) throw new IllegalArgumentException("请检查备份中的「" + option.label + "」");
            result.put(option, (String)value);
        }
        return result;
    }

    static Map<Option, String> changes(Map<Option, String> current, Map<Option, String> requested) {
        Map<Option, String> changes = new LinkedHashMap<>();
        for (Map.Entry<Option, String> item : requested.entrySet()) {
            if (!item.getValue().equals(current.get(item.getKey()))) changes.put(item.getKey(), item.getValue());
        }
        return changes;
    }
}
