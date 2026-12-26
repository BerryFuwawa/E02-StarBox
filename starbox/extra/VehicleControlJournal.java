package com.e02.starbox.preview;
import java.io.*;import java.nio.file.*;import java.nio.charset.StandardCharsets;
/** One tiny private record per verified control; no credentials, no media metadata. */
public final class VehicleControlJournal implements VehicleControlLease.Journal {
 private final Path target;
 public VehicleControlJournal(File directory,String field){if(!field.equals("brightness")&&!field.equals("media")&&!field.equals("auto-brightness"))throw new IllegalArgumentException("未知设置");target=new File(directory,"player-restore-"+field).toPath();}
 public synchronized void save(int original,int expected,boolean changed)throws IOException{Path tmp=Files.createTempFile(target.getParent(),"player-restore-",".tmp");try{byte[] raw=(original+" "+expected+" "+changed).getBytes(StandardCharsets.US_ASCII);try(FileOutputStream stream=new FileOutputStream(tmp.toFile())){stream.write(raw);stream.getFD().sync();}Files.move(tmp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}finally{Files.deleteIfExists(tmp);}}
 public synchronized int[] pending()throws IOException{if(!Files.exists(target))return null;if(Files.size(target)>80)throw new IOException("恢复记录异常");try{String[] p=new String(Files.readAllBytes(target),StandardCharsets.US_ASCII).split(" ");if(p.length!=3||!p[2].equals("true"))throw new IOException("恢复记录异常");return new int[]{Integer.parseInt(p[0]),Integer.parseInt(p[1])};}catch(NumberFormatException e){throw new IOException("恢复记录异常",e);}}
 public synchronized void clear()throws IOException{Files.deleteIfExists(target);}
}
