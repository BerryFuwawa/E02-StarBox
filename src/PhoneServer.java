package com.e02.rootconsole;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A separate, unprivileged text companion. It has no command execution endpoint. */
public final class PhoneServer implements Closeable {
 public interface Target { String send(String text, boolean toFocus,String expectedFocus) throws Exception; }
 private final ServerSocket listener;
 private final byte[] page;
 private final Target target;private final java.util.function.Consumer<String> events;private void event(String name){try{events.accept(name);}catch(RuntimeException ignored){}}
 private final SecureRandom random=new SecureRandom();
 private final LongSupplier nanoTime;
 private final ThreadPoolExecutor workers=new ThreadPoolExecutor(5,5,0,TimeUnit.SECONDS,new ArrayBlockingQueue<Runnable>(12));
 private final Set<Socket> clients=Collections.synchronizedSet(new HashSet<Socket>());
 private final AtomicBoolean polling=new AtomicBoolean();
 private volatile Set<String> authorities=Collections.emptySet();
 private volatile boolean closed;
 private String pin,session="",focus="未选择输入框",clipboard="",settingsBackup="",result="";
 static final long RECOVERY_LIFETIME_MILLIS = TimeUnit.MINUTES.toMillis(5);
 private static final String RECOVERY_ROUTE = "/api/recovery-archive/";
 private static final String RECOVERY_HEADERS = "Accept-Ranges: bytes\r\n"
         + "Content-Disposition: attachment; filename=\"E02-Starbox-Recovery.zip\"\r\n";
 private static final Pattern RECOVERY_RANGE = Pattern.compile("bytes=([0-9]*)-([0-9]*)", Pattern.CASE_INSENSITIVE);
 private File recoveryArchive;
 private String recoveryToken = "";
 private long recoveryDeadline;
 private Socket recoveryDownload;
 private boolean sensitive;
 private int failures;
 private long lockedUntil,pinDeadline,lastSeen,revision=1;
 public PhoneServer(int port,byte[] page,Target target)throws IOException {this(port,page,target,name->{});}
 public PhoneServer(int port,byte[] page,Target target,java.util.function.Consumer<String> events)throws IOException {
  this(port,page,target,events,System::nanoTime);
 }
 PhoneServer(int port,byte[] page,Target target,java.util.function.Consumer<String> events,LongSupplier nanoTime)throws IOException {
  this.events=events;
  this.nanoTime=nanoTime;
  this.page=page;this.target=target;listener=new ServerSocket();listener.setReuseAddress(true);
  try{listener.bind(new InetSocketAddress("0.0.0.0",port),8);}catch(IOException e){listener.close();throw e;}resetPairing();
 }
 public int port(){return listener.getLocalPort();}
 public synchronized String pin(){if(nanoTime.getAsLong()>pinDeadline&&!paired()&&!recoveryAvailable())resetPairing();return pin;}
 public synchronized boolean paired(){return !session.isEmpty()&&nanoTime.getAsLong()-lastSeen<TimeUnit.SECONDS.toNanos(60);}
 public void setHosts(Collection<String> hosts){Set<String> fresh=new HashSet<>();for(String h:hosts)fresh.add(h+":"+port());authorities=Collections.unmodifiableSet(fresh);}
 public synchronized void resetPairing(){pin=String.format(Locale.US,"%04d",random.nextInt(10000));pinDeadline=nanoTime.getAsLong()+TimeUnit.MINUTES.toNanos(10);session="";clipboard="";settingsBackup="";clearRecovery();sensitive=false;result="";lastSeen=0;revision++;notifyAll();}
 public synchronized void focus(String label){String value=label==null?"未选择输入框":label;if(!value.equals(focus)){focus=value;revision++;notifyAll();}}
 public synchronized String focusLabel(){return focus;}
 public synchronized void copied(String text,boolean secret){clipboard=text==null?"":text;sensitive=secret;revision++;notifyAll();}
 synchronized boolean offerSettingsBackup(String backup) {
  if(closed || !paired()) return false;
  settingsBackup=backup;
  revision++;
  notifyAll();
  return true;
 }
 synchronized String recoveryPairing() {
  return !closed && paired() ? session : null;
 }
 synchronized boolean offerRecoveryArchive(String pairing, File file) {
  if (closed || !paired() || !session.equals(pairing)) return false;
  clearRecovery();
  recoveryArchive = file;
  recoveryToken = token();
  recoveryDeadline = nanoTime.getAsLong() + TimeUnit.MILLISECONDS.toNanos(RECOVERY_LIFETIME_MILLIS);
  result = "";
  revision++;
  notifyAll();
  return true;
 }
 synchronized void expireRecoveryArchive(File file) {
  if (recoveryArchive != file) return;
  clearRecovery();
  revision++;
  notifyAll();
 }
 private boolean recoveryAvailable() {
  return recoveryArchive != null && nanoTime.getAsLong() - recoveryDeadline < 0;
 }
 private void clearRecovery() {
  if (recoveryDownload != null) {
   try { recoveryDownload.close(); } catch (IOException ignored) { }
   recoveryDownload = null;
  }
  if (recoveryArchive != null) recoveryArchive.delete();
  recoveryArchive = null;
  recoveryToken = "";
  recoveryDeadline = 0;
 }
 private String token() {
  byte[] bytes = new byte[32];
  random.nextBytes(bytes);
  StringBuilder value = new StringBuilder(64);
  for (byte item : bytes) value.append(String.format(Locale.US,"%02x", item & 255));
  return value.toString();
 }
 public void start(){Thread accept=new Thread(()->{while(!closed)try{Socket socket=listener.accept();clients.add(socket);try{workers.execute(()->serve(socket));}catch(RejectedExecutionException e){clients.remove(socket);socket.close();}}catch(IOException e){if(!closed)close();}},"phone-listener");accept.setDaemon(true);accept.start();}
 public static String quote(String text){StringBuilder b=new StringBuilder("\"");for(int i=0;i<text.length();i++){char c=text.charAt(i);switch(c){case '\\':b.append("\\\\");break;case '"':b.append("\\\"");break;case '\n':b.append("\\n");break;case '\r':b.append("\\r");break;case '\t':b.append("\\t");break;default:if(c<32)b.append(String.format(Locale.US,"\\u%04x",(int)c));else b.append(c);}}return b.append('"').toString();}
 private synchronized String state(){return "{\"revision\":"+revision+",\"focus\":"+quote(focus)+",\"clipboard\":"+quote(clipboard)+",\"sensitive\":"+sensitive+",\"settingsBackup\":"+quote(settingsBackup)+",\"recoveryLink\":"+quote(recoveryToken.isEmpty()?"":RECOVERY_ROUTE+recoveryToken)+",\"result\":"+quote(result)+"}";}
 private synchronized int pair(String candidate){long now=nanoTime.getAsLong();if(now<lockedUntil)return 429;if(now>pinDeadline)return 410;if(!MessageDigest.isEqual(pin.getBytes(StandardCharsets.UTF_8),candidate.getBytes(StandardCharsets.UTF_8))){if(++failures>=5){lockedUntil=now+TimeUnit.SECONDS.toNanos(30);failures=0;return 429;}return 401;}if(paired())return 409;clearRecovery();session=token();failures=0;lastSeen=now;clipboard="";settingsBackup="";sensitive=false;revision++;notifyAll();return 200;}
 private synchronized boolean authorized(String key){boolean ok=!session.isEmpty()&&MessageDigest.isEqual(session.getBytes(StandardCharsets.UTF_8),key.getBytes(StandardCharsets.UTF_8));if(ok)lastSeen=nanoTime.getAsLong();return ok;}
 private static String line(InputStream input)throws IOException{ByteArrayOutputStream b=new ByteArrayOutputStream();int c;while((c=input.read())!=-1){if(c=='\n')break;if(c!='\r')b.write(c);if(b.size()>8192)throw new IOException("header");}return c==-1&&b.size()==0?null:b.toString("ISO-8859-1");}
 private static String body(InputStream in,Map<String,String> h)throws IOException{if(h.containsKey("transfer-encoding"))throw new IOException("不支持分块请求");if(!h.getOrDefault("content-type","").toLowerCase(Locale.US).startsWith("text/plain"))throw new IOException("请发送文本");int length;try{length=Integer.parseInt(h.getOrDefault("content-length","-1"));}catch(Exception e){throw new IOException("内容长度无效");}if(length<0||length>262144)throw new IOException("内容过长");byte[] b=new byte[length];new DataInputStream(in).readFully(b);String text=new String(b,StandardCharsets.UTF_8);if(text.length()>65536)throw new IOException("最多支持 65536 个字符");return text;}
 private void serve(Socket client){try{Socket socket=client;socket.setSoTimeout(8000);InputStream in=socket.getInputStream();String first=line(in);if(first==null)return;String[] request=first.split(" ");if(request.length!=3){reply(socket,400,"text/plain","请求格式无效");return;}Map<String,String> h=new HashMap<>();String l;int size=first.length();while((l=line(in))!=null&&!l.isEmpty()){size+=l.length();int colon=l.indexOf(':');if(size>16384||colon<1||h.put(l.substring(0,colon).trim().toLowerCase(Locale.US),l.substring(colon+1).trim())!=null){reply(socket,400,"text/plain","请求头无效");return;}}
  String host=h.getOrDefault("host","");if(!authorities.contains(host)){reply(socket,403,"text/plain","地址无效");return;}
  String origin=h.get("origin");if(origin!=null&&!origin.equals("http://"+host)){reply(socket,403,"text/plain","来源无效");return;}
  String path=request[1];boolean post="POST".equals(request[0]);
  if("GET".equals(request[0])&&path.equals("/")){reply(socket,200,"text/html; charset=utf-8",page);return;}
  boolean head = "HEAD".equals(request[0]);
  if((head || "GET".equals(request[0]))&&path.startsWith(RECOVERY_ROUTE)){
   downloadRecovery(socket,path.substring(RECOVERY_ROUTE.length()),head,h);
   return;
  }
  if(post&&path.equals("/api/pair")){int code=pair(body(in,h).trim());event(code==200?"手机配对成功":"手机配对失败");String payload; synchronized(this){payload=code==200?"{\"session\":"+quote(session)+"}":"{\"error\":"+quote(code==429?"连续输错，请等待 30 秒":code==409?"已有手机连接，请在车机解除连接":code==410?"连接码已过期，请在车机刷新":"连接码错误")+"}";}reply(socket,code,"application/json",payload);return;}
  if(!(path.startsWith("/api/events?")||path.equals("/api/focus")||path.equals("/api/clipboard")||path.equals("/api/disconnect"))){reply(socket,404,"text/plain","没有此功能");return;}
  String key=h.getOrDefault("x-starbox-session","");if(!authorized(key)){event("手机请求认证失败");reply(socket,401,"application/json","{\"error\":\"连接已失效，请重新扫码\"}");return;}
  if("GET".equals(request[0])&&path.startsWith("/api/events?")){long since;try{since=Long.parseLong(path.substring(path.indexOf('?')+1).replace("since=",""));}catch(Exception e){reply(socket,400,"text/plain","接收请求无效，请重新连接");return;}if(!polling.compareAndSet(false,true)){reply(socket,409,"text/plain","正在接收内容，请勿重复打开页面");return;}String data;try{synchronized(this){long deadline=nanoTime.getAsLong()+TimeUnit.SECONDS.toNanos(20);while(!closed&&revision<=since&&session.equals(key)){long remaining=deadline-nanoTime.getAsLong();if(remaining<=0)break;TimeUnit.NANOSECONDS.timedWait(this,remaining);}if(closed||!session.equals(key)){reply(socket,401,"text/plain","连接已结束");return;}lastSeen=nanoTime.getAsLong();data=state();}}finally{polling.set(false);}reply(socket,200,"application/json; charset=utf-8",data);return;}
  if(!post){reply(socket,405,"text/plain","请求方式无效");return;}
  if(path.equals("/api/disconnect")){event("手机连接结束");resetPairing();reply(socket,200,"application/json","{\"ok\":true}");return;}
  String text=body(in,h);if(text.isEmpty()){reply(socket,400,"application/json","{\"error\":\"请先输入内容\"}");return;}
  String expected=URLDecoder.decode(h.getOrDefault("x-starbox-target",""),"UTF-8");if(path.equals("/api/focus")&&!expected.equals(focusLabel())){reply(socket,409,"application/json; charset=utf-8","{\"error\":\"当前输入框已切换，请确认后重新发送\"}");return;}String message;try{message=target.send(text,path.equals("/api/focus"),expected);}catch(Exception e){reply(socket,409,"application/json; charset=utf-8","{\"error\":"+quote(e.getMessage()==null?"发送失败，请重试":e.getMessage())+"}");return;}synchronized(this){result=message;revision++;notifyAll();}reply(socket,200,"application/json; charset=utf-8","{\"ok\":true,\"message\":"+quote(message)+"}");
 }catch(Exception e){try{reply(client,400,"application/json","{\"error\":"+quote(e.getMessage()==null?"发送失败，请重试":e.getMessage())+"}");}catch(Exception ignored){}}finally{clients.remove(client);try{client.close();}catch(Exception ignored){}}}
 private static void reply(Socket s,int status,String type,String body)throws IOException{reply(s,status,type,body.getBytes(StandardCharsets.UTF_8));}
 private static void reply(Socket s,int status,String type,byte[] body)throws IOException{OutputStream out=s.getOutputStream();headers(out,status,type,body.length,"");out.write(body);out.flush();}
 private static void headers(OutputStream out, int status, String type, long length, String extra) throws IOException {
  out.write(("HTTP/1.1 "+status+" Result\r\nContent-Type: "+type+"\r\nContent-Length: "+length+"\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nContent-Security-Policy: default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'\r\n"+extra+"\r\n").getBytes(StandardCharsets.US_ASCII));
 }
 private static final class RecoveryRange {
  final long first, last;

  RecoveryRange(long first, long last) {
   this.first = first;
   this.last = last;
  }

  long length() {
   return last >= first ? last - first + 1 : 0;
  }

  static RecoveryRange parse(String header, long length) {
   if (header == null) return null;
   Matcher match = RECOVERY_RANGE.matcher(header);
   if (!match.matches()) return null;
   String first = match.group(1), last = match.group(2);
   if (first.isEmpty()) {
    if (last.isEmpty()) return null;
    return new RecoveryRange(length - Math.min(length, position(last)), length - 1);
   }
   long start = position(first);
   long end = last.isEmpty() ? length - 1 : Math.min(length - 1, position(last));
   return new RecoveryRange(start,end);
  }

  private static long position(String digits) {
   try {
    return Long.parseLong(digits);
   } catch (NumberFormatException overflow) {
    return Long.MAX_VALUE;
   }
  }
 }

 private static void recoveryMissing(Socket socket, boolean head) throws IOException {
  String type = "text/plain; charset=utf-8";
  byte[] body = "恢复包已失效，请在车机重新发送。".getBytes(StandardCharsets.UTF_8);
  if (head) headers(socket.getOutputStream(),404,type,body.length,"");
  else reply(socket,404,type,body);
 }

 private void downloadRecovery(Socket socket, String token, boolean head, Map<String,String> requestHeaders) throws IOException {
  final FileInputStream archive;
  final long length;
  final RecoveryRange range;
  final String responseHeaders;
  final String requestedRange = requestHeaders.get("range");
  synchronized (this) {
   if (closed || recoveryArchive == null || !recoveryToken.equals(token)) {
    recoveryMissing(socket,head);
    return;
   }
   if (!recoveryAvailable() || !recoveryArchive.isFile()) {
    expireRecoveryArchive(recoveryArchive);
    recoveryMissing(socket,head);
    return;
   }
   length = recoveryArchive.length();
   String validator = "\"recovery-" + recoveryToken + "\"";
   responseHeaders = RECOVERY_HEADERS + "ETag: " + validator + "\r\n";
   if (head) {
    headers(socket.getOutputStream(),200,"application/zip",length,responseHeaders);
    return;
   }
   String ifRange = requestHeaders.get("if-range");
   range = RecoveryRange.parse(ifRange == null || validator.equals(ifRange) ? requestedRange : null,length);
   if (range != null && range.length() == 0) {
    headers(socket.getOutputStream(),416,"application/zip",0,responseHeaders+"Content-Range: bytes */"+length+"\r\n");
    return;
   }
   if (recoveryDownload != null) {
    reply(socket,409,"text/plain; charset=utf-8","恢复包正在下载，请在浏览器的下载列表查看。");
    return;
   }
   try {
    archive = new FileInputStream(recoveryArchive);
   } catch (FileNotFoundException missing) {
    expireRecoveryArchive(recoveryArchive);
    recoveryMissing(socket,false);
    return;
   }
   recoveryDownload = socket;
  }
  boolean sent = false;
  try (FileInputStream input = archive) {
   OutputStream output = socket.getOutputStream();
   long remaining = length;
   if (range == null) {
    headers(output,200,"application/zip",length,responseHeaders);
   } else {
    input.getChannel().position(range.first);
    remaining = range.length();
    String contentRange = "Content-Range: bytes "+range.first+"-"+range.last+"/"+length+"\r\n";
    headers(output,206,"application/zip",remaining,responseHeaders+contentRange);
   }
   byte[] buffer = new byte[64 * 1024];
   while (remaining > 0) {
    int count = input.read(buffer,0,(int)Math.min(buffer.length,remaining));
    if (count < 0) throw new EOFException("Recovery archive ended before the advertised length");
    output.write(buffer,0,count);
    remaining -= count;
   }
   output.flush();
   sent = true;
  } catch (IOException interrupted) {
   event("恢复包发送中断");
  } finally {
   synchronized (this) {
    if (recoveryDownload == socket) {
     recoveryDownload = null;
     if (sent && requestedRange == null) {
      clearRecovery();
      result = "车机已发送恢复包，请在浏览器的下载列表核对。";
      revision++;
      notifyAll();
     } else if (!sent) {
      result = "恢复包传输中断，可以再次下载。";
      revision++;
      notifyAll();
     }
    }
   }
  }
  if (sent && range == null) event("恢复包已发送");
 }
 public void close(){closed=true;synchronized(this){session="";clipboard="";settingsBackup="";clearRecovery();revision++;notifyAll();}try{listener.close();}catch(Exception ignored){}synchronized(clients){for(Socket s:clients)try{s.close();}catch(Exception ignored){}clients.clear();}workers.shutdownNow();}
}
