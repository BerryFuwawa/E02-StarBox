package com.e02.rootconsole;
import java.io.*;import java.nio.channels.*;
/** Shared by every owned navigation writer, including the finite manual trial and recovery. */
final class NavigationOutputLock implements AutoCloseable {
    private final RandomAccessFile file;private final FileLock lock;
    private NavigationOutputLock(RandomAccessFile file,FileLock lock){this.file=file;this.lock=lock;}
    static NavigationOutputLock acquire(File path)throws IOException{
        RandomAccessFile file=new RandomAccessFile(path,"rw");
        try{FileLock lock=file.getChannel().tryLock();if(lock==null)throw new IOException("NAVIGATION_BUSY");return new NavigationOutputLock(file,lock);}
        catch(IOException|RuntimeException error){file.close();throw error;}
    }
    public void close()throws IOException{try{lock.release();}finally{file.close();}}
}
