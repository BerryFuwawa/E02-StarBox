// SPDX-License-Identifier: GPL-3.0-only
package com.e02.starbox.preview;
import android.content.*;import android.media.*;import android.net.*;import android.net.nsd.*;import android.net.wifi.*;import android.os.*;import android.view.Surface;
import com.e02.rootconsole.*;import io.github.jqssun.airplay.bridge.NativeBridge;
import java.net.*;import java.util.*;import java.util.concurrent.*;import java.util.concurrent.atomic.*;
/** User-controlled AirPlay receiver. No root, system settings, microphone or CPU wake lock. */
public final class AirPlayRuntime {
 private static final long VIDEO_RECOVERY_WINDOW_NANOS=TimeUnit.MINUTES.toNanos(1),VIDEO_RECOVERY_DELAY_MS=1000;private static final int MAX_VIDEO_RECOVERIES=2;
 private static final String CLEANUP_FAILURE="镜像未能正常关闭，请完全退出星匣后重试";
 private static AirPlayRuntime instance;
 public static synchronized AirPlayRuntime get(Context c){if(instance==null)instance=new AirPlayRuntime(c.getApplicationContext());return instance;}
 private final Context context;private final Handler ui=new Handler(Looper.getMainLooper());private final ScheduledThreadPoolExecutor work=new ScheduledThreadPoolExecutor(1);private final AtomicLong generation=new AtomicLong();private final AtomicBoolean faultPending=new AtomicBoolean();private final MediaAudioFocus focus;private final AirPlayVideo video;private final NsdManager nsd;private final List<NsdManager.RegistrationListener> registrations=new ArrayList<>();private WifiManager.MulticastLock multicast;private ScheduledFuture<?> networkTask;private NativeBridge bridge;private long handle;private int registered,connections;private String network="";private volatile boolean wanted,ready,connected;private volatile String status="镜像接收未开启",pin="";private volatile int videoWidth=1280,videoHeight=720;private volatile float clientDb=-12;private volatile Runnable changed;private boolean activityRequested,minimized;
 void minimized(boolean value){minimized=value;if(value)video.background();}
 private final java.util.function.Supplier<String> lanSource;
 private String serverPin="";
 private MirrorDisplaySettings activeDisplay;private boolean activeRequirePin=true;
 private int videoRecoveries;private long firstVideoFailureNanos;private boolean reconnectNotice,nativeCleanupFailed;
 private final Map<Network,String> networkInterfaces=new ConcurrentHashMap<>();private final AtomicLong networkLossVersion=new AtomicLong();private long joinedNetworkVersion;private volatile String selectedInterface="";
 private AirPlayRuntime(Context c){this(c,AirPlayRuntime::lan);}
 AirPlayRuntime(Context c,java.util.function.Supplier<String> lanSource){context=c;this.lanSource=Objects.requireNonNull(lanSource);focus=MediaAudioFocus.get(c);nsd=(NsdManager)c.getSystemService(Context.NSD_SERVICE);video=new AirPlayVideo((ticket,reason)->decoderFailed(ticket,reason));work.setRemoveOnCancelPolicy(true);
  try{ConnectivityManager cm=(ConnectivityManager)c.getSystemService(Context.CONNECTIVITY_SERVICE);cm.registerNetworkCallback(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build(),new ConnectivityManager.NetworkCallback(){public void onAvailable(Network n){LinkProperties p=cm.getLinkProperties(n);if(p!=null&&p.getInterfaceName()!=null)networkInterfaces.put(n,p.getInterfaceName());networkChanged();}public void onLost(Network n){String lost=networkInterfaces.remove(n);if(lost!=null&&!lost.isEmpty()&&lost.equals(selectedInterface))networkLossVersion.incrementAndGet();networkChanged();}public void onLinkPropertiesChanged(Network n,LinkProperties p){if(p.getInterfaceName()!=null)networkInterfaces.put(n,p.getInterfaceName());networkChanged();}});}catch(RuntimeException unavailable){note("镜像网络监听不可用");}
 }
 private OperationSpan startTrace;
 private SharedPreferences prefs(){return context.getSharedPreferences("airplay-receiver",0);}
 public String status(){return status;}public String pin(){return pin;}public boolean wanted(){return wanted;}public boolean ready(){return ready;}public boolean connected(){return connected;}public int width(){return videoWidth;}public int height(){return videoHeight;}
 public void listener(Runnable r){changed=r;activityRequested=r!=null;}
 public void removeListener(Runnable r){if(changed==r){changed=null;activityRequested=false;}}
 public MirrorDisplaySettings displaySettings(){return MirrorDisplaySettings.read(prefs().getString("resolution","720p"),prefs().getString("fps","30"));}
 public boolean requiresPin(){return prefs().getBoolean("requirePin",true);}
 public void setPinRequired(boolean required){
  if(requiresPin()==required)return;
  if(!prefs().edit().putBoolean("requirePin",required).commit())throw new IllegalStateException("镜像设置保存失败");
  note(required?"已开启Apple镜像连接码":"已关闭Apple镜像连接码");
  work.execute(()->{applyDisplayWhenIdle();update();});
 }
 public void displaySettings(String resolution,String fps){
  MirrorDisplaySettings next=MirrorDisplaySettings.create(resolution,fps);
  if(!prefs().edit().putString("resolution",next.resolution).putString("fps",String.valueOf(next.fps)).commit())throw new IllegalStateException("镜像设置保存失败");
  note("镜像显示设置："+next.resolutionLabel()+" / "+next.fpsLabel());
  work.execute(()->{applyDisplayWhenIdle();update();});
 }
 private boolean applyDisplayWhenIdle(){
  if(!wanted||connected||connections>0||handle==0||(displaySettings().same(activeDisplay)&&activeRequirePin==requiresPin()))return false;
  long ticket=generation.incrementAndGet();if(!stopNative()){fail(ticket,CLEANUP_FAILURE);return true;}faultPending.set(false);startNative(ticket);return true;
 }
 private void update(){ui.post(()->{if(!connected)minimized=false;Runnable r=changed;if(r!=null)r.run();AirPlayService.refresh(context);});}
 private void state(String value){status=value;note(value);update();}
 private void note(String event){OperationLog.status(context.getFilesDir(),"Apple镜像",event);}
 private boolean allowed(){return MediaRuntime.accepted(context)&&MediaRuntimeGate.allowed(context);}
 public void start(){if(!allowed()){note("镜像启动条件未满足");return;}wanted=true;long ticket=generation.incrementAndGet();faultPending.set(false);OperationSpan request=OperationSpan.follow("Apple镜像","开启Apple镜像");work.execute(()->{if(!current(ticket)){request.finish(OperationLog.Result.CANCELLED);return;}videoRecoveries=0;firstVideoFailureNanos=0;reconnectNotice=false;boolean clean=stopNative();if(!current(ticket)){request.finish(OperationLog.Result.CANCELLED);return;}if(!clean){request.finish(OperationLog.Result.FAILED);fail(ticket,CLEANUP_FAILURE);return;}if(startTrace!=null)startTrace.finish(OperationLog.Result.CANCELLED);startTrace=request;boolean saved=prefs().edit().putBoolean("requested",true).putString("activeBoot",MediaRuntime.boot()).putString("stoppedBoot","").commit();if(!saved){fail(ticket,"镜像设置保存失败");return;}startNative(ticket);});}
 public void stop(){wanted=false;long ticket=generation.incrementAndGet();OperationSpan request=OperationSpan.follow("Apple镜像","停止Apple镜像");work.execute(()->{if(generation.get()!=ticket){request.finish(OperationLog.Result.CANCELLED);return;}boolean saved=prefs().edit().putBoolean("requested",false).putString("stoppedBoot",MediaRuntime.boot()).commit();boolean stopped=stopNative();state(!stopped?CLEANUP_FAILURE:saved?"镜像接收未开启":"镜像已停止，但设置未能保存");request.finish(stopped&&saved?OperationLog.Result.SUCCEEDED:OperationLog.Result.FAILED);ui.post(()->{if(!wanted&&generation.get()==ticket)context.stopService(new Intent(context,AirPlayService.class));});});}
 public void endSession(){if(!wanted)return;note("车机请求结束镜像");long ticket=generation.incrementAndGet();pin="";connected=ready=false;work.execute(()->{if(!current(ticket))return;if(!stopNative()){fail(ticket,CLEANUP_FAILURE);return;}if(current(ticket)){faultPending.set(false);startNative(ticket);}});}
 void serviceLost(){boolean unexpected=wanted;long ticket;if(unexpected){wanted=false;ticket=generation.incrementAndGet();}else ticket=generation.get();work.execute(()->{if(wanted||generation.get()!=ticket)return;boolean clean=stopNative();if(unexpected)state(clean?"镜像服务已停止，请重新开启":CLEANUP_FAILURE);});}
 private boolean current(long ticket){return wanted&&generation.get()==ticket&&allowed();}
 private void networkChanged(){if(!wanted)return;work.execute(()->{if(networkTask!=null)networkTask.cancel(false);networkTask=work.schedule(()->{if(!wanted)return;String next=lanSource.get();boolean changed=!next.equals(network)||joinedNetworkVersion!=networkLossVersion.get();if(!changed&&handle!=0)return;if(changed)note("镜像网络连接已变化");long ticket=generation.incrementAndGet();if(!stopNative()){fail(ticket,CLEANUP_FAILURE);return;}faultPending.set(false);startNative(ticket);},1,TimeUnit.SECONDS);});}
 private static String lan(){try{Enumeration<NetworkInterface> all=NetworkInterface.getNetworkInterfaces();while(all.hasMoreElements()){NetworkInterface n=all.nextElement();String name=n.getName();if(!n.isUp()||n.isLoopback()||!name.matches("(?i)(wlan|ap|swlan|eth|usb|rndis|bridge|br|en).*"))continue;Enumeration<InetAddress> addresses=n.getInetAddresses();while(addresses.hasMoreElements()){InetAddress a=addresses.nextElement();if(a instanceof Inet4Address&&a.isSiteLocalAddress())return name+"/"+a.getHostAddress();}}}catch(Exception ignored){}return "";}
 private byte[] address(){String saved=prefs().getString("deviceId","");if(saved.matches("[0-9a-f]{12}")){byte[] b=new byte[6];for(int i=0;i<6;i++)b[i]=(byte)Integer.parseInt(saved.substring(i*2,i*2+2),16);return b;}byte[] b=new byte[6];new java.security.SecureRandom().nextBytes(b);b[0]=(byte)((b[0]&0xfc)|2);StringBuilder s=new StringBuilder();for(byte v:b)s.append(String.format(Locale.ROOT,"%02x",v&255));if(!prefs().edit().putString("deviceId",s.toString()).commit())throw new IllegalStateException();return b;}
 private void startNative(long ticket){if(!current(ticket))return;if(nativeCleanupFailed){fail(ticket,CLEANUP_FAILURE);return;}long networkVersion=networkLossVersion.get();network=lanSource.get();selectedInterface=network.contains("/")?network.substring(0,network.indexOf('/')):"";if(network.isEmpty()){state("等待局域网连接");return;}state("正在开启镜像接收");try{
   if(!NativeBridge.available())throw new IllegalStateException();bridge=new NativeBridge();AudioManager audio=(AudioManager)context.getSystemService(Context.AUDIO_SERVICE);bridge.nativeSetDefaultStreamValues(property(audio,AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE),property(audio,AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER));
   activeRequirePin=requiresPin();handle=bridge.nativeInit(new Callbacks(ticket),address(),"E02星匣 · Apple镜像",new java.io.File(context.getFilesDir(),"airplay-pairing.key").getAbsolutePath(),false,activeRequirePin);if(handle==0)throw new IllegalStateException();if(!current(ticket)){stopNative();return;}
   // UxPlay's pin plist uses 10000 + value for a fixed four-digit challenge.
   // Configure the same code shown by Java before the native listener starts.
   serverPin=activeRequirePin?String.format(Locale.ROOT,"%04d",new java.security.SecureRandom().nextInt(10000)):"";
   if(activeRequirePin)bridge.nativeSetPlist(handle,"pin",10000+Integer.parseInt(serverPin));
   activeDisplay=displaySettings();bridge.nativeSetH265Enabled(handle,false);bridge.nativeSetCodecs(handle,true,true);bridge.nativeSetHlsEnabled(handle,false);bridge.nativeSetFeature(handle,7,true);bridge.nativeSetFeature(handle,9,true);bridge.nativeSetLang(handle,"zh-CN");bridge.nativeSetDisplaySize(handle,activeDisplay.width,activeDisplay.height,activeDisplay.fps);bridge.nativeSetPlist(handle,"maxFPS",activeDisplay.fps);
   if(!bridge.nativeServerAudioConfigure(handle,0,95,0,false,false,false,false,false))throw new IllegalStateException();bridge.nativeServerAudioSetClientGain(handle,MirrorFrames.gain(clientDb));
   video.beginReceiver(ticket,activeDisplay.fps);int port=bridge.nativeStart(handle,7000);if(port<=0)throw new IllegalStateException();if(!current(ticket)){stopNative();return;}joinedNetworkVersion=networkVersion;pin=serverPin;
   WifiManager wifi=(WifiManager)context.getSystemService(Context.WIFI_SERVICE);multicast=wifi.createMulticastLock("e02-airplay-discovery");multicast.setReferenceCounted(false);multicast.acquire();
   register(ticket,bridge.nativeGetServerName(handle),"_airplay._tcp",port,bridge.nativeGetAirplayTxtRecords(handle));register(ticket,bridge.nativeGetRaopServiceName(handle),"_raop._tcp",port,bridge.nativeGetRaopTxtRecords(handle));
   work.schedule(()->{if(current(ticket)&&!ready)fail(ticket,"镜像设备发现失败，请重新开启");},8,TimeUnit.SECONDS);
  }catch(RuntimeException|LinkageError failure){fail(ticket,"镜像接收启动失败，请检查网络后重试");}}
 private static int property(AudioManager audio,String key){try{return Integer.parseInt(audio.getProperty(key));}catch(Exception bad){return 0;}}
 private void register(long ticket,String name,String type,int port,Map<String,String> txt){if(name==null||txt==null)throw new IllegalStateException();NsdServiceInfo info=new NsdServiceInfo();info.setServiceName(name);info.setServiceType(type);info.setPort(port);for(Map.Entry<String,String> e:txt.entrySet())info.setAttribute(e.getKey(),e.getValue());
  NsdManager.RegistrationListener listener=new NsdManager.RegistrationListener(){private boolean acknowledged;public void onServiceRegistered(NsdServiceInfo info){work.execute(()->{if(!current(ticket)){try{nsd.unregisterService(this);}catch(RuntimeException ignored){}return;}if(acknowledged)return;acknowledged=true;registered++;if(registered==2){ready=true;if(startTrace!=null){startTrace.finish(OperationLog.Result.SUCCEEDED);startTrace=null;}state(connected?"Apple设备已连接":idleStatus());}});}public void onRegistrationFailed(NsdServiceInfo info,int code){work.execute(()->fail(ticket,"镜像设备发现失败，请重新开启"));}public void onServiceUnregistered(NsdServiceInfo info){}public void onUnregistrationFailed(NsdServiceInfo info,int code){note("镜像发现清理未完成");}};
  registrations.add(listener);nsd.registerService(info,NsdManager.PROTOCOL_DNS_SD,listener);
 }
 private void fail(long ticket,String message){if(generation.get()!=ticket)return;wanted=false;long stopped=generation.incrementAndGet();prefs().edit().putBoolean("requested",false).commit();if(startTrace!=null){startTrace.finish(OperationLog.Result.FAILED);startTrace=null;}boolean clean=stopNative();state(clean?message:CLEANUP_FAILURE);ui.post(()->{if(!wanted&&generation.get()==stopped)context.stopService(new Intent(context,AirPlayService.class));});}
 private boolean stopNative(){boolean clean=!nativeCleanupFailed;ready=connected=false;pin=serverPin="";registered=connections=0;activityRequested=false;if(startTrace!=null){startTrace.finish(OperationLog.Result.CANCELLED);startTrace=null;}try{video.invalidate();}catch(RuntimeException failure){clean=false;}try{focus.release(this);}catch(LinkageError|RuntimeException failure){clean=false;}for(NsdManager.RegistrationListener listener:registrations)try{nsd.unregisterService(listener);}catch(RuntimeException ignored){}registrations.clear();if(multicast!=null){try{multicast.release();}catch(RuntimeException ignored){}multicast=null;}long old=handle;handle=0;if(old!=0&&bridge!=null){try{bridge.nativeServerAudioStop(old);}catch(LinkageError|RuntimeException failure){clean=false;}try{bridge.nativeStop(old);}catch(LinkageError|RuntimeException failure){clean=false;}try{bridge.nativeDestroy(old);}catch(LinkageError|RuntimeException failure){clean=false;}}if(!clean){nativeCleanupFailed=true;note(CLEANUP_FAILURE);}update();return clean;}
 private boolean stopSessionAudio(long ticket){boolean clean=true;try{if(handle!=0)bridge.nativeServerAudioStop(handle);}catch(LinkageError|RuntimeException failure){clean=false;}try{focus.release(this);}catch(LinkageError|RuntimeException failure){clean=false;}if(!clean){nativeCleanupFailed=true;fail(ticket,CLEANUP_FAILURE);}return clean;}
 private void open(long ticket){ui.post(()->{if(!current(ticket)||activityRequested||minimized)return;activityRequested=true;try{context.startActivity(new Intent(context,AirPlayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP));}catch(RuntimeException denied){activityRequested=false;decoderFailed(ticket);}});}
 private String idleStatus(){return reconnectNotice?"镜像接收已恢复，请在Apple设备重新连接":"镜像接收已开启";}
 private void decoderFailed(long ticket){decoderFailed(ticket,MirrorFailure.VIEWER_OPEN);}
 private void decoderFailed(long ticket,MirrorFailure reason){if(!current(ticket)||!faultPending.compareAndSet(false,true))return;note(reason.message);work.execute(()->recoverVideo(ticket,reason));}
 private void recoverVideo(long ticket,MirrorFailure reason){
  if(!current(ticket))return;
  if(reason!=MirrorFailure.BACKPRESSURE&&reason!=MirrorFailure.DECODER_INITIALIZATION&&reason!=MirrorFailure.DECODER_INPUT_TIMEOUT&&reason!=MirrorFailure.DECODER_RUNTIME){fail(ticket,"镜像画面中断，请重新开启接收");return;}
  long now=System.nanoTime();if(firstVideoFailureNanos==0||now-firstVideoFailureNanos>=VIDEO_RECOVERY_WINDOW_NANOS){firstVideoFailureNanos=now;videoRecoveries=0;}
  if(videoRecoveries>=MAX_VIDEO_RECOVERIES){fail(ticket,"镜像画面中断，请重新开启接收");return;}
  videoRecoveries++;long replacement=generation.incrementAndGet();reconnectNotice=true;
  if(!stopNative()){fail(replacement,CLEANUP_FAILURE);return;}
  if(!current(replacement))return;
  state("镜像中断，正在恢复接收");
  work.schedule(()->{if(current(replacement)){faultPending.set(false);startNative(replacement);}},VIDEO_RECOVERY_DELAY_MS,TimeUnit.MILLISECONDS);
 }
 void surface(Surface surface){video.surface(surface);}
 void clearSurface(Surface surface){video.clearSurface(surface);}
 public final class Callbacks {
  private final long ticket;Callbacks(long ticket){this.ticket=ticket;}private boolean valid(){return current(ticket);}
  public void onVideoData(byte[] data,long nanos,boolean hevc){if(valid())video.feed(data,nanos,hevc,ticket);}
  public void onVideoSize(float sw,float sh,float w,float h){work.execute(()->{if(!valid())return;if(!Float.isFinite(w)||!Float.isFinite(h)||!MirrorFrames.sizeAllowed((int)w,(int)h)){decoderFailed(ticket,MirrorFailure.UNSUPPORTED_SIZE);return;}videoWidth=(int)w;videoHeight=(int)h;video.size(videoWidth,videoHeight);pin="";connected=true;open(ticket);update();});}
  public void onAudioFormat(int codec,int frames,boolean screen){work.execute(()->{if(!valid()||handle==0)return;boolean started=false;try{if(!focus.acquire(AirPlayRuntime.this,()->work.execute(()->{if(valid()&&handle!=0&&stopSessionAudio(ticket))note("镜像声音已暂停");}))){note("镜像音频暂不可用");return;}bridge.nativeServerAudioFormat(handle,codec,frames);started=bridge.nativeServerAudioStart(handle);if(!started){bridge.nativeServerAudioStop(handle);note("镜像音频暂不可用");}}catch(RuntimeException|LinkageError failure){fail(ticket,"镜像声音中断，请重新开启接收");}finally{if(!started)try{focus.release(AirPlayRuntime.this);}catch(RuntimeException|LinkageError failure){nativeCleanupFailed=true;if(valid())fail(ticket,CLEANUP_FAILURE);}}});}
  public void onClientVolume(float db){work.execute(()->{if(!valid()||handle==0)return;clientDb=Float.isFinite(db)?Math.max(-144,Math.min(0,db)):-144;bridge.nativeServerAudioSetClientGain(handle,MirrorFrames.gain(clientDb));});}
  public float onClientVolumeQuery(){return valid()?clientDb:-144;}
  public void onAudioTeardown(){work.execute(()->{if(valid()&&handle!=0)stopSessionAudio(ticket);});}
  public void onConnectionInit(){work.execute(()->{if(!valid())return;connections++;note("镜像连接请求");});}
  public void onConnectionDestroy(){work.execute(()->{if(!valid())return;note("镜像控制连接已关闭");connections=Math.max(0,connections-1);if(connections==0){connected=false;pin=serverPin;video.session();if(!stopSessionAudio(ticket))return;if(!applyDisplayWhenIdle())state(ready?idleStatus():"正在开启镜像接收");}});}
  public void onConnectionReset(int reason){work.execute(()->{if(!valid())return;connected=false;pin=serverPin;video.session();state("镜像连接中断，请重新连接");});}
  public void onDisplayPin(String value){work.execute(()->{if(valid()&&activeRequirePin&&value!=null&&value.matches("[0-9]{4,6}")){serverPin=pin=value;note("收到镜像配对请求");open(ticket);update();}});}
  public void onMirrorRunning(boolean value){work.execute(()->{if(valid()){boolean ended=connected&&!value;pin=value?"":serverPin;connected=value;if(value){reconnectNotice=false;open(ticket);state("Apple设备已连接");}else{note("镜像画面已结束");video.session();if(ended&&!stopSessionAudio(ticket))return;if(applyDisplayWhenIdle())return;state(ready?idleStatus():"正在开启镜像接收");}update();}});}
  public void onMetadata(byte[] ignored){}public void onCoverArt(byte[] ignored){}public void onProgress(long a,long b,long c){}public void onDacpId(String a,String b){}
  public void onVideoPlay(String uri,float position){}public void onVideoScrub(float position){}public void onVideoRate(float rate){}public void onVideoStop(){}public void onVideoSessionPoll(){}public void onLog(String ignored){}
 }
}
