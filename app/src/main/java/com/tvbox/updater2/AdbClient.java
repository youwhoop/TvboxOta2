package com.tvbox.updater2;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Minimal ADB client speaking the real ADB wire protocol to the device's local adbd.
 *
 * The legacy updater uses this channel because "su" on these boxes is restricted
 * to the shell group, while adbd's shell service runs as shell/root.
 *
 * Flow: CNXN handshake -> OPEN "shell:<cmd>" -> OKAY -> WRTE (output) -> OKAY ack.
 */
final class AdbClient {
    private static final String HOST = "127.0.0.1";
    private static final int PORT = 5555;

    private static final int A_CNXN = 0x4e584e43;
    private static final int A_AUTH = 0x48545541;
    private static final int A_OPEN = 0x4e45504f;
    private static final int A_OKAY = 0x59414d4f;
    private static final int A_CLSE = 0x45534c43;
    private static final int A_WRTE = 0x45545257;

    private static final int A_VERSION = 0x01000000;
    private static final int MAX_PAYLOAD = 256 * 1024;
    private static final int LOCAL_ID = 0x0a0a0a0a;

    private static final String BANNER = "host::features=cmd,abb_exec,abb_shell_v2"
            + ",fixed_push_mkdir,fixed_push_symlink_timestamp,remount_shell";

    static String run(String command) {
        Socket socket = null;
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(HOST, PORT), 3000);
            socket.setSoTimeout(20000);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            DataInputStream in = new DataInputStream(socket.getInputStream());

            sendPacket(out, A_CNXN, A_VERSION, MAX_PAYLOAD,
                    BANNER.getBytes(StandardCharsets.UTF_8));
            Packet cnxn = readPacket(in);
            if (cnxn.cmd == A_AUTH) {
                return "rc=-1 adb AUTH required (unsupported on this device)";
            }
            if (cnxn.cmd != A_CNXN) {
                return "rc=-1 adb cnxn failed cmd=0x" + Integer.toHexString(cnxn.cmd);
            }

            String service = "shell:su 0 sh -c '" + escape(command) + "'";
            sendPacket(out, A_OPEN, LOCAL_ID, 0, service.getBytes(StandardCharsets.UTF_8));

            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            int remoteId = 0;
            long deadline = System.currentTimeMillis() + 20000;
            while (System.currentTimeMillis() < deadline) {
                Packet p;
                try {
                    p = readPacket(in);
                } catch (Exception e) {
                    break; // socket closed / timeout -> use whatever output we collected
                }
                if (p.cmd == A_AUTH) return "rc=-1 adb AUTH required";
                if (p.cmd == A_CLSE) break;
                if (p.cmd == A_OKAY) {
                    remoteId = p.arg0;
                    continue;
                }
                if (p.cmd == A_WRTE) {
                    buf.write(p.data);
                    String sofar = buf.toString("UTF-8");
                    sendPacket(out, A_OKAY, LOCAL_ID, p.arg0, null);
                    if (sofar.matches("(?s).*OTA2_RC=\\d+.*")) break;
                }
            }
            String text = buf.toString("UTF-8").trim();
            return "rc=0 " + text;
        } catch (Exception e) {
            return "rc=-1 adb exception=" + e.getMessage();
        } finally {
            if (socket != null) {
                try { socket.close(); } catch (Exception ignored) {}
            }
        }
    }

    private static void sendPacket(DataOutputStream out, int cmd, int arg0, int arg1,
                                   byte[] data) throws Exception {
        int len = data == null ? 0 : data.length;
        int chk = 0;
        if (data != null) {
            for (byte b : data) chk += (b & 0xff);
        }
        out.writeInt(le(cmd));
        out.writeInt(le(arg0));
        out.writeInt(le(arg1));
        out.writeInt(le(len));
        out.writeInt(le(chk));
        out.writeInt(le(cmd ^ 0xffffffff));
        if (data != null) out.write(data);
        out.flush();
    }

    private static class Packet {
        int cmd, arg0, arg1;
        byte[] data = new byte[0];
    }

    private static Packet readPacket(DataInputStream in) throws Exception {
        Packet p = new Packet();
        p.cmd = le(in.readInt());
        p.arg0 = le(in.readInt());
        p.arg1 = le(in.readInt());
        int len = le(in.readInt());
        le(in.readInt()); // data_check
        le(in.readInt()); // magic
        if (len > 0 && len <= MAX_PAYLOAD) {
            p.data = new byte[len];
            in.readFully(p.data);
        }
        return p;
    }

    private static int le(int v) {
        return Integer.reverseBytes(v);
    }

    private static String escape(String s) {
        return s.replace("'", "'\\''");
    }
}
