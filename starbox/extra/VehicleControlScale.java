package com.e02.starbox.preview;
/** Verified ranges only. Display percentages describe the actual OEM control range. */
public final class VehicleControlScale {
 public final int min,max,step;
 public VehicleControlScale(int min,int max,int step){if(min>=max||step<1)throw new IllegalArgumentException("无效范围");this.min=min;this.max=max;this.step=step;}
 public int percent(int actual){if(actual<min||actual>max)throw new IllegalArgumentException("当前值超出范围");return (int)Math.round((actual-min)*100.0/(max-min));}
 public int value(int percent){int p=Math.max(0,Math.min(100,percent));long steps=Math.round((max-min)*(p/100.0)/step);return Math.max(min,Math.min(max,min+(int)steps*step));}
}
