package com.e02.starbox.preview;
import java.nio.charset.StandardCharsets;
/** Semantic translation only. No Binder/Root/vehicle setter. OEM-static evidence, not screen verification. */
public final class OemNavigationTranslator {
 public static final String EVIDENCE="P145_OEM_DEX_20261014";
 public static final class Frame {public final String road;public final int metres,turnCode;private Frame(String road,int metres,int turnCode){this.road=road;this.metres=metres;this.turnCode=turnCode;}}
 public static int direction(String semantic){
  if("left".equals(semantic))return 102;if("right".equals(semantic))return 103;if("uturn".equals(semantic))return 108;if("straight".equals(semantic))return 109;if("arrive".equals(semantic))return 115;
  throw new IllegalArgumentException("UNVERIFIED_TURN_MAPPING");
 }
 public static Frame translate(String road,int metres,String turn){
  if(road==null||road.isEmpty()||road.codePointCount(0,road.length())>16||road.getBytes(StandardCharsets.UTF_8).length>48)throw new IllegalArgumentException("ROAD_OUTSIDE_VALIDATED_TRIAL_RANGE");
  for(int i=0;i<road.length();i++)if(Character.isSurrogate(road.charAt(i))||Character.isISOControl(road.charAt(i))||Character.getType(road.charAt(i))==Character.FORMAT)throw new IllegalArgumentException("UNVERIFIED_ROAD_CHARACTER");
  if(metres<0||metres>1000000)throw new IllegalArgumentException("UNVERIFIED_DISTANCE_MAPPING");return new Frame(road,metres,direction(turn));
 }
}
