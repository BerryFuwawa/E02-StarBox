package com.e02.starbox.preview;

import com.e02.rootconsole.NavigationLaneCodec;
import com.e02.rootconsole.NavigationLaneFields;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Pure editor state. A snapshot is immutable and never shares mutable arrays with the caller. */
public final class NavigationLaneSelection {
    public static final int NONE=NavigationLaneCodec.NO_RECOMMENDATION;
    private int[] background={0,0,0},recommended={NONE,0,NONE};
    public static final class Snapshot {
        private final int[] background,recommended;
        Snapshot(int[] background,int[] recommended){this.background=background.clone();this.recommended=recommended.clone();}
        public int count(){return background.length;}
        public int[] background(){return background.clone();}
        public int[] recommended(){return recommended.clone();}
        public NavigationLaneFields fields(){return new NavigationLaneFields(background,recommended);}
    }
    public synchronized Snapshot snapshot(){return new Snapshot(background,recommended);}
    public synchronized int count(){return background.length;}
    public synchronized void count(int n){
        if(n<1||n>8)throw new IllegalArgumentException("车道数量需为1至8");
        int before=background.length;background=Arrays.copyOf(background,n);recommended=Arrays.copyOf(recommended,n);
        if(n>before)Arrays.fill(recommended,before,n,NONE);
    }
    private void index(int i){if(i<0||i>=background.length)throw new IllegalArgumentException("车道不存在");}
    private static boolean supported(int back,int front){try{NavigationLaneCodec.encode(new int[]{back},new int[]{front});return true;}catch(IllegalArgumentException invalid){return false;}}
    public synchronized int background(int i){index(i);return background[i];}
    public synchronized int recommended(int i){index(i);return recommended[i];}
    /** Returns true when the old recommendation cannot be used with the new shape. */
    public synchronized boolean background(int i,int value){
        index(i);if(!supported(value,NONE))throw new IllegalArgumentException("暂不支持这种车道方向");
        boolean reset=!supported(value,recommended[i]);background[i]=value;if(reset)recommended[i]=NONE;return reset;
    }
    public synchronized void recommended(int i,int value){index(i);if(!supported(background[i],value))throw new IllegalArgumentException("推荐方向与车道方向不匹配");recommended[i]=value;}
    public synchronized int[] recommendationChoices(int i){
        index(i);List<Integer> values=new ArrayList<>();values.add(NONE);
        for(int candidate:new int[]{0,1,3,5,8,21,23})if(supported(background[i],candidate))values.add(candidate);
        int[] result=new int[values.size()];for(int n=0;n<result.length;n++)result[n]=values.get(n);return result;
    }
}
