import os
import re
import asyncio
import unicodedata
import time
import json
import hmac
import base64
import secrets
import hashlib
import sqlite3
import urllib.parse
from datetime import datetime, timezone
from pathlib import Path
from typing import Optional

import httpx
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from fastapi import FastAPI, HTTPException, Header, UploadFile, File, Form, Request
from fastapi.responses import HTMLResponse, FileResponse, RedirectResponse, StreamingResponse, JSONResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

BASE_DIR = Path(__file__).resolve().parent
DATA_DIR = BASE_DIR / "data"
DOWNLOADS_DIR = BASE_DIR / "downloads"
STATIC_DIR = BASE_DIR / "static"
DATA_DIR.mkdir(parents=True, exist_ok=True)
DOWNLOADS_DIR.mkdir(parents=True, exist_ok=True)
STATIC_DIR.mkdir(parents=True, exist_ok=True)

DB_PATH = DATA_DIR / "seyyedvpn.db"

# Environment Config
PG_BASE_URL = os.getenv("PG_BASE_URL", "https://panel.seyyedmt.pw").rstrip("/")
PG_ADMIN_USER = os.getenv("PG_ADMIN_USER", "")
PG_ADMIN_PASS = os.getenv("PG_ADMIN_PASS", "")
ADMIN_PANEL_USER = os.getenv("ADMIN_PANEL_USER", "seyyed")
ADMIN_PANEL_PASS = os.getenv("ADMIN_PANEL_PASS", "")
OTA_DEPLOY_TOKEN = os.getenv("OTA_DEPLOY_TOKEN", "")
JWT_SECRET = os.getenv("JWT_SECRET", secrets.token_hex(32))
# Shared transport pepper compiled into official Windows & Android clients for AES-256-GCM key derivation
CLIENT_TRANSPORT_PEPPER = os.getenv("CLIENT_TRANSPORT_PEPPER", "OPEN_SOURCE_DEV_PEPPER")
PUBLIC_BASE_URL = os.getenv("PUBLIC_BASE_URL", "https://api.itcenter.blog").rstrip("/")

app = FastAPI(title="SeyyedVPN Core API", docs_url=None, redoc_url=None, openapi_url=None)
app.mount("/downloads", StaticFiles(directory=str(DOWNLOADS_DIR)), name="downloads")
app.mount("/static", StaticFiles(directory=str(STATIC_DIR)), name="static")

# ==================== DATABASE ====================

def get_db():
    conn = sqlite3.connect(str(DB_PATH), timeout=15)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA journal_mode=WAL;")
    conn.execute("PRAGMA foreign_keys=ON;")
    return conn

def init_db():
    with get_db() as db:
        db.executescript("""
        CREATE TABLE IF NOT EXISTS accounts (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            app_username TEXT UNIQUE,
            password_hash TEXT NOT NULL DEFAULT '',
            pg_username TEXT UNIQUE NOT NULL,
            sub_url TEXT NOT NULL DEFAULT '',
            access_code TEXT UNIQUE NOT NULL,
            allow_direct_code INTEGER NOT NULL DEFAULT 0,
            max_devices INTEGER NOT NULL DEFAULT 3,
            is_blocked INTEGER NOT NULL DEFAULT 0,
            note TEXT NOT NULL DEFAULT '',
            created_at INTEGER NOT NULL,
            last_login_at INTEGER NOT NULL DEFAULT 0
        );

        CREATE TABLE IF NOT EXISTS devices (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            account_id INTEGER NOT NULL,
            device_id TEXT NOT NULL,
            device_name TEXT NOT NULL DEFAULT '',
            platform TEXT NOT NULL DEFAULT 'windows',
            session_token TEXT UNIQUE NOT NULL,
            last_seen_at INTEGER NOT NULL,
            UNIQUE(account_id, device_id),
            FOREIGN KEY(account_id) REFERENCES accounts(id) ON DELETE CASCADE
        );

        CREATE TABLE IF NOT EXISTS app_releases (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            platform TEXT NOT NULL,
            version_name TEXT NOT NULL,
            version_code INTEGER NOT NULL,
            download_url TEXT NOT NULL,
            changelog_fa TEXT NOT NULL DEFAULT '',
            changelog_en TEXT NOT NULL DEFAULT '',
            is_force INTEGER NOT NULL DEFAULT 0,
            is_active INTEGER NOT NULL DEFAULT 1,
            created_at INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS announcements (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            title_fa TEXT NOT NULL,
            title_en TEXT NOT NULL DEFAULT '',
            body_fa TEXT NOT NULL,
            body_en TEXT NOT NULL DEFAULT '',
            is_active INTEGER NOT NULL DEFAULT 1,
            created_at INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS server_catalog (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            server_key TEXT UNIQUE NOT NULL,
            protocol TEXT NOT NULL DEFAULT 'vless',
            host TEXT NOT NULL DEFAULT '',
            port INTEGER NOT NULL DEFAULT 443,
            raw_remark TEXT NOT NULL DEFAULT '',
            custom_name_fa TEXT NOT NULL DEFAULT '',
            custom_name_en TEXT NOT NULL DEFAULT '',
            country_code TEXT NOT NULL DEFAULT 'GL',
            sort_order INTEGER NOT NULL DEFAULT 100,
            is_enabled INTEGER NOT NULL DEFAULT 1,
            updated_at INTEGER NOT NULL DEFAULT 0
        );
        """)

init_db()

# ==================== CRYPTO & PASSWORDS ====================

def hash_password(password: str) -> str:
    salt = secrets.token_hex(16)
    dk = hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), salt.encode("utf-8"), 150_000)
    return f"{salt}${dk.hex()}"

def verify_password(password: str, stored: str) -> bool:
    if not stored or "$" not in stored:
        return False
    salt, hex_hash = stored.split("$", 1)
    dk = hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), salt.encode("utf-8"), 150_000)
    return hmac.compare_digest(dk.hex(), hex_hash)

def generate_access_code() -> str:
    alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    p1 = "".join(secrets.choice(alphabet) for _ in range(4))
    p2 = "".join(secrets.choice(alphabet) for _ in range(4))
    return f"SVPN-{p1}-{p2}"

def encrypt_for_client(plaintext_obj: dict, session_token: str, device_id: str) -> str:
    key_material = f"{CLIENT_TRANSPORT_PEPPER}:{session_token}:{device_id}".encode("utf-8")
    aes_key = hashlib.sha256(key_material).digest()  # 32 bytes = 256 bits
    nonce = os.urandom(12)
    raw_bytes = json.dumps(plaintext_obj, ensure_ascii=False).encode("utf-8")
    ct_and_tag = AESGCM(aes_key).encrypt(nonce, raw_bytes, None)
    return base64.b64encode(nonce + ct_and_tag).decode("ascii")

def make_admin_token() -> str:
    exp = int(time.time()) + 86400 * 7
    payload = f"admin:{exp}"
    sig = hmac.new(JWT_SECRET.encode(), payload.encode(), hashlib.sha256).hexdigest()
    return base64.urlsafe_b64encode(f"{payload}:{sig}".encode()).decode()

def verify_admin_header(authorization: Optional[str]):
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Unauthorized")
    tok = authorization[7:].strip()
    if OTA_DEPLOY_TOKEN and hmac.compare_digest(tok, OTA_DEPLOY_TOKEN):
        return
    try:
        raw = base64.urlsafe_b64decode(tok.encode()).decode()
        role, exp_s, sig = raw.split(":", 2)
        expected = hmac.new(JWT_SECRET.encode(), f"{role}:{exp_s}".encode(), hashlib.sha256).hexdigest()
        if role != "admin" or not hmac.compare_digest(sig, expected) or int(exp_s) < int(time.time()):
            raise ValueError()
    except Exception:
        raise HTTPException(status_code=401, detail="Invalid or expired admin token")

# ==================== PASARGUARD READ-ONLY CLIENT ====================

def make_ipv4_client(timeout: float = 10.0, follow_redirects: bool = False) -> httpx.AsyncClient:
    return httpx.AsyncClient(
        transport=httpx.AsyncHTTPTransport(local_address="0.0.0.0"),
        timeout=timeout,
        follow_redirects=follow_redirects,
    )

class PasarGuardClient:
    def __init__(self):
        self._token: str = ""
        self._token_exp: float = 0.0

    async def get_token(self) -> str:
        if self._token and time.time() < self._token_exp:
            return self._token
        async with make_ipv4_client(timeout=10.0) as client:
            resp = await client.post(
                f"{PG_BASE_URL}/api/admin/token",
                data={"username": PG_ADMIN_USER, "password": PG_ADMIN_PASS},
                headers={"Content-Type": "application/x-www-form-urlencoded"}
            )
            if resp.status_code != 200:
                raise HTTPException(status_code=502, detail="Failed to authenticate with PasarGuard panel")
            self._token = resp.json()["access_token"]
            self._token_exp = time.time() + 1800
            return self._token

    async def get_system_stats(self) -> dict:
        tok = await self.get_token()
        async with make_ipv4_client(timeout=8.0) as client:
            r = await client.get(f"{PG_BASE_URL}/api/system", headers={"Authorization": f"Bearer {tok}"})
            if r.status_code == 401:
                self._token = ""
                tok = await self.get_token()
                r = await client.get(f"{PG_BASE_URL}/api/system", headers={"Authorization": f"Bearer {tok}"})
            r.raise_for_status()
            return r.json()

    async def search_users(self, search: str = "", limit: int = 25) -> list:
        tok = await self.get_token()
        params = {"limit": limit}
        if search:
            params["search"] = search
        async with make_ipv4_client(timeout=10.0) as client:
            r = await client.get(f"{PG_BASE_URL}/api/users", params=params, headers={"Authorization": f"Bearer {tok}"})
            if r.status_code == 401:
                self._token = ""
                tok = await self.get_token()
                r = await client.get(f"{PG_BASE_URL}/api/users", params=params, headers={"Authorization": f"Bearer {tok}"})
            r.raise_for_status()
            return r.json().get("users", [])

    async def get_user(self, pg_username: str) -> Optional[dict]:
        tok = await self.get_token()
        encoded = urllib.parse.quote(pg_username, safe="")
        async with make_ipv4_client(timeout=8.0) as client:
            r = await client.get(f"{PG_BASE_URL}/api/user/{encoded}", headers={"Authorization": f"Bearer {tok}"})
            if r.status_code == 401:
                self._token = ""
                tok = await self.get_token()
                r = await client.get(f"{PG_BASE_URL}/api/user/{encoded}", headers={"Authorization": f"Bearer {tok}"})
            if r.status_code == 404:
                return None
            r.raise_for_status()
            return r.json()

    async def resolve_sub_url(self, raw_sub_url: str) -> tuple[str, str, list[str]]:
        """
        Validates a PasarGuard subscription URL, extracts pg_username from content-disposition,
        verifies the user exists in PasarGuard, and returns (pg_username, canonical_sub_url, raw_links).
        """
        url = raw_sub_url.strip()
        if not (url.startswith("https://") or url.startswith("http://")):
            raise HTTPException(status_code=400, detail="Ù„ÛŒÙ†Ú© Ø§Ø´ØªØ±Ø§Ú© Ù†Ø§Ù…Ø¹ØªØ¨Ø± Ø§Ø³Øª / Invalid subscription URL")

        parsed = urllib.parse.urlparse(url)
        if "/sub/" not in parsed.path:
            raise HTTPException(status_code=400, detail="Ø§ÛŒÙ† Ù„ÛŒÙ†Ú© Ù…ØªØ¹Ù„Ù‚ Ø¨Ù‡ Ù¾Ù†Ù„ Ø§Ø´ØªØ±Ø§Ú© Ù†ÛŒØ³Øª / Not a valid PasarGuard subscription URL")

        # Try fetching via canonical PG_BASE_URL + path first (fastest & avoids blocked mirror domains!)
        canonical_url = f"{PG_BASE_URL}{parsed.path}"
        async with make_ipv4_client(timeout=10.0, follow_redirects=True) as client:
            resp = await client.get(canonical_url, headers={"User-Agent": "v2rayN/6.60"})
            if resp.status_code != 200:
                resp = await client.get(url, headers={"User-Agent": "v2rayN/6.60"})
            if resp.status_code != 200:
                raise HTTPException(status_code=404, detail="Ù„ÛŒÙ†Ú© Ø§Ø´ØªØ±Ø§Ú© Ù…Ø¹ØªØ¨Ø± Ù†ÛŒØ³Øª ÛŒØ§ Ù…Ù†Ù‚Ø¶ÛŒ Ø´Ø¯Ù‡ Ø§Ø³Øª / Subscription link not found")

            cd = resp.headers.get("content-disposition", "")
            m = re.search(r'filename="?([^";]+)"?', cd)
            if not m:
                raise HTTPException(status_code=400, detail="Ø´Ù†Ø§Ø³Ù‡ Ú©Ø§Ø±Ø¨Ø±ÛŒ Ø¯Ø± Ù„ÛŒÙ†Ú© Ø§Ø´ØªØ±Ø§Ú© ÛŒØ§ÙØª Ù†Ø´Ø¯ / Could not verify PasarGuard owner")

            pg_username = m.group(1).strip()
            body = resp.text.strip()

        pg_user = await self.get_user(pg_username)
        if not pg_user:
            raise HTTPException(status_code=404, detail="Ú©Ø§Ø±Ø¨Ø± Ø¯Ø± Ù¾Ù†Ù„ Ù¾Ø§Ø³Ø§Ø±Ú¯Ø§Ø±Ø¯ ÛŒØ§ÙØª Ù†Ø´Ø¯ / User not found in PasarGuard")

        links = decode_sub_links(body)
        return pg_username, canonical_url, links

    async def fetch_links_for_pg_user(self, pg_user: dict, fallback_sub_url: str = "") -> list[str]:
        sub_path = pg_user.get("subscription_url") or fallback_sub_url
        if not sub_path:
            return []
        url = sub_path if sub_path.startswith("http") else f"{PG_BASE_URL}{sub_path}"
        # Prefer PG_BASE_URL path for direct server-to-server reliability
        p = urllib.parse.urlparse(url)
        direct_url = f"{PG_BASE_URL}{p.path}"
        async with make_ipv4_client(timeout=10.0, follow_redirects=True) as client:
            r = await client.get(direct_url, headers={"User-Agent": "v2rayN/6.60"})
            if r.status_code != 200 and url != direct_url:
                r = await client.get(url, headers={"User-Agent": "v2rayN/6.60"})
            if r.status_code != 200:
                return []
            return decode_sub_links(r.text.strip())

def decode_sub_links(body: str) -> list[str]:
    if not body:
        return []
    text = body
    if "://" not in text:
        try:
            s = text.replace("\r", "").replace("\n", "").replace(" ", "").replace("-", "+").replace("_", "/")
            pad = (4 - len(s) % 4) % 4
            if pad < 4:
                s += "=" * pad
            text = base64.b64decode(s).decode("utf-8", "ignore")
        except Exception:
            return []
    schemes = ("vless://", "vmess://", "trojan://", "ss://", "hy2://", "hysteria2://", "tuic://")
    return [line.strip() for line in text.splitlines() if line.strip().lower().startswith(schemes)]

pg = PasarGuardClient()

# ==================== SESSION & DEVICE HELPER ====================

def issue_device_session(db: sqlite3.Connection, account: sqlite3.Row, device_id: str, device_name: str, platform: str) -> str:
    if account["is_blocked"]:
        raise HTTPException(status_code=403, detail="Ø§ÛŒÙ† Ø­Ø³Ø§Ø¨ ØªÙˆØ³Ø· Ù¾Ø´ØªÛŒØ¨Ø§Ù†ÛŒ Ù…Ø³Ø¯ÙˆØ¯ Ø´Ø¯Ù‡ Ø§Ø³Øª / Account is suspended")

    dev_id = (device_id or "").strip() or secrets.token_hex(8)
    plat = (platform or "windows").lower().strip()
    now = int(time.time())

    existing = db.execute(
        "SELECT id FROM devices WHERE account_id = ? AND device_id = ?",
        (account["id"], dev_id)
    ).fetchone()

    if not existing:
        count = db.execute("SELECT COUNT(*) AS c FROM devices WHERE account_id = ?", (account["id"],)).fetchone()["c"]
        if count >= account["max_devices"]:
            raise HTTPException(
                status_code=403,
                detail=f"Ø³Ù‚Ù Ù…Ø¬Ø§Ø² Ø¯Ø³ØªÚ¯Ø§Ù‡â€ŒÙ‡Ø§ÛŒ Ù‡Ù…â€ŒØ²Ù…Ø§Ù† ({account['max_devices']} Ø¯Ø³ØªÚ¯Ø§Ù‡) Ù¾Ø± Ø´Ø¯Ù‡ Ø§Ø³Øª. Ø¬Ù‡Øª Ø±ÛŒØ³Øª Ø¨Ø§ Ù¾Ø´ØªÛŒØ¨Ø§Ù†ÛŒ ØªÙ…Ø§Ø³ Ø¨Ú¯ÛŒØ±ÛŒØ¯. / Device limit ({account['max_devices']}) reached."
            )

    token = secrets.token_urlsafe(36)
    if existing:
        db.execute(
            "UPDATE devices SET session_token = ?, device_name = ?, platform = ?, last_seen_at = ? WHERE id = ?",
            (token, device_name[:80], plat, now, existing["id"])
        )
    else:
        db.execute(
            "INSERT INTO devices (account_id, device_id, device_name, platform, session_token, last_seen_at) VALUES (?, ?, ?, ?, ?, ?)",
            (account["id"], dev_id, device_name[:80], plat, token, now)
        )

    db.execute("UPDATE accounts SET last_login_at = ? WHERE id = ?", (now, account["id"]))
    db.commit()
    return token

def safe_int(val) -> int:
    if val is None or val == "":
        return 0
    try:
        return int(float(val))
    except Exception:
        return 0

def parse_pg_expire_unix(val) -> int:
    if val is None or val == "":
        return 0
    if isinstance(val, (int, float)):
        return int(val)
    s = str(val).strip()
    if not s:
        return 0
    if s.isdigit():
        return int(s)
    try:
        dt = datetime.fromisoformat(s.replace("Z", "+00:00"))
        if dt.tzinfo is None:
            dt = dt.replace(tzinfo=timezone.utc)
        return int(dt.timestamp())
    except Exception:
        return 0

# ==================== SERVER CATALOG, NAMING & COUNTRY FLAGS ====================

SUPPORTED_COUNTRIES = [
    {"code": "DE", "fa": "Ø¢Ù„Ù…Ø§Ù†", "en": "Germany"},
    {"code": "TR", "fa": "ØªØ±Ú©ÛŒÙ‡", "en": "Turkey"},
    {"code": "FI", "fa": "ÙÙ†Ù„Ø§Ù†Ø¯", "en": "Finland"},
    {"code": "NL", "fa": "Ù‡Ù„Ù†Ø¯", "en": "Netherlands"},
    {"code": "US", "fa": "Ø¢Ù…Ø±ÛŒÚ©Ø§", "en": "United States"},
    {"code": "GB", "fa": "Ø§Ù†Ú¯Ù„ÛŒØ³", "en": "United Kingdom"},
    {"code": "FR", "fa": "ÙØ±Ø§Ù†Ø³Ù‡", "en": "France"},
    {"code": "ES", "fa": "Ø§Ø³Ù¾Ø§Ù†ÛŒØ§", "en": "Spain"},
    {"code": "IR", "fa": "Ø§ÛŒØ±Ø§Ù†", "en": "Iran"},
    {"code": "AE", "fa": "Ø§Ù…Ø§Ø±Ø§Øª", "en": "United Arab Emirates"},
    {"code": "SE", "fa": "Ø³ÙˆØ¦Ø¯", "en": "Sweden"},
    {"code": "CH", "fa": "Ø³ÙˆØ¦ÛŒØ³", "en": "Switzerland"},
    {"code": "AT", "fa": "Ø§ØªØ±ÛŒØ´", "en": "Austria"},
    {"code": "CA", "fa": "Ú©Ø§Ù†Ø§Ø¯Ø§", "en": "Canada"},
    {"code": "SG", "fa": "Ø³Ù†Ú¯Ø§Ù¾ÙˆØ±", "en": "Singapore"},
    {"code": "JP", "fa": "Ú˜Ø§Ù¾Ù†", "en": "Japan"},
    {"code": "KR", "fa": "Ú©Ø±Ù‡ Ø¬Ù†ÙˆØ¨ÛŒ", "en": "South Korea"},
    {"code": "HK", "fa": "Ù‡Ù†Ú¯â€ŒÚ©Ù†Ú¯", "en": "Hong Kong"},
    {"code": "AU", "fa": "Ø§Ø³ØªØ±Ø§Ù„ÛŒØ§", "en": "Australia"},
    {"code": "IT", "fa": "Ø§ÛŒØªØ§Ù„ÛŒØ§", "en": "Italy"},
    {"code": "PL", "fa": "Ù„Ù‡Ø³ØªØ§Ù†", "en": "Poland"},
    {"code": "RO", "fa": "Ø±ÙˆÙ…Ø§Ù†ÛŒ", "en": "Romania"},
    {"code": "BG", "fa": "Ø¨Ù„ØºØ§Ø±Ø³ØªØ§Ù†", "en": "Bulgaria"},
    {"code": "EE", "fa": "Ø§Ø³ØªÙˆÙ†ÛŒ", "en": "Estonia"},
    {"code": "LV", "fa": "Ù„ØªÙˆÙ†ÛŒ", "en": "Latvia"},
    {"code": "LT", "fa": "Ù„ÛŒØªÙˆØ§Ù†ÛŒ", "en": "Lithuania"},
    {"code": "NO", "fa": "Ù†Ø±ÙˆÚ˜", "en": "Norway"},
    {"code": "DK", "fa": "Ø¯Ø§Ù†Ù…Ø§Ø±Ú©", "en": "Denmark"},
    {"code": "IE", "fa": "Ø§ÛŒØ±Ù„Ù†Ø¯", "en": "Ireland"},
    {"code": "BE", "fa": "Ø¨Ù„Ú˜ÛŒÚ©", "en": "Belgium"},
    {"code": "CZ", "fa": "Ø¬Ù…Ù‡ÙˆØ±ÛŒ Ú†Ú©", "en": "Czechia"},
    {"code": "UA", "fa": "Ø§ÙˆÚ©Ø±Ø§ÛŒÙ†", "en": "Ukraine"},
    {"code": "HU", "fa": "Ù…Ø¬Ø§Ø±Ø³ØªØ§Ù†", "en": "Hungary"},
    {"code": "GR", "fa": "ÛŒÙˆÙ†Ø§Ù†", "en": "Greece"},
    {"code": "PT", "fa": "Ù¾Ø±ØªØºØ§Ù„", "en": "Portugal"},
    {"code": "RU", "fa": "Ø±ÙˆØ³ÛŒÙ‡", "en": "Russia"},
    {"code": "IN", "fa": "Ù‡Ù†Ø¯", "en": "India"},
    {"code": "BR", "fa": "Ø¨Ø±Ø²ÛŒÙ„", "en": "Brazil"},
    {"code": "KZ", "fa": "Ù‚Ø²Ø§Ù‚Ø³ØªØ§Ù†", "en": "Kazakhstan"},
    {"code": "AZ", "fa": "Ø¢Ø°Ø±Ø¨Ø§ÛŒØ¬Ø§Ù†", "en": "Azerbaijan"},
    {"code": "AM", "fa": "Ø§Ø±Ù…Ù†Ø³ØªØ§Ù†", "en": "Armenia"},
    {"code": "IQ", "fa": "Ø¹Ø±Ø§Ù‚", "en": "Iraq"},
    {"code": "QA", "fa": "Ù‚Ø·Ø±", "en": "Qatar"},
    {"code": "BH", "fa": "Ø¨Ø­Ø±ÛŒÙ†", "en": "Bahrain"},
    {"code": "KW", "fa": "Ú©ÙˆÛŒØª", "en": "Kuwait"},
    {"code": "OM", "fa": "Ø¹Ù…Ø§Ù†", "en": "Oman"},
    {"code": "SA", "fa": "Ø¹Ø±Ø¨Ø³ØªØ§Ù†", "en": "Saudi Arabia"},
    {"code": "CY", "fa": "Ù‚Ø¨Ø±Ø³", "en": "Cyprus"},
    {"code": "IL", "fa": "Ø§Ø³Ø±Ø§Ø¦ÛŒÙ„", "en": "Israel"},
    {"code": "ZA", "fa": "Ø¢ÙØ±ÛŒÙ‚Ø§ÛŒ Ø¬Ù†ÙˆØ¨ÛŒ", "en": "South Africa"},
    {"code": "GL", "fa": "Ø³Ø±ÙˆØ± Ø§Ø®ØªØµØ§ØµÛŒ", "en": "Global Server"},
]

_COUNTRY_BY_CODE = {c["code"]: c for c in SUPPORTED_COUNTRIES}

_DUMMY_KEYWORDS = (
    "notice", "balance", "expire", "traffic", "remaining", "data limit", "subscription",
    "Ø­Ø¬Ù…", "ØªØ±Ø§ÙÛŒÚ©", "Ø§Ù†Ù‚Ø¶Ø§", "Ù…Ø§Ù†Ø¯Ù‡", "Ø¨Ø§Ù‚ÛŒ Ù…Ø§Ù†Ø¯Ù‡", "Ø¨Ø§Ù‚ÛŒâ€ŒÙ…Ø§Ù†Ø¯Ù‡", "Ø¢Ù¾Ø¯ÛŒØª", "Ø§Ø·Ù„Ø§Ø¹ÛŒÙ‡", "Ù¾Ø´ØªÛŒØ¨Ø§Ù†ÛŒ", "ØªÙ„Ú¯Ø±Ø§Ù…", "Ú©Ø§Ù†Ø§Ù„"
)

_KEYWORD_COUNTRY_MAP = [
    ("germany", "DE"), ("frankfurt", "DE"), ("falkenstein", "DE"), ("nuremberg", "DE"), ("Ø¢Ù„Ù…Ø§Ù†", "DE"), ("Ø§Ù„Ù…Ø§Ù†", "DE"),
    ("netherlands", "NL"), ("holland", "NL"), ("amsterdam", "NL"), ("Ù‡Ù„Ù†Ø¯", "NL"),
    ("finland", "FI"), ("helsinki", "FI"), ("ÙÙ†Ù„Ø§Ù†Ø¯", "FI"),
    ("united states", "US"), ("usa", "US"), ("america", "US"), ("new york", "US"), ("los angeles", "US"), ("Ø¢Ù…Ø±ÛŒÚ©Ø§", "US"), ("Ø§Ù…Ø±ÛŒÚ©Ø§", "US"),
    ("united kingdom", "GB"), ("england", "GB"), ("britain", "GB"), ("london", "GB"), ("Ø§Ù†Ú¯Ù„ÛŒØ³", "GB"),
    ("france", "FR"), ("paris", "FR"), ("ÙØ±Ø§Ù†Ø³Ù‡", "FR"),
    ("turkey", "TR"), ("turkiye", "TR"), ("tirkiye", "TR"), ("istanbul", "TR"), ("ØªØ±Ú©ÛŒÙ‡", "TR"),
    ("spain", "ES"), ("spania", "ES"), ("madrid", "ES"), ("Ø§Ø³Ù¾Ø§Ù†ÛŒØ§", "ES"),
    ("sweden", "SE"), ("stockholm", "SE"), ("Ø³ÙˆØ¦Ø¯", "SE"),
    ("switzerland", "CH"), ("zurich", "CH"), ("Ø³ÙˆØ¦ÛŒØ³", "CH"),
    ("uae", "AE"), ("emirates", "AE"), ("dubai", "AE"), ("Ø§Ù…Ø§Ø±Ø§Øª", "AE"), ("Ø¯Ø¨ÛŒ", "AE"),
    ("singapore", "SG"), ("Ø³Ù†Ú¯Ø§Ù¾ÙˆØ±", "SG"),
    ("japan", "JP"), ("tokyo", "JP"), ("Ú˜Ø§Ù¾Ù†", "JP"),
    ("canada", "CA"), ("toronto", "CA"), ("Ú©Ø§Ù†Ø§Ø¯Ø§", "CA"),
    ("austria", "AT"), ("vienna", "AT"), ("Ø§ØªØ±ÛŒØ´", "AT"),
    ("poland", "PL"), ("warsaw", "PL"), ("Ù„Ù‡Ø³ØªØ§Ù†", "PL"),
    ("russia", "RU"), ("moscow", "RU"), ("Ø±ÙˆØ³ÛŒÙ‡", "RU"),
    ("italy", "IT"), ("milan", "IT"), ("Ø§ÛŒØªØ§Ù„ÛŒØ§", "IT"),
    ("hong kong", "HK"), ("hongkong", "HK"), ("Ù‡Ù†Ú¯ Ú©Ù†Ú¯", "HK"),
    ("korea", "KR"), ("seoul", "KR"), ("Ú©Ø±Ù‡", "KR"),
    ("australia", "AU"), ("sydney", "AU"), ("Ø§Ø³ØªØ±Ø§Ù„ÛŒØ§", "AU"),
    ("romania", "RO"), ("Ø¨Ù„ØºØ§Ø±Ø³ØªØ§Ù†", "BG"), ("bulgaria", "BG"),
    ("india", "IN"), ("Ù‡Ù†Ø¯", "IN"), ("estonia", "EE"), ("latvia", "LV"), ("lithuania", "LT"),
    ("norway", "NO"), ("denmark", "DK"), ("ireland", "IE"), ("belgium", "BE"), ("czech", "CZ"),
    ("ukraine", "UA"), ("hungary", "HU"), ("greece", "GR"), ("portugal", "PT"), ("brazil", "BR"),
    ("kazakhstan", "KZ"), ("azerbaijan", "AZ"), ("armenia", "AM"), ("iraq", "IQ"), ("qatar", "QA"),
    ("bahrain", "BH"), ("kuwait", "KW"), ("oman", "OM"), ("saudi", "SA"), ("cyprus", "CY"),
    ("iran", "IR"), ("tehran", "IR"), ("Ø§ÛŒØ±Ø§Ù†", "IR"),
]

_ISO_MAP = {
    "IR": "IR", "IRN": "IR", "TR": "TR", "TUR": "TR", "DE": "DE", "GER": "DE", "DEU": "DE",
    "NL": "NL", "NLD": "NL", "FI": "FI", "FIN": "FI", "US": "US", "USA": "US",
    "UK": "GB", "GB": "GB", "GBR": "GB", "ENG": "GB", "FR": "FR", "FRA": "FR",
    "ES": "ES", "ESP": "ES", "SE": "SE", "SWE": "SE", "CH": "CH", "CHE": "CH",
    "AE": "AE", "ARE": "AE", "SG": "SG", "SGP": "SG", "JP": "JP", "JPN": "JP",
    "CA": "CA", "CAN": "CA", "AT": "AT", "AUT": "AT", "PL": "PL", "POL": "PL",
    "RU": "RU", "RUS": "RU", "IT": "IT", "ITA": "IT", "RO": "RO", "BG": "BG",
    "EE": "EE", "LV": "LV", "LT": "LT", "NO": "NO", "NOR": "NO", "DK": "DK",
    "IE": "IE", "BE": "BE", "CZ": "CZ", "HK": "HK", "KR": "KR", "AU": "AU",
    "UA": "UA", "HU": "HU", "GR": "GR", "PT": "PT", "BR": "BR", "KZ": "KZ",
    "AZ": "AZ", "AM": "AM", "IN": "IN", "IQ": "IQ", "QA": "QA", "BH": "BH",
    "KW": "KW", "OM": "OM", "SA": "SA", "CY": "CY", "IL": "IL", "ZA": "ZA",
}

def is_dummy_info_link(raw_remark: str, host: str = "", port: int = 443) -> bool:
    h = (host or "").strip().lower()
    if h in ("127.0.0.1", "0.0.0.0", "localhost", "::1") or port <= 1:
        return True
    if not raw_remark:
        return False
    if any(sym in raw_remark for sym in ("ðŸ†˜", "â³", "âŒ›", "âœ…", "ðŸ“…", "ðŸ“¢")):
        return True
    norm = unicodedata.normalize("NFKD", raw_remark).lower()
    if any(kw in norm for kw in _DUMMY_KEYWORDS):
        return True
    if re.search(r"(?:^|[^a-z0-9])user(?:[^a-z0-9]|$)", norm):
        return True
    return False

def detect_country_code_from_link(raw_remark: str, host: str) -> str:
    flags = []
    cleaned_chars = []
    i = 0
    s = raw_remark or ""
    while i < len(s):
        cp = ord(s[i])
        if 0x1F1E6 <= cp <= 0x1F1FF and i + 1 < len(s) and 0x1F1E6 <= ord(s[i + 1]) <= 0x1F1FF:
            c1 = chr(ord("A") + (cp - 0x1F1E6))
            c2 = chr(ord("A") + (ord(s[i + 1]) - 0x1F1E6))
            iso = "GB" if f"{c1}{c2}" == "UK" else f"{c1}{c2}"
            if iso in _COUNTRY_BY_CODE:
                flags.append(iso)
            i += 2
            continue
        cleaned_chars.append(s[i])
        i += 1

    if flags:
        # If an Iran relay tunnel shows ðŸ‡®ðŸ‡· ðŸ‡©ðŸ‡ª or ðŸ‡®ðŸ‡· ðŸ‡«ðŸ‡®, pick the destination flag (last flag) by default
        if len(flags) >= 2 and flags[0] == "IR" and flags[-1] != "IR":
            return flags[-1]
        return flags[0]

    cleaned = "".join(cleaned_chars).strip(" -_|â€¢")
    norm = unicodedata.normalize("NFKD", cleaned).lower()

    for kw, code in _KEYWORD_COUNTRY_MAP:
        if kw in norm:
            return code

    norm_ascii = unicodedata.normalize("NFKD", cleaned)
    iso_tokens = [
        _ISO_MAP[m.group(1).upper()]
        for m in re.finditer(r"(?:^|[\s\[\(\|\-_])([A-Za-z]{2,3})(?:[\-\s_0-9\]\)\|]|$)", norm_ascii)
        if m.group(1).upper() in _ISO_MAP
    ]
    if iso_tokens:
        if len(iso_tokens) >= 2 and iso_tokens[0] == "IR" and iso_tokens[-1] != "IR":
            return iso_tokens[-1]
        return iso_tokens[0]

    h_low = (host or "").lower()
    for kw, code in _KEYWORD_COUNTRY_MAP:
        if kw in h_low:
            return code
    first_lbl = "".join(ch for ch in h_low.split(".")[0] if ch.isalpha()).upper()
    if first_lbl in _ISO_MAP:
        return _ISO_MAP[first_lbl]

    return "GL"

def iso_to_flag_emoji(code: str) -> str:
    c = (code or "").strip().upper()
    if len(c) != 2 or c == "GL" or not c.isalpha():
        return "ðŸŒ"
    return chr(0x1F1E6 + ord(c[0]) - ord("A")) + chr(0x1F1E6 + ord(c[1]) - ord("A"))

def _safe_b64_decode_str(b64_str: str) -> str:
    s = b64_str.strip().replace("-", "+").replace("_", "/")
    pad = (4 - len(s) % 4) % 4
    if pad < 4:
        s += "=" * pad
    return base64.b64decode(s).decode("utf-8", "ignore")

def parse_share_link_info(uri: str) -> Optional[dict]:
    line = (uri or "").strip()
    if "://" not in line:
        return None
    scheme, rest = line.split("://", 1)
    proto = scheme.lower().strip()
    if proto == "hy2":
        proto = "hysteria2"
    if proto == "ss":
        proto_norm = "shadowsocks"
    else:
        proto_norm = proto

    if proto == "vmess":
        try:
            raw_b64 = rest.split("#", 1)[0]
            obj = json.loads(_safe_b64_decode_str(raw_b64))
            host = str(obj.get("add") or "").strip().lower()
            port = safe_int(obj.get("port")) or 443
            remark = str(obj.get("ps") or "").strip()
            if not host:
                return None
            return {
                "protocol": "vmess",
                "host": host,
                "port": port,
                "raw_remark": remark,
                "is_dummy": is_dummy_info_link(remark, host, port),
            }
        except Exception:
            return None

    frag = ""
    main_part = rest
    if "#" in rest:
        main_part, frag_raw = rest.split("#", 1)
        frag = urllib.parse.unquote(frag_raw).strip()

    query_part = ""
    if "?" in main_part:
        main_part, query_part = main_part.split("?", 1)
    main_part = main_part.rstrip("/")

    if proto == "ss" and "@" not in main_part:
        try:
            decoded = _safe_b64_decode_str(main_part)
            if "@" in decoded:
                main_part = decoded
        except Exception:
            pass

    host_port = main_part.rsplit("@", 1)[-1]
    host = ""
    port = 443
    if host_port.startswith("[") and "]" in host_port:
        end_b = host_port.index("]")
        host = host_port[1:end_b].lower()
        after = host_port[end_b + 1:]
        if after.startswith(":"):
            port = safe_int(after[1:]) or 443
    elif ":" in host_port:
        h_part, p_part = host_port.rsplit(":", 1)
        host = h_part.strip().lower()
        port = safe_int(p_part) or 443
    else:
        host = host_port.strip().lower()

    if not host:
        return None

    return {
        "protocol": proto_norm,
        "host": host,
        "port": port,
        "raw_remark": frag,
        "is_dummy": is_dummy_info_link(frag, host, port),
    }

def rewrite_share_link_remark(uri: str, new_remark: str) -> str:
    line = (uri or "").strip()
    if not new_remark or "://" not in line:
        return line
    scheme, rest = line.split("://", 1)
    if scheme.lower() == "vmess":
        try:
            raw_b64 = rest.split("#", 1)[0]
            obj = json.loads(_safe_b64_decode_str(raw_b64))
            obj["ps"] = new_remark
            enc = base64.b64encode(json.dumps(obj, ensure_ascii=False).encode("utf-8")).decode("ascii")
            return f"vmess://{enc}"
        except Exception:
            return line
    base_part = rest.split("#", 1)[0]
    return f"{scheme}://{base_part}#{urllib.parse.quote(new_remark, safe='')}"

def get_servers_rev(db: Optional[sqlite3.Connection] = None) -> int:
    if db is not None:
        r = db.execute("SELECT COALESCE(MAX(updated_at), 0) AS rev FROM server_catalog").fetchone()
        return int(r["rev"] or 0)
    with get_db() as conn:
        r = conn.execute("SELECT COALESCE(MAX(updated_at), 0) AS rev FROM server_catalog").fetchone()
        return int(r["rev"] or 0)

def match_or_register_catalog_row(db: sqlite3.Connection, info: dict) -> sqlite3.Row:
    proto = info["protocol"].lower()
    host = info["host"].lower()
    port = int(info["port"])
    remark = (info["raw_remark"] or "").strip()

    rows = db.execute(
        "SELECT * FROM server_catalog WHERE LOWER(protocol) = ? AND LOWER(host) = ? AND port = ? ORDER BY sort_order ASC, id ASC",
        (proto, host, port),
    ).fetchall()

    if rows:
        for r in rows:
            if (r["raw_remark"] or "").strip() == remark:
                return r
        if len(rows) == 1:
            if remark and not rows[0]["raw_remark"]:
                db.execute("UPDATE server_catalog SET raw_remark = ? WHERE id = ?", (remark, rows[0]["id"]))
                db.commit()
            return rows[0]

    base_key = f"{proto}://{host}:{port}"
    key = base_key if not rows else f"{base_key}#{remark or (len(rows) + 1)}"
    existing_key = db.execute("SELECT * FROM server_catalog WHERE server_key = ?", (key,)).fetchone()
    if existing_key:
        return existing_key

    max_ord_row = db.execute("SELECT COALESCE(MAX(sort_order), 0) AS m FROM server_catalog").fetchone()
    next_ord = int(max_ord_row["m"] or 0) + 10
    auto_cc = detect_country_code_from_link(remark, host)
    now = int(time.time())

    db.execute(
        """INSERT INTO server_catalog
           (server_key, protocol, host, port, raw_remark, custom_name_fa, custom_name_en, country_code, sort_order, is_enabled, updated_at)
           VALUES (?, ?, ?, ?, ?, '', '', ?, ?, 1, ?)""",
        (key, proto, host, port, remark, auto_cc, next_ord, now),
    )
    db.commit()
    return db.execute("SELECT * FROM server_catalog WHERE server_key = ?", (key,)).fetchone()

async def discover_pasarguard_servers() -> int:
    """
    Pulls active subscription links from PasarGuard users and registers all unique
    connectable servers into server_catalog without overwriting existing custom names/flags.
    Returns count of newly discovered servers.
    """
    candidates: list[tuple[str, str]] = []
    with get_db() as db:
        acc_rows = db.execute(
            "SELECT pg_username, sub_url FROM accounts WHERE is_blocked = 0 ORDER BY last_login_at DESC, id DESC LIMIT 8"
        ).fetchall()
        for r in acc_rows:
            candidates.append((r["pg_username"], r["sub_url"] or ""))

    try:
        pg_users = await pg.search_users("", limit=10)
        seen_u = {u for u, _ in candidates}
        for u in pg_users:
            uname = str(u.get("username") or "").strip()
            if uname and uname not in seen_u and str(u.get("status") or "").lower() == "active":
                candidates.append((uname, str(u.get("subscription_url") or "")))
                seen_u.add(uname)
    except Exception:
        pass

    discovered_infos: list[dict] = []
    seen_ep: set[tuple[str, str, int, str]] = set()

    for pg_uname, sub_url in candidates[:5]:
        try:
            pg_user = await asyncio.wait_for(pg.get_user(pg_uname), timeout=7.0)
            if not pg_user:
                continue
            links = await asyncio.wait_for(pg.fetch_links_for_pg_user(pg_user, sub_url), timeout=8.0)
            for lnk in links:
                info = parse_share_link_info(lnk)
                if not info or info["is_dummy"]:
                    continue
                sig = (info["protocol"], info["host"], info["port"], info["raw_remark"])
                if sig not in seen_ep:
                    seen_ep.add(sig)
                    discovered_infos.append(info)
            if discovered_infos:
                break
        except Exception:
            continue

    added = 0
    with get_db() as db:
        before_count = db.execute("SELECT COUNT(*) AS c FROM server_catalog").fetchone()["c"]
        for info in discovered_infos:
            match_or_register_catalog_row(db, info)
        after_count = db.execute("SELECT COUNT(*) AS c FROM server_catalog").fetchone()["c"]
        added = max(0, int(after_count) - int(before_count))
    return added

async def build_sync_response(account: sqlite3.Row, session_token: str, device_id: str) -> dict:
    pg_user = await pg.get_user(account["pg_username"])
    if not pg_user:
        raise HTTPException(status_code=404, detail="Ø§Ø´ØªØ±Ø§Ú© Ù¾Ø§Ø³Ø§Ø±Ú¯Ø§Ø±Ø¯ ÛŒØ§ÙØª Ù†Ø´Ø¯ / PasarGuard user not found")

    raw_links = await pg.fetch_links_for_pg_user(pg_user, account["sub_url"])

    ordered_entries: list[tuple[int, int, int, str, dict]] = []
    passthrough_entries: list[tuple[int, str, dict]] = []

    with get_db() as db:
        for idx, lnk in enumerate(raw_links):
            info = parse_share_link_info(lnk)
            if info is None:
                passthrough_entries.append((idx, lnk, {}))
                continue
            if info["is_dummy"]:
                continue

            cat_row = match_or_register_catalog_row(db, info)
            if not cat_row["is_enabled"]:
                continue

            cc = (cat_row["country_code"] or "GL").strip().upper()
            if cc not in _COUNTRY_BY_CODE:
                cc = "GL"
            name_fa = (cat_row["custom_name_fa"] or "").strip()
            name_en = (cat_row["custom_name_en"] or "").strip()

            fallback_label = name_fa or name_en or _COUNTRY_BY_CODE[cc]["fa"]
            rewritten = rewrite_share_link_remark(lnk, f"{iso_to_flag_emoji(cc)} {fallback_label}")

            meta = {
                "host": info["host"],
                "port": info["port"],
                "protocol": info["protocol"],
                "country_code": cc,
                "name_fa": name_fa,
                "name_en": name_en,
            }
            ordered_entries.append((int(cat_row["sort_order"] or 100), int(cat_row["id"]), idx, rewritten, meta))

        ordered_entries.sort(key=lambda t: (t[0], t[1], t[2]))
        final_links = [t[3] for t in ordered_entries] + [p[1] for p in passthrough_entries]
        final_meta = [t[4] for t in ordered_entries] + [p[2] for p in passthrough_entries]
        servers_rev = get_servers_rev(db)

        ann_rows = db.execute(
            "SELECT id, title_fa, title_en, body_fa, body_en, created_at FROM announcements WHERE is_active = 1 ORDER BY id DESC LIMIT 5"
        ).fetchall()

    encrypted_blob = encrypt_for_client(
        {
            "links": final_links,
            "servers_meta": final_meta,
            "servers_rev": servers_rev,
            "ts": int(time.time()),
        },
        session_token,
        device_id,
    )

    return {
        "session_token": session_token,
        "account": {
            "app_username": account["app_username"] or account["pg_username"],
            "pg_username": account["pg_username"],
            "status": str(pg_user.get("status") or "active"),
            "used_bytes": safe_int(pg_user.get("used_traffic")),
            "total_bytes": safe_int(pg_user.get("data_limit")),
            "expire_unix": parse_pg_expire_unix(pg_user.get("expire")),
            "max_devices": safe_int(account["max_devices"]) or 3
        },
        "encrypted_payload": encrypted_blob,
        "servers_rev": servers_rev,
        "announcements": [dict(r) for r in ann_rows]
    }

# ==================== CLIENT AUTH & SYNC ENDPOINTS ====================

class LoginRequest(BaseModel):
    username: str
    password: str
    device_id: str
    device_name: str = ""
    platform: str = "windows"

@app.post("/api/v1/auth/login")
async def auth_login(req: LoginRequest):
    uname = req.username.strip().lower()
    with get_db() as db:
        acc = db.execute("SELECT * FROM accounts WHERE LOWER(app_username) = ?", (uname,)).fetchone()
        if not acc or not verify_password(req.password, acc["password_hash"]):
            raise HTTPException(status_code=401, detail="Ù†Ø§Ù… Ú©Ø§Ø±Ø¨Ø±ÛŒ ÛŒØ§ Ø±Ù…Ø² Ø¹Ø¨ÙˆØ± Ø§Ø´ØªØ¨Ø§Ù‡ Ø§Ø³Øª / Invalid username or password")
        token = issue_device_session(db, acc, req.device_id, req.device_name, req.platform)
    return await build_sync_response(acc, token, req.device_id)

class CheckUsernameRequest(BaseModel):
    username: str

@app.post("/api/v1/auth/check-username")
async def auth_check_username(req: CheckUsernameRequest):
    uname = req.username.strip().lower()
    if len(uname) < 3:
        raise HTTPException(status_code=400, detail="Ù†Ø§Ù… Ú©Ø§Ø±Ø¨Ø±ÛŒ Ø¨Ø§ÛŒØ¯ Ø­Ø¯Ø§Ù‚Ù„ Û³ Ú©Ø§Ø±Ø§Ú©ØªØ± Ø¨Ø§Ø´Ø¯ / Username must be at least 3 characters")
    with get_db() as db:
        dup = db.execute("SELECT id FROM accounts WHERE LOWER(app_username) = ?", (uname,)).fetchone()
        if dup:
            raise HTTPException(status_code=409, detail="Ø§ÛŒÙ† Ù†Ø§Ù… Ú©Ø§Ø±Ø¨Ø±ÛŒ Ù‚Ø¨Ù„Ø§Ù‹ Ø§Ù†ØªØ®Ø§Ø¨ Ø´Ø¯Ù‡ Ø§Ø³ØªØ› Ù†Ø§Ù… Ø¯ÛŒÚ¯Ø±ÛŒ ÙˆØ§Ø±Ø¯ Ú©Ù†ÛŒØ¯ / Username already taken")
    return {"ok": True, "available": True}

class SubInspectRequest(BaseModel):
    sub_url: str

@app.post("/api/v1/auth/sub/inspect")
async def auth_sub_inspect(req: SubInspectRequest):
    pg_username, canonical_url, _ = await pg.resolve_sub_url(req.sub_url)
    with get_db() as db:
        acc = db.execute("SELECT * FROM accounts WHERE pg_username = ?", (pg_username,)).fetchone()
        if not acc or not acc["password_hash"] or not acc["app_username"]:
            return {
                "action": "CREATE_CREDENTIALS",
                "pg_username": pg_username,
                "message_fa": "Ù„ÛŒÙ†Ú© Ø§Ø´ØªØ±Ø§Ú© ØªØ§ÛŒÛŒØ¯ Ø´Ø¯! Ø§Ú©Ù†ÙˆÙ† ÛŒÚ© Ù†Ø§Ù… Ú©Ø§Ø±Ø¨Ø±ÛŒ Ùˆ Ø±Ù…Ø² Ø¹Ø¨ÙˆØ± Ø¯Ù„Ø®ÙˆØ§Ù‡ Ø¨Ø³Ø§Ø²ÛŒØ¯ ØªØ§ Ù„ÛŒÙ†Ú© Ø´Ù…Ø§ Ù‚ÙÙ„ Ùˆ Ù…Ø­Ø§ÙØ¸Øª Ø´ÙˆØ¯.",
                "message_en": "Subscription verified! Please create a username and password to bind and protect your account."
            }
        masked = acc["app_username"][:2] + "***" if len(acc["app_username"]) > 2 else "***"
        return {
            "action": "REQUIRE_CREDENTIALS",
            "hint_username": masked,
            "message_fa": f"Ø§ÛŒÙ† Ù„ÛŒÙ†Ú© Ø§Ø´ØªØ±Ø§Ú© Ù‚Ø¨Ù„Ø§Ù‹ Ø¨Ù‡ Ù†Ø§Ù… Ú©Ø§Ø±Ø¨Ø±ÛŒ ({masked}) Ù…ØªØµÙ„ Ø´Ø¯Ù‡ Ø§Ø³Øª. Ù„Ø·ÙØ§Ù‹ Ù†Ø§Ù… Ú©Ø§Ø±Ø¨Ø±ÛŒ Ùˆ Ø±Ù…Ø² Ø¹Ø¨ÙˆØ± Ø®ÙˆØ¯ Ø±Ø§ ÙˆØ§Ø±Ø¯ Ú©Ù†ÛŒØ¯.",
            "message_en": f"This subscription is bound to ({masked}). Enter your username and password to sign in."
        }

class SubCompleteRequest(BaseModel):
    sub_url: str
    mode: str  # "register" or "unlock"
    username: str
    password: str
    device_id: str
    device_name: str = ""
    platform: str = "windows"

@app.post("/api/v1/auth/sub/complete")
async def auth_sub_complete(req: SubCompleteRequest):
    uname = req.username.strip().lower()
    if len(uname) < 3 or len(req.password) < 4:
        raise HTTPException(status_code=400, detail="Ù†Ø§Ù… Ú©Ø§Ø±Ø¨Ø±ÛŒ Ø­Ø¯Ø§Ù‚Ù„ Û³ Ú©Ø§Ø±Ø§Ú©ØªØ± Ùˆ Ø±Ù…Ø² Ø­Ø¯Ø§Ù‚Ù„ Û´ Ú©Ø§Ø±Ø§Ú©ØªØ± Ø¨Ø§Ø´Ø¯ / Username >= 3 & Password >= 4 chars")

    # Support dedicated SVPN-XXXX-XXXX panel links/codes seamlessly if pasted into Step 2
    raw_link = req.sub_url.strip()
    if re.search(r"SVPN-[A-Z0-9]{4}-[A-Z0-9]{4}", raw_link, re.IGNORECASE):
        return await auth_code(CodeAuthRequest(
            code_or_link=raw_link,
            username=req.username,
            password=req.password,
            device_id=req.device_id,
            device_name=req.device_name,
            platform=req.platform,
        ))

    pg_username, canonical_url, _ = await pg.resolve_sub_url(raw_link)
    now = int(time.time())

    with get_db() as db:
        acc = db.execute("SELECT * FROM accounts WHERE pg_username = ?", (pg_username,)).fetchone()

        if req.mode == "register":
            if acc and acc["password_hash"] and acc["app_username"]:
                if acc["app_username"].lower() == uname and verify_password(req.password, acc["password_hash"]):
                    db.execute("UPDATE accounts SET sub_url = ? WHERE id = ?", (canonical_url, acc["id"]))
                    db.commit()
                    token = issue_device_session(db, acc, req.device_id, req.device_name, req.platform)
                    return await build_sync_response(acc, token, req.device_id)
                raise HTTPException(status_code=409, detail="Ø§ÛŒÙ† Ù„ÛŒÙ†Ú© Ø§Ø´ØªØ±Ø§Ú© Ù‚Ø¨Ù„Ø§Ù‹ Ø«Ø¨Øª Ø´Ø¯Ù‡ Ø§Ø³ØªØ› Ù„Ø·ÙØ§Ù‹ Ø§Ø² Ø¨Ø®Ø´ Â«ÙˆØ±ÙˆØ¯Â» ÙˆØ§Ø±Ø¯ Ø´ÙˆÛŒØ¯ / Subscription already registered; please Sign In")
            dup = db.execute("SELECT id FROM accounts WHERE LOWER(app_username) = ? AND pg_username != ?", (uname, pg_username)).fetchone()
            if dup:
                raise HTTPException(status_code=409, detail="Ø§ÛŒÙ† Ù†Ø§Ù… Ú©Ø§Ø±Ø¨Ø±ÛŒ Ù‚Ø¨Ù„Ø§Ù‹ Ø§Ù†ØªØ®Ø§Ø¨ Ø´Ø¯Ù‡ Ø§Ø³Øª / Username already taken")

            pw_hash = hash_password(req.password)
            if acc:
                db.execute(
                    "UPDATE accounts SET app_username = ?, password_hash = ?, sub_url = ? WHERE id = ?",
                    (uname, pw_hash, canonical_url, acc["id"])
                )
            else:
                db.execute(
                    "INSERT INTO accounts (app_username, password_hash, pg_username, sub_url, access_code, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                    (uname, pw_hash, pg_username, canonical_url, generate_access_code(), now)
                )
            db.commit()
            acc = db.execute("SELECT * FROM accounts WHERE pg_username = ?", (pg_username,)).fetchone()
        else:
            if not acc or not acc["app_username"] or acc["app_username"].lower() != uname or not verify_password(req.password, acc["password_hash"]):
                raise HTTPException(status_code=401, detail="Ù†Ø§Ù… Ú©Ø§Ø±Ø¨Ø±ÛŒ ÛŒØ§ Ø±Ù…Ø² Ø¹Ø¨ÙˆØ± Ø§Ø´ØªØ¨Ø§Ù‡ Ø§Ø³Øª / Incorrect credentials for this subscription")
            db.execute("UPDATE accounts SET sub_url = ? WHERE id = ?", (canonical_url, acc["id"]))
            db.commit()

        token = issue_device_session(db, acc, req.device_id, req.device_name, req.platform)

    return await build_sync_response(acc, token, req.device_id)

class CodeAuthRequest(BaseModel):
    code_or_link: str
    username: Optional[str] = None
    password: Optional[str] = None
    device_id: str
    device_name: str = ""
    platform: str = "windows"

def extract_svpn_code(raw: str) -> str:
    s = raw.strip()
    m = re.search(r"(SVPN-[A-Z0-9]{4}-[A-Z0-9]{4})", s, re.IGNORECASE)
    if m:
        return m.group(1).upper()
    if "/" in s:
        return s.rstrip("/").split("/")[-1].upper()
    return s.upper()

@app.post("/api/v1/auth/code")
async def auth_code(req: CodeAuthRequest):
    code = extract_svpn_code(req.code_or_link)
    with get_db() as db:
        acc = db.execute("SELECT * FROM accounts WHERE access_code = ?", (code,)).fetchone()
        if not acc:
            raise HTTPException(status_code=404, detail="Ú©Ø¯ ÛŒØ§ Ù„ÛŒÙ†Ú© Ø§Ø®ØªØµØ§ØµÛŒ Ù…Ø¹ØªØ¨Ø± Ù†ÛŒØ³Øª / Invalid dedicated access code")

        has_creds = bool(acc["app_username"] and acc["password_hash"])

        if not has_creds and ((req.username and req.password) or not acc["allow_direct_code"]):
            # Bind chosen username & password on first code login / sign-up
            if not req.username or not req.password:
                return {
                    "action": "CREATE_CREDENTIALS",
                    "code": code,
                    "pg_username": acc["pg_username"],
                    "message_fa": "Ú©Ø¯ Ø§Ø®ØªØµØ§ØµÛŒ ØªØ§ÛŒÛŒØ¯ Ø´Ø¯! Ù„Ø·ÙØ§Ù‹ ÛŒÚ© Ù†Ø§Ù… Ú©Ø§Ø±Ø¨Ø±ÛŒ Ùˆ Ø±Ù…Ø² Ø¹Ø¨ÙˆØ± Ø¯Ø§Ø¦Ù…ÛŒ Ø¨Ø±Ø§ÛŒ Ø­Ø³Ø§Ø¨ Ø®ÙˆØ¯ Ø¨Ø³Ø§Ø²ÛŒØ¯.",
                    "message_en": "Access code verified! Create a username and password for future logins."
                }
            uname = req.username.strip().lower()
            if len(uname) < 3 or len(req.password) < 4:
                raise HTTPException(status_code=400, detail="Ù†Ø§Ù… Ú©Ø§Ø±Ø¨Ø±ÛŒ Ø­Ø¯Ø§Ù‚Ù„ Û³ Ùˆ Ø±Ù…Ø² Ø­Ø¯Ø§Ù‚Ù„ Û´ Ú©Ø§Ø±Ø§Ú©ØªØ± Ø¨Ø§Ø´Ø¯")
            dup = db.execute("SELECT id FROM accounts WHERE LOWER(app_username) = ? AND id != ?", (uname, acc["id"])).fetchone()
            if dup:
                raise HTTPException(status_code=409, detail="Ø§ÛŒÙ† Ù†Ø§Ù… Ú©Ø§Ø±Ø¨Ø±ÛŒ Ù‚Ø¨Ù„Ø§Ù‹ Ø«Ø¨Øª Ø´Ø¯Ù‡ Ø§Ø³Øª / Username already taken")
            db.execute(
                "UPDATE accounts SET app_username = ?, password_hash = ? WHERE id = ?",
                (uname, hash_password(req.password), acc["id"])
            )
            db.commit()
            acc = db.execute("SELECT * FROM accounts WHERE id = ?", (acc["id"],)).fetchone()

        token = issue_device_session(db, acc, req.device_id, req.device_name, req.platform)

    return await build_sync_response(acc, token, req.device_id)

@app.post("/api/v1/client/sync")
async def client_sync(
    authorization: Optional[str] = Header(default=None),
    x_device_id: Optional[str] = Header(default=None)
):
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Session expired")
    tok = authorization[7:].strip()
    dev_id = (x_device_id or "").strip()

    with get_db() as db:
        dev = db.execute("SELECT * FROM devices WHERE session_token = ?", (tok,)).fetchone()
        if not dev:
            raise HTTPException(status_code=401, detail="Ù†Ø´Ø³Øª Ø´Ù…Ø§ Ù…Ù†Ù‚Ø¶ÛŒ ÛŒØ§ ØªÙˆØ³Ø· Ø§Ø¯Ù…ÛŒÙ† Ø±ÛŒØ³Øª Ø´Ø¯Ù‡ Ø§Ø³Øª / Session revoked")
        if dev_id and dev["device_id"] != dev_id:
            raise HTTPException(status_code=401, detail="Device mismatch")
        acc = db.execute("SELECT * FROM accounts WHERE id = ?", (dev["account_id"],)).fetchone()
        if not acc or acc["is_blocked"]:
            raise HTTPException(status_code=403, detail="Account suspended")
        db.execute("UPDATE devices SET last_seen_at = ? WHERE id = ?", (int(time.time()), dev["id"]))
        db.commit()

    return await build_sync_response(acc, tok, dev["device_id"])

# Cache PasarGuard user status for 30s per pg_username so 5s heartbeats don't flood PasarGuard API
_pg_status_cache: dict[str, tuple[float, str]] = {}

@app.get("/api/v1/client/heartbeat")
async def client_heartbeat(
    authorization: Optional[str] = Header(default=None),
    x_device_id: Optional[str] = Header(default=None)
):
    if not authorization or not authorization.startswith("Bearer "):
        return JSONResponse(status_code=401, content={
            "ok": False, "kick": True,
            "reason_fa": "Ù†Ø´Ø³Øª Ú©Ø§Ø±Ø¨Ø±ÛŒ Ù…Ø¹ØªØ¨Ø± Ù†ÛŒØ³Øª.",
            "reason_en": "Invalid session."
        })
    tok = authorization[7:].strip()
    dev_id = (x_device_id or "").strip()

    with get_db() as db:
        dev = db.execute("SELECT * FROM devices WHERE session_token = ?", (tok,)).fetchone()
        if not dev or (dev_id and dev["device_id"] != dev_id):
            return JSONResponse(status_code=401, content={
                "ok": False, "kick": True,
                "reason_fa": "Ù†Ø´Ø³Øª Ø¯Ø³ØªÚ¯Ø§Ù‡ Ø´Ù…Ø§ ØªÙˆØ³Ø· Ù…Ø¯ÛŒØ±ÛŒØª Ø±ÛŒØ³Øª ÛŒØ§ Ø¨Ø³ØªÙ‡ Ø´Ø¯.",
                "reason_en": "Your device session was revoked by administrator."
            })
        acc = db.execute("SELECT * FROM accounts WHERE id = ?", (dev["account_id"],)).fetchone()
        if not acc or acc["is_blocked"]:
            return JSONResponse(status_code=403, content={
                "ok": False, "kick": True,
                "reason_fa": "Ø­Ø³Ø§Ø¨ Ú©Ø§Ø±Ø¨Ø±ÛŒ Ø´Ù…Ø§ ØªÙˆØ³Ø· Ù…Ø¯ÛŒØ±ÛŒØª Ù…Ø³Ø¯ÙˆØ¯ Ø´Ø¯ Ùˆ Ø§ØªØµØ§Ù„ Ù‚Ø·Ø¹ Ú¯Ø±Ø¯ÛŒØ¯.",
                "reason_en": "Your account was blocked by administrator."
            })
        db.execute("UPDATE devices SET last_seen_at = ? WHERE id = ?", (int(time.time()), dev["id"]))
        db.commit()

    # Check PasarGuard status every 35s
    pg_u = acc["pg_username"]
    now = time.time()
    cached = _pg_status_cache.get(pg_u)
    pg_status = "active"
    if cached and now - cached[0] < 35:
        pg_status = cached[1]
    else:
        try:
            u_info = await pg.get_user(pg_u)
            if u_info:
                pg_status = str(u_info.get("status") or "active").lower()
                _pg_status_cache[pg_u] = (now, pg_status)
        except Exception:
            pass

    if pg_status in ("disabled", "expired", "limited"):
        return JSONResponse(status_code=403, content={
            "ok": False, "kick": True,
            "reason_fa": f"Ø§Ø´ØªØ±Ø§Ú© Ø´Ù…Ø§ Ø¯Ø± Ù¾Ù†Ù„ ({pg_status}) Ø´Ø¯Ù‡ Ø§Ø³Øª.",
            "reason_en": f"Your subscription status is {pg_status}."
        })

    return {"ok": True, "kick": False, "servers_rev": get_servers_rev()}

# Pre-allocated 64KB random chunk for zero-CPU high-speed Download SpeedTest streaming
_SPEED_CHUNK = os.urandom(65536)

@app.get("/api/v1/speedtest/down")
async def speedtest_down(bytes_count: int = 6_000_000):
    target = max(262_144, min(bytes_count, 16_000_000))

    async def streamer():
        sent = 0
        while sent < target:
            rem = min(65536, target - sent)
            yield _SPEED_CHUNK if rem == 65536 else _SPEED_CHUNK[:rem]
            sent += rem

    return StreamingResponse(
        streamer(),
        media_type="application/octet-stream",
        headers={
            "Content-Length": str(target),
            "Cache-Control": "no-store, no-transform"
        }
    )

@app.post("/api/v1/speedtest/up")
async def speedtest_up(request: Request):
    received = 0
    async for chunk in request.stream():
        received += len(chunk)
        if received > 20_000_000:
            break
    return {"ok": True, "received": received}

class WarpRegisterRequest(BaseModel):
    public_key: str
    license_key: Optional[str] = None

@app.post("/api/v1/warp/register")
async def warp_register(req: WarpRegisterRequest):
    pub = (req.public_key or "").strip()
    if len(pub) < 40 or len(pub) > 48:
        raise HTTPException(status_code=400, detail="Invalid WireGuard X25519 public key")

    now_iso = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.000Z")
    cf_headers = {
        "User-Agent": "okhttp/3.12.1",
        "CF-Client-Version": "a-6.30-3596",
        "Content-Type": "application/json; charset=UTF-8",
        "Accept": "application/json"
    }
    reg_payload = {
        "key": pub,
        "install_id": "",
        "fcm_token": "",
        "tos": now_iso,
        "model": "PC",
        "serial_number": secrets.token_hex(8),
        "locale": "en_US",
        "type": "Android"
    }

    try:
        async with httpx.AsyncClient(timeout=12.0) as client:
            r = await client.post("https://api.cloudflareclient.com/v0a2158/reg", json=reg_payload, headers=cf_headers)
            if r.status_code not in (200, 201):
                raise HTTPException(status_code=502, detail=f"Cloudflare WARP registration returned HTTP {r.status_code}")
            data = r.json()
            reg_id = data.get("id", "")
            reg_tok = data.get("token", "")

            if reg_id and reg_tok:
                auth_hdr = dict(cf_headers)
                auth_hdr["Authorization"] = f"Bearer {reg_tok}"
                if req.license_key and req.license_key.strip():
                    await client.put(
                        f"https://api.cloudflareclient.com/v0a2158/reg/{reg_id}/account",
                        json={"license": req.license_key.strip()},
                        headers=auth_hdr
                    )
                rp = await client.patch(
                    f"https://api.cloudflareclient.com/v0a2158/reg/{reg_id}",
                    json={"warp_enabled": True},
                    headers=auth_hdr
                )
                if rp.status_code == 200:
                    data = rp.json()
    except HTTPException:
        raise
    except Exception as ex:
        raise HTTPException(status_code=502, detail=f"WARP registration error: {ex}")

    cfg = data.get("config") or {}
    iface_addrs = (cfg.get("interface") or {}).get("addresses") or {}
    v4 = iface_addrs.get("v4") or "172.16.0.2"
    v6 = iface_addrs.get("v6") or "2606:4700:110:8a35:df95:b33e:4018:7e16"
    peers = cfg.get("peers") or [{}]
    peer0 = peers[0] if peers else {}
    peer_pub = peer0.get("public_key") or "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo="

    client_id_b64 = cfg.get("client_id") or ""
    reserved = [0, 0, 0]
    if client_id_b64:
        try:
            padded = client_id_b64 + "=" * ((4 - len(client_id_b64) % 4) % 4)
            raw_cid = base64.b64decode(padded)
            if len(raw_cid) >= 3:
                reserved = [int(raw_cid[0]), int(raw_cid[1]), int(raw_cid[2])]
        except Exception:
            pass

    return {
        "ok": True,
        "warp_enabled": bool(data.get("warp_enabled", True)),
        "device_id": data.get("id", ""),
        "v4": v4,
        "v6": v6,
        "peer_public_key": peer_pub,
        "endpoint_host": "188.114.98.224",
        "endpoint_port": 500,
        "reserved": reserved
    }

@app.get("/api/v1/client/update-check")
async def client_update_check(platform: str = "windows", version_code: int = 100):
    plat = platform.lower().strip()
    with get_db() as db:
        rel = db.execute(
            "SELECT * FROM app_releases WHERE platform = ? AND is_active = 1 ORDER BY version_code DESC LIMIT 1",
            (plat,)
        ).fetchone()
        ann = db.execute(
            "SELECT id, title_fa, title_en, body_fa, body_en, created_at FROM announcements WHERE is_active = 1 ORDER BY id DESC LIMIT 3"
        ).fetchall()

    if not rel or rel["version_code"] <= version_code:
        return {"has_update": False, "announcements": [dict(a) for a in ann]}

    return {
        "has_update": True,
        "is_force": bool(rel["is_force"]),
        "version_name": rel["version_name"],
        "version_code": rel["version_code"],
        "download_url": rel["download_url"],
        "changelog_fa": rel["changelog_fa"],
        "changelog_en": rel["changelog_en"],
        "announcements": [dict(a) for a in ann]
    }

@app.get("/l/{code}")
async def dedicated_link_landing(code: str):
    clean = extract_svpn_code(code)
    deep = f"seyyedvpn://auth/{clean}"
    html = f"""<!doctype html><html lang="fa" dir="rtl"><head><meta charset="utf-8">
    <meta name="viewport" content="width=device-width,initial-scale=1">
    <title>SeyyedVPN - ÙˆØ±ÙˆØ¯ Ø§Ø®ØªØµØ§ØµÛŒ</title>
    <style>
      body {{ background:#000; color:#fff; font-family:Tahoma,sans-serif; display:flex; align-items:center; justify-content:center; min-height:100vh; margin:0; }}
      .card {{ background:#14213d; border:1px solid #fca311; border-radius:18px; padding:28px; max-width:380px; text-align:center; }}
      .code {{ background:#000; color:#fca311; font-family:monospace; font-size:20px; padding:12px; border-radius:10px; margin:16px 0; letter-spacing:2px; }}
      a.btn {{ display:inline-block; background:#fca311; color:#000; font-weight:bold; text-decoration:none; padding:12px 24px; border-radius:10px; margin-top:8px; }}
    </style></head><body><div class="card">
      <h2 style="color:#fca311;margin-top:0">ÙˆØ±ÙˆØ¯ Ø§Ø®ØªØµØ§ØµÛŒ SeyyedVPN</h2>
      <p style="color:#e5e5e5;font-size:14px">Ú©Ø¯ Ø§Ø®ØªØµØ§ØµÛŒ Ø²ÛŒØ± Ø±Ø§ Ú©Ù¾ÛŒ Ú©Ø±Ø¯Ù‡ Ùˆ Ø¯Ø± Ø§Ù¾Ù„ÛŒÚ©ÛŒØ´Ù† ÙˆÛŒÙ†Ø¯ÙˆØ² ÛŒØ§ Ø§Ù†Ø¯Ø±ÙˆÛŒØ¯ SeyyedVPN Ø¯Ø± Ø¨Ø®Ø´ Â«Ú©Ø¯ Ø§Ø®ØªØµØ§ØµÛŒÂ» ÙˆØ§Ø±Ø¯ Ú©Ù†ÛŒØ¯:</p>
      <div class="code">{clean}</div>
      <a class="btn" href="{deep}">Ø¨Ø§Ø² Ú©Ø±Ø¯Ù† Ù…Ø³ØªÙ‚ÛŒÙ… Ø¯Ø± Ø§Ù¾Ù„ÛŒÚ©ÛŒØ´Ù†</a>
    </div></body></html>"""
    return HTMLResponse(html)

# ==================== ADMIN WEB PANEL API ====================

class AdminLoginReq(BaseModel):
    username: str
    password: str

@app.post("/api/admin/login")
async def admin_login(req: AdminLoginReq):
    if req.username.strip() == ADMIN_PANEL_USER and hmac.compare_digest(req.password, ADMIN_PANEL_PASS):
        return {"token": make_admin_token()}
    raise HTTPException(status_code=401, detail="Ù†Ø§Ù… Ú©Ø§Ø±Ø¨Ø±ÛŒ ÛŒØ§ Ø±Ù…Ø² Ø§Ø¯Ù…ÛŒÙ† Ø§Ø´ØªØ¨Ø§Ù‡ Ø§Ø³Øª")

@app.get("/api/admin/overview")
async def admin_overview(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    pg_stats = {}
    try:
        pg_stats = await pg.get_system_stats()
    except Exception as e:
        pg_stats = {"error": str(e)}

    with get_db() as db:
        acc_count = db.execute("SELECT COUNT(*) AS c FROM accounts").fetchone()["c"]
        dev_count = db.execute("SELECT COUNT(*) AS c FROM devices").fetchone()["c"]
        win_count = db.execute("SELECT COUNT(*) AS c FROM devices WHERE platform = 'windows'").fetchone()["c"]
        and_count = db.execute("SELECT COUNT(*) AS c FROM devices WHERE platform = 'android'").fetchone()["c"]
        accounts = db.execute("""
            SELECT a.*, (SELECT COUNT(*) FROM devices d WHERE d.account_id = a.id) AS active_devices
            FROM accounts a ORDER BY a.id DESC LIMIT 200
        """).fetchall()
        releases = db.execute("SELECT * FROM app_releases ORDER BY id DESC").fetchall()
        anns = db.execute("SELECT * FROM announcements ORDER BY id DESC").fetchall()
        srv_count = db.execute("SELECT COUNT(*) AS c FROM server_catalog").fetchone()["c"]

    return {
        "pasarguard": pg_stats,
        "stats": {
            "accounts": acc_count,
            "devices": dev_count,
            "windows_devices": win_count,
            "android_devices": and_count,
            "servers": srv_count
        },
        "accounts": [
            {
                **{k: v for k, v in dict(a).items() if k != "password_hash"},
                "has_password": bool(a["password_hash"]),
                "dedicated_link": f"{PUBLIC_BASE_URL}/l/{a['access_code']}"
            }
            for a in accounts
        ],
        "releases": [dict(r) for r in releases],
        "announcements": [dict(an) for an in anns]
    }

@app.get("/api/admin/servers")
async def admin_list_servers(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        cnt = db.execute("SELECT COUNT(*) AS c FROM server_catalog").fetchone()["c"]
    if cnt == 0:
        try:
            await discover_pasarguard_servers()
        except Exception:
            pass
    with get_db() as db:
        rows = db.execute("SELECT * FROM server_catalog ORDER BY sort_order ASC, id ASC").fetchall()
    return {
        "countries": SUPPORTED_COUNTRIES,
        "servers": [dict(r) for r in rows],
        "servers_rev": get_servers_rev(),
    }

@app.post("/api/admin/servers/sync")
async def admin_sync_servers(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    added = await discover_pasarguard_servers()
    with get_db() as db:
        rows = db.execute("SELECT * FROM server_catalog ORDER BY sort_order ASC, id ASC").fetchall()
    return {
        "ok": True,
        "added": added,
        "countries": SUPPORTED_COUNTRIES,
        "servers": [dict(r) for r in rows],
        "servers_rev": get_servers_rev(),
    }

class ServerCatalogUpdateItem(BaseModel):
    id: int
    custom_name_fa: str = ""
    custom_name_en: str = ""
    country_code: str = "GL"
    sort_order: int = 100
    is_enabled: bool = True

class ServerCatalogBulkSaveReq(BaseModel):
    servers: list[ServerCatalogUpdateItem]

@app.post("/api/admin/servers/save")
async def admin_save_servers(req: ServerCatalogBulkSaveReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    now = int(time.time())
    with get_db() as db:
        prev_rev = get_servers_rev(db)
        new_rev = max(now, prev_rev + 1)
        for item in req.servers:
            cc = (item.country_code or "GL").strip().upper()
            if cc not in _COUNTRY_BY_CODE:
                cc = "GL"
            db.execute(
                """UPDATE server_catalog
                   SET custom_name_fa = ?, custom_name_en = ?, country_code = ?,
                       sort_order = ?, is_enabled = ?, updated_at = ?
                   WHERE id = ?""",
                (
                    item.custom_name_fa.strip(),
                    item.custom_name_en.strip(),
                    cc,
                    int(item.sort_order),
                    1 if item.is_enabled else 0,
                    new_rev,
                    item.id,
                ),
            )
        db.commit()
        rows = db.execute("SELECT * FROM server_catalog ORDER BY sort_order ASC, id ASC").fetchall()
    return {"ok": True, "servers_rev": new_rev, "servers": [dict(r) for r in rows]}

@app.delete("/api/admin/servers/{srv_id}")
async def admin_delete_server(srv_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    now = int(time.time())
    with get_db() as db:
        prev_rev = get_servers_rev(db)
        new_rev = max(now, prev_rev + 1)
        db.execute("DELETE FROM server_catalog WHERE id = ?", (srv_id,))
        db.execute("UPDATE server_catalog SET updated_at = ? WHERE id = (SELECT id FROM server_catalog LIMIT 1)", (new_rev,))
        db.commit()
    return {"ok": True, "servers_rev": new_rev}

@app.get("/api/admin/pasarguard/search")
async def admin_pg_search(q: str = "", authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    users = await pg.search_users(q, limit=25)
    return [
        {
            "id": u.get("id"),
            "username": u.get("username"),
            "status": u.get("status"),
            "used_traffic": safe_int(u.get("used_traffic")),
            "data_limit": safe_int(u.get("data_limit")),
            "expire": parse_pg_expire_unix(u.get("expire"))
        }
        for u in users
    ]

class AdminCreateAccountReq(BaseModel):
    pg_username: str
    app_username: str = ""
    password: str = ""
    allow_direct_code: bool = True
    max_devices: int = 3
    note: str = ""

@app.post("/api/admin/accounts/create")
async def admin_create_account(req: AdminCreateAccountReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    pg_user = await pg.get_user(req.pg_username.strip())
    if not pg_user:
        raise HTTPException(status_code=404, detail="Ú©Ø§Ø±Ø¨Ø± Ø¯Ø± Ù¾Ù†Ù„ Ù¾Ø§Ø³Ø§Ø±Ú¯Ø§Ø±Ø¯ ÛŒØ§ÙØª Ù†Ø´Ø¯")

    sub_url = pg_user.get("subscription_url") or ""
    if sub_url and not sub_url.startswith("http"):
        sub_url = f"{PG_BASE_URL}{sub_url}"

    app_u = req.app_username.strip().lower() or None
    pw_h = hash_password(req.password) if req.password.strip() else ""
    code = generate_access_code()
    now = int(time.time())

    with get_db() as db:
        existing = db.execute("SELECT * FROM accounts WHERE pg_username = ?", (pg_user["username"],)).fetchone()
        if existing:
            db.execute(
                """UPDATE accounts SET
                   app_username = COALESCE(?, app_username),
                   password_hash = CASE WHEN ? != '' THEN ? ELSE password_hash END,
                   allow_direct_code = ?,
                   max_devices = ?,
                   note = ?,
                   sub_url = ?
                   WHERE id = ?""",
                (app_u, pw_h, pw_h, 1 if req.allow_direct_code else 0, req.max_devices, req.note, sub_url, existing["id"])
            )
            db.commit()
            code = existing["access_code"]
        else:
            db.execute(
                """INSERT INTO accounts
                   (app_username, password_hash, pg_username, sub_url, access_code, allow_direct_code, max_devices, note, created_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                (app_u, pw_h, pg_user["username"], sub_url, code, 1 if req.allow_direct_code else 0, req.max_devices, req.note, now)
            )
            db.commit()

    return {
        "ok": True,
        "access_code": code,
        "dedicated_link": f"{PUBLIC_BASE_URL}/l/{code}"
    }

@app.post("/api/admin/accounts/{acc_id}/reset-devices")
async def admin_reset_devices(acc_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        db.execute("DELETE FROM devices WHERE account_id = ?", (acc_id,))
        db.commit()
    return {"ok": True}

@app.post("/api/admin/accounts/{acc_id}/toggle-block")
async def admin_toggle_block(acc_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        row = db.execute("SELECT is_blocked, pg_username FROM accounts WHERE id = ?", (acc_id,)).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="Not found")
        new_val = 0 if row["is_blocked"] else 1
        db.execute("UPDATE accounts SET is_blocked = ? WHERE id = ?", (new_val, acc_id))
        if new_val == 1:
            db.execute("DELETE FROM devices WHERE account_id = ?", (acc_id,))
        db.commit()
        _pg_status_cache.pop(row["pg_username"], None)
    return {"ok": True, "is_blocked": bool(new_val)}

@app.delete("/api/admin/accounts/{acc_id}")
async def admin_delete_account(acc_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        db.execute("DELETE FROM devices WHERE account_id = ?", (acc_id,))
        db.execute("DELETE FROM accounts WHERE id = ?", (acc_id,))
        db.commit()
    return {"ok": True}

@app.post("/api/admin/releases")
async def admin_publish_release(
    platform: str = Form(...),
    version_name: str = Form(...),
    version_code: int = Form(...),
    changelog_fa: str = Form(""),
    changelog_en: str = Form(""),
    is_force: bool = Form(False),
    external_url: str = Form(""),
    fetch_from_url: str = Form(""),
    binary_file: Optional[UploadFile] = File(default=None),
    authorization: Optional[str] = Header(default=None)
):
    verify_admin_header(authorization)
    plat = platform.lower().strip()
    dl_url = external_url.strip()

    if binary_file and binary_file.filename:
        ext = ".apk" if plat == "android" else ".exe"
        orig_lower = (binary_file.filename or "").lower()
        if plat == "windows" and ("setup" in orig_lower or "install" in orig_lower):
            safe_name = f"SeyyedVPN-Setup-v{version_name.strip()}-code{version_code}{ext}"
        else:
            safe_name = f"SeyyedVPN-{plat}-v{version_name.strip()}-code{version_code}{ext}"
        dest = DOWNLOADS_DIR / safe_name
        with open(dest, "wb") as f:
            while chunk := await binary_file.read(1024 * 256):
                f.write(chunk)
        dl_url = f"{PUBLIC_BASE_URL}/downloads/{safe_name}"
    elif fetch_from_url.strip():
        src_url = fetch_from_url.strip()
        ext = ".apk" if plat == "android" else ".exe"
        if plat == "windows" and ("setup" in src_url.lower() or "install" in src_url.lower()):
            safe_name = f"SeyyedVPN-Setup-v{version_name.strip()}-code{version_code}{ext}"
        else:
            safe_name = f"SeyyedVPN-{plat}-v{version_name.strip()}-code{version_code}{ext}"
        dest = DOWNLOADS_DIR / safe_name
        proc = await asyncio.create_subprocess_exec(
            "curl", "-4", "-fsSL", "--max-time", "120", "-o", str(dest), src_url,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.PIPE,
        )
        _, err_out = await proc.communicate()
        if proc.returncode != 0 or not dest.exists() or dest.stat().st_size < 1024:
            raise HTTPException(
                status_code=502,
                detail=f"Failed fetching release asset: {err_out.decode(errors='ignore').strip()}",
            )
        dl_url = f"{PUBLIC_BASE_URL}/downloads/{safe_name}"

    if not dl_url:
        raise HTTPException(status_code=400, detail="ÙØ§ÛŒÙ„ Ø¢Ù¾Ø¯ÛŒØª ÛŒØ§ Ù„ÛŒÙ†Ú© Ø¯Ø§Ù†Ù„ÙˆØ¯ Ø§Ù„Ø²Ø§Ù…ÛŒ Ø§Ø³Øª")

    with get_db() as db:
        db.execute("DELETE FROM app_releases WHERE platform = ? AND version_code = ?", (plat, version_code))
        db.execute(
            """INSERT INTO app_releases
               (platform, version_name, version_code, download_url, changelog_fa, changelog_en, is_force, is_active, created_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?)""",
            (plat, version_name.strip(), version_code, dl_url, changelog_fa, changelog_en, 1 if is_force else 0, int(time.time()))
        )
        db.commit()
    return {"ok": True, "download_url": dl_url}

@app.delete("/api/admin/releases/{rel_id}")
async def admin_delete_release(rel_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        db.execute("DELETE FROM app_releases WHERE id = ?", (rel_id,))
        db.commit()
    return {"ok": True}

class AnnouncementReq(BaseModel):
    title_fa: str
    title_en: str = ""
    body_fa: str
    body_en: str = ""

@app.post("/api/admin/announcements")
async def admin_add_announcement(req: AnnouncementReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        db.execute(
            "INSERT INTO announcements (title_fa, title_en, body_fa, body_en, is_active, created_at) VALUES (?, ?, ?, ?, 1, ?)",
            (req.title_fa, req.title_en, req.body_fa, req.body_en, int(time.time()))
        )
        db.commit()
    return {"ok": True}

@app.delete("/api/admin/announcements/{ann_id}")
async def admin_del_announcement(ann_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        db.execute("DELETE FROM announcements WHERE id = ?", (ann_id,))
        db.commit()
    return {"ok": True}

@app.get("/admin", response_class=HTMLResponse)
async def admin_page():
    html_file = BASE_DIR / "admin.html"
    return HTMLResponse(html_file.read_text(encoding="utf-8"))

@app.get("/")
async def root_redirect():
    return RedirectResponse("/admin")
