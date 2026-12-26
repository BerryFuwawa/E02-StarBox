package com.e02.rootconsole;
import android.content.Context;
/** Reuses seven-day/size-bounded application log; only fixed event names cross this adapter. */
public final class FeatureEventLog {
 public static void audio(Context c,String mode,long duration,long underruns,long readErrors,long writeErrors,boolean aec,boolean failed){String name="native".equals(mode)?"原生共享":"java40split".equals(mode)?"精简连续供声":"java40".equals(mode)?"精简缓冲":"标准";AppLog.record(c.getFilesDir(),"喊麦诊断",name+" · "+duration/1000+"秒 · "+(failed?"异常停止":"已停止")+" · 输出欠载"+underruns+" · 读写异常"+readErrors+"/"+writeErrors+" · 回声抑制"+(aec?"开启":"未开启"));}

 public static void record(Context context,String event){String fixed=null;
  if("USB设备连接状态变化".equals(event))fixed="USB设备连接状态变化";
  else if("投送网络已恢复，请在手机重新选择设备".equals(event))fixed="视频接收网络已恢复";
  else if("播放请求未完成，请查看播放状态".equals(event))fixed="视频播放请求未完成";
  else if("视频接收已停止".equals(event))fixed="视频接收已停止";
  else if("设备发现监听中断".equals(event))fixed="视频设备发现监听中断";
  else if("接收连接异常".equals(event))fixed="视频接收连接异常";
  else if("运行中".equals(event))fixed="喊麦已开始";
  else if("已停止".equals(event))fixed="喊麦已停止";
  else if("音频不可用".equals(event))fixed="喊麦音频不可用";
  else if("PLAYER_CONTROL_EXTERNAL_CHANGE".equals(event))fixed="检测到外部调节，已保留当前设置";
  else if("PLAYER_CONTROL_APPLY_FAILED".equals(event))fixed="播放器调节未确认";
  else if("PLAYER_CONTROL_RESTORED".equals(event))fixed="播放器原设置已恢复";
  else if("PLAYER_CONTROL_RESTORE_PENDING".equals(event))fixed="播放器设置待恢复核对";
  else if("PLAYER_MEDIA_READ_OK".equals(event))fixed="已读取原厂媒体音量";
  else if("PLAYER_BRIGHTNESS_AUTO_READ_OK".equals(event))fixed="已读取车机亮度，当前为自动亮度";
  else if("PLAYER_BRIGHTNESS_MANUAL_READ_OK".equals(event))fixed="已读取车机亮度，当前为手动亮度";
  else if("PLAYER_CONTROL_READ_FAILED".equals(event))fixed="车机调节状态读取未完成";
  if(fixed!=null)AppLog.record(context.getFilesDir(),"媒体与硬件",fixed);
 }
}
