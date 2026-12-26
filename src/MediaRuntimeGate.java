package com.e02.rootconsole;
import android.content.Context;
/** Read-only lifecycle gate for media adapters; never approves Root or clears explicit exit. */
public final class MediaRuntimeGate {
 private MediaRuntimeGate(){}
 public static boolean allowed(Context context){return RuntimeSettings.runningAllowed(context);}
}
