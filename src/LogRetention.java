package com.e02.rootconsole;
import java.io.*;import java.nio.file.*;import java.nio.charset.StandardCharsets;
/** Small shared policy; fixed allowlist only, never scans user documents or recordings. */
final class LogRetention {
 static final int[] OPTIONS={1,3,7,14,30};static final long DAY=86400000L;
 static int days(File directory){try{File f=new File(directory,"log-retention-days");if(f.length()>8)return 7;int d=Integer.parseInt(new String(Files.readAllBytes(f.toPath()),StandardCharsets.US_ASCII).trim());for(int allowed:OPTIONS)if(d==allowed)return d;}catch(Exception ignored){}return 7;}
 static long millis(File directory){return days(directory)*DAY;}
 static synchronized void set(File directory,int days)throws IOException{boolean valid=false;for(int d:OPTIONS)valid|=d==days;if(!valid)throw new IllegalArgumentException("请选择有效的保存天数");Path temp=Files.createTempFile(directory.toPath(),"log-policy-",".tmp");try{Files.write(temp,Integer.toString(days).getBytes(StandardCharsets.US_ASCII));Files.move(temp,new File(directory,"log-retention-days").toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}finally{Files.deleteIfExists(temp);}cleanup(directory,System.currentTimeMillis());}
 static synchronized void cleanup(File directory,long now){
  // Each writer also enforces its own byte ceiling. Stale, inactive files can be removed safely.
  String[] names={"app-events.log","wake-observer-events","root-transport-events","navigation-output-events","startup-events","audio-last-session.json","developer-recovery-startup.tsv","developer-recovery-wake.tsv","developer-recovery-root.tsv"};
  for(String name:names){File f=new File(directory,name);if(f.isFile()&&f.lastModified()>0&&now-f.lastModified()>millis(directory))try{Files.deleteIfExists(f.toPath());}catch(IOException ignored){}}
  File[] temporary=directory.listFiles((d,n)->n.matches("(app-log-|wake-log-|root-transport-|navigation-log-|startup-|log-policy-|developer-recovery-).+\\.tmp"));
  if(temporary!=null)for(File f:temporary)if(now-f.lastModified()>DAY)try{Files.deleteIfExists(f.toPath());}catch(IOException ignored){}
 }
 static long bytes(File directory){long bytes=0;for(String name:new String[]{"app-events.log","wake-observer-events","root-transport-events","navigation-output-events","startup-events","audio-last-session.json"}){File f=new File(directory,name);if(f.isFile())bytes+=f.length();}return bytes;}
}
