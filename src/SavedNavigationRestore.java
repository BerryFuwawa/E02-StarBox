package com.e02.rootconsole;
import java.io.*;import java.util.*;import java.security.*;import org.json.*;
/** Explicit recovery of a strict current-boot record, or the separately reviewed historical record. */
public final class SavedNavigationRestore {
 public static final String REVIEWED="72b4cb39650bc2ed36672b6d3339721d96878a29f23d4d8882f1c2b6301b2a65";
 public static void main(String[] args){try{
  if(args.length!=1||!args[0].equals("approved-saved-restore")||android.os.Process.myUid()!=0)throw new SecurityException();
  File directory=new File(PhysicalNavigationTrial.BACKUP).getParentFile(),current=new File(directory,OemNavigationOutput.RECORD);
  if(current.exists()&&!NavigationOutputRecord.load(current).restored){OemNavigationOutput.restoreSaved(directory);}
  else try(NavigationOutputLock lock=NavigationOutputLock.acquire(new File(directory,OemNavigationOutput.LOCK))){restoreReviewed();}
  System.out.println("RESTORATION=PASS");
 }catch(Throwable e){System.out.println("RESTORATION=NOT_CONFIRMED; NO_FORCE_RESTORE");System.exit(2);}}
 private static void restoreReviewed()throws Exception{
  File f=new File(PhysicalNavigationTrial.BACKUP);if(f.length()>16384)throw new IOException();byte[] bytes=new byte[(int)f.length()];
  try(DataInputStream in=new DataInputStream(new FileInputStream(f))){in.readFully(bytes);if(in.read()!=-1)throw new IOException();}
  StringBuilder digest=new StringBuilder();for(byte b:MessageDigest.getInstance("SHA-256").digest(bytes))digest.append(String.format("%02x",b&255));if(!digest.toString().equals(REVIEWED))throw new SecurityException("record changed");
  JSONObject j=new JSONObject(new String(bytes,"UTF-8"));PhysicalNavigationTrial p=new PhysicalNavigationTrial();p.parked();Map<Integer,Object> first=p.snapshot();Thread.sleep(350);p.parked();if(!first.equals(p.snapshot()))throw new IllegalStateException("unstable");
  for(int id:PhysicalNavigationTrial.FIELDS){String key=Integer.toHexString(id);p.original.put(id,j.getJSONObject("original").get(key));p.expected.put(id,j.getJSONObject("expected").get(key));}p.writes=j.optInt("writes");p.attempted=true;p.guard();p.restore();
 }
}
