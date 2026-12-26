package com.e02.starbox.preview;
/** PCM processing only; never stores captured audio. */
public final class AudioPcm {
 private AudioPcm(){}
 public static float safeGain(float gain){return Float.isNaN(gain)||Float.isInfinite(gain)?0:Math.max(0,Math.min(.35f,gain));}
 public static int process(short[] samples,int count,float gain,long elapsedMs){
  if(count<0||count>samples.length)throw new IllegalArgumentException("Invalid sample count");float multiplier=safeGain(gain)*Math.max(0,Math.min(1f,elapsedMs/1500f));int peak=0;
  for(int i=0;i<count;i++){peak=Math.max(peak,Math.abs((int)samples[i]));samples[i]=(short)Math.max(-32768,Math.min(32767,Math.round(samples[i]*multiplier)));}return (int)(peak*100L/32768);
 }
 public static int sampleRate(String value){try{int n=Integer.parseInt(value);if(n>=8000&&n<=96000)return n;}catch(Exception ignored){}return 48000;}
 public static int burstFrames(String value,int rate){try{int n=Integer.parseInt(value);if(n>=64&&n<=rate/10)return n;}catch(Exception ignored){}return Math.max(128,rate/100);}
}
