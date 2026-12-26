package com.e02.rootconsole;
import java.util.*;
/** Actual restoration algorithm, isolated from Binder for fault injection. */
public final class NavigationRestoreTransaction {
 static final class WriteUnconfirmed extends IllegalStateException {
  WriteUnconfirmed(Exception cause){super("RESTORE_NOT_APPLIED",cause);}
 }
 public interface Port {void parked()throws Exception;Map<Integer,Object> read()throws Exception;void journal(Map<Integer,Object> expected,boolean complete)throws Exception;void write(int id,Object value)throws Exception;long now();void pause()throws Exception;}
 public static void restore(Port p,Map<Integer,Object> original,Map<Integer,Object> initial,int[] order)throws Exception{
  restore(p,original,initial,order,false);
 }
 static void restore(Port p,Map<Integer,Object> original,Map<Integer,Object> initial,int[] order,boolean journalKeepsBothStates)throws Exception{
  Map<Integer,Object> expected=new LinkedHashMap<>(initial);p.parked();if(!p.read().equals(expected))throw new IllegalStateException("OWNERSHIP_CHANGED");
  for(int id:order){p.parked();if(!p.read().equals(expected))throw new IllegalStateException("OWNERSHIP_CHANGED");Object target=original.get(id);if(Objects.equals(target,expected.get(id)))continue;Map<Integer,Object> before=new LinkedHashMap<>(expected),after=new LinkedHashMap<>(expected);after.put(id,target);p.journal(after,false);Exception setterFailure=null;try{p.write(id,target);}catch(Exception e){setterFailure=e;}long until=p.now()+2000;
   while(true){p.parked();Map<Integer,Object> actual=p.read();if(actual.equals(after)){expected=after;break;}if(!actual.equals(before))throw new IllegalStateException("EXTERNAL_CHANGE");if(setterFailure!=null||p.now()>=until){
    // The request can take effect after a timeout. Preserve its intent when the journal also has the confirmed state.
    if(!journalKeepsBothStates)p.journal(before,false);
    throw new WriteUnconfirmed(setterFailure);
   }p.pause();}
  }
  p.parked();if(!p.read().equals(original))throw new IllegalStateException("RESTORE_NOT_CONFIRMED");p.journal(new LinkedHashMap<>(original),true);
 }
}
