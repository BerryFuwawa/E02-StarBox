package com.e02.starbox.preview;
/** Playback progress, not underrun count, decides whether output is stalled. */
public final class AudioProgressGuard {
 private long head=-1,last;private boolean started;
 public boolean stalled(long now,long position,boolean playing){if(!playing){started=false;return false;}if(!started||position!=head){started=true;head=position;last=now;}return now-last>=1000;}
}
