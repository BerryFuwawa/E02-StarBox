package com.e02.starbox.preview;
import java.util.*;import com.e02.rootconsole.*;

/** Production AIDL lifecycle independent of Android/Binder, with an independent Root output lease. */
public final class NavigationApiSession {
    public interface Access {
        boolean approved(int uid,String identity,boolean physical,boolean localSelfTest);
        default boolean approvedLanes(int uid,String identity,boolean localSelfTest){return false;}
    }
    public static final class State {
        public final String code,session,phase,cause,restoration;public final long revision,accepted,applied;public final boolean physical,confirmed,terminal,laneSession;
        final int confirmedLaneCount;
        State(String code,String session,String phase,String cause,long revision,long accepted,long applied,boolean physical,boolean confirmed,boolean terminal){
            this(code,session,phase,cause,revision,accepted,applied,physical,confirmed,terminal,"NONE");
        }
        State(String code,String session,String phase,String cause,long revision,long accepted,long applied,boolean physical,boolean confirmed,boolean terminal,String restoration){
            this(code,session,phase,cause,revision,accepted,applied,physical,confirmed,terminal,restoration,false,-1);
        }
        State(String code,String session,String phase,String cause,long revision,long accepted,long applied,boolean physical,boolean confirmed,boolean terminal,String restoration,boolean laneSession,int confirmedLaneCount){
            this.code=code;this.session=session;this.phase=phase;this.cause=cause;this.revision=revision;this.accepted=accepted;this.applied=applied;this.physical=physical;this.confirmed=confirmed;this.terminal=terminal;this.restoration=restoration;this.laneSession=laneSession;
            this.confirmedLaneCount = confirmedLaneCount;
        }
    }
    private final NavCore core;private final NavCore.Clock clock;private final Access access;private final NavigationOutputClient output;
    private int owner=-1;private String session="",identity="",cause="",restoration="NONE";private boolean physical,attempted,closing,active,terminal=true,closed,laneSession,localSelfTest,laneClear;
    private long last,sequence=-1,applied=-1,revision,nextCheck,absoluteDeadline;private int failures;private boolean confirmed;
    private NavigationTestFields lastFrame;
    private boolean stopDeliveryUncertain;
    private volatile State latest=new State("IDLE","","IDLE","",0,-1,-1,false,false,true);
    private volatile State lastTerminal=latest;
    private int lastTerminalOwner=-1;
    private String lastTerminalIdentity="";
    private static final int MAX_RESTORED_SESSIONS = 8;
    private final Map<String, RestoredSession> restoredSessions = new LinkedHashMap<>();
    private static final class RestoredSession {
        final int uid;
        final String identity;
        final State state;
        RestoredSession(int uid, String identity, State state) {
            this.uid = uid;
            this.identity = identity;
            this.state = state;
        }
    }
    public NavigationApiSession(NavCore core,NavCore.Clock clock,Access access,NavigationOutputClient output){this.core=core;this.clock=clock;this.access=access;this.output=output;}
    private State publish(String code, String phase, boolean done) {
        terminal = done;
        boolean frameConfirmed = confirmed && !closing && applied == sequence && phase.equals("ACTIVE");
        int confirmedLaneCount = frameConfirmed && lastFrame != null && lastFrame.lanes != null
                ? lastFrame.lanes.count() : -1;
        latest = new State(code, session, phase, cause, ++revision, sequence, applied, physical,
                frameConfirmed, done, phase.equals("RESTORED") ? restoration : "NONE", laneSession, confirmedLaneCount);
        if (done) {
            lastTerminalOwner = owner;
            lastTerminalIdentity = identity;
            lastTerminal = latest;
            if (physical && phase.equals("RESTORED")) {
                restoredSessions.put(session, new RestoredSession(owner, identity, latest));
                if (restoredSessions.size() > MAX_RESTORED_SESSIONS) {
                    Iterator<String> oldest = restoredSessions.keySet().iterator();
                    oldest.next();
                    oldest.remove();
                }
            }
        }
        return latest;
    }
    private State failure(String code){return new State(code,"","IDLE","",revision,-1,-1,false,false,true);}
    public State peek(){return latest;}
    public State lastTerminal(){return lastTerminal;}
    private boolean owner(int uid,String id,String actual){return owner==uid&&session.equals(id)&&identity.equals(actual)&&!session.isEmpty();}
    private boolean baseAccess(int uid,String id,boolean physical,boolean localSelfTest){try{return access.approved(uid,id,physical,localSelfTest);}catch(RuntimeException missing){return false;}}
    private boolean laneAccess(int uid,String id,boolean localSelfTest){try{return access.approvedLanes(uid,id,localSelfTest);}catch(RuntimeException missing){return false;}}
    private boolean approved(){return baseAccess(owner,identity,physical,localSelfTest)&&(!laneSession||laneAccess(owner,identity,localSelfTest));}
    private boolean expired(){
        long now=clock.now();
        return now-last>=15000||(absoluteDeadline>0&&now>=absoluteDeadline)||!core.owns(owner,session);
    }
    public synchronized State begin(int uid,String actual,boolean physical){return begin(uid,actual,physical,false);}
    public synchronized State begin(int uid,String actual,boolean physical,boolean finiteTest){
        return begin(uid,actual,physical,finiteTest,false);
    }
    public synchronized State begin(int uid,String actual,boolean physical,boolean finiteTest,boolean lanes){
        return begin(uid,actual,physical,finiteTest,lanes,false);
    }
    synchronized State begin(int uid,String actual,boolean physical,boolean finiteTest,boolean lanes,boolean localSelfTest){
        if(closed)return failure("SERVICE_STOPPED");
        tick();if(active||closing)return failure(latest.phase.equals("RECOVERY_REQUIRED")?"RECOVERY_REQUIRED":"BUSY");
        if(actual==null||actual.isEmpty()||!baseAccess(uid,actual,physical,localSelfTest))return failure("NOT_APPROVED");
        if(lanes&&!physical)return failure("INVALID_DATA");
        if(lanes&&!laneAccess(uid,actual,localSelfTest))return failure("LANES_NOT_APPROVED");
        String id=core.begin(uid);if(id.isEmpty())return failure("BUSY");
        owner=uid;session=id;identity=actual;this.physical=physical;laneSession=lanes;this.localSelfTest=localSelfTest;active=true;closing=false;attempted=false;confirmed=false;terminal=false;stopDeliveryUncertain=false;laneClear=false;
        last=clock.now();absoluteDeadline=finiteTest?last+15000:0;sequence=applied=-1;lastFrame=null;failures=0;nextCheck=0;cause="";restoration="NONE";return publish(physical?"READY":"PREVIEW_ONLY","READY",false);
    }
    public synchronized State submit(int uid,String id,String actual,long seq,String road,int metres,String turn,int lanes,int[] recommended,String requestedOutput){
        return submit(uid,id,actual,seq,road,metres,turn,lanes,recommended,requestedOutput,null,null);
    }
    public synchronized State submit(int uid,String id,String actual,long seq,String road,int metres,String turn,int lanes,int[] recommended,String requestedOutput,int[] laneActions,int[] recommendedActions){
        return submit(uid,id,actual,seq,road,metres,turn,lanes,recommended,requestedOutput,laneActions,recommendedActions,false);
    }
    synchronized State submit(int uid,String id,String actual,long seq,String road,int metres,String turn,int lanes,int[] recommended,String requestedOutput,int[] laneActions,int[] recommendedActions,boolean clearLanes){
        if(!owner(uid,id,actual)||!active||closing)return failure("NO_SESSION");
        if(!approved()){stop("REVOKED");return latest;}
        if(expired()){stop("EXPIRED");return latest;}
        if(requestedOutput!=null&&!requestedOutput.isEmpty()&&!requestedOutput.equals(physical?"physical":"preview"))return failure("OUTPUT_MODE_MISMATCH");
        if(seq<=sequence)return failure("STALE_SEQUENCE");
        if(!laneSession&&(laneActions!=null||recommendedActions!=null||clearLanes))return failure("LANE_SESSION_REQUIRED");
        NavigationTestFields frame=null;
        if(physical){
            if(!laneSession&&(lanes!=0||recommended!=null&&recommended.length>0))return failure("PHYSICAL_LANES_UNAVAILABLE");
            try{
                NavigationLaneFields laneFields=null;
                if(laneSession){
                    if(recommended!=null&&recommended.length>0)return failure("INVALID_LANES");
                    if(clearLanes){
                        if(lanes!=0||laneActions!=null||recommendedActions!=null)return failure("INVALID_LANES");
                        laneFields=NavigationLaneFields.clear();
                    }else{
                        if(laneActions==null||recommendedActions==null||lanes<1||lanes>8||lanes!=laneActions.length||lanes!=recommendedActions.length)return failure("INVALID_LANES");
                        int[] back=laneActions.clone(),front=recommendedActions.clone();laneFields=new NavigationLaneFields(back,front);
                        int n=0;for(int action:front)if(action!=NavigationLaneCodec.NO_RECOMMENDATION)n++;
                        recommended=new int[n];int at=0;for(int i=0;i<front.length;i++)if(front[i]!=NavigationLaneCodec.NO_RECOMMENDATION)recommended[at++]=i;
                    }
                }
                frame=new NavigationTestFields(road,metres,turn,laneFields);
            }catch(IllegalArgumentException invalid){return failure("INVALID_DATA");}
            if(lastFrame!=null)try{NavigationTurnCommit.validate(lastFrame.metres,lastFrame.code,frame.metres,frame.code);}catch(IllegalStateException needsDistance){return failure("TURN_REQUIRES_NEW_DISTANCE");}
            if(!attempted)try{
                NavigationOutputClient.Reply support=output.request(NavigationOutputClient.Action.STATUS,"",-1,null);
                if(support.phase.equals("RECOVERY_REQUIRED"))return failure("RECOVERY_REQUIRED");
                if(Arrays.asList("ACTIVE","CHECKING","RESTORING").contains(support.phase))return failure("BUSY");
                if(!Arrays.asList("IDLE","RESTORED","CANCELLED","FAILED").contains(support.phase))return failure("ROOT_OUTPUT_UNAVAILABLE");
                laneClear=support.laneClear;
            }catch(Exception unsupported){output.release();return failure("ROOT_OUTPUT_UNAVAILABLE");}
            if(clearLanes&&!laneClear)return failure("LANE_CLEAR_UNAVAILABLE");
        }
        String code=core.submit(uid,id,seq,road,metres,turn,lanes,recommended==null?new int[0]:recommended);
        if(!code.equals("PREVIEW_ONLY"))return failure(code);
        sequence=seq;last=clock.now();
        if(!physical)return publish("PREVIEW_ONLY","ACTIVE",false);
        NavigationOutputClient.Action action=attempted?NavigationOutputClient.Action.UPDATE:NavigationOutputClient.Action.START;
        attempted=true;
        try{
            NavigationOutputClient.Reply reply=output.request(action,session,seq,frame,absoluteDeadline);
            if(!Arrays.asList("QUEUED","OK").contains(reply.result)&&action==NavigationOutputClient.Action.START&&!session.equals(reply.session)){
                cause=reply.result;finish(reply.result,"NO_OUTPUT");return latest;
            }
            if(!session.equals(reply.session)){
                // A different Root session must never be stopped or exposed to this application.
                active=false;core.clear();confirmed=false;closing=true;cause="OWNERSHIP_UNCONFIRMED";
                return publish("RECOVERY_UNCONFIRMED","RECOVERY_REQUIRED",false);
            }
            if(!Arrays.asList("QUEUED","OK").contains(reply.result)){cause=reply.result;stop(reply.result);return latest;}
            lastFrame=frame;
            reconcile(reply);
            return latest;
        }catch(Exception unavailable){cause="DELIVERY_UNCERTAIN";stop("DELIVERY_UNCERTAIN");return latest;}
    }
    private void finish(String code,String phase){active=false;closing=false;confirmed=false;core.clear();output.release();publish(code,phase,true);}
    private void reconcile(NavigationOutputClient.Reply reply){
        if(!session.equals(reply.session)){confirmed=false;active=false;closing=true;core.clear();cause="OWNERSHIP_UNCONFIRMED";publish("RECOVERY_UNCONFIRMED","RECOVERY_REQUIRED",false);return;}
        if(reply.accepted>sequence||reply.applied>sequence){confirmed=false;active=false;closing=true;core.clear();cause="SEQUENCE_UNCONFIRMED";publish("RECOVERY_UNCONFIRMED","RECOVERY_REQUIRED",false);return;}
        applied=reply.applied;confirmed=reply.confirmed;failures=0;nextCheck=clock.now()+1000;
        switch(reply.phase){
            case "RESTORED":
                if(!Arrays.asList("EXACT_READBACK","EMPTY_LANES_CLEARED").contains(reply.restoration)){active=false;closing=true;confirmed=false;core.clear();cause="RESTORATION_UNCONFIRMED";publish("RECOVERY_UNCONFIRMED","RECOVERY_REQUIRED",false);break;}
                // STOPPED acknowledges the stop request. Keep the reason that triggered it.
                if(!"STOPPED".equals(reply.cause)||cause.isEmpty())cause=reply.cause;
                restoration=reply.restoration;finish("RESTORED","RESTORED");break;
            case "CANCELLED":case "FAILED":cause=reply.cause;finish(reply.phase,"NO_OUTPUT");break;
            case "RECOVERY_REQUIRED":active=false;closing=true;confirmed=false;core.clear();cause=reply.cause;publish("RECOVERY_REQUIRED","RECOVERY_REQUIRED",false);break;
            case "RESTORING":
                if(!closing){active=false;closing=true;core.clear();cause=reply.cause;}
                confirmed=false;
                publish("ENDING","RESTORING",false);
                break;
            case "ACTIVE":case "CHECKING":
                if(closing)publish("ENDING","RESTORING",false);
                else if(reply.phase.equals("ACTIVE")&&confirmed&&applied==sequence)publish("DISPLAY_CONFIRMED","ACTIVE",false);
                else publish("QUEUED","CHECKING",false);
                break;
            default:confirmed=false;active=false;closing=true;core.clear();cause="STATE_UNCONFIRMED";publish("RECOVERY_UNCONFIRMED","RECOVERY_REQUIRED",false);
        }
    }
    private void uncertain(){
        confirmed=false;failures++;nextCheck=clock.now()+(1000L<<Math.min(3,failures-1));
        publish("RECOVERY_UNCONFIRMED",failures>=4?"RECOVERY_REQUIRED":"RESTORING",false);
    }
    private void stop(String why){
        cause=why;active=false;core.clear();confirmed=false;
        if(!physical||!attempted){finish("ENDED","NO_OUTPUT");return;}
        closing=true;publish("ENDING","RESTORING",false);
        stopDeliveryUncertain=false;
        try{NavigationOutputClient.Reply reply=output.request(NavigationOutputClient.Action.STOP,session,-1,null);reconcile(reply);}catch(Exception unavailable){stopDeliveryUncertain=true;uncertain();}
    }
    private void refreshOutput(){
        try{
            NavigationOutputClient.Reply reply=output.request(NavigationOutputClient.Action.STATUS,"",-1,null);
            if (stopDeliveryUncertain && closing && reply.result.equals("OK") && session.equals(reply.session)
                    && reply.accepted <= sequence && reply.applied <= sequence
                    && (reply.phase.equals("ACTIVE") || reply.phase.equals("CHECKING"))) {
                // An active snapshot confirms ownership, but does not acknowledge the stop.
                reply = output.request(NavigationOutputClient.Action.STOP, session, -1, null);
            }
            reconcile(reply);
            stopDeliveryUncertain = false;
        }catch(Exception unavailable){
            if(!closing){active=false;closing=true;core.clear();cause="CONNECTION_LOST";stopDeliveryUncertain=true;}
            uncertain();
        }
    }
    public synchronized State end(int uid,String id,String actual,String why){
        if(!owner(uid,id,actual))return failure("NO_SESSION");
        if(terminal)return latest;
        if(closing&&(stopDeliveryUncertain||"RESTORING".equals(latest.phase))){
            // Resume ownership checks only when the caller retries after the monitor gave up.
            if("STOPPED".equals(why)&&"RECOVERY_REQUIRED".equals(latest.phase))refreshOutput();
            return latest;
        }
        stop(why);
        return latest;
    }
    public synchronized State read(int uid,String id,String actual){
        if(!owner(uid,id,actual)){
            if(uid==lastTerminalOwner&&lastTerminal.session.equals(id)&&lastTerminalIdentity.equals(actual))return lastTerminal;
            RestoredSession prior = restoredSessions.get(id);
            if (prior != null && prior.uid == uid && prior.identity.equals(actual)) return prior.state;
            return failure("NO_SESSION");
        }
        if(active&&!approved()){stop("REVOKED");return latest;}
        if(active&&expired()){stop("EXPIRED");return latest;}
        if((active||closing)&&physical&&attempted)refreshOutput();
        return latest;
    }
    public synchronized State tick(){
        if(terminal)return latest;
        boolean permitted=!active||approved();if(active&&(!permitted||expired())){stop(permitted?"EXPIRED":"REVOKED");return latest;}
        if((active||closing)&&physical&&attempted&&clock.now()>=nextCheck&&failures<4){
            refreshOutput();
        }return latest;
    }
    public synchronized State revoke(){if(!terminal)stop("REVOKED");return latest;}
    public synchronized State close(){closed=true;if(!terminal)stop("SERVICE_STOPPED");return latest;}
}
