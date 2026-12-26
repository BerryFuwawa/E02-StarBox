package com.e02.rootconsole;
/** Best-effort bounded crash marker, without exception text or command contents. */
final class OperationCrashHandler {
 private static boolean installed;
 static synchronized void install(){if(installed)return;installed=true;Thread.UncaughtExceptionHandler previous=Thread.getDefaultUncaughtExceptionHandler();Thread.setDefaultUncaughtExceptionHandler((thread,error)->{try{OperationLog.event(OperationLog.current(),"界面","进程异常退出",OperationLog.Result.FAILED,0);OperationLog.flush(150);}catch(Throwable ignored){}finally{if(previous!=null)previous.uncaughtException(thread,error);}});}
}
