package com.e02.rootconsole;

import java.util.Collection;
import java.util.TreeSet;

/** Snapshot identity used only in memory; no private address values are logged. */
final class RemoteNetworkKey {
    static String create(String network,String iface,Object dns,Collection<?> addresses,Collection<?> routes){
        return value(network)+"|"+value(iface)+"|"+(dns==null?"":dns.toString())+"|"+canonical(addresses)+"|"+canonical(routes);
    }
    private static String value(String value){return value==null?"":value;}
    private static String canonical(Collection<?> values){
        TreeSet<String> ordered=new TreeSet<>();
        if(values!=null)for(Object item:values)if(item!=null)ordered.add(item.toString());
        return ordered.toString();
    }
    private RemoteNetworkKey(){}
}
