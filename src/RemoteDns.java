package com.e02.rootconsole;
import android.content.Context;
import android.net.*;
import java.net.*;
import java.util.List;
import java.util.regex.Pattern;
import org.json.JSONObject;
/** Linux frpc cannot read Android's per-network DNS settings from resolv.conf. */
public final class RemoteDns {
 public static String adapt(Context context,String config,String format){
  try{
   ConnectivityManager manager=(ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE);
   LinkProperties link=manager==null?null:manager.getLinkProperties(manager.getActiveNetwork());
   return adaptServers(link==null?null:link.getDnsServers(),config,format);
  }catch(RuntimeException unavailable){return config;}
 }

 static String adaptServers(List<InetAddress> servers,String config,String format){
  if(servers==null||servers.isEmpty())return config;
  InetAddress chosen=servers.get(0);
  for(InetAddress address:servers){
   if(address instanceof Inet4Address){chosen=address;break;}
  }
  String ip=chosen.getHostAddress();
  String dns=chosen instanceof Inet6Address?"["+ip+"]:53":ip+":53";
  if("json".equals(format)){
   try{
    JSONObject json=new JSONObject(config);
    if(!json.has("dnsServer"))json.put("dnsServer",dns);
    return json.toString(2);
   }catch(org.json.JSONException invalid){return config;}
  }
  if("yaml".equals(format)){
   if(!Pattern.compile("(?m)^dnsServer\\s*:").matcher(config).find())
    return "dnsServer: "+RemoteConfig.quoted(dns)+"\n"+config;
  }else if(!Pattern.compile("(?m)^\\s*dnsServer\\s*=").matcher(config).find()){
   return "dnsServer = "+RemoteConfig.quoted(dns)+"\n"+config;
  }
  return config;
 }
}
