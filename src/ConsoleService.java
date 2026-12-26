package com.e02.rootconsole;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;

/** Owns live sessions; configured recovery uses actual identities and never holds a wake lock. */
public class ConsoleService extends Service {
 static final String SESSION_CHANNEL="e02-session";
 private static final int STATUS_NOTIFICATION=23; // Separate from console 20, update 21 and FRP 22.
 public static volatile ConsoleServer server;
 public static volatile String url="",pin="",error="";
 public static volatile boolean root,bridge;
 private static volatile boolean rootDeferred;
 private static ConsoleService overlayService;
 private WindowManager windows;private View badge;private boolean invisibleBadge;private WindowManager.LayoutParams layout;
 private Handler handler=new Handler();private boolean capturing,started,hadRoot,hadIndependentRoot;
 private long lastRestoreDispatch=-1L;
 private boolean lastRestoreCold;
 private volatile boolean stopping;
 private final java.util.concurrent.ScheduledExecutorService logCleanup=java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
 private final StatusEntryPublisher statusEntry=new StatusEntryPublisher();
 private final Runnable statusSettledReadback=()->recordKeepAliveSnapshot("keepalive-settled");
 private final Runnable earlyStatusRepost=()->refreshStatusEntry(true),lateStatusRepost=()->{
  refreshStatusEntry(true);
  // Android posts the notification asynchronously. Read it back after the final request.
  handler.postDelayed(statusSettledReadback,1000);
 };
 private static Context sessionContext;private android.net.ConnectivityManager connectivity;private android.net.ConnectivityManager.NetworkCallback networkCallback;
 public static boolean active(Context c){boolean work=MainActivity.visible()||com.shilapi.xcertplay.StarboxCarPlay.startupEnabled(c)||com.shilapi.xcertplay.StarboxCarPlay.hasSession()||KeepAlivePresentation.overlay(RuntimeSettings.runningAllowed(c),RuntimeSettings.snapshot(c).keepAlive,c.getSharedPreferences("connection",0).getBoolean("overlay",true),Settings.canDrawOverlays(c))||server!=null||RemoteService.running||UpdateService.downloading||c.getSharedPreferences("connection",0).getBoolean("adbManaged",false)||PhoneCompanion.connected()||RuntimeRecovery.working()||RemoteStartController.preparing();return RuntimeSettings.runningAllowed(c)&&RecoveryPolicy.serviceWanted(RuntimeSettings.snapshot(c),work,RuntimeSettings.wakeRecovery(c));}
 private final Runnable tick=new Runnable(){public void run(){
  if(!active(ConsoleService.this)){stopSelf();return;}
  refreshStatusEntry();refreshBadge();PhoneCompanion.refresh();refreshSessionNetwork();RemoteService.refreshWebState();
  RootAccess.refresh(ConsoleService.this);AdbMaintenance.refresh(ConsoleService.this);checkRootTransition();
  handler.postDelayed(this,3000);
 }};
 private void checkRootTransition(){
  boolean independent=RootAccess.independentlyAuthorized(),ready=independent||RootAccess.available();
  if((ready&&!hadRoot)||(independent&&!hadIndependentRoot))RuntimeRecovery.rootReady(this);
  hadRoot=ready;hadIndependentRoot=independent;
 }
 public static synchronized void endSession(){OperationSpan span=sessionContext==null?null:OperationSpan.follow("网页回传","停止网页回传");try{boolean saved=endSessionActual();if(span!=null)span.finish(saved?OperationLog.Result.SUCCEEDED:OperationLog.Result.FAILED);}catch(RuntimeException e){if(span!=null)span.finish(OperationLog.Result.FAILED);throw e;}}
 private static synchronized boolean endSessionActual(){boolean saved=sessionContext==null||sessionContext.getSharedPreferences("connection",0).edit().putBoolean("webRequested",false).putBoolean("webRootRequested",false).commit();if(!saved)error="停止回传设置未保存，请重新打开后检查";closeSession();return saved;}
 private static synchronized void closeSession(){ConsoleServer old=server;server=null;url="";pin="";root=false;rootDeferred=false;RemoteService.refreshWebState();if(old!=null){old.close();if(sessionContext!=null)AppLog.record(sessionContext.getFilesDir(),"网页回传","回传服务已停止");}}
 public static synchronized boolean restoreSession(Context c,boolean rootChecked)throws java.io.IOException {
  if(!RuntimeSettings.runningAllowed(c))return false;
  if(server!=null||!c.getSharedPreferences("connection",0).getBoolean("webRequested",false))return true;
  boolean wanted=c.getSharedPreferences("connection",0).getBoolean("webRootRequested",false);
  if(wanted&&!rootChecked)return false;
  boolean actualRoot=ChannelRecovery.webRoot(wanted,RootAccess.available());
  startSession(c,lanHost(c),actualRoot,wanted);return true;
 }
 public static int webPort(){ConsoleServer current=server;return current==null?8875:current.port();}
 private static String portWarning(ConsoleServer current){return current.port()==8875?"":"默认网页端口不可用，当前使用 "+current.port();}
 private static String addWarning(String current,String next){return current.isEmpty()?next:current+"\n"+next;}
 public static synchronized ConsoleServer startSession(Context c,String lanHost,boolean allowRoot)throws java.io.IOException {
  return startSession(c,lanHost,allowRoot,allowRoot);
 }
 private static synchronized ConsoleServer startSession(Context c,String lanHost,boolean allowRoot,boolean requestedRoot)throws java.io.IOException {
  OperationLog.ensure(c.getFilesDir());OperationSpan span=OperationSpan.follow("网页回传","启动网页回传");try{ConsoleServer result=startSessionActual(c,lanHost,allowRoot,requestedRoot);span.finish(result!=null?OperationLog.Result.SUCCEEDED:OperationLog.Result.FAILED);return result;}catch(java.io.IOException|RuntimeException failure){span.finish(OperationLog.Result.FAILED);throw failure;}
 }
 private static synchronized ConsoleServer startSessionActual(Context c,String lanHost,boolean allowRoot,boolean requestedRoot)throws java.io.IOException {
  sessionContext=c.getApplicationContext();if(server!=null)return server;if(!RiskNotice.accepted(c))throw new java.io.IOException("请先阅读并同意使用提示");if(!c.getSharedPreferences("connection",0).getBoolean("appActive",false))throw new java.io.IOException("星匣已退出，请重新打开");
  if(allowRoot&&!RootAccess.available())throw new java.io.IOException("Root 授权已失效，请重新授权");
  java.io.ByteArrayOutputStream page=new java.io.ByteArrayOutputStream();try(java.io.InputStream in=c.getAssets().open("console.html")){byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1)page.write(b,0,n);}
  String code=String.format(java.util.Locale.US,"%04d",new java.security.SecureRandom().nextInt(10000));
  boolean allowFallback=ChannelRecovery.mayFallbackWebPort(c.getSharedPreferences("remote",0).getInt("mode",0),RemoteService.running&&!RemoteService.hasConsoleBridge());
  CommandRunner runner=RootAccess.runner(c);ConsoleServer next;
  try{next=ConsoleServer.openAvailable("127.0.0.1",8875,code,page.toByteArray(),allowRoot,runner,allowFallback);}catch(java.io.IOException|RuntimeException failure){runner.close();throw failure;}
  error=portWarning(next);try{next.updateLan(lanHost);}catch(java.io.IOException e){error=addWarning(error,"局域网入口暂不可用，请检查内网穿透状态");lanHost="";}
  pin=code;root=allowRoot;rootDeferred=requestedRoot&&!allowRoot;bridge=RootAccess.bridge();url="http://"+(lanHost==null||lanHost.isEmpty()?"127.0.0.1":lanHost)+":"+next.port()+"/";
  if(RemoteService.running)next.setRemoteOrigin(c.getSharedPreferences("remote",0).getString("origin","http://127.0.0.1:8875"));
  if(!c.getSharedPreferences("connection",0).edit().putBoolean("webRequested",true).putBoolean("webRootRequested",requestedRoot).commit()){next.close();throw new java.io.IOException("无法保存回传设置，请检查存储后重试");}
  next.start();server=next;RemoteService.refreshWebState();try{c.startForegroundService(new Intent(c,ConsoleService.class));}catch(RuntimeException error){closeSession();throw new java.io.IOException("系统暂未允许启动回传服务",error);}if(next.port()!=8875)AppLog.record(c.getFilesDir(),"网页回传","默认网页端口不可用，已使用其他端口");AppLog.record(c.getFilesDir(),"网页回传",allowRoot?"已启动，允许本次 Root 命令":"已启动，普通权限");return next;
 }
 public static String lanHost(Context c){java.util.List<NetworkState.Address> all=NetworkState.list();String iface=c.getSharedPreferences("connection",0).getString("consoleInterface","");for(NetworkState.Address a:all)if(a.iface.equals(iface))return a.ip;return all.isEmpty()?"":all.get(0).ip;}
 private void refreshSessionNetwork(){ConsoleServer current=server;if(current==null)return;String host=lanHost(this);error=portWarning(current);try{current.updateLan(host);url="http://"+(host.isEmpty()?"127.0.0.1":host)+":"+current.port()+"/";if(host.isEmpty())error=addWarning(error,"暂无局域网地址，请检查网络或内网穿透状态");}catch(java.io.IOException e){url="http://127.0.0.1:"+current.port()+"/";error=addWarning(error,"局域网入口暂不可用，请检查内网穿透状态");}if(root&&!RootAccess.available()){current.disableRoot();root=false;rootDeferred=true;}if(rootDeferred)error=addWarning(error,"当前网页仅允许普通命令；恢复 Root 后，请停止并重新启动回传以允许 Root 命令");}
 public void onCreate(){super.onCreate();try{OperationLog.initialize(getFilesDir(),getPackageManager().getPackageInfo(getPackageName(),0).versionName);}catch(Exception ignored){}logCleanup.scheduleWithFixedDelay(()->{LogRetention.cleanup(getFilesDir(),System.currentTimeMillis());},0,1,java.util.concurrent.TimeUnit.HOURS);sessionContext=getApplicationContext();NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);nm.createNotificationChannel(new NotificationChannel(SESSION_CHANNEL,"E02星匣",NotificationManager.IMPORTANCE_LOW));
  PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT);
  startForeground(20,new Notification.Builder(this,SESSION_CHANNEL).setSmallIcon(getApplicationInfo().icon).setContentTitle("E02星匣 · 服务运行中").setContentText("点击返回星匣；各服务在对应页面单独停止").setContentIntent(open).setOngoing(true).build());
  windows=(WindowManager)getSystemService(WINDOW_SERVICE);
 }
 public int onStartCommand(Intent intent,int flags,int id){try{com.e02.starbox.preview.MediaService.restoreIfRequested(this);}catch(RuntimeException ignored){}
  if(!RiskNotice.accepted(this)){stopSelf();return START_NOT_STICKY;}
  String action=intent==null?"restart":intent.getAction();
  boolean restoreBackground=RecoveryPolicy.background(RuntimeSettings.snapshot(this),RuntimeSettings.wakeRecovery(this));if(intent==null&&!restoreBackground){stopSelf();return START_NOT_STICKY;}
  boolean wake=RootWakeObserver.RESTORE.equals(action);
  if(wake&&!validWakeRequest(intent))return RecoveryPolicy.background(RuntimeSettings.snapshot(this),RuntimeSettings.wakeRecovery(this))?START_STICKY:START_NOT_STICKY;
  boolean restoreRequested="restore".equals(action)||(intent==null&&restoreBackground)||wake;
  boolean cold=intent!=null&&intent.getBooleanExtra("coldStart",false);
  long now=android.os.SystemClock.elapsedRealtime();
  boolean duplicate="restore".equals(action)&&RecoveryPolicy.coalesceStartupRestore(cold,lastRestoreCold,now,lastRestoreDispatch);
  boolean newWake=false;
  if("restore".equals(action)&&intent.getBooleanExtra("packageReplaced",false))
   RuntimeRecovery.packageReplaced(this,duplicate);
  if(duplicate)StartupTrace.record(getFilesDir(),"restore-dispatch","COALESCED");
  if(restoreRequested&&!duplicate){
   if(!RuntimeSettings.restore(this,cold,wake)){stopSelf();return START_NOT_STICKY;}
   lastRestoreDispatch=now;lastRestoreCold=cold;
   if(wake){
    String generation=intent.getStringExtra("wakeGeneration"), request=intent.getStringExtra("wakeRequest");
    boolean alreadyHandled=WakeReceipt.matches(getFilesDir(),generation,request);
    newWake=WakeReceipt.acknowledge(getFilesDir(),generation,request)&&!alreadyHandled;
    StartupTrace.record(getFilesDir(),"received","WAKE");
   }
   StartupTrace.record(getFilesDir(),"restore-dispatch",wake?"WAKE":cold?"COLD_START":"RESUME");
   getSharedPreferences("connection",0).edit().putBoolean("appActive",true).apply();RootAccess.resetRecovery();RuntimeRecovery.request(this);if(cold)RemoteStartController.onApplicationOpen(this);
  }
  if(!active(this)){stopSelf();return START_NOT_STICKY;}
  if(!BootSession.remember(getFilesDir(),BootSession.current()))StartupTrace.record(getFilesDir(),"boot-session","unavailable");
  boolean firstStart=!started;
  if(!started){started=true;PhoneCompanion.start(this);observeNetwork();observeStatusScreen();handler.post(tick);}
  if(firstStart||newWake)logCleanup.execute(()->com.shilapi.xcertplay.StarboxCarPlay.prepare(this,()->!stopping&&RuntimeSettings.runningAllowed(this)));
  if("center".equals(action)){android.util.DisplayMetrics m=new android.util.DisplayMetrics();windows.getDefaultDisplay().getMetrics(m);int x=Math.max(0,(m.widthPixels-dp(80))/2),y=Math.max(0,(m.heightPixels-dp(44))/2);getSharedPreferences("connection",0).edit().putInt("x",x).putInt("y",y).apply();if(layout!=null){layout.x=x;layout.y=y;if(badge!=null)try{windows.updateViewLayout(badge,layout);}catch(Exception ignored){}}}
  if("stop".equals(action))endSession();
  if((firstStart&&!restoreRequested)||"options".equals(action))RuntimeRecovery.request(this);
  boolean restoring=firstStart||restoreRequested&&!duplicate;
  if(restoring)recordKeepAliveSnapshot("keepalive-initial");
  refreshStatusEntry(restoring);
  if(restoring)scheduleStatusReposts();
  refreshBadge();return (RecoveryPolicy.background(RuntimeSettings.snapshot(this),RuntimeSettings.wakeRecovery(this)))?START_STICKY:START_NOT_STICKY;
 }
 private boolean validWakeRequest(Intent intent){
  if(!WakeRecoveryOptions.available())return false;
  try{RootPermit.Ticket ticket=RootPermit.active(getFilesDir());return ticket!=null&&RootPermit.nonce(intent.getStringExtra("wakeRequest"))&&ticket.nonce.equals(intent.getStringExtra("wakeGeneration"))&&RootPermit.matches(ticket)&&RecoveryPolicy.start(RuntimeSettings.snapshot(this),RiskNotice.accepted(this),RuntimeSettings.healthy(this),RecoveryPolicy.Event.WAKE,RuntimeSettings.wakeRecovery(this));}catch(java.io.IOException invalid){return false;}
 }
 private BroadcastReceiver statusScreenReceiver;
 private void observeStatusScreen(){
  BroadcastReceiver receiver=new BroadcastReceiver(){
   @Override public void onReceive(Context context,Intent intent){
    if(Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) cancelStatusReposts();
    if(Intent.ACTION_SCREEN_ON.equals(intent.getAction())&&!stopping){
     RuntimeRecovery.interactive(ConsoleService.this);
     if(StatusBarEntry.wanted(ConsoleService.this))scheduleStatusReposts();
    }
   }
  };
  IntentFilter filter=new IntentFilter(Intent.ACTION_SCREEN_ON);
  filter.addAction(Intent.ACTION_SCREEN_OFF);
  try{registerReceiver(receiver,filter);statusScreenReceiver=receiver;}
  catch(RuntimeException unavailable){StartupTrace.record(getFilesDir(),"status-screen","unavailable");}
 }
 private void cancelStatusReposts(){
  handler.removeCallbacks(earlyStatusRepost);
  handler.removeCallbacks(lateStatusRepost);
  handler.removeCallbacks(statusSettledReadback);
 }
 private void scheduleStatusReposts(){
  cancelStatusReposts();
  handler.postDelayed(earlyStatusRepost,2000);
  handler.postDelayed(lateStatusRepost,6000);
 }
 private void stopObservingStatusScreen(){
  if(statusScreenReceiver==null)return;
  unregisterReceiver(statusScreenReceiver);
  statusScreenReceiver=null;
 }

 private void observeNetwork(){
  connectivity=(android.net.ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
  networkCallback=new android.net.ConnectivityManager.NetworkCallback(){
   private final RuntimeRecovery.NetworkValidation validation = new RuntimeRecovery.NetworkValidation();
   public void onAvailable(android.net.Network n){
    validation.available(n.getNetworkHandle());if(!stopping)com.shilapi.xcertplay.StarboxCarPlay.wifiChanged();
    if(!stopping)RuntimeRecovery.networkAvailable(ConsoleService.this);
   }
   public void onLost(android.net.Network n){

    validation.lost(n.getNetworkHandle());if(!stopping)com.shilapi.xcertplay.StarboxCarPlay.wifiChanged();
    if(!stopping)RuntimeRecovery.linkChanged(ConsoleService.this);
   }
   public void onCapabilitiesChanged(android.net.Network n,android.net.NetworkCapabilities capabilities){

    if(!stopping && validation.observe(n.getNetworkHandle(),
        capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED))){
     RuntimeRecovery.networkAvailable(ConsoleService.this);
     StartupTrace.record(getFilesDir(),"network-validated","RECOVERY_REQUESTED");
    }
   }
   public void onLinkPropertiesChanged(android.net.Network n,android.net.LinkProperties p){if(!stopping)com.shilapi.xcertplay.StarboxCarPlay.wifiChanged();if(!stopping)RuntimeRecovery.linkChanged(ConsoleService.this);}
  };
  try{if(connectivity!=null)connectivity.registerDefaultNetworkCallback(networkCallback);}catch(RuntimeException denied){networkCallback=null;}
 }

 private void recordKeepAliveSnapshot(String stage){
  if(stopping||!RuntimeSettings.runningAllowed(this))return;
  android.os.PowerManager power=getSystemService(android.os.PowerManager.class);
  String battery=power==null?"UNKNOWN":power.isIgnoringBatteryOptimizations(getPackageName())?"EXEMPT":"OPTIMIZED";
  String auxiliary=SystemKeepAliveService.connected()?"BOUND":SystemKeepAlive.enabled(this)?"UNBOUND":SystemKeepAlive.requested(this)?"MISSING":"OFF";
  String independent=RootAccess.independentlyAuthorized()?"READY":RuntimeSettings.automaticRootAllowed(this)?"PENDING":"OFF";
  String status=statusEntryReadback(this);
  String result="battery-"+battery+".aux-"+auxiliary+".root-"+independent+".status-"+status;
  java.io.File directory=getFilesDir();
  logCleanup.execute(()->StartupTrace.record(directory,stage,result));
 }

 static boolean overlayAttached(boolean invisible){
  ConsoleService service=overlayService;
  return service!=null&&!service.stopping&&service.badge!=null
          &&service.invisibleBadge==invisible&&service.badge.isAttachedToWindow();
 }
 static String statusEntryReadback(Context context){
  if(!StatusBarEntry.wanted(context))return "OFF";
  NotificationManager manager=context.getSystemService(NotificationManager.class);
  if(manager==null)return "UNKNOWN";
  try{
   NotificationChannel channel=manager.getNotificationChannel(SESSION_CHANNEL);
   if(!manager.areNotificationsEnabled()||(channel!=null&&channel.getImportance()==NotificationManager.IMPORTANCE_NONE))return "BLOCKED";
   if(!StatusBarEntry.componentEnabled(context))return "COMPONENT_OFF";
   switch(statusEntryPresence(context,manager,true)){
    case PRESENT:return "POSTED";
    case ABSENT:return "MISSING";
    default:return "UNKNOWN";
   }
  }catch(RuntimeException unavailable){return "UNKNOWN";}
 }

 private void refreshStatusEntry(){refreshStatusEntry(false);}
 private void refreshStatusEntry(boolean force){
  if(stopping||!RuntimeSettings.runningAllowed(this))return;
  if(!StatusBarEntry.sync(this)){AppLog.record(getFilesDir(),"状态栏","状态栏入口暂未就绪");return;}
  final boolean enabled=StatusBarEntry.wanted(this);
  final NotificationManager manager=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
  StatusEntryPublisher.Presence actual=statusEntryPresence(this,manager,enabled);
  StatusEntryPublisher.Result result=statusEntry.refresh(enabled,force,actual,new StatusEntryPublisher.Driver(){
   public boolean current(boolean wanted){return !stopping&&RuntimeSettings.runningAllowed(ConsoleService.this)&&StatusBarEntry.wanted(ConsoleService.this)==wanted;}
   public void publish(boolean visible){publishStatusEntry(manager,visible);}
  });
  if(result==StatusEntryPublisher.Result.FAILED)AppLog.record(getFilesDir(),"状态栏","状态栏入口更新失败，将重新检查");
 }
 static StatusEntryPublisher.Presence statusEntryPresence(Context context,NotificationManager manager,boolean visible){
  if(manager==null)return StatusEntryPublisher.Presence.UNKNOWN;
  try{
   android.service.notification.StatusBarNotification[] active=manager.getActiveNotifications();
   if(active==null)return StatusEntryPublisher.Presence.UNKNOWN;
   for(android.service.notification.StatusBarNotification item:active){
    if(item.getId()!=STATUS_NOTIFICATION||!context.getPackageName().equals(item.getPackageName()))continue;
    android.os.Bundle values=item.getNotification().extras;
    if(!visible||(values!=null&&values.getBoolean("flag_status_icon_notification",false)
        &&!values.getBoolean("flag_status_icon_hide",true)))return StatusEntryPublisher.Presence.PRESENT;
    break;
   }
   return StatusEntryPublisher.Presence.ABSENT;
  }catch(RuntimeException unavailable){return StatusEntryPublisher.Presence.UNKNOWN;}
 }
 private void publishStatusEntry(NotificationManager manager,boolean enabled){
  // The explicit lightweight panel cold-starts independently of Flyme's cached plugin view.
  // It keeps the two-step interaction: panel first, main activity only after its button.
  Notification.Builder notice=new Notification.Builder(this,SESSION_CHANNEL).setSmallIcon(getApplicationInfo().icon).setContentTitle("E02星匣 · 服务运行中").setContentText("点击状态栏图标查看快捷面板").setContentIntent(StatusPanelActivity.pendingIntent(this)).setOngoing(true);
  // This Flyme host filters foreground-service notifications before status icons.
  // Keep notification 20 for the service, and use a separate app-owned status entry.
  notice.addExtras(StatusBarEntry.extras(this,enabled));manager.notify(STATUS_NOTIFICATION,notice.build());if(!enabled)manager.cancel(STATUS_NOTIFICATION);
 }
 private int dp(int n){return (int)(getResources().getDisplayMetrics().density*n);}
 private void refreshBadge(){boolean show=KeepAlivePresentation.overlay(active(this),RuntimeSettings.snapshot(this).keepAlive,getSharedPreferences("connection",0).getBoolean("overlay",true),Settings.canDrawOverlays(this));
  if(!show){removeBadge();return;}boolean invisible=getSharedPreferences("connection",0).getBoolean("invisibleOverlay",false);if(badge!=null&&invisible!=invisibleBadge)removeBadge();if(capturing||badge!=null)return;
  overlayService=this;
  invisibleBadge=invisible;
  if(invisible){badge=new View(this);badge.setBackgroundColor(Color.TRANSPARENT);badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);layout=new WindowManager.LayoutParams(1,1,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,PixelFormat.TRANSLUCENT);layout.gravity=Gravity.TOP|Gravity.LEFT;layout.x=0;layout.y=0;try{windows.addView(badge,layout);}catch(Exception e){error="悬浮窗显示失败："+UserMessages.explain(e);badge=null;}return;}
  badge=new Badge(this);layout=new WindowManager.LayoutParams(dp(80),dp(44),WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,PixelFormat.TRANSLUCENT);layout.gravity=Gravity.TOP|Gravity.LEFT;layout.x=getSharedPreferences("connection",0).getInt("x",24);layout.y=getSharedPreferences("connection",0).getInt("y",180);
  badge.setOnClickListener(v->startActivity(new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP)));
  badge.setOnLongClickListener(v->{captureScreen();return true;});
  badge.setOnTouchListener(new View.OnTouchListener(){float sx,sy;int ox,oy;boolean moved,longPress;final Runnable hold=()->{if(!moved&&badge!=null){longPress=true;badge.performLongClick();}};public boolean onTouch(View v,android.view.MotionEvent e){if(e.getAction()==MotionEvent.ACTION_DOWN){sx=e.getRawX();sy=e.getRawY();ox=layout.x;oy=layout.y;moved=false;longPress=false;handler.postDelayed(hold,ViewConfiguration.getLongPressTimeout());return true;}if(e.getAction()==MotionEvent.ACTION_MOVE){float dx=e.getRawX()-sx,dy=e.getRawY()-sy;if(Math.abs(dx)+Math.abs(dy)>dp(6)){moved=true;handler.removeCallbacks(hold);}if(!moved)return true;android.util.DisplayMetrics metrics=new android.util.DisplayMetrics();windows.getDefaultDisplay().getMetrics(metrics);layout.x=Math.max(0,Math.min(metrics.widthPixels-layout.width,ox+(int)dx));layout.y=Math.max(0,Math.min(metrics.heightPixels-layout.height,oy+(int)dy));try{windows.updateViewLayout(badge,layout);}catch(Exception ignored){}return true;}if(e.getAction()==MotionEvent.ACTION_UP){handler.removeCallbacks(hold);if(!moved&&!longPress)v.performClick();else if(moved)getSharedPreferences("connection",0).edit().putInt("x",layout.x).putInt("y",layout.y).apply();return true;}if(e.getAction()==MotionEvent.ACTION_CANCEL){handler.removeCallbacks(hold);return true;}return true;}});
  try{windows.addView(badge,layout);}catch(Exception e){error="悬浮窗显示失败："+UserMessages.explain(e);badge=null;}
 }
 private void removeBadge(){if(overlayService==this)overlayService=null;if(badge!=null){try{windows.removeView(badge);}catch(Exception ignored){}badge=null;}}
 private void captureScreen(){if(capturing||stopping)return;capturing=true;OperationSpan shot=OperationSpan.follow("界面","悬浮窗截图");if(badge!=null)badge.setVisibility(View.INVISIBLE);handler.postDelayed(()->{if(stopping)return;new Thread(()->{CommandRunner runner=null;String message;try{String path=android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).getAbsolutePath()+"/E02-"+new java.text.SimpleDateFormat("yyyyMMdd-HHmmss-SSS",java.util.Locale.US).format(new java.util.Date())+".png";RootAccess.check(this,false);if(!RootAccess.available())throw new java.io.IOException("请先启用 Root 授权");runner=RootAccess.runner(this);String quoted="'"+path.replace("'","'\\''")+"'";String temporary="'"+(path+".part").replace("'","'\\''")+"'";String folder="'"+android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).getAbsolutePath().replace("'","'\\''")+"'";CommandRunner.Result r=runner.execute("mkdir -p "+folder+" && screencap -p "+temporary+" && chmod 644 "+temporary+" && test -s "+temporary+" && mv "+temporary+" "+quoted+"; status=$?; if [ $status -ne 0 ]; then rm -f "+temporary+"; fi; exit $status",true,15);if(r.exit==0&&!r.timedOut&&r.error.isEmpty()){try{android.media.MediaScannerConnection.scanFile(this,new String[]{path},new String[]{"image/png"},null);}catch(Exception ignored){}shot.finish(OperationLog.Result.SUCCEEDED);message="截图已保存到下载文件夹："+new java.io.File(path).getName();}else message="截图失败，请检查 Root 授权："+r.stderr+" "+r.error;}catch(Exception e){message="截图失败："+e.getMessage();}finally{if(runner!=null)runner.close();shot.finish(OperationLog.Result.FAILED);}final String result=message;handler.post(()->{capturing=false;if(!stopping){if(badge!=null)badge.setVisibility(View.VISIBLE);refreshBadge();android.widget.Toast.makeText(this,result,android.widget.Toast.LENGTH_LONG).show();}});},"e02-screenshot").start();},250);}
 public void onDestroy(){com.shilapi.xcertplay.StarboxCarPlay.stop();logCleanup.shutdownNow();stopping=true;stopObservingStatusScreen();handler.removeCallbacksAndMessages(null);RuntimeRecovery.cancel();if(connectivity!=null&&networkCallback!=null)try{connectivity.unregisterNetworkCallback(networkCallback);}catch(RuntimeException ignored){}removeBadge();PhoneCompanion.stop();if(RecoveryPolicy.restoreChannels(RuntimeSettings.snapshot(this),RiskNotice.accepted(this),RuntimeSettings.healthy(this),RuntimeSettings.wakeRecovery(this)))closeSession();else endSession();((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).cancel(STATUS_NOTIFICATION);stopForeground(true);super.onDestroy();}
 public android.os.IBinder onBind(Intent i){return null;}
 private final class Badge extends View {
  Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);Badge(Context c){super(c);setContentDescription("E02星匣保活窗口，轻点打开星匣，长按截图，拖动调整位置");}
  void fill(Canvas c,int color){p.setColor(color);p.setStyle(Paint.Style.FILL);}
  protected void onDraw(Canvas c){super.onDraw(c);c.save();c.scale(getWidth()/80f,getHeight()/44f);fill(c,Color.argb(96,20,32,36));c.drawRoundRect(1,1,79,43,8,8,p);
   fill(c,Color.argb(220,255,255,255));p.setTypeface(Typeface.DEFAULT_BOLD);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(13);c.drawText("E02星匣",40,18,p);p.setTypeface(Typeface.DEFAULT);p.setTextSize(12);c.drawText("保活窗口",40,35,p);c.restore();
  }
 }
}
