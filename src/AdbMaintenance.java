package com.e02.rootconsole;
import android.content.*;
import android.os.SystemClock;
import java.io.*;
import java.util.*;
/** Tracks the explicitly enabled peer and restores only Starbox-owned ADB settings. */
public final class AdbMaintenance {
 public static volatile String message="";
 private static volatile boolean busy;
 private static volatile Work pending;
 private static final AdbMaintenanceSchedule schedule=new AdbMaintenanceSchedule();
 private static final class Work {
  final boolean remoteOnly;private boolean cancelled;private CommandRunner runner;
  Work(boolean remoteOnly){this.remoteOnly=remoteOnly;}
  synchronized void attach(CommandRunner value){if(cancelled)value.close();else runner=value;}
  synchronized boolean cancelled(){return cancelled;}
  synchronized void cancel(){cancelled=true;if(runner!=null)runner.close();}
 }
 static void cancelRemote(){Work work=pending;if(work!=null&&work.remoteOnly)work.cancel();}
 private static boolean remoteAdbRequested(Context c){SharedPreferences p=c.getSharedPreferences("remote",0);return RemoteService.acceptsAdbMaintenance()&&p.getBoolean("resumeRequested",false)&&p.getInt("mode",0)==0&&p.getBoolean("adb",false);}
 private static int localStatus(String output){int found=-1;for(String line:output.split("\\r?\\n")){String value=line.trim();if(!value.equals("LOCAL_ADB=true")&&!value.equals("LOCAL_ADB=false"))continue;if(found!=-1)return -1;found=value.equals("LOCAL_ADB=true")?1:0;}return found;}
 private static void report(Context c,String value){message=value;}
 public static synchronized void refresh(Context context){
  if(!RiskNotice.accepted(context)||busy||RootAccess.busy())return;
  Context c=context.getApplicationContext();SharedPreferences prefs=c.getSharedPreferences("connection",0);
  boolean managed=prefs.getBoolean("adbManaged",false);boolean remote=remoteAdbRequested(c);if(!schedule.acquire(managed||remote,SystemClock.elapsedRealtime()))return;
  String peer=prefs.getString("computerIp","");List<NetworkState.Address> all=NetworkState.list();NetworkState.Address chosen=NetworkState.maintained(all,peer,prefs.getString("adbInterface",prefs.getString("adbNetwork","")));
  final NetworkState.Address address=chosen;final Work work=new Work(!managed);pending=work;busy=true;
  new Thread(()->{
   CommandRunner runner=null;
   try{
    RootAccess.init(c);if(work.cancelled()||!RootAccess.available())return;runner=RootAccess.runner(c);work.attach(runner);if(work.cancelled())return;
    synchronized(AdbControl.LOCK){
     if(!managed){if(!work.cancelled()&&remoteAdbRequested(c)&&!LocalAdb.available()&&!work.cancelled()&&remoteAdbRequested(c)){CommandRunner.Result local=runner.execute(AdbControl.ensureLocal(),true,10);if(work.cancelled())return;if(local.exit!=0||local.timedOut||!local.error.isEmpty())throw new IOException("ADB 恢复失败，请重新检测 Root");}return;}if(!prefs.getBoolean("adbManaged",false)||!peer.equals(prefs.getString("computerIp","")))return;
     String signature=address==null?"unresolved|"+peer:address.iface+"|"+address.ip+"|"+peer;
     boolean change=!signature.equals(prefs.getString("adbNetwork",""));
     if(address==null){CommandRunner.Result check=runner.execute(AdbControl.localStatus(),true,3);int state=localStatus(check.stdout);if(check.exit!=0||check.timedOut||check.truncated||!check.error.isEmpty()||state<0)throw new IOException("无法确认 ADB 状态，请检查 Root 和系统工具");change=change||state==0;}
     if(address!=null){
      CommandRunner.Result check=runner.execute(AdbControl.status(address.ip,peer,address.iface),true,3);
      AdbStatus actual=new AdbStatus(check.stdout);
      if(check.exit!=0||check.timedOut||check.truncated||!check.error.isEmpty()||actual.listen<0||actual.allowed<0)throw new IOException("无法确认 ADB 状态，请检查 Root 和系统工具");
      change=change||actual.allowed==0||actual.listen==0;
      if(change)report(c,"检测到端口或星匣规则异常，正在恢复无线 ADB。");
     }
     if(!change)return;
     if(!prefs.getBoolean("adbManaged",false)||!peer.equals(prefs.getString("computerIp","")))return;
     CommandRunner.Result result=runner.execute(address==null?AdbControl.localOnly():AdbControl.wireless(true,address.ip,peer,address.iface),true,10);
     if(result.exit!=0||result.timedOut||!result.error.isEmpty())throw new IOException("规则更新失败，请重新检测 Root");
     SharedPreferences.Editor saved=prefs.edit().putString("adbNetwork",signature);if(address!=null)saved.putString("adbInterface",address.iface);saved.apply();
     report(c,address==null?"网络已变化：局域网电脑访问已暂停，请到内网穿透页面查看连接状态。":"无线 ADB 配置已更新："+address.label()+"，允许电脑 "+peer+"；仍需电脑验证实际连通性。");
    }
   }catch(Exception e){if(!work.cancelled())report(c,"无线 ADB 检查失败："+e.getMessage());}
   finally{if(runner!=null)runner.close();RemoteService.refreshAdbState();synchronized(AdbMaintenance.class){if(pending==work)pending=null;busy=false;}}
  },"adb-network-refresh").start();
 }
}
