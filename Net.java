package com.sparrow.vpn;

import android.content.Context;

import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;

public class Net {

    /** Downloads the subscription with the Go helper: modern TLS and fresh root certificates even on Android 4.4. */
    public static String fetch(Context c, String url) throws Exception {
        return Core.run(c, Core.HELPER, 6 << 20, "fetch", url);
    }

    /** TCP connect time to the server, ms; -1 if no answer. */
    public static long tcpPing(String host, int port, int timeoutMs) {
        try {
            InetAddress a = InetAddress.getByName(host);
            Socket s = new Socket();
            long t = System.nanoTime();
            s.connect(new InetSocketAddress(a, port), timeoutMs);
            long ms = (System.nanoTime() - t) / 1000000;
            s.close();
            return Math.max(1, ms);
        } catch (Exception e) {
            return -1;
        }
    }

    /** Is the internet reachable (through the VPN when it is on)? ms or -1. */
    public static long checkInternet() {
        String[] urls = {"http://www.gstatic.com/generate_204", "http://cp.cloudflare.com/generate_204"};
        for (String u : urls) {
            HttpURLConnection con = null;
            try {
                long t = System.nanoTime();
                con = (HttpURLConnection) new URL(u).openConnection();
                con.setConnectTimeout(10000);
                con.setReadTimeout(10000);
                con.setUseCaches(false);
                int code = con.getResponseCode();
                long ms = (System.nanoTime() - t) / 1000000;
                if (code == 204 || code == 200) return Math.max(1, ms);
            } catch (Exception ignored) {
            } finally {
                if (con != null) con.disconnect();
            }
        }
        return -1;
    }
}
