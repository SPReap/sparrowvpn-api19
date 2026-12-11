# Sparrow VPN (test version 0.1)

VPN client for Android 4.4+ on the sing-box core.

- Paste an HTTPS subscription link → server list (vless, vmess, trojan, shadowsocks links; base64 or plain).
- Ping: TCP connect time to every server. "Интернет?": checks the internet (through the VPN when it is on).
- Connect: sing-box runs on 127.0.0.1:10808, the helper (tun2socks) takes the VpnService interface
  and sends all traffic to sing-box. The server IP is left out of the VPN routes, so there is no loop.

Inside the APK (built in Actions, not stored here):
- `libsingbox.so` — sing-box (GPL-3.0, https://github.com/SagerNet/sing-box), unmodified.
- `libsprhelper.so` — our helper from `helper/`, uses tun2socks (MIT, https://github.com/xjasonlyu/tun2socks).

Build and test: Actions → Sparrow VPN build. Optional secret SUB_URL enables the connection test.
