package com.e02.rootconsole;

import android.accessibilityservice.*;
import android.content.*;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;

/** A lifecycle-only system binding. No UI event subscription, window access or gestures. */
public class SystemKeepAliveService extends AccessibilityService {
    private static final int MAX_START_RETRIES=2;
    private static volatile SystemKeepAliveService instance;
    private final Handler main=new Handler(Looper.getMainLooper());
    private int startRetries;
    private BroadcastReceiver screenRetry;
    private final Runnable retryStart=()->{
        if(instance!=this||!SystemKeepAlive.enabled(this)){
            StartupTrace.record(getFilesDir(),"system-binding","retry-cancelled");
            return;
        }
        requestRecovery();
    };
    static boolean connected(){return instance!=null;}
    static void detach(){SystemKeepAliveService active=instance;if(active!=null){active.clearBinding();active.disableSelf();}}
    @Override protected void onServiceConnected(){
        super.onServiceConnected();cancelRetry();stopScreenRetry();startRetries=0;instance=this;SystemKeepAlive.changed();
        try{AccessibilityServiceInfo info=getServiceInfo();
            if(info!=null){info.eventTypes=0;info.flags=0;setServiceInfo(info);}
        }catch(RuntimeException failed){StartupTrace.record(getFilesDir(),"system-binding","denied");disableSelf();return;}
        StartupTrace.record(getFilesDir(),"system-binding","connected");
        requestRecovery();
    }

    private void requestRecovery(){
        if(!SystemKeepAlive.requested(this)||!RuntimeSettings.snapshot(this).keepAlive){disableSelf();return;}
        String current=bootIdentity(),previous=BootSession.previous(getFilesDir());
        boolean known=BootSession.valid(current)&&BootSession.valid(previous);
        SystemKeepAliveGate.Decision decision=SystemKeepAliveGate.decide(RuntimeSettings.snapshot(this),
            RiskNotice.accepted(this),RuntimeSettings.healthy(this),true,known,known&&!current.equals(previous));
        if(decision==SystemKeepAliveGate.Decision.SKIP){StartupTrace.record(getFilesDir(),"system-binding","skipped");return;}
        ComponentName started;
        try{
            started=startForegroundService(new Intent(this,ConsoleService.class).setAction("restore")
                .putExtra("coldStart",decision==SystemKeepAliveGate.Decision.COLD_START));
        }catch(IllegalStateException unavailable){
            retryRecovery();
            return;
        }catch(RuntimeException denied){
            StartupTrace.record(getFilesDir(),"system-binding","denied");
            return;
        }
        if(started==null){retryRecovery();return;}
        StartupTrace.record(getFilesDir(),"system-binding",decision==SystemKeepAliveGate.Decision.COLD_START?"cold-requested":"restore-requested");
    }

    private void retryRecovery(){
        StartupTrace.record(getFilesDir(),"system-binding","denied");
        if(startRetries<MAX_START_RETRIES){
            long delay=1000L*RecoveryPolicy.RETRY_SECONDS[startRetries++];
            main.postDelayed(retryStart,delay);
            StartupTrace.record(getFilesDir(),"system-binding","retry-scheduled");
        }else waitForNextScreenOn();
    }

    private void waitForNextScreenOn(){
        BroadcastReceiver receiver=new BroadcastReceiver(){
            @Override public void onReceive(Context context,Intent intent){
                if(!Intent.ACTION_SCREEN_ON.equals(intent.getAction())||screenRetry!=this)return;
                stopScreenRetry();
                if(instance!=SystemKeepAliveService.this||!SystemKeepAlive.enabled(SystemKeepAliveService.this))return;
                startRetries=0;
                StartupTrace.record(getFilesDir(),"system-binding","screen-retry");
                requestRecovery();
            }
        };
        try{
            registerReceiver(receiver,new IntentFilter(Intent.ACTION_SCREEN_ON));
            screenRetry=receiver;
            StartupTrace.record(getFilesDir(),"system-binding","screen-wait");
        }catch(RuntimeException unavailable){
            StartupTrace.record(getFilesDir(),"status-screen","unavailable");
        }
    }

    private void stopScreenRetry(){
        if(screenRetry==null)return;
        BroadcastReceiver receiver=screenRetry;
        screenRetry=null;
        unregisterReceiver(receiver);
    }

    private void cancelRetry(){main.removeCallbacks(retryStart);}
    private void clearBinding(){
        cancelRetry();
        stopScreenRetry();
        if(instance==this){instance=null;SystemKeepAlive.changed();}
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event){}
    protected String bootIdentity(){return BootSession.current();}
    @Override public void onInterrupt(){}
    @Override public boolean onUnbind(Intent intent){clearBinding();StartupTrace.record(getFilesDir(),"system-binding","disconnected");return super.onUnbind(intent);}
    @Override public void onDestroy(){clearBinding();super.onDestroy();}
}
