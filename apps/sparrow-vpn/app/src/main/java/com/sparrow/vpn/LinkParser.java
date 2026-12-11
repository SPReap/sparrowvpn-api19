package com.sparrow.vpn;

import android.net.Uri;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Subscription text -> servers -> sing-box config. */
public class LinkParser {

    public static List<Server> parseSubscription(String body) {
        String text = body == null ? "" : body.trim();
        if (!text.contains("://")) {
            String d = b64(text);
            if (d != null) text = d;
        }
        List<Server> out = new ArrayList<Server>();
        for (String line : text.split("[\\r\\n]+")) {
            line = line.trim();
            if (line.isEmpty()) continue;
            try {
                Server s = parseLink(line);
                if (s != null) out.add(s);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    static String b64(String s) {
        s = s.replaceAll("\\s", "");
        if (s.isEmpty()) return null;
        try {
            return new String(Base64.decode(s, Base64.DEFAULT), "UTF-8");
        } catch (Exception ignored) {
        }
        try {
            return new String(Base64.decode(s, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP), "UTF-8");
        } catch (Exception ignored) {
        }
        return null;
    }

    public static Server parseLink(String line) throws Exception {
        int i = line.indexOf("://");
        if (i <= 0) return null;
        String scheme = line.substring(0, i).toLowerCase(Locale.US);
        Server s;
        if (scheme.equals("vless") || scheme.equals("trojan")) {
            s = parseUriStyle(line, scheme);
        } else if (scheme.equals("vmess")) {
            s = parseVmess(line);
        } else if (scheme.equals("ss")) {
            s = parseSs(line);
        } else {
            s = new Server();
            s.raw = line;
            s.proto = scheme;
            Uri u = Uri.parse(line);
            s.name = u.getFragment() != null ? u.getFragment() : scheme;
            s.host = stripBrackets(u.getHost());
            s.port = u.getPort();
            s.unsupported("протокол " + scheme + " пока не поддерживается");
            return s;
        }
        if (s == null || s.host.isEmpty() || s.port <= 0) return null;
        if (s.name.isEmpty()) s.name = s.host;
        check(s);
        return s;
    }

    static String stripBrackets(String h) {
        if (h == null) return "";
        if (h.startsWith("[") && h.endsWith("]")) return h.substring(1, h.length() - 1);
        return h;
    }

    static Server parseUriStyle(String line, String scheme) {
        Uri u = Uri.parse(line);
        Server s = new Server();
        s.raw = line;
        s.proto = scheme;
        String ui = u.getEncodedUserInfo();
        s.id = ui == null ? "" : Uri.decode(ui);
        s.host = stripBrackets(u.getHost());
        s.port = u.getPort();
        for (String k : u.getQueryParameterNames()) {
            String v = u.getQueryParameter(k);
            if (v != null) s.q.put(k, v);
        }
        String f = u.getFragment();
        s.name = f == null ? "" : f.trim();
        return s;
    }

    static Server parseVmess(String line) throws Exception {
        String json = b64(line.substring(8));
        if (json == null) return null;
        JSONObject o = new JSONObject(json);
        Server s = new Server();
        s.raw = line;
        s.proto = "vmess";
        s.name = o.optString("ps", "").trim();
        s.host = o.optString("add", "").trim();
        s.port = Integer.parseInt(o.optString("port", "-1").trim());
        s.id = o.optString("id", "");
        s.q.put("aid", o.optString("aid", "0"));
        s.q.put("scy", o.optString("scy", "auto"));
        String net = o.optString("net", "tcp");
        s.q.put("type", net);
        s.q.put("headerType", o.optString("type", ""));
        s.q.put("host", o.optString("host", ""));
        s.q.put("path", o.optString("path", ""));
        if (net.equals("grpc")) s.q.put("serviceName", o.optString("path", ""));
        s.q.put("security", "tls".equals(o.optString("tls", "")) ? "tls" : "none");
        s.q.put("sni", o.optString("sni", ""));
        s.q.put("alpn", o.optString("alpn", ""));
        s.q.put("fp", o.optString("fp", ""));
        return s;
    }

    static Server parseSs(String line) {
        Server s = new Server();
        s.raw = line;
        s.proto = "shadowsocks";
        String rest = line.substring(5);
        int h = rest.indexOf('#');
        if (h >= 0) {
            s.name = Uri.decode(rest.substring(h + 1)).trim();
            rest = rest.substring(0, h);
        }
        int qm = rest.indexOf('?');
        if (qm >= 0) {
            if (rest.substring(qm + 1).contains("plugin=")) s.unsupported("плагины shadowsocks пока не поддерживаются");
            rest = rest.substring(0, qm);
        }
        if (rest.endsWith("/")) rest = rest.substring(0, rest.length() - 1);
        String userinfo, hostport;
        int at = rest.lastIndexOf('@');
        if (at >= 0) {
            userinfo = Uri.decode(rest.substring(0, at));
            hostport = rest.substring(at + 1);
            String dec = b64(userinfo);
            if (dec != null && dec.contains(":")) userinfo = dec;
        } else {
            String dec = b64(rest);
            if (dec == null) return null;
            at = dec.lastIndexOf('@');
            if (at < 0) return null;
            userinfo = dec.substring(0, at);
            hostport = dec.substring(at + 1);
        }
        int c = userinfo.indexOf(':');
        if (c < 0) return null;
        s.method = userinfo.substring(0, c);
        s.id = userinfo.substring(c + 1);
        int p = hostport.lastIndexOf(':');
        if (p < 0) return null;
        s.host = stripBrackets(hostport.substring(0, p));
        try {
            s.port = Integer.parseInt(hostport.substring(p + 1).trim());
        } catch (NumberFormatException e) {
            return null;
        }
        return s;
    }

    static void check(Server s) {
        if (!s.supported) return;
        String type = s.q("type");
        if (!(type.isEmpty() || type.equals("tcp") || type.equals("raw") || type.equals("ws")
                || type.equals("grpc") || type.equals("httpupgrade"))) {
            s.unsupported("транспорт " + type + " пока не поддерживается");
            return;
        }
        if ((type.isEmpty() || type.equals("tcp") || type.equals("raw")) && s.q("headerType").equals("http")) {
            s.unsupported("tcp с http-заголовком пока не поддерживается");
            return;
        }
        String sec = s.q("security");
        if (!(sec.isEmpty() || sec.equals("none") || sec.equals("tls") || sec.equals("reality"))) {
            s.unsupported("защита " + sec + " пока не поддерживается");
        }
    }

    static boolean isIp(String h) {
        return h.matches("[0-9.]+") || h.contains(":");
    }

    /** Full sing-box config. The server address is already resolved to an IP, so sing-box never resolves it itself. */
    public static String buildConfig(Server s, String ip, int socksPort) throws Exception {
        JSONObject cfg = new JSONObject();
        cfg.put("log", new JSONObject().put("level", "info").put("timestamp", true));

        // DNS for sing-box itself goes through the proxy: direct DNS would loop back into the VPN.
        JSONObject dnsServer = new JSONObject().put("type", "tcp").put("tag", "remote")
                .put("server", "1.1.1.1").put("detour", "proxy");
        cfg.put("dns", new JSONObject().put("servers", new JSONArray().put(dnsServer)));

        JSONObject in = new JSONObject().put("type", "mixed").put("tag", "in")
                .put("listen", "127.0.0.1").put("listen_port", socksPort);
        cfg.put("inbounds", new JSONArray().put(in));
        cfg.put("outbounds", new JSONArray().put(buildOutbound(s, ip)));

        JSONObject dnsRule = new JSONObject().put("port", 53).put("action", "hijack-dns");
        cfg.put("route", new JSONObject().put("rules", new JSONArray().put(dnsRule))
                .put("final", "proxy").put("default_domain_resolver", "remote"));
        return cfg.toString(1);
    }

    static JSONObject buildOutbound(Server s, String ip) throws Exception {
        JSONObject o = new JSONObject();
        o.put("tag", "proxy");
        o.put("server", ip);
        o.put("server_port", s.port);
        if (s.proto.equals("vless")) {
            o.put("type", "vless");
            o.put("uuid", s.id);
            if (!s.q("flow").isEmpty()) o.put("flow", s.q("flow"));
            o.put("packet_encoding", "xudp");
        } else if (s.proto.equals("vmess")) {
            o.put("type", "vmess");
            o.put("uuid", s.id);
            o.put("security", s.q("scy").isEmpty() ? "auto" : s.q("scy"));
            int aid = 0;
            try { aid = Integer.parseInt(s.q("aid")); } catch (Exception ignored) { }
            o.put("alter_id", aid);
        } else if (s.proto.equals("trojan")) {
            o.put("type", "trojan");
            o.put("password", s.id);
        } else if (s.proto.equals("shadowsocks")) {
            o.put("type", "shadowsocks");
            o.put("method", s.method);
            o.put("password", s.id);
            return o;
        }

        String sec = s.q("security");
        if (s.proto.equals("trojan") && sec.isEmpty()) sec = "tls";
        if (sec.equals("tls") || sec.equals("reality")) {
            JSONObject tls = new JSONObject().put("enabled", true);
            String sni = s.q("sni");
            if (sni.isEmpty()) sni = s.q("peer");
            if (sni.isEmpty() && !isIp(s.host)) sni = s.host;
            if (!sni.isEmpty()) tls.put("server_name", sni);
            String ins = s.q("allowInsecure") + s.q("insecure");
            if (ins.contains("1") || ins.contains("true")) tls.put("insecure", true);
            String alpn = s.q("alpn");
            if (!alpn.isEmpty()) {
                JSONArray a = new JSONArray();
                for (String p : alpn.split(",")) if (!p.trim().isEmpty()) a.put(p.trim());
                tls.put("alpn", a);
            }
            String fp = s.q("fp");
            if (sec.equals("reality") && fp.isEmpty()) fp = "chrome";
            if (!fp.isEmpty()) tls.put("utls", new JSONObject().put("enabled", true).put("fingerprint", fp));
            if (sec.equals("reality")) {
                tls.put("reality", new JSONObject().put("enabled", true)
                        .put("public_key", s.q("pbk")).put("short_id", s.q("sid")));
            }
            o.put("tls", tls);
        }

        String type = s.q("type");
        String host = s.q("host");
        String path = s.q("path");
        if (type.equals("ws")) {
            JSONObject t = new JSONObject().put("type", "ws");
            int ed = path.indexOf("?ed=");
            if (ed >= 0) {
                try {
                    t.put("max_early_data", Integer.parseInt(path.substring(ed + 4).replaceAll("[^0-9].*$", "")));
                    t.put("early_data_header_name", "Sec-WebSocket-Protocol");
                } catch (Exception ignored) { }
                path = path.substring(0, ed);
            }
            t.put("path", path.isEmpty() ? "/" : path);
            if (!host.isEmpty()) t.put("headers", new JSONObject().put("Host", host));
            o.put("transport", t);
        } else if (type.equals("grpc")) {
            o.put("transport", new JSONObject().put("type", "grpc").put("service_name", s.q("serviceName")));
        } else if (type.equals("httpupgrade")) {
            JSONObject t = new JSONObject().put("type", "httpupgrade").put("path", path.isEmpty() ? "/" : path);
            if (!host.isEmpty()) t.put("host", host);
            o.put("transport", t);
        }
        return o;
    }
}
