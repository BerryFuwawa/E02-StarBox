package com.e02.rootconsole;
import java.io.*;import java.nio.charset.StandardCharsets;import java.util.*;import java.util.concurrent.*;import java.util.concurrent.atomic.*;
/** Typed, bounded operation journal. No command, output, content or exception text is accepted. */
public final class OperationLog {
 public enum Result { STARTED,DISPATCHED,SUCCEEDED,FAILED,TIMEOUT,CANCELLED,UNKNOWN,STATE }
 private static final long LIMIT=8L*1024*1024,PART=1024*1024;private static final Object IO=new Object();
 private static final ArrayBlockingQueue<String> QUEUE=new ArrayBlockingQueue<>(512);
 private static final AtomicLong NEXT=new AtomicLong(),DROPPED=new AtomicLong();private static final String SESSION=UUID.randomUUID().toString().replace("-","");
 private static final ThreadLocal<String> TRACE=new ThreadLocal<>();private static volatile File directory;private static volatile String version="unknown";private static volatile boolean failed;private static long part,lastMaintenance;
 private static final ConcurrentHashMap<String,CountDownLatch> barriers=new ConcurrentHashMap<>();
 static {Thread worker=new Thread(()->{while(true)try{String first=QUEUE.take();List<String> batch=new ArrayList<>();batch.add(first);QUEUE.drainTo(batch,127);synchronized(IO){File dir=directory;if(dir==null)continue;maintain(dir,System.currentTimeMillis());File f=new File(dir,"operations-"+SESSION+"-"+part+".slog");if(f.length()>PART){part++;f=new File(dir,"operations-"+SESSION+"-"+part+".slog");}try(FileOutputStream out=new FileOutputStream(f,true)){for(String line:batch)if(!line.startsWith("@"))out.write(line.getBytes(StandardCharsets.UTF_8));out.getFD().sync();}for(String line:batch){CountDownLatch done=barriers.get(line);if(done!=null)done.countDown();}failed=false;}}catch(InterruptedException stop){Thread.currentThread().interrupt();return;}catch(Exception unavailable){failed=true;DROPPED.incrementAndGet();}},"starbox-operation-log");worker.setDaemon(true);worker.start();}
 public static void initialize(File dir,String installedVersion){directory=dir;version=safe(installedVersion);}
 static void ensure(File dir){if(directory==null)initialize(dir,"unknown");}
 public static String begin(String module,String action){String id=SESSION.substring(0,8)+"-"+NEXT.incrementAndGet();event(id,module,action,Result.STARTED,0);return id;}
 public static void attach(String id){if(id!=null&&id.matches("[a-f0-9]{8}-[0-9]+"))TRACE.set(id);}
 public static void detach(){TRACE.remove();}
 public static String current(){String id=TRACE.get();return id==null?"-":id;}
 public static void event(String id,String module,String action,Result result,long millis){if(directory==null||"执行命令".equals(action)||(result!=Result.FAILED&&result!=Result.TIMEOUT))return;String line=System.currentTimeMillis()+"\t"+System.nanoTime()+"\t"+safe(version)+"\t"+SESSION+"\t"+(id!=null&&id.matches("[a-f0-9]{8}-[0-9]+")?id:"-")+"\t"+OperationLabels.name(module)+"\t"+OperationLabels.name(action)+"\t"+result.name()+"\t"+Math.max(0,millis)+"\n";if(!QUEUE.offer(line))DROPPED.incrementAndGet();}
 public static void status(File dir,String category,String text){ensure(dir);}

 public static String safe(String s){if(s==null)return "-";s=s.replace('\t',' ').replace('\r',' ').replace('\n',' ');return s.substring(0,Math.min(s.length(),200));}
 static String redact(String s){return OperationLabels.status(safe(s));}
 static boolean owned(File f){return f.getName().matches("operations-[a-f0-9]{32}-[0-9]+\\.slog");}
 static File[] files(File dir){File[] a=dir.listFiles((d,n)->n.matches("operations-[a-f0-9]{32}-[0-9]+\\.slog"));return a==null?new File[0]:a;}
 static void maintain(File dir,long now){if(now-lastMaintenance<1000)return;lastMaintenance=now;File[] files=files(dir);Arrays.sort(files,Comparator.comparingLong(File::lastModified));long total=LogRetention.bytes(dir);for(File f:files)total+=f.length();for(File f:files)if(now-f.lastModified()>LogRetention.millis(dir)||total>LIMIT-PART){long n=f.length();if(f.delete())total-=n;}}
 public static String health(){return (failed?"日志写入失败，请检查存储空间。 ":"")+"队列丢弃或合并记录："+DROPPED.get();}
 public static boolean flush(long millis){String key="@"+UUID.randomUUID().toString();CountDownLatch latch=new CountDownLatch(1);barriers.put(key,latch);if(!QUEUE.offer(key)){barriers.remove(key);return false;}try{return latch.await(millis,TimeUnit.MILLISECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();return false;}finally{barriers.remove(key);}}
 public static List<String[]> read(File dir)throws IOException{List<String[]> rows=new ArrayList<>();long now=System.currentTimeMillis();synchronized(IO){maintain(dir,now);for(File f:files(dir)){if(f.length()>PART+512*4096)continue;try(BufferedReader in=new BufferedReader(new InputStreamReader(new FileInputStream(f),StandardCharsets.UTF_8))){String line;while((line=in.readLine())!=null){String[] v=line.split("\t",-1);try{if(v.length==9&&Long.parseLong(v[0])>now-LogRetention.millis(dir)&&Long.parseLong(v[0])<=now)rows.add(v);}catch(NumberFormatException ignored){}}}}}rows.sort((a,b)->Long.compare(Long.parseLong(b[0]),Long.parseLong(a[0])));return rows;}
 public static void clear(File dir){synchronized(IO){QUEUE.clear();part++;for(File f:files(dir))if(!f.delete())failed=true;}}
 public static void button(File directory,String label,Runnable action){ensure(directory);if(label!=null&&(label.matches("[0-9.]")||label.equals("← 退格")||label.equals("清空"))){action.run();return;}String name=OperationLabels.name(label);String id=begin("界面",name);attach(id);long start=System.nanoTime();try{action.run();event(id,"界面",name,Result.DISPATCHED,(System.nanoTime()-start)/1000000);}catch(RuntimeException error){event(id,"界面",name,Result.FAILED,(System.nanoTime()-start)/1000000);throw error;}finally{detach();}}
}
