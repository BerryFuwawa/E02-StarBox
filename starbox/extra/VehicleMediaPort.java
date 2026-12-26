package com.e02.starbox.preview;
import android.os.IBinder;import java.lang.reflect.*;
/** Actual P145 media group access. Used only in an already-authorized process. */
public final class VehicleMediaPort implements VehicleControlLease.Port {
 private final Object service;private final Method read,write;public final int group,min,max;
 public VehicleMediaPort()throws Exception{
  IBinder carBinder=(IBinder)Class.forName("android.os.ServiceManager").getMethod("getService",String.class).invoke(null,"car_service");if(carBinder==null)throw new IllegalStateException("车辆音频服务未就绪");
  Object car=Class.forName("android.car.ICar$Stub").getMethod("asInterface",IBinder.class).invoke(null,carBinder);IBinder binder=(IBinder)car.getClass().getMethod("getCarService",String.class).invoke(car,"audio");if(binder==null)throw new IllegalStateException("车辆媒体音量暂不可用");service=Class.forName("android.car.media.ICarAudio$Stub").getMethod("asInterface",IBinder.class).invoke(null,binder);Class<?> type=service.getClass();group=((Number)type.getMethod("getVolumeGroupIdForUsage",int.class).invoke(service,1)).intValue();for(int usage:new int[]{12,16,2,6})if(((Number)type.getMethod("getVolumeGroupIdForUsage",int.class).invoke(service,usage)).intValue()==group)throw new IllegalStateException("媒体音量无法独立调节");if(group!=0)throw new IllegalStateException("当前媒体分组尚未验证");min=((Number)type.getMethod("getGroupMinVolume",int.class).invoke(service,group)).intValue();max=((Number)type.getMethod("getGroupMaxVolume",int.class).invoke(service,group)).intValue();if(min!=0||max!=39)throw new IllegalStateException("当前媒体音量范围尚未验证");read=type.getMethod("getGroupVolume",int.class);write=type.getMethod("setGroupVolume",int.class,int.class,int.class);
 }
 public int read()throws Exception{return ((Number)read.invoke(service,group)).intValue();}
 public void write(int value)throws Exception{if(value<min||value>max)throw new IllegalArgumentException("媒体音量超出范围");write.invoke(service,group,value,0);}
}
