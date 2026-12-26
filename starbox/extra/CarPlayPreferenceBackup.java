package com.e02.starbox.preview;

import android.content.Context;
import com.e02.starbox.preview.MediaPreferenceBackup.Option;
import com.shilapi.xcertplay.AirPlayPersistence;
import com.shilapi.xcertplay.DiPlayPreferences;
import com.shilapi.xcertplay.airplay.AirPlayDisplaySettings;
import com.shilapi.xcertplay.airplay.CarPlayDisplayScale;
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode;
import java.util.Map;

final class CarPlayPreferenceBackup {
    private CarPlayPreferenceBackup() {}

    static String[] allowedScales() {
        return choices(CarPlayDisplayScale.MIN_PERCENT, CarPlayDisplayScale.MAX_PERCENT, 1);
    }

    static String[] allowedRates() {
        return choices(AirPlayDisplaySettings.MIN_FPS, AirPlayDisplaySettings.MAX_FPS, AirPlayDisplaySettings.FPS_STEP);
    }

    static String[] allowedWifiModes() {
        return new String[]{WirelessHotspotMode.EXISTING_WIFI.name(), WirelessHotspotMode.MANUAL.name(),
                WirelessHotspotMode.WIFI_P2P.name()};
    }

    static String displayWifiMode(String value) {
        switch (WirelessHotspotMode.valueOf(value)) {
            case EXISTING_WIFI: return "现有 Wi-Fi";
            case WIFI_P2P: return "Wi-Fi Direct";
            default: return "车载热点";
        }
    }

    static String[] choices(int minimum, int maximum, int step) {
        String[] values = new String[(maximum - minimum) / step + 1];
        for (int i = 0; i < values.length; i++) values[i] = Integer.toString(minimum + i * step);
        return values;
    }

    static void read(Context context, Map<Option, String> values) {
        AirPlayPersistence preferences = AirPlayPersistence.INSTANCE;
        values.put(Option.CARPLAY_SCALE, Integer.toString(preferences.loadDisplayScalePercent(context)));
        values.put(Option.CARPLAY_FPS, Integer.toString(preferences.loadFps(context)));
        values.put(Option.CARPLAY_WIFI_MODE, preferences.loadWirelessHotspotMode(context).name());
        values.put(Option.CARPLAY_AUTO_CONNECT, DiPlayPreferences.INSTANCE.autoConnect(context) ? "开" : "关");
    }

    static void restoreScale(Context context, String value) {
        AirPlayPersistence.INSTANCE.saveDisplayScalePercent(context, Integer.parseInt(value));
    }

    static void restoreRate(Context context, String value) {
        AirPlayPersistence.INSTANCE.saveFps(context, Integer.parseInt(value));
    }

    static void restoreWifiMode(Context context, String value) {
        AirPlayPersistence.INSTANCE.saveWirelessHotspotMode(context, WirelessHotspotMode.valueOf(value));
    }

    static void restoreAutoConnect(Context context, String value) {
        DiPlayPreferences.INSTANCE.saveAutoConnect(context, "开".equals(value));
    }
}
