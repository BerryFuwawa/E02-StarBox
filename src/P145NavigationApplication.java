package com.e02.rootconsole;

import android.os.SystemClock;
import com.e02.starbox.example.StarboxApplication;
import java.io.IOException;

/** Only the embedded owner app has a local navigation service. */
public final class P145NavigationApplication extends StarboxApplication {
    @Override public String readFactoryGuidance() {
        NavigationApiBridge bridge = new NavigationApiBridge(getFilesDir(), SystemClock::elapsedRealtime);
        try {
            return bridge.request(NavigationOutputClient.Action.READ_GUIDANCE, "", -1, null).result;
        } catch (IOException | SecurityException unavailable) {
            return null;
        }
    }
}
