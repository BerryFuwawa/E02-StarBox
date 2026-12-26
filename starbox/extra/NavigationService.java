package com.e02.starbox.preview;

import android.app.Service;import android.content.*;import android.content.pm.*;import android.os.*;
import com.e02.starbox.api.*;import com.e02.rootconsole.*;
import org.json.*;import java.util.*;import java.util.concurrent.*;

/** API 4: preview, physical navigation and lane output have independent signed grants/entry points. */
public class NavigationService extends Service {
    static final String LOCAL_SELF_TEST = "com.e02.starbox.preview.LOCAL_NAVIGATION_SELF_TEST";
    static volatile NavCore CORE=new NavCore(SystemClock::elapsedRealtime);
    static final Map<Integer,String> PENDING=new ConcurrentHashMap<>(),PENDING_IDENTITIES=new ConcurrentHashMap<>();
    static final Map<Integer,Boolean> PENDING_PHYSICAL=new ConcurrentHashMap<>();
    static final Map<Integer,Boolean> PENDING_LANES=new ConcurrentHashMap<>();
    private static volatile NavigationService instance;
    private volatile boolean stopping;private NavigationApiSession session;
    private final Map<String,Registration> clients=new ConcurrentHashMap<>();
    private final Map<String,Long> rejectedStarts=new HashMap<>();
    private final ScheduledExecutorService work=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"navigation-api-watch");t.setDaemon(true);return t;});
    private final ThreadPoolExecutor callbacks=new ThreadPoolExecutor(2,2,30,TimeUnit.SECONDS,new ArrayBlockingQueue<Runnable>(16),r->{Thread t=new Thread(r,"navigation-api-callback");t.setDaemon(true);return t;},new ThreadPoolExecutor.AbortPolicy());
    private ScheduledFuture<?> monitor;

    protected NavigationOutputClient createOutput(){
        return new NavigationApiBridge(getFilesDir(),SystemClock::elapsedRealtime,new java.io.File(getPackageCodePath()));
    }
    protected long now(){return SystemClock.elapsedRealtime();}
    public void onCreate(){super.onCreate();try{OperationLog.initialize(getFilesDir(),getPackageManager().getPackageInfo(getPackageName(),0).versionName);}catch(Exception ignored){}CORE=new NavCore(this::now);session=new NavigationApiSession(CORE,this::now,new NavigationApiSession.Access(){public boolean approved(int uid,String id,boolean physical,boolean localSelfTest){return NavigationService.this.approved(uid,id,physical,localSelfTest);}public boolean approvedLanes(int uid,String id,boolean localSelfTest){return NavigationService.this.approvedLanes(uid,id,localSelfTest);}},createOutput());instance=this;}
    public IBinder onBind(Intent intent){
        return intent!=null&&LOCAL_SELF_TEST.equals(intent.getAction())?selfTestBinder:binder;
    }
    public void onDestroy(){stopping=true;synchronized(this){if(monitor!=null)monitor.cancel(false);}
        if(instance==this)instance=null;
        try{work.execute(()->{emit(session.close());for(Registration r:clients.values())r.detach();clients.clear();callbacks.shutdown();});}catch(RejectedExecutionException ignored){}
        work.shutdown();super.onDestroy();
    }
    static Bundle result(String code){Bundle b=new Bundle();b.putString("code",code);b.putBoolean("physicalOutput",false);return b;}
    static Bundle bundle(NavigationApiSession.State state){Bundle b=result(state.code);b.putString("sessionId",state.session);b.putString("phase",state.phase);b.putString("cause",state.cause);b.putString("restoration",state.restoration);b.putLong("revision",state.revision);b.putLong("acceptedSequence",state.accepted);b.putLong("appliedSequence",state.applied);b.putBoolean("physicalSession",state.physical);b.putBoolean("laneSession",state.laneSession);b.putBoolean("physicalOutput",state.confirmed);b.putBoolean("terminal",state.terminal);
        if (state.confirmedLaneCount >= 0) b.putInt("confirmedLaneCount", state.confirmedLaneCount);
        return b;
    }
    static String identity(Context context,int uid){try{
        String[] packages=context.getPackageManager().getPackagesForUid(uid);if(packages==null||packages.length==0)return "";Arrays.sort(packages);StringBuilder out=new StringBuilder();
        for(String pkg:packages){PackageInfo info=context.getPackageManager().getPackageInfo(pkg,PackageManager.GET_SIGNATURES);if(info.signatures==null||info.signatures.length==0)return "";
            out.append(pkg).append(':');List<String> signatures=new ArrayList<>();for(Signature signature:info.signatures){StringBuilder hash=new StringBuilder();for(byte v:java.security.MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()))hash.append(String.format(Locale.ROOT,"%02x",v&255));signatures.add(hash.toString());}Collections.sort(signatures);for(String signature:signatures)out.append(signature);
        }return out.toString();
    }catch(Exception unavailable){return "";}}
    static boolean physicalEnabled(Context c){return c.getSharedPreferences("navigation-output",0).getBoolean("enabled",false);}
    private boolean enabled(){return !stopping&&getSharedPreferences("connection",0).getBoolean("appActive",false);}
    private static boolean granted(Context context,int uid,String id,boolean physical,boolean localSelfTest){
        if(id.isEmpty())return false;
        boolean own=uid==android.os.Process.myUid();
        if(localSelfTest)return own&&NavigationUi.visible;
        boolean ordinary=own||context.getSharedPreferences("navigation-access",0).getBoolean(id,false);
        return ordinary&&(!physical||physicalEnabled(context)
                &&(own||context.getSharedPreferences("navigation-physical-access",0).getBoolean(id,false)));
    }
    public static boolean ordinaryAccessGranted(Context context, int uid) {
        return context.getSharedPreferences("connection", 0).getBoolean("appActive", false)
                && granted(context, uid, identity(context, uid), false, false);
    }
    private boolean approved(int uid,String pinned,boolean physical,boolean localSelfTest){
        return enabled()&&pinned.equals(identity(this,uid))&&granted(this,uid,pinned,physical,localSelfTest);
    }
    private boolean approvedLanes(int uid,String pinned,boolean localSelfTest){
        return approved(uid,pinned,true,localSelfTest)&&(localSelfTest
                ||getSharedPreferences("navigation-lane-access",0).getBoolean(pinned,false));
    }
    private void describeCallerOutputAccess(Bundle capabilities){
        int uid=Binder.getCallingUid();
        String id=identity(this,uid);
        String physical=!enabled()?"NOT_ENABLED":!physicalEnabled(this)?"PHYSICAL_DISABLED":
                granted(this,uid,id,true,false)?"APPROVED":"NOT_APPROVED";
        String lanes=physical.equals("APPROVED")&&!getSharedPreferences("navigation-lane-access",0).getBoolean(id,false)
                ?"LANES_NOT_APPROVED":physical;
        capabilities.putString("callerPhysicalAccess",physical);
        capabilities.putString("callerLaneAccess",lanes);
    }
    private Bundle request(String pkg,boolean physical){
        return request(pkg,physical,false);
    }
    private Bundle request(String pkg,boolean physical,boolean lanes){
        int uid=Binder.getCallingUid();if(!enabled())return accessResult("NOT_ENABLED",physical,lanes);String[] packages=getPackageManager().getPackagesForUid(uid);
        if(pkg==null||packages==null||!Arrays.asList(packages).contains(pkg))return accessResult("IDENTITY_MISMATCH",physical,lanes);
        String id=identity(this,uid);if(id.isEmpty())return accessResult("IDENTITY_MISMATCH",physical,lanes);
        if(physical&&!physicalEnabled(this))return accessResult("PHYSICAL_DISABLED",physical,lanes);
        if(physical&&!granted(this,uid,id,false,false)||lanes&&!granted(this,uid,id,true,false))return accessResult("NOT_APPROVED",physical,lanes);
        if(lanes?approvedLanes(uid,id,false):granted(this,uid,id,physical,false))return accessResult("APPROVED",physical,lanes);
        synchronized(PENDING){if(PENDING.size()>=16&&!PENDING.containsKey(uid))return accessResult("BUSY",physical,lanes);PENDING.put(uid,pkg);PENDING_IDENTITIES.put(uid,id);PENDING_PHYSICAL.put(uid,physical);PENDING_LANES.put(uid,lanes);}
        return accessResult("PENDING_USER_APPROVAL",physical,lanes);
    }
    private Bundle accessResult(String code,boolean physical,boolean lanes){OperationLog.event(null,"导航",lanes?"申请车道投送":physical?"申请实体投送":"申请导航预览",code.equals("APPROVED")?OperationLog.Result.SUCCEEDED:code.equals("PENDING_USER_APPROVAL")?OperationLog.Result.UNKNOWN:OperationLog.Result.FAILED,0);return result(code);}
    public static void setPhysicalEnabled(Context c,boolean enabled)throws Exception{
        if(!c.getSharedPreferences("navigation-output",0).edit().putBoolean("enabled",enabled).commit())throw new IllegalStateException("设置未保存，请重试");
        if(!enabled)notifyClients("RECHECK_AUTHORIZATION");
    }
    public static void approve(Context c,int uid,boolean allow)throws Exception{approve(c,uid,allow,false);}
    public static void approve(Context c,int uid,boolean allow,boolean expectedPhysical)throws Exception{
        approve(c,uid,allow,expectedPhysical,false);
    }
    public static void approve(Context c,int uid,boolean allow,boolean expectedPhysical,boolean expectedLanes)throws Exception{
        if(!NavigationUi.visible)throw new IllegalStateException("请在星匣的应用接入页面操作");
        synchronized(PENDING){
            String pkg=PENDING.get(uid),expected=PENDING_IDENTITIES.get(uid),actual=identity(c,uid);boolean physical=Boolean.TRUE.equals(PENDING_PHYSICAL.get(uid)),lanes=Boolean.TRUE.equals(PENDING_LANES.get(uid));
            if(physical!=expectedPhysical||lanes!=expectedLanes)throw new IllegalStateException("请求已变化，请刷新后重新选择");
            if(pkg==null||allow&&(actual.isEmpty()||!actual.equals(expected)))throw new IllegalStateException("应用身份已改变，请重新请求");
            if(allow&&physical&&(!physicalEnabled(c)||!granted(c,uid,actual,false,false)))throw new IllegalStateException("请先启用实体投送并允许该应用接入");
            if(allow&&lanes&&!granted(c,uid,actual,true,false))throw new IllegalStateException("请先允许该应用投送路名和转向");
            if(actual.equals(expected)&&!c.getSharedPreferences(lanes?"navigation-lane-access":physical?"navigation-physical-access":"navigation-access",0).edit().putBoolean(actual,allow).commit())throw new IllegalStateException("授权未保存，请重试");
            PENDING.remove(uid);PENDING_IDENTITIES.remove(uid);PENDING_PHYSICAL.remove(uid);PENDING_LANES.remove(uid);
        }
        if(!allow)notifyClients("RECHECK_AUTHORIZATION");
    }
    public static void revokeAll(Context c)throws Exception{
        boolean one=c.getSharedPreferences("navigation-access",0).edit().clear().commit(),two=c.getSharedPreferences("navigation-physical-access",0).edit().clear().commit(),three=c.getSharedPreferences("navigation-lane-access",0).edit().clear().commit();
        PENDING.clear();PENDING_IDENTITIES.clear();PENDING_PHYSICAL.clear();PENDING_LANES.clear();notifyClients("REVOKED");
        if(!one||!two||!three)throw new IllegalStateException("授权设置未完全保存，请重试");
    }
    public static void revokeLanes(Context c)throws Exception{if(!c.getSharedPreferences("navigation-lane-access",0).edit().clear().commit())throw new IllegalStateException("授权设置未保存，请重试");notifyClients("RECHECK_AUTHORIZATION");}
    public static JSONArray pending(){JSONArray rows=new JSONArray();synchronized(PENDING){for(Map.Entry<Integer,String> entry:PENDING.entrySet())try{JSONObject row=new JSONObject();row.put("uid",entry.getKey());row.put("package",entry.getValue());row.put("physical",Boolean.TRUE.equals(PENDING_PHYSICAL.get(entry.getKey())));row.put("lanes",Boolean.TRUE.equals(PENDING_LANES.get(entry.getKey())));rows.put(row);}catch(JSONException ignored){}}return rows;}
    public static void stopForExit(){PENDING.clear();PENDING_IDENTITIES.clear();PENDING_PHYSICAL.clear();PENDING_LANES.clear();NavigationService s=instance;if(s!=null){s.stopping=true;s.schedule(()->s.emit(s.session.close()));}else CORE.clear();}
    public static void notifyClients(String code){NavigationService s=instance;if(s!=null)s.schedule(()->s.emit(code.equals("RECHECK_AUTHORIZATION")?s.session.tick():s.session.revoke()));else CORE.clear();}
    public static String statusLabel(){NavigationService s=instance;return s==null?"尚未使用导航接口":NavigationMessages.describe(s.session.peek());}
    private void schedule(Runnable task){try{work.execute(task);}catch(RejectedExecutionException ignored){}}
    private synchronized void monitor(){if(stopping)return;if(monitor==null||monitor.isDone()||monitor.isCancelled())monitor=work.scheduleWithFixedDelay(()->{
        NavigationApiSession.State state=session.tick();emit(state);
        if(state.terminal||state.phase.equals("RECOVERY_REQUIRED"))synchronized(NavigationService.this){if(session.peek().revision==state.revision&&monitor!=null)monitor.cancel(false);}
    },1000,1000,TimeUnit.MILLISECONDS);}
    private void emit(NavigationApiSession.State state){Registration registration=clients.get(state.session);if(registration!=null){registration.record(state);registration.enqueue(state);if(state.terminal){clients.remove(state.session,registration);registration.detach();}}
        if(!state.terminal&&!state.phase.equals("RECOVERY_REQUIRED"))monitor();
    }
    private final class Registration implements Runnable {
        final int uid;final String id,identity;final INavigationCallback callback;final IBinder.DeathRecipient death;
        final OperationSpan span;boolean submitted,failed,updateConfirmed;
        long firstConfirmedSequence=-1;
        Boolean lanesVisible;
        boolean reportedRestorePending;
        long lastAudit,lastRejectionAudit,auditRevision=-1;String lastCode="",lastRejected="";
        NavigationApiSession.State pending;boolean running,attached,detached,gone;long revision=-1;
        Registration(int uid,String id,String identity,INavigationCallback callback,String mode,String source){
            this.uid=uid;this.id=id;this.identity=identity;this.callback=callback;
            span=new OperationSpan("导航",mode);
            OperationLog.event(span.id(),"导航",source,OperationLog.Result.STATE,0);
            death=this::lost;
        }
        synchronized void attach() throws RemoteException {
            if(detached)return;
            callback.asBinder().linkToDeath(death,0);
            attached=true;
        }
        private void lost(){synchronized(this){if(gone||detached)return;gone=true;}detach();schedule(()->emit(session.end(uid,id,identity,"CLIENT_GONE")));}
        synchronized void record(NavigationApiSession.State state){
            if(state.revision<=auditRevision)return;auditRevision=state.revision;
            if(state.accepted>=0&&!submitted){submitted=true;span.submitted();}
            if(state.phase.equals("RECOVERY_REQUIRED")||state.cause.equals("PORT_FAILED")||state.cause.equals("OWNERSHIP_CHANGED"))failed=true;
            if(state.terminal){
                String reason=endAuditLabel(state.cause);
                if(reason!=null)OperationLog.event(span.id(),"导航",reason,OperationLog.Result.STATE,0);
                if(state.code.equals("RESTORED"))OperationLog.event(span.id(),"导航",state.restoration.equals("EMPTY_LANES_CLEARED")?"测试车道已清除":"原值恢复",OperationLog.Result.SUCCEEDED,0);
                OperationLog.Result result=failed||!Arrays.asList("RESTORED","ENDED","CANCELLED").contains(state.code)?OperationLog.Result.FAILED:state.code.equals("CANCELLED")||(state.physical?state.applied<0:state.accepted<0)?OperationLog.Result.CANCELLED:OperationLog.Result.SUCCEEDED;
                span.finish(result);return;
            }
            if (state.confirmed && state.applied >= 0) {
                if (firstConfirmedSequence < 0) firstConfirmedSequence = state.applied;
                else if (!updateConfirmed && state.applied > firstConfirmedSequence) {
                    updateConfirmed = true;
                    OperationLog.event(span.id(), "导航", "导航更新字段已确认", OperationLog.Result.STATE, 0);
                }
            }
            if (state.confirmedLaneCount >= 0) {
                boolean visible = state.confirmedLaneCount > 0;
                if (!Objects.equals(lanesVisible, visible)) {
                    lanesVisible = visible;
                    OperationLog.event(span.id(), "导航", visible ? "车道显示字段已确认" : "车道隐藏字段已确认",
                            OperationLog.Result.STATE, 0);
                }
            }
            if (state.phase.equals("RECOVERY_REQUIRED")) {
                if (!reportedRestorePending) {
                    reportedRestorePending = true;
                    OperationLog.event(span.id(), "导航", "导航恢复待确认", OperationLog.Result.UNKNOWN, 0);
                }
                return;
            }
            long now=SystemClock.elapsedRealtime();if(!state.code.equals(lastCode)||now-lastAudit>=5000){lastCode=state.code;lastAudit=now;OperationLog.event(span.id(),"导航",state.confirmed?"导航字段已确认":"导航连接状态",OperationLog.Result.STATE,0);}
        }
        synchronized void rejected(String code){
            long now=SystemClock.elapsedRealtime();
            if(!code.equals(lastRejected)||now-lastRejectionAudit>=5000){
                lastRejected=code;lastRejectionAudit=now;
                OperationLog.event(span.id(),"导航",submissionAuditLabel(code),OperationLog.Result.FAILED,0);
            }
        }
        synchronized void enqueue(NavigationApiSession.State state){if(gone||state.revision<=revision)return;revision=state.revision;pending=state;if(!running){running=true;try{callbacks.execute(this);}catch(RejectedExecutionException busy){running=false;}}}
        public void run(){while(true){NavigationApiSession.State state;synchronized(this){state=pending;pending=null;if(state==null){running=false;return;}}
            try{callback.onState(bundle(state));}catch(Exception gone){synchronized(this){pending=null;running=false;}death.binderDied();return;}
        }}
        synchronized void detach(){if(detached)return;detached=true;if(attached)try{callback.asBinder().unlinkToDeath(death,0);}catch(java.util.NoSuchElementException alreadyGone){}}
    }
    private static String submissionAuditLabel(String code){
        switch(code){
            case "INVALID_DATA":case "INVALID_ROAD":case "INVALID_DISTANCE":case "INVALID_TURN":return "导航内容格式错误";
            case "INVALID_LANES":return "导航车道数据无效";
            case "TURN_REQUIRES_NEW_DISTANCE":return "导航转向缺少新距离";
            case "OUTPUT_MODE_MISMATCH":case "LANE_SESSION_REQUIRED":return "导航投送类型不匹配";
            case "PHYSICAL_LANES_UNAVAILABLE":case "LANE_CLEAR_UNAVAILABLE":return "导航车道接口暂不可用";
            case "ROOT_OUTPUT_UNAVAILABLE":return "导航接口暂不可用";
            case "RECOVERY_REQUIRED":return "上一轮导航仍待恢复";
            case "BUSY":return "导航接口正忙";
            case "STALE_SEQUENCE":return "导航数据顺序已过期";
            case "NO_SESSION":return "导航会话已结束";
            default:return "导航数据请求";
        }
    }
    private static String endAuditLabel(String cause){
        switch(cause){
            case "STOPPED":return "主动停止导航投送";
            case "CARPLAY_ROUTE_ENDED":return "手机结束CarPlay导航";
            case "GUIDANCE_LOST":return "失去有效导航指引";
            case "SOURCE_CLOSED":return "导航画面已关闭";
            case "SOURCE_TIMEOUT":return "导航画面取样到时";
            case "EXPIRED":return "导航投送到时停止";
            case "REVOKED":case "ROOT_ENDED":return "导航授权结束";
            case "CLIENT_GONE":case "CONNECTION_LOST":return "导航连接断开";
            case "SERVICE_STOPPED":case "CLOSED":return "导航服务停止";
            case "OWNERSHIP_CHANGED":case "OWNERSHIP_UNCONFIRMED":return "导航显示归属变化";
            case "PORT_FAILED":case "DELIVERY_UNCERTAIN":case "SEQUENCE_UNCONFIRMED":case "STATE_UNCONFIRMED":return "导航接口操作未确认";
            default:return null;
        }
    }
    private Bundle startRejected(Bundle reply,String mode,String source,boolean physical){
        String reason;
        switch(reply.getString("code","")){
            case "PHYSICAL_DISABLED":reason="实体投送开关未开启";break;
            case "NOT_ENABLED":case "SERVICE_STOPPED":reason="导航服务未启用";break;
            case "NOT_APPROVED":reason=physical?"应用未获实体投送授权":"应用未获导航接入授权";break;
            case "LANES_NOT_APPROVED":reason="应用未获车道投送授权";break;
            case "CALLBACK_REQUIRED":reason="导航应用未提供回执接口";break;
            case "BUSY":reason="已有导航投送正在运行";break;
            case "RECOVERY_REQUIRED":reason="上次投送尚未恢复";break;
            default:reason="导航开始条件未满足";break;
        }
        String key=mode+'\n'+source+'\n'+reason;
        long time=now();
        synchronized(rejectedStarts){
            Long previous=rejectedStarts.get(key);
            if(previous!=null&&time-previous<5000)return reply;
            rejectedStarts.put(key,time);
        }
        OperationSpan attempt=new OperationSpan("导航",mode);
        OperationLog.event(attempt.id(),"导航",source,OperationLog.Result.STATE,0);
        OperationLog.event(attempt.id(),"导航",reason,OperationLog.Result.FAILED,0);
        attempt.finish(OperationLog.Result.FAILED);
        return reply;
    }

    private Bundle begin(INavigationCallback callback,boolean physical,boolean finiteTest,boolean lanes,boolean selfTestBinding){
        int uid=Binder.getCallingUid();
        boolean localSelfTest=finiteTest&&selfTestBinding&&uid==android.os.Process.myUid();
        String mode=lanes?"应用车道投送":physical?"应用实体投送":"应用导航预览";
        String source=localSelfTest?"星匣导航自测":uid==android.os.Process.myUid()?"星匣内置导航接入":"第三方导航应用接入";
        if(!enabled())return startRejected(result("NOT_ENABLED"),mode,source,physical);
        if(physical&&!physicalEnabled(this)&&!localSelfTest)return startRejected(result("PHYSICAL_DISABLED"),mode,source,physical);
        if(callback==null)return startRejected(result("CALLBACK_REQUIRED"),mode,source,physical);
        String actual=identity(this,uid);
        NavigationApiSession.State state=session.begin(uid,actual,physical,finiteTest,lanes,localSelfTest);
        emit(session.lastTerminal());
        if(state.session.isEmpty())return startRejected(bundle(state),mode,source,physical);
        String recoveredAttempt=mode+'\n'+source+'\n';
        synchronized(rejectedStarts){rejectedStarts.keySet().removeIf(key->key.startsWith(recoveredAttempt));}
        Registration registration=new Registration(uid,state.session,actual,callback,mode,source);
        clients.put(state.session,registration);
        try{registration.attach();}
        catch(RemoteException gone){
            emit(session.end(uid,state.session,actual,"CLIENT_GONE"));
            return result("CLIENT_GONE");
        }
        NavigationApiSession.State ending=session.lastTerminal();
        if(state.session.equals(ending.session)){
            emit(ending);
            return bundle(ending);
        }
        emit(state);
        Bundle reply=bundle(state);
        return reply;
    }
    final INavigation.Stub binder=new Endpoint(false);
    private final INavigation.Stub selfTestBinder=new Endpoint(true);

    private final class Endpoint extends INavigation.Stub {
        private final boolean selfTestBinding;

        Endpoint(boolean selfTestBinding){this.selfTestBinding=selfTestBinding;}
        public Bundle getCapabilities(){Bundle b=result("OK");b.putInt("apiVersion",4);b.putString("backend","root-owned-experimental");b.putInt("leaseSeconds",15);b.putInt("maximumTestSeconds",15);b.putInt("laneIndexBase",0);b.putInt("maximumLaneCount",16);b.putInt("maximumPhysicalLaneCount",8);b.putBoolean("physicalLaneApiImplemented",true);b.putBoolean("experimentalLaneClearImplemented",true);b.putBoolean("laneApiVehicleVerified",false);b.putStringArray("experimentalLaneFields",new String[]{"laneCount","laneActions","recommendedLaneActions"});
            b.putStringArray("acceptedFields",new String[]{"road","distanceMetres","turn","sequence","laneCount","recommendedLanes"});b.putStringArray("physicalFields",new String[]{});b.putStringArray("experimentalPhysicalFields",new String[]{"road","distanceMetres","turn"});b.putStringArray("translationTurns",new String[]{"left","right","uturn","straight","arrive"});
            b.putStringArray("verifiedClusterFields", new String[0]);
            b.putStringArray("verifiedHudFields", new String[0]);
            b.putBoolean("clientStopReasonImplemented",true);
            boolean enabled = physicalEnabled(NavigationService.this);
            b.putBoolean("physicalApiImplemented",true);b.putBoolean("physicalOutputEnabled",enabled);b.putBoolean("physicalApiVehicleVerified",false);b.putBoolean("independentOutput",true);b.putBoolean("physicalLanes",false);b.putBoolean("parkedOnly",true);b.putString("physicalBackendStatus",enabled?"VEHICLE_VALIDATION_PENDING":"DISABLED_BY_USER");
            describeCallerOutputAccess(b);
            return b;
        }
        public Bundle requestAccess(String pkg){return request(pkg,false);}
        public Bundle requestPhysicalAccess(String pkg){return request(pkg,true);}
        public Bundle begin(INavigationCallback callback){return NavigationService.this.begin(callback,false,false,false,false);}
        public Bundle beginPhysical(INavigationCallback callback){return NavigationService.this.begin(callback,true,false,false,false);}
        public Bundle beginPhysicalTest(INavigationCallback callback){return NavigationService.this.begin(callback,true,true,false,selfTestBinding);}
        public Bundle requestLaneAccess(String pkg){return request(pkg,true,true);}
        public Bundle beginLaneSession(INavigationCallback callback){return NavigationService.this.begin(callback,true,false,true,false);}
        public Bundle beginLaneTest(INavigationCallback callback){return NavigationService.this.begin(callback,true,true,true,selfTestBinding);}
        public Bundle submit(String id,Bundle data){
            int uid=Binder.getCallingUid();if(!enabled())return result("NOT_ENABLED");if(data==null)return result("INVALID_DATA");if(id==null||id.length()!=36)return result("NO_SESSION");
            String actual=identity(NavigationService.this,uid);try{NavigationApiSession.State state=session.submit(uid,id,actual,data.getLong("sequence",-1),data.getString("road",""),data.getInt("distanceMetres",-1),data.getString("turn","none"),data.getInt("laneCount",0),data.getIntArray("recommendedLanes"),data.getString("output",null),data.getIntArray("laneActions"),data.getIntArray("recommendedLaneActions"),data.getBoolean("clearLanes",false));if(state.session.isEmpty()){Registration r=clients.get(id);if(r!=null&&r.uid==uid&&r.identity.equals(actual))r.rejected(state.code);}emit(state);return bundle(state);}catch(RuntimeException invalid){Registration r=clients.get(id);if(r!=null&&r.uid==uid&&r.identity.equals(actual))r.rejected("INVALID_DATA");return result("INVALID_DATA");}
        }
        public Bundle end(String id){return finish(id,"STOPPED");}
        public Bundle endWithReason(String id,String reason){
            if ("CARPLAY_ROUTE_ENDED".equals(reason) && Binder.getCallingUid()==android.os.Process.myUid())
                return finish(id,reason);
            if ("GUIDANCE_LOST".equals(reason) || "SOURCE_CLOSED".equals(reason) || "SOURCE_TIMEOUT".equals(reason)) {
                return finish(id,reason);
            }
            return end(id);
        }
        private Bundle finish(String id,String reason){int uid=Binder.getCallingUid();NavigationApiSession.State state=session.end(uid,id,identity(NavigationService.this,uid),reason);emit(state);return bundle(state);}
        public Bundle getState(String id){int uid=Binder.getCallingUid();NavigationApiSession.State state=session.read(uid,id,identity(NavigationService.this,uid));emit(state);return bundle(state);}
    }
}
