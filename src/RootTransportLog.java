package com.e02.rootconsole;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** Fixed stage/outcome fields only: no commands, output, credentials or exception messages. */
final class RootTransportLog {
 enum Stage { ACCEPT, AUTH, REQUEST, EXECUTE, REPLY, TERMINAL }
 enum Outcome { STARTED, COMPLETE, DENIED, INVALID, TIMEOUT, INCOMPLETE, IO_FAILED, FAILED, BUSY, CANCELLED }
 interface Sink {void record(long id,Stage stage,Outcome outcome,long millis);}
 static final Sink NONE=(id,stage,outcome,millis)->{};
}
