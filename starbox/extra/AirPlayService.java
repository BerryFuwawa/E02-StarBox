// SPDX-License-Identifier: GPL-3.0-only
package com.e02.starbox.preview;
import android.app.*;import android.content.*;import android.os.*;
import com.e02.rootconsole.*;

/** Independent foreground receiver, no microphone/playback/CPU wake lock at startup. */
public final class AirPlayService extends Service {
 private static AirPlayService active;private AirPlayRuntime runtime;
 public static void start(Context c){c.startForegroundService(new Intent(c,AirPlayService.class).setAction("start"));}
 public static void stop(Context c){AirPlayRuntime.get(c).stop();}
 public static void exit(Context c){AirPlayRuntime.get(c).stop();c.stopService(new Intent(c,AirPlayService.class));}
 public static void refresh(Context c){AirPlayService s=active;if(s!=null)s.update();}
 public static boolean autoStart(Context c){return c.getSharedPreferences("airplay-receiver",0).getBoolean("autoStart",false);}
 public static void autoStart(Context c,boolean enabled){
  if(!c.getSharedPreferences("airplay-receiver",0).edit().putBoolean("autoStart",enabled).commit())throw new IllegalStateException("镜像设置保存失败");
  OperationLog.status(c.getFilesDir(),"Apple镜像",enabled?"已开启Apple镜像自动接收":"已关闭Apple镜像自动接收");
 }
 private static AppleStartupPolicy.Action decision(Context c){
  SharedPreferences p=c.getSharedPreferences("airplay-receiver",0);String boot=MediaRuntime.boot();
  return AppleStartupPolicy.choose(MediaRuntime.accepted(c),MediaRuntimeGate.allowed(c),autoStart(c),p.getBoolean("requested",false),boot,p.getString("activeBoot",""),p.getString("stoppedBoot",""),p.getString("autoAttemptBoot",""));
 }
 public static void restoreIfRequested(Context c){
  if(!MediaRuntime.accepted(c)||!MediaRuntimeGate.allowed(c))return;
  SharedPreferences p=c.getSharedPreferences("airplay-receiver",0);
  if(!p.getBoolean("startupSchema",false)){
   SharedPreferences.Editor edit=p.edit().putBoolean("startupSchema",true);
   if(p.getBoolean("requested",false))edit.putString("activeBoot",MediaRuntime.boot());
   if(!edit.commit()){OperationLog.status(c.getFilesDir(),"Apple镜像","镜像设置保存失败");return;}
  }
  if(active!=null&&active.runtime!=null&&active.runtime.wanted())return;
  if(decision(c)==AppleStartupPolicy.Action.NONE)return;
  try{c.startForegroundService(new Intent(c,AirPlayService.class).setAction("restore"));}
  catch(RuntimeException denied){OperationLog.status(c.getFilesDir(),"Apple镜像","镜像自动接收启动失败");}
 }
 public void onCreate(){super.onCreate();active=this;NotificationManager n=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);n.createNotificationChannel(new NotificationChannel("e02-airplay","Apple屏幕镜像",NotificationManager.IMPORTANCE_LOW));runtime=AirPlayRuntime.get(this);startForeground(26,notification());}
 public int onStartCommand(Intent intent,int flags,int id){
  if(!MediaRuntime.accepted(this)||!MediaRuntimeGate.allowed(this)){stopSelf();return START_NOT_STICKY;}
  if(runtime.wanted())return START_STICKY;
  boolean explicit=intent!=null&&"start".equals(intent.getAction());
  AppleStartupPolicy.Action request=explicit?AppleStartupPolicy.Action.RESTORE:decision(this);
  if(request==AppleStartupPolicy.Action.NONE){stopSelf();return START_NOT_STICKY;}
  if(request==AppleStartupPolicy.Action.AUTO&&!getSharedPreferences("airplay-receiver",0).edit().putString("autoAttemptBoot",MediaRuntime.boot()).commit()){OperationLog.status(getFilesDir(),"Apple镜像","镜像设置保存失败");stopSelf();return START_NOT_STICKY;}
  runtime.start();return START_STICKY;
 }
 private Notification notification(){int icon=getResources().getIdentifier("ic_cast","drawable",getPackageName());if(icon==0)icon=getApplicationInfo().icon;Intent open=new Intent(this,AirPlayActivity.class);PendingIntent click=PendingIntent.getActivity(this,26,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);return new Notification.Builder(this,"e02-airplay").setSmallIcon(icon).setContentTitle("E02星匣 · Apple镜像").setContentText(runtime==null?"正在准备":runtime.status()).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(click).build();}
 private void update(){if(runtime!=null&&!runtime.connected())ProjectionReturn.MIRROR.ended();if(active==this)((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(26,notification());}
 public void onDestroy(){ProjectionReturn.MIRROR.ended();if(active==this){active=null;if(runtime!=null)runtime.serviceLost();}super.onDestroy();}
 public IBinder onBind(Intent i){return null;}
}
