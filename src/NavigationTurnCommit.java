package com.e02.rootconsole;
/** The verified OEM distance callback transmits the cached turn; turn alone has no sender. */
public final class NavigationTurnCommit {
 public interface Port {int distance()throws Exception;int turn()throws Exception;void writeTurn(int turn)throws Exception;void writeDistance(int metres)throws Exception;}
 public static void validate(int oldDistance,int oldTurn,int metres,int turn){if(oldDistance==metres&&oldTurn!=turn)throw new IllegalStateException("转向更新需要同时更改距离，请填写新的实际距离");}
 public static void apply(Port port,int metres,int turn)throws Exception{validate(port.distance(),port.turn(),metres,turn);port.writeTurn(turn);port.writeDistance(metres);}
}
