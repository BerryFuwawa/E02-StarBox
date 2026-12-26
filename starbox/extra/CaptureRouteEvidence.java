package com.e02.starbox.preview;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecordingConfiguration;
import org.json.JSONException;
import org.json.JSONObject;

/** One framework format snapshot for this recording session, taken by its inspection thread. */
final class CaptureRouteEvidence {
    private int attempts;
    private long nextAttempt;
    private String status = "not-sampled";
    private JSONObject match;

    void sample(AudioManager manager, int session, long elapsedMillis) {
        if (session <= 0 || match != null || attempts >= 3 || elapsedMillis < nextAttempt) return;
        attempts++;
        nextAttempt = elapsedMillis + 1000;
        try {
            for (AudioRecordingConfiguration config : manager.getActiveRecordingConfigurations()) {
                if (config.getClientAudioSessionId() != session) continue;
                JSONObject result = new JSONObject();
                result.put("session", session);
                result.put("elapsedRealtimeMillis", elapsedMillis);
                result.put("clientSource", config.getClientAudioSource());
                result.put("clientFormat", format(config.getClientFormat()));
                result.put("frameworkDeviceFormat", format(config.getFormat()));
                match = result;
                status = "matched";
                return;
            }
            status = "session-not-listed";
        } catch (RuntimeException | JSONException unavailable) {
            // Optional diagnostics must not interrupt live audio if the OEM service fails.
            status = "query-failed";
        }
    }

    private static JSONObject format(AudioFormat value) throws JSONException {
        return new JSONObject().put("rateHz", value.getSampleRate())
                .put("channels", value.getChannelCount()).put("encoding", value.getEncoding());
    }

    JSONObject report() throws JSONException {
        JSONObject result = new JSONObject().put("status", status).put("attempts", attempts);
        if (match != null) result.put("configuration", match);
        return result;
    }
}
