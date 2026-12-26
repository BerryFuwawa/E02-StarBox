package com.e02.rootconsole;
import java.io.IOException;
/** Typed application-side port. The exported AIDL never receives this object or its credentials. */
public interface NavigationOutputClient {
    enum Action { STATUS, START, UPDATE, STOP, READ_GUIDANCE }
    final class Reply {
        public final String result,phase,cause,session,restoration;public final long accepted,applied;public final boolean confirmed;
        public Reply(String result,String phase,String cause,String session,long accepted,long applied,boolean confirmed){this(result,phase,cause,session,accepted,applied,confirmed,"RESTORED".equals(phase)?"EXACT_READBACK":"NONE");}
        public final boolean laneClear;
        public Reply(String result,String phase,String cause,String session,long accepted,long applied,boolean confirmed,String restoration){this(result,phase,cause,session,accepted,applied,confirmed,restoration,false);}
        public Reply(String result,String phase,String cause,String session,long accepted,long applied,boolean confirmed,String restoration,boolean laneClear){
            this.result=result;this.phase=phase;this.cause=cause;this.session=session;this.accepted=accepted;this.applied=applied;this.confirmed=confirmed;this.restoration=restoration;this.laneClear=laneClear;
        }
    }
    Reply request(Action action,String session,long sequence,NavigationTestFields frame)throws IOException;
    default Reply request(Action action,String session,long sequence,NavigationTestFields frame,long absoluteDeadline)throws IOException{return request(action,session,sequence,frame);}
    default void release(){}
}
