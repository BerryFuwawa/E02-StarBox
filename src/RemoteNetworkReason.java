package com.e02.rootconsole;
/** Fixed status text only. Network keys may contain private addresses and are never returned. */
final class RemoteNetworkReason {
 private static final java.util.regex.Pattern UNREACHABLE = java.util.regex.Pattern.compile(
     "connect to server error: dial tcp (?:([0-9.]+)|\\[([0-9a-fA-F:.]+)\\]):[0-9]+: connect: network is unreachable$");

 static String unreachableTarget(String line) {
  java.util.regex.Matcher match = UNREACHABLE.matcher(line);
  if (!match.find()) return null;
  return match.group(1) != null ? match.group(1) : match.group(2);
 }
 private static final java.util.regex.Pattern CLIENT_EVENT = java.util.regex.Pattern.compile(
     "^[^\\[]*\\[[A-Z]\\] \\[client/(service|control)\\.go:[0-9]+\\] (?:\\[[^\\]]*\\] )?(.*)$");

 enum ConnectionEvent { LOGIN, RECONNECT, OTHER }

 static ConnectionEvent connectionEvent(String line, boolean wasConnected) {
  java.util.regex.Matcher match = CLIENT_EVENT.matcher(line);
  if (!match.matches()) return ConnectionEvent.OTHER;
  String message = match.group(2);
  if ("control".equals(match.group(1))) {
   return "heartbeat timeout".equals(message) ? ConnectionEvent.RECONNECT : ConnectionEvent.OTHER;
  }
  if (message.startsWith("login to server success, get run id [")) return ConnectionEvent.LOGIN;
  if (message.startsWith("connect to server error:") || message.startsWith("new control error:") ||
      (wasConnected && "try to connect to server...".equals(message))) return ConnectionEvent.RECONNECT;
  return ConnectionEvent.OTHER;
 }
 static String changed(String previous,String current){
  if(previous==null||current==null)return "默认连接信息已变化，正在重新建立远程通道";
  String[] before=previous.split("\\|",-1),after=current.split("\\|",-1);
  if(before.length!=after.length||(before.length!=3&&before.length!=5))return "默认连接信息已变化，正在重新建立远程通道";
  if(!before[0].equals(after[0]))return "默认网络已切换，正在重新建立远程通道";
  if(!before[1].equals(after[1]))return "网络接口已变化，正在重新建立远程通道";
  if(!before[2].equals(after[2]))return "网络解析设置已变化，正在重新建立远程通道";
  if(before.length==5&&!before[3].equals(after[3]))return "网络地址已变化，正在重新建立远程通道";
  if(before.length==5&&!before[4].equals(after[4]))return "网络路由已变化，正在重新建立远程通道";
  return "默认连接信息未变化";
 }
 private RemoteNetworkReason(){}
}
