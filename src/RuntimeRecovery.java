package com.e02.rootconsole;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

/** Coalesced recovery of services explicitly left running; never wakes the vehicle. */
final class RuntimeRecovery {
    static volatile String message="";
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static long generation;
    private static boolean running,pending,linkChanged,scheduled;
    private static boolean incomplete,interactivePending;
    private static int retries;
    private static Runnable retry;
    static final class NetworkValidation {
        private long current;
        private boolean waiting;

        void available(long handle) {
            if (current != handle) {
                current = handle;
                waiting = false;
            }
        }

        void lost(long handle) {
            if (current == handle) available(0);
        }

        boolean observe(long handle, boolean validated) {
            if (current == 0 || current != handle) return false;
            boolean recovered = waiting && validated;
            waiting = !validated;
            return recovered;
        }
    }

    static synchronized boolean working(){return running||scheduled;}
    private static boolean replacement;
    static synchronized void packageReplaced(Context app,boolean coalesced) {
        replacement=true;
        if(coalesced)request(app);
    }
    private static synchronized boolean takeReplacement() {
        boolean requested=replacement;
        replacement=false;
        return requested;
    }
    static synchronized void cancel() {
        replacement=false;
        generation++;pending=false;linkChanged=false;scheduled=false;incomplete=false;interactivePending=false;retries=0;
        if(retry!=null)main.removeCallbacks(retry);retry=null;
    }
    static synchronized void networkAvailable(Context context) {
        // A new or newly validated network can retry even if the previous window expired.
        discardScheduledRetry();
        retries=0;
        request(context);
    }
    static synchronized void rootReady(Context context) {
        discardScheduledRetry();
        request(context);
    }
    static synchronized void interactive(Context context) {
        if (running) {
            interactivePending = true;
            return;
        }
        if (!incomplete) return;
        discardScheduledRetry();
        request(context);
    }
    static synchronized void linkChanged(Context context) {
        if(running)linkChanged=true;
        else request(context);
    }
    private static void discardScheduledRetry() {
        if(scheduled){
            main.removeCallbacks(retry);
            generation++;
            scheduled=false;
            retry=null;
        }
    }
    static synchronized void request(Context context) {
        Context app=context.getApplicationContext();
        RuntimePolicy.Snapshot state=RuntimeSettings.snapshot(app);
        if(!RecoveryPolicy.restoreChannels(state,RiskNotice.accepted(app),RuntimeSettings.healthy(app),RuntimeSettings.wakeRecovery(app)))return;
        if(running){pending=true;return;}
        if(scheduled)return;
        long ticket=generation;running=true;
        new Thread(()->run(app,ticket),"starbox-service-recovery").start();
    }
    private static synchronized boolean current(Context app,long ticket) {
        return ticket==generation&&RuntimeSettings.runningAllowed(app)&&RecoveryPolicy.restoreChannels(RuntimeSettings.snapshot(app),true,RuntimeSettings.healthy(app),RuntimeSettings.wakeRecovery(app));
    }
    private static void run(Context app,long ticket) {
        boolean complete=false;
        try {
            RecoveryFlow.Result result=RecoveryFlow.restore(new RecoveryFlow.Driver(){
                public boolean current(){return RuntimeRecovery.current(app,ticket);}
                public boolean rootBusy(){return RootAccess.busy();}
                public void checkRoot(){RootAccess.check(app,false);if(RootAccess.independentlyAuthorized()&&(RuntimeSettings.snapshot(app).autoStart||RuntimeSettings.wakeRecovery(app))){
                    RootAccess.prepareWake(app);
                    if(current() && takeReplacement() && RecoveryPolicy.refreshAfterReplacement(
                            RuntimeSettings.snapshot(app),RuntimeSettings.wakeRecovery(app),RootAccess.wakeDiagnostic())
                            && rootNeeded()) {
                        boolean updated=RootAccess.upgradeWakeService(app).error.isEmpty();
                        StartupTrace.record(app.getFilesDir(),"replacement-observer",updated?"registered":"repair-required");
                    }
                    StartupTrace.record(app.getFilesDir(),"wake-observer",RootAccess.wakeDiagnostic());
                }}
                public boolean rootNeeded(){try{return RuntimeSettings.automaticRootAllowed(app)&&!RootPermit.userEnded(app.getFilesDir());}catch(java.io.IOException invalid){return false;}}
                public boolean rootAvailable(){return RootAccess.independentlyAuthorized();}
                public boolean restoreWeb(boolean rootChecked)throws Exception{return ConsoleService.restoreSession(app,rootChecked);}
                public boolean restoreRemote(boolean rootChecked)throws Exception{return RemoteService.restore(app,rootChecked)&&RemoteService.restorationConfirmed(app);}
                public void maintainAdb(){AdbMaintenance.refresh(app);}
                public void failed(RecoveryFlow.Failure phase){if(current())StartupTrace.record(app.getFilesDir(),"recovery-"+phase.name(),"FAILED");}
            });
            complete=result==RecoveryFlow.Result.READY;
            if(current(app,ticket))StartupTrace.record(app.getFilesDir(),"recovery",result.name());
            if(current(app,ticket))switch(result){
                case READY:message="已请求恢复，实际连接状态请查看连接与远程页面";break;
                case BUSY:message="正在处理授权，稍后恢复连接";break;
                case ROOT_WAIT:message="等待独立 Root 授权恢复";break;
                case WEB_WAIT:message="网页回传尚未就绪，请检查网页回传状态";break;
                case REMOTE_WAIT:message="远程连接尚未就绪，详见内网穿透页面";break;
                default:break;
            }
        } catch(Exception error) {if(current(app,ticket)){StartupTrace.record(app.getFilesDir(),"recovery","FAILED");message="连接恢复未完成："+UserMessages.explain(error);}}
        finally {
            synchronized(RuntimeRecovery.class) {
                running=false;
                boolean requested=pending;
                boolean recheckLink=linkChanged;
                boolean recheckAfterWake=interactivePending;
                pending=false;
                linkChanged=false;
                interactivePending=false;
                if(!current(app,ticket)){if(requested)request(app);return;}
                incomplete=!complete;
                if(complete)retries=0;
                // A failed attempt already retries the latest link on its existing schedule.
                if(requested || (complete && recheckLink) || (!complete && recheckAfterWake)){request(app);return;}
                if(!complete&&retries<RecoveryPolicy.RETRY_SECONDS.length) {
                    int delay=RecoveryPolicy.RETRY_SECONDS[retries++];scheduled=true;
                    retry=()->{synchronized(RuntimeRecovery.class){if(ticket!=generation)return;scheduled=false;retry=null;request(app);}};
                    main.postDelayed(retry,delay*1000L);
                }
            }
        }
    }
}
