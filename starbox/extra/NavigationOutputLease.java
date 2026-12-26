package com.e02.starbox.preview;
/** Physical ownership policy. A real backend may be supplied only after its start/stop trial. */
public final class NavigationOutputLease {
 public interface Clock{long now();}
 public interface Port{boolean rootReady()throws Exception;boolean oemNavigationActive()throws Exception;boolean outputVerified();String acquire()throws Exception;boolean owns(String token)throws Exception;void display(String token,OemNavigationTranslator.Frame frame)throws Exception;void release(String token)throws Exception;}
 private final Port port;private final Clock clock;private String token="",pending="";private long last,sequence=-1;private boolean active;
 public NavigationOutputLease(Port port,Clock clock){this.port=port;this.clock=clock;}
 public synchronized void begin()throws Exception{expire();if(!pending.isEmpty())end();if(active)throw new IllegalStateException("BUSY");if(!port.outputVerified())throw new IllegalStateException("PHYSICAL_OUTPUT_UNVERIFIED");if(!port.rootReady())throw new IllegalStateException("ROOT_UNAVAILABLE");if(port.oemNavigationActive())throw new IllegalStateException("OEM_NAVIGATION_ACTIVE");String acquired=port.acquire();if(acquired==null||acquired.isEmpty())throw new IllegalStateException("OWNERSHIP_NOT_CONFIRMED");token=acquired;active=true;sequence=-1;last=clock.now();}
 public synchronized void submit(long next,String road,int metres,String turn)throws Exception{expire();if(!active)throw new IllegalStateException("NO_SESSION");if(next<=sequence)throw new IllegalArgumentException("STALE_SEQUENCE");OemNavigationTranslator.Frame frame=OemNavigationTranslator.translate(road,metres,turn);
  if(!port.rootReady()){pending=token;abandon();throw new IllegalStateException("ROOT_UNAVAILABLE");}if(port.oemNavigationActive()||!port.owns(token)){abandon();throw new IllegalStateException("OWNERSHIP_LOST");}
  try{port.display(token,frame);sequence=next;last=clock.now();}catch(Exception failed){end();throw failed;}
 }
 public synchronized void expire()throws Exception{if(active&&clock.now()-last>=15000)end();}
 public synchronized void end()throws Exception{if(active){pending=token;abandon();}if(pending.isEmpty())return;if(!port.rootReady())throw new IllegalStateException("CLEANUP_PENDING_ROOT");if(port.oemNavigationActive()||!port.owns(pending)){pending="";return;}port.release(pending);pending="";}
 private void abandon(){token="";active=false;sequence=-1;}
 public synchronized boolean active(){return active;}
 public synchronized boolean cleanupPending(){return !pending.isEmpty();}
}
