package com.e02.starbox.preview;
import android.content.*;import android.media.*;import android.media.audiofx.*;import android.os.*;import org.json.*;import java.io.*;import java.util.concurrent.*;
import com.e02.rootconsole.OperationLog;
import com.e02.rootconsole.OperationSpan;
/** Manual monitor. Android inspection and JSON never run on the PCM thread. */
public final class AudioLoop implements AutoCloseable {
 public volatile String state="未启动",detail="声音可能存在延迟";public volatile int level;public volatile float gain=.10f;
 private final Context context;private final AudioManager manager;private final MediaAudioFocus focus;private volatile boolean running;private Thread thread;private volatile Session active;private long epoch;
 private final ExecutorService stops=Executors.newSingleThreadExecutor(r->new Thread(r,"starbox-audio-stop"));
 private static final String STOPPED = "已停止喊麦";
 private static final String LATE_PCM = "声音积压，喊麦已停止，请重新开始";
 private static final class Session {
  final Object io=new Object(),playbackGate=new Object();final long epoch,started=SystemClock.elapsedRealtime();final AudioHealth health=new AudioHealth(started);final AudioSignalStats signal=new AudioSignalStats();final AudioProgressGuard progress=new AudioProgressGuard();
  final ScheduledExecutorService monitor=Executors.newSingleThreadScheduledExecutor(r->new Thread(r,"starbox-audio-inspect"));final String mode;
  final CaptureRouteEvidence captureRoute = new CaptureRouteEvidence();
  final OperationSpan operation = OperationSpan.follow("媒体", "开始喊麦");
  volatile boolean stop,closed,played,latePcmStop;volatile String reason="",input="待检测",output="待检测",phase="STARTING";
  AudioRecord capture;AudioTrack playback;NativeAudio nativeAudio;AcousticEchoCanceler echo;AudioDeviceCallback callback;
  int rate,chunk,burst,inFrames,outFrames,capacity,requested,resize,performance,inSession,outSession,inputDevice,outputDevice,underruns,previousIn,previousOut,nativeError,nativeSharing;boolean aec;
  int nativeInputPerformance = -1, nativeInputBurst;
  long nativeQueueSamples, nativeInputQueueSamples, nativeOutputQueueSamples;
  long nativeInputPendingTotal, nativeOutputPendingTotal;
  volatile long inputFrames,outputFrames,pairVersion,pairIn=-1,pairOut=-1,pairReadAt,pairWriterAt,pairWrittenAt,readErrors,writeErrors;volatile int peak;volatile boolean nonZero;
  long nativeStarves,nativeOverflows,nativeInputXruns,startupDiscarded,lastInputSeen,lastProgress;AudioTiming timing;AudioBlockQueue queue;volatile Exception writerFailure;volatile JSONObject snapshot=new JSONObject();
  final AudioTiming.NativeStages nativeStages;
  Session(long e,String m){epoch=e;mode=m;nativeStages=m.equals("native")?new AudioTiming.NativeStages():null;}
 }
 public AudioLoop(Context c){context=c.getApplicationContext();manager=(AudioManager)c.getSystemService(Context.AUDIO_SERVICE);focus=MediaAudioFocus.get(c);}
 public String mode(){return context.getSharedPreferences("audio-options",0).getString("mode","java80");}
 public boolean compactAllowed(){return true;}
 public synchronized void mode(String mode)throws IOException{if(running||thread!=null&&thread.isAlive())throw new IllegalStateException("请先停止喊麦，再切换模式");if(!mode.equals("java80")&&!mode.equals("java40")&&!mode.equals("java40split")&&!mode.equals("native"))throw new IllegalArgumentException("不支持此音频模式");if(mode.equals("native")&&!NativeAudio.available())throw new IllegalStateException("原生音频组件不可用");if(!context.getSharedPreferences("audio-options",0).edit().putString("mode",mode).commit())throw new IOException("设置未保存，请重试");detail="已选择，点击开始喊麦即可使用";}
 public synchronized void start(){if(running)return;if(thread!=null&&thread.isAlive())throw new IllegalStateException("正在释放音频，请稍后重试");if(manager.getMode()!=AudioManager.MODE_NORMAL)throw new IllegalStateException("通话或通信期间不能启动");gain=.10f;level=0;final long ticket=++epoch;if(!focus.acquire(this,()->{synchronized(AudioLoop.this){if(epoch==ticket)stop("音频使用权已变化，喊麦停止");}}))throw new IllegalStateException("未获得音频使用权");Session s=new Session(ticket,mode());active=s;running=true;state="正在准备音频";detail="正在核对麦克风、音响与回声抑制";thread=new Thread(()->run(s),"starbox-microphone");thread.start();}
 private static String device(AudioDeviceInfo d){return d==null?"路由尚未确认":"类型 "+d.getType()+" · "+d.getProductName();}
 private void run(Session s){try{
  android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
  AudioDeviceInfo builtin=null;for(AudioDeviceInfo d:manager.getDevices(AudioManager.GET_DEVICES_INPUTS))if(d.getType()==AudioDeviceInfo.TYPE_BUILTIN_MIC){builtin=d;break;}if(builtin==null)throw new IllegalStateException("系统未向应用提供原车麦克风");s.inputDevice=builtin.getId();
  if(s.mode.equals("native")){
   s.nativeAudio=new NativeAudio(builtin.getId());long[] info=s.nativeAudio.snapshot();s.rate=(int)info[0];s.inSession=(int)info[4];s.outSession=(int)info[5];s.burst=(int)info[7];s.chunk=s.burst;
    readNativeInputCadence(s, info);
   attachEcho(s,true);
   if (s.stop) return;
   s.timing = new AudioTiming(s.rate);
   s.nativeAudio.gain(gain);
   s.nativeAudio.startOutput();
   long outputDeadline = SystemClock.elapsedRealtime() + 1000;
   while (!s.stop && SystemClock.elapsedRealtime() < outputDeadline) {
    if (s.nativeAudio.startInputIfReady()) {
     s.played = true;
     break;
    }
    Thread.sleep(5);
   }
   if (s.stop) return;
   if (!s.played) throw new IllegalStateException("音响准备超时，请重试");
   monitor(s);
   while (!s.stop) Thread.sleep(20);
  }else{
   s.rate=AudioPcm.sampleRate(manager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE));s.burst=AudioPcm.burstFrames(manager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER),s.rate);s.chunk=AudioLatencyPolicy.processingFrames(s.rate,s.burst);s.timing=new AudioTiming(s.rate);
   int minIn=AudioRecord.getMinBufferSize(s.rate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT),minOut=AudioTrack.getMinBufferSize(s.rate,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT);if(minIn<=0||minOut<=0)throw new IllegalStateException("不支持当前音频格式");
   s.capture=new AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC).setAudioFormat(new AudioFormat.Builder().setSampleRate(s.rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()).setBufferSizeInBytes(Math.max(minIn,s.chunk*4)).build();
   s.playback=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()).setAudioFormat(new AudioFormat.Builder().setSampleRate(s.rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()).setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(Math.max(minOut,s.chunk*4)).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build();
   if(s.capture.getState()!=AudioRecord.STATE_INITIALIZED||s.playback.getState()!=AudioTrack.STATE_INITIALIZED)throw new IllegalStateException("音频初始化失败");if(!s.capture.setPreferredDevice(builtin))throw new IllegalStateException("无法选择原车麦克风");
   s.inSession=s.capture.getAudioSessionId();s.outSession=s.playback.getAudioSessionId();s.inFrames=s.capture.getBufferSizeInFrames();s.capacity=s.playback.getBufferCapacityInFrames();s.requested=s.mode.startsWith("java40")?s.burst:AudioLatencyPolicy.desiredOutputFrames(s.rate,s.burst);s.resize=s.playback.setBufferSizeInFrames(s.requested);s.outFrames=s.playback.getBufferSizeInFrames();s.performance=s.playback.getPerformanceMode();attachEcho(s,true);
   if(s.stop)return;s.capture.startRecording();if(s.capture.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IllegalStateException("麦克风未开始采集");monitor(s);if(s.mode.equals("java40split"))pcmSplit(s);else pcm(s);
  }
 }catch(Exception e){if(!s.stop){s.reason=e instanceof SecurityException?"需要麦克风权限":e.getMessage()==null?"音频启动失败":e.getMessage();state="音频不可用";detail=s.reason;}}
 finally{s.stop=true;s.monitor.shutdownNow();if(s.callback!=null)try{manager.unregisterAudioDeviceCallback(s.callback);}catch(Exception ignored){}
  synchronized(s.io){s.closed=true;pausePcmOutput(s);if(s.capture!=null)try{s.capture.stop();}catch(Exception ignored){}if(s.nativeAudio!=null)s.nativeAudio.close();if(s.echo!=null)try{s.echo.release();}catch(Exception ignored){}if(s.capture!=null)s.capture.release();if(s.playback!=null)s.playback.release();}
  recordSession(s);s.health.stop();s.phase="STOPPED";s.snapshot=json(s);
  OperationLog.Result result = s.played ? OperationLog.Result.SUCCEEDED : OperationLog.Result.CANCELLED;
  if (!s.reason.isEmpty() && !STOPPED.equals(s.reason)) result = OperationLog.Result.FAILED;
  s.operation.finish(result);
  synchronized(this){if(active==s){running=false;level=0;if(!state.equals("音频不可用"))state="已停止";if(!s.reason.isEmpty())detail=s.reason;}}focus.release(this);
 }}
 private void monitor(Session s){s.lastProgress=SystemClock.elapsedRealtime();s.monitor.scheduleWithFixedDelay(()->inspect(s),0,AudioHealth.HEALTH_MS,TimeUnit.MILLISECONDS);}
 private void attachEcho(Session s,boolean required){if(AcousticEchoCanceler.isAvailable()&&s.inSession>0)try{s.echo=AcousticEchoCanceler.create(s.inSession);if(s.echo!=null)s.aec=s.echo.setEnabled(true)==0&&s.echo.getEnabled();}catch(RuntimeException ignored){}if(required&&!s.aec)throw new IllegalStateException("当前通路未能启用回声抑制，已取消启动，请检查后重试");s.callback=new AudioDeviceCallback(){public void onAudioDevicesRemoved(AudioDeviceInfo[] ds){for(AudioDeviceInfo d:ds)if(d.getId()==s.inputDevice||s.outputDevice!=0&&d.getId()==s.outputDevice){requestStop(s,"音频设备已断开，喊麦停止");return;}}};manager.registerAudioDeviceCallback(s.callback,new Handler(Looper.getMainLooper()));}
  private static void readNativeInputCadence(Session session, long[] snapshot) {
   session.nativeInputPerformance = (int) snapshot[NativeAudio.INPUT_PERFORMANCE_INDEX];
   session.nativeInputBurst = (int) snapshot[NativeAudio.INPUT_BURST_INDEX];
   if(snapshot.length>NativeAudio.STARTUP_DISCARDED_INDEX)session.startupDiscarded=snapshot[NativeAudio.STARTUP_DISCARDED_INDEX];
  }
 private void pcm(Session s)throws Exception{short[] samples=new short[s.chunk];long written=0;int primed=0;final int startFrames=Math.min(s.burst,Math.max(s.chunk,s.outFrames));
  while(!s.stop){int count=s.capture.read(samples,0,samples.length,AudioRecord.READ_BLOCKING);long readAt=System.nanoTime();if(s.stop)break;if(count<0){s.readErrors++;throw new IllegalStateException("麦克风读取失败（"+count+"）");}if(count==0){Thread.sleep(1);continue;}s.signal.input(samples,count);s.inputFrames=s.signal.inputFrames;s.nonZero=s.signal.nonZero;s.peak=s.signal.maximumPeak;level=AudioPcm.process(samples,count,gain,SystemClock.elapsedRealtime()-s.started);
   int offset=0;long began=SystemClock.elapsedRealtime();while(offset<count&&!s.stop){int n=s.playback.write(samples,offset,count-offset,AudioTrack.WRITE_NON_BLOCKING);if(n<0){s.writeErrors++;throw new IllegalStateException("音响写入失败（"+n+"）");}if(n==0){if(AudioLatencyPolicy.writeExpired(began,SystemClock.elapsedRealtime(),s.rate,s.burst))throw new IllegalStateException("音响供数不稳定，喊麦已停止，请重新开始");Thread.sleep(1);}else{offset+=n;written+=n;s.outputFrames=written;primed+=n;}}
   long writtenAt=System.nanoTime();if(!s.played&&primed>=startFrames)startPcmOutput(s);if(offset==count)recordFramePair(s,s.inputFrames-1,written-1,readAt,0,writtenAt);
  }
 }
 private void pcmSplit(Session s) throws Exception {
  s.queue = new AudioBlockQueue(s.chunk);
  int budgetMillis = AudioLatencyPolicy.splitBlockBudgetMillis(s.rate, s.burst);
  Thread writer = new Thread(() -> writeSplitPcm(s), "starbox-audio-output");
  writer.start();
  short[] input = new short[s.chunk];
  try {
   while (!s.stop) {
    int count = s.capture.read(input, 0, input.length, AudioRecord.READ_BLOCKING);
    long readAt = System.nanoTime();
    if (s.stop) break;
    if (count < 0) {
     s.readErrors++;
     throw new IllegalStateException("麦克风读取失败");
    }
    if (count == 0) continue;
    s.signal.input(input, count);
    s.inputFrames = s.signal.inputFrames;
    s.nonZero = s.signal.nonZero;
    s.peak = s.signal.maximumPeak;
    level = AudioPcm.process(input, count, gain, SystemClock.elapsedRealtime() - s.started);
    if (!s.queue.put(input, count, s.inputFrames - 1, readAt, budgetMillis)) {
     if (s.stop) break;
     requestStop(s,LATE_PCM);
     break;
    }
   }
  } finally {
   s.stop = true;
   s.queue.close();
   writer.join(1500);
   if (writer.isAlive()) {
    writer.interrupt();
    writer.join(1500);
   }
   if (writer.isAlive()) throw new IllegalStateException("音响释放尚未完成，请等待后重试");
  }
  if (s.writerFailure != null) throw s.writerFailure;
 }

 private void writeSplitPcm(Session s) {
  android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
  AudioBlockQueue.Block block = new AudioBlockQueue.Block(s.chunk);
  long written = 0;
  long budgetNanos = TimeUnit.MILLISECONDS.toNanos(AudioLatencyPolicy.splitBlockBudgetMillis(s.rate, s.burst));
  int primed = 0;
  try {
   while (!s.stop) {
    int count = s.queue.take(block, 20);
    if (count < 0) break;
    if (count == 0) continue;
    long writerAt = System.nanoTime();
    int offset = 0;
    while (offset < count && !s.stop) {
     if (AudioLatencyPolicy.splitBlockExpired(block.readAt, System.nanoTime(), budgetNanos)) {
      requestStop(s,LATE_PCM);
      return;
     }
     int n = s.playback.write(block.samples, offset, count - offset, AudioTrack.WRITE_NON_BLOCKING);
     if (n < 0) {
      s.writeErrors++;
      throw new IllegalStateException("音响写入失败");
     }
     if (n == 0) {
      Thread.sleep(1);
     } else {
      offset += n;
      written += n;
      primed += n;
      s.outputFrames = written;
     }
    }
    if (offset == count) {
     recordFramePair(s, block.captureFrame, written - 1, block.readAt, writerAt, System.nanoTime());
    }
    if (!s.played && primed >= Math.min(s.burst, s.outFrames)) startPcmOutput(s);
   }
  } catch (Exception failed) {
   s.writerFailure = failed;
   requestStop(s, "音响供声中断，喊麦停止");
  } finally {
   s.queue.close();
  }
 }

 private static void startPcmOutput(Session s) {
  synchronized(s.playbackGate){if(!s.stop){s.playback.play();s.played=true;}}
 }

 private static void pausePcmOutput(Session s) {
  synchronized(s.playbackGate){
   if(s.playback!=null)try{s.playback.pause();s.playback.flush();}catch(IllegalStateException closed){}
  }
 }

 private static void recordFramePair(Session s, long captureFrame, long outputFrame, long readAt,
                                     long writerAt, long writtenAt) {
  s.pairVersion++;
  s.pairIn = captureFrame;
  s.pairOut = outputFrame;
  s.pairReadAt = readAt;
  s.pairWriterAt = writerAt;
  s.pairWrittenAt = writtenAt;
  s.pairVersion++;
 }
 private void inspect(Session s){if(s.stop||active!=s)return;try{synchronized(s.io){if(s.stop||s.closed)return;long now=SystemClock.elapsedRealtime();if(manager.getMode()!=AudioManager.MODE_NORMAL){requestStop(s,"通信功能已启动，喊麦停止");return;}int oldIn=s.previousIn,oldOut=s.previousOut;long[] n=null;
  boolean supplyInterrupted = false;
  if(s.nativeAudio!=null){
   s.nativeAudio.gain(gain);
   n=s.nativeAudio.snapshot(s.health.timestampDue(now));
   // Native counters are sampled before the error latch. On failure, take one
   // final counter sample after observing the latch, without a timestamp query.
   if(n[20]!=0)n=s.nativeAudio.snapshot(false);
    readNativeInputCadence(s, n);
   s.nativeError=(int)n[20];s.nativeSharing=(int)n[11];
   s.inFrames=(int)n[6];s.outFrames=(int)n[8];s.capacity=(int)n[9];
   s.requested=s.burst*2;s.resize=s.outFrames;s.performance=(int)n[10];
   s.inputFrames=n[12];s.outputFrames=n[13];s.peak=(int)n[15];s.nonZero=s.peak>0;
   supplyInterrupted = n[16] > s.nativeStarves || n[19] > s.nativeInputXruns;
   s.nativeStarves=n[16];s.nativeOverflows=n[17];s.nativeInputXruns=n[19];s.underruns=(int)Math.max(0,n[18]);
   s.previousIn=(int)n[28];s.previousOut=(int)n[29];s.outputDevice=s.previousOut;
   if(s.previousIn==s.inputDevice) s.input="原车麦克风";
   else if(s.previousIn>0) s.input="其他麦克风";
   else s.input="麦克风尚未确认";
   if(s.previousIn>0&&s.previousIn!=s.inputDevice){requestStop(s,"麦克风设备已变化，喊麦停止");return;}
   if(s.nativeError!=0){requestStop(s,"音频异常，已停止，请重新开始");return;}
   if(s.progress.stalled(now,n[13],s.outputFrames>0)){requestStop(s,"喊麦声音已中断，请重新开始");return;}
   s.output="原生共享输出";level=(int)(n[27]*100L/32768);
  }
  else{AudioDeviceInfo in=s.capture.getRoutedDevice(),out=s.playback.getRoutedDevice();s.input=device(in);s.output=device(out);s.previousIn=in==null?0:in.getId();s.previousOut=out==null?0:out.getId();s.outputDevice=s.previousOut;if(in!=null&&in.getType()!=AudioDeviceInfo.TYPE_BUILTIN_MIC){requestStop(s,"麦克风设备已变化，喊麦停止");return;}s.underruns=s.playback.getUnderrunCount();}
  if(s.inputFrames>0)s.captureRoute.sample(manager,s.inSession,now);
  if(s.inputFrames>s.lastInputSeen){s.lastInputSeen=s.inputFrames;s.lastProgress=now;}else if(now-s.lastProgress>3000){requestStop(s,"麦克风没有返回数据，喊麦停止，请重新开始");return;}
  boolean route=oldIn!=0&&oldIn!=s.previousIn||oldOut!=0&&oldOut!=s.previousOut;boolean disrupted=s.health.update(now,s.underruns,route||supplyInterrupted);if(disrupted)s.timing=new AudioTiming(s.rate);if(s.mode.startsWith("java40")&&s.progress.stalled(now,Integer.toUnsignedLong(s.playback.getPlaybackHeadPosition()),s.played)){requestStop(s,"音响输出已停止，请重新开始喊麦");return;}if(route){requestStop(s,"音频设备已变化，喊麦停止");return;}
  if(s.aec&&s.echo!=null&&!s.echo.getEnabled()){requestStop(s,"回声抑制已失效，喊麦停止");return;}s.phase=s.health.phase(now);state=s.played?(s.nonZero?"运行中":"等待声音"):"正在准备音频";
  if(s.health.timestampDue(now)&&s.played){s.health.timestampAttempt(now);timestamps(s,n,now);}
  detail=(s.health.stableUnderruns>0||s.nativeStarves>0?"声音可能断续 · ":"")+(s.mode.equals("native")?"原生模式":s.mode.equals("java40split")?"精简模式 · 连续供声":s.mode.equals("java40")?"精简模式":"标准模式")+" · 声音可能存在延迟";s.snapshot=json(s);
 }
 }catch(Exception e){if(!s.stop)requestStop(s,"音频状态检测失败，喊麦停止，请重新开始");}}
 private void timestamps(Session s,long[] n,long now){AudioTimestamp in=new AudioTimestamp(),out=new AudioTimestamp();long pi=-1,po=-1,readAt=0,writerAt=0,writtenAt=0;boolean valid;
  if(n!=null){recordNativeQueues(s,n);in.framePosition=n[21];in.nanoTime=n[22];out.framePosition=n[23];out.nanoTime=n[24];pi=n[31];po=n[30];valid=in.framePosition>=0&&out.framePosition>=0;}
  else{long version=s.pairVersion;if((version&1)!=0)return;pi=s.pairIn;po=s.pairOut;readAt=s.pairReadAt;writerAt=s.pairWriterAt;writtenAt=s.pairWrittenAt;if(version!=s.pairVersion)return;valid=s.capture.getTimestamp(in,AudioTimestamp.TIMEBASE_MONOTONIC)==AudioRecord.SUCCESS&&s.playback.getTimestamp(out);if(in.framePosition-s.inputFrames>s.inFrames)valid=false;}
  long sampled=System.nanoTime();
  if(n!=null&&n.length>NativeAudio.TIMING_WRITTEN_INDEX
          &&n[NativeAudio.TIMING_READ_INDEX]>0
          &&n[NativeAudio.TIMING_WRITTEN_INDEX]>=n[NativeAudio.TIMING_READ_INDEX]
          &&n[NativeAudio.TIMING_WRITTEN_INDEX]<=sampled
          &&sampled-n[NativeAudio.TIMING_READ_INDEX]<=2_000_000_000L){
   pi=n[NativeAudio.TIMING_INPUT_FRAME_INDEX];po=n[NativeAudio.TIMING_OUTPUT_FRAME_INDEX];
   readAt=n[NativeAudio.TIMING_READ_INDEX];writtenAt=n[NativeAudio.TIMING_WRITTEN_INDEX];
   if(s.nativeStages!=null&&s.health.stableCapture(now))
    s.nativeStages.sample(s.rate,pi,po,readAt,writtenAt,in.framePosition,in.nanoTime,out.framePosition,out.nanoTime,
            sampled,s.health.stableSupply(now));
  }
  if(!valid){s.health.invalidate(now);s.timing=new AudioTiming(s.rate);return;}
  if(s.health.accept(now,in.framePosition,in.nanoTime,out.framePosition,out.nanoTime)){
    long capture = AudioTiming.frameTime(pi,in.framePosition,in.nanoTime,s.rate,sampled);
    long present = AudioTiming.frameTime(po,out.framePosition,out.nanoTime,s.rate,sampled);
   s.timing.sample(pi,capture,po,present,readAt,writerAt,writtenAt,sampled);
  }
 }
 private static void recordNativeQueues(Session s,long[] snapshot){
  if(snapshot.length<=NativeAudio.OUTPUT_PENDING_INDEX)return;
  long inputPending=snapshot[NativeAudio.INPUT_PENDING_INDEX];
  long outputPending=snapshot[NativeAudio.OUTPUT_PENDING_INDEX];
  if(inputPending>=0){
   s.nativeInputQueueSamples++;
   s.nativeInputPendingTotal+=inputPending;
  }
  if(outputPending>=0){
   s.nativeOutputQueueSamples++;
   s.nativeOutputPendingTotal+=outputPending;
  }
  if(inputPending>=0&&outputPending>=0)s.nativeQueueSamples++;
 }
 private JSONObject json(Session s){JSONObject j=new JSONObject();try{
  j.put("captureRoute",s.captureRoute.report()).put("clientPid",android.os.Process.myPid()).put("clientUid",android.os.Process.myUid()).put("startedElapsedRealtimeMillis",s.started);
  j.put("routedInputDeviceId",s.previousIn);
  j.put("elapsedMillis",Math.max(0,SystemClock.elapsedRealtime()-s.started)).put("source","MIC").put("backend",s.mode).put("phase",s.phase).put("recordingSessionId",s.inSession).put("playbackSessionId",s.outSession).put("inputDeviceId",s.inputDevice).put("outputDeviceId",s.outputDevice).put("inputFrames",s.inputFrames).put("outputFrames",s.outputFrames).put("maximumInputPeak",s.peak).put("nonZeroInput",s.nonZero).put("signalStage",s.inputFrames==0?"NO_INPUT_FRAMES":!s.nonZero?"ZERO_INPUT":s.outputFrames==0?"NO_OUTPUT_FRAMES":"INPUT_AND_OUTPUT_PRESENT");
  j.put("sampleRate",s.rate).put("chunkFrames",s.chunk).put("nativeBurstFrames",s.burst).put("inputBufferFrames",s.inFrames).put("outputBufferFrames",s.outFrames).put("outputCapacityFrames",s.capacity).put("requestedOutputFrames",s.requested).put("outputBufferResizeResult",s.resize).put("processingBlockMillis",s.rate>0?AudioLatencyPolicy.millis(s.chunk,s.rate):0).put("effectiveOutputBufferMillis",s.rate>0?AudioLatencyPolicy.millis(s.outFrames,s.rate):0).put("lowLatencyAccepted",s.mode.equals("native")?s.performance==12:s.performance==AudioTrack.PERFORMANCE_MODE_LOW_LATENCY);
   if(s.nativeInputPerformance >= 0) j.put("nativeInputPerformanceMode", s.nativeInputPerformance);
   if(s.nativeInputBurst > 0) j.put("nativeInputBurstFrames", s.nativeInputBurst);
   if(s.nativeQueueSamples>0)j.put("nativeQueueSamples",s.nativeQueueSamples);
   if(s.nativeInputQueueSamples>0){
    j.put("nativeInputQueueSamples",s.nativeInputQueueSamples);
    j.put("nativeInputQueueMs",1000d*s.nativeInputPendingTotal/s.nativeInputQueueSamples/s.rate);
   }
   if(s.nativeOutputQueueSamples>0){
    j.put("nativeOutputQueueSamples",s.nativeOutputQueueSamples);
    j.put("nativeOutputQueueMs",1000d*s.nativeOutputPendingTotal/s.nativeOutputQueueSamples/s.rate);
   }
  if(s.queue!=null)j.put("latePcmStop",s.latePcmStop);
  if(s.queue!=null)j.put("queueHighWaterBlocks",s.queue.highWater).put("queueProducerWaits",s.queue.waits).put("queueConsumerStarves",s.queue.starves).put("queueMaximumMillis",s.chunk*2000.0/s.rate);j.put("nativeError",s.nativeError).put("nativeSharingMode",s.nativeSharing).put("underruns",s.underruns).put("steadyUnderruns",s.health.stableUnderruns).put("clockDisruptions",s.health.disruptions).put("uniqueTimestampPairs",s.health.uniquePairs).put("nativeCallbackStarves",s.nativeStarves).put("nativeRingOverflows",s.nativeOverflows).put("nativeInputXruns",s.nativeInputXruns).put("readErrors",s.readErrors).put("writeErrors",s.writeErrors).put("inputDiscardedFrames",s.startupDiscarded).put("outputDiscardedFrames",0).put("aecEnabled",s.aec).put("inputRoute",s.input).put("outputRoute",s.output).put("stopReason",s.reason).put("acousticLatencyMeasured",false);
  if(s.timing!=null){double[] t=s.timing.snapshot();j.put("frameworkTimingSamples",(long)t[0]).put("captureDeliveryEstimateMs",t[1]).put("outputPresentationEstimateMs",t[2]).put("frameworkPathEstimateMs",t[3]).put("frameworkStageSamples",(long)t[7]).put("appTransferEstimateMs",t[8]);
   if(s.mode.equals("java40split"))j.put("splitTimingSamples",(long)t[9]).put("splitHandoffEstimateMs",t[10]).put("splitWriteEstimateMs",t[11]);
  }
  if(s.nativeStages!=null){
   double[] t=s.nativeStages.snapshot();
   if(t[0]>0)j.put("nativeCaptureTimingSamples",(long)t[0]).put("nativeCaptureDeliveryMs",t[1]);
   if(t[2]>0)j.put("nativeRenderTimingSamples",(long)t[2]).put("nativeRenderProcessingMs",t[3]);
   if(t[4]>0)j.put("nativeOutputTimingSamples",(long)t[4]).put("nativeOutputPresentationMs",t[5]);
  }
   if (s.phase.equals("STOPPED") && s.played && s.inputFrames > 0 && s.outputFrames > 0) {
    j.put("listeningOperation", s.operation.id());
   }
  }catch(JSONException ignored){}return j;}
 private void requestStop(Session s,String reason){
  synchronized(s){
   if(active!=s||s.stop)return;
   s.reason=reason;s.latePcmStop=LATE_PCM.equals(reason);s.stop=true;running=false;state="正在停止";detail=reason;
  }
  stops.execute(()->{synchronized(s.io){
   if(s.closed)return;
   if(s.queue!=null)s.queue.close();
   pausePcmOutput(s);
   if(s.nativeAudio!=null)s.nativeAudio.stop();
   if(s.capture!=null)try{s.capture.stop();}catch(RuntimeException ignored){}
  }});
 }
 private synchronized void stop(String reason){Session s=active;if(s!=null)requestStop(s,reason);}public synchronized void close(){epoch++;stop(STOPPED);}public boolean running(){return running;}
 private void recordSession(Session s){try{Class.forName("com.e02.rootconsole.FeatureEventLog").getMethod("audio",Context.class,String.class,long.class,long.class,long.class,long.class,boolean.class,boolean.class).invoke(null,context,s.mode,SystemClock.elapsedRealtime()-s.started,(long)s.underruns,(long)s.readErrors,(long)s.writeErrors,s.aec,"音频不可用".equals(state));}catch(Exception ignored){}}
 static String modeLabel(String mode) {
  if (mode.equals("java40split")) return "精简模式 · 连续供声";
  if (mode.equals("java40")) return "精简模式";
  return mode.equals("native") ? "原生模式" : "标准模式";
 }

}
