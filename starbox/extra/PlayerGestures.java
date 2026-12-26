package com.e02.starbox.preview;
/** Screen-independent gesture math. A full-width seek is 15..90 seconds, never a fraction of a long film. */
public final class PlayerGestures {
 public enum Axis {NONE,SEEK,BRIGHTNESS,VOLUME}
 public static Axis axis(float dx,float dy,float threshold,boolean left){float x=Math.abs(dx),y=Math.abs(dy);if(Math.max(x,y)<threshold)return Axis.NONE;if(x>y*1.2f)return Axis.SEEK;if(y>x*1.2f)return left?Axis.BRIGHTNESS:Axis.VOLUME;return Axis.NONE;}
 public static long seekSpan(long duration){return duration<=0?0:Math.min(duration,Math.min(90000,Math.max(15000,duration/10)));}
 public static long seek(long start,float dx,int width,long duration){if(width<=0||duration<=0)return Math.max(0,start);double shift=dx/width*seekSpan(duration);return Math.min(duration,Math.max(0,start+Math.round(shift)));}
 public static float level(float start,float dy,int height,float minimum){if(height<=0)return start;return Math.min(1,Math.max(minimum,start-dy/(height*.75f)));}
}
