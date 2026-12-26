package com.e02.rootconsole;
import android.content.*;import java.util.*;
/** Observe our setting groups, not private keys/values or assumed disk success. */
final class OperationSettingsWatch {
 private static final List<SharedPreferences> retained=new ArrayList<>();private static final List<SharedPreferences.OnSharedPreferenceChangeListener> callbacks=new ArrayList<>();private static boolean attached;
 static synchronized void attach(Context context){if(attached)return;attached=true;String[] names={"connection","runtime","updates","remote","media-receiver","audio-options","navigation-access","navigation-physical-access","navigation-lane-access","navigation-output","feature-ui","audio-test-feedback"},modules={"连接","启动","更新","远程","视频投送","喊麦","导航","导航","导航","导航","界面","喊麦"};for(int i=0;i<names.length;i++){String module=modules[i];SharedPreferences p=context.getSharedPreferences(names[i],0);SharedPreferences.OnSharedPreferenceChangeListener listener=(prefs,key)->OperationLog.status(context.getFilesDir(),module,"设置发生变化");p.registerOnSharedPreferenceChangeListener(listener);retained.add(p);callbacks.add(listener);}}
}
