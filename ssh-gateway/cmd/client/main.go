package main

import (
	"context"
	"crypto/tls"
	"crypto/x509"
	"encoding/binary"
	"errors"
	"flag"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/gorilla/websocket"
	"golang.org/x/crypto/ssh"

	"seyyed-ssh/internal/wsconn"
)

func loadRootCAs() (*x509.CertPool, bool) {
	if pool, err := x509.SystemCertPool(); err == nil && pool != nil {
		// On Linux/macOS/Windows SystemCertPool works; on Android GOOS=linux it may be empty.
		loaded := 0
		for _, dir := range []string{"/apex/com.android.conscrypt/cacerts", "/system/etc/security/cacerts"} {
			entries, err2 := os.ReadDir(dir)
			if err2 != nil {
				continue
			}
			for _, ent := range entries {
				if ent.IsDir() {
					continue
				}
				if pemBytes, err3 := os.ReadFile(filepath.Join(dir, ent.Name())); err3 == nil {
					if pool.AppendCertsFromPEM(pemBytes) {
						loaded++
					}
				}
			}
		}
		if loaded > 0 {
			return pool, true
		}
		// Check if standard Linux/macOS CA bundle exists
		for _, f := range []string{"/etc/ssl/certs/ca-certificates.crt", "/etc/pki/tls/certs/ca-bundle.crt", "/etc/ssl/cert.pem"} {
			if _, stErr := os.Stat(f); stErr == nil {
				return pool, true
			}
		}
	}
	return nil, false
}

type sshTarget struct {
	Host       string
	ResolvedIP string
	Port       string
	User       string
	Pass       string
	Transport  string // direct | ws | wss
	WSPath     string
	SNI        string
	Insecure   bool
}

func makeAndroidSafeDialer() *net.Dialer {
	// Android has no /etc/resolv.conf, so CGO_ENABLED=0 Go binaries fall back to [::1]:53.
	// Use a pure-Go DNS resolver targeting public DNS when system lookup fails.
	resolver := &net.Resolver{
		PreferGo: true,
		Dial: func(ctx context.Context, network, address string) (net.Conn, error) {
			d := &net.Dialer{Timeout: 4 * time.Second}
			if c, err := d.DialContext(ctx, "udp", "1.1.1.1:53"); err == nil {
				return c, nil
			}
			return d.DialContext(ctx, "udp", "8.8.8.8:53")
		},
	}
	return &net.Dialer{
		Timeout:   12 * time.Second,
		KeepAlive: 20 * time.Second,
		Resolver:  resolver,
	}
}

func parseSSHLink(raw string) (*sshTarget, error) {
	u, err := url.Parse(strings.TrimSpace(raw))
	if err != nil {
		return nil, err
	}
	if !strings.EqualFold(u.Scheme, "ssh") {
		return nil, fmt.Errorf("unsupported scheme %q", u.Scheme)
	}
	host := u.Hostname()
	port := u.Port()
	if port == "" {
		port = "22"
	}
	if host == "" {
		return nil, errors.New("missing ssh host")
	}
	user := ""
	pass := ""
	if u.User != nil {
		user = u.User.Username()
		pass, _ = u.User.Password()
	}
	q := u.Query()
	transport := strings.ToLower(strings.TrimSpace(q.Get("transport")))
	if transport == "" {
		transport = "direct"
	}
	wsPath := strings.TrimSpace(q.Get("path"))
	if wsPath == "" {
		wsPath = "/ssh-ws"
	}
	if !strings.HasPrefix(wsPath, "/") {
		wsPath = "/" + wsPath
	}
	sni := strings.TrimSpace(q.Get("sni"))
	if sni == "" {
		sni = host
	}
	insecure := q.Get("insecure") == "1" || strings.EqualFold(q.Get("insecure"), "true")

	return &sshTarget{
		Host:      host,
		Port:      port,
		User:      user,
		Pass:      pass,
		Transport: transport,
		WSPath:    wsPath,
		SNI:       sni,
		Insecure:  insecure,
	}, nil
}

type clientManager struct {
	target *sshTarget
	mu     sync.Mutex
	client *ssh.Client
}

func (m *clientManager) dialSSH() (*ssh.Client, error) {
	dialHost := m.target.Host
	if strings.TrimSpace(m.target.ResolvedIP) != "" {
		dialHost = strings.TrimSpace(m.target.ResolvedIP)
	}
	addr := net.JoinHostPort(dialHost, m.target.Port)
	sniAddr := net.JoinHostPort(m.target.Host, m.target.Port)
	netDialer := makeAndroidSafeDialer()
	var rawConn net.Conn
	var err error

	if m.target.Transport == "ws" || m.target.Transport == "wss" {
		scheme := m.target.Transport
		wsURL := fmt.Sprintf("%s://%s%s", scheme, addr, m.target.WSPath)
		rootCAs, hasCAs := loadRootCAs()
		dialer := websocket.Dialer{
			HandshakeTimeout: 12 * time.Second,
			NetDialContext:   netDialer.DialContext,
			TLSClientConfig: &tls.Config{
				ServerName:         m.target.SNI,
				RootCAs:            rootCAs,
				InsecureSkipVerify: m.target.Insecure || !hasCAs,
			},
		}
		hdr := http.Header{}
		hdr.Set("Host", m.target.SNI)
		hdr.Set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0 Safari/537.36")
		ws, _, err2 := dialer.Dial(wsURL, hdr)
		if err2 != nil {
			return nil, fmt.Errorf("ws dial %s: %w", wsURL, err2)
		}
		rawConn = wsconn.New(ws)
	} else {
		rawConn, err = netDialer.Dial("tcp", addr)
		if err != nil {
			return nil, fmt.Errorf("tcp dial %s: %w", addr, err)
		}
		if tc, ok := rawConn.(*net.TCPConn); ok {
			_ = tc.SetKeepAlive(true)
			_ = tc.SetKeepAlivePeriod(20 * time.Second)
			_ = tc.SetNoDelay(true)
		}
	}

	sshCfg := &ssh.ClientConfig{
		User:            m.target.User,
		Auth:            []ssh.AuthMethod{ssh.Password(m.target.Pass)},
		HostKeyCallback: ssh.InsecureIgnoreHostKey(),
		Timeout:         12 * time.Second,
		ClientVersion:   "SSH-2.0-OpenSSH_9.6",
	}

	c, chans, reqs, err := ssh.NewClientConn(rawConn, sniAddr, sshCfg)
	if err != nil {
		_ = rawConn.Close()
		return nil, fmt.Errorf("ssh handshake: %w", err)
	}
	cli := ssh.NewClient(c, chans, reqs)

	// Keepalive loop
	go func(cl *ssh.Client) {
		tk := time.NewTicker(20 * time.Second)
		defer tk.Stop()
		for range tk.C {
			_, _, err := cl.SendRequest("keepalive@openssh.com", true, nil)
			if err != nil {
				_ = cl.Close()
				return
			}
		}
	}(cli)

	return cli, nil
}

func (m *clientManager) getClient() (*ssh.Client, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.client != nil {
		return m.client, nil
	}
	cli, err := m.dialSSH()
	if err != nil {
		return nil, err
	}
	m.client = cli
	return cli, nil
}

func (m *clientManager) resetClient(bad *ssh.Client) {
	m.mu.Lock()
	if m.client == bad {
		_ = m.client.Close()
		m.client = nil
	}
	m.mu.Unlock()
}

func (m *clientManager) dialTarget(addr string) (net.Conn, error) {
	cli, err := m.getClient()
	if err != nil {
		return nil, err
	}
	conn, err := cli.Dial("tcp", addr)
	if err != nil {
		m.resetClient(cli)
		cli, err = m.getClient()
		if err != nil {
			return nil, err
		}
		conn, err = cli.Dial("tcp", addr)
		if err != nil {
			return nil, err
		}
	}
	return conn, nil
}

func handleSocks5(local net.Conn, mgr *clientManager) {
	defer local.Close()
	buf := make([]byte, 260)

	// Greeting: VER NMETHODS METHODS
	if _, err := io.ReadFull(local, buf[:2]); err != nil || buf[0] != 0x05 {
		return
	}
	nMethods := int(buf[1])
	if _, err := io.ReadFull(local, buf[:nMethods]); err != nil {
		return
	}
	// No auth required
	if _, err := local.Write([]byte{0x05, 0x00}); err != nil {
		return
	}

	// Request: VER CMD RSV ATYP DST.ADDR DST.PORT
	if _, err := io.ReadFull(local, buf[:4]); err != nil || buf[0] != 0x05 {
		return
	}
	if buf[1] != 0x01 { // CONNECT only
		_, _ = local.Write([]byte{0x05, 0x07, 0x00, 0x01, 0, 0, 0, 0, 0, 0})
		return
	}

	var host string
	switch buf[3] {
	case 0x01: // IPv4
		if _, err := io.ReadFull(local, buf[:4]); err != nil {
			return
		}
		host = net.IP(buf[:4]).String()
	case 0x03: // Domain
		if _, err := io.ReadFull(local, buf[:1]); err != nil {
			return
		}
		dLen := int(buf[0])
		if _, err := io.ReadFull(local, buf[:dLen]); err != nil {
			return
		}
		host = string(buf[:dLen])
	case 0x04: // IPv6
		if _, err := io.ReadFull(local, buf[:16]); err != nil {
			return
		}
		host = net.IP(buf[:16]).String()
	default:
		return
	}

	if _, err := io.ReadFull(local, buf[:2]); err != nil {
		return
	}
	port := binary.BigEndian.Uint16(buf[:2])
	targetAddr := net.JoinHostPort(host, fmt.Sprintf("%d", port))

	remote, err := mgr.dialTarget(targetAddr)
	if err != nil {
		_, _ = local.Write([]byte{0x05, 0x04, 0x00, 0x01, 0, 0, 0, 0, 0, 0})
		return
	}
	defer remote.Close()

	// Success reply
	if _, err := local.Write([]byte{0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0}); err != nil {
		return
	}

	var wg sync.WaitGroup
	wg.Add(2)
	go func() {
		defer wg.Done()
		_, _ = io.Copy(remote, local)
	}()
	go func() {
		defer wg.Done()
		_, _ = io.Copy(local, remote)
	}()
	wg.Wait()
}

func main() {
	link := flag.String("link", "", "ssh:// link")
	listen := flag.String("listen", "127.0.0.1:10819", "Local SOCKS5 listen address")
	resolvedIP := flag.String("ip", "", "Optional pre-resolved server IP (bypasses Android /etc/resolv.conf)")
	flag.Parse()

	if strings.TrimSpace(*link) == "" {
		log.Fatal("ERROR: -link is required")
	}
	target, err := parseSSHLink(*link)
	if err != nil {
		log.Fatalf("ERROR: invalid ssh link: %v", err)
	}
	target.ResolvedIP = strings.TrimSpace(*resolvedIP)

	mgr := &clientManager{target: target}
	// Pre-warm initial SSH handshake so tunnel fails fast on bad credentials
	if _, err := mgr.getClient(); err != nil {
		log.Fatalf("ERROR: initial SSH connect failed: %v", err)
	}

	ln, err := net.Listen("tcp", *listen)
	if err != nil {
		log.Fatalf("ERROR: listen %s failed: %v", *listen, err)
	}
	log.Printf("[SSH-BRIDGE] Connected (%s) -> local SOCKS5 on %s", target.Transport, *listen)

	for {
		c, err := ln.Accept()
		if err != nil {
			continue
		}
		go handleSocks5(c, mgr)
	}
}
