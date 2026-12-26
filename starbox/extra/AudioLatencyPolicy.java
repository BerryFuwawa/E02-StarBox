package com.e02.starbox.preview;
/** Bounded, latest-audio-first policy. These counters do not measure acoustic latency. */
public final class AudioLatencyPolicy {
 public static final int MAX_DRAIN_READS=8,WRITE_WAIT_MS=12,STATUS_INTERVAL_MS=250;
 public static int processingFrames(int rate,int nativeBurst){if(rate<8000||rate>96000||nativeBurst<1)throw new IllegalArgumentException();return Math.min(nativeBurst,Math.max(64,rate/100));}
 public static int desiredOutputFrames(int rate,int nativeBurst){if(rate<8000||rate>96000||nativeBurst<1)throw new IllegalArgumentException();return Math.max(processingFrames(rate,nativeBurst)*2,nativeBurst*2);}
 public static double millis(long frames,int rate){if(frames<0||rate<=0)throw new IllegalArgumentException();return frames*1000.0/rate;}
 public static boolean writeExpired(long startedMs,long nowMs){return nowMs>=startedMs&&nowMs-startedMs>=WRITE_WAIT_MS;}
 public static int writeBudgetMillis(int rate,int nativeBurst){if(rate<8000||rate>96000||nativeBurst<1)throw new IllegalArgumentException();return Math.min(60,Math.max(WRITE_WAIT_MS,(int)Math.ceil(nativeBurst*1000.0/rate)+2));}
 public static boolean writeExpired(long startedMs,long nowMs,int rate,int nativeBurst){return nowMs>=startedMs&&nowMs-startedMs>=writeBudgetMillis(rate,nativeBurst);}
 // Two queued blocks and the block being written share the application delay limit.
 public static int splitBlockBudgetMillis(int rate,int burst){return Math.max(60,3*writeBudgetMillis(rate,burst));}
 public static boolean splitBlockExpired(long readAtNanos,long nowNanos,long budgetNanos){return nowNanos-readAtNanos>=budgetNanos;}
 public static boolean staleInput(long capturedFrames,long readFrames,int nativeBurst){return capturedFrames>=readFrames&&nativeBurst>0&&capturedFrames-readFrames>nativeBurst*2L;}
 private long wraps,lastHead,totalWritten,captureOffset;private boolean hasHead;
 public boolean staleCapture(long capturedFrames,long readFrames,int nativeBurst){return capturedFrames>=captureOffset&&staleInput(capturedFrames-captureOffset,readFrames,nativeBurst);}
 public long inputPending(long capturedFrames,long readFrames){return Math.max(0,capturedFrames-captureOffset-readFrames);}
 public long capturePosition(long readFrames){return readFrames+captureOffset;}
 public void captureEmpty(long capturedFrames,long readFrames){if(capturedFrames>=0&&capturedFrames-readFrames>captureOffset)captureOffset=capturedFrames-readFrames;}
 public void written(int frames){if(frames<0)throw new IllegalArgumentException();totalWritten+=frames;}
 public long queued(int rawHead){long head=Integer.toUnsignedLong(rawHead);if(hasHead&&head<lastHead){if(lastHead-head>0x80000000L)wraps+=0x100000000L;else{wraps=0;totalWritten=head;}}lastHead=head;hasHead=true;return Math.max(0,totalWritten-wraps-head);}
}
