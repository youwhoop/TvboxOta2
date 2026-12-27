package com.tvbox.updater2;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;

public class UpdateService extends Service {
    private static final String CHANNEL_ID = "tvbox_ota2";
    private static final java.util.concurrent.atomic.AtomicBoolean RUNNING =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    @Override
    public void onCreate() {
        super.onCreate();
        UpLog.init(this);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "TVBox OTA", NotificationManager.IMPORTANCE_LOW);
            ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).createNotificationChannel(ch);
        }
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
        startForeground(1, nb.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("TVBox OTA")
                .setContentText("检查更新中")
                .build());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        final String reason = intent != null && intent.getStringExtra("reason") != null
                ? intent.getStringExtra("reason") : "manual";
        if (!RUNNING.compareAndSet(false, true)) {
            UpLog.i("已有检查正在进行，跳过本次触发");
            stopSelf();
            return START_NOT_STICKY;
        }
        new Thread(() -> {
            try {
                runCheck(reason);
            } catch (Exception e) {
                UpLog.e("检查异常: " + e);
            } finally {
                RUNNING.set(false);
                stopSelf();
            }
        }, "ota2-check").start();
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void runCheck(String reason) {
        UpLog.i("==== 开始检查 (reason=" + reason + ") ====");
        UpLog.i("token=" + (Config.token(this).isEmpty() ? "未配置" : "已配置"));

        // Wait for network, up to 30s
        for (int i = 0; i < 15 && !isNetworkReady(); i++) {
            try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
        }
        if (!isNetworkReady()) {
            UpLog.e("网络未就绪，跳过检查");
            return;
        }

        String manifestText = null;
        String source = null;
        String token = Config.token(this);
        for (int i = 0; i < 4; i++) {
            String url = Config.manifestUrl(i, this);
            try {
                byte[] body = HttpUtil.get(url, token, "application/vnd.github.raw");
                String text = new String(body, "UTF-8");
                String trimmed = text.trim();
                if (trimmed.startsWith("{") && trimmed.contains("\"content\"")) {
                    JSONObject obj = new JSONObject(trimmed);
                    if (obj.has("content") && obj.has("encoding")) {
                        String content = obj.getString("content").replaceAll("\\s", "");
                        if (obj.optString("encoding").equals("base64")) {
                            text = new String(android.util.Base64.decode(content, android.util.Base64.DEFAULT), "UTF-8");
                        }
                    }
                }
                JSONObject parsed = new JSONObject(text);
                if (!parsed.has("apps")) throw new Exception("清单缺少 apps");
                manifestText = text;
                source = (i < 2 ? "CF优先" : "GitHub备份") + " #" + i + " " + url;
                break;
            } catch (Exception e) {
                UpLog.w("清单源 #" + i + " 失败: " + e.getMessage());
            }
        }
        if (manifestText == null) {
            UpLog.e("所有清单源均失败，本次检查未完成");
            return;
        }
        UpLog.i("清单获取成功，来源=" + source);

        int ok = 0, skip = 0, fail = 0;
        try {
            JSONObject m = new JSONObject(manifestText);
            JSONArray apps = m.getJSONArray("apps");
            UpLog.i("清单版本=" + m.optString("version") + " 应用数=" + apps.length());
            File cacheDir = new File(getExternalFilesDir(null), "apk");
            if (!cacheDir.exists()) cacheDir.mkdirs();

            for (int i = 0; i < apps.length(); i++) {
                JSONObject app = apps.getJSONObject(i);
                String pkg = app.getString("package");
                int target = app.getInt("version_code");
                String verName = app.optString("version_name", "");
                String url = app.getString("url");
                String sha = app.optString("sha256", "");
                int installed = Installer.installedVersionCode(this, pkg);
                if (installed >= target) {
                    UpLog.i("跳过 " + pkg + "：已安装 versionCode=" + installed + "，清单 versionCode=" + target);
                    skip++;
                    continue;
                }
                UpLog.i("更新 " + pkg + "：" + installed + " -> " + target + " (" + verName + ")");
                File apk = new File(cacheDir, pkg + "-" + target + ".apk");
                boolean downloaded = false;
                String[] urls = { Config.cfAssetUrl(url, this), url };
                for (int u = 0; u < urls.length && !downloaded; u++) {
                    try {
                        UpLog.i("下载 (" + (u + 1) + "/" + urls.length + ") " + urls[u]);
                        HttpUtil.download(urls[u], token, apk, sha);
                        downloaded = true;
                    } catch (Exception e) {
                        UpLog.w("下载失败 (" + (u + 1) + "): " + e.getMessage());
                    }
                }
                if (!downloaded) {
                    UpLog.e("下载/安装异常 " + pkg + ": 所有下载源失败");
                    fail++;
                    continue;
                }
                Installer.Result res = Installer.installApk(this, apk, pkg);
                if (res.ok) {
                    int now = Installer.installedVersionCode(this, pkg);
                    UpLog.i("已安装 " + pkg + " versionCode=" + now + " (" + res.message + ")");
                    ok++;
                } else {
                    UpLog.e("安装失败 " + pkg + ": " + res.message);
                    fail++;
                }
            }

            // Migrate only after a clean successful check: legacy updater can be removed.
            if (fail > 0) {
                UpLog.w("本次检查有 " + fail + " 项失败，保留老更新器以便回退");
            } else if (Installer.uninstallLegacy(this)) {
                UpLog.i("迁移完成：设备现在仅使用 CF 优先 OTA");
            } else {
                UpLog.w("老更新器卸载失败，将在下次检查时重试");
            }
            UpLog.i("检查完成：成功 " + ok + " 项，跳过 " + skip + " 项，失败 " + fail + " 项");
        } catch (Exception e) {
            UpLog.e("解析清单失败: " + e.getMessage());
        }
    }

    private boolean isNetworkReady() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            return cm != null && cm.getActiveNetworkInfo() != null && cm.getActiveNetworkInfo().isConnected();
        } catch (Exception e) {
            return false;
        }
    }
}
