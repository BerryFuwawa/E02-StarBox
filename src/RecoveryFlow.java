package com.e02.rootconsole;

/** Actual recovery order, shared by Android and deterministic cancellation tests. */
final class RecoveryFlow {
    enum Result { READY, BUSY, CANCELLED, ROOT_WAIT, WEB_WAIT, REMOTE_WAIT }
    enum Failure { ROOT, WEB, REMOTE, ADB }
    interface Driver {
        boolean current();
        boolean rootBusy();
        void checkRoot() throws Exception;
        boolean rootNeeded();
        boolean rootAvailable();
        boolean restoreWeb(boolean rootChecked) throws Exception;
        boolean restoreRemote(boolean rootChecked) throws Exception;
        void maintainAdb();
        default void failed(Failure phase) {}
    }
    static Result restore(Driver driver)throws Exception {
        if(!driver.current())return Result.CANCELLED;
        boolean rootBusy=driver.rootBusy();
        Exception failure=null;
        if(!rootBusy) {
            try{driver.checkRoot();}
            catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw interrupted;}
            catch(Exception error){failure=error;if(driver.current())driver.failed(Failure.ROOT);}
        }
        if(!driver.current())return Result.CANCELLED;
        boolean rootChecked=!rootBusy&&failure==null;
        boolean webReady=false,remoteReady=false;
        try{webReady=driver.restoreWeb(rootChecked);}
        catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw interrupted;}
        catch(Exception error){if(failure==null)failure=error;else failure.addSuppressed(error);if(driver.current())driver.failed(Failure.WEB);}
        if(!driver.current())return Result.CANCELLED;
        // A failed local webpage must not prevent an independent FRP channel
        // from being attempted. Its own prerequisites are still checked there.
        try{remoteReady=driver.restoreRemote(rootChecked);}
        catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw interrupted;}
        catch(Exception error){if(failure==null)failure=error;else failure.addSuppressed(error);if(driver.current())driver.failed(Failure.REMOTE);}
        if(!driver.current())return Result.CANCELLED;
        if(rootChecked) {
            try{driver.maintainAdb();}
            catch(RuntimeException error){if(failure==null)failure=error;else failure.addSuppressed(error);if(driver.current())driver.failed(Failure.ADB);}
        }
        if(!driver.current())return Result.CANCELLED;
        if(failure!=null)throw failure;
        if(!webReady)return Result.WEB_WAIT;
        if(!remoteReady)return Result.REMOTE_WAIT;
        if(driver.rootNeeded()&&!driver.rootAvailable())return rootBusy?Result.BUSY:Result.ROOT_WAIT;
        return Result.READY;
    }
}
