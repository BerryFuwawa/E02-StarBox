package com.e02.starbox.preview;
import android.os.IBinder;import java.lang.reflect.*;
/** P145 CSD area 2 only. Does not change automatic brightness or another screen. */
public final class VehicleBrightnessPort implements VehicleControlLease.Port {
 public static final int PROPERTY=0x2540753b,AUTO=0x212074ae,AREA=2;
 private final Object service;private final Class<?> valueType;private final Method get,set;
 public VehicleBrightnessPort()throws Exception{
  IBinder binder=(IBinder)Class.forName("android.os.ServiceManager").getMethod("getService",String.class).invoke(null,"car_service");
  if(binder==null)throw new IllegalStateException("车辆显示服务未就绪");Object car=Class.forName("android.car.ICar$Stub").getMethod("asInterface",IBinder.class).invoke(null,binder);
  IBinder property=(IBinder)car.getClass().getMethod("getCarService",String.class).invoke(car,"property");if(property==null)throw new IllegalStateException("车辆显示服务未就绪");
  Class<?> api=Class.forName("android.car.hardware.property.ICarProperty");service=Class.forName("android.car.hardware.property.ICarProperty$Stub").getMethod("asInterface",IBinder.class).invoke(null,property);valueType=Class.forName("android.car.hardware.CarPropertyValue");get=api.getMethod("getProperty",int.class,int.class);set=api.getMethod("setProperty",valueType);
 }
 private int value(int property,int area)throws Exception{Object parcel=get.invoke(service,property,area);if(parcel==null||((Number)valueType.getMethod("getStatus").invoke(parcel)).intValue()!=0)throw new IllegalStateException("亮度暂不可读取");Object value=valueType.getMethod("getValue").invoke(parcel);if(property==AUTO&&value instanceof Boolean)return (Boolean)value?1:0;if(!(value instanceof Integer))throw new IllegalStateException("亮度格式尚未验证");return (Integer)value;}
 public boolean automatic()throws Exception{int n=value(AUTO,0);if(n!=0&&n!=1)throw new IllegalStateException("自动亮度状态未知");return n==1;}
 public int read()throws Exception{return value(PROPERTY,AREA);}
 public void write(int next)throws Exception{if(next<10||next>150||next%10!=0)throw new IllegalArgumentException("亮度超出已核对范围");if(automatic())throw new IllegalStateException("请先在原厂设置中关闭自动亮度");Object parcel=valueType.getConstructor(int.class,int.class,Object.class).newInstance(PROPERTY,AREA,Integer.valueOf(next));set.invoke(service,parcel);}
}
