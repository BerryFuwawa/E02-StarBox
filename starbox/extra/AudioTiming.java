package com.e02.starbox.preview;
/** Framework timestamp estimates only. No acoustic measurement, recordings, or audio content. */
public final class AudioTiming {
 private long samples,stageSamples,splitSamples,lastCaptureFrame=-1,lastOutputFrame=-1;
 private double inputTotal,transferTotal,outputTotal,pathTotal,inputMax,outputMax,pathMax;
 private double splitHandoffTotal,splitWriteTotal;
 public AudioTiming(int rate){if(rate<=0)throw new IllegalArgumentException();}
 public static long frameTime(long frame,long timestampFrame,long timestampNanos,int rate,long now){
  if(rate<=0||frame<0||timestampFrame<0||timestampNanos<=0||timestampNanos>now+2000000000L||now-timestampNanos>2000000000L)return -1;
  double delta=(frame-(double)timestampFrame)*1000000000d/rate;if(Math.abs(delta)>2000000000d)return -1;return timestampNanos+Math.round(delta);
 }
 public synchronized void sample(long capturedFrame,long capturedAt,long outputFrame,long outputAt,
                                 long readAt,long writerAt,long writtenAt,long observedAt){
  if(capturedFrame<=lastCaptureFrame||outputFrame<=lastOutputFrame||capturedAt<=0||capturedAt>observedAt||
      outputAt<capturedAt||outputAt-capturedAt>2000000000L)return;
  lastCaptureFrame=capturedFrame;lastOutputFrame=outputFrame;
  double path=(outputAt-capturedAt)/1000000d;
  samples++;pathTotal+=path;pathMax=Math.max(pathMax,path);
  if(readAt<capturedAt||writtenAt<readAt||writtenAt>observedAt||writtenAt>outputAt)return;
  double input=(readAt-capturedAt)/1000000d,output=(outputAt-writtenAt)/1000000d;
  stageSamples++;inputTotal+=input;transferTotal+=(writtenAt-readAt)/1000000d;outputTotal+=output;
  inputMax=Math.max(inputMax,input);outputMax=Math.max(outputMax,output);
  if(writerAt>=readAt&&writerAt<=writtenAt){
   splitSamples++;splitHandoffTotal+=(writerAt-readAt)/1000000d;splitWriteTotal+=(writtenAt-writerAt)/1000000d;
  }
 }
 public synchronized double[] snapshot(){return new double[]{samples,stageSamples==0?-1:inputTotal/stageSamples,stageSamples==0?-1:outputTotal/stageSamples,samples==0?-1:pathTotal/samples,inputMax,outputMax,pathMax,stageSamples,stageSamples==0?-1:transferTotal/stageSamples,splitSamples,splitSamples==0?-1:splitHandoffTotal/splitSamples,splitSamples==0?-1:splitWriteTotal/splitSamples};}

 /** Each native stage uses its own frame reference. The means need not share the same samples. */
 public static final class NativeStages {
  private static final long LIMIT = 2_000_000_000L;
  private long lastRead;
  private final ClockStage capture = new ClockStage();
  private final ClockStage presentation = new ClockStage();
  private long renderSamples;
  private double renderNanos;

  public synchronized void sample(int rate, long inputFrame, long outputFrame, long readAt, long writtenAt,
                                  long inputAnchor, long inputTime, long outputAnchor, long outputTime, long now,
                                  boolean presentationStable) {
   if(inputFrame<0||outputFrame<0||readAt<=lastRead||writtenAt<readAt||writtenAt>now||now-readAt>LIMIT)return;
   lastRead=readAt;
   renderSamples++;
   renderNanos+=writtenAt-readAt;
   capture.sample(inputAnchor,inputTime,frameTime(inputFrame,inputAnchor,inputTime,rate,now),readAt);
   if(presentationStable)
    presentation.sample(outputAnchor,outputTime,writtenAt,frameTime(outputFrame,outputAnchor,outputTime,rate,now));
  }

  public synchronized double[] snapshot() {
   return new double[]{capture.samples,capture.mean(),renderSamples,
           renderSamples==0?-1:renderNanos/renderSamples/1_000_000d,presentation.samples,presentation.mean()};
  }

  private static final class ClockStage {
   private long frame=-1,time=-1,samples;
   private double nanos;
   private void sample(long anchor,long at,long from,long to) {
    if(anchor<=frame||at<=time||from<=0||to<from||to-from>LIMIT)return;
    frame=anchor;
    time=at;
    samples++;
    nanos+=to-from;
   }
   private double mean(){return samples==0?-1:nanos/samples/1_000_000d;}
  }
 }
}
