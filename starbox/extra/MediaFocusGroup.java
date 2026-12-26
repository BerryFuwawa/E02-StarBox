package com.e02.starbox.preview;
import java.util.*;
/** Shared audio ownership logic, independent of Android. Backend callback must call lost on external focus loss. */
public final class MediaFocusGroup {
 public interface Backend{boolean request();void abandon();}
 private final Backend backend;private final Map<Object,Runnable> users=new IdentityHashMap<>();
 public MediaFocusGroup(Backend b){backend=b;}
 public synchronized boolean acquire(Object owner,Runnable lost){if(users.containsKey(owner))return true;if(users.isEmpty()&&!backend.request())return false;users.put(owner,lost);return true;}
 public synchronized void release(Object owner){if(users.remove(owner)!=null&&users.isEmpty())backend.abandon();}
 public void lost(){List<Runnable> callbacks;synchronized(this){callbacks=new ArrayList<>(users.values());if(!users.isEmpty())backend.abandon();users.clear();}for(Runnable r:callbacks)try{r.run();}catch(RuntimeException ignored){}}
 public synchronized int size(){return users.size();}
}
