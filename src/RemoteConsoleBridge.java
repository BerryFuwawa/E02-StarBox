package com.e02.rootconsole;

import java.io.Closeable;
import java.io.IOException;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** Holds the self-hosted webpage endpoint while the actual console is recovering. */
final class RemoteConsoleBridge implements Closeable {
    interface Target { boolean accept(Socket socket); }

    private final ServerSocket listener;
    private final Target target;
    private final Thread thread;

    static RemoteConsoleBridge open(Target target)throws IOException {
        return open(target,8950,8999);
    }
    static RemoteConsoleBridge open(Target target,int first,int last)throws IOException {
        for(int port=first;port<=last;port++){
            ServerSocket listener=new ServerSocket();
            try{
                listener.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),port),8);
                return new RemoteConsoleBridge(listener,target);
            }catch(BindException busy){listener.close();}
            catch(IOException failure){listener.close();throw failure;}
            catch(RuntimeException failure){try{listener.close();}catch(IOException ignored){}throw failure;}
        }
        throw new BindException("网页回传入口暂不可用");
    }
    private RemoteConsoleBridge(ServerSocket listener,Target target){
        this.listener=listener;this.target=target;
        thread=new Thread(this::listen,"starbox-remote-console");thread.setDaemon(true);thread.start();
    }
    int port(){return listener.getLocalPort();}
    boolean available(){return !listener.isClosed();}
    private void listen(){
        while(!listener.isClosed()){
            Socket socket;
            try{socket=listener.accept();}catch(IOException closed){close();break;}
            boolean accepted=false;
            try{accepted=target.accept(socket);}catch(RuntimeException ignored){}
            if(!accepted){
                try{
                    socket.setSoTimeout(1000);
                    int matched=0;byte[] end={'\r','\n','\r','\n'};
                    for(int i=0;i<16384&&matched<end.length;i++){
                        int value=socket.getInputStream().read();if(value<0)break;
                        matched=value==end[matched]?matched+1:(value=='\r'?1:0);
                    }
                    byte[] body="网页回传暂不可用，请稍后重试".getBytes(StandardCharsets.UTF_8);
                    String head="HTTP/1.1 503 Service Unavailable\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: "+body.length+"\r\nConnection: close\r\n\r\n";
                    socket.getOutputStream().write(head.getBytes(StandardCharsets.US_ASCII));
                    socket.getOutputStream().write(body);
                }catch(IOException ignored){}finally{try{socket.close();}catch(IOException ignored){}}
            }
        }
    }
    public void close(){try{listener.close();}catch(IOException ignored){}}
}
