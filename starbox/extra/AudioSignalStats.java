package com.e02.starbox.preview;
/** Numeric signal counters only. Never stores, reconstructs or exports audio samples. */
public final class AudioSignalStats {
 public volatile long inputFrames,outputFrames;public volatile int maximumPeak;public volatile boolean nonZero;
 public void input(short[] pcm,int count){if(pcm==null||count<0||count>pcm.length)throw new IllegalArgumentException();int peak=0;for(int i=0;i<count;i++)peak=Math.max(peak,Math.abs((int)pcm[i]));maximumPeak=Math.max(maximumPeak,peak);nonZero|=peak>0;inputFrames+=count;}
 public void output(int count){if(count<0)throw new IllegalArgumentException();outputFrames+=count;}
 public String stage(){return inputFrames==0?"NO_INPUT_FRAMES":!nonZero?"ZERO_INPUT":outputFrames==0?"NO_OUTPUT_FRAMES":"INPUT_AND_OUTPUT_PRESENT";}
}
