package com.e02.rootconsole;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.*;
/** App-private, bounded status events. Never pass commands, credentials or clipboard text. */
final class AppLog {
 static final long RETENTION=7L*24*60*60*1000;private static final int LIMIT=256*1024;
 static synchronized void record(File directory,String category,String message){OperationLog.status(directory,category,message);}

}
