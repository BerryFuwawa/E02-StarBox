// SPDX-License-Identifier: GPL-3.0-only
package com.e02.starbox.preview;
import android.media.*;import android.view.Surface;
import android.graphics.SurfaceTexture;
/** All decoder operations on one bounded worker, independent of touch and discovery. */
final class AirPlayVideo implements AutoCloseable {
 private static final long BACKPRESSURE_NANOS=java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
 private static final long INPUT_WAIT_US=20_000,FIRST_INPUT_NANOS=java.util.concurrent.TimeUnit.SECONDS.toNanos(1),RUNNING_INPUT_NANOS=java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(200),INPUT_RETRY_PAUSE_NANOS=java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(2);
 private final MirrorFrames frames=new MirrorFrames();private final Object lock=new Object();private final java.util.function.BiConsumer<Long,MirrorFailure> failed;private final Thread thread;
 private Surface requestedSurface,currentSurface;private int width=1280,height=720,frameRate=30,currentWidth,currentHeight;private boolean closed,reset,firstFrameQueued;private long session,receiverTicket;private MediaCodec codec;private final MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
 AirPlayVideo(java.util.function.LongConsumer failed){this((ticket,reason)->failed.accept(ticket));}
 AirPlayVideo(java.util.function.BiConsumer<Long,MirrorFailure> failed){this.failed=failed;thread=new Thread(this::run,"starbox-mirror-video");thread.start();}
 private boolean parked;
 private SurfaceTexture parkingTexture;
 private Surface parkingSurface;
 void background(){synchronized(lock){requestedSurface=null;parked=true;lock.notifyAll();}}
 void surface(Surface s){synchronized(lock){requestedSurface=s;parked=false;lock.notifyAll();}}
 void clearSurface(Surface s){synchronized(lock){if(s!=null&&requestedSurface==s){requestedSurface=null;parked=true;lock.notifyAll();}}}
 void size(int w,int h){synchronized(lock){if(width!=w||height!=h){width=w;height=h;reset=true;lock.notifyAll();}}}
 void session(){synchronized(lock){session++;parked=false;frames.clear();reset=true;lock.notifyAll();}}
 void beginReceiver(long ticket){beginReceiver(ticket,30);}
 void beginReceiver(long ticket,int fps){if(fps!=30&&fps!=60)throw new IllegalArgumentException("invalid mirror frame rate");synchronized(lock){receiverTicket=ticket;frameRate=fps;session++;frames.clear();reset=true;lock.notifyAll();}}
 void invalidate(){synchronized(lock){receiverTicket=Long.MIN_VALUE;session++;parked=false;frames.clear();reset=true;lock.notifyAll();}}
 void feed(byte[] data,long nanos,boolean hevc,long ticket){MirrorFailure error=null;synchronized(lock){if(closed||ticket!=receiverTicket)return;long stream=session;if(hevc)error=MirrorFailure.UNSUPPORTED_CODEC;else if(data==null||data.length==0)error=MirrorFailure.INVALID_FRAME;else if(data.length>MirrorFrames.MAX_FRAME)error=MirrorFailure.FRAME_TOO_LARGE;else{long deadline=System.nanoTime()+BACKPRESSURE_NANOS;while(!frames.offer(data,nanos)){if(closed||ticket!=receiverTicket||stream!=session)return;long remaining=deadline-System.nanoTime();if(remaining<=0){error=MirrorFailure.BACKPRESSURE;break;}try{java.util.concurrent.TimeUnit.NANOSECONDS.timedWait(lock,remaining);}catch(InterruptedException cancelled){Thread.currentThread().interrupt();return;}if(closed||ticket!=receiverTicket||stream!=session)return;}}lock.notifyAll();}if(error!=null)failed.accept(ticket,error);}
 private static final class VideoFault extends RuntimeException {final MirrorFailure reason;VideoFault(MirrorFailure reason){this.reason=reason;}}
 private void release(){if(codec!=null){try{codec.stop();}catch(RuntimeException ignored){}try{codec.release();}catch(RuntimeException ignored){}codec=null;}firstFrameQueued=false;currentSurface=null;}
 private Surface parkingOutput(){
  if(parkingSurface==null){parkingTexture=new SurfaceTexture(false);parkingSurface=new Surface(parkingTexture);}
  return parkingSurface;
 }
 private void releaseParking(){
  if(parkingSurface!=null){parkingSurface.release();parkingSurface=null;}
  if(parkingTexture!=null){parkingTexture.release();parkingTexture=null;}
 }
 private void drain(){if(codec==null)return;for(int n=0;n<32;n++){int id=codec.dequeueOutputBuffer(info,0);if(id>=0){boolean render;synchronized(lock){render=currentSurface==requestedSurface&&currentSurface!=null&&currentSurface.isValid();}codec.releaseOutputBuffer(id,render);}else if(id!=MediaCodec.INFO_OUTPUT_FORMAT_CHANGED&&id!=MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED)break;}}
 private void run(){try{while(true){MirrorFrames.Frame frame;Surface surface;int w,h,fps;long ticket,receiver;
   synchronized(lock){if(closed)return;if(reset){release();releaseParking();reset=false;}surface=requestedSurface;w=width;h=height;fps=frameRate;ticket=session;receiver=receiverTicket;if(!parked&&(surface==null||!surface.isValid())){lock.wait();continue;}frame=frames.poll();if(frame!=null)lock.notifyAll();if(frame==null&&codec==null){lock.wait();continue;}}
   MirrorFailure stage=MirrorFailure.DECODER_RUNTIME;try{
    if(surface==null)surface=parkingOutput();
    if(codec!=null&&surface!=currentSurface){
     try{codec.setOutputSurface(surface);currentSurface=surface;}
     catch(IllegalArgumentException|IllegalStateException unsupported){release();}
    }
    if(surface!=parkingSurface)releaseParking();
    if(frame==null){drain();synchronized(lock){if(!closed&&!reset&&frames.size()==0)lock.wait(15);}continue;}
    if(codec==null){if(!MirrorFrames.keyframe(frame.data))continue;stage=MirrorFailure.DECODER_INITIALIZATION;MediaFormat format=MediaFormat.createVideoFormat("video/avc",w,h);format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,MirrorFrames.MAX_FRAME);format.setInteger(MediaFormat.KEY_FRAME_RATE,fps);codec=MediaCodec.createDecoderByType("video/avc");codec.configure(format,surface,null,0);codec.start();currentSurface=surface;currentWidth=w;currentHeight=h;stage=MirrorFailure.DECODER_RUNTIME;}
    boolean queued=false;
    long deadline=System.nanoTime()+(firstFrameQueued?RUNNING_INPUT_NANOS:FIRST_INPUT_NANOS);
    while(true){
     synchronized(lock){if(closed||reset||ticket!=session)break;}
     drain();
     long left=deadline-System.nanoTime();if(left<=0)break;
     long waitUs=Math.max(1,Math.min(INPUT_WAIT_US,java.util.concurrent.TimeUnit.NANOSECONDS.toMicros(left)));
     int id=codec.dequeueInputBuffer(waitUs);
     if(id>=0){
      // A new session may have arrived while the codec was waiting for input.
      synchronized(lock){
       if(closed||reset||ticket!=session)break;
       java.nio.ByteBuffer input=codec.getInputBuffer(id);
       if(input==null||input.capacity()<frame.data.length)throw new VideoFault(MirrorFailure.DECODER_INPUT_TOO_SMALL);
       input.clear();input.put(frame.data);
       codec.queueInputBuffer(id,0,frame.data.length,Math.max(0,frame.nanos/1000),0);
       firstFrameQueued=true;queued=true;
      }
      break;
     }
     // Some codecs return immediately even with a positive timeout; avoid a busy loop.
     synchronized(lock){
      if(closed||reset||ticket!=session)break;
      left=deadline-System.nanoTime();
      if(left>0)java.util.concurrent.TimeUnit.NANOSECONDS.timedWait(lock,Math.min(INPUT_RETRY_PAUSE_NANOS,left));
     }
    }
    if(!queued){synchronized(lock){if(closed||reset||ticket!=session)continue;}throw new VideoFault(MirrorFailure.DECODER_INPUT_TIMEOUT);}
    drain();
   }catch(InterruptedException stopped){throw stopped;}catch(Exception problem){release();boolean report;synchronized(lock){boolean sameOutput=parked?surface==null||surface==parkingSurface:surface==requestedSurface;report=!closed&&!reset&&ticket==session&&sameOutput;if(report)frames.clear();lock.notifyAll();}if(report)failed.accept(receiver,problem instanceof VideoFault?((VideoFault)problem).reason:stage);}
  }}catch(InterruptedException stopped){Thread.currentThread().interrupt();}finally{release();releaseParking();frames.clear();}}
 public void close(){synchronized(lock){closed=true;frames.clear();lock.notifyAll();}thread.interrupt();}
}
