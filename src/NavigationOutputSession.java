package com.e02.rootconsole;

import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** One owned output session. Only step() opens or operates an output handle. */
public final class NavigationOutputSession {
    public static final long LEASE_MS=15000, MAX_REQUEST_AGE_MS=2000;
    public enum Phase { IDLE, CHECKING, ACTIVE, RESTORING, RESTORED, CANCELLED, FAILED, RECOVERY_REQUIRED }
    public enum Code { OK, QUEUED, BUSY, NO_SESSION, STALE_SEQUENCE, STALE_REQUEST, INVALID,
        ROOT_ENDED, STOPPED, EXPIRED, CLOSED, PORT_FAILED, OWNERSHIP_CHANGED, RECOVERY_REQUIRED,
        OEM_IDLE, OEM_ACTIVE }
    public enum Restoration { NONE, EXACT_READBACK, EMPTY_LANES_CLEARED }
    public enum TurnRestore { UNKNOWN, DISTANCE_UNCHANGED, ZERO_DISTANCE_AND_TURN, SAVED_DISTANCE_OR_TURN }
    public interface Gate { void check() throws Exception; }
    public interface Handle extends AutoCloseable {
        void apply(NavigationTestFields frame,Gate gate)throws Exception;
        void verify(Gate gate)throws Exception;
        void restore()throws Exception;
        default Restoration restoration(){return Restoration.EXACT_READBACK;}
        default TurnRestore turnRestore(){return TurnRestore.UNKNOWN;}
        /** Read only the recovery receipt for this handle, including after close(). */
        default Restoration savedRestoration()throws Exception{return Restoration.NONE;}
        void close()throws Exception;
    }
    public interface Port {
        Handle open()throws Exception; boolean recoveryPending()throws Exception;
        default Code readGuidance()throws Exception{return Code.PORT_FAILED;}
        default Handle open(boolean lanes)throws Exception{if(lanes)throw new IllegalStateException("LANES_UNSUPPORTED");return open();}
    }
    public interface Events {
        void record(Phase phase,Code code,long accepted,long applied);
        default void record(Phase phase,Code code,long accepted,long applied,Restoration restoration){record(phase,code,accepted,applied);}
        default void record(Phase phase,Code code,long accepted,long applied,Restoration restoration,TurnRestore turnRestore){
            record(phase,code,accepted,applied,restoration);
        }
    }
    public static final class OwnershipChanged extends Exception { public OwnershipChanged(){super("OWNERSHIP_CHANGED");} }
    public static final class Snapshot {
        public final Phase phase;public final Code code;public final String session;
        public final long acceptedSequence,appliedSequence;public final boolean readbackConfirmed;
        public final Restoration restoration;
        Snapshot(Phase phase,Code code,String session,long accepted,long applied,boolean confirmed){
            this(phase,code,session,accepted,applied,confirmed,phase==Phase.RESTORED?Restoration.EXACT_READBACK:Restoration.NONE);
        }
        Snapshot(Phase phase,Code code,String session,long accepted,long applied,boolean confirmed,Restoration restoration){
            this.phase=phase;this.code=code;this.session=session;acceptedSequence=accepted;appliedSequence=applied;readbackConfirmed=confirmed;this.restoration=restoration;
        }
    }
    private final Object state=new Object(),worker=new Object();
    private final LongSupplier clock;private final BooleanSupplier allowed;private final Port port;private final Events events;
    private Phase phase=Phase.IDLE;private Code reason=Code.OK;
    private String session="";private long accepted=-1,applied=-1,lastAccepted,absoluteDeadline;
    private NavigationTestFields pending;private boolean cancelled,closed,confirmed,recheck,withLanes;
    private Restoration restoration=Restoration.NONE;
    private final java.util.Map<String,Long> recent=new java.util.LinkedHashMap<>();
    private Handle handle; // exclusively owned by step(), never closed from a request/Binder thread
    private Handle recoveryHandle;

    public NavigationOutputSession(LongSupplier clock,BooleanSupplier allowed,Port port,Events events){
        this.clock=clock;this.allowed=allowed;this.port=port;this.events=events==null?(p,c,a,d)->{}:events;
    }
    private boolean live(){return phase==Phase.CHECKING||phase==Phase.ACTIVE||phase==Phase.RESTORING;}
    private boolean authorized(){try{return allowed.getAsBoolean();}catch(RuntimeException unavailable){return false;}}
    private boolean fresh(long sent){long now=clock.getAsLong();return sent>=0&&sent<=now&&now-sent<=MAX_REQUEST_AGE_MS;}
    private static boolean validId(String id){try{return id!=null&&UUID.fromString(id).toString().equals(id);}catch(IllegalArgumentException bad){return false;}}
    private Code guidanceAccess(){synchronized(state){
        if(closed)return Code.CLOSED;
        if(!authorized())return Code.ROOT_ENDED;
        if(live())return Code.BUSY;
        return phase==Phase.RECOVERY_REQUIRED?Code.RECOVERY_REQUIRED:Code.OK;
    }}
    Code readGuidance(){
        Code access=guidanceAccess();
        if(access!=Code.OK)return access;
        // Read outside the session lock so STOP and expiry never wait for car service.
        try{
            if(port.recoveryPending())return Code.RECOVERY_REQUIRED;
            Code sample=port.readGuidance();
            access=guidanceAccess();
            return access==Code.OK?sample:access;
        }catch(Exception unavailable){return Code.PORT_FAILED;}
    }
    public Code start(String id,long sequence,long sent,NavigationTestFields frame){return start(id,sequence,sent,frame,0);}
    public Code start(String id,long sequence,long sent,NavigationTestFields frame,long absoluteDeadline){synchronized(state){
        if(closed)return Code.CLOSED;if(!authorized())return Code.ROOT_ENDED;
        if(live())return Code.BUSY;if(phase==Phase.RECOVERY_REQUIRED){recheck=true;state.notifyAll();return Code.RECOVERY_REQUIRED;}
        if(!validId(id)||sequence<0||frame==null)return Code.INVALID;if(!fresh(sent))return Code.STALE_REQUEST;
        long now=clock.getAsLong();recent.entrySet().removeIf(e->e.getValue()<now);
        if(absoluteDeadline<0||absoluteDeadline>0&&(absoluteDeadline<=now||absoluteDeadline-now>LEASE_MS))return Code.INVALID;
        if(recent.containsKey(id))return Code.NO_SESSION;if(recent.size()>=32)return Code.BUSY;
        recent.put(id,now+MAX_REQUEST_AGE_MS);
        session=id;accepted=sequence;applied=-1;lastAccepted=clock.getAsLong();pending=frame;this.absoluteDeadline=absoluteDeadline;
        withLanes=frame.lanes!=null;restoration=Restoration.NONE;
        cancelled=false;confirmed=false;phase=Phase.CHECKING;reason=Code.QUEUED;state.notifyAll();return Code.QUEUED;
    }}
    public Code update(String id,long sequence,long sent,NavigationTestFields frame){synchronized(state){
        if(closed)return Code.CLOSED;if(!session.equals(id)||!live()||cancelled||phase==Phase.RESTORING)return Code.NO_SESSION;
        if(!authorized())return Code.ROOT_ENDED;
        if(clock.getAsLong()-lastAccepted>=LEASE_MS||absoluteDeadline>0&&clock.getAsLong()>=absoluteDeadline)return Code.EXPIRED;
        if(sequence<=accepted)return Code.STALE_SEQUENCE;if(sequence<0||frame==null||withLanes!=(frame.lanes!=null))return Code.INVALID;
        if(!fresh(sent))return Code.STALE_REQUEST;
        accepted=sequence;lastAccepted=clock.getAsLong();pending=frame;state.notifyAll();return Code.QUEUED;
    }}
    public Code stop(String id){synchronized(state){
        if(!session.equals(id)||!live())return Code.NO_SESSION;
        cancelled=true;pending=null;reason=Code.STOPPED;state.notifyAll();return Code.QUEUED;
    }}
    public void close(){synchronized(state){closed=true;if(live()){cancelled=true;pending=null;reason=Code.CLOSED;}state.notifyAll();}}
    public Snapshot status(){synchronized(state){return new Snapshot(phase,reason,session,accepted,applied,confirmed,restoration);}}
    public void requestRecoveryCheck(){synchronized(state){if(!closed&&phase==Phase.RECOVERY_REQUIRED){recheck=true;state.notifyAll();}}}
    private Code stopping(){synchronized(state){
        if(closed)return Code.CLOSED;if(cancelled)return reason;
        if(!authorized())return Code.ROOT_ENDED;if(clock.getAsLong()-lastAccepted>=LEASE_MS||absoluteDeadline>0&&clock.getAsLong()>=absoluteDeadline)return Code.EXPIRED;return null;
    }}
    private void gate()throws Exception{if(stopping()!=null)throw new IllegalStateException("SESSION_ENDED");}
    private void publish(Phase next,Code code){publish(next,code,Restoration.NONE);}
    private void publish(Phase next,Code code,Restoration restoredKind){publish(next,code,restoredKind,TurnRestore.UNKNOWN);}
    private void publish(Phase next,Code code,Restoration restoredKind,TurnRestore turnRestore){long a,d;synchronized(state){phase=next;reason=code;if(next!=Phase.ACTIVE)confirmed=false;restoration=next==Phase.RESTORED?restoredKind:Restoration.NONE;a=accepted;d=applied;}
        try{events.record(next,code,a,d,next==Phase.RESTORED?restoredKind:Restoration.NONE,turnRestore);}catch(RuntimeException ignored){}
    }
    /** Called by one independent Root worker; also executable with a fake clock and port in host tests. */
    public void step(){synchronized(worker){
        boolean checkingRecovery;synchronized(state){checkingRecovery=phase==Phase.RECOVERY_REQUIRED&&recheck;recheck=false;}
        if(checkingRecovery){checkRecovery();return;}
        synchronized(state){if(!live()||phase==Phase.RESTORING)return;}
        Code stop=stopping();if(stop!=null){finish(stop);return;}
        try{
            if(handle==null){
                if(port.recoveryPending()){publish(Phase.RECOVERY_REQUIRED,Code.RECOVERY_REQUIRED);return;}
                publish(Phase.CHECKING,Code.QUEUED);gate();handle=port.open(withLanes);gate();
            }
            NavigationTestFields frame;long sequence;
            synchronized(state){frame=pending;sequence=accepted;pending=null;}
            if(frame!=null){handle.apply(frame,this::gate);gate();synchronized(state){applied=sequence;confirmed=true;}publish(Phase.ACTIVE,Code.OK);}
            else handle.verify(this::gate);
        }catch(Exception error){
            Code why=stopping();if(why==null)why=error instanceof OwnershipChanged?Code.OWNERSHIP_CHANGED:Code.PORT_FAILED;
            finish(why);
        }
    }}
    private void checkRecovery(){
        try{
            if(port.recoveryPending())return;
            if(recoveryHandle==null){
                publish(Phase.CANCELLED,reason);
                return;
            }
            Restoration kind=recoveryHandle.savedRestoration();
            if(kind!=Restoration.NONE){
                recoveryHandle=null;
                publish(Phase.RESTORED,reason,kind);
            }
        }catch(Exception unavailable){/* Keep the session pending until a later check can confirm it. */}
    }
    private void finish(Code why){
        Handle owned=handle;handle=null;boolean hadHandle=owned!=null;boolean restored=false;Restoration restoredKind=Restoration.NONE;
        synchronized(state){pending=null;cancelled=true;}
        if(owned!=null){publish(Phase.RESTORING,why);try{owned.restore();restoredKind=owned.restoration();restored=restoredKind!=Restoration.NONE;}catch(Exception failed){why=failed instanceof OwnershipChanged?Code.OWNERSHIP_CHANGED:Code.PORT_FAILED;}
            finally{try{owned.close();}catch(Exception failed){restored=false;why=Code.PORT_FAILED;}}
        }
        boolean pendingRecovery=true;try{pendingRecovery=port.recoveryPending();}catch(Exception unavailable){}
        if(pendingRecovery||hadHandle&&!restored){recoveryHandle=owned;publish(Phase.RECOVERY_REQUIRED,why);}
        else if(hadHandle)publish(Phase.RESTORED,why,restoredKind,owned.turnRestore());
        else publish(why==Code.PORT_FAILED||why==Code.OWNERSHIP_CHANGED?Phase.FAILED:Phase.CANCELLED,why);
    }
    public boolean cleanupComplete(){synchronized(state){return !live()&&phase!=Phase.RECOVERY_REQUIRED;}}
    /** Wait is interruptible and bounded while active; idle sessions do not poll the vehicle. */
    public void awaitWork()throws InterruptedException{synchronized(state){if(!closed&&!recheck){if(live())state.wait(250);else state.wait();}}}
    public boolean isClosed(){synchronized(state){return closed&&!live();}}
}
