package com.e02.starbox.preview;
import java.util.*;import java.util.concurrent.Executor;
/** One serialized consumer; pending changes to the same field collapse to the most recent. */
public final class LatestControlQueue {
 public interface Apply {void run(String field,int value);}
 private final Executor executor;private final Apply apply;private final LinkedHashMap<String,Integer> pending=new LinkedHashMap<>();private boolean scheduled,closed;
 public LatestControlQueue(Executor executor,Apply apply){this.executor=executor;this.apply=apply;}
 public synchronized void submit(String field,int value){if(closed)return;pending.put(field,value);if(!scheduled){scheduled=true;executor.execute(this::drain);}}
 private void drain(){while(true){String field;int value;synchronized(this){if(closed||pending.isEmpty()){scheduled=false;return;}Map.Entry<String,Integer> item=pending.entrySet().iterator().next();field=item.getKey();value=item.getValue();pending.remove(field);}apply.run(field,value);}}
 public synchronized void close(Runnable restore){if(closed)return;closed=true;pending.clear();executor.execute(restore);}
}
