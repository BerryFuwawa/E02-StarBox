package com.e02.rootconsole;
import java.io.*;import java.nio.charset.StandardCharsets;import java.util.function.LongSupplier;
/** Real authenticated client, pinned to one approved Root generation for the whole API session. */
public final class NavigationApiBridge implements NavigationOutputClient {
    private final File directory;private final LongSupplier clock;private final int port;private final File installedApk;private String generation;
    public NavigationApiBridge(File directory,LongSupplier clock){this(directory,clock,8876,null);}
    public NavigationApiBridge(File directory,LongSupplier clock,File installedApk){this(directory,clock,8876,installedApk);}
    NavigationApiBridge(File directory,LongSupplier clock,int port){this(directory,clock,port,null);}
    NavigationApiBridge(File directory,LongSupplier clock,int port,File installedApk){this.directory=directory;this.clock=clock;this.port=port;this.installedApk=installedApk;}
    private String credential()throws IOException{
        File file=new File(directory,"bridge-token");byte[] bytes=new byte[32];
        try(DataInputStream in=new DataInputStream(new FileInputStream(file))){in.readFully(bytes);if(in.read()!=-1)throw new IOException("INVALID_CREDENTIAL");}
        String token=new String(bytes,StandardCharsets.US_ASCII);if(!RootPermit.nonce(token))throw new IOException("INVALID_CREDENTIAL");return token;
    }
    private boolean knownOutdated(String token)throws IOException {
        if(installedApk==null)return false;
        String loaded;
        try{loaded=BridgeRunner.wakeStatus(token,port);}catch(IOException unreported){return false;}
        return loaded.startsWith(RootServiceVersion.PREFIX)
            && loaded.substring(RootServiceVersion.PREFIX.length()).matches("[a-f0-9]{64}")
            && !loaded.equals(RootServiceVersion.PREFIX+RootServiceVersion.hash(installedApk));
    }
    public synchronized Reply request(Action action,String session,long sequence,NavigationTestFields frame)throws IOException{
        return request(action,session,sequence,frame,0);
    }
    public synchronized Reply request(Action action,String session,long sequence,NavigationTestFields frame,long absoluteDeadline)throws IOException{
        RootPermit.Ticket ticket=RootPermit.active(directory);if(ticket==null)throw new IOException("NO_AUTHORIZATION");
        if(generation==null)generation=ticket.nonce;else if(!generation.equals(ticket.nonce))throw new IOException("ROOT_GENERATION_CHANGED");
        String token=credential();
        if(action==Action.START&&knownOutdated(token))
            return new Reply("ROOT_OUTPUT_UPDATE_REQUIRED","IDLE","ROOT_OUTPUT_UPDATE_REQUIRED","",-1,-1,false);
        NavigationWire.Request request=new NavigationWire.Request(NavigationWire.Action.valueOf(action.name()),session,sequence,clock.getAsLong(),frame,absoluteDeadline);
        NavigationWire.Reply reply=NavigationWire.exchange(token,generation,request,port);
        return new Reply(reply.result.name(),reply.state.phase.name(),reply.state.code.name(),reply.state.session,reply.state.acceptedSequence,reply.state.appliedSequence,reply.state.readbackConfirmed,reply.state.restoration.name(),reply.laneClear);
    }
    public synchronized void release(){generation=null;}
}
