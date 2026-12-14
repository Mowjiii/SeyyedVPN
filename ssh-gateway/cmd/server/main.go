package main

import (
	"bytes"
	"crypto/ed25519"
	"crypto/rand"
	"encoding/binary"
	"encoding/json"
	"encoding/pem"
	"errors"
	"flag"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/gorilla/websocket"
	"golang.org/x/crypto/ssh"

	"seyyed-ssh/internal/wsconn"
)

type Config struct {
	ListenSSH string
	ListenWS  string
	WSPath    string
	TLSCert   string
	TLSKey    string
	APIUrl    string
	ServerID  int
	Secret    string
	HostKey   string
}

type authReq struct {
	Username string `json:"username"`
	Password string `json:"password"`
	ServerID int    `json:"server_id"`
	ClientIP string `json:"client_ip"`
}

type authResp struct {
	OK             bool   `json:"ok"`
	AccountID      int64  `json:"account_id"`
	RemainingBytes int64  `json:"remaining_bytes"`
	Unlimited      bool   `json:"unlimited"`
	Reason         string `json:"reason"`
}

type usageReq struct {
	ServerID    int    `json:"server_id"`
	AccountID   int64  `json:"account_id"`
	DownBytes   int64  `json:"down_bytes"`
	UpBytes     int64  `json:"up_bytes"`
	DurationSec int64  `json:"duration_sec"`
	BatchID     string `json:"batch_id"`
}

type usageResp struct {
	OK             bool  `json:"ok"`
	AllowContinue  bool  `json:"allow_continue"`
	RemainingBytes int64 `json:"remaining_bytes"`
}

type heartbeatReq struct {
	ServerID       int `json:"server_id"`
	ActiveSessions int `json:"active_sessions"`
}

type directTCPIPData struct {
	DestAddr   string
	DestPort   uint32
	OriginAddr string
	OriginPort uint32
}

type Gateway struct {
	cfg            Config
	httpClient     *http.Client
	hostSigner     ssh.Signer
	activeSessions atomic.Int64
	sessionMapMu   sync.Mutex
	sessionMeta    map[string]*sessionInfo
}

type sessionInfo struct {
	accountID int64
	username  string
}

func envOr(key, fallback string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return fallback
}

func main() {
	var cfg Config
	flag.StringVar(&cfg.ListenSSH, "listen-ssh", envOr("SEYYED_LISTEN_SSH", ":2222"), "Direct SSH listen address (empty to disable)")
	flag.StringVar(&cfg.ListenWS, "listen-ws", envOr("SEYYED_LISTEN_WS", ":8443"), "WebSocket SSH listen address (empty to disable)")
	flag.StringVar(&cfg.WSPath, "ws-path", envOr("SEYYED_WS_PATH", "/ssh-ws"), "WebSocket path")
	flag.StringVar(&cfg.TLSCert, "tls-cert", envOr("SEYYED_TLS_CERT", ""), "Optional TLS certificate PEM path for WSS")
	flag.StringVar(&cfg.TLSKey, "tls-key", envOr("SEYYED_TLS_KEY", ""), "Optional TLS key PEM path for WSS")
	flag.StringVar(&cfg.APIUrl, "api-url", envOr("SEYYED_API_URL", "https://api.itcenter.blog"), "Seyyed backend API base URL")
	flag.IntVar(&cfg.ServerID, "server-id", 0, "SSH Server ID from Seyyed Admin Panel")
	flag.StringVar(&cfg.Secret, "secret", envOr("SEYYED_GATEWAY_SECRET", ""), "Gateway secret from Seyyed Admin Panel")
	flag.StringVar(&cfg.HostKey, "host-key", envOr("SEYYED_HOST_KEY", "/var/lib/seyyed-ssh-gw/host_ed25519.pem"), "SSH host key path")
	flag.Parse()

	cfg.APIUrl = strings.TrimRight(strings.TrimSpace(cfg.APIUrl), "/")
	if cfg.ServerID <= 0 || cfg.Secret == "" {
		log.Fatal("ERROR: --server-id and --secret are required")
	}
	if !strings.HasPrefix(cfg.WSPath, "/") {
		cfg.WSPath = "/" + cfg.WSPath
	}

	signer, err := loadOrCreateHostKey(cfg.HostKey)
	if err != nil {
		log.Fatalf("ERROR: host key init failed: %v", err)
	}

	gw := &Gateway{
		cfg: cfg,
		httpClient: &http.Client{
			Timeout: 10 * time.Second,
		},
		hostSigner:  signer,
		sessionMeta: make(map[string]*sessionInfo),
	}

	go gw.heartbeatLoop()

	var wg sync.WaitGroup
	if strings.TrimSpace(cfg.ListenSSH) != "" {
		wg.Add(1)
		go func() {
			defer wg.Done()
			gw.serveDirectSSH()
		}()
	}
	if strings.TrimSpace(cfg.ListenWS) != "" {
		wg.Add(1)
		go func() {
			defer wg.Done()
			gw.serveWebSocketSSH()
		}()
	}

	log.Printf("[SEYYED-SSH-GW] Started | server_id=%d | direct=%q | ws=%q%s | api=%s",
		cfg.ServerID, cfg.ListenSSH, cfg.ListenWS, cfg.WSPath, cfg.APIUrl)
	wg.Wait()
}

func loadOrCreateHostKey(path string) (ssh.Signer, error) {
	if raw, err := os.ReadFile(path); err == nil {
		if signer, err2 := ssh.ParsePrivateKey(raw); err2 == nil {
			return signer, nil
		}
	}
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return nil, err
	}
	_, priv, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		return nil, err
	}
	block, err := ssh.MarshalPrivateKey(priv, "seyyed-ssh-gw")
	if err != nil {
		return nil, err
	}
	pemBytes := pem.EncodeToMemory(block)
	if err := os.WriteFile(path, pemBytes, 0o600); err != nil {
		return nil, err
	}
	return ssh.NewSignerFromKey(priv)
}

func (g *Gateway) postJSON(endpoint string, payload any, out any) error {
	body, err := json.Marshal(payload)
	if err != nil {
		return err
	}
	req, err := http.NewRequest(http.MethodPost, g.cfg.APIUrl+endpoint, bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("X-SSH-Gateway-Secret", g.cfg.Secret)

	resp, err := g.httpClient.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 300 {
		raw, _ := io.ReadAll(io.LimitReader(resp.Body, 512))
		return fmt.Errorf("HTTP %d: %s", resp.StatusCode, strings.TrimSpace(string(raw)))
	}
	if out != nil {
		return json.NewDecoder(resp.Body).Decode(out)
	}
	return nil
}

func (g *Gateway) heartbeatLoop() {
	send := func() {
		_ = g.postJSON("/api/internal/ssh/heartbeat", heartbeatReq{
			ServerID:       g.cfg.ServerID,
			ActiveSessions: int(g.activeSessions.Load()),
		}, nil)
	}
	send()
	ticker := time.NewTicker(30 * time.Second)
	defer ticker.Stop()
	for range ticker.C {
		send()
	}
}

func (g *Gateway) makeSSHConfig() *ssh.ServerConfig {
	sc := &ssh.ServerConfig{
		ServerVersion: "SSH-2.0-OpenSSH_9.6p1",
		PasswordCallback: func(conn ssh.ConnMetadata, password []byte) (*ssh.Permissions, error) {
			clientIP, _, _ := net.SplitHostPort(conn.RemoteAddr().String())
			var res authResp
			err := g.postJSON("/api/internal/ssh/auth", authReq{
				Username: conn.User(),
				Password: string(password),
				ServerID: g.cfg.ServerID,
				ClientIP: clientIP,
			}, &res)
			if err != nil {
				log.Printf("[AUTH] backend error for user=%q ip=%s: %v", conn.User(), clientIP, err)
				return nil, errors.New("backend auth error")
			}
			if !res.OK || res.AccountID <= 0 {
				log.Printf("[AUTH] denied user=%q ip=%s reason=%s", conn.User(), clientIP, res.Reason)
				return nil, errors.New("access denied")
			}
			return &ssh.Permissions{
				Extensions: map[string]string{
					"account_id": fmt.Sprintf("%d", res.AccountID),
					"username":   conn.User(),
				},
			}, nil
		},
	}
	sc.AddHostKey(g.hostSigner)
	return sc
}

func (g *Gateway) serveDirectSSH() {
	ln, err := net.Listen("tcp", g.cfg.ListenSSH)
	if err != nil {
		log.Fatalf("[DIRECT] listen %s failed: %v", g.cfg.ListenSSH, err)
	}
	log.Printf("[DIRECT] Listening on %s", g.cfg.ListenSSH)
	for {
		conn, err := ln.Accept()
		if err != nil {
			continue
		}
		if tc, ok := conn.(*net.TCPConn); ok {
			_ = tc.SetKeepAlive(true)
			_ = tc.SetKeepAlivePeriod(25 * time.Second)
			_ = tc.SetNoDelay(true)
		}
		go g.handleSSHConn(conn, "direct")
	}
}

func (g *Gateway) serveWebSocketSSH() {
	upgrader := websocket.Upgrader{
		ReadBufferSize:  32 * 1024,
		WriteBufferSize: 32 * 1024,
		CheckOrigin:     func(r *http.Request) bool { return true },
	}

	mux := http.NewServeMux()
	mux.HandleFunc(g.cfg.WSPath, func(w http.ResponseWriter, r *http.Request) {
		ws, err := upgrader.Upgrade(w, r, nil)
		if err != nil {
			return
		}
		go g.handleSSHConn(wsconn.New(ws), "ws")
	})
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "text/plain; charset=utf-8")
		_, _ = w.Write([]byte("OK\n"))
	})

	srv := &http.Server{
		Addr:              g.cfg.ListenWS,
		Handler:           mux,
		ReadHeaderTimeout: 10 * time.Second,
	}

	if g.cfg.TLSCert != "" && g.cfg.TLSKey != "" {
		log.Printf("[WSS] Listening TLS WebSocket on %s%s", g.cfg.ListenWS, g.cfg.WSPath)
		if err := srv.ListenAndServeTLS(g.cfg.TLSCert, g.cfg.TLSKey); err != nil {
			log.Fatalf("[WSS] failed: %v", err)
		}
	} else {
		log.Printf("[WS] Listening WebSocket on %s%s", g.cfg.ListenWS, g.cfg.WSPath)
		if err := srv.ListenAndServe(); err != nil {
			log.Fatalf("[WS] failed: %v", err)
		}
	}
}

func randomHex8() string {
	var b [8]byte
	_, _ = rand.Read(b[:])
	return fmt.Sprintf("%016x", binary.BigEndian.Uint64(b[:]))
}

func (g *Gateway) handleSSHConn(rawConn net.Conn, mode string) {
	defer rawConn.Close()

	_ = rawConn.SetDeadline(time.Now().Add(20 * time.Second))
	sshConn, chans, reqs, err := ssh.NewServerConn(rawConn, g.makeSSHConfig())
	if err != nil {
		return
	}
	_ = rawConn.SetDeadline(time.Time{})
	defer sshConn.Close()

	var accountID int64
	if sshConn.Permissions != nil {
		_, _ = fmt.Sscanf(sshConn.Permissions.Extensions["account_id"], "%d", &accountID)
	}
	if accountID <= 0 {
		return
	}

	g.activeSessions.Add(1)
	defer g.activeSessions.Add(-1)

	var downBytes atomic.Int64
	var upBytes atomic.Int64
	lastTick := time.Now()
	var tickMu sync.Mutex
	doneCh := make(chan struct{})

	flushUsage := func() bool {
		d := downBytes.Swap(0)
		u := upBytes.Swap(0)
		tickMu.Lock()
		now := time.Now()
		sec := int64(now.Sub(lastTick).Seconds())
		if sec < 0 {
			sec = 0
		}
		lastTick = now
		tickMu.Unlock()

		if d == 0 && u == 0 && sec < 15 {
			return true
		}

		var resp usageResp
		err := g.postJSON("/api/internal/ssh/usage", usageReq{
			ServerID:    g.cfg.ServerID,
			AccountID:   accountID,
			DownBytes:   d,
			UpBytes:     u,
			DurationSec: sec,
			BatchID:     fmt.Sprintf("ssh-%d-%d-%s", g.cfg.ServerID, accountID, randomHex8()),
		}, &resp)
		if err != nil {
			// Restore counters so next tick retries cleanly
			downBytes.Add(d)
			upBytes.Add(u)
			return true
		}
		return resp.AllowContinue
	}

	// Periodic usage reporting & live quota cut-off enforcement
	go func() {
		ticker := time.NewTicker(15 * time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-doneCh:
				return
			case <-ticker.C:
				if !flushUsage() {
					log.Printf("[QUOTA] Disconnecting account_id=%d (%s): quota exhausted or blocked", accountID, mode)
					_ = sshConn.Close()
					return
				}
			}
		}
	}()

	// Discard global requests cleanly (reply to keepalive)
	go func() {
		for req := range reqs {
			if req.WantReply {
				_ = req.Reply(true, nil)
			}
		}
	}()

	for newChannel := range chans {
		// Security: ONLY allow TCP port-forwarding ("direct-tcpip"); forbid shell/exec/sftp!
		if newChannel.ChannelType() != "direct-tcpip" {
			_ = newChannel.Reject(ssh.Prohibited, "tunnel forwarding only")
			continue
		}

		var d directTCPIPData
		if err := ssh.Unmarshal(newChannel.ExtraData(), &d); err != nil {
			_ = newChannel.Reject(ssh.ConnectionFailed, "bad direct-tcpip payload")
			continue
		}

		go g.handleForwardChannel(newChannel, d, &downBytes, &upBytes)
	}

	close(doneCh)
	flushUsage()
}

func (g *Gateway) handleForwardChannel(newChannel ssh.NewChannel, d directTCPIPData, downBytes, upBytes *atomic.Int64) {
	target := net.JoinHostPort(d.DestAddr, fmt.Sprintf("%d", d.DestPort))
	remote, err := net.DialTimeout("tcp", target, 12*time.Second)
	if err != nil {
		_ = newChannel.Reject(ssh.ConnectionFailed, "dial failed")
		return
	}

	ch, reqs, err := newChannel.Accept()
	if err != nil {
		_ = remote.Close()
		return
	}
	go ssh.DiscardRequests(reqs)

	var wg sync.WaitGroup
	wg.Add(2)

	// Upload: Client -> Remote
	go func() {
		defer wg.Done()
		n, _ := io.Copy(remote, ch)
		if n > 0 {
			upBytes.Add(n)
		}
		if tc, ok := remote.(*net.TCPConn); ok {
			_ = tc.CloseWrite()
		}
	}()

	// Download: Remote -> Client
	go func() {
		defer wg.Done()
		n, _ := io.Copy(ch, remote)
		if n > 0 {
			downBytes.Add(n)
		}
		_ = ch.CloseWrite()
	}()

	wg.Wait()
	_ = ch.Close()
	_ = remote.Close()
}
