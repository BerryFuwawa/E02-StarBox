package com.e02.starbox.preview;
import android.content.*;
public final class MediaStartupReceiver extends BroadcastReceiver {
 public void onReceive(Context c,Intent i){if(i==null||!MediaRuntime.accepted(c))return;String a=i.getAction();if(Intent.ACTION_BOOT_COMPLETED.equals(a)){AirPlayService.restoreIfRequested(c);if(c.getSharedPreferences("media-receiver",0).getBoolean("autoStart",true))c.startForegroundService(new Intent(c,MediaService.class).setAction("boot"));}else if(Intent.ACTION_MY_PACKAGE_REPLACED.equals(a))MediaService.restoreIfRequested(c);}
}
