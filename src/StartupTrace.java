package com.e02.rootconsole;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
/** Bounded app-private startup diagnostics, without credentials or command text. */
final class StartupTrace {
    static void record(File directory,String stage,String result){
        if ("denied".equals(result) || "FAILED".equals(result)) {
            OperationLog.ensure(directory);
            OperationLog.event("-", "后台", "启动", OperationLog.Result.FAILED, 0);
        }
    }
}
