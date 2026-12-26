package com.e02.starbox.preview;
/** Monotonic overlay and seek calculations shared by the actual player and host tests. */
public final class PlayerControls {
 public static final long IDLE_MS=5000,FADE_MS=200;
 private long until;private boolean dragging,touching;
 public void show(long now){until=now+IDLE_MS;}
 public void hide(){until=0;touching=false;}
 public void toggle(long now){if(visible(now))hide();else show(now);}
 /** A held button/seek thumb is interaction, not idle; an explicit hide stays hidden. */
 public void touch(boolean value,long now){if(value){touching=visible(now);if(touching)show(now);}else{if(touching&&until!=0)show(now);touching=false;}}
 public void drag(boolean value,long now){dragging=value;show(now);}
 public boolean visible(long now){return dragging||touching||now<until;}
 public static int progress(long position,long duration){return duration<=0?0:(int)Math.min(1000,Math.max(0,position)*1000.0/duration);}
 public static long position(int progress,long duration){return duration<=0?0:(long)(Math.max(0,Math.min(1000,progress))*(duration/1000.0));}
 public static String time(long ms){long total=Math.max(0,ms)/1000;return total>=3600?String.format(java.util.Locale.ROOT,"%d:%02d:%02d",total/3600,total/60%60,total%60):String.format(java.util.Locale.ROOT,"%02d:%02d",total/60,total%60);}
}
