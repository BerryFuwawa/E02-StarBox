package com.e02.starbox.preview;
import android.os.Build;import org.json.JSONObject;
/** Fixed local control operations invoked through the app's existing authenticated Root runner. */
public final class VehicleControlsMain {
 public static void main(String[] args){try{
  if(android.os.Process.myUid()!=0||Build.VERSION.SDK_INT!=28||!"P145".equals(Build.MODEL))throw new SecurityException("当前车机尚未支持真实调节");
  if(args.length<2||args.length>4||!(args[1].equals("media")||args[1].equals("brightness")))throw new IllegalArgumentException("不支持的调节操作");
  String action=args[0],field=args[1];VehicleControlLease.Port port;VehicleControlScale scale;boolean automatic=false;
  if(field.equals("media")){VehicleMediaPort media=new VehicleMediaPort();port=media;scale=new VehicleControlScale(media.min,media.max,1);}else{VehicleBrightnessPort brightness=new VehicleBrightnessPort();port=brightness;scale=new VehicleControlScale(10,150,10);automatic=brightness.automatic();}
  int actual=port.read();scale.percent(actual);
  if(action.equals("apply")){
   if(args.length!=4||!VehicleControlValidation.writable(field))throw new IllegalStateException("此项真实调节尚待验证");
   int expected=Integer.parseInt(args[2]),target=Integer.parseInt(args[3]);if(actual!=expected)throw new IllegalStateException("设置已被其他操作改变，请重新进入播放器");if(target<scale.min||target>scale.max||(target-scale.min)%scale.step!=0)throw new IllegalArgumentException("调节值超出范围");if(automatic)throw new IllegalStateException("请先在原厂设置中关闭自动亮度");
   if(actual!=target){port.write(target);long until=System.nanoTime()+2000000000L;do{actual=port.read();if(actual==target)break;if(actual!=expected)throw new IllegalStateException("设置已被其他操作改变");Thread.sleep(50);}while(System.nanoTime()<until);if(actual!=target)throw new IllegalStateException("设置尚未生效，请检查恢复状态");}
  }else if(!action.equals("read")||args.length!=2)throw new IllegalArgumentException("不支持的调节操作");
  System.out.println("E02_CONTROL "+new JSONObject().put("ok",true).put("field",field).put("actual",actual).put("min",scale.min).put("max",scale.max).put("step",scale.step).put("automatic",automatic).put("writable",VehicleControlValidation.writable(field)&&!automatic));
 }catch(Throwable failure){Throwable cause=failure instanceof java.lang.reflect.InvocationTargetException?failure.getCause():failure;try{System.out.println("E02_CONTROL "+new JSONObject().put("ok",false).put("message",cause instanceof IllegalArgumentException||cause instanceof IllegalStateException||cause instanceof SecurityException?cause.getMessage():"车辆调节接口暂不可用"));}catch(Exception ignored){System.out.println("E02_CONTROL {} ");}System.exit(2);}}
}
