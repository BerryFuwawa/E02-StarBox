package com.e02.starbox.example;
import android.content.*;import android.os.*;import com.e02.starbox.api.*;import java.util.concurrent.atomic.*;

/** Copy with aidl/ into a map/bridge. Invoke methods off the UI thread; callbacks must return promptly. */
public final class NavigationClient implements ServiceConnection,AutoCloseable {
 public interface Listener{void result(Bundle result);}
 private static final class State {
  final String id;final long revision;final boolean physical,lanes;final Bundle terminal;
  final Listener receipts;
  State(String id,long revision,boolean physical){this(id,revision,physical,false,null);}
  State(String id,long revision,boolean physical,boolean lanes,Listener receipts){
   this.id=id;this.revision=revision;this.physical=physical;this.lanes=lanes;this.receipts=receipts;terminal=null;
  }
  State(Bundle result){id="";revision=result.getLong("revision",-1);physical=false;lanes=false;receipts=null;terminal=new Bundle(result);}
 }
 public enum EndReason { STOPPED, GUIDANCE_LOST, SOURCE_CLOSED, SOURCE_TIMEOUT, CARPLAY_ROUTE_ENDED }
 private static final class LaneSubmission {
  final String session,road,turn;
  final int metres;
  LaneSubmission(String session,String road,int metres,String turn){
   this.session=session;this.road=road;this.metres=metres;this.turn=turn;
  }
 }
 private final Context context;private final Listener listener;private volatile INavigation api;private volatile int version;private volatile boolean closed;private boolean laneClear,clientStopReason;private ServiceConnection binding;private long sequence,connectionGeneration;
 private final AtomicReference<State> state=new AtomicReference<>(new State("",-1,false));
 private LaneSubmission lastLaneSubmission;
 public NavigationClient(Context context,Listener listener){this.context=context.getApplicationContext();this.listener=listener;}
 public synchronized boolean connect(){
  if(binding!=null)return true;
  closed=false;
  Intent intent=new Intent("com.e02.starbox.preview.NAVIGATION");
  intent.setComponent(new ComponentName("com.e02.rootconsole","com.e02.starbox.preview.NavigationService"));
  ServiceConnection attempt=new ServiceConnection(){
   public void onServiceConnected(ComponentName name,IBinder binder){
    synchronized(NavigationClient.this){if(binding==this)NavigationClient.this.onServiceConnected(name,binder);}
   }
   public void onServiceDisconnected(ComponentName name){
    synchronized(NavigationClient.this){if(binding==this)NavigationClient.this.onServiceDisconnected(name);}
   }
   public void onBindingDied(ComponentName name){releaseBinding(this,name,true);}
   public void onNullBinding(ComponentName name){releaseBinding(this,name,false);}
  };
  boolean success=context.bindService(intent,attempt,Context.BIND_AUTO_CREATE);
  if(success)binding=attempt;
  return success;
 }
 private synchronized void releaseBinding(ServiceConnection attempt,ComponentName name,boolean reconnect){
  if(binding!=attempt)return;
  binding=null;
  context.unbindService(attempt);
  onServiceDisconnected(name);
  if(reconnect&&!closed&&binding==null)connect();
 }
 public synchronized void onServiceConnected(ComponentName name,IBinder binder){
  if(closed)return;
  INavigation target=INavigation.Stub.asInterface(binder);
  api=target;version=0;laneClear=false;clientStopReason=false;
  long generation=++connectionGeneration;
  Thread thread=new Thread(()->handshake(target,generation),"starbox-example-connect");
  thread.setDaemon(true);thread.start();
 }
 private void handshake(INavigation target,long generation){
  try{
   Bundle caps=target.getCapabilities();
   synchronized(this){
    if(generation!=connectionGeneration)return;
    version=caps.getInt("apiVersion",1);laneClear=caps.getBoolean("experimentalLaneClearImplemented",false);
    clientStopReason=caps.getBoolean("clientStopReasonImplemented",false);
    listener.result(caps);
    if(generation!=connectionGeneration)return;
   }
   Bundle access=target.requestAccess(context.getPackageName());
   synchronized(this){if(generation==connectionGeneration)listener.result(access);}
  }catch(Exception failure){
   synchronized(this){
    if(generation!=connectionGeneration)return;
    if(binding!=null)releaseBinding(binding,null,false);
    else onServiceDisconnected(null);
   }
  }
 }
 public synchronized void onServiceDisconnected(ComponentName name){
  connectionGeneration++;api=null;version=0;laneClear=false;clientStopReason=false;state.set(new State("",-1,false));
  if(!closed)listener.result(error("DISCONNECTED"));
 }
 private void accept(Bundle result){if(closed)return;String id=result.getString("sessionId","");if(id.isEmpty()){if(version<3)listener.result(result);return;}
  while(true){
   State before=state.get();long revision=result.getLong("revision",-1);
   if(!before.id.equals(id)||revision<before.revision)return;
   State after=result.getBoolean("terminal",false)?new State(result)
        :new State(id,revision,before.physical,before.lanes,before.receipts);
   if(state.compareAndSet(before,after)){
    if(before.receipts!=null)before.receipts.result(new Bundle(result));
    listener.result(new Bundle(result));return;
   }
  }
 }
 private final class SessionCallback extends INavigationCallback.Stub {
  private boolean awaitingStart=true;
  private Bundle earlyTerminal;

  @Override public void onState(Bundle result){
   synchronized(this){
    if(awaitingStart){
     if(result.getBoolean("terminal",false))earlyTerminal=new Bundle(result);
     return;
    }
   }
   accept(result);
  }

  synchronized Bundle startReturned(Bundle result,boolean physical,boolean lanes,Listener receipts){
   String id=result.getString("sessionId","");
   if(!id.isEmpty())state.set(new State(id,result.getLong("revision",-1),physical,lanes,receipts));
   awaitingStart=false;
   Bundle terminal=earlyTerminal;
   earlyTerminal=null;
   return terminal;
  }
 }
 public synchronized Bundle requestPhysicalAccess()throws RemoteException{return api==null?error("DISCONNECTED"):version==0?error("CONNECTING"):version<3?error("UPDATE_STARBOX"):api.requestPhysicalAccess(context.getPackageName());}
 public synchronized Bundle requestLaneAccess()throws RemoteException{return api==null?error("DISCONNECTED"):version==0?error("CONNECTING"):version<4?error("UPDATE_STARBOX"):api.requestLaneAccess(context.getPackageName());}
 String readOutputAccess(boolean lanes)throws RemoteException{
  INavigation target=api;
  if(target==null)return "DISCONNECTED";
  int currentVersion=version;
  if(currentVersion==0)return "CONNECTING";
  if(currentVersion<(lanes?4:3))return "UPDATE_STARBOX";
  // Older hosts omit the optional fields. They still enforce authorization at begin.
  return target.getCapabilities().getString(lanes?"callerLaneAccess":"callerPhysicalAccess");
 }
 public synchronized Bundle beginAfterUserApproval()throws RemoteException{return begin(false,false);}
 /** finiteTest=true is for parked manual testing; false is the explicitly approved continuous map session. */
 public synchronized Bundle beginPhysicalAfterUserApproval(boolean finiteTest)throws RemoteException{return begin(true,finiteTest);}
 public synchronized Bundle beginLaneAfterUserApproval(boolean finiteTest)throws RemoteException{return begin(true,finiteTest,true,null);}
 /** Local observer for a parked test or a continuous guidance session. */
 synchronized Bundle beginObservedPhysicalSession(boolean lanes,boolean finiteTest,Listener receipts)throws RemoteException{
  return begin(true,finiteTest,lanes,receipts);
 }
 public boolean hasLaneSession(){return state.get().lanes;}
 String currentSessionId(){return state.get().id;}
 Bundle endIfCurrent(String sessionId)throws RemoteException{
  return endIfCurrent(sessionId,EndReason.STOPPED);
 }
 synchronized Bundle endIfCurrent(String sessionId,EndReason reason)throws RemoteException{
  if(sessionId.isEmpty()||!sessionId.equals(state.get().id))return error("NO_SESSION");
  return end(reason);
 }
 private Bundle begin(boolean physical,boolean finite)throws RemoteException{
  return begin(physical,finite,false,null);
 }
 private Bundle begin(boolean physical,boolean finite,boolean lanes,Listener receipts)throws RemoteException{
  if(api==null)return error("DISCONNECTED");if(version==0)return error("CONNECTING");if(!state.get().id.isEmpty())return error("BUSY");if(physical&&version<3)return error("UPDATE_STARBOX");
  if(lanes&&version<4)return error("UPDATE_STARBOX");
  SessionCallback callback=new SessionCallback();
  Bundle result;
  if(lanes)result=finite?api.beginLaneTest(callback):api.beginLaneSession(callback);
  else if(physical)result=finite?api.beginPhysicalTest(callback):api.beginPhysical(callback);
  else result=api.begin(callback);

  Bundle earlyTerminal=callback.startReturned(result,physical,lanes,receipts);
  String id=result.getString("sessionId","");
  if(id.isEmpty())return result;

  sequence=0;
  lastLaneSubmission=null;
  if(earlyTerminal!=null)accept(earlyTerminal);
  if(result.getBoolean("terminal",false))accept(result);
  Bundle terminal=state.get().terminal;
  return terminal!=null&&id.equals(terminal.getString("sessionId"))?new Bundle(terminal):result;
 }
 /** Fit an SDK road label to the vehicle display without changing the underlying guidance. */
 static String mapRoadLabel(String road, String source) {
  String name = road == null ? "" : road.trim();
  if (name.isEmpty()) return source;
  for (int i = 0; i < name.length(); i++) {
   char character = name.charAt(i);
   if (Character.isSurrogate(character) || Character.isISOControl(character)
       || Character.getType(character) == Character.FORMAT) return source;
  }
  int limit = 16;
  return name.length() <= limit ? name : name.substring(0, limit - 1) + "…";
 }

 public synchronized Bundle update(String road,int metres,String turn)throws RemoteException{
  return update(road,metres,turn,null,null);
 }
 public synchronized Bundle updateWithLanes(String road,int metres,String turn,int[] background,int[] recommended)throws RemoteException{return update(road,metres,turn,background,recommended);}
 /** Keep the current turn and submit an explicit empty lane row to the same authorized session. */
 public synchronized Bundle updateWithoutLanes(String road,int metres,String turn)throws RemoteException{
  if(!state.get().lanes)return error("LANE_SESSION_REQUIRED");
  if(!laneClear)return error("LANE_CLEAR_UNAVAILABLE");
  return update(road,metres,turn,null,null,true);
 }
 /** Clear the submitted row without needing a second copy of the same turn from the map SDK. */
 synchronized Bundle withdrawSubmittedLanes(String sessionId)throws RemoteException{
  LaneSubmission row=lastLaneSubmission;
  if(row==null||!row.session.equals(sessionId)||!sessionId.equals(state.get().id))return null;
  Bundle result=updateWithoutLanes(row.road,row.metres,row.turn);
  return "LANE_CLEAR_UNAVAILABLE".equals(result.getString("code"))?endIfCurrent(sessionId):result;
 }
 public synchronized Bundle updateFromForm(String road,int metres,String turn,int[] background,int[] recommended)throws RemoteException{
  if(state.get().lanes)return updateWithLanes(road,metres,turn,background,recommended);
  return update(road,metres,turn);
 }
 private Bundle update(String road,int metres,String turn,int[] background,int[] recommended)throws RemoteException{
  return update(road,metres,turn,background,recommended,false);
 }
 private Bundle update(String road,int metres,String turn,int[] background,int[] recommended,boolean clearLanes)throws RemoteException{
  State current=state.get();if(api==null||current.id.isEmpty())return error("NO_SESSION");
  if(current.lanes&&!clearLanes){if(background==null||recommended==null||background.length<1||background.length>8||background.length!=recommended.length)return error("INVALID_LANES");}
  else if(background!=null||recommended!=null)return error("LANE_SESSION_REQUIRED");
  Bundle fields=new Bundle();fields.putLong("sequence",++sequence);fields.putString("road",road);fields.putInt("distanceMetres",metres);fields.putString("turn",turn);fields.putString("output",current.physical?"physical":"preview");
  if(clearLanes)fields.putBoolean("clearLanes",true);
  else if(current.lanes){fields.putInt("laneCount",background.length);fields.putIntArray("laneActions",background.clone());fields.putIntArray("recommendedLaneActions",recommended.clone());}
  Bundle result=resolveStateReply(current.id,api.submit(current.id,fields));
  String code=result.getString("code");
  if(current.lanes&&("QUEUED".equals(code)||"DISPLAY_CONFIRMED".equals(code))){
   lastLaneSubmission=clearLanes?null:new LaneSubmission(current.id,road,metres,turn);
  }
  return result;
 }
 private Bundle resolveStateReply(String requestedId,Bundle reply){
  accept(reply);
  State latest=state.get();
  if(latest.terminal==null||!requestedId.equals(latest.terminal.getString("sessionId")))return reply;
  String replyId=reply.getString("sessionId","");
  boolean older=requestedId.equals(replyId)&&reply.getLong("revision",-1)<latest.revision;
  boolean forgotten=replyId.isEmpty()&&"NO_SESSION".equals(reply.getString("code"));
  return older||forgotten?new Bundle(latest.terminal):reply;
 }
 public synchronized Bundle check()throws RemoteException{State current=state.get();if(api==null)return error("DISCONNECTED");if(current.id.isEmpty())return current.terminal==null?error("NO_SESSION"):new Bundle(current.terminal);if(version<3)return error("UPDATE_STARBOX");return resolveStateReply(current.id,api.getState(current.id));}
 public Bundle end()throws RemoteException{return end(EndReason.STOPPED);}
 public synchronized Bundle end(EndReason reason)throws RemoteException{
  State current=state.get();
  if(api==null)return error("DISCONNECTED");
  if(current.id.isEmpty())return current.terminal==null?error("NO_SESSION"):new Bundle(current.terminal);
  Bundle result=sendEnd(api,current.id,clientStopReason,reason);
  if(version>=3)return resolveStateReply(current.id,result);
  state.compareAndSet(current,new State("",-1,false));return result;
 }
 public static Bundle error(String code){Bundle result=new Bundle();result.putString("code",code);return result;}
 private static Bundle sendEnd(INavigation target,String id,boolean supported,EndReason reason)throws RemoteException{
  return supported&&reason!=null&&reason!=EndReason.STOPPED?target.endWithReason(id,reason.name()):target.end(id);
 }
 public void close(){close(EndReason.STOPPED);}
 public void close(EndReason reason){final INavigation target;final State current;final ServiceConnection previous;final boolean supported;synchronized(this){if(closed)return;closed=true;connectionGeneration++;target=api;api=null;version=0;supported=clientStopReason;clientStopReason=false;current=state.getAndSet(new State("",-1,false));previous=binding;binding=null;}
  Thread cleanup=new Thread(()->{try{if(target!=null&&!current.id.isEmpty())sendEnd(target,current.id,supported,reason);}catch(Exception ignored){}finally{if(previous!=null)try{context.unbindService(previous);}catch(Exception ignored){}}},"starbox-example-close");cleanup.setDaemon(true);cleanup.start();
 }
}
