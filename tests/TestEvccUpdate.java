package com.e02.rootconsole;

import org.json.JSONObject;

public final class TestEvccUpdate {
 private static int checks;
 private static void check(boolean ok){if(!ok)throw new AssertionError("EVCC update check "+(checks+1));checks++;}
 private static JSONObject entry(String target)throws Exception{
  return new JSONObject().put("version","1.8.1").put("versionCode",21).put("size",39979325)
   .put("sha256","aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
   .put("apk",target).put("notes","优化连接");
 }
 private static void reject(String target)throws Exception{
  try{UpdateRelease.fromManifest(entry(target));throw new AssertionError(target);}
  catch(IllegalArgumentException expected){checks++;}
 }
 public static void main(String[] args)throws Exception{
  String link="evcc://store/app?package=com.e02.rootconsole";
  UpdateRelease store=UpdateRelease.fromManifest(entry(link));
  check(store.viaEvcc());
  check(UpdatePolicy.newer(store.code,20)&&!UpdatePolicy.newer(store.code,21));
  check(UpdateRelease.fromManifest(store.json()).viaEvcc());
  try{new UpdateRelease(store.json());throw new AssertionError("Store entry accepted as saved APK");}
  catch(IllegalArgumentException expected){checks++;}
  try{UpdatePolicy.url("",link);throw new AssertionError("Store entry accepted by HTTP worker");}
  catch(IllegalArgumentException expected){checks++;}
  reject(link+".other");
  reject(link+"&package=com.example.app");
  reject("evcc://permissions/app?package=com.e02.rootconsole");
  reject("https://example.com/app.apk");
  String git=UpdatePolicy.REPO+"/releases/download/v1.8.0/E02-Starbox-v1.8.0.apk";
  UpdateRelease direct=UpdateRelease.fromManifest(entry(git));
  check(!direct.viaEvcc()&&new UpdateRelease(direct.json()).url.equals(git));
  check(UpdateHelp.evccNotes(null).equals(UpdateHelp.EVCC_HELP));
  check(UpdateHelp.evccNotes("优化连接\n\n"+UpdateHelp.FALLBACK).equals("优化连接\n\n"+UpdateHelp.EVCC_HELP));
  check(!UpdateHelp.evccNotes("优化连接").contains("GitHub"));
  System.out.println("EVCC update: "+checks+" checks passed");
 }
}
