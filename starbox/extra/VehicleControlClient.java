package com.e02.starbox.preview;
import android.content.Context;import java.lang.reflect.*;import org.json.JSONObject;
/** No new public service, sockets, permissions or caller-controlled shell text. */
public final class VehicleControlClient implements VehicleControlLease.Port {
 public static final class Snapshot {
  public final int actual;public final boolean automatic,writable;public final VehicleControlScale scale;
  Snapshot(JSONObject data)throws Exception{actual=data.getInt("actual");automatic=data.getBoolean("automatic");writable=data.getBoolean("writable");scale=new VehicleControlScale(data.getInt("min"),data.getInt("max"),data.getInt("step"));scale.percent(actual);}
 }
 private final Context context;private final String field;private Snapshot latest;
 public VehicleControlClient(Context context,String field){if(!field.equals("brightness")&&!field.equals("media"))throw new IllegalArgumentException("未知调节项");this.context=context.getApplicationContext();this.field=field;}
 private String quote(String value){return "'"+value.replace("'","'\\''")+"'";}
 private Snapshot call(String action,Integer expected,Integer target)throws Exception{
  Class<?> root=Class.forName("com.e02.rootconsole.RootAccess");if(!(Boolean)root.getMethod("available").invoke(null))throw new IllegalStateException("请先完成Root授权");
  Object runner=root.getMethod("runner",Context.class).invoke(null,context);Class<?> type=Class.forName("com.e02.rootconsole.CommandRunner");
  try{String path=context.getApplicationInfo().sourceDir+":/system/priv-app/CarService/CarService.apk";String command="CLASSPATH="+quote(path)+" app_process /system/bin com.e02.starbox.preview.VehicleControlsMain "+action+" "+field;
   if(expected!=null&&target!=null)command+=" "+expected.intValue()+" "+target.intValue();Object result=type.getMethod("execute",String.class,boolean.class,int.class).invoke(runner,command,true,8);Class<?> r=result.getClass();String stdout=(String)r.getField("stdout").get(result);String error=(String)r.getField("error").get(result);
   JSONObject data=null;for(String line:stdout.split("\\r?\\n"))if(line.startsWith("E02_CONTROL "))data=new JSONObject(line.substring(12));
   if(data==null)throw new IllegalStateException(error.isEmpty()?"车辆调节没有返回结果，请重试":"Root连接暂不可用，请重新检测");if(!data.optBoolean("ok"))throw new IllegalStateException(data.optString("message","车辆调节暂不可用"));if(r.getField("timedOut").getBoolean(result)||r.getField("exit").getInt(result)!=0)throw new IllegalStateException("车辆调节尚未确认，请检查恢复状态");if(!field.equals(data.getString("field")))throw new IllegalStateException("车辆调节结果不匹配");latest=new Snapshot(data);return latest;
  }finally{type.getMethod("close").invoke(runner);}
 }
 public Snapshot snapshot()throws Exception{return call("read",null,null);}
 public int read()throws Exception{return snapshot().actual;}
 public void write(int value)throws Exception{if(latest==null)throw new IllegalStateException("尚未读取当前设置");call("apply",latest.actual,value);}
}
