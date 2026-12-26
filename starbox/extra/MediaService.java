package com.e02.starbox.preview;
import android.app.*;import android.content.*;import android.os.*;
/** Own foreground receiver lifetime. Boot restoration never starts microphone or media playback. */
public final class MediaService extends Service {
 private static volatile MediaService active;private final Handler main=new Handler(Looper.getMainLooper());private MediaRuntime runtime;private String lastKey="";
 private final Runnable tick=new Runnable(){public void run(){if(active!=MediaService.this)return;refreshNow();if(active==MediaService.this)main.postDelayed(this,2000);}};
 public static void ensure(Context c){c.startForegroundService(new Intent(c,MediaService.class).setAction("keep"));}
 public static void restoreIfRequested(Context c){AirPlayService.restoreIfRequested(c);SharedPreferences p=c.getSharedPreferences("media-receiver",0);String boot=MediaRuntime.boot();if(!MediaRuntime.accepted(c)||boot.equals(p.getString("exitedBoot",""))||boot.equals(p.getString("stoppedBoot","")))return;boolean firstAuto=p.getBoolean("autoStart",true)&&!boot.equals(p.getString("autoAttemptBoot",""));if(p.getBoolean("requested",false)||firstAuto)c.startForegroundService(new Intent(c,MediaService.class).setAction(firstAuto?"boot":"restore"));}
 static void refresh(Context c){MediaService service=active;if(service!=null)service.main.post(service::refreshNow);}
 public static void exit(Context c){AirPlayService.exit(c);MediaRuntime.get(c).stopForExit();c.stopService(new Intent(c,MediaService.class));}
 public void onCreate(){super.onCreate();active=this;NotificationManager n=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);n.createNotificationChannel(new NotificationChannel("e02-media","视频投送与喊麦",NotificationManager.IMPORTANCE_LOW));startForeground(25,notification());runtime=MediaRuntime.get(this);main.postDelayed(tick,2000);}
 public int onStartCommand(Intent i,int f,int id){if(!MediaRuntime.accepted(this)){stopSelf();return START_NOT_STICKY;}String action=i==null?"restore":i.getAction();if("stopAudio".equals(action))runtime.stopAudio();else if("stopCast".equals(action))runtime.stopCast();else if(!"keep".equals(action)){if("boot".equals(action))getSharedPreferences("media-receiver",0).edit().putString("autoAttemptBoot",MediaRuntime.boot()).apply();runtime.restore("boot".equals(action));}refreshNow();return START_STICKY;}
 private Notification notification(){String text=runtime==null?"正在准备":runtime.audio.running()?(runtime.castWanted()?"视频接收与喊麦已开启":"喊麦已开启"):runtime.castRunning()?"视频接收已开启":runtime.castWanted()?"视频接收等待网络":"媒体服务";int icon=getResources().getIdentifier("ic_media","drawable",getPackageName());if(icon==0)icon=getApplicationInfo().icon;
  boolean playing=runtime!=null&&runtime.player.presentationActive();if(playing)text="返回投屏";Intent open=playing?ProjectionReturn.VIDEO.intent(this):getPackageManager().getLaunchIntentForPackage(getPackageName());Notification.Builder b=new Notification.Builder(this,"e02-media").setSmallIcon(icon).setContentTitle("E02星匣 · 媒体能力").setContentText(text).setOngoing(true).setOnlyAlertOnce(true);
  if(open!=null)b.setContentIntent(PendingIntent.getActivity(this,25,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));
  if(runtime!=null&&runtime.audio.running())b.addAction(new Notification.Action.Builder(null,"停止喊麦",PendingIntent.getService(this,251,new Intent(this,MediaService.class).setAction("stopAudio"),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE)).build());
  if(runtime!=null&&runtime.castWanted())b.addAction(new Notification.Action.Builder(null,"停止接收",PendingIntent.getService(this,252,new Intent(this,MediaService.class).setAction("stopCast"),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE)).build());return b.build();
 }
 private void refreshNow(){if(runtime==null)return;if(!runtime.castWanted()&&!runtime.audio.running()){stopForeground(true);stopSelf();return;}String key=runtime.castWanted()+":"+runtime.castRunning()+":"+runtime.audio.running()+":"+runtime.player.presentationActive();if(!key.equals(lastKey)){lastKey=key;((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(25,notification());}}
 public void onDestroy(){ProjectionReturn.VIDEO.ended();main.removeCallbacksAndMessages(null);if(active==this)active=null;if(runtime!=null)runtime.stopAudio();super.onDestroy();}
 public IBinder onBind(Intent i){return null;}
}
