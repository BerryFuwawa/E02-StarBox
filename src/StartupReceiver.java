package com.e02.rootconsole;

import android.content.*;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

/** Only standard boot and package replacement events are supported in this baseline. */
public final class StartupReceiver extends BroadcastReceiver {
    private static final long[] RETRY_DELAYS_MS={1000,3000};

    static RecoveryPolicy.Event event(String action) {
        if(Intent.ACTION_BOOT_COMPLETED.equals(action))return RecoveryPolicy.Event.COLD_START;
        if(Intent.ACTION_MY_PACKAGE_REPLACED.equals(action))return RecoveryPolicy.Event.REPLACED;
        return null;
    }
    @Override public void onReceive(Context context,Intent intent) {
        RecoveryPolicy.Event event=intent==null?null:event(intent.getAction());
        if(event==null)return;
        try {
            String version=context.getPackageManager().getPackageInfo(context.getPackageName(),0).versionName;
            OperationLog.initialize(context.getFilesDir(),version);
        } catch (PackageManager.NameNotFoundException unavailable) {
            // Keep the startup trace even if Android cannot supply the installed version.
        }
        StartupTrace.record(context.getFilesDir(),"received",event.name());
        Intent request=serviceRequest(context,event);
        if(request==null){StartupTrace.record(context.getFilesDir(),"skipped","policy");return;}
        if(requestService(context,request))return;
        PendingResult pending=goAsync();
        if(pending==null){showFailure();return;}
        if(!retry(context.getApplicationContext(),event,new Handler(Looper.getMainLooper()),pending,0))pending.finish();
    }

    private static Intent serviceRequest(Context context,RecoveryPolicy.Event event){
        RuntimePolicy.Snapshot saved=RuntimeSettings.snapshot(context);
        boolean wakeRecovery=event==RecoveryPolicy.Event.REPLACED&&RuntimeSettings.wakeRecovery(context);
        boolean restore=RecoveryPolicy.start(saved,RiskNotice.accepted(context),RuntimeSettings.healthy(context),event,wakeRecovery);
        if(!restore)return null;
        return new Intent(context,ConsoleService.class).setAction("restore")
                .putExtra("coldStart",event==RecoveryPolicy.Event.COLD_START)
                .putExtra("packageReplaced",event==RecoveryPolicy.Event.REPLACED);
    }

    // True means the request was accepted or Android rejected it for a non-retryable reason.
    private static boolean requestService(Context context,Intent intent){
        try{
            if(context.startForegroundService(intent)!=null){
                StartupTrace.record(context.getFilesDir(),"service","requested");
                return true;
            }
        }catch(IllegalStateException unavailable){
            // The service can become available shortly after delivery of the system event.
        }catch(RuntimeException denied){
            StartupTrace.record(context.getFilesDir(),"service","denied");
            showFailure();
            return true;
        }
        StartupTrace.record(context.getFilesDir(),"service","denied");
        return false;
    }

    private static boolean retry(Context context,RecoveryPolicy.Event event,Handler main,PendingResult pending,int index){
        boolean posted=main.postDelayed(()->{
            boolean scheduled=false;
            try{
                Intent request=serviceRequest(context,event);
                if(request==null)StartupTrace.record(context.getFilesDir(),"service","retry-cancelled");
                else if(!requestService(context,request)){
                    if(index+1<RETRY_DELAYS_MS.length)scheduled=retry(context,event,main,pending,index+1);
                    else showFailure();
                }
            }finally{if(!scheduled)pending.finish();}
        },RETRY_DELAYS_MS[index]);
        if(posted)StartupTrace.record(context.getFilesDir(),"service","retry-scheduled");
        else showFailure();
        return posted;
    }

    private static void showFailure(){
        RuntimeRecovery.message="系统暂未允许恢复服务，请打开星匣";
    }
}
