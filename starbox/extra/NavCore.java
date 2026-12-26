package com.e02.starbox.preview;
import java.util.*;
/** Pure state machine. This preview never calls a vehicle setter. */
public final class NavCore {
 public interface Clock { long now(); }
 private final Clock clock; private int owner=-1; private String session=""; private long last;
 public volatile int laneCount;private int[] recommendedLanes=new int[0];
 public synchronized int[] recommendedLanes(){return recommendedLanes.clone();}
 public volatile String road="", turn="none"; public volatile int distance=-1; public volatile long sequence=-1;
 public NavCore(Clock clock) { this.clock=clock; }
 public synchronized String begin(int uid) { expire(); if(owner!=-1) return ""; owner=uid; session=UUID.randomUUID().toString(); last=clock.now(); sequence=-1; return session; }
 public synchronized boolean owns(int uid,String id) { expire(); return owner==uid && session.equals(id) && !session.isEmpty(); }
 public synchronized String submit(int uid,String id,long seq,String road,int metres,String turn) {
  return submit(uid,id,seq,road,metres,turn,0,new int[0]);
 }
 public synchronized String submit(int uid,String id,long seq,String road,int metres,String turn,int lanes,int[] recommended) {
  if(!owns(uid,id)) return "NO_SESSION";
  if(seq<=sequence) return "STALE_SEQUENCE";
  if(road==null || road.codePointCount(0,road.length())>64 || road.matches("(?s).*[\\p{Cntrl}].*")) return "INVALID_ROAD";
  if(metres < -1 || metres>1000000) return "INVALID_DISTANCE";
  if(!Arrays.asList("none","straight","left","right","uturn","arrive").contains(turn)) return "INVALID_TURN";
  if(lanes<0||lanes>16||recommended==null||recommended.length>lanes)return "INVALID_LANES";java.util.HashSet<Integer> unique=new java.util.HashSet<>();for(int lane:recommended)if(lane<0||lane>=lanes||!unique.add(lane))return "INVALID_LANES";
  laneCount=lanes;recommendedLanes=recommended.clone();this.road=road; distance=metres; this.turn=turn; sequence=seq; last=clock.now(); return "PREVIEW_ONLY";
 }
 public synchronized boolean end(int uid,String id) { if(!owns(uid,id)) return false; clear(); return true; }
 public synchronized void revoke(int uid) { if(owner==uid) clear(); }
 public synchronized void clear() {owner=-1; session=""; laneCount=0;recommendedLanes=new int[0];road="";turn="none";distance=-1;sequence=-1;}
 public synchronized void expire() { if(owner!=-1 && clock.now()-last>=15000) clear(); }
 public synchronized boolean active() {expire();return owner!=-1;}
}
