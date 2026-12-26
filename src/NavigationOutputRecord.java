package com.e02.rootconsole;
import java.io.*;import java.nio.file.*;import java.security.*;import java.util.*;

/** Bounded private recovery record. Payload never goes to operation logs or public API responses. */
final class NavigationOutputRecord {
    static final int ROAD=0x2110754c,DISTANCE=0x21407506,TURN=0x21407507,ROUTE=0x21407636,DISPLAY=0x21407505;
    static final int[] FIELDS={ROAD,DISTANCE,TURN,ROUTE,DISPLAY};
    static final int LANES=NavigationLaneCodec.PROPERTY_ID;
    private static final int MAGIC=0x45324e31,LANE_MAGIC=0x45324e32,MAX_BYTES=4096;
    final String boot,session;final Map<Integer,Object> original,intent,confirmed;
    final boolean restored,hasLanes,lanesTouched;final int writes;
    NavigationOutputRecord(String boot,String session,Map<Integer,Object> original,Map<Integer,Object> intent,Map<Integer,Object> confirmed,boolean restored,int writes){
        this(boot,session,original,intent,confirmed,restored,writes,false);
    }
    NavigationOutputRecord(String boot,String session,Map<Integer,Object> original,Map<Integer,Object> intent,Map<Integer,Object> confirmed,boolean restored,int writes,boolean lanesTouched){
        requireId(boot);requireId(session);if(writes<0)throw new IllegalArgumentException("writes");
        this.boot=boot;this.session=session;this.original=copy(original);this.intent=copy(intent);this.confirmed=copy(confirmed);this.restored=restored;this.writes=writes;
        hasLanes=this.original.containsKey(LANES);this.lanesTouched=lanesTouched;
        if(hasLanes!=this.intent.containsKey(LANES)||hasLanes!=this.confirmed.containsKey(LANES)||lanesTouched&&!hasLanes)throw new IllegalArgumentException("lane scope");
        if(restored&&(!restorationTarget().equals(this.intent)||!restorationTarget().equals(this.confirmed)))throw new IllegalArgumentException("restoration evidence");
    }
    static void requireId(String id){if(id==null||!UUID.fromString(id).toString().equals(id))throw new IllegalArgumentException("identity");}
    private static Map<Integer,Object> copy(Map<Integer,Object> source){
        if(source==null||source.size()!=FIELDS.length+(source.containsKey(LANES)?1:0))throw new IllegalArgumentException("fixed fields");
        Map<Integer,Object> result=new LinkedHashMap<>();for(int id:FIELDS){Object value=source.get(id);
            if(id==ROAD){if(!(value instanceof String)||((String)value).getBytes(java.nio.charset.StandardCharsets.UTF_8).length>512)throw new IllegalArgumentException("road record");}
            else if(!(value instanceof Integer))throw new IllegalArgumentException("integer record");result.put(id,value);
        }if(source.containsKey(LANES))result.put(LANES,NavigationLaneState.copy(source.get(LANES)));return Collections.unmodifiableMap(result);
    }
    Map<Integer,Object> restorationTarget(){
        Map<Integer,Object> target=new LinkedHashMap<>(original);
        if(lanesTouched&&NavigationLaneState.isEmptyCache(original.get(LANES)))target.put(LANES,NavigationLaneState.clear());
        return Collections.unmodifiableMap(target);
    }
    boolean exactRestoration(){return restored&&original.equals(confirmed);}
    Map<Integer,Object> recoveryExpected(String currentBoot,Map<Integer,Object> actual){
        if(!boot.equals(currentBoot))throw new IllegalStateException("BOOT_CHANGED");
        if(actual.equals(intent)||actual.equals(confirmed))return new LinkedHashMap<>(actual);
        throw new IllegalStateException("OWNERSHIP_CHANGED");
    }
    private static void map(DataOutputStream out,Map<Integer,Object> map,boolean lanes)throws IOException{
        for(int id:FIELDS){if(id==ROAD)out.writeUTF((String)map.get(id));else out.writeInt((Integer)map.get(id));}
        if(lanes){List<Integer> value=NavigationLaneState.copy(map.get(LANES));out.writeInt(value.size());for(int item:value)out.writeInt(item);}
    }
    private static Map<Integer,Object> map(DataInputStream in,boolean lanes)throws IOException{
        Map<Integer,Object> map=new LinkedHashMap<>();for(int id:FIELDS)map.put(id,id==ROAD?in.readUTF():Integer.valueOf(in.readInt()));
        if(lanes){int n=in.readInt();if(n<0||n>9)throw new IOException("LANE_RECORD_SIZE");List<Integer> value=new ArrayList<>();for(int i=0;i<n;i++)value.add(in.readInt());map.put(LANES,NavigationLaneState.copy(value));}
        return map;
    }
    private static byte[] sha(byte[] bytes)throws IOException{try{return MessageDigest.getInstance("SHA-256").digest(bytes);}catch(NoSuchAlgorithmException impossible){throw new IOException(impossible);}}
    void save(File target)throws IOException{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();try(DataOutputStream out=new DataOutputStream(bytes)){
            out.writeInt(hasLanes?LANE_MAGIC:MAGIC);out.writeUTF(boot);out.writeUTF(session);out.writeBoolean(restored);out.writeInt(writes);if(hasLanes)out.writeBoolean(lanesTouched);map(out,original,hasLanes);map(out,intent,hasLanes);map(out,confirmed,hasLanes);
        }byte[] body=bytes.toByteArray();if(body.length+32>MAX_BYTES)throw new IOException("RECORD_TOO_LARGE");
        File temp=new File(target.getPath()+".tmp");try(FileOutputStream out=new FileOutputStream(temp)){out.write(body);out.write(sha(body));out.getFD().sync();}
        Files.move(temp.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }
    static NavigationOutputRecord load(File source)throws IOException{
        long length=source.length();if(length<40||length>MAX_BYTES)throw new IOException("INVALID_RECORD_SIZE");
        byte[] bytes=new byte[(int)length];try(DataInputStream in=new DataInputStream(new FileInputStream(source))){in.readFully(bytes);if(in.read()!=-1)throw new IOException("RECORD_CHANGED");}
        byte[] body=Arrays.copyOf(bytes,bytes.length-32),sum=Arrays.copyOfRange(bytes,bytes.length-32,bytes.length);
        if(!MessageDigest.isEqual(sha(body),sum))throw new IOException("INVALID_RECORD_DIGEST");
        try(DataInputStream in=new DataInputStream(new ByteArrayInputStream(body))){
            int version=in.readInt();if(version!=MAGIC&&version!=LANE_MAGIC)throw new IOException("INVALID_RECORD_VERSION");boolean lanes=version==LANE_MAGIC;
            String boot=in.readUTF(),session=in.readUTF();boolean done=in.readBoolean();int writes=in.readInt();
            boolean touched=lanes&&in.readBoolean();NavigationOutputRecord record=new NavigationOutputRecord(boot,session,map(in,lanes),map(in,lanes),map(in,lanes),done,writes,touched);
            if(in.read()!=-1)throw new IOException("TRAILING_RECORD_DATA");return record;
        }catch(IllegalArgumentException invalid){throw new IOException("INVALID_RECORD",invalid);}
    }
}
