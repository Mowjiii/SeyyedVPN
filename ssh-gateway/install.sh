#!/usr/bin/env bash
set -euo pipefail

# SeyyedVPN SSH Accounting Gateway 1-Click Installer
# Usage:
#   curl -fsSL https://api.itcenter.blog/api/public/ssh-install.sh | sudo bash -s -- \
#     --api-url https://api.itcenter.blog --server-id 1 --secret YOUR_SECRET \
#     --ssh-port 2222 --ws-port 8443 --ws-path /ssh-ws

API_URL="https://api.itcenter.blog"
SERVER_ID=""
SECRET=""
SSH_PORT="2222"
WS_PORT="8443"
WS_PATH="/ssh-ws"
TLS_CERT=""
TLS_KEY=""
REPO_RAW="https://github.com/Mowjiii/SeyyedVPN/archive/refs/heads/main.tar.gz"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --api-url) API_URL="$2"; shift 2 ;;
    --server-id) SERVER_ID="$2"; shift 2 ;;
    --secret) SECRET="$2"; shift 2 ;;
    --ssh-port) SSH_PORT="$2"; shift 2 ;;
    --ws-port) WS_PORT="$2"; shift 2 ;;
    --ws-path) WS_PATH="$2"; shift 2 ;;
    --tls-cert) TLS_CERT="$2"; shift 2 ;;
    --tls-key) TLS_KEY="$2"; shift 2 ;;
    *) shift ;;
  esac
done

if [[ -z "$SERVER_ID" || -z "$SECRET" ]]; then
  echo "ERROR: --server-id and --secret are required"
  exit 1
fi

echo "==> Installing SeyyedVPN SSH Accounting Gateway (server_id=${SERVER_ID})..."

ARCH="$(uname -m)"
GO_ARCH="amd64"
[[ "$ARCH" == "aarch64" || "$ARCH" == "arm64" ]] && GO_ARCH="arm64"

if curl -fsSL "${API_URL}/api/public/seyyed-ssh-gw-linux-${GO_ARCH}" -o /usr/local/bin/seyyed-ssh-gw.tmp 2>/dev/null && [[ -s /usr/local/bin/seyyed-ssh-gw.tmp ]]; then
  mv -f /usr/local/bin/seyyed-ssh-gw.tmp /usr/local/bin/seyyed-ssh-gw
  chmod +x /usr/local/bin/seyyed-ssh-gw
  echo "==> Downloaded prebuilt binary from ${API_URL}."
else
  rm -f /usr/local/bin/seyyed-ssh-gw.tmp
  if ! command -v go >/dev/null 2>&1; then
    echo "==> Installing Go 1.23..."
    curl -fsSL "https://go.dev/dl/go1.23.6.linux-${GO_ARCH}.tar.gz" -o /tmp/go.tar.gz
    rm -rf /usr/local/go && tar -C /usr/local -xzf /tmp/go.tar.gz
    rm -f /tmp/go.tar.gz
    export PATH="/usr/local/go/bin:$PATH"
  fi

  WORKDIR="/tmp/seyyed-ssh-build"
  rm -rf "$WORKDIR" && mkdir -p "$WORKDIR"
  echo "==> Fetching ssh-gateway source..."
  curl -fsSL "$REPO_RAW" -o "$WORKDIR/repo.tar.gz"
  tar -xzf "$WORKDIR/repo.tar.gz" -C "$WORKDIR"
  SRC_DIR="$(find "$WORKDIR" -maxdepth 2 -type d -name "ssh-gateway" | head -n 1)"

  if [[ -z "$SRC_DIR" ]]; then
    echo "ERROR: ssh-gateway directory not found in archive"
    exit 1
  fi

  echo "==> Compiling static binary /usr/local/bin/seyyed-ssh-gw..."
  cd "$SRC_DIR"
  export PATH="/usr/local/go/bin:$PATH"
  go mod tidy
  CGO_ENABLED=0 go build -ldflags="-s -w" -o /usr/local/bin/seyyed-ssh-gw ./cmd/server
  chmod +x /usr/local/bin/seyyed-ssh-gw
  rm -rf "$WORKDIR"
fi

mkdir -p /var/lib/seyyed-ssh-gw
chmod 700 /var/lib/seyyed-ssh-gw

cat >/etc/systemd/system/seyyed-ssh-gw.service <<EOF
[Unit]
Description=SeyyedVPN SSH Accounting Gateway (Direct + WebSocket/TLS)
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
ExecStart=/usr/local/bin/seyyed-ssh-gw \\
  --api-url=${API_URL} \\
  --server-id=${SERVER_ID} \\
  --secret=${SECRET} \\
  --listen-ssh=:${SSH_PORT} \\
  --listen-ws=:${WS_PORT} \\
  --ws-path=${WS_PATH} \\
  --tls-cert=${TLS_CERT} \\
  --tls-key=${TLS_KEY}
Restart=always
RestartSec=3
LimitNOFILE=65536

[Install]
WantedBy=multi-user.target
EOF

systemctl daemon-reload
systemctl enable --now seyyed-ssh-gw
systemctl status seyyed-ssh-gw --no-pager || true
echo "==> DONE! SeyyedVPN SSH Gateway is running (Direct :${SSH_PORT} | WS :${WS_PORT}${WS_PATH})."
