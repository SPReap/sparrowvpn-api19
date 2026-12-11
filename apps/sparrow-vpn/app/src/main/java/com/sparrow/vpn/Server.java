package com.sparrow.vpn;

import java.util.HashMap;
import java.util.Map;

/** One server from a subscription. */
public class Server {
    public String raw = "";        // the original link
    public String proto = "";      // vless, vmess, trojan, shadowsocks
    public String name = "";
    public String host = "";
    public int port = -1;
    public String id = "";         // uuid or password
    public String method = "";     // shadowsocks cipher
    public final Map<String, String> q = new HashMap<String, String>();
    public boolean supported = true;
    public String why = "";

    public String q(String key) {
        String v = q.get(key);
        return v == null ? "" : v.trim();
    }

    void unsupported(String reason) {
        supported = false;
        why = reason;
    }
}
