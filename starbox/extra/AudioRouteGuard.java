package com.e02.starbox.preview;
/** One audio session only; no system state or device names retained. */
public final class AudioRouteGuard {
 private volatile int input=-1,output=-1;
 public String check(int inputId,boolean builtIn,int outputId,long elapsedMs){
  if(inputId>0){if(!builtIn)return "麦克风路由已改变，喊麦停止";if(input>0&&inputId!=input)return "麦克风设备已改变，喊麦停止";input=inputId;}
  else if(input>0||elapsedMs>=3000)return "麦克风路由无法确认，喊麦停止";
  if(outputId>0){if(output>0&&outputId!=output)return "音响输出设备已改变，喊麦停止";output=outputId;}
  else if(output>0||elapsedMs>=3000)return "音响输出路由无法确认，喊麦停止";
  return "";
 }
 public boolean uses(int id){return id>0&&(id==input||id==output);}
}
