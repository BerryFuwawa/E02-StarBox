package com.e02.starbox.preview;
/** Receiver opt-in is independent of Root and never enables microphone or playback. */
public final class MediaStartupPolicy {
 public static boolean restore(boolean accepted,boolean requested,boolean bootEvent,boolean autoStart,boolean stoppedThisBoot,boolean exitedThisBoot){return accepted&&!stoppedThisBoot&&!exitedThisBoot&&(requested||bootEvent&&autoStart);}
}
