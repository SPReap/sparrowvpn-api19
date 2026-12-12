// sprhelper: small helper for Sparrow VPN on old Android.
//
//	sprhelper fetch <url>                 download a subscription (Go TLS + built-in root certificates)
//	sprhelper tun <socket> <port> <mtu>   receive the VpnService tun descriptor over a unix socket
//	                                      and pass all traffic to socks5://127.0.0.1:<port> (tun2socks)
//	sprhelper version

//go:debug x509usefallbackroots=1
package main

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"os/signal"
	"strconv"
	"syscall"
	"time"

	"github.com/xjasonlyu/tun2socks/v2/engine"
	_ "golang.org/x/crypto/x509roots/fallback"
)

// Android has no /etc/resolv.conf, so Go's resolver gets explicit DNS servers.
func init() {
	net.DefaultResolver = &net.Resolver{
		PreferGo: true,
		Dial: func(ctx context.Context, network, _ string) (net.Conn, error) {
			d := net.Dialer{Timeout: 5 * time.Second}
			c, err := d.DialContext(ctx, network, "1.1.1.1:53")
			if err != nil {
				return d.DialContext(ctx, network, "8.8.8.8:53")
			}
			return c, nil
		},
	}
}

func fail(format string, a ...any) {
	fmt.Fprintf(os.Stderr, format+"\n", a...)
	os.Exit(1)
}

func main() {
	if len(os.Args) < 2 {
		fail("usage: sprhelper fetch|tun|version")
	}
	switch os.Args[1] {
	case "version":
		fmt.Println("sprhelper 0.1")
	case "fetch":
		if len(os.Args) < 3 {
			fail("нет ссылки")
		}
		fetch(os.Args[2])
	case "tun":
		if len(os.Args) < 5 {
			fail("usage: sprhelper tun <socket> <port> <mtu>")
		}
		runTun(os.Args[2], os.Args[3], os.Args[4])
	default:
		fail("неизвестная команда %s", os.Args[1])
	}
}

// clean hides the URL (it contains the subscription key) from error messages.
func clean(err error) error {
	var ue *url.Error
	if errors.As(err, &ue) {
		return ue.Err
	}
	return err
}

func fetch(link string) {
	req, err := http.NewRequest("GET", link, nil)
	if err != nil {
		fail("неверная ссылка")
	}
	req.Header.Set("User-Agent", "v2rayNG/1.9.16")
	client := &http.Client{Timeout: 30 * time.Second}
	resp, err := client.Do(req)
	if err != nil {
		fail("%v", clean(err))
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		fail("сервер подписки ответил %s", resp.Status)
	}
	if _, err := io.Copy(os.Stdout, io.LimitReader(resp.Body, 5<<20)); err != nil {
		fail("%v", clean(err))
	}
}

func runTun(sock, port, mtuS string) {
	mtu, err := strconv.Atoi(mtuS)
	if err != nil {
		fail("bad mtu")
	}
	os.Remove(sock)
	l, err := net.ListenUnix("unix", &net.UnixAddr{Name: sock, Net: "unix"})
	if err != nil {
		fail("listen: %v", err)
	}
	c, err := l.AcceptUnix()
	if err != nil {
		fail("accept: %v", err)
	}
	buf := make([]byte, 8)
	oob := make([]byte, syscall.CmsgSpace(4))
	_, oobn, _, _, err := c.ReadMsgUnix(buf, oob)
	if err != nil {
		fail("recv: %v", err)
	}
	msgs, err := syscall.ParseSocketControlMessage(oob[:oobn])
	if err != nil || len(msgs) == 0 {
		fail("no tun descriptor")
	}
	fds, err := syscall.ParseUnixRights(&msgs[0])
	if err != nil || len(fds) == 0 {
		fail("no tun descriptor")
	}
	c.Write([]byte{1})
	c.Close()
	l.Close()
	os.Remove(sock)

	engine.Insert(&engine.Key{
		Device:   fmt.Sprintf("fd://%d", fds[0]),
		Proxy:    "socks5://127.0.0.1:" + port,
		MTU:      mtu,
		LogLevel: "info",
	})
	engine.Start()
	fmt.Println("tun2socks started, fd", fds[0])

	sig := make(chan os.Signal, 1)
	signal.Notify(sig, syscall.SIGINT, syscall.SIGTERM)
	<-sig
	engine.Stop()
}
