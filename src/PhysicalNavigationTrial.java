package com.e02.rootconsole;
import android.os.*;
import java.lang.reflect.*;
import java.io.*;
import java.util.*;
import org.json.*;

/** User-started, finite physical test. Never called through the public AIDL API. */
public final class PhysicalNavigationTrial {
 static final int ROAD=0x2110754c,DISTANCE=0x21407506,TURN=0x21407507,ROUTE=0x21407636,DISPLAY=0x21407505;
 static final int ADAS_NAVIGATION=0x2140749f;
 static final int[] FIELDS={ROAD,DISTANCE,TURN,ROUTE,DISPLAY};
 static final String BACKUP="/data/user/0/com.e02.rootconsole/files/navigation-physical-trial.json";
 final Object service; final Class<?> valueClass; final Method get,set;
 final Map<Integer,Object> original=new LinkedHashMap<>(),expected=new LinkedHashMap<>();
 private boolean includeLanes;
 boolean attempted,restored;String failureStage="条件检查"; int writes;String session="";long sequence=-1;

 PhysicalNavigationTrial()throws Exception{
  if(android.os.Process.myUid()!=0||!Build.MODEL.equals("P145")||Build.VERSION.SDK_INT!=28)throw new SecurityException("scope");
  IBinder root=(IBinder)Class.forName("android.os.ServiceManager").getMethod("getService",String.class).invoke(null,"car_service");
  ClassLoader carLoader=new dalvik.system.PathClassLoader("/system/priv-app/CarService/CarService.apk",PhysicalNavigationTrial.class.getClassLoader());
  Object car=Class.forName("android.car.ICar$Stub",true,carLoader).getMethod("asInterface",IBinder.class).invoke(null,root);
  IBinder property=(IBinder)car.getClass().getMethod("getCarService",String.class).invoke(car,"property");
  Class<?> api=Class.forName("android.car.hardware.property.ICarProperty",true,carLoader);
  service=Class.forName("android.car.hardware.property.ICarProperty$Stub",true,carLoader).getMethod("asInterface",IBinder.class).invoke(null,property);
  valueClass=Class.forName("android.car.hardware.CarPropertyValue",true,carLoader);get=api.getMethod("getProperty",int.class,int.class);set=api.getMethod("setProperty",valueClass);
 }
 Object read(int id)throws Exception{
  if(id==NavigationOutputRecord.LANES&&!includeLanes)throw new IllegalStateException("LANE_SCOPE_DISABLED");
  Object p=get.invoke(service,id,0);
  if(p==null||((Number)valueClass.getMethod("getStatus").invoke(p)).intValue()!=0)throw new IllegalStateException("property unavailable");
  Object value=valueClass.getMethod("getValue").invoke(p);
  if(id==ROAD){if(!(value instanceof String))throw new IllegalStateException("road type changed");}
  else if(id==NavigationOutputRecord.LANES){return NavigationLaneState.fromOem(value);}
  else if(id==0x11600207){if(!(value instanceof Number))throw new IllegalStateException("speed type changed");}
  else if(!(value instanceof Integer))throw new IllegalStateException("property type changed");
  return value;
 }
 void parked()throws Exception{
  if(((Integer)read(0x11400401))!=4||Math.abs(((Number)read(0x11600207)).doubleValue())>=.001||((Integer)read(ADAS_NAVIGATION))!=0)
   throw new IllegalStateException("vehicle or ADAS navigation condition changed");
 }
 Map<Integer,Object> snapshot()throws Exception{
  Map<Integer,Object> result=new LinkedHashMap<>();for(int id:FIELDS)result.put(id,read(id));if(includeLanes)result.put(NavigationOutputRecord.LANES,read(NavigationOutputRecord.LANES));return result;
 }
 void includeLanes(){if(!original.isEmpty())throw new IllegalStateException("SCOPE_ALREADY_OPEN");includeLanes=true;}
 void writeProperty(int id,Object value)throws Exception{
  if(id==NavigationOutputRecord.LANES&&!includeLanes)throw new IllegalStateException("LANE_SCOPE_DISABLED");
  Object target=id==NavigationOutputRecord.LANES?NavigationLaneState.toOem(value):value;
  set.invoke(service,valueClass.getConstructor(int.class,int.class,Object.class).newInstance(id,0,target));
 }
 void guard()throws Exception{
  parked();if(!snapshot().equals(expected))throw new IllegalStateException("external change or ownership unknown");
 }
 void writeChecked(int id,Object target)throws Exception{failureStage="导航字段写入或确认";
  guard();Object previous=expected.get(id);if(previous.equals(target))return;
  // Journal intent before the setter so an uncertain reply is never treated as no change.
  expected.put(id,target);persist(false);attempted=true;writes++;
  try{set.invoke(service,valueClass.getConstructor(int.class,int.class,Object.class).newInstance(id,0,target));}catch(Exception failed){Object actual=read(id);if(actual.equals(previous)){expected.put(id,previous);persist(false);}throw failed;}
  long deadline=SystemClock.elapsedRealtime()+2000;
  while(true){parked();Object actual=read(id);if(actual.equals(target))break;
   if(!actual.equals(previous)||SystemClock.elapsedRealtime()>=deadline){if(actual.equals(previous)){expected.put(id,previous);persist(false);}throw new IllegalStateException("write not confirmed");}Thread.sleep(50);}
  guard();
 }
 void persist(boolean complete)throws Exception{
  JSONObject record=new JSONObject();JSONObject old=new JSONObject(),next=new JSONObject();
  for(int id:FIELDS){old.put(Integer.toHexString(id),original.get(id));next.put(Integer.toHexString(id),expected.get(id));}
  record.put("original",old);record.put("expected",next);record.put("restored",complete);record.put("writes",writes);
  File file=new File(BACKUP),temp=new File(BACKUP+".tmp");
  try(FileOutputStream out=new FileOutputStream(temp)){out.write(record.toString().getBytes("UTF-8"));out.getFD().sync();}
  if(!temp.renameTo(file))throw new IOException("backup commit failed");
 }
 void restore()throws Exception{failureStage="原值恢复";
  if(!attempted){restored=true;persist(true);return;}
  NavigationRestoreTransaction.restore(new NavigationRestoreTransaction.Port(){public void parked()throws Exception{PhysicalNavigationTrial.this.parked();}public Map<Integer,Object> read()throws Exception{return snapshot();}public void journal(Map<Integer,Object> next,boolean complete)throws Exception{expected.clear();expected.putAll(next);if(!complete)writes++;persist(complete);}public void write(int id,Object target)throws Exception{set.invoke(service,valueClass.getConstructor(int.class,int.class,Object.class).newInstance(id,0,target));}public long now(){return SystemClock.elapsedRealtime();}public void pause()throws Exception{Thread.sleep(50);}},original,expected,new int[]{DISPLAY,ROUTE,ROAD,TURN,DISTANCE});restored=true;
 }
 void baseline()throws Exception{
  parked();Map<Integer,Object> first=snapshot();Thread.sleep(300);parked();
  if(!first.equals(snapshot())||!Integer.valueOf(0).equals(first.get(DISPLAY))||!Integer.valueOf(3).equals(first.get(ROUTE)))
   throw new IllegalStateException("OEM navigation not confirmed inactive");
  original.putAll(first);expected.putAll(first);
 }
 void stateSafe(String message){try{state(message);}catch(Exception ignored){System.out.println("NAV_STATUS_WRITE_FAILED");}}
 void state(String message)throws Exception{JSONObject j=new JSONObject().put("session",session).put("message",message);File target=new File("/data/user/0/com.e02.rootconsole/files/navigation-test.state"),temp=new File(target+".tmp");try(FileOutputStream out=new FileOutputStream(temp)){out.write(j.toString().getBytes("UTF-8"));out.getFD().sync();}if(!temp.renameTo(target))throw new IOException("state commit failed");}
 JSONObject request()throws Exception{File f=new File("/data/user/0/com.e02.rootconsole/files/navigation-test.request");if(f.length()>16384)throw new IOException("request too large");try(DataInputStream in=new DataInputStream(new FileInputStream(f))){byte[] b=new byte[(int)f.length()];in.readFully(b);return new JSONObject(new String(b,"UTF-8"));}}
 void applyRequest(JSONObject j)throws Exception{if(!session.equals(j.getString("session")))throw new SecurityException("session changed");long seq=j.getLong("sequence");if(seq<=sequence)return;NavigationTestFields fields=new NavigationTestFields(j.getString("road"),j.getInt("distanceMetres"),j.getString("turn"));NavigationTurnCommit.validate((Integer)expected.get(DISTANCE),(Integer)expected.get(TURN),fields.metres,fields.code);writeChecked(ROAD,fields.road);NavigationTurnCommit.apply(new NavigationTurnCommit.Port(){public int distance(){return (Integer)expected.get(DISTANCE);}public int turn(){return (Integer)expected.get(TURN);}public void writeTurn(int value)throws Exception{writeChecked(TURN,value);}public void writeDistance(int value)throws Exception{writeChecked(DISTANCE,value);}},fields.metres,fields.code);sequence=seq;}
 public static void main(String[] args){PhysicalNavigationTrial trial=null;boolean execute=false;boolean backed=false;NavigationOutputLock outputLock=null;
  try{
   if(args.length!=1||!(args[0].equals("read-only-preflight")||args[0].equals("user-started-15-seconds")))throw new SecurityException("scope");
   execute=args[0].startsWith("user-started-");
   if(execute){File directory=new File(BACKUP).getParentFile();outputLock=NavigationOutputLock.acquire(new File(directory,OemNavigationOutput.LOCK));if(new OemNavigationOutput(directory).recoveryPending())throw new IllegalStateException("previous restoration unknown");}
   trial=new PhysicalNavigationTrial();if(execute){trial.session=trial.request().getString("session");trial.stateSafe("条件检查中");}trial.baseline();
   if(!execute){System.out.println("PREFLIGHT=PASS; WRITES=0");return;}
   File backup=new File(BACKUP);if(backup.exists()){if(backup.length()>16384)throw new IllegalStateException("previous restoration unknown");byte[] bytes=new byte[(int)backup.length()];try(DataInputStream in=new DataInputStream(new FileInputStream(backup))){in.readFully(bytes);}if(!new JSONObject(new String(bytes,"UTF-8")).optBoolean("restored",false)||!backup.delete())throw new IllegalStateException("previous restoration unknown");}if(!backup.createNewFile())throw new IOException("backup failed");trial.persist(false);backed=true;
   try{long deadline=SystemClock.elapsedRealtime()+15000;
    if(!new File("/data/user/0/com.e02.rootconsole/files/navigation-test.stop").exists()){
     trial.applyRequest(trial.request());trial.writeChecked(ROUTE,2);trial.writeChecked(DISPLAY,1);trial.stateSafe("测试中，请观察仪表与HUD；更新不延长时间");
     while(SystemClock.elapsedRealtime()<deadline&&!new File("/data/user/0/com.e02.rootconsole/files/navigation-test.stop").exists()){trial.guard();JSONObject next=trial.request();if(SystemClock.elapsedRealtime()<deadline)trial.applyRequest(next);Thread.sleep(250);}
    }
   }finally{trial.stateSafe("正在恢复");trial.restore();trial.stateSafe("已恢复，请确认两块屏的测试内容已清除");}
   System.out.println("RESTORATION=PASS; STATE_RECORDED");
  }catch(Throwable error){try{if(execute&&trial!=null)trial.stateSafe(trial.restored?"已恢复；本轮测试未完成":backed?"恢复未完成（"+trial.failureStage+"），请安全驻车后处理残留":"检查未通过：确认P档、速度0、原厂导航关闭及上次恢复完成");}catch(Exception ignored){}System.out.println("TRIAL_FAILED; STATE_RECORDED; RESTORED="+(trial!=null&&trial.restored));System.exit(2);}
  finally{if(outputLock!=null)try{outputLock.close();}catch(IOException ignored){}}
 }
}
