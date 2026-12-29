package com.tvbox.updater2;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

final class HttpUtil {
    private static final int CONNECT_TIMEOUT = 15000;
    private static final int READ_TIMEOUT = 60000;
    private static final int CHUNK = 2 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 6;

    private static class ConnHolder {
        HttpURLConnection conn;
        String host;
    }

    /** Opens URL and follows redirects manually (Java HttpURLConnection skips cross-host redirects). */
    private static ConnHolder openFollow(String urlStr, String token, String range, String accept) throws IOException {
        String current = urlStr;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            URL u = new URL(current);
            HttpURLConnection conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT);
            conn.setReadTimeout(READ_TIMEOUT);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", "tvbox-updater2/1.0");
            // Only send GitHub token to GitHub hosts or our CF proxy
            if (token != null && !token.isEmpty()
                    && (u.getHost().endsWith("github.com") || u.getHost().endsWith("sszs.vip"))) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (range != null) conn.setRequestProperty("Range", range);
            if (accept != null) conn.setRequestProperty("Accept", accept);
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null) throw new IOException("重定向缺少 Location");
                URL next = new URL(new URL(current), loc);
                current = next.toString();
                continue;
            }
            ConnHolder h = new ConnHolder();
            h.conn = conn;
            h.host = u.getHost();
            return h;
        }
        throw new IOException("重定向次数过多");
    }

    static byte[] get(String url, String token, String accept) throws IOException {
        ConnHolder h = openFollow(url, token, null, accept);
        try {
            HttpURLConnection conn = h.conn;
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IOException("HTTP " + code);
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            in.close();
            return out.toByteArray();
        } finally {
            h.conn.disconnect();
        }
    }

    static void download(String url, String token, File dest, String expectedSha256) throws IOException {
        File tmp = new File(dest.getParentFile(), dest.getName() + ".part");
        long total = -1;
        boolean rangeSupported = false;

        ConnHolder probe = openFollow(url, token, "bytes=0-0", "application/octet-stream");
        try {
            HttpURLConnection conn = probe.conn;
            int code = conn.getResponseCode();
            if (code == 206) {
                rangeSupported = true;
                String cr = conn.getHeaderField("Content-Range");
                if (cr != null && cr.contains("/")) {
                    try { total = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim()); }
                    catch (Exception ignored) {}
                }
            } else if (code >= 200 && code < 300) {
                total = conn.getContentLengthLong();
            } else {
                throw new IOException("HTTP " + code);
            }
        } finally {
            probe.conn.disconnect();
        }

        if (!rangeSupported || total <= 0) {
            ConnHolder h = openFollow(url, token, null, "application/octet-stream");
            try {
                HttpURLConnection conn = h.conn;
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) throw new IOException("HTTP " + code);
                FileOutputStream out = new FileOutputStream(tmp);
                InputStream in = conn.getInputStream();
                byte[] buf = new byte[32768];
                int n;
                long read = 0;
                while ((n = in.read(buf)) != -1) { out.write(buf, 0, n); read += n; }
                out.close();
                in.close();
                UpLog.i("下载完成 " + read + " 字节");
            } finally {
                h.conn.disconnect();
            }
        } else {
            FileOutputStream out = new FileOutputStream(tmp);
            long pos = 0;
            int seg = 0;
            while (pos < total) {
                long end = Math.min(total - 1, pos + CHUNK - 1);
                boolean ok = false;
                Exception last = null;
                for (int attempt = 1; attempt <= 3 && !ok; attempt++) {
                    ConnHolder h = null;
                    try {
                        h = openFollow(url, token, "bytes=" + pos + "-" + end, "application/octet-stream");
                        HttpURLConnection conn = h.conn;
                        int c = conn.getResponseCode();
                        if (c != 206 && c != 200) throw new IOException("HTTP " + c);
                        InputStream in = conn.getInputStream();
                        byte[] buf = new byte[32768];
                        int n;
                        long got = 0;
                        while ((n = in.read(buf)) != -1) { out.write(buf, 0, n); got += n; }
                        in.close();
                        if (got != end - pos + 1) throw new IOException("短读 " + got + "/" + (end - pos + 1));
                        out.flush();
                        pos = end + 1;
                        seg++;
                        ok = true;
                        UpLog.i("分段 " + seg + " 完成 " + pos + "/" + total);
                    } catch (Exception e) {
                        last = e;
                        UpLog.w("分段 " + (seg + 1) + " 第 " + attempt + " 次失败：" + e.getMessage());
                    } finally {
                        if (h != null) h.conn.disconnect();
                    }
                }
                if (!ok) {
                    out.close();
                    throw new IOException("分段下载失败: " + (last == null ? "unknown" : last.getMessage()));
                }
            }
            out.close();
            UpLog.i("下载完成 " + pos + " 字节");
        }

        String sha = sha256(tmp);
        if (expectedSha256 != null && !expectedSha256.isEmpty()
                && !expectedSha256.equalsIgnoreCase(sha)) {
            tmp.delete();
            throw new IOException("sha256 校验失败: " + sha);
        }
        UpLog.i("sha256 校验通过 " + sha);
        if (dest.exists()) dest.delete();
        if (!tmp.renameTo(dest)) throw new IOException("无法保存 APK 文件");
    }

    static String sha256(File file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            InputStream in = new java.io.FileInputStream(file);
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
            in.close();
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            throw new IOException(e);
        }
    }
}
