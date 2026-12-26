// SPDX-License-Identifier: GPL-3.0-only
package com.e02.starbox.preview;

/** Receiver requests a display format; the sender still negotiates the actual stream. */
public final class MirrorDisplaySettings {
 public final String resolution;public final int width,height,fps;
 private MirrorDisplaySettings(String resolution,int width,int height,int fps){this.resolution=resolution;this.width=width;this.height=height;this.fps=fps;}
 public static MirrorDisplaySettings create(String resolution,String fps){
  if(!"720p".equals(resolution)&&!"1080p".equals(resolution))throw new IllegalArgumentException("请选择720P或1080P");
  if(!"30".equals(fps)&&!"60".equals(fps))throw new IllegalArgumentException("请选择30帧或60帧");
  return new MirrorDisplaySettings(resolution,"1080p".equals(resolution)?1920:1280,"1080p".equals(resolution)?1080:720,Integer.parseInt(fps));
 }
 public static MirrorDisplaySettings read(String resolution,String fps){return create("1080p".equals(resolution)?"1080p":"720p","60".equals(fps)?"60":"30");}
 public String resolutionLabel(){return "1080p".equals(resolution)?"1080P":"720P";}
 public String fpsLabel(){return fps+"帧";}
 public boolean same(MirrorDisplaySettings other){return other!=null&&width==other.width&&height==other.height&&fps==other.fps;}
}
