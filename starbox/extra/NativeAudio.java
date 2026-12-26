package com.e02.starbox.preview;
/** Optional AAudio backend. Never changes backend automatically after an error. */
public final class NativeAudio implements AutoCloseable {
 static final int INPUT_PERFORMANCE_INDEX = 32;
 static final int INPUT_BURST_INDEX = 33;
 static final int INPUT_PENDING_INDEX = 34;
 static final int OUTPUT_PENDING_INDEX = 35;
 static final int TIMING_INPUT_FRAME_INDEX = 36;
 static final int TIMING_OUTPUT_FRAME_INDEX = 37;
 static final int TIMING_READ_INDEX = 38;
 static final int TIMING_WRITTEN_INDEX = 39;
 static final int STARTUP_DISCARDED_INDEX = 40;
 private static final boolean AVAILABLE;static{boolean ok;try{System.loadLibrary("starbox_audio");ok=true;}catch(LinkageError e){ok=false;}AVAILABLE=ok;}private long handle;
 public static boolean available(){return AVAILABLE;}public static int selfTest(){return AVAILABLE?nativeSelfTest():-1;}
 public NativeAudio(int device){if(!AVAILABLE)throw new IllegalStateException("原生音频组件不可用，请选择标准通路");handle=nativeOpen(device);if(handle==0)throw new IllegalStateException("原生音频初始化失败（"+nativeLastError()+"），请手动选择标准通路");}
 public synchronized long[] snapshot(){return snapshot(false);}public synchronized long[] snapshot(boolean timestamp){if(handle==0)throw new IllegalStateException("原生音频已停止");return nativeSnapshot(handle,timestamp);}
 public synchronized void gain(float value){if(handle!=0)nativeGain(handle,Math.round(AudioPcm.safeGain(value)*1000));}
 public synchronized void startOutput() {
  if (handle == 0 || nativeStartOutput(handle) != 0) {
   throw new IllegalStateException("音响未能启动，请重试");
  }
 }
 public synchronized boolean startInputIfReady() {
  int result = handle == 0 ? -1 : nativeStartInputIfReady(handle);
  if (result < 0) throw new IllegalStateException("原生音频未能启动，请重试");
  return result == 0;
 }
 public synchronized void stop(){if(handle!=0)nativeStop(handle);}public synchronized void close(){if(handle!=0){long h=handle;handle=0;nativeClose(h);}}
 private static native int nativeStartOutput(long handle);
 private static native int nativeStartInputIfReady(long handle);
 private static native long nativeOpen(int device);private static native int nativeLastError();private static native void nativeStop(long h);private static native void nativeClose(long h);private static native void nativeGain(long h,int gain);private static native long[] nativeSnapshot(long h,boolean timestamp);private static native int nativeSelfTest();
}
