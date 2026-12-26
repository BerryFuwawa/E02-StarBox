package com.e02.starbox.preview;
/** Rejoin after a real selected-network loss, including reconnects that retain the same IPv4. */
public final class ReceiverNetworkGate {
 public static boolean selectedLost(String lost,String selected){return lost!=null&&!lost.isEmpty()&&lost.equals(selected);}
 public static boolean rebind(boolean healthy,String previous,String current,boolean selectedLost){return !healthy||selectedLost||previous==null||!previous.equals(current);}
}
