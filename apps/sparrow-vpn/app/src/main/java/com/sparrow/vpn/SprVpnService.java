package com.sparrow.vpn;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * VPN: sing-box listens on 127.0.0.1:10808, the helper (tun2socks) gets the tun descriptor
 * from VpnService over a unix socket and sends all traffic to sing-box.
 * Android 4.4 cannot exclude an app from the VPN, so the server IP is left out of the VPN routes instead.
 */
public class SprVpnService extends VpnService {
    public static final String ACTION_START = "com.sparrow.vpn.START";
    public static final String ACTION_STOP = "com.sparrow.vpn.STOP";
    static final int SOCKS_PORT = 10808;
    static final int MTU = 1500;

    public static volatile String state = "off";   // off, connecting, on, error
    public static volatile String error = "";
    public static volatile String serverName = "";

    private Process core, helper;
    private ParcelFileDescriptor tun;
    private final Object lock = new Object();

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_START.equals(action)) {
            final String link = intent.getStringExtra("link");
            new Thread(new Runnable() {
                public void run() { connect(link); }
            }).start();
        } else {
            new Thread(new Runnable() {
                public void run() {
                    synchronized (lock) {
                        stopAll();
                        state = "off";
                    }
                    stopSelf();
                }
            }).start();
        }
        return START_NOT_STICKY;
    }

    private void connect(String link) {
        synchronized (lock) {
            stopAll();
            error = "";
            state = "connecting";
            try {
                Server s = LinkParser.parseLink(link);
                if (s == null || !s.supported) throw new Exception(s == null ? "не удалось разобрать ссылку" : s.why);
                serverName = s.name;

                String ip = null;
                for (InetAddress a : InetAddress.getAllByName(s.host)) {
                    if (a instanceof Inet4Address) { ip = a.getHostAddress(); break; }
                }
                if (ip == null) throw new Exception("у сервера нет IPv4-адреса");

                File cfg = new File(getFilesDir(), "config.json");
                FileOutputStream o = new FileOutputStream(cfg);
                o.write(LinkParser.buildConfig(s, ip, SOCKS_PORT).getBytes("UTF-8"));
                o.close();

                Core.killLeftovers(this);
                core = Core.start(this, Core.SINGBOX, "core.log", "run", "-c", cfg.getAbsolutePath());
                if (!waitPort(SOCKS_PORT, 10000)) {
                    throw new Exception("ядро не запустилось:\n" + Core.tail(this, "core.log", 600));
                }

                Builder b = new Builder();
                b.setSession(s.name);
                b.setMtu(MTU);
                b.addAddress("172.19.0.1", 30);
                for (Object[] r : routesExcluding(ip)) b.addRoute((String) r[0], (Integer) r[1]);
                b.addDnsServer("1.1.1.1");
                b.setConfigureIntent(PendingIntent.getActivity(this, 0,
                        new Intent(this, MainActivity.class), PendingIntent.FLAG_UPDATE_CURRENT));
                tun = b.establish();
                if (tun == null) throw new Exception("нет разрешения на VPN");

                File sock = new File(getFilesDir(), "tun.sock");
                sock.delete();
                helper = Core.start(this, Core.HELPER, "helper.log",
                        "tun", sock.getAbsolutePath(), String.valueOf(SOCKS_PORT), String.valueOf(MTU));
                sendFd(sock.getAbsolutePath(), tun.getFileDescriptor());

                startForeground(1, notification("Подключено: " + s.name));
                state = "on";
            } catch (Exception e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
                stopAll();
                state = "error";
            }
        }
    }

    private void stopAll() {
        if (helper != null) { helper.destroy(); helper = null; }
        if (core != null) { core.destroy(); core = null; }
        if (tun != null) {
            try { tun.close(); } catch (IOException ignored) { }
            tun = null;
        }
        Core.killLeftovers(this);
        stopForeground(true);
    }

    @Override
    public void onRevoke() {
        stopAll();
        state = "off";
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        stopAll();
        if (!"error".equals(state)) state = "off";
        super.onDestroy();
    }

    static boolean waitPort(int port, int timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            try {
                Socket s = new Socket();
                s.connect(new InetSocketAddress("127.0.0.1", port), 500);
                s.close();
                return true;
            } catch (IOException e) {
                try { Thread.sleep(300); } catch (InterruptedException ignored) { }
            }
        }
        return false;
    }

    static void sendFd(String path, FileDescriptor fd) throws Exception {
        LocalSocket ls = null;
        for (int i = 0; i < 50 && ls == null; i++) {
            LocalSocket t = new LocalSocket();
            try {
                t.connect(new LocalSocketAddress(path, LocalSocketAddress.Namespace.FILESYSTEM));
                ls = t;
            } catch (IOException e) {
                try { t.close(); } catch (IOException ignored) { }
                Thread.sleep(100);
            }
        }
        if (ls == null) throw new Exception("помощник tun не запустился");
        ls.setFileDescriptorsForSend(new FileDescriptor[]{fd});
        ls.getOutputStream().write(1);
        ls.getOutputStream().flush();
        int r = ls.getInputStream().read();
        ls.close();
        if (r != 1) throw new Exception("помощник tun не принял интерфейс");
    }

    /** 0.0.0.0/0 without one address: 32 routes. */
    static Object[][] routesExcluding(String ip) {
        String[] p = ip.split("\\.");
        long a = 0;
        for (String x : p) a = (a << 8) | Long.parseLong(x);
        Object[][] out = new Object[32][];
        for (int len = 1; len <= 32; len++) {
            long bit = 1L << (32 - len);
            long mask = (0xFFFFFFFFL << (32 - len)) & 0xFFFFFFFFL;
            long net = (a ^ bit) & mask;
            String s = ((net >> 24) & 255) + "." + ((net >> 16) & 255) + "." + ((net >> 8) & 255) + "." + (net & 255);
            out[len - 1] = new Object[]{s, len};
        }
        return out;
    }

    @SuppressWarnings("deprecation")
    private Notification notification(String text) {
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26 ? Api26.builder(this) : new Notification.Builder(this);
        nb.setContentTitle("Sparrow VPN").setContentText(text)
                .setSmallIcon(android.R.drawable.ic_lock_lock).setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 0,
                        new Intent(this, MainActivity.class), PendingIntent.FLAG_UPDATE_CURRENT));
        return nb.build();
    }
}
