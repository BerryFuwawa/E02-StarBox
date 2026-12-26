package com.e02.starbox.preview;

import android.content.Context;
import com.e02.starbox.preview.MediaPreferenceBackup.Option;
import com.shilapi.xcertplay.AirPlayPersistence;
import com.shilapi.xcertplay.DriveSetup;
import com.shilapi.xcertplay.media.MediaAudioBuffer;
import java.util.Map;

final class CarPlayTuningBackup {
    private CarPlayTuningBackup() {}

    static String[] allowedBuffers() {
        return CarPlayPreferenceBackup.choices(MediaAudioBuffer.STEP_MILLIS,
                MediaAudioBuffer.MOST_STABLE_MILLIS, MediaAudioBuffer.STEP_MILLIS);
    }

    static String[] allowedNavigationChannels() {
        kotlin.ranges.IntRange channels = AirPlayPersistence.INSTANCE.getAUDIO_CHANNELS();
        return CarPlayPreferenceBackup.choices(channels.getFirst(), channels.getLast(), 1);
    }

    static void read(Context context, Map<Option, String> values) {
        AirPlayPersistence preferences = AirPlayPersistence.INSTANCE;
        values.put(Option.CARPLAY_HIDE_TOP_BAR, onOff(preferences.loadHideTopBar(context)));
        values.put(Option.CARPLAY_HIDE_BOTTOM_BAR, onOff(preferences.loadHideBottomBar(context)));
        values.put(Option.CARPLAY_SMOOTH_VIDEO, onOff(preferences.loadSmoothVideo(context)));
        values.put(Option.CARPLAY_DIRECT_VIDEO, onOff(preferences.loadDirectVideoOutput(context)));
        values.put(Option.CARPLAY_NO_SAFE_AREA, onOff(preferences.loadMainDisplayDisableSafeArea(context)));
        values.put(Option.CARPLAY_BUFFERED_MUSIC, onOff(preferences.loadMainBufferedAudio(context)));
        values.put(Option.CARPLAY_ADVANCED_AUDIO, onOff(preferences.loadAdvancedAudioChannelMapping(context)));
        values.put(Option.CARPLAY_NAVIGATION_CHANNEL, Integer.toString(preferences.loadNavigationAudioChannel(context)));
        values.put(Option.CARPLAY_WIRELESS_BUFFER, Integer.toString(preferences.loadMediaBufferMillis(context, true)));
        values.put(Option.CARPLAY_RETRY_QUALITY, onOff(DriveSetup.adaptive(context)));
        values.put(Option.CARPLAY_BUBBLE, onOff(preferences.loadLauncherBubble(context)));
        values.put(Option.CARPLAY_WIRED_BUFFER, Integer.toString(preferences.loadMediaBufferMillis(context, false)));
    }

    static void restore(Context context, Option option, String value) {
        AirPlayPersistence preferences = AirPlayPersistence.INSTANCE;
        boolean enabled = "开".equals(value);
        switch (option) {
            case CARPLAY_HIDE_TOP_BAR: preferences.saveHideTopBar(context, enabled); break;
            case CARPLAY_HIDE_BOTTOM_BAR: preferences.saveHideBottomBar(context, enabled); break;
            case CARPLAY_SMOOTH_VIDEO: preferences.saveSmoothVideo(context, enabled); break;
            case CARPLAY_DIRECT_VIDEO: preferences.saveDirectVideoOutput(context, enabled); break;
            case CARPLAY_NO_SAFE_AREA: preferences.saveMainDisplayDisableSafeArea(context, enabled); break;
            case CARPLAY_BUFFERED_MUSIC: preferences.saveMainBufferedAudio(context, enabled); break;
            case CARPLAY_ADVANCED_AUDIO: preferences.saveAdvancedAudioChannelMapping(context, enabled); break;
            case CARPLAY_NAVIGATION_CHANNEL: preferences.saveNavigationAudioChannel(context, Integer.parseInt(value)); break;
            case CARPLAY_WIRELESS_BUFFER: preferences.saveMediaBufferMillis(context, true, Integer.parseInt(value)); break;
            case CARPLAY_RETRY_QUALITY: DriveSetup.adaptive(context, enabled); break;
            case CARPLAY_BUBBLE: preferences.saveLauncherBubble(context, enabled); break;
            case CARPLAY_WIRED_BUFFER: preferences.saveMediaBufferMillis(context, false, Integer.parseInt(value)); break;
            default: throw new IllegalArgumentException("无法恢复「" + option.label + "」");
        }
    }

    private static String onOff(boolean enabled) {
        return enabled ? "开" : "关";
    }
}
