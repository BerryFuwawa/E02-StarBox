package com.e02.rootconsole;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import java.io.IOException;
import java.util.Arrays;

/** Prepares recovery without holding the service lock across Root or ADB waits. */
final class RemoteRestoreController {
    private static final RemoteStartGate gate=new RemoteStartGate();
    private static final Object pendingLock=new Object();
    private static CommandRunner pending;
    private static long pendingTicket=-1;

    static void cancel(){
        gate.cancel();CommandRunner runner;
        synchronized(pendingLock){runner=pending;pending=null;pendingTicket=-1;}
        if(runner!=null)runner.close();
    }
    private static boolean attach(long ticket,CommandRunner runner){
        synchronized(pendingLock){if(!gate.current(ticket))return false;pending=runner;pendingTicket=ticket;return true;}
    }
    private static void detach(long ticket,CommandRunner runner){
        synchronized(pendingLock){if(pendingTicket==ticket&&pending==runner){pending=null;pendingTicket=-1;}}
    }
    private static final class Settings {
        private static final String[] KEYS={"host","port","token","secret","user","config","format","origin"};
        private static final String[] DEFAULTS={"","7000","","","","","toml","http://127.0.0.1:8875"};
        final boolean web,adb;final int mode;private final String[] values=new String[KEYS.length];
        Settings(SharedPreferences prefs){mode=prefs.getInt("mode",0);web=prefs.getBoolean("console",true);adb=prefs.getBoolean("adb",false);for(int i=0;i<KEYS.length;i++)values[i]=prefs.getString(KEYS[i],DEFAULTS[i]);}
        boolean matches(SharedPreferences prefs){Settings other=new Settings(prefs);return mode==other.mode&&web==other.web&&adb==other.adb&&Arrays.equals(values,other.values);}
        String config(){return RemoteConfig.client(values[0],RemoteConfig.port(values[1]),values[2],values[3],"127.0.0.1",ConsoleService.webPort(),web,adb,values[4]);}
    }
    private static boolean current(Context context,SharedPreferences prefs,Settings settings,long ticket){
        return gate.current(ticket)&&!RemoteService.stoppedByUser()&&RuntimeSettings.runningAllowed(context)&&prefs.getBoolean("resumeRequested",false)&&settings.matches(prefs);
    }
    static boolean restore(Context context,boolean rootChecked)throws IOException {
        SharedPreferences prefs=context.getSharedPreferences("remote",0);final long ticket;final Settings settings;
        synchronized(RemoteService.class){
            if(RemoteService.stoppedByUser()||!prefs.getBoolean("resumeRequested",false))return true;
            if(!RuntimeSettings.runningAllowed(context))return false;
            settings=new Settings(prefs);ticket=gate.begin();if(ticket<0)return false;
        }
        try{
            if(!current(context,prefs,settings,ticket))return false;
            if(RemoteService.running){
                boolean waiting=settings.mode==0&&settings.adb&&!LocalAdb.available();
                boolean webPending=settings.mode==0&&settings.web&&(ConsoleService.server==null||!RemoteService.hasConsoleBridge());
                synchronized(RemoteService.class){if(!current(context,prefs,settings,ticket))return false;RemoteService.restorationState(waiting,webPending);return !waiting&&!webPending;}
            }
            boolean waiting=false;
            if(settings.mode==0){
                if(settings.adb&&!LocalAdb.available()){
                    if(rootChecked&&RootAccess.available()){
                        CommandRunner runner=RootAccess.runner(context);
                        try{
                            if(!attach(ticket,runner))return false;
                            synchronized(AdbControl.LOCK){if(!current(context,prefs,settings,ticket)||!RootAccess.available())return false;runner.execute(AdbControl.ensureLocal(),true,10);}
                        }finally{detach(ticket,runner);runner.close();}
                    }
                    waiting=!LocalAdb.available();
                }
                if(!current(context,prefs,settings,ticket))return false;
                if(!ChannelRecovery.mayStart(settings.web,ConsoleService.server!=null,settings.adb,!waiting))return false;
            }
            // All ADB handshakes above run outside the stop lock as well.
            boolean webReady=ConsoleService.server!=null;int webPort=ConsoleService.webPort();String config=settings.mode==0?settings.config():null;
            synchronized(RemoteService.class){
                if(!current(context,prefs,settings,ticket))return false;
                if(settings.mode==0&&settings.web&&webReady&&(ConsoleService.server==null||ConsoleService.webPort()!=webPort))return false;
                boolean webPending=settings.mode==0&&settings.web&&ConsoleService.server==null;
                // A competing, already delivered start may have brought the service up.
                if(RemoteService.running){webPending|=settings.mode==0&&settings.web&&!RemoteService.hasConsoleBridge();RemoteService.restorationState(waiting,webPending);return !waiting&&!webPending;}
                if(config!=null&&!prefs.edit().putString("config",config).putString("format","toml").commit())throw new IOException("无法保存远程配置");
                RemoteService.restorationState(waiting,webPending);
                context.startForegroundService(new Intent(context,RemoteService.class));return !waiting&&!webPending;
            }
        }finally{gate.finish(ticket);}
    }
}
