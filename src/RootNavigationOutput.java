package com.e02.rootconsole;
import java.io.File;import java.util.function.BooleanSupplier;

/** Root-owned actor. Only START can open a writer. Guidance snapshots are explicit, read-only requests. */
final class RootNavigationOutput implements NavigationWire.Handler {
    private final NavigationOutputSession session;private final Thread worker;private final NavigationOutputSession.Port port;
    RootNavigationOutput(File directory,BooleanSupplier allowed){this(allowed,new OemNavigationOutput(directory),android.os.SystemClock::elapsedRealtime,(phase,code,accepted,applied)->{});}
    RootNavigationOutput(BooleanSupplier allowed,NavigationOutputSession.Port port,java.util.function.LongSupplier clock,NavigationOutputSession.Events events){
        this.port=port;
        session=new NavigationOutputSession(clock,allowed,port,events);
        worker=new Thread(()->{while(!session.isClosed()){session.step();try{session.awaitWork();}catch(InterruptedException interrupted){session.close();}}session.step();},"owned-navigation-output");
        worker.setDaemon(true);worker.start();
    }
    public NavigationWire.Reply handle(NavigationWire.Request request){
        NavigationOutputSession.Code code;
        switch(request.action){
            case START:code=session.start(request.session,request.sequence,request.sent,request.frame,request.absoluteDeadline);break;
            case UPDATE:code=session.update(request.session,request.sequence,request.sent,request.frame);break;
            case STOP:code=session.stop(request.session);break;
            case READ_GUIDANCE:code=session.readGuidance();break;
            case STATUS:session.requestRecoveryCheck();code=NavigationOutputSession.Code.OK;break;
            default:throw new IllegalArgumentException("NAV_ACTION");
        }
        return new NavigationWire.Reply(code,session.status(),true);
    }
    public boolean cleanupComplete(){try{return session.cleanupComplete()&&!worker.isAlive()&&!port.recoveryPending();}catch(Exception unavailable){return false;}}
    public void close(){session.close();if(Thread.currentThread()!=worker)try{worker.join(2000);}catch(InterruptedException e){Thread.currentThread().interrupt();}}
}
