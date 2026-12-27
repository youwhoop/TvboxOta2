package com.tvbox.updater2;

import android.content.Context;
import android.os.Environment;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

final class UpLog {
    private static final String TAG = "tvbox.ota2";
    private static File logFile;

    static void init(Context ctx) {
        File dir = new File(ctx.getExternalFilesDir(null), "logs");
        if (!dir.exists()) dir.mkdirs();
        logFile = new File(dir, "updater2.log");
    }

    static void i(String msg) {
        Log.i(TAG, msg);
        write("I", msg);
    }

    static void w(String msg) {
        Log.w(TAG, msg);
        write("W", msg);
    }

    static void e(String msg) {
        Log.e(TAG, msg);
        write("E", msg);
    }

    private static synchronized void write(String level, String msg) {
        if (logFile == null) return;
        try {
            String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
            FileWriter fw = new FileWriter(logFile, true);
            fw.write(ts + " " + level + " " + msg + "\n");
            fw.close();
        } catch (Exception ignored) {
            try {
                File fallback = new File(Environment.getExternalStorageDirectory(), "updater2.log");
                FileWriter fw = new FileWriter(fallback, true);
                fw.write(msg + "\n");
                fw.close();
            } catch (Exception ignored2) {
            }
        }
    }
}
