// SPDX-License-Identifier: GPL-3.0-only
// JNI API matching jqssun/android-airplay-server v0.0.36; retain upstream JNI names.
package io.github.jqssun.airplay.bridge;
import java.util.Map;
public final class NativeBridge {
 private static final boolean READY;
 static {boolean ready=false;try{System.loadLibrary("airplay_native");ready=true;}catch(UnsatisfiedLinkError|SecurityException unavailable){}READY=ready;}
 public static boolean available(){return READY;}
 public native long nativeInit(Object callback,byte[] address,String name,String keyFile,boolean nohold,boolean requirePin);
 public native int nativeStart(long handle,int port);
 public native void nativeStop(long handle);
 public native void nativeDestroy(long handle);
 public native void nativeSetDisplaySize(long handle,int width,int height,int fps);
 public native void nativeSetPlist(long handle,String key,int value);
 public native void nativeSetH265Enabled(long handle,boolean enabled);
 public native void nativeSetCodecs(long handle,boolean alac,boolean aac);
 public native void nativeSetHlsEnabled(long handle,boolean enabled);
 public native void nativeSetLang(long handle,String lang);
 public native void nativeSetFeature(long handle,int bit,boolean enabled);
 public native Map<String,String> nativeGetRaopTxtRecords(long handle);
 public native Map<String,String> nativeGetAirplayTxtRecords(long handle);
 public native String nativeGetRaopServiceName(long handle);
 public native String nativeGetServerName(long handle);
 public native void nativeSetDefaultStreamValues(int rate,int burst);
 public native boolean nativeServerAudioConfigure(long handle,int cushion,int percentile,int buffer,boolean softwareAlac,boolean softwareAac,boolean realtime,boolean lowLatency,boolean benchmark);
 public native boolean nativeServerAudioStart(long handle);
 public native void nativeServerAudioStop(long handle);
 public native void nativeServerAudioSetClientGain(long handle,float gain);
 public native void nativeServerAudioFormat(long handle,int codec,int frames);
}
