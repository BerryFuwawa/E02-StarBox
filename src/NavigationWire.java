package com.e02.rootconsole;
import java.io.*;

/** Internal authenticated Root transport; no command strings, property IDs or caller-selected paths. */
final class NavigationWire {
    static final String OP="navigation-v3";static final int VERSION=3;
    enum Action {
        STATUS, START, UPDATE, STOP, READ_GUIDANCE;
        boolean hasSession(){return this==START||this==UPDATE||this==STOP;}
    }
    static final class Request {
        final Action action;final String session;final long sequence,sent,absoluteDeadline;final NavigationTestFields frame;
        Request(Action action,String session,long sequence,long sent,NavigationTestFields frame){this(action,session,sequence,sent,frame,0);}
        Request(Action action,String session,long sequence,long sent,NavigationTestFields frame,long absoluteDeadline){
            if(action==null)throw new IllegalArgumentException("action");
            if(action.hasSession())NavigationOutputRecord.requireId(session);
            if((action==Action.START||action==Action.UPDATE)&&(sequence<0||sent<0||frame==null))throw new IllegalArgumentException("frame");
            if(absoluteDeadline<0)throw new IllegalArgumentException("deadline");
            this.action=action;this.session=session==null?"":session;this.sequence=sequence;this.sent=sent;this.frame=frame;this.absoluteDeadline=absoluteDeadline;
        }
    }
    static final class Reply {
        final NavigationOutputSession.Code result;final NavigationOutputSession.Snapshot state;final boolean laneClear;
        Reply(NavigationOutputSession.Code result,NavigationOutputSession.Snapshot state){this(result,state,false);}
        Reply(NavigationOutputSession.Code result,NavigationOutputSession.Snapshot state,boolean laneClear){this.result=result;this.state=state;this.laneClear=laneClear;}
    }
    interface Handler extends AutoCloseable { Reply handle(Request request);boolean cleanupComplete();void close(); }
    static Reply exchange(String secret,String generation,Request request,int port)throws IOException{
        // Verify a live UID-0 service and its generation before disclosing the bridge credential.
        BridgeRunner.identityAt(secret,generation,port);
        try(java.net.Socket socket=new java.net.Socket()){
            socket.connect(new java.net.InetSocketAddress("127.0.0.1",port),700);socket.setSoTimeout(1500);
            DataOutputStream out=new DataOutputStream(socket.getOutputStream());out.writeUTF(secret);out.writeUTF(OP);out.writeUTF(generation);writeRequest(out,request);out.flush();
            return readReply(new DataInputStream(socket.getInputStream()));
        }
    }
    static void writeRequest(DataOutputStream out,Request request)throws IOException{
        out.writeInt(VERSION);out.writeInt(request.action.ordinal());
        if(request.action.hasSession())out.writeUTF(request.session);
        if(request.frame!=null&&(request.action==Action.START||request.action==Action.UPDATE)){
            out.writeLong(request.sequence);out.writeLong(request.sent);out.writeLong(request.absoluteDeadline);out.writeUTF(request.frame.road);out.writeInt(request.frame.metres);out.writeUTF(request.frame.turn);
            out.writeBoolean(request.frame.lanes!=null);if(request.frame.lanes!=null)request.frame.lanes.write(out);
        }
    }
    static Request readRequest(DataInputStream in)throws IOException{
        if(in.readInt()!=VERSION)throw new IOException("NAV_VERSION");int value=in.readInt();if(value<0||value>=Action.values().length)throw new IOException("NAV_ACTION");
        Action action=Action.values()[value];String id=action.hasSession()?in.readUTF():"";long sequence=-1,sent=-1,deadline=0;NavigationTestFields frame=null;
        try{if(action==Action.START||action==Action.UPDATE){sequence=in.readLong();sent=in.readLong();deadline=in.readLong();String road=in.readUTF();int metres=in.readInt();String turn=in.readUTF();NavigationLaneFields lanes=in.readBoolean()?NavigationLaneFields.read(in):null;frame=new NavigationTestFields(road,metres,turn,lanes);}return new Request(action,id,sequence,sent,frame,deadline);}
        catch(IllegalArgumentException invalid){throw new IOException("NAV_INVALID",invalid);}
    }
    static void writeReply(DataOutputStream out,Reply reply)throws IOException{
        NavigationOutputSession.Snapshot s=reply.state;out.writeInt(VERSION);out.writeInt(reply.result.ordinal());out.writeInt(s.phase.ordinal());out.writeInt(s.code.ordinal());
        out.writeUTF(s.session);out.writeLong(s.acceptedSequence);out.writeLong(s.appliedSequence);out.writeBoolean(s.readbackConfirmed);out.writeInt(s.restoration.ordinal());
        // Older v3 clients finish at restoration. A v3 server without the optional byte closes here.
        if(reply.laneClear)out.writeByte(1);
    }
    private static <E> E enumeration(int index,E[] values)throws IOException{if(index<0||index>=values.length)throw new IOException("NAV_REPLY_ENUM");return values[index];}
    static Reply readReply(DataInputStream in)throws IOException{
        if(in.readInt()!=VERSION)throw new IOException("NAV_REPLY_VERSION");NavigationOutputSession.Code result=enumeration(in.readInt(),NavigationOutputSession.Code.values());
        NavigationOutputSession.Phase phase=enumeration(in.readInt(),NavigationOutputSession.Phase.values());NavigationOutputSession.Code code=enumeration(in.readInt(),NavigationOutputSession.Code.values());
        String id=in.readUTF();long accepted=in.readLong(),applied=in.readLong();boolean confirmed=in.readBoolean();NavigationOutputSession.Restoration restoration=enumeration(in.readInt(),NavigationOutputSession.Restoration.values());
        try{if(!id.isEmpty())NavigationOutputRecord.requireId(id);}catch(IllegalArgumentException invalid){throw new IOException("NAV_REPLY_ID",invalid);}
        if(accepted< -1||applied< -1||applied>accepted||confirmed&&(phase!=NavigationOutputSession.Phase.ACTIVE||applied<0))throw new IOException("NAV_REPLY_STATE");
        if((phase==NavigationOutputSession.Phase.RESTORED)!=(restoration!=NavigationOutputSession.Restoration.NONE))throw new IOException("NAV_REPLY_RESTORATION");
        int option=in.read();
        if(option!=-1&&option!=1)throw new IOException("NAV_REPLY_OPTION");
        return new Reply(result,new NavigationOutputSession.Snapshot(phase,code,id,accepted,applied,confirmed,restoration),option==1);
    }
}
