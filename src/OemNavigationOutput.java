package com.e02.rootconsole;
import java.io.*;import java.nio.charset.StandardCharsets;import java.util.*;
import org.json.JSONObject;

/** Fixed P145 property adapter. Constructing this class does not contact the vehicle. */
final class OemNavigationOutput implements NavigationOutputSession.Port {
    static final String RECORD="navigation-output-v1.record",LOCK="navigation-output.lock";
    private static final int FACTORY_NAVIGATION_STOPPED = 17;
    private final File directory;
    interface DeviceFactory {PhysicalNavigationTrial create()throws Exception;}interface BootReader {String read()throws Exception;}
    private final DeviceFactory devices;private final BootReader boots;
    OemNavigationOutput(File directory){this(directory,PhysicalNavigationTrial::new,OemNavigationOutput::boot);}
    OemNavigationOutput(File directory,DeviceFactory devices,BootReader boots){this.directory=directory;this.devices=devices;this.boots=boots;}
    static String boot()throws IOException{byte[] b=new byte[64];try(FileInputStream in=new FileInputStream("/proc/sys/kernel/random/boot_id")){int n=in.read(b);if(n<1||in.read()!=-1)throw new IOException("BOOT_UNAVAILABLE");String id=new String(b,0,n,StandardCharsets.US_ASCII).trim();NavigationOutputRecord.requireId(id);return id;}}
    public boolean recoveryPending()throws Exception{
        File current=new File(directory,RECORD);if(current.exists()&&!NavigationOutputRecord.load(current).restored)return true;
        File legacy=new File(PhysicalNavigationTrial.BACKUP);if(!legacy.exists())return false;
        if(legacy.length()<2||legacy.length()>16384)throw new IOException("OLD_RECORD_INVALID");
        byte[] bytes=new byte[(int)legacy.length()];try(DataInputStream in=new DataInputStream(new FileInputStream(legacy))){in.readFully(bytes);if(in.read()!=-1)throw new IOException("OLD_RECORD_CHANGED");}
        return !new JSONObject(new String(bytes,StandardCharsets.UTF_8)).optBoolean("restored",false);
    }
    public NavigationOutputSession.Code readGuidance()throws Exception{
        PhysicalNavigationTrial device=devices.create();
        int display=(Integer)device.read(PhysicalNavigationTrial.DISPLAY);
        int route=(Integer)device.read(PhysicalNavigationTrial.ROUTE);
        int adas=(Integer)device.read(PhysicalNavigationTrial.ADAS_NAVIGATION);
        if(display==0&&route==3&&adas==0)return NavigationOutputSession.Code.OEM_IDLE;
        if(display==1&&route==2&&adas==1)return NavigationOutputSession.Code.OEM_ACTIVE;
        return NavigationOutputSession.Code.PORT_FAILED;
    }
    public NavigationOutputSession.Handle open()throws Exception{
        return open(false);
    }
    public NavigationOutputSession.Handle open(boolean lanes)throws Exception{
        NavigationOutputLock lock=NavigationOutputLock.acquire(new File(directory,LOCK));
        try{
            if(recoveryPending())throw new IllegalStateException("RECOVERY_REQUIRED");
            PhysicalNavigationTrial device=devices.create();if(lanes)device.includeLanes();String boot=boots.read();device.baseline();
            Owned handle=new Owned(directory,lock,device,boots,boot,UUID.randomUUID().toString(),device.original,device.expected,device.expected,0,false);
            handle.save(false);return handle;
        }catch(Exception error){lock.close();throw error;}
    }
    static void restoreSaved(File directory)throws Exception{new OemNavigationOutput(directory).restoreSaved();}
    void restoreSaved()throws Exception{
        try(NavigationOutputLock lock=NavigationOutputLock.acquire(new File(directory,LOCK))){
            NavigationOutputRecord record=NavigationOutputRecord.load(new File(directory,RECORD));
            PhysicalNavigationTrial device=devices.create();if(record.hasLanes)device.includeLanes();device.parked();Map<Integer,Object> first=device.snapshot();Thread.sleep(300);device.parked();
            if(!first.equals(device.snapshot()))throw new IllegalStateException("UNSTABLE");
            Map<Integer,Object> expected=record.recoveryExpected(boots.read(),first);
            Owned handle=new Owned(directory,null,device,boots,record.boot,record.session,record.original,expected,expected,record.writes,record.lanesTouched);
            handle.restore();
        }
    }
    private static final class Owned implements NavigationOutputSession.Handle {
        final File directory;final NavigationOutputLock lock;final PhysicalNavigationTrial device;final BootReader boots;final String boot,session;
        final Map<Integer,Object> original=new LinkedHashMap<>(),expected=new LinkedHashMap<>(),confirmed=new LinkedHashMap<>();
        int writes;boolean closed,lanesTouched;NavigationOutputSession.Restoration restoration=NavigationOutputSession.Restoration.NONE;
        NavigationOutputSession.TurnRestore turnRestore=NavigationOutputSession.TurnRestore.UNKNOWN;
        Owned(File directory,NavigationOutputLock lock,PhysicalNavigationTrial device,BootReader boots,String boot,String session,Map<Integer,Object> original,Map<Integer,Object> expected,Map<Integer,Object> confirmed,int writes,boolean lanesTouched){
            this.directory=directory;this.lock=lock;this.device=device;this.boots=boots;this.boot=boot;this.session=session;this.original.putAll(original);this.expected.putAll(expected);this.confirmed.putAll(confirmed);this.writes=writes;this.lanesTouched=lanesTouched;
        }
        void save(boolean restored)throws Exception{
            File file=new File(directory,RECORD);new NavigationOutputRecord(boot,session,original,expected,confirmed,restored,writes,lanesTouched).save(file);
            int owner=android.system.Os.stat(directory.getPath()).st_uid;
            if(owner<10000)throw new SecurityException("OWNER_UNAVAILABLE");
            android.system.Os.chown(file.getPath(),owner,owner);android.system.Os.chmod(file.getPath(),0600);
        }
        void guard(NavigationOutputSession.Gate gate)throws Exception{
            gate.check();device.parked();if(!device.snapshot().equals(expected))throw new NavigationOutputSession.OwnershipChanged();gate.check();
        }
        void write(int id,Object target,NavigationOutputSession.Gate gate)throws Exception{
            guard(gate);if(Objects.equals(expected.get(id),target))return;
            Map<Integer,Object> before=new LinkedHashMap<>(expected);confirmed.clear();confirmed.putAll(before);if(id==NavigationOutputRecord.LANES)lanesTouched=true;expected.put(id,target);writes++;save(false);
            gate.check();device.parked();if(!device.snapshot().equals(before))throw new NavigationOutputSession.OwnershipChanged();gate.check();
            Exception setterFailure=null;try{device.writeProperty(id,target);}catch(Exception failed){setterFailure=failed;}
            long deadline=android.os.SystemClock.elapsedRealtime()+2000;
            while(true){
                device.parked();Map<Integer,Object> actual=device.snapshot();
                if(actual.equals(expected)){confirmed.clear();confirmed.putAll(actual);save(false);gate.check();return;}
                if(!actual.equals(before))throw new NavigationOutputSession.OwnershipChanged();
                gate.check();if(setterFailure!=null||android.os.SystemClock.elapsedRealtime()>=deadline){expected.clear();expected.putAll(before);save(false);throw new IllegalStateException("WRITE_UNCONFIRMED",setterFailure);}
                Thread.sleep(50);
            }
        }
        public void apply(NavigationTestFields frame,NavigationOutputSession.Gate gate)throws Exception{
            if((frame.lanes!=null)!=original.containsKey(NavigationOutputRecord.LANES))throw new IllegalArgumentException("LANE_SCOPE_CHANGED");
            guard(gate);NavigationTurnCommit.validate((Integer)expected.get(NavigationOutputRecord.DISTANCE),(Integer)expected.get(NavigationOutputRecord.TURN),frame.metres,frame.code);
            write(NavigationOutputRecord.ROAD,frame.road,gate);
            write(NavigationOutputRecord.TURN,frame.code,gate);write(NavigationOutputRecord.DISTANCE,frame.metres,gate);
            if(frame.lanes!=null)write(NavigationOutputRecord.LANES,frame.lanes.vector(),gate);
            write(NavigationOutputRecord.ROUTE,2,gate);write(NavigationOutputRecord.DISPLAY,1,gate);guard(gate);
        }
        public void verify(NavigationOutputSession.Gate gate)throws Exception{guard(gate);}
        public void restore()throws Exception{
            try{restoreOnce();}
            catch(NavigationRestoreTransaction.WriteUnconfirmed unconfirmed){
                if(lock==null)throw unconfirmed;
                Thread.sleep(250);
                restoreOnce();
            }
        }
        private void restoreOnce()throws Exception{
            if(!boot.equals(boots.read()))throw new IllegalStateException("BOOT_CHANGED");device.parked();
            NavigationOutputRecord record=NavigationOutputRecord.load(new File(directory,RECORD));
            if(!session.equals(record.session)||!original.equals(record.original))throw new NavigationOutputSession.OwnershipChanged();
            Map<Integer,Object> actual=device.snapshot();try{expected.clear();expected.putAll(record.recoveryExpected(boot,actual));}catch(IllegalStateException mismatch){throw new NavigationOutputSession.OwnershipChanged();}
            confirmed.clear();confirmed.putAll(expected);
            lanesTouched=record.lanesTouched;Map<Integer,Object> restoreTarget=record.restorationTarget();
            // The distance setter sends the cached turn with the distance. Equal distance skips that setter.
            if(turnRestore==NavigationOutputSession.TurnRestore.UNKNOWN){
                if(Objects.equals(expected.get(NavigationOutputRecord.DISTANCE),restoreTarget.get(NavigationOutputRecord.DISTANCE)))
                    turnRestore=NavigationOutputSession.TurnRestore.DISTANCE_UNCHANGED;
                else if(Integer.valueOf(0).equals(restoreTarget.get(NavigationOutputRecord.DISTANCE))
                        &&Integer.valueOf(0).equals(restoreTarget.get(NavigationOutputRecord.TURN)))
                    turnRestore=NavigationOutputSession.TurnRestore.ZERO_DISTANCE_AND_TURN;
                else turnRestore=NavigationOutputSession.TurnRestore.SAVED_DISTANCE_OR_TURN;
            }
            // Restore data before the stock end sequence so no guidance setter follows display shutdown.
            int[] restoreOrder=record.hasLanes
                    ?new int[]{NavigationOutputRecord.LANES,NavigationOutputRecord.ROAD,NavigationOutputRecord.TURN,
                            NavigationOutputRecord.DISTANCE,NavigationOutputRecord.ROUTE,NavigationOutputRecord.DISPLAY}
                    :new int[]{NavigationOutputRecord.ROAD,NavigationOutputRecord.TURN,
                            NavigationOutputRecord.DISTANCE,NavigationOutputRecord.ROUTE,NavigationOutputRecord.DISPLAY};
            if (Integer.valueOf(1).equals(expected.get(NavigationOutputRecord.DISPLAY))
                    && Integer.valueOf(0).equals(restoreTarget.get(NavigationOutputRecord.DISPLAY))
                    && Integer.valueOf(3).equals(restoreTarget.get(NavigationOutputRecord.ROUTE))) {
                // End the displayed guidance even when the saved guidance fields were empty.
                Map<Integer,Object> stopped = new LinkedHashMap<>(restoreTarget);
                stopped.put(NavigationOutputRecord.DISPLAY, FACTORY_NAVIGATION_STOPPED);
                writeRestoration(stopped, restoreOrder, false);
            }
            writeRestoration(restoreTarget, restoreOrder, true);
            restoration=restoreTarget.equals(original)?NavigationOutputSession.Restoration.EXACT_READBACK:NavigationOutputSession.Restoration.EMPTY_LANES_CLEARED;
        }
        private void writeRestoration(Map<Integer,Object> target, int[] order, boolean finalStage) throws Exception {
            NavigationRestoreTransaction.restore(new NavigationRestoreTransaction.Port(){
                public void parked()throws Exception{device.parked();}
                public Map<Integer,Object> read()throws Exception{return device.snapshot();}
                public void journal(Map<Integer,Object> next,boolean complete)throws Exception{
                    device.parked();Map<Integer,Object> actual=device.snapshot();
                    if(!actual.equals(expected)&&!actual.equals(next))throw new NavigationOutputSession.OwnershipChanged();
                    if(complete&&!actual.equals(target))throw new NavigationOutputSession.OwnershipChanged();
                    confirmed.clear();confirmed.putAll(actual);expected.clear();expected.putAll(next);if(!complete)writes++;
                    save(complete && finalStage);
                }
                public void write(int id,Object value)throws Exception{
                    device.parked();if(!device.snapshot().equals(confirmed))throw new NavigationOutputSession.OwnershipChanged();
                    device.writeProperty(id,value);
                }
                public long now(){return android.os.SystemClock.elapsedRealtime();}public void pause()throws Exception{Thread.sleep(50);}
            },target,expected,order,true);
        }
        public NavigationOutputSession.Restoration restoration(){return restoration;}
        public NavigationOutputSession.TurnRestore turnRestore(){return turnRestore;}
        public NavigationOutputSession.Restoration savedRestoration()throws Exception{
            File file=new File(directory,RECORD);
            if(!file.isFile())return NavigationOutputSession.Restoration.NONE;
            NavigationOutputRecord record=NavigationOutputRecord.load(file);
            if(!record.restored||!session.equals(record.session)||!boot.equals(record.boot)
                    ||!original.equals(record.original)||!boot.equals(boots.read()))return NavigationOutputSession.Restoration.NONE;
            return record.exactRestoration()?NavigationOutputSession.Restoration.EXACT_READBACK:NavigationOutputSession.Restoration.EMPTY_LANES_CLEARED;
        }
        public void close()throws Exception{if(!closed){closed=true;if(lock!=null)lock.close();}}
    }
}
