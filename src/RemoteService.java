package com.e02.rootconsole;

import android.app.*;
import android.content.*;
import android.net.*;
import android.os.*;
import java.io.*;
import java.lang.Process;

/** Exactly one unprivileged frpc child; manual stop always wins over recovery. */
public class RemoteService extends Service {
    public static volatile boolean running,connected;
    private static volatile boolean adbWaiting,webWaiting;
    public static volatile String status="未启动";
    private static volatile RemoteService owner;
    private static final Object CLIENT_LOCK=new Object();
    private static volatile boolean manuallyStopped;
    static boolean acceptsAdbMaintenance(){return running&&!manuallyStopped;}
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile FrpcSupervisor session;
    private final Object bridgeLock=new Object();
    private volatile RemoteConsoleBridge consoleBridge;
    private volatile boolean destroyed;
    private OperationSpan loginTrace;private volatile OperationSpan stopTrace;private volatile boolean stopSaved;
    private boolean restartPending;
    private int latestStartId;
    private String networkKey="";
    private String lastDialFailure="";
    private volatile RemoteChannelStatus registrations;
    private ConnectivityManager manager;
    private ConnectivityManager.NetworkCallback callback;
    private volatile java.util.List<java.net.InetAddress> defaultDns;

    public static synchronized void start(Context context){
        if(!RuntimeSettings.runningAllowed(context))throw new IllegalStateException("星匣已退出，请重新打开");
        if(!RiskNotice.accepted(context))throw new IllegalStateException("请先阅读并同意使用提示");
        RemoteRestoreController.cancel();
        if(!context.getSharedPreferences("remote",0).edit().putBoolean("resumeRequested",true).commit())throw new IllegalStateException("无法保存远程连接设置，请检查存储");
        manuallyStopped=false;adbWaiting=false;webWaiting=false;context.startForegroundService(new Intent(context,RemoteService.class));AppLog.record(context.getFilesDir(),"远程","已请求启动远程连接");
    }
    public static synchronized void stop(Context context){
        RemoteStartController.cancel();
        RemoteRestoreController.cancel();
        manuallyStopped=true;AdbMaintenance.cancelRemote();adbWaiting=false;webWaiting=false;AppLog.record(context.getFilesDir(),"远程","用户停止远程连接");
        boolean saved=context.getSharedPreferences("remote",0).edit().putBoolean("resumeRequested",false).commit();
        OperationSpan trace=OperationSpan.follow("远程","停止远程连接");RemoteService current=owner;if(current!=null){if(current.stopTrace!=null)current.stopTrace.finish(OperationLog.Result.CANCELLED);current.stopSaved=saved;current.stopTrace=trace;FrpcSupervisor task=current.session;current.stopChild();if(task==null)trace.finish(saved?OperationLog.Result.SUCCEEDED:OperationLog.Result.FAILED);}else trace.finish(saved?OperationLog.Result.SUCCEEDED:OperationLog.Result.FAILED);
        status=saved?"已停止":"已停止，但设置未保存，请重新打开后检查";
        context.stopService(new Intent(context,RemoteService.class));
    }
    static synchronized void startPrepared(Context context,long ticket){
        if(RemoteStartController.gate.current(ticket)&&RuntimeSettings.runningAllowed(context))start(context);
    }
    static boolean restore(Context context,boolean rootChecked)throws IOException {return RemoteRestoreController.restore(context,rootChecked);}
    static synchronized boolean restorationConfirmed(Context context) {
        SharedPreferences prefs=context.getSharedPreferences("remote",0);
        if(manuallyStopped||!prefs.getBoolean("resumeRequested",false))return true;
        RemoteService service=owner;
        if(!running||!connected||service==null)return false;
        if(prefs.getInt("mode",0)!=0)return true;
        RemoteChannelStatus channels=service.registrations;
        return !adbWaiting&&!webWaiting&&channels!=null&&channels.allRegistered();
    }
    static boolean stoppedByUser(){return manuallyStopped;}
    static synchronized void restorationState(boolean waiting,boolean webPending){adbWaiting=waiting;webWaiting=webPending;if(connected)status=connectedStatus();}
    static boolean hasConsoleBridge(){RemoteService current=owner;RemoteConsoleBridge bridge=current==null?null:current.consoleBridge;return bridge!=null&&bridge.available()&&!manuallyStopped;}
    static synchronized void refreshWebState(){RemoteService current=owner;if(!running||manuallyStopped||current==null)return;SharedPreferences prefs=current.getSharedPreferences("remote",0);if(prefs.getInt("mode",0)!=0||!prefs.getBoolean("console",true))return;webWaiting=!hasConsoleBridge()||ConsoleService.server==null;if(connected)status=connectedStatus();}
    private static String connectedStatus(){
        RemoteService service=owner;
        RemoteChannelStatus channels=service==null?null:service.registrations;
        if(channels!=null)return channels.describe(webWaiting,adbWaiting);
        if(adbWaiting&&webWaiting)return "服务器已连接；网页和 ADB 尚未就绪";if(adbWaiting)return "服务器已连接；ADB 尚未就绪";if(webWaiting)return "服务器已连接；网页回传尚未就绪";return "已连接服务器，等待通道就绪";
    }
    static void refreshAdbState(){
        RemoteService service=owner;
        if(service==null||!running||manuallyStopped)return;
        FrpcSupervisor task=service.session;
        RemoteChannelStatus channels=service.registrations;
        if(task==null||channels==null||!channels.adbSelected())return;
        // Run the loopback handshake off the service lock so stop can proceed immediately.
        boolean waiting=!LocalAdb.available();
        synchronized(RemoteService.class){
            if(manuallyStopped||!service.current(task)||service.registrations!=channels||adbWaiting==waiting)return;
            adbWaiting=waiting;
            if(connected)status=connectedStatus();
            AppLog.record(service.getFilesDir(),"远程",waiting?"ADB 通道的本机连接未就绪":"ADB 通道的本机连接已恢复");
        }
    }
    private void closeConsoleBridge(){synchronized(bridgeLock){RemoteConsoleBridge old=consoleBridge;consoleBridge=null;if(old!=null)old.close();}}
    private void stopChild(){restartPending=false;FrpcSupervisor current=session;if(current!=null)current.stop();closeConsoleBridge();}
    private boolean current(FrpcSupervisor task){return owner==this&&!destroyed&&session==task&&!task.stopped();}
    private synchronized void append(FrpcSupervisor task,String line){
        if(!current(task))return;
        String clean=line.replaceAll("\u001B\\[[;\\d]*m","");

        RemoteNetworkReason.ConnectionEvent event=RemoteNetworkReason.connectionEvent(clean,connected);
        if(event==RemoteNetworkReason.ConnectionEvent.LOGIN){lastDialFailure="";if(registrations!=null)registrations.reset();if(loginTrace!=null)loginTrace.finish(OperationLog.Result.SUCCEEDED);if(!connected)AppLog.record(getFilesDir(),"远程","已连接服务器");connected=true;status=connectedStatus();}
        if(event==RemoteNetworkReason.ConnectionEvent.RECONNECT){if(connected||!status.equals("正在重连，请检查网络与服务器配置"))AppLog.record(getFilesDir(),"远程","连接中断，正在重连");connected=false;status="正在重连，请检查网络与服务器配置";}
        if(connected&&registrations!=null){
            String changed=registrations.observe(clean);
            if(changed!=null){status=connectedStatus();AppLog.record(getFilesDir(),"远程",changed);}
        }
        String target=RemoteNetworkReason.unreachableTarget(clean);
        if(target!=null){
            java.util.List<String> labels=routesAtFailure(target);
            String snapshot=labels.toString();
            if(!snapshot.equals(lastDialFailure)){
                for(String label:labels) AppLog.record(getFilesDir(),"网络",label);
                lastDialFailure=snapshot;
            }
        }

    }
    private java.util.List<String> routesAtFailure(String target) {
        String prefix = "远程网络不可达 · ";
        try {
            if (manager == null) return java.util.Collections.singletonList(prefix + "无法读取网络状态");
            Network network = manager.getActiveNetwork();
            int family = target.contains(":") ? android.system.OsConstants.AF_INET6 : android.system.OsConstants.AF_INET;
            java.net.InetAddress address = android.system.Os.inet_pton(family, target);
            java.util.List<String> labels = new java.util.ArrayList<>();
            String primary = network == null ? missingDefaultNetwork() :
                    transportName(manager.getNetworkCapabilities(network)) + " · " +
                    matchingRoute(manager.getLinkProperties(network), address);
            labels.add(prefix + primary);
            labels.addAll(otherCellularRoutes(network, address));
            if (!java.util.Objects.equals(network, manager.getActiveNetwork()))
                return java.util.Collections.singletonList(prefix + "读取时网络已切换");
            return labels;
        } catch (RuntimeException unavailable) {
            return java.util.Collections.singletonList(prefix + "无法读取网络状态");
        }
    }
    private String missingDefaultNetwork() {
        // Android 9 can hide a default network from this UID while its radio stays connected.
        try {
            NetworkInfo info = manager.getActiveNetworkInfo();
            if (info != null && info.getDetailedState() == NetworkInfo.DetailedState.BLOCKED)
                return "系统报告星匣联网受限";
        } catch (RuntimeException unavailable) {
            // The first query already established that this app received no default network.
        }
        return "星匣未取得默认网络";
    }
    private java.util.Set<String> otherCellularRoutes(Network primary, java.net.InetAddress target) {
        String prefix = primary == null ? "可见蜂窝 · " : "非默认蜂窝 · ";
        java.util.Set<String> labels = new java.util.TreeSet<>();
        try {
            for (Network candidate : manager.getAllNetworks()) {
                if (candidate.equals(primary)) continue;
                NetworkCapabilities caps = manager.getNetworkCapabilities(candidate);
                if (caps == null) {
                    labels.add(prefix + "部分网络状态未知");
                    continue;
                }
                if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
                String state;
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) state = "无互联网能力";
                else if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)) state = "受限网络";
                else if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) state = "系统已验证";
                else state = "系统未验证";
                labels.add(prefix + state + " · " + matchingRoute(manager.getLinkProperties(candidate), target));
            }
            if (labels.isEmpty()) labels.add(prefix + "未发现");
        } catch (RuntimeException unavailable) {
            labels.add(prefix + "部分网络状态未知");
        }
        return labels;
    }
    private static String matchingRoute(LinkProperties link, java.net.InetAddress target) {
        if (link == null || target == null) return "路由未知";
        for (RouteInfo entry : link.getRoutes())
            if (entry.matches(target)) return "系统列有匹配路由";
        return "系统未列出匹配路由";
    }
    private static String transportName(NetworkCapabilities capabilities) {
        if (capabilities == null) return "网络类型未知";
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return "VPN";
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "Wi-Fi";
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "有线网络";
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "蜂窝网络";
        return "其他网络";
    }
    @Override public void onCreate(){
        super.onCreate();owner=this;
        NotificationManager notifications=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        notifications.createNotificationChannel(new NotificationChannel("starbox-remote","星匣远程连接",NotificationManager.IMPORTANCE_LOW));
        startForeground(22,new Notification.Builder(this,"starbox-remote").setSmallIcon(getApplicationInfo().icon).setContentTitle("E02星匣 · 远程").setContentText("远程连接正在运行").setOngoing(true).setContentIntent(PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT)).addAction(0,"停止远程",PendingIntent.getService(this,0,new Intent(this,RemoteService.class).setAction("stop"),PendingIntent.FLAG_UPDATE_CURRENT)).build());
        manager=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
        Network initial=manager==null?null:manager.getActiveNetwork();
        LinkProperties initialLink=initial==null?null:manager.getLinkProperties(initial);
        defaultDns=initialLink==null?null:initialLink.getDnsServers();
        networkKey=networkKey(initial,initialLink);
        callback=new ConnectivityManager.NetworkCallback(){
            private Network validated;
            @Override public void onCapabilitiesChanged(Network network,NetworkCapabilities caps){
                if(!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)){
                    validated=null;
                    return;
                }
                if(network.equals(validated))return;
                validated=network;
                FrpcSupervisor task=session;
                if(task!=null)task.networkValidated();
            }
            // Android 9 follows availability with the new default network's link properties.
            @Override public void onLinkPropertiesChanged(Network network,LinkProperties properties){
                networkChanged(network,properties);
            }
            @Override public void onLost(Network network){
                validated=null;
                networkChanged(null,null);
            }
        };
        try{if(manager!=null)manager.registerDefaultNetworkCallback(callback);}catch(RuntimeException denied){callback=null;}
    }
    private static String networkKey(Network network,LinkProperties properties){
        return RemoteNetworkKey.create(String.valueOf(network),properties==null?null:properties.getInterfaceName(),properties==null?null:properties.getDnsServers(),properties==null?null:properties.getLinkAddresses(),properties==null?null:properties.getRoutes());
    }
    private synchronized void networkChanged(Network network,LinkProperties properties){
        defaultDns=properties==null?null:properties.getDnsServers();
        String key=networkKey(network,properties);
        if(destroyed||key.equals(networkKey))return;String reason=RemoteNetworkReason.changed(networkKey,key);networkKey=key;
        FrpcSupervisor task=session;if(task==null||task.stopped())return;
        AppLog.record(getFilesDir(),"网络",reason);
        connected=false;status="网络已变化，正在重新连接…";task.networkChanged();
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        latestStartId=id;
        if(intent!=null&&"stop".equals(intent.getAction())){stop(this);return START_NOT_STICKY;}
        if(!wanted()){stopChild();stopSelfResult(id);return START_NOT_STICKY;}
        if(session!=null){if(session.stopped())restartPending=true;return START_NOT_STICKY;}
        begin();return START_NOT_STICKY;
    }
    private boolean wanted(){return !destroyed&&!manuallyStopped&&RiskNotice.accepted(this)&&RuntimeSettings.runningAllowed(this)&&getSharedPreferences("remote",0).getBoolean("resumeRequested",false);}
    private void begin(){
        lastDialFailure="";
        OperationLog.ensure(getFilesDir());loginTrace=new OperationSpan("远程","服务器登录");FrpcSupervisor task=new FrpcSupervisor();session=task;running=true;connected=false;restartPending=false;
        status="正在检查配置并启动远程连接…";
        AppLog.record(getFilesDir(),"远程","开始运行远程服务");
        startForegroundService(new Intent(this,ConsoleService.class));
        new Thread(()->runClient(task),"starbox-frpc").start();
    }
    private void runClient(FrpcSupervisor task){
        try{synchronized(CLIENT_LOCK){
            if(!current(task))return;
            SharedPreferences remote=getSharedPreferences("remote",0);String saved=remote.getString("config","");
            registrations=remote.getInt("mode",0)==0?new RemoteChannelStatus(
                    remote.getBoolean("console",true),remote.getBoolean("adb",false)):null;
            if(saved.trim().isEmpty())throw new IOException("请先保存远程配置");
            File folder=new File(getFilesDir(),"frpc");if(!folder.exists()&&!folder.mkdirs())throw new IOException("无法创建远程连接所需目录");
            String arch=null;for(String abi:Build.SUPPORTED_ABIS){if(abi.equals("arm64-v8a")){arch="arm64";break;}if(abi.startsWith("armeabi"))arch="arm";}
            if(arch==null)throw new IOException("当前设备不支持内置远程连接组件");
            File executable=new File(folder,"frpc");
            try(InputStream input=getAssets().open("frpc/"+arch+"/frpc");FileOutputStream output=new FileOutputStream(executable)){
                byte[] buffer=new byte[65536];int count;while((count=input.read(buffer))!=-1){if(!current(task))return;output.write(buffer,0,count);}
            }
            if(!executable.setExecutable(true,true))throw new IOException("无法启动远程连接组件，请检查应用权限");
            String generated=saved;
            if(remote.getInt("mode",0)==0&&remote.getBoolean("console",true)){
                boolean adb=remote.getBoolean("adb",false);int webPort=0;
                try{
                    RemoteConsoleBridge opened=RemoteConsoleBridge.open(socket->{ConsoleServer target=ConsoleService.server;return target!=null&&target.acceptRemote(socket);});
                    synchronized(bridgeLock){if(!current(task)){opened.close();return;}consoleBridge=opened;webPort=opened.port();}
                }catch(IOException|SecurityException unavailable){if(!adb)throw unavailable;AppLog.record(getFilesDir(),"远程","网页回传暂不可用，继续连接 ADB");}
                generated=RemoteConfig.client(remote.getString("host",""),RemoteConfig.port(remote.getString("port","7000")),remote.getString("token",""),remote.getString("secret",""),"127.0.0.1",webPort==0?8875:webPort,webPort!=0,adb,remote.getString("user",""));
                synchronized(RemoteService.class){if(current(task)){webWaiting=webPort==0||ConsoleService.server==null;if(connected)status=connectedStatus();}}
            }
            final String original=generated;
            String type=remote.getInt("mode",0)==0?"toml":remote.getString("format","toml");
            if(!type.matches("toml|yaml|json"))throw new IOException("配置格式不支持");
            File file=new File(folder,"frpc."+type);
            task.run(new FrpcSupervisor.Driver(){
                public void prepare()throws IOException {
                    String config=callback==null?RemoteDns.adapt(RemoteService.this,original,type):
                            RemoteDns.adaptServers(defaultDns,original,type);
                    try(FileOutputStream output=new FileOutputStream(file)){output.write(config.getBytes("UTF-8"));}
                }
                public Process launch(boolean verify)throws IOException {
                    java.util.List<String> command=new java.util.ArrayList<>();command.add(executable.getAbsolutePath());
                    if(verify)command.add("verify");command.add("-c");command.add(file.getAbsolutePath());
                    return new ProcessBuilder(command).directory(folder).redirectErrorStream(true).start();
                }
                public void line(String line){append(task,line);}
                public void connecting(){
                    if(!current(task))return;connected=false;status="远程连接已启动，正在连接服务器…";
                    if(ConsoleService.server!=null)ConsoleService.server.setRemoteOrigin(getSharedPreferences("remote",0).getString("origin","http://127.0.0.1:8875"));
                }
                public void retry(int exit,long delayMillis){
                    if(!current(task))return;connected=false;
                    AppLog.record(getFilesDir(),"远程",OperationLabels.remoteProcessExit(exit));
                    status="远程连接中断，"+(delayMillis/1000)+"秒后重试";
                    append(task,"远程连接已停止（"+exit+"），"+(delayMillis/1000)+"秒后重试");
                }
            });
        }}catch(Exception failure){
            if(current(task)){if(loginTrace!=null)loginTrace.finish(OperationLog.Result.FAILED);connected=false;status="远程启动失败："+UserMessages.explain(failure);}
            if(failure instanceof InterruptedException)Thread.currentThread().interrupt();
        }finally{task.stop();closeConsoleBridge();OperationSpan end=stopTrace;if(end!=null)end.finish(task.quiescent()&&stopSaved?OperationLog.Result.SUCCEEDED:OperationLog.Result.FAILED);main.post(()->finished(task));}
    }
    private void finished(FrpcSupervisor task){
        if(owner!=this||destroyed||session!=task)return;
        session=null;running=false;connected=false;
        if(restartPending&&wanted()){begin();return;}
        if(ConsoleService.server!=null)ConsoleService.server.setRemoteAuthority(null);
        stopSelfResult(latestStartId);
    }
    @Override public void onDestroy(){
        destroyed=true;stopChild();if(loginTrace!=null)loginTrace.finish(manuallyStopped?OperationLog.Result.CANCELLED:OperationLog.Result.UNKNOWN);
        if(manager!=null&&callback!=null)try{manager.unregisterNetworkCallback(callback);}catch(RuntimeException ignored){}
        if(owner==this){running=false;connected=false;if(ConsoleService.server!=null)ConsoleService.server.setRemoteAuthority(null);owner=null;}
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
