package com.e02.rootconsole;
import java.nio.charset.StandardCharsets;
/** Fixed trial field validation; no caller-controlled property IDs or command strings. */
public final class NavigationTestFields {
 public final String road,turn;public final int metres,code;public final NavigationLaneFields lanes;
 public NavigationTestFields(String road,int metres,String turn){
  this(road,metres,turn,null);
 }
 public NavigationTestFields(String road,int metres,String turn,NavigationLaneFields lanes){
  if(road==null||road.isEmpty()||road.codePointCount(0,road.length())>16||road.getBytes(StandardCharsets.UTF_8).length>48)throw new IllegalArgumentException("路名最多16个字符，且不超过48字节");
  for(int i=0;i<road.length();i++)if(Character.isSurrogate(road.charAt(i))||Character.isISOControl(road.charAt(i))||Character.getType(road.charAt(i))==Character.FORMAT)throw new IllegalArgumentException("路名包含不支持的字符");
  if(metres<0||metres>1000000)throw new IllegalArgumentException("距离需为0至1000000米");
  if("left".equals(turn))code=102;else if("right".equals(turn))code=103;else if("straight".equals(turn))code=109;else if("uturn".equals(turn))code=108;else if("arrive".equals(turn))code=115;else throw new IllegalArgumentException("请选择支持的转向");
  this.road=road;this.metres=metres;this.turn=turn;this.lanes=lanes;
 }
}
