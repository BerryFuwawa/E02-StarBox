package com.e02.starbox.preview;
import com.e02.rootconsole.*;import android.app.*;import android.content.*;import android.net.*;import android.net.wifi.*;import android.os.*;import org.json.*;import java.io.*;import java.util.*;import java.util.concurrent.*;
/** Process-owned receiver, separate from the activity/WebView and from microphone processing. */
public final class MediaRuntime {
 private static MediaRuntime instance;
 public static synchronized MediaRuntime get(Context c){if(instance==null)instance=new MediaRuntime(c.getApplicationContext());return instance;}
 final Context context;public final ReceiverPlayer player;public final AudioLoop audio;
 private final Handler ui=new Handler(Looper.getMainLooper());private final ScheduledThreadPoolExecutor work=new ScheduledThreadPoolExecutor(1);
 private final List<Runnable> listeners=new CopyOnWriteArrayList<>();private volatile CastServer cast;private WifiManager.MulticastLock multicast;
 private OperationSpan startTrace;private volatile boolean wanted;private final java.util.concurrent.atomic.AtomicLong networkLossVersion=new java.util.concurrent.atomic.AtomicLong();private long joinedNetworkVersion;private volatile String preferred="";private String name="E02星匣 · 视频投送",address="";private int attempts;private final Set<Activity> visibleActivities=Collections.newSetFromMap(new IdentityHashMap<Activity,Boolean>());private long generation,lastOpened;private ScheduledFuture<?> networkTask;private volatile String event="尚未启动接收";private final Map<Network,String> networkInterfaces=new ConcurrentHashMap<>();
 private final Runnable backgroundAudio=this::stopBackgroundAudio;
 private void stopBackgroundAudio(){if(visibleActivities.isEmpty()&&audio.running()){audio.close();event="已切到其他应用，喊麦停止";changed();}}
 private MediaRuntime(Context c){context=c;player=new ReceiverPlayer(c);audio=new AudioLoop(c);work.setRemoveOnCancelPolicy(true);
  ConnectivityManager cm=(ConnectivityManager)c.getSystemService(Context.CONNECTIVITY_SERVICE);
  try{cm.registerNetworkCallback(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build(),new ConnectivityManager.NetworkCallback(){public void onAvailable(Network n){LinkProperties p=cm.getLinkProperties(n);if(p!=null&&p.getInterfaceName()!=null)networkInterfaces.put(n,p.getInterfaceName());networkChanged();}public void onLost(Network n){String lost=networkInterfaces.remove(n);if(ReceiverNetworkGate.selectedLost(lost,preferred))networkLossVersion.incrementAndGet();networkChanged();}public void onLinkPropertiesChanged(Network n,LinkProperties p){if(p.getInterfaceName()!=null)networkInterfaces.put(n,p.getInterfaceName());networkChanged();}});}catch(RuntimeException ignored){event="网络变化监听不可用，可手动重新接收";}
  work.scheduleWithFixedDelay(()->{if(wanted){if(cast==null||!cast.healthy())recover(false);else if(SystemClock.elapsedRealtime()-lastOpened>30000)attempts=0;}},15,15,TimeUnit.SECONDS);
  if(c instanceof Application)((Application)c).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks(){
   public void onActivityStarted(Activity a){visibleActivities.add(a);ui.removeCallbacks(backgroundAudio);}public void onActivityStopped(Activity a){visibleActivities.remove(a);ui.removeCallbacks(backgroundAudio);ui.postDelayed(backgroundAudio,600);}
   public void onActivityCreated(Activity a,Bundle b){}public void onActivityResumed(Activity a){}public void onActivityPaused(Activity a){}public void onActivitySaveInstanceState(Activity a,Bundle b){}public void onActivityDestroyed(Activity a){}
  });
 }
 private SharedPreferences prefs(){return context.getSharedPreferences("media-receiver",0);}
 static String boot(){try(BufferedReader r=new BufferedReader(new FileReader("/proc/sys/kernel/random/boot_id"))){String s=r.readLine();return s!=null&&s.matches("[a-f0-9-]{36}")?s:"unknown";}catch(IOException e){return "unknown";}}
 static boolean accepted(Context c){return !"com.e02.rootconsole".equals(c.getPackageName())||c.getSharedPreferences("risk_notice",0).getInt("acceptedVersion",0)>=1;}
 public void addListener(Runnable r){listeners.add(r);}public void removeListener(Runnable r){listeners.remove(r);}
 private void changed(){ui.post(()->{for(Runnable r:listeners)r.run();MediaService.refresh(context);});}
 private void log(String s){event=s;try{Class.forName("com.e02.rootconsole.FeatureEventLog").getMethod("record",Context.class,String.class).invoke(null,context,s);}catch(Exception ignored){}changed();}
 public boolean castRunning(){CastServer c=cast;return c!=null&&c.healthy();}public boolean castWanted(){return wanted;}
 public boolean autoStart(){return prefs().getBoolean("autoStart",true);}
 public void autoStart(boolean enable)throws IOException{if(!prefs().edit().putBoolean("autoStart",enable).commit())throw new IOException("设置未保存，请重试");changed();}
 public void startCast(String ip,String label)throws Exception{
  OperationLog.initialize(context.getFilesDir(),context.getPackageManager().getPackageInfo(context.getPackageName(),0).versionName);OperationSpan span=OperationSpan.follow("视频投送","启动接收");try{startCastActual(ip,label,span);}catch(Exception error){span.finish(OperationLog.Result.FAILED);throw error;}
 }
 private void startCastActual(String ip,String label,OperationSpan span)throws Exception{
  if(!accepted(context))throw new IllegalStateException("请先阅读并同意使用须知");if(label.length()<1||label.length()>32)throw new IllegalArgumentException("设备名称需为1～32字");
  JSONArray ns=DeviceRead.network();String iface="";for(int i=0;i<ns.length();i++){JSONObject n=ns.getJSONObject(i);if(ip.equals(n.optString("address"))&&n.optBoolean("suggested"))iface=n.getString("name");}if(iface.isEmpty())throw new IllegalArgumentException("请选择可用的Wi-Fi或热点地址");
  synchronized(this){if(startTrace!=null)startTrace.finish(OperationLog.Result.CANCELLED);startTrace=span;generation++;preferred=iface;name=label;wanted=true;attempts=0;}
  if(!prefs().edit().putBoolean("requested",true).putString("interface",preferred).putString("name",name).remove("stoppedBoot").remove("exitedBoot").commit()){wanted=false;throw new IOException("接收设置未保存");}
  MediaService.ensure(context);work.execute(()->recover(true));
 }
 public void restore(boolean bootEvent){String b=boot();if(!MediaStartupPolicy.restore(accepted(context),prefs().getBoolean("requested",false),bootEvent,autoStart(),b.equals(prefs().getString("stoppedBoot","")),b.equals(prefs().getString("exitedBoot",""))))return;
  synchronized(this){if(wanted)return;wanted=true;generation++;attempts=0;preferred=prefs().getString("interface","");name=prefs().getString("name","E02星匣 · 视频投送");}
  prefs().edit().putBoolean("requested",true).apply();work.execute(()->recover(true));
 }
 private synchronized void networkChanged(){attempts=0;if(networkTask!=null)networkTask.cancel(false);networkTask=work.schedule(()->{if(wanted)recover(true);},1500,TimeUnit.MILLISECONDS);}
 private void recover(boolean networkEvent){final long ticket; synchronized(this){if(!wanted||!accepted(context))return;ticket=generation;}
  try{JSONArray ns=DeviceRead.network();String ip="",fallback="",fallbackIf="";for(int i=0;i<ns.length();i++){JSONObject n=ns.getJSONObject(i);if(!n.optBoolean("suggested"))continue;if(fallback.isEmpty()){fallback=n.getString("address");fallbackIf=n.getString("name");}if(preferred.equals(n.optString("name")))ip=n.getString("address");}if(ip.isEmpty()){ip=fallback;preferred=fallbackIf;}
   if(ip.isEmpty()){if(cast!=null)closeReceiver();if(startTrace!=null){startTrace.finish(OperationLog.Result.UNKNOWN);startTrace=null;}log("没有可用局域网，等待网络恢复");return;}
   long networkVersion=networkLossVersion.get();boolean rejoin=networkVersion!=joinedNetworkVersion;if(!ReceiverNetworkGate.rebind(cast!=null&&cast.healthy(),address,ip,rejoin)){if(startTrace!=null){startTrace.finish(OperationLog.Result.SUCCEEDED);startTrace=null;}return;}
   if(!networkEvent&&attempts>=4)return;attempts++;
   synchronized(this){if(!wanted||generation!=ticket)return;closeReceiver();open(ip);if(!wanted||generation!=ticket){closeReceiver();return;}address=ip;joinedNetworkVersion=networkVersion;lastOpened=SystemClock.elapsedRealtime();if(startTrace!=null){startTrace.finish(cast.healthy()?OperationLog.Result.SUCCEEDED:OperationLog.Result.FAILED);startTrace=null;}}
   log("投送网络已恢复，请在手机重新选择设备");
  }catch(Exception failure){log("接收恢复未完成，正在等待重试");if(attempts>=4&&startTrace!=null){startTrace.finish(OperationLog.Result.FAILED);startTrace=null;}if(attempts<4){int delay=Math.min(30,3*attempts);work.schedule(()->{synchronized(MediaRuntime.this){if(!wanted||generation!=ticket)return;}recover(false);},delay,TimeUnit.SECONDS);}}
 }
 private void open(String ip)throws Exception{File dir=new File(context.getCacheDir(),"upnp");dir.mkdirs();for(String file:new String[]{"av.xml","cm.xml","rc.xml"})try(InputStream in=context.getAssets().open(file);OutputStream out=new FileOutputStream(new File(dir,file))){byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1)out.write(b,0,n);}
  WifiManager w=(WifiManager)context.getSystemService(Context.WIFI_SERVICE);if(w!=null){multicast=w.createMulticastLock("starbox-video-discovery");multicast.setReferenceCounted(false);multicast.acquire();}
  String uuid=prefs().getString("uuid","");if(uuid.isEmpty()){uuid=UUID.randomUUID().toString();if(!prefs().edit().putString("uuid",uuid).commit())throw new IOException("设备标识未保存");}
  cast=new CastServer(player,this::log,uuid,name,dir);try{cast.start(ip,true);}catch(Exception e){closeReceiver();throw e;}
 }
 private void closeReceiver(){if(cast!=null){cast.close();cast=null;}if(multicast!=null){try{if(multicast.isHeld())multicast.release();}catch(RuntimeException ignored){}multicast=null;}}
 public boolean stopCast(){OperationSpan span=OperationSpan.follow("视频投送","停止接收");final long ticket;synchronized(this){wanted=false;ticket=++generation;if(startTrace!=null){startTrace.finish(OperationLog.Result.CANCELLED);startTrace=null;}}boolean saved=prefs().edit().putBoolean("requested",false).putString("stoppedBoot",boot()).commit();work.execute(()->{try{synchronized(this){if(wanted||generation!=ticket){span.finish(OperationLog.Result.CANCELLED);return;}closeReceiver();}span.finish(saved?OperationLog.Result.SUCCEEDED:OperationLog.Result.FAILED);ui.post(()->{if(!wanted)player.release();});log(saved?"视频接收已停止":"接收已停止，但停止状态未保存");}catch(RuntimeException error){span.finish(OperationLog.Result.FAILED);}});return saved;}
 public void startAudio(){if(!accepted(context))throw new IllegalStateException("请先阅读并同意使用须知");audio.start();try{MediaService.ensure(context);}catch(RuntimeException e){audio.close();throw e;}changed();}
 public void stopAudio(){audio.close();changed();}
 public void stopForExit(){prefs().edit().putString("exitedBoot",boot()).putBoolean("requested",false).commit();stopAudio();stopCast();}
 public JSONObject state(){JSONObject j=new JSONObject();CastServer c=cast;try{j.put("event",event).put("castRunning",castRunning()).put("castWaiting",wanted&&!castRunning()).put("castAutoStart",autoStart()).put("castAddress",c==null?"":c.localAddress()).put("port",c==null?0:c.port).put("searches",c==null?0:c.searches).put("controls",c==null?0:c.controls).put("descriptionRequests",c==null?0:c.descriptionRequests).put("mediaRequests",c==null?0:c.mediaRequests).put("subscriptions",c==null?0:c.subscriptionCount()).put("discoveryError",c==null?"":c.error);}catch(JSONException ignored){}return j;}
}
