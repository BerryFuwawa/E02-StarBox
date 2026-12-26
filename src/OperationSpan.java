package com.e02.rootconsole;

/** Immutable identity across worker callbacks; exactly one terminal result. */
public final class OperationSpan {
 private final String id,module,action;private final long start=System.nanoTime();private boolean finished;
 public OperationSpan(String module,String action){this(module,action,false);}
 private OperationSpan(String module,String action,boolean follow){this.module=module;this.action=action;String parent=follow?OperationLog.current():"-";if(parent.matches("[a-f0-9]{8}-[0-9]+")){id=parent;OperationLog.event(id,module,action,OperationLog.Result.STARTED,0);}else id=OperationLog.begin(module,action);}
 public static OperationSpan follow(String module,String action){return new OperationSpan(module,action,true);}
 public void submitted(){synchronized(this){if(!finished)OperationLog.event(id,module,action,OperationLog.Result.DISPATCHED,elapsed());}}
 public String id(){return id;}
 public synchronized void state(){if(!finished)OperationLog.event(id,module,action,OperationLog.Result.STATE,elapsed());}
 public synchronized void finish(OperationLog.Result result){if(finished)return;if(result==OperationLog.Result.STARTED||result==OperationLog.Result.DISPATCHED||result==OperationLog.Result.STATE)throw new IllegalArgumentException("Terminal result required");finished=true;OperationLog.event(id,module,action,result,elapsed());}
 private long elapsed(){return (System.nanoTime()-start)/1000000;}
}
