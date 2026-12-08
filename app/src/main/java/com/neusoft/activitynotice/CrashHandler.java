package com.neusoft.activitynotice;

import android.content.Context;
import android.os.Environment;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 全局崩溃捕获 - 将崩溃日志写入外部文件，便于诊断
 */
public class CrashHandler implements Thread.UncaughtExceptionHandler {
    private static final String TAG = "CrashHandler";
    private final Context context;
    private final Thread.UncaughtExceptionHandler defaultHandler;

    public CrashHandler(Context context) {
        this.context = context.getApplicationContext();
        this.defaultHandler = Thread.getDefaultUncaughtExceptionHandler();
    }

    public void init() {
        Thread.setDefaultUncaughtExceptionHandler(this);
    }

    @Override
    public void uncaughtException(Thread t, Throwable e) {
        String log = getCrashInfo(e);
        Log.e(TAG, log);
        saveToFile(log);
        // 交给系统默认处理器，保证应用正常退出
        if (defaultHandler != null) {
            defaultHandler.uncaughtException(t, e);
        } else {
            android.os.Process.killProcess(android.os.Process.myPid());
            System.exit(1);
        }
    }

    private String getCrashInfo(Throwable e) {
        StringBuilder sb = new StringBuilder();
        sb.append("=== CRASH ").append(
                new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date()))
                .append(" ===\n");
        sb.append("Thread: ").append(Thread.currentThread().getName()).append("\n");
        sb.append("Message: ").append(e.getMessage()).append("\n");
        sb.append("Stack trace:\n");
        java.io.StringWriter sw = new java.io.StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        e.printStackTrace(pw);
        sb.append(sw.toString());
        // 打印 cause chain
        Throwable cause = e.getCause();
        while (cause != null) {
            sb.append("\nCaused by: ").append(cause.toString()).append("\n");
            sw = new java.io.StringWriter();
            pw = new PrintWriter(sw);
            cause.printStackTrace(pw);
            sb.append(sw.toString());
            cause = cause.getCause();
        }
        return sb.toString();
    }

    private void saveToFile(String log) {
        try {
            File dir = new File(context.getExternalFilesDir(null), "crash");
            if (!dir.exists()) dir.mkdirs();
            String name = "crash_" +
                    new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(new Date()) + ".txt";
            File file = new File(dir, name);
            FileWriter fw = new FileWriter(file, false);
            fw.write(log);
            fw.close();
        } catch (Exception ex) {
            Log.e(TAG, "保存崩溃日志失败", ex);
        }
    }
}
