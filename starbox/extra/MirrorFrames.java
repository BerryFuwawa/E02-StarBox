// SPDX-License-Identifier: GPL-3.0-only
package com.e02.starbox.preview;
import java.util.ArrayDeque;
/** Bounded compressed-video handoff. Frames and titles never go to disk or logs. */
public final class MirrorFrames {
 public static final int MAX_FRAME=2*1024*1024,MAX_BYTES=4*1024*1024,MAX_FRAMES=18;
 public static final class Frame{public final byte[] data;public final long nanos;Frame(byte[] data,long nanos){this.data=data;this.nanos=nanos;}}
 private final ArrayDeque<Frame> pending=new ArrayDeque<>();private int bytes;
 public synchronized boolean offer(byte[] data,long nanos){if(data==null||data.length==0||data.length>MAX_FRAME||pending.size()>=MAX_FRAMES||bytes+data.length>MAX_BYTES)return false;pending.add(new Frame(data,nanos));bytes+=data.length;notifyAll();return true;}
 public synchronized Frame poll(){Frame f=pending.poll();if(f!=null)bytes-=f.data.length;return f;}
 public synchronized void clear(){pending.clear();bytes=0;notifyAll();}
 public synchronized int bytes(){return bytes;}public synchronized int size(){return pending.size();}
 public static boolean keyframe(byte[] data){if(data==null)return false;for(int i=0;i+3<data.length;i++){int n=-1;if(data[i]==0&&data[i+1]==0&&data[i+2]==1)n=i+3;else if(i+4<data.length&&data[i]==0&&data[i+1]==0&&data[i+2]==0&&data[i+3]==1)n=i+4;if(n>=0){int type=data[n]&31;if(type==5||type==7)return true;}}return false;}
 public static boolean sizeAllowed(int w,int h){return w>0&&h>0&&w<=1920&&h<=1920&&(long)w*h<=1920L*1080;}
 public static float gain(float db){if(Float.isNaN(db)||Float.isInfinite(db))return 0;if(db<=-144)return 0;return (float)Math.pow(10,Math.max(-30,Math.min(0,db))/20.0);}
}
