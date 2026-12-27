package com.tvbox.updater2;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.io.File;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Installer {
    static class Result {
        boolean ok;
        String message;
        Result(boolean ok, String message) { this.ok = ok; this.message = message; }
    }

    static String execSu(String command) {
        String wrapped = command + "; echo OTA2_RC=$?";
        String r = AdbClient.run(wrapped);
        Matcher m = Pattern.compile("OTA2_RC=(\\d+)").matcher(r);
        int rc = m.find() ? Integer.parseInt(m.group(1)) : -1;
        if (rc == 0) return "rc=0 " + r.replaceAll("OTA2_RC=\\d+", "").trim();
        try {
            Process p = new ProcessBuilder("su", "0", "sh", "-c", command)
                    .redirectErrorStream(true).start();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            InputStream in = p.getInputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            in.close();
            int code = p.waitFor();
            return "rc=" + code + " " + out.toString("UTF-8").trim();
        } catch (Exception e) {
            return "rc=-1 adb=" + r + " direct=" + e.getMessage();
        }
    }

    static int installedVersionCode(Context ctx, String pkg) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(pkg, 0);
            return pi.versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return -1;
        } catch (Exception e) {
            return -1;
        }
    }

    static Result installApk(Context ctx, File apk, String pkg) {
        String path = apk.getAbsolutePath();

        // Primary: session install (same backend as legacy updater)
        String create = execSu("cmd package install-create -r -S " + apk.length());
        UpLog.i("install-create: " + create);
        Matcher m = Pattern.compile("session \\[(\\d+)\\]").matcher(create);
        if (create.startsWith("rc=0") && m.find()) {
            String session = m.group(1);
            String write = execSu("cmd package install-write -S " + apk.length() + " " + session + " 0 '" + path + "'");
            UpLog.i("install-write: " + write);
            if (write.startsWith("rc=0")) {
                String commit = execSu("cmd package install-commit " + session);
                UpLog.i("install-commit: " + commit);
                if (commit.startsWith("rc=0") && installedVersionCode(ctx, pkg) > 0) {
                    return new Result(true, "会话安装成功");
                }
            } else {
                execSu("cmd package install-abandon " + session);
            }
        }

        // Fallback: pm install -r
        String r1 = execSu("pm install -r '" + path + "'");
        UpLog.i("pm install -r: " + r1);
        if (r1.startsWith("rc=0") && installedVersionCode(ctx, pkg) > 0) {
            return new Result(true, "覆盖安装成功");
        }

        // Last resort: uninstall then install
        String u = execSu("pm uninstall -k " + pkg);
        UpLog.w("先删后装 uninstall: " + u);
        String r2 = execSu("pm install -r '" + path + "'");
        UpLog.i("先删后装 install: " + r2);
        if (r2.startsWith("rc=0") && installedVersionCode(ctx, pkg) > 0) {
            return new Result(true, "先删后装成功");
        }
        return new Result(false, "安装失败: " + r2);
    }

    static boolean uninstallLegacy(Context ctx) {
        if (installedVersionCode(ctx, Config.OLD_UPDATER_PACKAGE) < 0) {
            UpLog.i("老更新器不存在，无需卸载");
            return true;
        }
        String r = execSu("pm uninstall " + Config.OLD_UPDATER_PACKAGE);
        UpLog.i("卸载老更新器 " + Config.OLD_UPDATER_PACKAGE + ": " + r);
        return r.startsWith("rc=0") && installedVersionCode(ctx, Config.OLD_UPDATER_PACKAGE) < 0;
    }
}
