import os
import re
import asyncio
import bisect
import ipaddress
import unicodedata
import time
import json
import hmac
import base64
import secrets
import hashlib
import sqlite3
import socket
import threading
import urllib.parse
import urllib.request
import struct
import tempfile
import zlib
from datetime import datetime, timezone
from pathlib import Path
from typing import Optional

import httpx
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from fastapi import FastAPI, HTTPException, Header, UploadFile, File, Form, Request
from fastapi.responses import HTMLResponse, FileResponse, RedirectResponse, StreamingResponse, JSONResponse, Response, PlainTextResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

import receipt_guard
from telegram_bot import SeyyedAdminTelegramBot

BASE_DIR = Path(__file__).resolve().parent
DATA_DIR = BASE_DIR / "data"
DOWNLOADS_DIR = BASE_DIR / "downloads"
STATIC_DIR = BASE_DIR / "static"
DATA_DIR.mkdir(parents=True, exist_ok=True)
DOWNLOADS_DIR.mkdir(parents=True, exist_ok=True)
STATIC_DIR.mkdir(parents=True, exist_ok=True)

DB_PATH = DATA_DIR / "seyyedvpn.db"
ISP_LOGO_DEFAULTS = STATIC_DIR / "internet_providers"
ISP_LOGO_OVERRIDES = DATA_DIR / "internet_provider_logos"
ISP_LOGO_MAX_BYTES = 384 * 1024
ISP_LOGO_MAX_EDGE = 256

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
    conn.execute("PRAGMA synchronous=NORMAL;")
    conn.execute("PRAGMA foreign_keys=ON;")
    conn.execute("PRAGMA busy_timeout=5000;")
    conn.execute("PRAGMA temp_store=MEMORY;")
    conn.execute("PRAGMA cache_size=-32000;")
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

        CREATE TABLE IF NOT EXISTS global_extra_links (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            raw_uri TEXT NOT NULL,
            custom_name_fa TEXT DEFAULT '',
            custom_name_en TEXT DEFAULT '',
            country_code TEXT DEFAULT 'GL',
            is_enabled INTEGER DEFAULT 1,
            sort_order INTEGER DEFAULT 50,
            created_at INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS ssh_servers (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            name_fa TEXT NOT NULL DEFAULT '',
            name_en TEXT NOT NULL DEFAULT '',
            country_code TEXT NOT NULL DEFAULT 'GL',
            host TEXT NOT NULL,
            port INTEGER NOT NULL DEFAULT 2222,
            transport TEXT NOT NULL DEFAULT 'direct',
            ws_path TEXT NOT NULL DEFAULT '/ssh-ws',
            ws_host TEXT NOT NULL DEFAULT '',
            tls_insecure INTEGER NOT NULL DEFAULT 0,
            auth_mode TEXT NOT NULL DEFAULT 'gateway',
            static_user TEXT NOT NULL DEFAULT '',
            static_pass TEXT NOT NULL DEFAULT '',
            gateway_secret TEXT NOT NULL DEFAULT '',
            deduct_pasarguard INTEGER NOT NULL DEFAULT 1,
            is_enabled INTEGER NOT NULL DEFAULT 1,
            sort_order INTEGER NOT NULL DEFAULT 40,
            total_down_bytes INTEGER NOT NULL DEFAULT 0,
            total_up_bytes INTEGER NOT NULL DEFAULT 0,
            active_sessions INTEGER NOT NULL DEFAULT 0,
            last_seen_at INTEGER NOT NULL DEFAULT 0,
            created_at INTEGER NOT NULL DEFAULT 0
        );

        CREATE TABLE IF NOT EXISTS ssh_usage_batches (
            batch_id TEXT PRIMARY KEY,
            server_id INTEGER NOT NULL,
            account_id INTEGER NOT NULL,
            bytes_total INTEGER NOT NULL DEFAULT 0,
            created_at INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS push_notifications (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            title TEXT NOT NULL,
            body TEXT NOT NULL,
            kind TEXT NOT NULL DEFAULT 'promo',
            target_account_id INTEGER DEFAULT NULL,
            target_platform TEXT NOT NULL DEFAULT 'android',
            sent_fcm_count INTEGER NOT NULL DEFAULT 0,
            created_at INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS push_alert_state (
            account_id INTEGER NOT NULL,
            alert_key TEXT NOT NULL,
            sent_at INTEGER NOT NULL,
            PRIMARY KEY (account_id, alert_key)
        );

        CREATE TABLE IF NOT EXISTS push_settings (
            k TEXT PRIMARY KEY,
            v TEXT NOT NULL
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

        # Non-destructive column migrations for local PasarGuard quota, sub-users & links cache
        existing_cols = {r["name"] for r in db.execute("PRAGMA table_info(accounts)").fetchall()}
        for col_def in [
            ("cached_links_json", "TEXT NOT NULL DEFAULT '[]'"),
            ("cached_pg_json", "TEXT NOT NULL DEFAULT '{}'"),
            ("cached_at", "INTEGER NOT NULL DEFAULT 0"),
            ("parent_account_id", "INTEGER DEFAULT NULL"),
            ("max_sub_users", "INTEGER NOT NULL DEFAULT 3"),
            ("sub_quota_bytes", "INTEGER NOT NULL DEFAULT 0"),
            ("sub_used_bytes", "INTEGER NOT NULL DEFAULT 0"),
            ("deleted_sub_used_bytes", "INTEGER NOT NULL DEFAULT 0"),
            ("adblock_enabled", "INTEGER NOT NULL DEFAULT 0"),
            ("family_safe_enabled", "INTEGER NOT NULL DEFAULT 0"),
            ("ext_used_bytes", "INTEGER NOT NULL DEFAULT 0"),
            ("ssh_pg_pending_bytes", "INTEGER NOT NULL DEFAULT 0"),
            ("ssh_pg_deducted_bytes", "INTEGER NOT NULL DEFAULT 0"),
            ("is_banned", "INTEGER NOT NULL DEFAULT 0"),
            ("ban_reason", "TEXT NOT NULL DEFAULT ''"),
            ("banned_at", "INTEGER NOT NULL DEFAULT 0"),
            ("temp_service_blocked", "INTEGER NOT NULL DEFAULT 0"),
            ("temp_blocked_reason", "TEXT NOT NULL DEFAULT ''"),
        ]:
            if col_def[0] not in existing_cols:
                db.execute(f"ALTER TABLE accounts ADD COLUMN {col_def[0]} {col_def[1]}")

        db.executescript("""
        CREATE TABLE IF NOT EXISTS shop_orders (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            order_code TEXT NOT NULL UNIQUE,
            order_type TEXT NOT NULL DEFAULT 'renew',
            account_id INTEGER DEFAULT NULL,
            desired_username TEXT NOT NULL DEFAULT '',
            desired_password_hash TEXT NOT NULL DEFAULT '',
            plan_id INTEGER NOT NULL DEFAULT 0,
            plan_name_fa TEXT NOT NULL DEFAULT '',
            data_gb REAL NOT NULL DEFAULT 0.0,
            duration_days INTEGER NOT NULL DEFAULT 30,
            max_devices INTEGER NOT NULL DEFAULT 3,
            payment_method TEXT NOT NULL DEFAULT 'card',
            coupon_code TEXT NOT NULL DEFAULT '',
            original_toman INTEGER NOT NULL DEFAULT 0,
            discount_toman INTEGER NOT NULL DEFAULT 0,
            exact_toman INTEGER NOT NULL DEFAULT 0,
            exact_usdt REAL NOT NULL DEFAULT 0.0,
            status TEXT NOT NULL DEFAULT 'pending',
            verified_by TEXT NOT NULL DEFAULT '',
            tx_ref TEXT NOT NULL DEFAULT '',
            receipt_note TEXT NOT NULL DEFAULT '',
            receipt_file TEXT NOT NULL DEFAULT '',
            created_pg_username TEXT NOT NULL DEFAULT '',
            created_account_id INTEGER DEFAULT NULL,
            expires_at INTEGER NOT NULL DEFAULT 0,
            paid_at INTEGER NOT NULL DEFAULT 0,
            created_at INTEGER NOT NULL DEFAULT 0
        );
        CREATE INDEX IF NOT EXISTS idx_shop_orders_status ON shop_orders(status, payment_method, expires_at);
        """)
        # Non-destructive migrations for shop_orders (anti-fake OCR, duplicate check, temp 500MB service, Telegram bot)
        shop_ord_cols = {r["name"] for r in db.execute("PRAGMA table_info(shop_orders)").fetchall()}
        for col_name, col_ddl in [
            ("device_id", "TEXT NOT NULL DEFAULT ''"),
            ("client_platform", "TEXT NOT NULL DEFAULT ''"),
            ("review_requested_at", "INTEGER NOT NULL DEFAULT 0"),
            ("receipt_submitted_at", "INTEGER NOT NULL DEFAULT 0"),
            ("receipt_sha256", "TEXT NOT NULL DEFAULT ''"),
            ("receipt_dhash", "TEXT NOT NULL DEFAULT ''"),
            ("receipt_tracking_code", "TEXT NOT NULL DEFAULT ''"),
            ("receipt_ocr_verdict", "TEXT NOT NULL DEFAULT ''"),
            ("receipt_ocr_summary", "TEXT NOT NULL DEFAULT ''"),
            ("receipt_ocr_json", "TEXT NOT NULL DEFAULT '{}'"),
            ("is_renewal_trusted", "INTEGER NOT NULL DEFAULT 0"),
            ("temp_status", "TEXT NOT NULL DEFAULT ''"),
            ("temp_activated_at", "INTEGER NOT NULL DEFAULT 0"),
            ("temp_expires_at", "INTEGER NOT NULL DEFAULT 0"),
            ("temp_pg_username", "TEXT NOT NULL DEFAULT ''"),
            ("temp_account_id", "INTEGER DEFAULT NULL"),
            ("temp_prev_limit_bytes", "INTEGER NOT NULL DEFAULT 0"),
            ("temp_prev_expire_ts", "INTEGER NOT NULL DEFAULT 0"),
            ("tg_admin_message_id", "INTEGER NOT NULL DEFAULT 0"),
            ("tg_admin_messages_json", "TEXT NOT NULL DEFAULT '{}'"),
            ("reject_reason", "TEXT NOT NULL DEFAULT ''"),
            ("is_fake_receipt", "INTEGER NOT NULL DEFAULT 0"),
        ]:
            if col_name not in shop_ord_cols:
                db.execute(f"ALTER TABLE shop_orders ADD COLUMN {col_name} {col_ddl}")

        db.executescript("""
        CREATE TABLE IF NOT EXISTS temp_service_grants (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            account_id INTEGER DEFAULT NULL,
            device_id TEXT NOT NULL DEFAULT '',
            order_id INTEGER NOT NULL DEFAULT 0,
            order_type TEXT NOT NULL DEFAULT 'renew',
            month_key TEXT NOT NULL DEFAULT '',
            status TEXT NOT NULL DEFAULT 'active',
            pg_username TEXT NOT NULL DEFAULT '',
            created_at INTEGER NOT NULL DEFAULT 0,
            expires_at INTEGER NOT NULL DEFAULT 0
        );
        CREATE INDEX IF NOT EXISTS idx_temp_grants_acc ON temp_service_grants(account_id, month_key, status);
        CREATE INDEX IF NOT EXISTS idx_temp_grants_dev ON temp_service_grants(device_id, month_key, status);

        CREATE TABLE IF NOT EXISTS banned_devices (
            device_id TEXT PRIMARY KEY,
            device_code TEXT NOT NULL DEFAULT '',
            account_id INTEGER DEFAULT NULL,
            order_code TEXT NOT NULL DEFAULT '',
            reason TEXT NOT NULL DEFAULT '',
            banned_at INTEGER NOT NULL DEFAULT 0
        );
        CREATE INDEX IF NOT EXISTS idx_banned_devices_code ON banned_devices(UPPER(device_code));
        CREATE INDEX IF NOT EXISTS idx_shop_orders_rcpt_sha ON shop_orders(receipt_sha256);
        CREATE INDEX IF NOT EXISTS idx_shop_orders_rcpt_trk ON shop_orders(receipt_tracking_code);
        """)

        # Non-destructive column migrations for hardware device_code & full device/app telemetry
        dev_cols = {r["name"] for r in db.execute("PRAGMA table_info(devices)").fetchall()}
        for col_def in [
            ("device_code", "TEXT NOT NULL DEFAULT ''"),
            ("device_model", "TEXT NOT NULL DEFAULT ''"),
            ("os_version", "TEXT NOT NULL DEFAULT ''"),
            ("app_version", "TEXT NOT NULL DEFAULT ''"),
            ("app_version_code", "INTEGER NOT NULL DEFAULT 0"),
            ("last_ip", "TEXT NOT NULL DEFAULT ''"),
            ("created_at", "INTEGER NOT NULL DEFAULT 0"),
            ("is_whitelisted", "INTEGER NOT NULL DEFAULT 0"),
            ("last_batch_id", "TEXT NOT NULL DEFAULT ''"),
            ("fcm_token", "TEXT NOT NULL DEFAULT ''"),
        ]:
            if col_def[0] not in dev_cols:
                db.execute(f"ALTER TABLE devices ADD COLUMN {col_def[0]} {col_def[1]}")

        # Non-destructive traffic_multiplier, GeoIP city & traffic telemetry column migrations for server tables
        for tbl_name in ("server_catalog", "global_extra_links", "ssh_servers"):
            try:
                t_cols = {r["name"] for r in db.execute(f"PRAGMA table_info({tbl_name})").fetchall()}
                if t_cols:
                    if "traffic_multiplier" not in t_cols:
                        db.execute(f"ALTER TABLE {tbl_name} ADD COLUMN traffic_multiplier REAL NOT NULL DEFAULT 1.0")
                    if "city_fa" not in t_cols:
                        db.execute(f"ALTER TABLE {tbl_name} ADD COLUMN city_fa TEXT NOT NULL DEFAULT ''")
                    if "city_en" not in t_cols:
                        db.execute(f"ALTER TABLE {tbl_name} ADD COLUMN city_en TEXT NOT NULL DEFAULT ''")
                    if "resolved_ip" not in t_cols:
                        db.execute(f"ALTER TABLE {tbl_name} ADD COLUMN resolved_ip TEXT NOT NULL DEFAULT ''")
                    if "is_ipv6" not in t_cols:
                        db.execute(f"ALTER TABLE {tbl_name} ADD COLUMN is_ipv6 INTEGER NOT NULL DEFAULT 0")
                        if tbl_name == "server_catalog":
                            db.execute("""
                                UPDATE server_catalog SET is_ipv6 = 1
                                WHERE LOWER(COALESCE(raw_remark,'')) LIKE '%ipv6%'
                                   OR LOWER(COALESCE(custom_name_fa,'')) LIKE '%ipv6%'
                                   OR LOWER(COALESCE(custom_name_en,'')) LIKE '%ipv6%'
                                   OR LOWER(COALESCE(host,'')) LIKE '%ipv6%'
                                   OR COALESCE(host,'') LIKE '%:%'
                            """)
                    if tbl_name == "server_catalog":
                        if "pg_node_name" not in t_cols:
                            db.execute("ALTER TABLE server_catalog ADD COLUMN pg_node_name TEXT NOT NULL DEFAULT ''")
                        if "pg_node_coef" not in t_cols:
                            db.execute("ALTER TABLE server_catalog ADD COLUMN pg_node_coef REAL NOT NULL DEFAULT 0.0")
                        if "mult_manual" not in t_cols:
                            db.execute("ALTER TABLE server_catalog ADD COLUMN mult_manual INTEGER NOT NULL DEFAULT 0")
            except Exception:
                pass

        for col_name, col_ddl in [
            ("total_down_bytes", "INTEGER NOT NULL DEFAULT 0"),
            ("total_up_bytes", "INTEGER NOT NULL DEFAULT 0"),
            ("total_billed_bytes", "INTEGER NOT NULL DEFAULT 0"),
            ("connected_seconds", "INTEGER NOT NULL DEFAULT 0"),
            ("last_active_at", "INTEGER NOT NULL DEFAULT 0"),
        ]:
            try:
                gl_cols = {r["name"] for r in db.execute("PRAGMA table_info(global_extra_links)").fetchall()}
                if gl_cols and col_name not in gl_cols:
                    db.execute(f"ALTER TABLE global_extra_links ADD COLUMN {col_name} {col_ddl}")
            except Exception:
                pass

        for col_name, col_ddl in [
            ("total_down_bytes", "INTEGER NOT NULL DEFAULT 0"),
            ("total_up_bytes", "INTEGER NOT NULL DEFAULT 0"),
            ("last_active_at", "INTEGER NOT NULL DEFAULT 0"),
        ]:
            try:
                sc_cols = {r["name"] for r in db.execute("PRAGMA table_info(server_catalog)").fetchall()}
                if sc_cols and col_name not in sc_cols:
                    db.execute(f"ALTER TABLE server_catalog ADD COLUMN {col_name} {col_ddl}")
            except Exception:
                pass

        # Persistent cross-device & multi-platform usage analytics tables
        db.executescript("""
        CREATE TABLE IF NOT EXISTS usage_device_ledger (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            account_id INTEGER NOT NULL,
            device_code TEXT NOT NULL,
            platform TEXT NOT NULL DEFAULT 'windows',
            device_model TEXT NOT NULL DEFAULT '',
            os_version TEXT NOT NULL DEFAULT '',
            down_bytes INTEGER NOT NULL DEFAULT 0,
            up_bytes INTEGER NOT NULL DEFAULT 0,
            connected_seconds INTEGER NOT NULL DEFAULT 0,
            last_active_at INTEGER NOT NULL DEFAULT 0,
            UNIQUE(account_id, device_code),
            FOREIGN KEY(account_id) REFERENCES accounts(id) ON DELETE CASCADE
        );

        CREATE TABLE IF NOT EXISTS usage_daily_buckets (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            account_id INTEGER NOT NULL,
            day_key TEXT NOT NULL,
            platform TEXT NOT NULL DEFAULT 'windows',
            down_bytes INTEGER NOT NULL DEFAULT 0,
            up_bytes INTEGER NOT NULL DEFAULT 0,
            connected_seconds INTEGER NOT NULL DEFAULT 0,
            UNIQUE(account_id, day_key, platform),
            FOREIGN KEY(account_id) REFERENCES accounts(id) ON DELETE CASCADE
        );

        CREATE TABLE IF NOT EXISTS isp_server_probes (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            server_key TEXT NOT NULL,
            isp_id TEXT NOT NULL,
            latency_ms INTEGER NOT NULL,
            is_ok INTEGER NOT NULL,
            reported_at INTEGER NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_isp_probes_lookup
            ON isp_server_probes(server_key, isp_id, reported_at);

        CREATE TABLE IF NOT EXISTS isp_route_radar (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            isp_id TEXT NOT NULL,
            route_key TEXT NOT NULL,
            bucket_id INTEGER NOT NULL,
            reporter_hash TEXT NOT NULL,
            is_ok INTEGER NOT NULL DEFAULT 0,
            latency_ms INTEGER NOT NULL DEFAULT 0,
            reported_at INTEGER NOT NULL,
            UNIQUE(isp_id, route_key, bucket_id, reporter_hash)
        );
        CREATE INDEX IF NOT EXISTS idx_route_radar_lookup
            ON isp_route_radar(isp_id, reported_at, route_key);

        CREATE TABLE IF NOT EXISTS isp_active_links (
            reporter_hash TEXT PRIMARY KEY,
            isp_id TEXT NOT NULL,
            server_key TEXT NOT NULL DEFAULT '',
            route_key TEXT NOT NULL DEFAULT 'ipv4_direct',
            latency_ms INTEGER NOT NULL DEFAULT 0,
            updated_at INTEGER NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_isp_active_lookup
            ON isp_active_links(isp_id, updated_at);

        CREATE TABLE IF NOT EXISTS shop_settings (
            k TEXT PRIMARY KEY,
            v TEXT NOT NULL
        );

        CREATE TABLE IF NOT EXISTS shop_plans (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            name_fa TEXT NOT NULL,
            name_en TEXT NOT NULL DEFAULT '',
            badge_text TEXT NOT NULL DEFAULT '',
            description_fa TEXT NOT NULL DEFAULT '',
            data_gb REAL NOT NULL DEFAULT 50.0,
            duration_days INTEGER NOT NULL DEFAULT 30,
            max_devices INTEGER NOT NULL DEFAULT 3,
            price_toman INTEGER NOT NULL DEFAULT 150000,
            price_usdt REAL NOT NULL DEFAULT 0.0,
            is_featured INTEGER NOT NULL DEFAULT 0,
            is_enabled INTEGER NOT NULL DEFAULT 1,
            sort_order INTEGER NOT NULL DEFAULT 10,
            created_at INTEGER NOT NULL DEFAULT 0
        );

        CREATE TABLE IF NOT EXISTS shop_coupons (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            code TEXT NOT NULL UNIQUE COLLATE NOCASE,
            discount_type TEXT NOT NULL DEFAULT 'percent',
            discount_value REAL NOT NULL DEFAULT 10.0,
            max_uses INTEGER NOT NULL DEFAULT 0,
            used_count INTEGER NOT NULL DEFAULT 0,
            expires_at INTEGER NOT NULL DEFAULT 0,
            is_enabled INTEGER NOT NULL DEFAULT 1,
            created_at INTEGER NOT NULL DEFAULT 0
        );

        CREATE TABLE IF NOT EXISTS admin_push_devices (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            fcm_token TEXT NOT NULL UNIQUE,
            device_model TEXT NOT NULL DEFAULT '',
            app_version TEXT NOT NULL DEFAULT '',
            notify_new_order INTEGER NOT NULL DEFAULT 1,
            notify_receipt INTEGER NOT NULL DEFAULT 1,
            notify_paid INTEGER NOT NULL DEFAULT 1,
            notify_unmatched_sms INTEGER NOT NULL DEFAULT 1,
            updated_at INTEGER NOT NULL DEFAULT 0
        );

        CREATE TABLE IF NOT EXISTS shop_sms_logs (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            sender TEXT NOT NULL DEFAULT '',
            body TEXT NOT NULL DEFAULT '',
            parsed_toman INTEGER NOT NULL DEFAULT 0,
            is_deposit INTEGER NOT NULL DEFAULT 0,
            matched_order_code TEXT NOT NULL DEFAULT '',
            status TEXT NOT NULL DEFAULT 'unmatched',
            received_at INTEGER NOT NULL DEFAULT 0
        );

        CREATE TABLE IF NOT EXISTS global_link_daily_usage (
            day_key TEXT NOT NULL,
            link_id INTEGER NOT NULL,
            down_bytes INTEGER NOT NULL DEFAULT 0,
            up_bytes INTEGER NOT NULL DEFAULT 0,
            billed_bytes INTEGER NOT NULL DEFAULT 0,
            connected_seconds INTEGER NOT NULL DEFAULT 0,
            PRIMARY KEY (day_key, link_id)
        );

        CREATE TABLE IF NOT EXISTS isp_server_traffic (
            isp_id TEXT NOT NULL,
            server_key TEXT NOT NULL,
            down_bytes INTEGER NOT NULL DEFAULT 0,
            up_bytes INTEGER NOT NULL DEFAULT 0,
            connected_seconds INTEGER NOT NULL DEFAULT 0,
            last_active_at INTEGER NOT NULL DEFAULT 0,
            PRIMARY KEY (isp_id, server_key)
        );
        CREATE INDEX IF NOT EXISTS idx_isp_server_traffic_isp
            ON isp_server_traffic(isp_id);

        CREATE TABLE IF NOT EXISTS isp_server_daily_traffic (
            day_key TEXT NOT NULL,
            isp_id TEXT NOT NULL,
            server_key TEXT NOT NULL,
            down_bytes INTEGER NOT NULL DEFAULT 0,
            up_bytes INTEGER NOT NULL DEFAULT 0,
            connected_seconds INTEGER NOT NULL DEFAULT 0,
            updated_at INTEGER NOT NULL DEFAULT 0,
            PRIMARY KEY (day_key, isp_id, server_key)
        );

        CREATE TABLE IF NOT EXISTS ip_geo_cache (
            ip TEXT PRIMARY KEY,
            country_code TEXT NOT NULL DEFAULT '',
            city_en TEXT NOT NULL DEFAULT '',
            city_fa TEXT NOT NULL DEFAULT '',
            isp_org TEXT NOT NULL DEFAULT '',
            updated_at INTEGER NOT NULL DEFAULT 0
        );

        CREATE INDEX IF NOT EXISTS idx_accounts_lower_app_user ON accounts(LOWER(app_username));
        CREATE INDEX IF NOT EXISTS idx_accounts_lower_pg_user ON accounts(LOWER(pg_username));
        CREATE INDEX IF NOT EXISTS idx_accounts_upper_code ON accounts(UPPER(access_code));
        CREATE INDEX IF NOT EXISTS idx_accounts_parent ON accounts(parent_account_id);
        CREATE INDEX IF NOT EXISTS idx_devices_account_seen ON devices(account_id, last_seen_at);
        CREATE INDEX IF NOT EXISTS idx_devices_seen ON devices(last_seen_at);
        CREATE INDEX IF NOT EXISTS idx_devices_upper_code ON devices(account_id, UPPER(device_code));
        CREATE INDEX IF NOT EXISTS idx_shop_orders_upper_code ON shop_orders(UPPER(order_code));
        CREATE INDEX IF NOT EXISTS idx_shop_orders_status_exp ON shop_orders(status, payment_method, expires_at);
        CREATE INDEX IF NOT EXISTS idx_shop_orders_account ON shop_orders(account_id, id);
        CREATE INDEX IF NOT EXISTS idx_shop_orders_created_acc ON shop_orders(created_account_id, id);
        CREATE INDEX IF NOT EXISTS idx_shop_sms_received ON shop_sms_logs(received_at, status);
        CREATE INDEX IF NOT EXISTS idx_server_catalog_enabled ON server_catalog(is_enabled, sort_order, id);
        """)

        # Clean up empty disconnected radar entries and one-time seed isp_server_traffic from historical server totals
        try:
            db.execute("DELETE FROM isp_active_links WHERE TRIM(COALESCE(server_key, '')) = ''")
            seeded_isp_tr = db.execute("SELECT v FROM push_settings WHERE k = 'isp_server_traffic_seeded_v1'").fetchone()
            if not seeded_isp_tr:
                now_seed = int(time.time())
                day_seed = datetime.fromtimestamp(now_seed, tz=timezone.utc).strftime("%Y-%m-%d")
                srv_totals: dict[str, tuple[int, int]] = {}
                legacy_to_canon: dict[str, str] = {}
                for srow in db.execute("SELECT server_key, total_down_bytes, total_up_bytes FROM server_catalog ORDER BY is_enabled DESC, sort_order ASC, id ASC").fetchall():
                    ck = (srow["server_key"] or "").strip()
                    if not ck:
                        continue
                    srv_totals[ck] = (max(0, int(srow["total_down_bytes"] or 0)), max(0, int(srow["total_up_bytes"] or 0)))
                    bk = ck.split("?", 1)[0].lower()
                    if bk not in legacy_to_canon:
                        legacy_to_canon[bk] = ck
                for grow in db.execute("SELECT id, total_down_bytes, total_up_bytes FROM global_extra_links").fetchall():
                    ck = f"global_{grow['id']}"
                    srv_totals[ck] = (max(0, int(grow["total_down_bytes"] or 0)), max(0, int(grow["total_up_bytes"] or 0)))
                for shrow in db.execute("SELECT id, total_down_bytes, total_up_bytes FROM ssh_servers").fetchall():
                    ck = f"ssh_{shrow['id']}"
                    srv_totals[ck] = (max(0, int(shrow["total_down_bytes"] or 0)), max(0, int(shrow["total_up_bytes"] or 0)))

                isp_weights_by_srv: dict[str, dict[str, float]] = {}
                global_isp_weights: dict[str, float] = {}
                for arow in db.execute("SELECT isp_id, server_key, COUNT(*) AS cnt FROM isp_active_links GROUP BY isp_id, server_key").fetchall():
                    iid = (arow["isp_id"] or "").strip().lower()
                    raw_sk = (arow["server_key"] or "").strip()
                    if not iid or not raw_sk:
                        continue
                    ck = raw_sk if raw_sk in srv_totals else legacy_to_canon.get(raw_sk.split("?", 1)[0].lower(), raw_sk)
                    w = float(arow["cnt"] or 1) * 5.0
                    isp_weights_by_srv.setdefault(ck, {})[iid] = isp_weights_by_srv.get(ck, {}).get(iid, 0.0) + w
                    global_isp_weights[iid] = global_isp_weights.get(iid, 0.0) + w

                for prow in db.execute("SELECT isp_id, server_key, SUM(CASE WHEN is_ok = 1 THEN 1 ELSE 0 END) AS ok_c FROM isp_server_probes GROUP BY isp_id, server_key").fetchall():
                    iid = (prow["isp_id"] or "").strip().lower()
                    raw_sk = (prow["server_key"] or "").strip()
                    ok_c = int(prow["ok_c"] or 0)
                    if not iid or not raw_sk or ok_c <= 0:
                        continue
                    ck = raw_sk if raw_sk in srv_totals else legacy_to_canon.get(raw_sk.split("?", 1)[0].lower(), raw_sk)
                    isp_weights_by_srv.setdefault(ck, {})[iid] = isp_weights_by_srv.get(ck, {}).get(iid, 0.0) + float(ok_c)
                    global_isp_weights[iid] = global_isp_weights.get(iid, 0.0) + float(ok_c) * 0.25

                if not global_isp_weights:
                    global_isp_weights = {"mci": 4.0, "irancell": 4.0, "tci": 1.5, "pishgaman": 1.0, "rightel": 1.0}

                for ck, (td, tu) in srv_totals.items():
                    if td <= 0 and tu <= 0:
                        continue
                    wmap = isp_weights_by_srv.get(ck) or global_isp_weights
                    wsum = sum(wmap.values())
                    if wsum <= 0:
                        continue
                    for iid, w in wmap.items():
                        ratio = w / wsum
                        sd = int(round(td * ratio))
                        su = int(round(tu * ratio))
                        if sd <= 0 and su <= 0:
                            continue
                        db.execute(
                            """INSERT INTO isp_server_traffic (isp_id, server_key, down_bytes, up_bytes, connected_seconds, last_active_at)
                               VALUES (?, ?, ?, ?, 0, ?)
                               ON CONFLICT(isp_id, server_key) DO UPDATE SET
                                   down_bytes = MAX(isp_server_traffic.down_bytes, excluded.down_bytes),
                                   up_bytes = MAX(isp_server_traffic.up_bytes, excluded.up_bytes)""",
                            (iid, ck, sd, su, now_seed),
                        )
                        db.execute(
                            """INSERT INTO isp_server_daily_traffic (day_key, isp_id, server_key, down_bytes, up_bytes, connected_seconds, updated_at)
                               VALUES (?, ?, ?, ?, ?, 0, ?)
                               ON CONFLICT(day_key, isp_id, server_key) DO NOTHING""",
                            (day_seed, iid, ck, sd, su, now_seed),
                        )
                db.execute("INSERT OR REPLACE INTO push_settings (k, v) VALUES ('isp_server_traffic_seeded_v1', '1')")
        except Exception:
            pass

        # One-time baseline snapshot of historical Aether/external traffic consumed prior to per-link columns
        try:
            has_legacy = db.execute("SELECT v FROM push_settings WHERE k = 'aether_legacy_billed_bytes'").fetchone()
            if not has_legacy:
                acc_ext_total = int(db.execute(
                    "SELECT COALESCE(SUM(COALESCE(ext_used_bytes, 0) + COALESCE(ssh_pg_deducted_bytes, 0)), 0) FROM accounts"
                ).fetchone()[0] or 0)
                ssh_total = int(db.execute(
                    "SELECT COALESCE(SUM(COALESCE(total_down_bytes, 0) + COALESCE(total_up_bytes, 0)), 0) FROM ssh_servers"
                ).fetchone()[0] or 0)
                tracked_gl_billed = int(db.execute(
                    "SELECT COALESCE(SUM(COALESCE(total_billed_bytes, 0)), 0) FROM global_extra_links"
                ).fetchone()[0] or 0)
                legacy_billed = max(0, acc_ext_total - ssh_total - tracked_gl_billed)
                avg_mult_row = db.execute(
                    "SELECT AVG(traffic_multiplier) FROM global_extra_links WHERE LOWER(raw_uri) LIKE 'aether://%' AND traffic_multiplier > 0"
                ).fetchone()
                avg_mult = float(avg_mult_row[0]) if (avg_mult_row and avg_mult_row[0]) else 1.0
                legacy_raw = int(round(legacy_billed / max(0.1, avg_mult))) if legacy_billed > 0 else 0
                for k_name, v_val in [
                    ("aether_legacy_billed_bytes", str(legacy_billed)),
                    ("aether_legacy_raw_bytes", str(legacy_raw)),
                    ("aether_deleted_billed_bytes", "0"),
                    ("aether_deleted_raw_bytes", "0"),
                    ("aether_deleted_down_bytes", "0"),
                    ("aether_deleted_up_bytes", "0"),
                ]:
                    db.execute("INSERT OR IGNORE INTO push_settings (k, v) VALUES (?, ?)", (k_name, v_val))
        except Exception:
            pass

        # Backfill deterministic legacy device codes & timestamps for any pre-v3.4.3 active sessions
        alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        for drow in db.execute("SELECT id, device_id, device_name, platform, device_code, device_model, created_at, last_seen_at FROM devices").fetchall():
            upd_code = (drow["device_code"] or "").strip()
            if not upd_code:
                plat_p = "AND" if (drow["platform"] or "").lower().startswith("and") else "WIN"
                dig = hashlib.sha256(f"SeyyedVPN_LegacySlot:{drow['platform']}:{drow['device_id']}".encode("utf-8")).digest()
                upd_code = f"SVPN-{plat_p}-" + "".join(alphabet[b % 32] for b in dig[:10])
            upd_model = (drow["device_model"] or "").strip() or (drow["device_name"] or "").strip()
            upd_created = int(drow["created_at"] or 0) or int(drow["last_seen_at"] or int(time.time()))
            if upd_code != drow["device_code"] or upd_model != drow["device_model"] or upd_created != drow["created_at"]:
                db.execute(
                    "UPDATE devices SET device_code = ?, device_model = ?, created_at = ? WHERE id = ?",
                    (upd_code, upd_model, upd_created, drow["id"])
                )

        # Auto-repair any cp1252-double-encoded Persian strings saved in SQLite tables
        def _repair_str(val: str) -> str:
            if not val or not any(ch in val for ch in ("Ø", "Ù", "Ú", "Û")):
                return val
            try:
                extra = {0x81: 0x81, 0x8D: 0x8D, 0x8F: 0x8F, 0x90: 0x90, 0x9D: 0x9D}
                buf = bytearray()
                for c in val:
                    o = ord(c)
                    if o in extra:
                        buf.append(extra[o])
                    else:
                        buf.extend(c.encode("cp1252"))
                return buf.decode("utf-8")
            except Exception:
                return val

        for row in db.execute("SELECT id, custom_name_fa FROM server_catalog WHERE custom_name_fa != ''").fetchall():
            fixed_fa = _repair_str(row["custom_name_fa"])
            if fixed_fa != row["custom_name_fa"]:
                db.execute("UPDATE server_catalog SET custom_name_fa = ? WHERE id = ?", (fixed_fa, row["id"]))

        for row in db.execute("SELECT id, changelog_fa FROM app_releases WHERE changelog_fa != ''").fetchall():
            fixed_cl = _repair_str(row["changelog_fa"])
            if fixed_cl != row["changelog_fa"]:
                db.execute("UPDATE app_releases SET changelog_fa = ? WHERE id = ?", (fixed_cl, row["id"]))

        for row in db.execute("SELECT id, title_fa, body_fa FROM announcements").fetchall():
            ft = _repair_str(row["title_fa"])
            fb = _repair_str(row["body_fa"])
            if ft != row["title_fa"] or fb != row["body_fa"]:
                db.execute("UPDATE announcements SET title_fa = ?, body_fa = ? WHERE id = ?", (ft, fb, row["id"]))

        db.commit()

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
    exp = int(time.time()) + 86400 * 90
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

# ==================== PASARGUARD READ-ONLY CLIENT (POOLED & NON-BLOCKING) ====================

def make_ipv4_client(timeout: float = 7.0, follow_redirects: bool = False) -> httpx.AsyncClient:
    return httpx.AsyncClient(
        transport=httpx.AsyncHTTPTransport(local_address="0.0.0.0", retries=1),
        timeout=httpx.Timeout(timeout, connect=min(4.0, timeout)),
        follow_redirects=follow_redirects,
    )

class PasarGuardClient:
    def __init__(self):
        self._token: str = ""
        self._token_exp: float = 0.0
        self._token_lock: Optional[asyncio.Lock] = None
        self._shared_client: Optional[httpx.AsyncClient] = None

    def _client(self) -> httpx.AsyncClient:
        if self._shared_client is None or self._shared_client.is_closed:
            self._shared_client = httpx.AsyncClient(
                transport=httpx.AsyncHTTPTransport(local_address="0.0.0.0", retries=2),
                limits=httpx.Limits(max_keepalive_connections=16, max_connections=32, keepalive_expiry=15.0),
                timeout=httpx.Timeout(18.0, connect=8.0),
                follow_redirects=True,
            )
        return self._shared_client

    async def get_token(self) -> str:
        if self._token and time.time() < self._token_exp:
            return self._token
        if self._token_lock is None:
            self._token_lock = asyncio.Lock()
        async with self._token_lock:
            if self._token and time.time() < self._token_exp:
                return self._token
            try:
                resp = await self._client().post(
                    f"{PG_BASE_URL}/api/admin/token",
                    data={"username": PG_ADMIN_USER, "password": PG_ADMIN_PASS},
                    headers={"Content-Type": "application/x-www-form-urlencoded"},
                )
            except httpx.HTTPError:
                raise HTTPException(
                    status_code=503,
                    detail="پنل پاسارگارد موقتاً در دسترس نیست؛ چند ثانیه دیگر تلاش کنید / PasarGuard panel temporarily unreachable",
                )
            if resp.status_code != 200:
                raise HTTPException(status_code=502, detail="خطا در احراز هویت پنل پاسارگارد / Failed to authenticate with PasarGuard")
            self._token = resp.json()["access_token"]
            self._token_exp = time.time() + 1800
            return self._token

    async def get_system_stats(self) -> dict:
        tok = await self.get_token()
        try:
            r = await self._client().get(f"{PG_BASE_URL}/api/system", headers={"Authorization": f"Bearer {tok}"})
            if r.status_code == 401:
                self._token = ""
                tok = await self.get_token()
                r = await self._client().get(f"{PG_BASE_URL}/api/system", headers={"Authorization": f"Bearer {tok}"})
            r.raise_for_status()
            return r.json()
        except httpx.HTTPError:
            return {}

    async def search_users(self, search: str = "", limit: int = 25) -> list:
        tok = await self.get_token()
        params = {"limit": limit}
        if search:
            params["search"] = search
        try:
            r = await self._client().get(f"{PG_BASE_URL}/api/users", params=params, headers={"Authorization": f"Bearer {tok}"})
            if r.status_code == 401:
                self._token = ""
                tok = await self.get_token()
                r = await self._client().get(f"{PG_BASE_URL}/api/users", params=params, headers={"Authorization": f"Bearer {tok}"})
            r.raise_for_status()
            return r.json().get("users", [])
        except httpx.HTTPError:
            raise HTTPException(status_code=503, detail="پاسخ پنل پاسارگارد با تأخیر مواجه شد؛ دوباره تلاش کنید / PasarGuard timeout")

    async def get_user(self, pg_username: str) -> Optional[dict]:
        tok = await self.get_token()
        encoded = urllib.parse.quote(pg_username, safe="")
        try:
            r = await self._client().get(f"{PG_BASE_URL}/api/user/{encoded}", headers={"Authorization": f"Bearer {tok}"})
            if r.status_code == 401:
                self._token = ""
                tok = await self.get_token()
                r = await self._client().get(f"{PG_BASE_URL}/api/user/{encoded}", headers={"Authorization": f"Bearer {tok}"})
            if r.status_code == 404:
                return None
            r.raise_for_status()
            return r.json()
        except httpx.HTTPError:
            raise HTTPException(status_code=503, detail="ارتباط با پنل پاسارگارد کند است؛ دوباره تلاش کنید / PasarGuard timeout")

    async def deduct_user_data_limit(self, pg_username: str, delta_bytes: int) -> int:
        """
        Safely deducts SSH / Aether / global consumed traffic directly from a PasarGuard user's remaining data_limit.
        When remaining quota reaches 0, marks the user 'limited' in PasarGuard immediately.
        Returns actual bytes deducted from PasarGuard (0 if unlimited plan or API unavailable).
        """
        if not pg_username or delta_bytes <= 0:
            return 0
        try:
            u = await self.get_user(pg_username)
            if not u:
                return 0
            cur_limit = safe_int(u.get("data_limit"))
            cur_used = safe_int(u.get("used_traffic"))
            if cur_limit <= 0:
                return 0  # Unlimited plan in PasarGuard

            exhausted = (cur_limit - delta_bytes) <= cur_used
            if exhausted:
                new_limit = max(1, cur_used)
                payload: dict = {"data_limit": int(new_limit), "status": "limited"}
            else:
                min_floor = max(1024, cur_used + 1024)
                new_limit = max(min_floor, cur_limit - delta_bytes)
                payload = {"data_limit": int(new_limit)}

            actual_deducted = max(0, cur_limit - new_limit)
            if actual_deducted <= 0 and not exhausted:
                return 0

            tok = await self.get_token()
            encoded = urllib.parse.quote(pg_username, safe="")
            r = await self._client().put(
                f"{PG_BASE_URL}/api/user/{encoded}",
                headers={"Authorization": f"Bearer {tok}"},
                json=payload,
            )
            if r.status_code == 401:
                self._token = ""
                tok = await self.get_token()
                r = await self._client().put(
                    f"{PG_BASE_URL}/api/user/{encoded}",
                    headers={"Authorization": f"Bearer {tok}"},
                    json=payload,
                )
            if r.status_code in (200, 201, 204):
                return actual_deducted
            return 0
        except Exception:
            return 0

    async def mark_user_limited(self, pg_username: str) -> bool:
        if not pg_username:
            return False
        try:
            u = await self.get_user(pg_username)
            if not u:
                return False
            cur_st = str(u.get("status") or "").strip().lower()
            if cur_st in ("limited", "expired", "disabled"):
                return True
            cur_used = safe_int(u.get("used_traffic"))
            cur_lim = safe_int(u.get("data_limit"))
            payload: dict = {"status": "limited"}
            if cur_lim > 0:
                payload["data_limit"] = int(max(1, min(cur_lim, max(1, cur_used))))
            tok = await self.get_token()
            encoded = urllib.parse.quote(pg_username, safe="")
            r = await self._client().put(
                f"{PG_BASE_URL}/api/user/{encoded}",
                headers={"Authorization": f"Bearer {tok}"},
                json=payload,
            )
            return r.status_code in (200, 201, 204)
        except Exception:
            return False

    async def create_shop_user(
        self,
        pg_username: str,
        data_gb: float,
        duration_days: int,
        group_ids: list[int],
        note: str = "Seyyed In-App Shop",
        expires_at: int = 0,
    ) -> dict:
        tok = await self.get_token()
        now_ts = int(time.time())
        expire_iso = (
            datetime.fromtimestamp(now_ts + max(1, int(duration_days)) * 86400, tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
            if duration_days > 0 else None
        )
        data_limit = int(round(max(0.0, float(data_gb)) * (1024 ** 3))) if data_gb > 0 else 0
        payload: dict = {
            "username": pg_username,
            "status": "active",
            "data_limit": data_limit,
            "data_limit_reset_strategy": "no_reset",
            "group_ids": group_ids or [1, 4],
            "proxy_settings": {"vless": {}},
            "note": note[:200],
        }
        if expires_at:
            expire_iso = datetime.fromtimestamp(expires_at, tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        if expire_iso:
            payload["expire"] = expire_iso
        r = await self._client().post(
            f"{PG_BASE_URL}/api/user",
            headers={"Authorization": f"Bearer {tok}"},
            json=payload,
        )
        if r.status_code == 401:
            self._token = ""
            tok = await self.get_token()
            r = await self._client().post(
                f"{PG_BASE_URL}/api/user",
                headers={"Authorization": f"Bearer {tok}"},
                json=payload,
            )
        if r.status_code not in (200, 201):
            raise HTTPException(status_code=502, detail=f"PasarGuard create_user failed ({r.status_code}): {r.text[:220]}")
        return r.json()

    async def extend_shop_user(
        self,
        pg_username: str,
        data_gb: float,
        duration_days: int,
    ) -> dict:
        u = await self.get_user(pg_username)
        if not u:
            raise HTTPException(status_code=404, detail=f"PasarGuard user '{pg_username}' not found")
        now_ts = int(time.time())
        cur_exp = parse_pg_expire_unix(u.get("expire"))
        base_exp = max(now_ts, cur_exp) if cur_exp > 0 else now_ts
        new_exp_iso = (
            datetime.fromtimestamp(base_exp + max(1, int(duration_days)) * 86400, tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
            if duration_days > 0 else u.get("expire")
        )
        cur_limit = safe_int(u.get("data_limit"))
        cur_used = safe_int(u.get("used_traffic"))
        if data_gb <= 0:
            new_limit = 0
        else:
            add_bytes = int(round(float(data_gb) * (1024 ** 3)))
            if cur_limit <= 0:
                new_limit = add_bytes + cur_used
            else:
                new_limit = max(cur_limit, cur_used) + add_bytes

        payload: dict = {
            "status": "active",
            "data_limit": int(new_limit),
        }
        if new_exp_iso:
            payload["expire"] = new_exp_iso

        tok = await self.get_token()
        encoded = urllib.parse.quote(pg_username, safe="")
        r = await self._client().put(
            f"{PG_BASE_URL}/api/user/{encoded}",
            headers={"Authorization": f"Bearer {tok}"},
            json=payload,
        )
        if r.status_code == 401:
            self._token = ""
            tok = await self.get_token()
            r = await self._client().put(
                f"{PG_BASE_URL}/api/user/{encoded}",
                headers={"Authorization": f"Bearer {tok}"},
                json=payload,
            )
        if r.status_code not in (200, 201):
            raise HTTPException(status_code=502, detail=f"PasarGuard extend_user failed ({r.status_code}): {r.text[:220]}")
        return r.json()

    async def set_user_fields(self, pg_username: str, payload: dict) -> bool:
        try:
            tok = await self.get_token()
            encoded = urllib.parse.quote(pg_username, safe="")
            r = await self._client().put(
                f"{PG_BASE_URL}/api/user/{encoded}",
                headers={"Authorization": f"Bearer {tok}"},
                json=payload,
            )
            if r.status_code == 401:
                self._token = ""
                tok = await self.get_token()
                r = await self._client().put(
                    f"{PG_BASE_URL}/api/user/{encoded}",
                    headers={"Authorization": f"Bearer {tok}"},
                    json=payload,
                )
            return r.status_code in (200, 201, 204)
        except Exception:
            return False

    async def delete_user(self, pg_username: str) -> bool:
        try:
            tok = await self.get_token()
            encoded = urllib.parse.quote(pg_username, safe="")
            r = await self._client().delete(
                f"{PG_BASE_URL}/api/user/{encoded}",
                headers={"Authorization": f"Bearer {tok}"},
            )
            if r.status_code == 401:
                self._token = ""
                tok = await self.get_token()
                r = await self._client().delete(
                    f"{PG_BASE_URL}/api/user/{encoded}",
                    headers={"Authorization": f"Bearer {tok}"},
                )
            return r.status_code in (200, 201, 204, 404)
        except Exception:
            return False

    async def resolve_sub_url(self, raw_sub_url: str) -> tuple[str, str, list[str]]:
        """
        Validates a PasarGuard subscription URL, extracts pg_username from content-disposition,
        verifies the user exists in PasarGuard, and returns (pg_username, canonical_sub_url, raw_links).
        """
        url = raw_sub_url.strip()
        if not (url.startswith("https://") or url.startswith("http://")):
            raise HTTPException(status_code=400, detail="لینک اشتراک نامعتبر است / Invalid subscription URL")

        parsed = urllib.parse.urlparse(url)
        if "/sub/" not in parsed.path:
            raise HTTPException(status_code=400, detail="این لینک متعلق به پنل اشتراک نیست / Not a valid PasarGuard subscription URL")

        canonical_url = f"{PG_BASE_URL}{parsed.path}"
        try:
            resp = await self._client().get(canonical_url, headers={"User-Agent": "v2rayN/6.60"})
            if resp.status_code != 200 and url != canonical_url:
                resp = await self._client().get(url, headers={"User-Agent": "v2rayN/6.60"})
        except httpx.HTTPError:
            raise HTTPException(status_code=503, detail="ارتباط با سرور لینک اشتراک برقرار نشد؛ مجدداً تلاش کنید / Subscription server timeout")

        if resp.status_code != 200:
            raise HTTPException(status_code=404, detail="لینک اشتراک معتبر نیست یا منقضی شده است / Subscription link not found")

        cd = resp.headers.get("content-disposition", "")
        m = re.search(r'filename="?([^";]+)"?', cd)
        if not m:
            raise HTTPException(status_code=400, detail="شناسه کاربری در لینک اشتراک یافت نشد / Could not verify PasarGuard owner")

        pg_username = m.group(1).strip()
        body = resp.text.strip()

        pg_user = await self.get_user(pg_username)
        if not pg_user:
            raise HTTPException(status_code=404, detail="کاربر در پنل پاسارگارد یافت نشد / User not found in PasarGuard")

        links = decode_sub_links(body)
        return pg_username, canonical_url, links

    async def fetch_links_for_pg_user(self, pg_user: dict, fallback_sub_url: str = "") -> list[str]:
        sub_path = pg_user.get("subscription_url") or fallback_sub_url
        if not sub_path:
            return []
        url = sub_path if sub_path.startswith("http") else f"{PG_BASE_URL}{sub_path}"
        p = urllib.parse.urlparse(url)
        direct_url = f"{PG_BASE_URL}{p.path}"
        try:
            r = await self._client().get(direct_url, headers={"User-Agent": "v2rayN/6.60"})
            if r.status_code != 200 and url != direct_url:
                r = await self._client().get(url, headers={"User-Agent": "v2rayN/6.60"})
            if r.status_code != 200:
                return []
            return decode_sub_links(r.text.strip())
        except httpx.HTTPError:
            return []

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
    schemes = ("vless://", "vmess://", "trojan://", "ss://", "hy2://", "hysteria2://", "tuic://", "sudoku://", "ssh://", "aether://")
    return [line.strip() for line in text.splitlines() if line.strip().lower().startswith(schemes)]

pg = PasarGuardClient()

def make_ssh_user_token(account_id: int, gateway_secret: str) -> str:
    """Deterministic per-user, per-server HMAC password for seyyed-ssh-gw (no manual Linux accounts needed)."""
    msg = f"seyyed-ssh-v1:{int(account_id)}:{gateway_secret}".encode("utf-8")
    return hmac.new(CLIENT_TRANSPORT_PEPPER.encode("utf-8"), msg, hashlib.sha256).hexdigest()[:32]

def build_ssh_share_uri(srv: sqlite3.Row, account_id: int, label: str, country_code: str) -> str:
    host = (srv["host"] or "").strip()
    port = int(srv["port"] or 2222)
    transport = (srv["transport"] or "direct").strip().lower()
    if transport not in ("direct", "ws", "wss"):
        transport = "direct"
    ws_path = (srv["ws_path"] or "/ssh-ws").strip()
    if not ws_path.startswith("/"):
        ws_path = "/" + ws_path
    ws_host = (srv["ws_host"] or "").strip()
    insecure = 1 if int(srv["tls_insecure"] or 0) else 0
    auth_mode = (srv["auth_mode"] or "gateway").strip().lower()

    if auth_mode == "static":
        user = (srv["static_user"] or "root").strip()
        pwd = (srv["static_pass"] or "").strip()
    else:
        user = f"svpn_{int(account_id)}"
        pwd = make_ssh_user_token(int(account_id), str(srv["gateway_secret"] or ""))

    u_enc = urllib.parse.quote(user, safe="")
    p_enc = urllib.parse.quote(pwd, safe="")
    params = [f"transport={transport}"]
    if transport in ("ws", "wss"):
        params.append(f"path={urllib.parse.quote(ws_path, safe='/')}")
        if ws_host:
            params.append(f"sni={urllib.parse.quote(ws_host, safe='')}")
        if insecure:
            params.append("insecure=1")
    query_str = "&".join(params)
    remark = urllib.parse.quote(f"{iso_to_flag_emoji(country_code)} {label}", safe="")
    return f"ssh://{u_enc}:{p_enc}@{host}:{port}?{query_str}#{remark}"

# ==================== SESSION & DEVICE HELPER ====================

def synthesize_device_code(platform: str, seed_str: str) -> str:
    alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    plat_tag = "AND" if (platform or "").lower().startswith("and") else "WIN"
    dig = hashlib.sha256(f"SeyyedVPN_FallbackDevCode:{platform}:{seed_str}".encode("utf-8")).digest()
    return f"SVPN-{plat_tag}-" + "".join(alphabet[b % 32] for b in dig[:10])

def normalize_device_code(raw_code: Optional[str], platform: str = "windows", fallback_seed: str = "") -> str:
    s = (raw_code or "").strip().upper()
    s = re.sub(r"[^A-Z0-9\-]", "", s)[:40]
    if len(s) >= 8:
        return s
    if fallback_seed:
        return synthesize_device_code(platform, fallback_seed)
    return ""

def decode_header_str(val: Optional[str], max_len: int = 120) -> str:
    if not val:
        return ""
    try:
        return urllib.parse.unquote(val.strip())[:max_len].strip()
    except Exception:
        return val.strip()[:max_len]

def extract_client_ip(request: Optional[Request]) -> str:
    if request is None:
        return ""
    xff = (request.headers.get("x-forwarded-for") or "").strip()
    if xff:
        return xff.split(",")[0].strip()[:64]
    xri = (request.headers.get("x-real-ip") or "").strip()
    if xri:
        return xri[:64]
    if request.client and request.client.host:
        return str(request.client.host)[:64]
    return ""

def _is_device_banned(db: sqlite3.Connection, device_id: str = "", device_code: str = "") -> Optional[str]:
    did = (device_id or "").strip()
    dc = (device_code or "").strip().upper()
    if did:
        r = db.execute("SELECT reason FROM banned_devices WHERE device_id = ? LIMIT 1", (did,)).fetchone()
        if r:
            return (r["reason"] or "دسترسی این دستگاه به‌دلیل ارسال رسید جعلی مسدود شده است")
    if dc:
        r = db.execute("SELECT reason FROM banned_devices WHERE UPPER(device_code) = ? LIMIT 1", (dc,)).fetchone()
        if r:
            return (r["reason"] or "دسترسی این دستگاه به‌دلیل ارسال رسید جعلی مسدود شده است")
    return None


def issue_device_session(
    db: sqlite3.Connection,
    account: sqlite3.Row,
    device_id: str,
    device_name: str,
    platform: str,
    device_code: str = "",
    device_model: str = "",
    os_version: str = "",
    app_version: str = "",
    app_version_code: int = 0,
    client_ip: str = "",
) -> str:
    if account["is_blocked"] or (int(account["is_banned"] or 0) if "is_banned" in account.keys() else 0):
        ban_msg = ""
        if "is_banned" in account.keys() and int(account["is_banned"] or 0):
            ban_msg = (account["ban_reason"] or "ارسال رسید جعلی") if "ban_reason" in account.keys() else "ارسال رسید جعلی"
            raise HTTPException(status_code=403, detail=f"🚫 دسترسی شما به‌دلیل «{ban_msg}» به‌صورت کامل و دائمی مسدود شده است.")
        raise HTTPException(status_code=403, detail="این حساب توسط پشتیبانی مسدود شده است / Account is suspended")
    dev_ban_reason = _is_device_banned(db, device_id=device_id, device_code=device_code)
    if dev_ban_reason:
        raise HTTPException(status_code=403, detail=f"🚫 دسترسی این دستگاه مسدود است: {dev_ban_reason}")

    is_sub = bool(account["parent_account_id"])
    if is_sub:
        owner_row = db.execute("SELECT id, is_blocked FROM accounts WHERE id = ?", (account["parent_account_id"],)).fetchone()
        if not owner_row or owner_row["is_blocked"]:
            raise HTTPException(status_code=403, detail="اشتراک اصلی این حساب مسدود یا غیرفعال است / Parent subscription is suspended")
        sub_q = int(account["sub_quota_bytes"] or 0)
        sub_u = int(account["sub_used_bytes"] or 0)
        if sub_q > 0 and sub_u >= sub_q:
            raise HTTPException(status_code=403, detail="حجم اختصاصی حساب شما به پایان رسیده است / Your allocated data quota is finished")

    dev_id = (device_id or "").strip()[:80] or secrets.token_hex(8)
    dev_name = (device_name or "").strip()[:100]
    plat = (platform or "windows").lower().strip()[:24]
    if plat not in ("windows", "android"):
        plat = "android" if "and" in plat else "windows"
    dev_code = normalize_device_code(device_code, plat, dev_id or dev_name)
    dev_model = (device_model or "").strip()[:120] or dev_name
    os_ver = (os_version or "").strip()[:100]
    app_ver = (app_version or "").strip()[:32]
    app_code = max(0, safe_int(app_version_code))
    ip_str = (client_ip or "").strip()[:64]
    now = int(time.time())
    max_dev = 1 if is_sub else max(1, safe_int(account["max_devices"]) or 3)

    # 1) Match by unique hardware device_code FIRST: if this device code is already registered on the server
    #    (either from an earlier login or manually added/whitelisted by admin), ALWAYS let it log in even if max_devices is full!
    existing = None
    if dev_code:
        existing = db.execute(
            "SELECT * FROM devices WHERE account_id = ? AND UPPER(device_code) = ? LIMIT 1",
            (account["id"], dev_code)
        ).fetchone()

    # 2) Match by exact device_id
    if not existing:
        existing = db.execute(
            "SELECT * FROM devices WHERE account_id = ? AND device_id = ? LIMIT 1",
            (account["id"], dev_id)
        ).fetchone()

    # 3) Seamless upgrade of a pre-v3.4.3 slot on the exact same physical device (Primary Link Owners only)
    if not existing and not is_sub and dev_name:
        existing = db.execute(
            """SELECT * FROM devices
               WHERE account_id = ? AND platform = ? AND LOWER(device_name) = LOWER(?) AND app_version_code < 343
               ORDER BY last_seen_at DESC LIMIT 1""",
            (account["id"], plat, dev_name)
        ).fetchone()

    # Enforce strict 1-device active lock for Sub-Users, and max_devices quota for unregistered Owner devices
    if not existing:
        rows = db.execute(
            "SELECT * FROM devices WHERE account_id = ? ORDER BY last_seen_at ASC",
            (account["id"],)
        ).fetchall()
        if is_sub and len(rows) >= 1:
            other = rows[0]
            other_plat_fa = "اندروید" if (other["platform"] or "").lower() == "android" else "ویندوز"
            other_lbl = (other["device_model"] or other["device_name"] or other_plat_fa).strip()
            raise HTTPException(
                status_code=403,
                detail=(
                    f"کاربر زیرمجموعه فقط روی ۱ دستگاه هم‌زمان مجاز است و هم‌اکنون روی «{other_lbl}» ({other_plat_fa}) فعال است. "
                    f"ابتدا در دستگاه قبلی «خروج از حساب» را بزنید و سپس اینجا وارد شوید. "
                    f"/ Sub-account is active on '{other_lbl}'. Please sign out there first."
                )
            )
        if len(rows) >= max_dev:
            raise HTTPException(
                status_code=403,
                detail=(
                    f"سقف مجاز دستگاه‌های این اشتراک ({max_dev} دستگاه) تکمیل شده است. "
                    f"کد اختصاصی این دستگاه: {dev_code} — در صورت تعویض گوشی/سیستم این کد را برای پشتیبانی ارسال کنید. "
                    f"/ Device limit ({max_dev}) reached. Device Code: {dev_code}"
                )
            )

    token = secrets.token_urlsafe(36)
    if existing:
        # Remove any stale duplicate device_id row so UNIQUE(account_id, device_id) never conflicts
        db.execute(
            "DELETE FROM devices WHERE account_id = ? AND device_id = ? AND id != ?",
            (account["id"], dev_id, existing["id"])
        )
        final_name = dev_name or existing["device_name"] or dev_model
        final_model = dev_model or existing["device_model"] or final_name
        final_os = os_ver or existing["os_version"]
        final_ver = app_ver or existing["app_version"]
        final_code = app_code if app_code > 0 else int(existing["app_version_code"] or 0)
        final_ip = ip_str or existing["last_ip"]
        final_created = int(existing["created_at"] or 0) or now
        db.execute(
            """UPDATE devices
               SET device_id = ?, device_code = ?, session_token = ?, device_name = ?, device_model = ?,
                   platform = ?, os_version = ?, app_version = ?, app_version_code = ?, last_ip = ?,
                   created_at = ?, last_seen_at = ?
               WHERE id = ?""",
            (
                dev_id, dev_code, token, final_name, final_model,
                plat, final_os, final_ver, final_code, final_ip,
                final_created, now, existing["id"]
            )
        )
    else:
        db.execute(
            """INSERT INTO devices
               (account_id, device_id, device_code, device_name, device_model, platform,
                os_version, app_version, app_version_code, last_ip, session_token, created_at, last_seen_at, is_whitelisted)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)""",
            (
                account["id"], dev_id, dev_code, dev_name or dev_model, dev_model, plat,
                os_ver, app_ver, app_code, ip_str, token, now, now
            )
        )

    # Ensure device appears in persistent usage_device_ledger immediately upon login
    db.execute(
        """INSERT INTO usage_device_ledger (account_id, device_code, platform, device_model, os_version, last_active_at)
           VALUES (?, ?, ?, ?, ?, ?)
           ON CONFLICT(account_id, device_code) DO UPDATE SET
               platform = excluded.platform,
               device_model = CASE WHEN excluded.device_model != '' THEN excluded.device_model ELSE usage_device_ledger.device_model END,
               os_version = CASE WHEN excluded.os_version != '' THEN excluded.os_version ELSE usage_device_ledger.os_version END,
               last_active_at = excluded.last_active_at""",
        (account["id"], dev_code, plat, dev_model, os_ver, now)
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
    {"code": "DE", "fa": "آلمان", "en": "Germany"},
    {"code": "TR", "fa": "ترکیه", "en": "Turkey"},
    {"code": "FI", "fa": "فنلاند", "en": "Finland"},
    {"code": "NL", "fa": "هلند", "en": "Netherlands"},
    {"code": "US", "fa": "آمریکا", "en": "United States"},
    {"code": "GB", "fa": "انگلیس", "en": "United Kingdom"},
    {"code": "FR", "fa": "فرانسه", "en": "France"},
    {"code": "ES", "fa": "اسپانیا", "en": "Spain"},
    {"code": "IR", "fa": "ایران", "en": "Iran"},
    {"code": "AE", "fa": "امارات", "en": "United Arab Emirates"},
    {"code": "SE", "fa": "سوئد", "en": "Sweden"},
    {"code": "CH", "fa": "سوئیس", "en": "Switzerland"},
    {"code": "AT", "fa": "اتریش", "en": "Austria"},
    {"code": "CA", "fa": "کانادا", "en": "Canada"},
    {"code": "SG", "fa": "سنگاپور", "en": "Singapore"},
    {"code": "JP", "fa": "ژاپن", "en": "Japan"},
    {"code": "KR", "fa": "کره جنوبی", "en": "South Korea"},
    {"code": "HK", "fa": "هنگ‌کنگ", "en": "Hong Kong"},
    {"code": "AU", "fa": "استرالیا", "en": "Australia"},
    {"code": "IT", "fa": "ایتالیا", "en": "Italy"},
    {"code": "PL", "fa": "لهستان", "en": "Poland"},
    {"code": "RO", "fa": "رومانی", "en": "Romania"},
    {"code": "BG", "fa": "بلغارستان", "en": "Bulgaria"},
    {"code": "EE", "fa": "استونی", "en": "Estonia"},
    {"code": "LV", "fa": "لتونی", "en": "Latvia"},
    {"code": "LT", "fa": "لیتوانی", "en": "Lithuania"},
    {"code": "NO", "fa": "نروژ", "en": "Norway"},
    {"code": "DK", "fa": "دانمارک", "en": "Denmark"},
    {"code": "IE", "fa": "ایرلند", "en": "Ireland"},
    {"code": "BE", "fa": "بلژیک", "en": "Belgium"},
    {"code": "CZ", "fa": "جمهوری چک", "en": "Czechia"},
    {"code": "UA", "fa": "اوکراین", "en": "Ukraine"},
    {"code": "HU", "fa": "مجارستان", "en": "Hungary"},
    {"code": "GR", "fa": "یونان", "en": "Greece"},
    {"code": "PT", "fa": "پرتغال", "en": "Portugal"},
    {"code": "RU", "fa": "روسیه", "en": "Russia"},
    {"code": "IN", "fa": "هند", "en": "India"},
    {"code": "BR", "fa": "برزیل", "en": "Brazil"},
    {"code": "KZ", "fa": "قزاقستان", "en": "Kazakhstan"},
    {"code": "AZ", "fa": "آذربایجان", "en": "Azerbaijan"},
    {"code": "AM", "fa": "ارمنستان", "en": "Armenia"},
    {"code": "IQ", "fa": "عراق", "en": "Iraq"},
    {"code": "QA", "fa": "قطر", "en": "Qatar"},
    {"code": "BH", "fa": "بحرین", "en": "Bahrain"},
    {"code": "KW", "fa": "کویت", "en": "Kuwait"},
    {"code": "OM", "fa": "عمان", "en": "Oman"},
    {"code": "SA", "fa": "عربستان", "en": "Saudi Arabia"},
    {"code": "CY", "fa": "قبرس", "en": "Cyprus"},
    {"code": "IL", "fa": "اسرائیل", "en": "Israel"},
    {"code": "ZA", "fa": "آفریقای جنوبی", "en": "South Africa"},
    {"code": "GL", "fa": "سرور اختصاصی", "en": "Global Server"},
]

_COUNTRY_BY_CODE = {c["code"]: c for c in SUPPORTED_COUNTRIES}

_DUMMY_KEYWORDS = (
    "notice", "balance", "expire", "traffic", "remaining", "data limit", "subscription",
    "حجم", "ترافیک", "انقضا", "مانده", "باقی مانده", "باقی‌مانده", "آپدیت", "اطلاعیه", "پشتیبانی", "تلگرام", "کانال"
)

_KEYWORD_COUNTRY_MAP = [
    ("germany", "DE"), ("frankfurt", "DE"), ("falkenstein", "DE"), ("nuremberg", "DE"), ("آلمان", "DE"), ("المان", "DE"),
    ("netherlands", "NL"), ("holland", "NL"), ("amsterdam", "NL"), ("هلند", "NL"),
    ("finland", "FI"), ("helsinki", "FI"), ("فنلاند", "FI"),
    ("united states", "US"), ("usa", "US"), ("america", "US"), ("new york", "US"), ("los angeles", "US"), ("آمریکا", "US"), ("امریکا", "US"),
    ("united kingdom", "GB"), ("england", "GB"), ("britain", "GB"), ("london", "GB"), ("انگلیس", "GB"),
    ("france", "FR"), ("paris", "FR"), ("فرانسه", "FR"),
    ("turkey", "TR"), ("turkiye", "TR"), ("tirkiye", "TR"), ("istanbul", "TR"), ("ترکیه", "TR"),
    ("spain", "ES"), ("spania", "ES"), ("madrid", "ES"), ("اسپانیا", "ES"),
    ("sweden", "SE"), ("stockholm", "SE"), ("سوئد", "SE"),
    ("switzerland", "CH"), ("zurich", "CH"), ("سوئیس", "CH"),
    ("uae", "AE"), ("emirates", "AE"), ("dubai", "AE"), ("امارات", "AE"), ("دبی", "AE"),
    ("singapore", "SG"), ("سنگاپور", "SG"),
    ("japan", "JP"), ("tokyo", "JP"), ("ژاپن", "JP"),
    ("canada", "CA"), ("toronto", "CA"), ("کانادا", "CA"),
    ("austria", "AT"), ("vienna", "AT"), ("اتریش", "AT"),
    ("poland", "PL"), ("warsaw", "PL"), ("لهستان", "PL"),
    ("russia", "RU"), ("moscow", "RU"), ("روسیه", "RU"),
    ("italy", "IT"), ("milan", "IT"), ("ایتالیا", "IT"),
    ("hong kong", "HK"), ("hongkong", "HK"), ("هنگ کنگ", "HK"),
    ("korea", "KR"), ("seoul", "KR"), ("کره", "KR"),
    ("australia", "AU"), ("sydney", "AU"), ("استرالیا", "AU"),
    ("romania", "RO"), ("بلغارستان", "BG"), ("bulgaria", "BG"),
    ("india", "IN"), ("هند", "IN"), ("estonia", "EE"), ("latvia", "LV"), ("lithuania", "LT"),
    ("norway", "NO"), ("denmark", "DK"), ("ireland", "IE"), ("belgium", "BE"), ("czech", "CZ"),
    ("ukraine", "UA"), ("hungary", "HU"), ("greece", "GR"), ("portugal", "PT"), ("brazil", "BR"),
    ("kazakhstan", "KZ"), ("azerbaijan", "AZ"), ("armenia", "AM"), ("iraq", "IQ"), ("qatar", "QA"),
    ("bahrain", "BH"), ("kuwait", "KW"), ("oman", "OM"), ("saudi", "SA"), ("cyprus", "CY"),
    ("iran", "IR"), ("tehran", "IR"), ("ایران", "IR"),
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
    low_raw = raw_remark.lower()
    if any(tpl in low_raw for tpl in ("{username}", "{data_left}", "{days_left}", "{status_emoji}")):
        return True
    if any(sym in raw_remark for sym in ("🆘", "⏳", "⌛", "📅", "📢")):
        return True
    norm = unicodedata.normalize("NFKD", raw_remark).lower()
    has_mult_word = ("ضریب" in norm)
    for kw in _DUMMY_KEYWORDS:
        if has_mult_word and kw in ("حجم", "ترافیک", "traffic"):
            continue
        if kw in norm:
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
        # If an Iran relay tunnel shows 🇮🇷 🇩🇪 or 🇮🇷 🇫🇮, pick the destination flag (last flag) by default
        if len(flags) >= 2 and flags[0] == "IR" and flags[-1] != "IR":
            return flags[-1]
        return flags[0]

    cleaned = "".join(cleaned_chars).strip(" -_|•")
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
        return "🌐"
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
            net = str(obj.get("net") or "tcp").strip().lower()
            vtype = str(obj.get("type") or "none").strip().lower()
            tls = str(obj.get("tls") or "").strip().lower()
            path = str(obj.get("path") or "").strip()
            sni = str(obj.get("sni") or "").strip().lower()
            host_hdr = str(obj.get("host") or "").strip().lower()
            scy = str(obj.get("scy") or "").strip().lower()
            alpn = str(obj.get("alpn") or "").strip().lower()
            tsig = f"vmess|{host}|{port}|net={net}|type={vtype}|tls={tls}|path={path}|sni={sni}|host={host_hdr}|scy={scy}|alpn={alpn}"
            fp = hashlib.sha256(tsig.encode("utf-8")).hexdigest()[:12]
            return {
                "protocol": "vmess",
                "host": host,
                "port": port,
                "path": path,
                "net_type": net,
                "security": tls or "none",
                "transport_sig": tsig,
                "canonical_key": f"vmess://{host}:{port}?fp={fp}",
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

    q_pairs = []
    q_map: dict[str, str] = {}
    if query_part:
        for k_raw, v_raw in urllib.parse.parse_qsl(query_part, keep_blank_values=False):
            k_clean = k_raw.strip()
            k_low = k_clean.lower()
            if k_low in ("spx",):
                continue
            v_clean = v_raw.strip()
            if k_low not in q_map:
                q_map[k_low] = v_clean
            q_pairs.append((k_low, v_clean))
    q_pairs.sort(key=lambda kv: (kv[0], kv[1]))
    canon_q = "&".join(f"{k}={v}" for k, v in q_pairs)
    tsig = f"{proto_norm}|{host}|{port}|{canon_q}"
    fp = hashlib.sha256(tsig.encode("utf-8")).hexdigest()[:12]

    return {
        "protocol": proto_norm,
        "host": host,
        "port": port,
        "path": q_map.get("path") or q_map.get("servicename") or "",
        "net_type": (q_map.get("type") or "tcp").lower(),
        "security": (q_map.get("security") or "none").lower(),
        "transport_sig": tsig,
        "canonical_key": f"{proto_norm}://{host}:{port}?fp={fp}",
        "raw_remark": frag,
        "is_dummy": is_dummy_info_link(frag, host, port),
    }

def parse_share_links_batch(links: list[str]) -> tuple[list[tuple[int, str, Optional[dict]]], dict[tuple[str, str, int], int]]:
    """
    Parses an ordered subscription link list while guaranteeing 1-to-1 distinct canonical_key
    values for every non-dummy host in PasarGuard — even when multiple hosts share the exact
    same domain:port (e.g. sob.1406.info:443 / rob.1406.info:443) or even identical transport params.
    """
    raw_parsed: list[tuple[int, str, Optional[dict]]] = []
    tsig_counts: dict[str, int] = {}
    ep_counts: dict[tuple[str, str, int], int] = {}

    for idx, lnk in enumerate(links):
        info = parse_share_link_info(lnk)
        raw_parsed.append((idx, lnk, info))
        if info and not info["is_dummy"]:
            ts = info["transport_sig"]
            tsig_counts[ts] = tsig_counts.get(ts, 0) + 1
            ep = (info["protocol"].lower(), info["host"].lower(), int(info["port"]))
            ep_counts[ep] = ep_counts.get(ep, 0) + 1

    pair_occ: dict[tuple[str, str], int] = {}
    for _, _, info in raw_parsed:
        if not info or info["is_dummy"]:
            continue
        ts = info["transport_sig"]
        if tsig_counts.get(ts, 0) > 1:
            rem = (info["raw_remark"] or "").strip()
            pk = (ts, rem)
            occ = pair_occ.get(pk, 0)
            pair_occ[pk] = occ + 1
            disambig = f"{ts}|rem={rem}|occ={occ}"
            fp = hashlib.sha256(disambig.encode("utf-8")).hexdigest()[:12]
            info["canonical_key"] = f"{info['protocol']}://{info['host']}:{info['port']}?fp={fp}"

    return raw_parsed, ep_counts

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

_global_servers_rev_floor: int = 0

def bump_global_servers_rev() -> int:
    global _global_servers_rev_floor
    _global_servers_rev_floor = max(_global_servers_rev_floor + 1, int(time.time()))
    return _global_servers_rev_floor

def get_servers_rev(db: Optional[sqlite3.Connection] = None) -> int:
    def _calc(c: sqlite3.Connection) -> int:
        r = c.execute("SELECT COALESCE(MAX(updated_at), 0) AS rev FROM server_catalog").fetchone()
        rev = int(r["rev"] or 0)
        try:
            g_rev = int(c.execute("SELECT COALESCE(MAX(created_at), 0) FROM global_extra_links").fetchone()[0] or 0)
            s_rev = int(c.execute("SELECT COALESCE(MAX(created_at), 0) FROM ssh_servers").fetchone()[0] or 0)
            rev = max(rev, g_rev, s_rev)
        except Exception:
            pass
        return max(rev, _global_servers_rev_floor)

    if db is not None:
        return _calc(db)
    with get_db() as conn:
        return _calc(conn)

_last_auto_pg_discover_ts: float = 0.0

def match_or_register_catalog_row(
    db: sqlite3.Connection,
    info: dict,
    claimed_ids: Optional[set[int]] = None,
    ep_counts: Optional[dict[tuple[str, str, int], int]] = None,
) -> sqlite3.Row:
    proto = info["protocol"].lower()
    host = info["host"].lower()
    port = int(info["port"])
    remark = (info["raw_remark"] or "").strip()
    canon_key = info.get("canonical_key") or f"{proto}://{host}:{port}"

    # 1. Exact canonical fingerprint key match
    exact_row = db.execute("SELECT * FROM server_catalog WHERE server_key = ?", (canon_key,)).fetchone()
    if exact_row and (claimed_ids is None or int(exact_row["id"]) not in claimed_ids):
        rid = int(exact_row["id"])
        if claimed_ids is not None:
            claimed_ids.add(rid)
        if remark and (exact_row["raw_remark"] or "").strip() != remark:
            db.execute("UPDATE server_catalog SET raw_remark = ? WHERE id = ?", (remark, rid))
            db.commit()
            exact_row = db.execute("SELECT * FROM server_catalog WHERE id = ?", (rid,)).fetchone()
        return exact_row

    # 2. Seamless upgrade of legacy pre-fingerprint row (where '?fp=' was not yet in server_key)
    rows = db.execute(
        "SELECT * FROM server_catalog WHERE LOWER(protocol) = ? AND LOWER(host) = ? AND port = ? ORDER BY sort_order ASC, id ASC",
        (proto, host, port),
    ).fetchall()
    legacy_unclaimed = [
        r for r in rows
        if "?fp=" not in (r["server_key"] or "")
        and (claimed_ids is None or int(r["id"]) not in claimed_ids)
    ]

    upgrade_target = None
    for r in legacy_unclaimed:
        if (r["raw_remark"] or "").strip() == remark and remark:
            upgrade_target = r
            break

    if upgrade_target is None and len(legacy_unclaimed) == 1:
        ep_total = ep_counts.get((proto, host, port), 1) if ep_counts is not None else len(rows)
        if ep_total == 1:
            upgrade_target = legacy_unclaimed[0]

    if upgrade_target is not None:
        rid = int(upgrade_target["id"])
        old_key = str(upgrade_target["server_key"] or "")
        conflict = db.execute("SELECT id FROM server_catalog WHERE server_key = ? AND id != ?", (canon_key, rid)).fetchone()
        new_key = canon_key if not conflict else f"{canon_key}~{rid}"
        db.execute(
            "UPDATE server_catalog SET server_key = ?, raw_remark = CASE WHEN ? != '' THEN ? ELSE raw_remark END WHERE id = ?",
            (new_key, remark, remark, rid),
        )
        if old_key and old_key != new_key:
            try:
                db.execute("UPDATE isp_server_probes SET server_key = ? WHERE server_key = ?", (new_key, old_key))
                db.execute("UPDATE isp_active_links SET server_key = ? WHERE server_key = ?", (new_key, old_key))
            except Exception:
                pass
        db.commit()
        if claimed_ids is not None:
            claimed_ids.add(rid)
        return db.execute("SELECT * FROM server_catalog WHERE id = ?", (rid,)).fetchone()

    # 3. Distinct host in PasarGuard -> register its own dedicated catalog row (NEVER merge!)
    key = canon_key
    suffix = 2
    while db.execute("SELECT 1 FROM server_catalog WHERE server_key = ?", (key,)).fetchone():
        key = f"{canon_key}~{suffix}"
        suffix += 1

    max_ord_row = db.execute("SELECT COALESCE(MAX(sort_order), 0) AS m FROM server_catalog").fetchone()
    next_ord = int(max_ord_row["m"] or 0) + 10
    auto_cc = detect_country_code_from_link(remark, host)
    auto_ipv6 = 1 if ("ipv6" in remark.lower() or "ipv6" in host.lower() or ":" in host) else 0
    now = int(time.time())

    cur = db.execute(
        """INSERT INTO server_catalog
           (server_key, protocol, host, port, raw_remark, custom_name_fa, custom_name_en, country_code, sort_order, is_enabled, is_ipv6, updated_at)
           VALUES (?, ?, ?, ?, ?, '', '', ?, ?, 1, ?, ?)""",
        (key, proto, host, port, remark, auto_cc, next_ord, auto_ipv6, now),
    )
    db.commit()
    new_id = int(cur.lastrowid)
    if claimed_ids is not None:
        claimed_ids.add(new_id)
    return db.execute("SELECT * FROM server_catalog WHERE id = ?", (new_id,)).fetchone()

async def discover_pasarguard_servers(prune_stale: bool = True) -> tuple[int, int]:
    """
    Mirrors active connectable hosts from live PasarGuard 1-to-1 into server_catalog
    (preserving custom names, flags, multipliers, and traffic stats of existing hosts).
    Never collapses multiple hosts sharing domain:port, and when prune_stale=True removes
    stale catalog rows that were deleted from PasarGuard.
    """
    global _last_auto_pg_discover_ts
    _last_auto_pg_discover_ts = time.time()

    candidates: list[tuple[str, str]] = []
    discovered_infos: list[dict] = []
    merged_ep_counts: dict[tuple[str, str, int], int] = {}
    seen_canon_keys: set[str] = set()
    got_live = False
    covered_full_group = False

    def _harvest_batch(raw_links: list[str]):
        parsed_batch, ep_counts = parse_share_links_batch(raw_links)
        for ep, cnt in ep_counts.items():
            merged_ep_counts[ep] = max(merged_ep_counts.get(ep, 0), cnt)
        for _, _, info in parsed_batch:
            if not info or info["is_dummy"]:
                continue
            ck = info["canonical_key"]
            if ck not in seen_canon_keys:
                seen_canon_keys.add(ck)
                discovered_infos.append(info)

    cached_fallback: list[list[str]] = []
    with get_db() as db:
        acc_rows = db.execute(
            """SELECT pg_username, sub_url, cached_links_json
               FROM accounts
               WHERE is_blocked = 0 AND parent_account_id IS NULL
               ORDER BY CASE WHEN LOWER(app_username) = 'mowjiii' THEN 0 ELSE 1 END, last_login_at DESC, id DESC
               LIMIT 10"""
        ).fetchall()
        seen_pg_u: set[str] = set()
        for r in acc_rows:
            pgu = (r["pg_username"] or "").strip()
            if pgu and pgu.lower() not in seen_pg_u:
                seen_pg_u.add(pgu.lower())
                candidates.append((pgu, r["sub_url"] or ""))
            try:
                cached = json.loads(r["cached_links_json"] or "[]")
                if isinstance(cached, list) and cached:
                    cached_fallback.append(cached)
            except Exception:
                pass

    if not candidates:
        try:
            pg_users = await asyncio.wait_for(pg.search_users("", limit=8), timeout=4.5)
            for u in pg_users:
                uname = str(u.get("username") or "").strip()
                if uname and str(u.get("status") or "").lower() == "active":
                    candidates.append((uname, str(u.get("subscription_url") or "")))
        except Exception:
            pass

    seen_group_sets: set[tuple[int, ...]] = set()
    live_fetches = 0
    for pg_uname, sub_url in candidates:
        if live_fetches >= 3 and covered_full_group:
            break
        try:
            pg_user = await asyncio.wait_for(pg.get_user(pg_uname), timeout=4.5)
            if not pg_user:
                continue
            gids = tuple(sorted(int(g) for g in (pg_user.get("group_ids") or []) if str(g).isdigit()))
            if gids in seen_group_sets and got_live:
                continue
            links = await asyncio.wait_for(pg.fetch_links_for_pg_user(pg_user, sub_url), timeout=4.5)
            if links:
                seen_group_sets.add(gids)
                live_fetches += 1
                _harvest_batch(links)
                got_live = True
                if 1 in gids or not gids:
                    covered_full_group = True
        except Exception:
            continue

    if not got_live:
        for cached in cached_fallback[:2]:
            _harvest_batch(cached)

    removed = 0
    added = 0
    with get_db() as db:
        before_ids = {int(r["id"]) for r in db.execute("SELECT id FROM server_catalog").fetchall()}
        claimed_ids: set[int] = set()
        for info in discovered_infos:
            match_or_register_catalog_row(db, info, claimed_ids=claimed_ids, ep_counts=merged_ep_counts)

        after_reg_ids = {int(r["id"]) for r in db.execute("SELECT id FROM server_catalog").fetchall()}
        added = len(after_reg_ids - before_ids)

        if prune_stale and got_live and covered_full_group and claimed_ids:
            stale_ids = [rid for rid in after_reg_ids if rid not in claimed_ids]
            if stale_ids:
                placeholders = ",".join("?" for _ in stale_ids)
                db.execute(f"DELETE FROM server_catalog WHERE id IN ({placeholders})", stale_ids)
                removed = len(stale_ids)

        if added > 0 or removed > 0:
            new_rev = max(int(time.time()), get_servers_rev(db) + 1)
            bump_global_servers_rev()
            db.execute("UPDATE server_catalog SET updated_at = ? WHERE id = (SELECT id FROM server_catalog LIMIT 1)", (new_rev,))
            db.execute("UPDATE accounts SET cached_at = 0")
            db.commit()

    try:
        await sync_multipliers_from_pasarguard_nodes(force_override_manual=False)
    except Exception as exc:
        print(f"[PG_COEF] auto sync warning: {exc}", flush=True)
    try:
        await refresh_all_server_geo_cities()
    except Exception:
        pass
    return added, removed


def _extract_coef_from_remark(remark: str) -> Optional[float]:
    t = receipt_guard.normalize_digits(remark or "").lower()
    m = re.search(r"ضریب\s*(?:مصرف)?\s*[:=]?\s*(\d+(?:\.\d+)?)", t)
    if m:
        try:
            v = float(m.group(1))
            if 0.1 <= v <= 20.0:
                return round(v, 2)
        except Exception:
            pass
    m2 = re.search(r"(?:^|\s|\|)(\d+(?:\.\d+)?)\s*[x×](?:\s|$|\|)", t)
    if m2:
        try:
            v = float(m2.group(1))
            if 0.1 <= v <= 20.0:
                return round(v, 2)
        except Exception:
            pass
    return None


async def sync_multipliers_from_pasarguard_nodes(force_override_manual: bool = False) -> dict:
    """
    Reads live nodes (/api/nodes), cores (/api/cores), and hosts (/api/hosts) from PasarGuard
    and maps each server_catalog entry to its PasarGuard node's exact usage_coefficient.
    """
    tok = await pg.get_token()
    c = pg._client()
    headers = {"Authorization": f"Bearer {tok}"}

    r_nodes, r_cores, r_hosts = await asyncio.gather(
        c.get(f"{PG_BASE_URL}/api/nodes", headers=headers),
        c.get(f"{PG_BASE_URL}/api/cores", headers=headers),
        c.get(f"{PG_BASE_URL}/api/hosts", headers=headers),
        return_exceptions=True,
    )

    nodes: list[dict] = []
    if not isinstance(r_nodes, Exception) and r_nodes.status_code == 200:
        d = r_nodes.json()
        nodes = d.get("nodes", []) if isinstance(d, dict) else (d if isinstance(d, list) else [])

    cores: list[dict] = []
    if not isinstance(r_cores, Exception) and r_cores.status_code == 200:
        d = r_cores.json()
        cores = d.get("cores", []) if isinstance(d, dict) else (d if isinstance(d, list) else [])

    hosts: list[dict] = []
    if not isinstance(r_hosts, Exception) and r_hosts.status_code == 200:
        d = r_hosts.json()
        hosts = d if isinstance(d, list) else (d.get("hosts", []) if isinstance(d, dict) else [])

    if not nodes:
        return {"updated": 0, "matched": 0, "nodes_count": 0}

    # 1) Map core_config_id -> (node_name, usage_coefficient) and node address -> (node_name, coef)
    core_id_to_node: dict[int, tuple[str, float]] = {}
    addr_to_node: dict[str, tuple[str, float]] = {}
    for n in nodes:
        n_name = str(n.get("name") or f"Node#{n.get('id')}").strip()
        try:
            coef = round(max(0.1, min(20.0, float(n.get("usage_coefficient") or 1.0))), 2)
        except Exception:
            coef = 1.0
        cid = n.get("core_config_id")
        if cid is not None:
            core_id_to_node[int(cid)] = (n_name, coef)
        n_addr = str(n.get("address") or "").strip().lower()
        if n_addr and n_addr not in ("127.0.0.1", "localhost", "::1"):
            addr_to_node[n_addr] = (n_name, coef)

    # 2) Map inbound_tag -> (node_name, coef) via cores[].config.inbounds[].tag
    tag_to_node: dict[str, tuple[str, float]] = {}
    inbound_port_to_node: dict[int, tuple[str, float]] = {}
    for cr in cores:
        cid = cr.get("id")
        if cid is None or int(cid) not in core_id_to_node:
            continue
        node_info = core_id_to_node[int(cid)]
        cfg_obj = cr.get("config") or {}
        if isinstance(cfg_obj, str):
            try:
                cfg_obj = json.loads(cfg_obj)
            except Exception:
                cfg_obj = {}
        for inb in (cfg_obj.get("inbounds") or []):
            tag = str(inb.get("tag") or "").strip()
            if tag:
                tag_to_node[tag] = node_info
                tag_to_node[tag.lower()] = node_info
            inb_port = safe_int(inb.get("port"))
            if inb_port > 0 and inb_port not in (80, 443, 8080, 8443):
                inbound_port_to_node[inb_port] = node_info

    # 3) Map PasarGuard hosts -> (node_name, coef) by (addr, port), addr, and remark
    host_port_to_node: dict[tuple[str, int], tuple[str, float]] = {}
    host_only_to_node: dict[str, tuple[str, float]] = {}
    remark_to_node: dict[str, tuple[str, float]] = {}
    for h in hosts:
        if h.get("is_disabled"):
            continue
        tag = str(h.get("inbound_tag") or "").strip()
        node_info = tag_to_node.get(tag) or tag_to_node.get(tag.lower())
        if not node_info:
            continue
        h_port = safe_int(h.get("port"))
        h_rem = str(h.get("remark") or "").strip()
        if h_rem:
            remark_to_node[h_rem.lower()] = node_info
        raw_addrs = h.get("address") or []
        if isinstance(raw_addrs, str):
            raw_addrs = [raw_addrs]
        for a in raw_addrs:
            a_low = str(a or "").strip().lower()
            if not a_low:
                continue
            if h_port > 0:
                host_port_to_node[(a_low, h_port)] = node_info
            if a_low not in host_only_to_node:
                host_only_to_node[a_low] = node_info

    updated = 0
    matched = 0
    now_ts = int(time.time())
    with get_db() as db:
        rows = db.execute("SELECT * FROM server_catalog").fetchall()
        for r in rows:
            rid = int(r["id"])
            h_low = str(r["host"] or "").strip().lower()
            r_ip = str(r["resolved_ip"] or "").strip().lower() if "resolved_ip" in r.keys() else ""
            port = safe_int(r["port"])
            rem = str(r["raw_remark"] or "").strip()
            is_manual = int(r["mult_manual"] or 0) if "mult_manual" in r.keys() else 0

            found: Optional[tuple[str, float]] = None
            if rem and rem.lower() in remark_to_node:
                found = remark_to_node[rem.lower()]
            if not found and h_low and port > 0 and (h_low, port) in host_port_to_node:
                found = host_port_to_node[(h_low, port)]
            if not found and h_low in addr_to_node:
                found = addr_to_node[h_low]
            if not found and r_ip and r_ip in addr_to_node:
                found = addr_to_node[r_ip]
            if not found and port > 0 and port in inbound_port_to_node:
                found = inbound_port_to_node[port]
            if not found and h_low in host_only_to_node:
                found = host_only_to_node[h_low]
            if not found:
                rem_c = _extract_coef_from_remark(rem)
                if rem_c is not None:
                    found = ("Remark", rem_c)

            if not found:
                continue
            matched += 1
            n_name, coef = found
            cur_mult = round(float(r["traffic_multiplier"] or 1.0), 2)
            should_apply = force_override_manual or (is_manual == 0)
            if should_apply:
                if abs(cur_mult - coef) > 0.001 or str(r["pg_node_name"] or "") != n_name or abs(float(r["pg_node_coef"] or 0.0) - coef) > 0.001 or (force_override_manual and is_manual != 0):
                    db.execute(
                        """UPDATE server_catalog
                           SET traffic_multiplier = ?, pg_node_name = ?, pg_node_coef = ?, mult_manual = 0, updated_at = ?
                           WHERE id = ?""",
                        (coef, n_name[:80], coef, now_ts, rid),
                    )
                    updated += 1
            else:
                # Still record what PasarGuard node reports so admin can see it
                db.execute(
                    "UPDATE server_catalog SET pg_node_name = ?, pg_node_coef = ? WHERE id = ?",
                    (n_name[:80], coef, rid),
                )
        if updated > 0:
            bump_global_servers_rev()
        db.commit()

    return {"updated": updated, "matched": matched, "nodes_count": len(nodes)}


# ==================== REAL IP-TO-CITY GEOIP & PASARGUARD UPSTREAM NODE TRACER ====================

CITY_FA_TRANSLATIONS: dict[str, str] = {
    "falkenstein": "فالکنشتاین",
    "frankfurt am main": "فرانکفورت",
    "frankfurt": "فرانکفورت",
    "nuremberg": "نورنبرگ",
    "nürnberg": "نورنبرگ",
    "nurnberg": "نورنبرگ",
    "berlin": "برلین",
    "munich": "مونیخ",
    "münchen": "مونیخ",
    "munchen": "مونیخ",
    "düsseldorf": "دوسلدورف",
    "dusseldorf": "دوسلدورف",
    "hamburg": "هامبورگ",
    "limburg an der lahn": "لیمبورگ",
    "limburg": "لیمبورگ",
    "karlsruhe": "کارلسروهه",
    "stuttgart": "اشتوتگارت",
    "cologne": "کلن",
    "köln": "کلن",
    "hanover": "هانوفر",
    "hannover": "هانوفر",
    "gunzenhausen": "گونتسن‌هاوزن",
    "helsinki": "هلسینکی",
    "tuusula": "توسولا",
    "espoo": "اسپو",
    "vantaa": "وانتا",
    "tampere": "تامپره",
    "amsterdam": "آمستردام",
    "haarlem": "هارلم",
    "rotterdam": "روتردام",
    "dronten": "درونتن",
    "meppel": "مپل",
    "naaldwijk": "نالدوایک",
    "schiphol": "اسخیپول",
    "the hague": "لاهه",
    "eygelshoven": "آیگلزهوون",
    "lelystad": "لیلی‌استاد",
    "capelle aan den ijssel": "کاپله",
    "paris": "پاریس",
    "gravelines": "گراولین",
    "roubaix": "روبه",
    "strasbourg": "استراسبورگ",
    "marseille": "مارسی",
    "lyon": "لیون",
    "vitry-sur-seine": "پاریس",
    "pantins": "پاریس",
    "pantin": "پاریس",
    "london": "لندن",
    "slough": "اسلاو",
    "manchester": "منچستر",
    "erith": "اریت",
    "coventry": "کاونتری",
    "maidenhead": "میدنهد",
    "madrid": "مادرید",
    "barcelona": "بارسلون",
    "valencia": "والنسیا",
    "seville": "سویل",
    "istanbul": "استانبول",
    "ankara": "آنکارا",
    "izmir": "ازمیر",
    "bursa": "بورسا",
    "ashburn": "اشبرن",
    "new york": "نیویورک",
    "new york city": "نیویورک",
    "manhattan": "نیویورک",
    "secaucus": "سیکاکوس",
    "clifton": "کلیفتون",
    "newark": "نیوآرک",
    "piscataway": "پیسکاتاوی",
    "los angeles": "لس‌آنجلس",
    "san jose": "سن‌خوزه",
    "san francisco": "سان‌فرانسیسکو",
    "santa clara": "سانتاکلارا",
    "dallas": "دالاس",
    "chicago": "شیکاگو",
    "miami": "میامی",
    "seattle": "سیاتل",
    "atlanta": "آتلانتا",
    "hillsboro": "هیلزبورو",
    "phoenix": "فینیکس",
    "kansas city": "کانزاس‌سیتی",
    "buffalo": "بوفالو",
    "reston": "رستون",
    "manassas": "ماناساس",
    "salt lake city": "سالت‌لیک‌سیتی",
    "denver": "دنور",
    "boston": "بوستون",
    "zurich": "زوریخ",
    "zürich": "زوریخ",
    "geneva": "ژنو",
    "basel": "بازل",
    "vienna": "وین",
    "stockholm": "استکهلم",
    "kista": "استکهلم",
    "oslo": "اسلو",
    "sandefjord": "ساندفیورد",
    "copenhagen": "کپنهاگ",
    "warsaw": "ورشو",
    "prague": "پراگ",
    "bucharest": "بخارست",
    "sofia": "صوفیه",
    "milan": "میلان",
    "milano": "میلان",
    "rome": "رم",
    "arezzo": "آرتزو",
    "ponte san pietro": "برگامو",
    "brussels": "بروکسل",
    "dublin": "دابلین",
    "tallinn": "تالین",
    "riga": "ریگا",
    "vilnius": "ویلنیوس",
    "siauliai": "شولیای",
    "šiauliai": "شولیای",
    "budapest": "بوداپست",
    "athens": "آتن",
    "lisbon": "لیسبون",
    "moscow": "مسکو",
    "saint petersburg": "سن‌پترزبورگ",
    "st petersburg": "سن‌پترزبورگ",
    "novosibirsk": "نووسیبیرسک",
    "kyiv": "کی‌یف",
    "kiev": "کی‌یف",
    "toronto": "تورنتو",
    "montreal": "مونترال",
    "beauharnois": "مونترال",
    "vancouver": "ونکوور",
    "tokyo": "توکیو",
    "osaka": "اوساکا",
    "seoul": "سئول",
    "singapore": "سنگاپور",
    "hong kong": "هنگ‌کنگ",
    "sydney": "سیدنی",
    "melbourne": "ملبورن",
    "dubai": "دبی",
    "fujairah": "فجیره",
    "abu dhabi": "ابوظبی",
    "mumbai": "بمبئی",
    "bengaluru": "بنگلور",
    "new delhi": "دهلی نو",
    "almaty": "آلماتی",
    "astana": "آستانه",
    "yerevan": "ایروان",
    "baku": "باکو",
    "baghdad": "بغداد",
    "doha": "دوحه",
    "manama": "منامه",
    "muscat": "مسقط",
    "riyadh": "ریاض",
    "limassol": "لیماسول",
    "nicosia": "نیکوزیا",
    "tel aviv": "تل‌آویو",
    "sao paulo": "سائوپائولو",
    "são paulo": "سائوپائولو",
    "tehran": "تهران",
    "tabriz": "تبریز",
    "isfahan": "اصفهان",
    "shiraz": "شیراز",
    "mashhad": "مشهد",
    "karaj": "کرج",
}

ANYCAST_COUNTRY_EXIT_HUB: dict[str, tuple[str, str]] = {
    "DE": ("فالکنشتاین", "Falkenstein"),
    "NL": ("آمستردام", "Amsterdam"),
    "FI": ("هلسینکی", "Helsinki"),
    "TR": ("استانبول", "Istanbul"),
    "US": ("اشبرن", "Ashburn"),
    "GB": ("لندن", "London"),
    "FR": ("پاریس", "Paris"),
    "ES": ("مادرید", "Madrid"),
    "NO": ("اسلو", "Oslo"),
    "AT": ("وین", "Vienna"),
    "CH": ("زوریخ", "Zurich"),
    "SE": ("استکهلم", "Stockholm"),
    "DK": ("کپنهاگ", "Copenhagen"),
    "IT": ("میلان", "Milan"),
    "PL": ("ورشو", "Warsaw"),
    "CA": ("تورنتو", "Toronto"),
    "JP": ("توکیو", "Tokyo"),
    "SG": ("سنگاپور", "Singapore"),
    "AE": ("دبی", "Dubai"),
    "AU": ("سیدنی", "Sydney"),
    "IE": ("دابلین", "Dublin"),
    "BE": ("بروکسل", "Brussels"),
    "CZ": ("پراگ", "Prague"),
    "RO": ("بخارست", "Bucharest"),
    "BG": ("صوفیه", "Sofia"),
    "HK": ("هنگ‌کنگ", "Hong Kong"),
    "KR": ("سئول", "Seoul"),
    "IN": ("بمبئی", "Mumbai"),
}

_CDN_ANYCAST_KEYWORDS = ("cloudflare", "fastly", "akamai", "gcore", "arvan", "cloudfront", "incapsula", "sucuri")


def normalize_city_en_fa(raw_city: str, country_code: str = "") -> tuple[str, str]:
    c_en = re.sub(r"\s+", " ", (raw_city or "").strip())
    if not c_en:
        cc = (country_code or "").strip().upper()
        if cc in ANYCAST_COUNTRY_EXIT_HUB:
            return ANYCAST_COUNTRY_EXIT_HUB[cc][1], ANYCAST_COUNTRY_EXIT_HUB[cc][0]
        return "", ""
    low = c_en.lower()
    if low == "frankfurt am main":
        c_en = "Frankfurt"
        low = "frankfurt"
    elif low == "new york city":
        c_en = "New York"
        low = "new york"
    c_fa = CITY_FA_TRANSLATIONS.get(low)
    if not c_fa:
        # Strip district suffixes like " (Altstadt)" or "-Mitte"
        base_low = re.split(r"[\(\-,/]", low)[0].strip()
        c_fa = CITY_FA_TRANSLATIONS.get(base_low, c_en)
    return c_en, c_fa


def _is_cdn_or_anycast_isp(isp_org: str, ip_str: str = "") -> bool:
    low = (isp_org or "").lower()
    if any(k in low for k in _CDN_ANYCAST_KEYWORDS):
        return True
    ip_s = (ip_str or "").strip()
    if ip_s.startswith(("162.159.", "188.114.", "104.16.", "104.17.", "104.18.", "104.19.", "104.20.", "104.21.", "172.64.", "172.67.", "151.101.")):
        return True
    return False


def _resolve_host_all_ips_sync(host: str) -> list[str]:
    h = (host or "").strip().strip("[]")
    if not h:
        return []
    try:
        ipaddress.ip_address(h)
        return [h]
    except ValueError:
        pass
    out: list[str] = []
    try:
        infos = socket.getaddrinfo(h, None, socket.AF_UNSPEC, socket.SOCK_STREAM)
        for fam, _, _, _, sockaddr in infos:
            if sockaddr and sockaddr[0]:
                ip_s = str(sockaddr[0]).split("%", 1)[0].strip()
                try:
                    ip_obj = ipaddress.ip_address(ip_s)
                    if ip_obj.is_global and ip_s not in out:
                        out.append(ip_s)
                except ValueError:
                    continue
    except Exception:
        pass
    return out


async def batch_lookup_ip_geo(ips: list[str]) -> dict[str, dict]:
    """Resolves GeoIP (country_code, city_en, city_fa, isp_org) for a batch of IPv4/IPv6 addresses with 7-day SQLite caching."""
    clean_ips: list[str] = []
    for raw in ips:
        s = (raw or "").strip().strip("[]").split("%", 1)[0]
        if not s:
            continue
        try:
            if ipaddress.ip_address(s).is_global and s not in clean_ips:
                clean_ips.append(s)
        except ValueError:
            continue
    if not clean_ips:
        return {}

    now_ts = int(time.time())
    ttl_cutoff = now_ts - (7 * 86400)
    result: dict[str, dict] = {}
    missing: list[str] = []

    with get_db() as db:
        placeholders = ",".join("?" for _ in clean_ips)
        rows = db.execute(
            f"SELECT * FROM ip_geo_cache WHERE ip IN ({placeholders}) AND updated_at >= ?",
            (*clean_ips, ttl_cutoff),
        ).fetchall()
        cached_map = {r["ip"]: r for r in rows}
        for ip_s in clean_ips:
            r = cached_map.get(ip_s)
            if r and (r["city_en"] or r["country_code"]):
                result[ip_s] = {
                    "ip": ip_s,
                    "country_code": (r["country_code"] or "").upper(),
                    "city_en": r["city_en"] or "",
                    "city_fa": r["city_fa"] or "",
                    "isp_org": r["isp_org"] or "",
                }
            else:
                missing.append(ip_s)

    if missing:
        fetched_rows: list[tuple[str, str, str, str, str, int]] = []
        try:
            async with httpx.AsyncClient(timeout=6.0) as client:
                for start in range(0, len(missing), 90):
                    chunk = missing[start:start + 90]
                    payload = [{"query": ip_s, "fields": "status,query,countryCode,city,isp,org"} for ip_s in chunk]
                    resp = await client.post("http://ip-api.com/batch", json=payload)
                    if resp.status_code == 200 and isinstance(resp.json(), list):
                        for item in resp.json():
                            if not isinstance(item, dict) or item.get("status") != "success":
                                continue
                            q_ip = str(item.get("query") or "").strip()
                            cc = str(item.get("countryCode") or "").strip().upper()
                            raw_city = str(item.get("city") or "").strip()
                            isp_org = f"{item.get('isp') or ''} {item.get('org') or ''}".strip()[:160]
                            c_en, c_fa = normalize_city_en_fa(raw_city, cc)
                            if q_ip:
                                result[q_ip] = {
                                    "ip": q_ip,
                                    "country_code": cc,
                                    "city_en": c_en,
                                    "city_fa": c_fa,
                                    "isp_org": isp_org,
                                }
                                fetched_rows.append((q_ip, cc, c_en, c_fa, isp_org, now_ts))
        except Exception:
            pass

        if fetched_rows:
            with get_db() as db:
                db.executemany(
                    """INSERT INTO ip_geo_cache (ip, country_code, city_en, city_fa, isp_org, updated_at)
                       VALUES (?, ?, ?, ?, ?, ?)
                       ON CONFLICT(ip) DO UPDATE SET
                           country_code = excluded.country_code,
                           city_en = excluded.city_en,
                           city_fa = excluded.city_fa,
                           isp_org = excluded.isp_org,
                           updated_at = excluded.updated_at""",
                    fetched_rows,
                )
                db.commit()

    return result


async def _fetch_pg_inbound_upstream_ips() -> tuple[list[dict], dict[str, list[dict]]]:
    """
    Queries PasarGuard /api/hosts, /api/cores, and /api/nodes to trace every host entry (including Cloudflare CDN,
    Fastly CDN, Iranian relay tunnels, and bridge domains) back to its real upstream exit node IP(s).
    """
    pg_hosts: list[dict] = []
    inbound_to_nodes: dict[str, list[dict]] = {}
    try:
        tok = await pg.get_token()
        headers = {"Authorization": f"Bearer {tok}"}
        c = pg._client()
        r_nodes, r_cores, r_hosts = await asyncio.gather(
            c.get(f"{PG_BASE_URL}/api/nodes", headers=headers),
            c.get(f"{PG_BASE_URL}/api/cores", headers=headers),
            c.get(f"{PG_BASE_URL}/api/hosts", headers=headers),
            return_exceptions=True,
        )
        nodes_raw = (
            (r_nodes.json().get("nodes") if isinstance(r_nodes.json(), dict) else r_nodes.json())
            if not isinstance(r_nodes, Exception) and r_nodes.status_code == 200 else []
        ) or []
        cores_raw = (
            (r_cores.json().get("cores") if isinstance(r_cores.json(), dict) else r_cores.json())
            if not isinstance(r_cores, Exception) and r_cores.status_code == 200 else []
        ) or []

        core_inbounds: dict[int, list[str]] = {}
        for cr in cores_raw:
            if not isinstance(cr, dict) or not cr.get("id"):
                continue
            cid = int(cr["id"])
            try:
                r_cd = await c.get(f"{PG_BASE_URL}/api/core/{cid}", headers=headers)
                if r_cd.status_code == 200:
                    cfg = (r_cd.json() or {}).get("config") or {}
                    tags = [str(ib.get("tag") or "").strip() for ib in (cfg.get("inbounds") or []) if isinstance(ib, dict) and ib.get("tag")]
                    core_inbounds[cid] = tags
            except Exception:
                continue

        # Also map main panel server's own public IP for local inbounds not bound to a remote node
        panel_host = (urllib.parse.urlparse(PG_BASE_URL).hostname or "").strip()
        panel_ips = await asyncio.to_thread(_resolve_host_all_ips_sync, panel_host) if panel_host else []

        for nd in nodes_raw:
            if not isinstance(nd, dict):
                continue
            st = str(nd.get("status") or "").lower()
            if st == "disabled":
                continue
            cid = safe_int(nd.get("core_config_id"))
            proxy_u = str(nd.get("proxy_url") or "").strip()
            target_host = ""
            if proxy_u:
                try:
                    target_host = (urllib.parse.urlparse(proxy_u).hostname or "").strip()
                except Exception:
                    target_host = ""
            if not target_host:
                target_host = str(nd.get("address") or "").strip()
            if not target_host:
                continue
            resolved = await asyncio.to_thread(_resolve_host_all_ips_sync, target_host)
            if not resolved:
                continue
            nd_entry = {
                "node_name": str(nd.get("name") or ""),
                "ip": resolved[0],
                "all_ips": resolved,
            }
            for ib_tag in core_inbounds.get(cid, []):
                inbound_to_nodes.setdefault(ib_tag, []).append(nd_entry)

        if not isinstance(r_hosts, Exception) and r_hosts.status_code == 200:
            raw_h = r_hosts.json()
            if isinstance(raw_h, dict):
                for ib_tag, hlist in raw_h.items():
                    if isinstance(hlist, list):
                        for hobj in hlist:
                            if isinstance(hobj, dict):
                                item = dict(hobj)
                                item.setdefault("inbound_tag", ib_tag)
                                pg_hosts.append(item)
                    if ib_tag not in inbound_to_nodes and panel_ips:
                        inbound_to_nodes[ib_tag] = [{"node_name": "panel-master", "ip": panel_ips[0], "all_ips": panel_ips}]
    except Exception:
        pass
    return pg_hosts, inbound_to_nodes


_geo_refresh_lock = asyncio.Lock()


async def refresh_all_server_geo_cities() -> int:
    """
    Resolves and caches real city_fa, city_en, and resolved_ip for every row in server_catalog,
    global_extra_links, and ssh_servers using direct IPv4/IPv6 DNS + PasarGuard upstream node tracing.
    """
    if _geo_refresh_lock.locked():
        return 0
    async with _geo_refresh_lock:
        with get_db() as db:
            cat_rows = [dict(r) for r in db.execute("SELECT * FROM server_catalog").fetchall()]
            glob_rows = [dict(r) for r in db.execute("SELECT * FROM global_extra_links").fetchall()]
            ssh_rows = [dict(r) for r in db.execute("SELECT * FROM ssh_servers").fetchall()]

        pg_hosts, inbound_to_nodes = await _fetch_pg_inbound_upstream_ips()

        # Collect all hostnames across server_catalog, global_extra_links, and ssh_servers
        hosts_to_resolve: set[str] = set()
        for r in cat_rows:
            if (r.get("host") or "").strip():
                hosts_to_resolve.add(r["host"].strip())
        glob_parsed_hosts: dict[int, tuple[str, str]] = {}
        for gr in glob_rows:
            uri = (gr.get("raw_uri") or "").strip()
            proto = uri.split("://", 1)[0].lower() if "://" in uri else ""
            g_host = ""
            info = parse_share_link_info(uri)
            if info and info.get("host"):
                g_host = info["host"].strip()
            elif "://" in uri:
                try:
                    g_host = (urllib.parse.urlparse(uri).hostname or "").strip()
                except Exception:
                    g_host = ""
            glob_parsed_hosts[int(gr["id"])] = (proto, g_host)
            if g_host:
                hosts_to_resolve.add(g_host)
        for sr in ssh_rows:
            if (sr.get("host") or "").strip():
                hosts_to_resolve.add(sr["host"].strip())

        host_ips_map: dict[str, list[str]] = {}
        if hosts_to_resolve:
            host_list = sorted(hosts_to_resolve)
            resolved_lists = await asyncio.gather(
                *(asyncio.to_thread(_resolve_host_all_ips_sync, h) for h in host_list),
                return_exceptions=True,
            )
            for h, r_ips in zip(host_list, resolved_lists):
                if isinstance(r_ips, list) and r_ips:
                    host_ips_map[h.lower()] = r_ips

        all_candidate_ips: list[str] = []
        for ips in host_ips_map.values():
            all_candidate_ips.extend(ips)
        for nlist in inbound_to_nodes.values():
            for nd in nlist:
                all_candidate_ips.extend(nd.get("all_ips") or [])

        geo_map = await batch_lookup_ip_geo(all_candidate_ips)
        updated_count = 0

        with get_db() as db:
            # 1) Update server_catalog
            for r in cat_rows:
                rid = int(r["id"])
                host_low = (r.get("host") or "").strip().lower()
                port = int(r.get("port") or 0)
                cc = (r.get("country_code") or "GL").strip().upper()
                remark_low = (r.get("raw_remark") or "").strip().lower()

                chosen_ip = ""
                chosen_city_en = ""
                chosen_city_fa = ""
                chosen_cc = cc

                # Check direct IP(s) first if NOT CDN/Anycast and NOT an intermediate relay country mismatch
                direct_ips = host_ips_map.get(host_low, [])
                for dip in direct_ips:
                    g = geo_map.get(dip)
                    if not g:
                        continue
                    if _is_cdn_or_anycast_isp(g.get("isp_org", ""), dip):
                        continue
                    g_cc = (g.get("country_code") or "").upper()
                    if cc in ("", "GL") or g_cc == cc:
                        chosen_ip = dip
                        chosen_city_en = g.get("city_en") or ""
                        chosen_city_fa = g.get("city_fa") or ""
                        if cc in ("", "GL") and g_cc in _COUNTRY_BY_CODE:
                            chosen_cc = g_cc
                        break

                # If behind CDN (Cloudflare/Fastly) or Iranian/Bridge tunnel, trace via PasarGuard inbound -> node IP!
                if not chosen_city_fa and pg_hosts:
                    matched_ib_tags: list[str] = []
                    for ph in pg_hosts:
                        ph_addr = str(ph.get("address") or "").strip().lower()
                        ph_port = safe_int(ph.get("port"))
                        ph_rem = str(ph.get("remark") or "").strip().lower()
                        ib_t = str(ph.get("inbound_tag") or "").strip()
                        if not ib_t:
                            continue
                        if ph_addr == host_low and (ph_port == port or ph_port == 0 or port == 0):
                            matched_ib_tags.insert(0, ib_t)
                        elif ph_addr == host_low or (remark_low and ph_rem and remark_low == ph_rem):
                            matched_ib_tags.append(ib_t)

                    candidate_nodes: list[tuple[str, dict]] = []
                    for ib_t in matched_ib_tags:
                        for nd in inbound_to_nodes.get(ib_t, []):
                            nip = nd.get("ip") or ""
                            if nip and nip in geo_map:
                                g = geo_map[nip]
                                if not _is_cdn_or_anycast_isp(g.get("isp_org", ""), nip):
                                    candidate_nodes.append((nip, g))

                    if candidate_nodes:
                        # Prefer upstream node matching the catalog row's target country_code
                        cc_matches = [(nip, g) for (nip, g) in candidate_nodes if (g.get("country_code") or "").upper() == cc]
                        pool = cc_matches if cc_matches else [(nip, g) for (nip, g) in candidate_nodes if (g.get("country_code") or "").upper() != "IR"] or candidate_nodes
                        pick_ip, pick_g = pool[rid % len(pool)] if len(pool) > 1 else pool[0]
                        chosen_ip = pick_ip
                        chosen_city_en = pick_g.get("city_en") or ""
                        chosen_city_fa = pick_g.get("city_fa") or ""
                        g_cc = (pick_g.get("country_code") or "").upper()
                        if cc in ("", "GL") and g_cc in _COUNTRY_BY_CODE:
                            chosen_cc = g_cc

                # Final fallback: ONLY use direct IP's city if its GeoIP country actually matches the server's target country_code!
                # Otherwise (Iranian relay tunnel / multi-hop bridge / Anycast CDN), use the real exit hub for that country.
                if not chosen_city_fa and direct_ips:
                    g0 = geo_map.get(direct_ips[0])
                    g0_cc = (g0.get("country_code") or "").upper() if g0 else ""
                    if g0 and not _is_cdn_or_anycast_isp(g0.get("isp_org", ""), direct_ips[0]) and (cc in ("", "GL") or g0_cc == cc):
                        chosen_ip = direct_ips[0]
                        chosen_city_en = g0.get("city_en") or ""
                        chosen_city_fa = g0.get("city_fa") or ""
                    elif cc in ANYCAST_COUNTRY_EXIT_HUB:
                        chosen_ip = direct_ips[0]
                        chosen_city_fa, chosen_city_en = ANYCAST_COUNTRY_EXIT_HUB[cc]
                elif not chosen_city_fa and cc in ANYCAST_COUNTRY_EXIT_HUB:
                    chosen_city_fa, chosen_city_en = ANYCAST_COUNTRY_EXIT_HUB[cc]

                if chosen_city_fa and (
                    chosen_city_fa != (r.get("city_fa") or "") or
                    chosen_city_en != (r.get("city_en") or "") or
                    chosen_ip != (r.get("resolved_ip") or "") or
                    chosen_cc != cc
                ):
                    db.execute(
                        "UPDATE server_catalog SET city_fa = ?, city_en = ?, resolved_ip = ?, country_code = ? WHERE id = ?",
                        (chosen_city_fa, chosen_city_en, chosen_ip, chosen_cc, rid),
                    )
                    updated_count += 1

            # 2) Update global_extra_links (Aether MASQUE / external VLESS / Sudoku)
            for gr in glob_rows:
                gid = int(gr["id"])
                cc = (gr.get("country_code") or "GL").strip().upper()
                proto, g_host = glob_parsed_hosts.get(gid, ("", ""))
                d_ips = host_ips_map.get(g_host.lower(), []) if g_host else []
                c_ip = d_ips[0] if d_ips else ""
                c_fa, c_en = "", ""
                if c_ip and c_ip in geo_map and proto != "aether" and not _is_cdn_or_anycast_isp(geo_map[c_ip].get("isp_org", ""), c_ip):
                    g = geo_map[c_ip]
                    if cc in ("", "GL") or (g.get("country_code") or "").upper() == cc:
                        c_en = g.get("city_en") or ""
                        c_fa = g.get("city_fa") or ""
                if not c_fa and cc in ANYCAST_COUNTRY_EXIT_HUB:
                    c_fa, c_en = ANYCAST_COUNTRY_EXIT_HUB[cc]
                if c_fa and (c_fa != (gr.get("city_fa") or "") or c_en != (gr.get("city_en") or "")):
                    db.execute(
                        "UPDATE global_extra_links SET city_fa = ?, city_en = ?, resolved_ip = ? WHERE id = ?",
                        (c_fa, c_en, c_ip, gid),
                    )
                    updated_count += 1

            # 3) Update ssh_servers
            for sr in ssh_rows:
                sid = int(sr["id"])
                cc = (sr.get("country_code") or "GL").strip().upper()
                s_host = (sr.get("host") or "").strip().lower()
                d_ips = host_ips_map.get(s_host, [])
                c_ip = d_ips[0] if d_ips else ""
                c_fa, c_en = "", ""
                if c_ip and c_ip in geo_map and not _is_cdn_or_anycast_isp(geo_map[c_ip].get("isp_org", ""), c_ip):
                    c_en = geo_map[c_ip].get("city_en") or ""
                    c_fa = geo_map[c_ip].get("city_fa") or ""
                if not c_fa and cc in ANYCAST_COUNTRY_EXIT_HUB:
                    c_fa, c_en = ANYCAST_COUNTRY_EXIT_HUB[cc]
                if c_fa and (c_fa != (sr.get("city_fa") or "") or c_en != (sr.get("city_en") or "")):
                    db.execute(
                        "UPDATE ssh_servers SET city_fa = ?, city_en = ?, resolved_ip = ? WHERE id = ?",
                        (c_fa, c_en, c_ip, sid),
                    )
                    updated_count += 1

            if updated_count > 0:
                bump_global_servers_rev()
                db.commit()

        return updated_count


class ClientGeoIpBatchReq(BaseModel):
    hosts: list[str] = []


@app.post("/api/v1/client/geoip-cities")
async def client_lookup_geoip_cities(req: ClientGeoIpBatchReq):
    """Allows Windows & Android clients to resolve real IP cities for custom/external links via cached server GeoIP."""
    clean_hosts: list[str] = []
    for h in (req.hosts or [])[:50]:
        s = (h or "").strip().strip("[]").lower()
        if s and len(s) <= 180 and s not in clean_hosts:
            clean_hosts.append(s)
    if not clean_hosts:
        return {"ok": True, "cities": {}}

    resolved_lists = await asyncio.gather(
        *(asyncio.to_thread(_resolve_host_all_ips_sync, h) for h in clean_hosts),
        return_exceptions=True,
    )
    host_to_ip: dict[str, str] = {}
    ips_batch: list[str] = []
    for h, r_ips in zip(clean_hosts, resolved_lists):
        if isinstance(r_ips, list) and r_ips:
            host_to_ip[h] = r_ips[0]
            ips_batch.append(r_ips[0])

    geo_map = await batch_lookup_ip_geo(ips_batch)
    out: dict[str, dict] = {}
    for h, ip_s in host_to_ip.items():
        g = geo_map.get(ip_s)
        if g and (g.get("city_fa") or g.get("city_en")):
            out[h] = {
                "ip": ip_s,
                "country_code": g.get("country_code") or "",
                "city_fa": g.get("city_fa") or "",
                "city_en": g.get("city_en") or "",
            }
    return {"ok": True, "cities": out}

async def _fetch_live_pg_and_cache(account_id: int, pg_username: str, sub_url: str) -> tuple[Optional[dict], list[str]]:
    if sub_url and (sub_url.startswith("http://") or sub_url.startswith("https://") or sub_url.startswith("/sub/")):
        pg_user, pre_links = await asyncio.gather(
            pg.get_user(pg_username),
            pg.fetch_links_for_pg_user({}, sub_url),
        )
        if not pg_user:
            return None, []
        links = pre_links or await pg.fetch_links_for_pg_user(pg_user, sub_url)
    else:
        pg_user = await pg.get_user(pg_username)
        if not pg_user:
            return None, []
        links = await pg.fetch_links_for_pg_user(pg_user, sub_url)

    if links:
        now = int(time.time())
        pg_summary = {
            "status": str(pg_user.get("status") or "active"),
            "used_traffic": safe_int(pg_user.get("used_traffic")),
            "data_limit": safe_int(pg_user.get("data_limit")),
            "expire": parse_pg_expire_unix(pg_user.get("expire")),
        }
        with get_db() as db:
            db.execute(
                "UPDATE accounts SET cached_links_json = ?, cached_pg_json = ?, cached_at = ? WHERE id = ?",
                (json.dumps(links, ensure_ascii=False), json.dumps(pg_summary), now, account_id),
            )
            if shop_identity.enabled():
                shop_identity.usage_events(db,account_id,pg_summary)
            db.commit()
    return pg_user, links

async def _refresh_account_cache_bg(account_id: int, pg_username: str, sub_url: str):
    try:
        await asyncio.wait_for(_fetch_live_pg_and_cache(account_id, pg_username, sub_url), timeout=10.0)
    except Exception:
        pass

def compute_owner_quota_breakdown(db: sqlite3.Connection, owner_row: sqlite3.Row, pg_used_bytes: int, pg_total_bytes: int) -> dict:
    agg = db.execute(
        """SELECT COALESCE(SUM(sub_quota_bytes), 0) AS sq,
                  COALESCE(SUM(sub_used_bytes), 0) AS su,
                  COUNT(*) AS sc
           FROM accounts WHERE parent_account_id = ?""",
        (owner_row["id"],)
    ).fetchone()
    sum_sub_quota = max(0, int(agg["sq"] or 0))
    sum_sub_used = max(0, int(agg["su"] or 0))
    sub_count = int(agg["sc"] or 0)
    deleted_sub_used = max(0, int(owner_row["deleted_sub_used_bytes"] or 0))
    ext_used = max(0, int(owner_row["ext_used_bytes"] or 0)) if "ext_used_bytes" in owner_row.keys() else 0
    deducted_pg = max(0, int(owner_row["ssh_pg_deducted_bytes"] or 0)) if "ssh_pg_deducted_bytes" in owner_row.keys() else 0
    effective_pg_total = (pg_total_bytes + deducted_pg) if pg_total_bytes > 0 else 0
    combined_used = pg_used_bytes + ext_used + deducted_pg

    owner_personal_used = max(0, combined_used - sum_sub_used - deleted_sub_used)
    if effective_pg_total > 0:
        owner_effective_total = max(0, effective_pg_total - sum_sub_quota - deleted_sub_used)
        max_allocatable_new = max(0, effective_pg_total - sum_sub_quota - deleted_sub_used - owner_personal_used)
    else:
        owner_effective_total = 0
        max_allocatable_new = 0

    return {
        "sub_count": sub_count,
        "max_sub_users": max(0, safe_int(owner_row["max_sub_users"]) if owner_row["max_sub_users"] is not None else 3),
        "sum_sub_quota": sum_sub_quota,
        "sum_sub_used": sum_sub_used,
        "deleted_sub_used": deleted_sub_used,
        "owner_personal_used": owner_personal_used,
        "owner_effective_total": owner_effective_total,
        "max_allocatable_new": max_allocatable_new,
        "raw_plan_used": combined_used,
        "raw_plan_total": effective_pg_total,
    }

async def build_sync_response(
    account: sqlite3.Row,
    session_token: str,
    device_id: str,
    force_fresh: bool = False,
    prefer_fast_cache: bool = False,
) -> dict:
    now = int(time.time())
    is_sub = bool(account["parent_account_id"])
    root_acc = account
    if is_sub:
        with get_db() as db:
            parent_row = db.execute("SELECT * FROM accounts WHERE id = ?", (account["parent_account_id"],)).fetchone()
            if not parent_row or parent_row["is_blocked"]:
                raise HTTPException(status_code=403, detail="اشتراک اصلی مسدود یا حذف شده است / Parent subscription suspended")
            root_acc = parent_row

    cached_links: list[str] = []
    cached_pg: dict = {}
    cached_at = 0
    try:
        cached_links = json.loads(root_acc["cached_links_json"] or "[]")
        cached_pg = json.loads(root_acc["cached_pg_json"] or "{}")
        cached_at = int(root_acc["cached_at"] or 0)
    except Exception:
        cached_links, cached_pg, cached_at = [], {}, 0

    pg_user: Optional[dict] = None
    raw_links: list[str] = []
    cache_ttl = 1800 if prefer_fast_cache else 25

    # Instant path (< 25ms!): serve local cache immediately for login or warm sync, refreshing PasarGuard in background
    if not force_fresh and cached_links and cached_pg and (now - cached_at) < cache_ttl:
        pg_user = cached_pg
        raw_links = cached_links
        if (now - cached_at) >= 8:
            asyncio.create_task(_refresh_account_cache_bg(root_acc["id"], root_acc["pg_username"], root_acc["sub_url"]))
    else:
        try:
            live_user, live_links = await asyncio.wait_for(
                _fetch_live_pg_and_cache(root_acc["id"], root_acc["pg_username"], root_acc["sub_url"]),
                timeout=6.8,
            )
            if live_user is None and not cached_links:
                raise HTTPException(status_code=404, detail="اشتراک پاسارگارد یافت نشد / PasarGuard user not found")
            pg_user = live_user or cached_pg
            raw_links = live_links or cached_links
        except HTTPException:
            if cached_links and cached_pg:
                pg_user = cached_pg
                raw_links = cached_links
            else:
                raise
        except Exception:
            if cached_links and cached_pg:
                pg_user = cached_pg
                raw_links = cached_links
            else:
                raise HTTPException(
                    status_code=503,
                    detail="پاسخ پنل پاسارگارد با تأخیر مواجه شد؛ لطفاً چند ثانیه دیگر تلاش کنید / PasarGuard panel timeout, please retry",
                )

    ordered_entries: list[tuple[int, int, int, str, dict]] = []
    passthrough_entries: list[tuple[int, str, dict]] = []
    parsed_batch, ep_counts = parse_share_links_batch(raw_links)
    claimed_sync_ids: set[int] = set()

    with get_db() as db:
        for idx, lnk, info in parsed_batch:
            if info is None:
                passthrough_entries.append((idx, lnk, {}))
                continue
            if info["is_dummy"]:
                continue

            cat_row = match_or_register_catalog_row(db, info, claimed_ids=claimed_sync_ids, ep_counts=ep_counts)
            if not cat_row["is_enabled"]:
                continue

            cc = (cat_row["country_code"] or "GL").strip().upper()
            if cc not in _COUNTRY_BY_CODE:
                cc = "GL"
            name_fa = (cat_row["custom_name_fa"] or "").strip()
            name_en = (cat_row["custom_name_en"] or "").strip()
            city_fa = (cat_row["city_fa"] or "").strip() if "city_fa" in cat_row.keys() else ""
            city_en = (cat_row["city_en"] or "").strip() if "city_en" in cat_row.keys() else ""
            resolved_ip = (cat_row["resolved_ip"] or "").strip() if "resolved_ip" in cat_row.keys() else ""

            fallback_label = name_fa or city_fa or name_en or city_en or _COUNTRY_BY_CODE[cc]["fa"]
            rewritten = rewrite_share_link_remark(lnk, f"{iso_to_flag_emoji(cc)} {fallback_label}")

            cat_mult = round(float(cat_row["traffic_multiplier"] or 1.0), 2) if "traffic_multiplier" in cat_row.keys() else 1.0
            cat_ipv6 = bool(int(cat_row["is_ipv6"] or 0)) if "is_ipv6" in cat_row.keys() else False
            if cat_ipv6:
                if name_fa and "ipv6" not in name_fa.lower():
                    name_fa = f"{name_fa} IPv6"
                if name_en and "ipv6" not in name_en.lower():
                    name_en = f"{name_en} IPv6"
                if "ipv6" not in fallback_label.lower():
                    fallback_label = f"{fallback_label} IPv6"
                    rewritten = rewrite_share_link_remark(lnk, f"{iso_to_flag_emoji(cc)} {fallback_label}")
            meta = {
                "server_key": cat_row["server_key"],
                "host": info["host"],
                "port": info["port"],
                "protocol": info["protocol"],
                "country_code": cc,
                "name_fa": name_fa,
                "name_en": name_en,
                "city_fa": city_fa,
                "city_en": city_en,
                "resolved_ip": resolved_ip,
                "traffic_multiplier": cat_mult,
                "is_ipv6": cat_ipv6,
            }
            ordered_entries.append((int(cat_row["sort_order"] or 100), int(cat_row["id"]), idx, rewritten, meta))

        ordered_entries.sort(key=lambda t: (t[0], t[1], t[2]))
        final_links = [t[3] for t in ordered_entries] + [p[1] for p in passthrough_entries]
        final_meta = [t[4] for t in ordered_entries] + [p[2] for p in passthrough_entries]

        # Append admin-managed Global Extra Links (e.g. sudoku://, external vless://) ONLY if account is active & has quota left
        pg_st_low = str(pg_user.get("status") or "active").strip().lower()
        ext_used_chk = max(0, int(root_acc["ext_used_bytes"] or 0)) if "ext_used_bytes" in root_acc.keys() else 0
        pg_lim_chk = safe_int(pg_user.get("data_limit"))
        pg_used_chk = safe_int(pg_user.get("used_traffic"))
        pg_exp_chk = parse_pg_expire_unix(pg_user.get("expire"))
        quota_exhausted = (pg_lim_chk > 0 and (pg_used_chk + ext_used_chk) >= pg_lim_chk)
        time_expired = (pg_exp_chk > 0 and pg_exp_chk <= now)
        if pg_st_low in ("active", "on_hold", "") and not quota_exhausted and not time_expired:
            g_rows = db.execute(
                "SELECT * FROM global_extra_links WHERE is_enabled = 1 ORDER BY sort_order ASC, id ASC"
            ).fetchall()
            for gr in g_rows:
                g_uri = (gr["raw_uri"] or "").strip()
                if not g_uri:
                    continue
                g_cc = (gr["country_code"] or "GL").strip().upper()
                if g_cc not in _COUNTRY_BY_CODE:
                    g_cc = "GL"
                g_fa = (gr["custom_name_fa"] or "").strip()
                g_en = (gr["custom_name_en"] or "").strip()
                g_city_fa = (gr["city_fa"] or "").strip() if "city_fa" in gr.keys() else ""
                g_city_en = (gr["city_en"] or "").strip() if "city_en" in gr.keys() else ""
                g_res_ip = (gr["resolved_ip"] or "").strip() if "resolved_ip" in gr.keys() else ""
                if not g_city_fa and g_cc in ANYCAST_COUNTRY_EXIT_HUB:
                    g_city_fa, g_city_en = ANYCAST_COUNTRY_EXIT_HUB[g_cc]
                g_label = g_fa or g_city_fa or g_en or g_city_en or _COUNTRY_BY_CODE[g_cc]["fa"]
                g_proto = g_uri.split("://", 1)[0].lower() if "://" in g_uri else "custom"
                g_rewritten = rewrite_share_link_remark(g_uri, f"{iso_to_flag_emoji(g_cc)} {g_label}")
                final_links.append(g_rewritten)
                g_mult = round(float(gr["traffic_multiplier"] or 1.0), 2) if "traffic_multiplier" in gr.keys() else 1.0
                final_meta.append({
                    "server_key": f"global_{gr['id']}",
                    "host": "",
                    "port": 0,
                    "protocol": g_proto,
                    "country_code": g_cc,
                    "name_fa": g_fa,
                    "name_en": g_en,
                    "city_fa": g_city_fa,
                    "city_en": g_city_en,
                    "resolved_ip": g_res_ip,
                    "traffic_multiplier": g_mult,
                })

            # Append admin-managed SSH Servers (Direct + WebSocket/TLS) personalized per-user for quota accounting
            ssh_rows = db.execute(
                "SELECT * FROM ssh_servers WHERE is_enabled = 1 ORDER BY sort_order ASC, id ASC"
            ).fetchall()
            for sr in ssh_rows:
                s_host = (sr["host"] or "").strip()
                if not s_host:
                    continue
                s_cc = (sr["country_code"] or "GL").strip().upper()
                if s_cc not in _COUNTRY_BY_CODE:
                    s_cc = "GL"
                s_fa = (sr["name_fa"] or "").strip()
                s_en = (sr["name_en"] or "").strip()
                s_city_fa = (sr["city_fa"] or "").strip() if "city_fa" in sr.keys() else ""
                s_city_en = (sr["city_en"] or "").strip() if "city_en" in sr.keys() else ""
                s_res_ip = (sr["resolved_ip"] or "").strip() if "resolved_ip" in sr.keys() else ""
                s_label = s_fa or s_city_fa or s_en or s_city_en or f"SSH {_COUNTRY_BY_CODE[s_cc]['fa']}"
                s_uri = build_ssh_share_uri(sr, int(account["id"]), s_label, s_cc)
                final_links.append(s_uri)
                s_mult = round(float(sr["traffic_multiplier"] or 1.0), 2) if "traffic_multiplier" in sr.keys() else 1.0
                final_meta.append({
                    "server_key": f"ssh_{sr['id']}",
                    "host": s_host,
                    "port": int(sr["port"] or 2222),
                    "protocol": "ssh",
                    "country_code": s_cc,
                    "name_fa": s_fa,
                    "name_en": s_en,
                    "city_fa": s_city_fa,
                    "city_en": s_city_en,
                    "resolved_ip": s_res_ip,
                    "traffic_multiplier": s_mult,
                })

        servers_rev = get_servers_rev(db)
        try:
            g_rev = int(db.execute("SELECT COALESCE(MAX(created_at), 0) FROM global_extra_links").fetchone()[0] or 0)
            s_rev = int(db.execute("SELECT COALESCE(MAX(created_at), 0) FROM ssh_servers").fetchone()[0] or 0)
            servers_rev = max(servers_rev, g_rev, s_rev)
        except Exception:
            pass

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

    pg_raw_used = safe_int(pg_user.get("used_traffic"))
    pg_raw_total = safe_int(pg_user.get("data_limit"))
    pg_expire = parse_pg_expire_unix(pg_user.get("expire"))
    eff_pg_status = str(pg_user.get("status") or "active").strip().lower()
    if eff_pg_status in ("active", "on_hold", ""):
        if time_expired:
            eff_pg_status = "expired"
        elif quota_exhausted:
            eff_pg_status = "limited"

    with get_db() as db:
        fresh_acc = db.execute("SELECT * FROM accounts WHERE id = ?", (account["id"],)).fetchone() or account
        if is_sub:
            sub_u = max(0, int(fresh_acc["sub_used_bytes"] or 0))
            sub_q = max(0, int(fresh_acc["sub_quota_bytes"] or 0))
            sub_st = "limited" if (eff_pg_status == "active" and sub_q > 0 and sub_u >= sub_q) else eff_pg_status
            acc_payload = {
                "app_username": fresh_acc["app_username"] or "subuser",
                "pg_username": root_acc["pg_username"],
                "status": sub_st,
                "used_bytes": sub_u,
                "total_bytes": sub_q,
                "expire_unix": pg_expire,
                "max_devices": 1,
                "is_sub_user": True,
                "can_manage_sub_users": False,
                "max_sub_users": 0,
                "active_sub_users_count": 0,
                "allocated_to_subs_bytes": 0,
                "deleted_subs_used_bytes": 0,
                "raw_plan_total_bytes": sub_q,
                "raw_plan_used_bytes": sub_u,
                "adblock_enabled": bool(fresh_acc["adblock_enabled"]),
                "family_safe_enabled": bool(fresh_acc["family_safe_enabled"]),
                "sub_url": "",
            }
        else:
            q_info = compute_owner_quota_breakdown(db, fresh_acc, pg_raw_used, pg_raw_total)
            acc_payload = {
                "app_username": fresh_acc["app_username"] or fresh_acc["pg_username"],
                "pg_username": fresh_acc["pg_username"],
                "status": eff_pg_status,
                "used_bytes": q_info["owner_personal_used"],
                "total_bytes": q_info["owner_effective_total"],
                "expire_unix": pg_expire,
                "max_devices": safe_int(fresh_acc["max_devices"]) or 3,
                "is_sub_user": False,
                "can_manage_sub_users": True,
                "max_sub_users": q_info["max_sub_users"],
                "active_sub_users_count": q_info["sub_count"],
                "allocated_to_subs_bytes": q_info["sum_sub_quota"],
                "deleted_subs_used_bytes": q_info["deleted_sub_used"],
                "raw_plan_total_bytes": pg_raw_total,
                "raw_plan_used_bytes": pg_raw_used,
                "adblock_enabled": bool(fresh_acc["adblock_enabled"]),
                "family_safe_enabled": bool(fresh_acc["family_safe_enabled"]),
                "sub_url": str(fresh_acc["sub_url"] or ""),
            }

    return {
        "session_token": session_token,
        "account": acc_payload,
        "encrypted_payload": encrypted_blob,
        "servers_rev": servers_rev,
        "announcements": [dict(r) for r in ann_rows]
    }

# ==================== CLIENT AUTH & SYNC ENDPOINTS ====================

class LoginRequest(BaseModel):
    username: str
    password: str
    device_id: str
    device_code: str = ""
    device_name: str = ""
    device_model: str = ""
    os_version: str = ""
    app_version: str = ""
    app_version_code: int = 0
    platform: str = "windows"

@app.post("/api/v1/auth/login")
async def auth_login(req: LoginRequest, request: Request):
    uname = req.username.strip().lower()
    cip = extract_client_ip(request)
    by_ticket = uname == ":telegram:"
    with get_db() as db:
        acc = shop_identity.redeem(db, req.password, req.device_id) if by_ticket else db.execute("SELECT * FROM accounts WHERE LOWER(app_username) = ?", (uname,)).fetchone()
    if not acc:
        raise HTTPException(status_code=401, detail="نام کاربری یا رمز عبور اشتباه است / Invalid username or password")
    pw_ok = by_ticket or await asyncio.to_thread(verify_password, req.password, acc["password_hash"])
    if not pw_ok:
        raise HTTPException(status_code=401, detail="نام کاربری یا رمز عبور اشتباه است / Invalid username or password")
    with get_db() as db:
        acc = db.execute("SELECT * FROM accounts WHERE id = ?", (acc["id"],)).fetchone() or acc
        first_device = not db.execute("SELECT 1 FROM devices WHERE account_id=? AND device_id=?",(acc["id"],req.device_id)).fetchone()
        token = issue_device_session(
            db, acc, req.device_id, req.device_name, req.platform,
            device_code=req.device_code, device_model=req.device_model,
            os_version=req.os_version, app_version=req.app_version,
            app_version_code=req.app_version_code, client_ip=cip
        )
        if first_device and shop_identity.enabled():
            shop_identity.record_event(db,acc["id"],"login",secrets.token_hex(12))
    return await build_sync_response(acc, token, req.device_id, prefer_fast_cache=True)

class CheckUsernameRequest(BaseModel):
    username: str

@app.post("/api/v1/auth/check-username")
async def auth_check_username(req: CheckUsernameRequest):
    uname = req.username.strip().lower()
    if len(uname) < 3:
        raise HTTPException(status_code=400, detail="نام کاربری باید حداقل ۳ کاراکتر باشد / Username must be at least 3 characters")
    with get_db() as db:
        dup = db.execute("SELECT id FROM accounts WHERE LOWER(app_username) = ?", (uname,)).fetchone()
        if dup:
            raise HTTPException(status_code=409, detail="این نام کاربری قبلاً انتخاب شده است؛ نام دیگری وارد کنید / Username already taken")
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
                "message_fa": "لینک اشتراک تایید شد! اکنون یک نام کاربری و رمز عبور دلخواه بسازید تا لینک شما قفل و محافظت شود.",
                "message_en": "Subscription verified! Please create a username and password to bind and protect your account."
            }
        masked = acc["app_username"][:2] + "***" if len(acc["app_username"]) > 2 else "***"
        return {
            "action": "REQUIRE_CREDENTIALS",
            "hint_username": masked,
            "message_fa": f"این لینک اشتراک قبلاً به نام کاربری ({masked}) متصل شده است. لطفاً نام کاربری و رمز عبور خود را وارد کنید.",
            "message_en": f"This subscription is bound to ({masked}). Enter your username and password to sign in."
        }

class SubCompleteRequest(BaseModel):
    sub_url: str
    mode: str  # "register" or "unlock"
    username: str
    password: str
    device_id: str
    device_code: str = ""
    device_name: str = ""
    device_model: str = ""
    os_version: str = ""
    app_version: str = ""
    app_version_code: int = 0
    platform: str = "windows"

@app.post("/api/v1/auth/sub/complete")
async def auth_sub_complete(req: SubCompleteRequest, request: Request):
    uname = req.username.strip().lower()
    if len(uname) < 3 or len(req.password) < 4:
        raise HTTPException(status_code=400, detail="نام کاربری حداقل ۳ کاراکتر و رمز حداقل ۴ کاراکتر باشد / Username >= 3 & Password >= 4 chars")

    # Support dedicated SVPN-XXXX-XXXX panel links/codes seamlessly if pasted into Step 2
    raw_link = req.sub_url.strip()
    if re.search(r"SVPN-[A-Z0-9]{4}-[A-Z0-9]{4}", raw_link, re.IGNORECASE):
        return await auth_code(CodeAuthRequest(
            code_or_link=raw_link,
            username=req.username,
            password=req.password,
            device_id=req.device_id,
            device_code=req.device_code,
            device_name=req.device_name,
            device_model=req.device_model,
            os_version=req.os_version,
            app_version=req.app_version,
            app_version_code=req.app_version_code,
            platform=req.platform,
        ), request)

    pg_username, canonical_url, _ = await pg.resolve_sub_url(raw_link)
    now = int(time.time())
    cip = extract_client_ip(request)

    with get_db() as db:
        acc = db.execute("SELECT * FROM accounts WHERE pg_username = ?", (pg_username,)).fetchone()

        if req.mode == "register":
            if acc and acc["password_hash"] and acc["app_username"]:
                if acc["app_username"].lower() == uname and verify_password(req.password, acc["password_hash"]):
                    db.execute("UPDATE accounts SET sub_url = ? WHERE id = ?", (canonical_url, acc["id"]))
                    db.commit()
                    token = issue_device_session(
                        db, acc, req.device_id, req.device_name, req.platform,
                        device_code=req.device_code, device_model=req.device_model,
                        os_version=req.os_version, app_version=req.app_version,
                        app_version_code=req.app_version_code, client_ip=cip
                    )
                    return await build_sync_response(acc, token, req.device_id)
                raise HTTPException(status_code=409, detail="این لینک اشتراک قبلاً ثبت شده است؛ لطفاً از بخش «ورود» وارد شوید / Subscription already registered; please Sign In")
            dup = db.execute("SELECT id FROM accounts WHERE LOWER(app_username) = ? AND pg_username != ?", (uname, pg_username)).fetchone()
            if dup:
                raise HTTPException(status_code=409, detail="این نام کاربری قبلاً انتخاب شده است / Username already taken")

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
                raise HTTPException(status_code=401, detail="نام کاربری یا رمز عبور اشتباه است / Incorrect credentials for this subscription")
            db.execute("UPDATE accounts SET sub_url = ? WHERE id = ?", (canonical_url, acc["id"]))
            db.commit()

        token = issue_device_session(
            db, acc, req.device_id, req.device_name, req.platform,
            device_code=req.device_code, device_model=req.device_model,
            os_version=req.os_version, app_version=req.app_version,
            app_version_code=req.app_version_code, client_ip=cip
        )

    return await build_sync_response(acc, token, req.device_id)

class CodeAuthRequest(BaseModel):
    code_or_link: str
    username: Optional[str] = None
    password: Optional[str] = None
    device_id: str
    device_code: str = ""
    device_name: str = ""
    device_model: str = ""
    os_version: str = ""
    app_version: str = ""
    app_version_code: int = 0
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
async def auth_code(req: CodeAuthRequest, request: Request):
    code = extract_svpn_code(req.code_or_link)
    cip = extract_client_ip(request)
    with get_db() as db:
        acc = db.execute("SELECT * FROM accounts WHERE access_code = ?", (code,)).fetchone()
        if not acc:
            raise HTTPException(status_code=404, detail="کد یا لینک اختصاصی معتبر نیست / Invalid dedicated access code")

        has_creds = bool(acc["app_username"] and acc["password_hash"])

        if not has_creds and ((req.username and req.password) or not acc["allow_direct_code"]):
            # Bind chosen username & password on first code login / sign-up
            if not req.username or not req.password:
                return {
                    "action": "CREATE_CREDENTIALS",
                    "code": code,
                    "pg_username": acc["pg_username"],
                    "message_fa": "کد اختصاصی تایید شد! لطفاً یک نام کاربری و رمز عبور دائمی برای حساب خود بسازید.",
                    "message_en": "Access code verified! Create a username and password for future logins."
                }
            uname = req.username.strip().lower()
            if len(uname) < 3 or len(req.password) < 4:
                raise HTTPException(status_code=400, detail="نام کاربری حداقل ۳ و رمز حداقل ۴ کاراکتر باشد")
            dup = db.execute("SELECT id FROM accounts WHERE LOWER(app_username) = ? AND id != ?", (uname, acc["id"])).fetchone()
            if dup:
                raise HTTPException(status_code=409, detail="این نام کاربری قبلاً ثبت شده است / Username already taken")
            db.execute(
                "UPDATE accounts SET app_username = ?, password_hash = ? WHERE id = ?",
                (uname, hash_password(req.password), acc["id"])
            )
            db.commit()
            acc = db.execute("SELECT * FROM accounts WHERE id = ?", (acc["id"],)).fetchone()

        token = issue_device_session(
            db, acc, req.device_id, req.device_name, req.platform,
            device_code=req.device_code, device_model=req.device_model,
            os_version=req.os_version, app_version=req.app_version,
            app_version_code=req.app_version_code, client_ip=cip
        )

    return await build_sync_response(acc, token, req.device_id, prefer_fast_cache=True)

def _refresh_device_telemetry_row(
    db: sqlite3.Connection,
    dev: sqlite3.Row,
    dev_id: str,
    x_device_code: Optional[str],
    x_device_model: Optional[str],
    x_os_version: Optional[str],
    x_app_version: Optional[str],
    x_app_build: Optional[str],
    client_ip: str,
) -> str:
    now_ts = int(time.time())
    effective_dev_id = dev["device_id"]
    if dev_id and dev["device_id"] != dev_id:
        db.execute(
            "DELETE FROM devices WHERE account_id = ? AND device_id = ? AND id != ?",
            (dev["account_id"], dev_id, dev["id"])
        )
        effective_dev_id = dev_id

    h_code = normalize_device_code(x_device_code, dev["platform"], "")
    if h_code:
        # Remove any pending whitelist placeholder for this exact code on the same account
        db.execute(
            "DELETE FROM devices WHERE account_id = ? AND UPPER(device_code) = ? AND id != ? AND session_token LIKE 'WL_PENDING_%'",
            (dev["account_id"], h_code, dev["id"])
        )
    final_code = h_code or dev["device_code"] or synthesize_device_code(dev["platform"], effective_dev_id)
    h_model = decode_header_str(x_device_model, 120)
    final_model = h_model or dev["device_model"] or dev["device_name"]
    h_os = decode_header_str(x_os_version, 100)
    final_os = h_os or dev["os_version"]
    h_ver = decode_header_str(x_app_version, 32)
    final_ver = h_ver or dev["app_version"]
    h_build = max(0, safe_int(x_app_build))
    final_build = h_build if h_build > 0 else int(dev["app_version_code"] or 0)
    final_ip = (client_ip or "").strip()[:64] or dev["last_ip"]
    final_created = int(dev["created_at"] or 0) or now_ts

    db.execute(
        """UPDATE devices
           SET device_id = ?, device_code = ?, device_model = ?, os_version = ?,
               app_version = ?, app_version_code = ?, last_ip = ?, created_at = ?, last_seen_at = ?
           WHERE id = ?""",
        (
            effective_dev_id, final_code, final_model, final_os,
            final_ver, final_build, final_ip, final_created, now_ts, dev["id"]
        )
    )
    # Keep device entry present in persistent usage_device_ledger
    db.execute(
        """INSERT INTO usage_device_ledger (account_id, device_code, platform, device_model, os_version, last_active_at)
           VALUES (?, ?, ?, ?, ?, ?)
           ON CONFLICT(account_id, device_code) DO UPDATE SET
               platform = excluded.platform,
               device_model = CASE WHEN excluded.device_model != '' THEN excluded.device_model ELSE usage_device_ledger.device_model END,
               os_version = CASE WHEN excluded.os_version != '' THEN excluded.os_version ELSE usage_device_ledger.os_version END,
               last_active_at = excluded.last_active_at""",
        (dev["account_id"], final_code, dev["platform"], final_model, final_os, now_ts)
    )
    return effective_dev_id

def _canonicalize_single_server_key(db: sqlite3.Connection, raw_sk: Optional[str]) -> str:
    sk = (raw_sk or "").strip()[:180]
    if not sk or sk.startswith("global_") or sk.startswith("ssh_"):
        return sk
    exact = db.execute("SELECT server_key FROM server_catalog WHERE server_key = ? LIMIT 1", (sk,)).fetchone()
    if exact:
        return exact["server_key"]
    base_sk = sk.split("?", 1)[0].strip()
    if base_sk:
        pref = db.execute(
            "SELECT server_key FROM server_catalog WHERE LOWER(server_key) = LOWER(?) OR LOWER(server_key) LIKE LOWER(?) || '?%' ORDER BY is_enabled DESC, sort_order ASC, id ASC LIMIT 1",
            (base_sk, base_sk),
        ).fetchone()
        if pref:
            return pref["server_key"]
    return sk


def _resolve_device_isp_for_telemetry(
    db: sqlite3.Connection,
    x_isp_id: Optional[str],
    x_radar_hash: Optional[str],
    client_ip: str = "",
    dev: Optional[sqlite3.Row] = None,
) -> str:
    cat = internet_provider_catalog()
    cand = (x_isp_id or "").strip().lower()
    if cand in cat:
        return cand
    rhash = (x_radar_hash or "").strip()[:64]
    if len(rhash) >= 12:
        arow = db.execute("SELECT isp_id FROM isp_active_links WHERE reporter_hash = ? LIMIT 1", (rhash,)).fetchone()
        if arow and (arow["isp_id"] or "") in cat:
            return arow["isp_id"]
    for ip_cand in (client_ip, (dev["last_ip"] if dev is not None and "last_ip" in dev.keys() else "") or ""):
        if ip_cand:
            resolved = _resolve_isp_for_ip_sync(ip_cand)
            if resolved in cat:
                return resolved
    return ""


def _record_device_traffic_delta(
    db: sqlite3.Connection,
    dev: sqlite3.Row,
    acc: sqlite3.Row,
    x_device_code: Optional[str],
    x_device_model: Optional[str],
    x_os_version: Optional[str],
    x_traffic_down: Optional[str],
    x_traffic_up: Optional[str],
    x_traffic_sec: Optional[str],
    x_traffic_batch: Optional[str],
    x_active_server_key: Optional[str] = None,
    x_isp_id: Optional[str] = None,
    x_radar_hash: Optional[str] = None,
    client_ip: str = "",
) -> int:
    down_d = max(0, min(safe_int(x_traffic_down), 50_000_000_000))
    up_d = max(0, min(safe_int(x_traffic_up), 50_000_000_000))
    sec_d = max(0, min(safe_int(x_traffic_sec), 86400))
    if down_d <= 0 and up_d <= 0 and sec_d <= 0:
        return 0

    batch_id = (x_traffic_batch or "").strip()[:64]
    if batch_id and batch_id == (dev["last_batch_id"] or ""):
        return 0
    if batch_id:
        db.execute("UPDATE devices SET last_batch_id = ? WHERE id = ?", (batch_id, dev["id"]))

    now_ts = int(time.time())
    plat = (dev["platform"] or "windows").lower()
    dev_code = normalize_device_code(x_device_code, plat, "") or dev["device_code"] or synthesize_device_code(plat, dev["device_id"])
    dev_model = decode_header_str(x_device_model, 120) or dev["device_model"] or dev["device_name"]
    os_ver = decode_header_str(x_os_version, 100) or dev["os_version"]

    db.execute(
        """INSERT INTO usage_device_ledger
           (account_id, device_code, platform, device_model, os_version, down_bytes, up_bytes, connected_seconds, last_active_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
           ON CONFLICT(account_id, device_code) DO UPDATE SET
               platform = excluded.platform,
               device_model = CASE WHEN excluded.device_model != '' THEN excluded.device_model ELSE usage_device_ledger.device_model END,
               os_version = CASE WHEN excluded.os_version != '' THEN excluded.os_version ELSE usage_device_ledger.os_version END,
               down_bytes = usage_device_ledger.down_bytes + excluded.down_bytes,
               up_bytes = usage_device_ledger.up_bytes + excluded.up_bytes,
               connected_seconds = usage_device_ledger.connected_seconds + excluded.connected_seconds,
               last_active_at = excluded.last_active_at""",
        (acc["id"], dev_code, plat, dev_model, os_ver, down_d, up_d, sec_d, now_ts)
    )

    day_key = datetime.fromtimestamp(now_ts, tz=timezone.utc).strftime("%Y-%m-%d")
    db.execute(
        """INSERT INTO usage_daily_buckets (account_id, day_key, platform, down_bytes, up_bytes, connected_seconds)
           VALUES (?, ?, ?, ?, ?, ?)
           ON CONFLICT(account_id, day_key, platform) DO UPDATE SET
               down_bytes = usage_daily_buckets.down_bytes + excluded.down_bytes,
               up_bytes = usage_daily_buckets.up_bytes + excluded.up_bytes,
               connected_seconds = usage_daily_buckets.connected_seconds + excluded.connected_seconds""",
        (acc["id"], day_key, plat, down_d, up_d, sec_d)
    )

    raw_delta = down_d + up_d
    sk = _canonicalize_single_server_key(db, x_active_server_key)
    if raw_delta <= 0:
        if sec_d > 0 and sk.startswith("global_"):
            try:
                gid_idle = int(sk[7:])
                db.execute(
                    "UPDATE global_extra_links SET connected_seconds = COALESCE(connected_seconds, 0) + ?, last_active_at = ? WHERE id = ?",
                    (sec_d, now_ts, gid_idle),
                )
            except Exception:
                pass
        return 0

    mult = 1.0
    is_global = sk.startswith("global_")
    gid = 0
    is_static_ssh = False
    deduct_ssh_pg = False
    ssh_sid = 0

    if is_global:
        try:
            gid = int(sk[7:])
            grow = db.execute("SELECT traffic_multiplier FROM global_extra_links WHERE id = ?", (gid,)).fetchone()
            if grow and "traffic_multiplier" in grow.keys() and grow["traffic_multiplier"] is not None:
                mult = max(0.0, min(20.0, float(grow["traffic_multiplier"])))
        except Exception:
            mult = 1.0
    elif sk.startswith("ssh_"):
        try:
            ssh_sid = int(sk[4:])
            srow = db.execute("SELECT auth_mode, deduct_pasarguard, traffic_multiplier FROM ssh_servers WHERE id = ?", (ssh_sid,)).fetchone()
            if srow:
                if "traffic_multiplier" in srow.keys() and srow["traffic_multiplier"] is not None:
                    mult = max(0.0, min(20.0, float(srow["traffic_multiplier"])))
                if (srow["auth_mode"] or "gateway") == "static":
                    is_static_ssh = True
                    deduct_ssh_pg = bool(int(srow["deduct_pasarguard"] or 0))
        except Exception:
            pass
    elif sk:
        try:
            crow = db.execute("SELECT traffic_multiplier FROM server_catalog WHERE server_key = ?", (sk,)).fetchone()
            if crow and "traffic_multiplier" in crow.keys() and crow["traffic_multiplier"] is not None:
                mult = max(0.0, min(20.0, float(crow["traffic_multiplier"])))
        except Exception:
            pass

    billed_b = max(0, int(round(raw_delta * mult)))
    root_to_sync = 0

    if is_global and gid > 0:
        try:
            _push_glink_live_sample(gid, down_d, up_d)
            db.execute(
                """UPDATE global_extra_links
                   SET total_down_bytes = COALESCE(total_down_bytes, 0) + ?,
                       total_up_bytes = COALESCE(total_up_bytes, 0) + ?,
                       total_billed_bytes = COALESCE(total_billed_bytes, 0) + ?,
                       connected_seconds = COALESCE(connected_seconds, 0) + ?,
                       last_active_at = ?
                   WHERE id = ?""",
                (down_d, up_d, billed_b, sec_d, now_ts, gid),
            )
            db.execute(
                """INSERT INTO global_link_daily_usage (day_key, link_id, down_bytes, up_bytes, billed_bytes, connected_seconds)
                   VALUES (?, ?, ?, ?, ?, ?)
                   ON CONFLICT(day_key, link_id) DO UPDATE SET
                       down_bytes = global_link_daily_usage.down_bytes + excluded.down_bytes,
                       up_bytes = global_link_daily_usage.up_bytes + excluded.up_bytes,
                       billed_bytes = global_link_daily_usage.billed_bytes + excluded.billed_bytes,
                       connected_seconds = global_link_daily_usage.connected_seconds + excluded.connected_seconds""",
                (day_key, gid, down_d, up_d, billed_b, sec_d),
            )
        except Exception:
            pass
    elif sk and not sk.startswith("ssh_"):
        try:
            db.execute(
                """UPDATE server_catalog
                   SET total_down_bytes = COALESCE(total_down_bytes, 0) + ?,
                       total_up_bytes = COALESCE(total_up_bytes, 0) + ?,
                       last_active_at = ?
                   WHERE server_key = ?""",
                (down_d, up_d, now_ts, sk),
            )
        except Exception:
            pass

    if sk and (down_d > 0 or up_d > 0):
        try:
            eff_isp = _resolve_device_isp_for_telemetry(db, x_isp_id, x_radar_hash, client_ip, dev)
            if eff_isp:
                db.execute(
                    """INSERT INTO isp_server_traffic (isp_id, server_key, down_bytes, up_bytes, connected_seconds, last_active_at)
                       VALUES (?, ?, ?, ?, ?, ?)
                       ON CONFLICT(isp_id, server_key) DO UPDATE SET
                           down_bytes = isp_server_traffic.down_bytes + excluded.down_bytes,
                           up_bytes = isp_server_traffic.up_bytes + excluded.up_bytes,
                           connected_seconds = isp_server_traffic.connected_seconds + excluded.connected_seconds,
                           last_active_at = excluded.last_active_at""",
                    (eff_isp, sk, down_d, up_d, sec_d, now_ts),
                )
                db.execute(
                    """INSERT INTO isp_server_daily_traffic (day_key, isp_id, server_key, down_bytes, up_bytes, connected_seconds, updated_at)
                       VALUES (?, ?, ?, ?, ?, ?, ?)
                       ON CONFLICT(day_key, isp_id, server_key) DO UPDATE SET
                           down_bytes = isp_server_daily_traffic.down_bytes + excluded.down_bytes,
                           up_bytes = isp_server_daily_traffic.up_bytes + excluded.up_bytes,
                           connected_seconds = isp_server_daily_traffic.connected_seconds + excluded.connected_seconds,
                           updated_at = excluded.updated_at""",
                    (day_key, eff_isp, sk, down_d, up_d, sec_d, now_ts),
                )
        except Exception:
            pass

    if acc["parent_account_id"]:
        sub_charge = billed_b if (is_global or is_static_ssh or sk) else raw_delta
        if sub_charge > 0:
            db.execute(
                "UPDATE accounts SET sub_used_bytes = COALESCE(sub_used_bytes, 0) + ? WHERE id = ?",
                (sub_charge, acc["id"])
            )
        root_id = int(acc["parent_account_id"])
        if is_global and billed_b > 0:
            db.execute(
                "UPDATE accounts SET ext_used_bytes = COALESCE(ext_used_bytes, 0) + ?, ssh_pg_pending_bytes = COALESCE(ssh_pg_pending_bytes, 0) + ? WHERE id = ?",
                (billed_b, billed_b, root_id)
            )
            root_to_sync = root_id
        elif is_static_ssh and billed_b > 0:
            db.execute(
                "UPDATE accounts SET ext_used_bytes = COALESCE(ext_used_bytes, 0) + ?, ssh_pg_pending_bytes = COALESCE(ssh_pg_pending_bytes, 0) + ? WHERE id = ?",
                (billed_b, billed_b if deduct_ssh_pg else 0, root_id)
            )
            db.execute(
                "UPDATE ssh_servers SET total_down_bytes = total_down_bytes + ?, total_up_bytes = total_up_bytes + ? WHERE id = ?",
                (down_d, up_d, ssh_sid)
            )
            if deduct_ssh_pg:
                root_to_sync = root_id
    else:
        if is_global and billed_b > 0:
            db.execute(
                "UPDATE accounts SET ext_used_bytes = COALESCE(ext_used_bytes, 0) + ?, ssh_pg_pending_bytes = COALESCE(ssh_pg_pending_bytes, 0) + ? WHERE id = ?",
                (billed_b, billed_b, acc["id"])
            )
            root_to_sync = int(acc["id"])
        elif is_static_ssh and billed_b > 0:
            db.execute(
                "UPDATE accounts SET ext_used_bytes = COALESCE(ext_used_bytes, 0) + ?, ssh_pg_pending_bytes = COALESCE(ssh_pg_pending_bytes, 0) + ? WHERE id = ?",
                (billed_b, billed_b if deduct_ssh_pg else 0, acc["id"])
            )
            db.execute(
                "UPDATE ssh_servers SET total_down_bytes = total_down_bytes + ?, total_up_bytes = total_up_bytes + ? WHERE id = ?",
                (down_d, up_d, ssh_sid)
            )
            if deduct_ssh_pg:
                root_to_sync = int(acc["id"])

    return root_to_sync

@app.post("/api/v1/auth/logout")
async def auth_logout(
    authorization: Optional[str] = Header(default=None),
    x_device_code: Optional[str] = Header(default=None),
    x_device_model: Optional[str] = Header(default=None),
    x_os_version: Optional[str] = Header(default=None),
    x_traffic_down: Optional[str] = Header(default=None),
    x_traffic_up: Optional[str] = Header(default=None),
    x_traffic_sec: Optional[str] = Header(default=None),
    x_traffic_batch: Optional[str] = Header(default=None),
    x_isp_id: Optional[str] = Header(default=None),
    x_active_server_key: Optional[str] = Header(default=None),
    x_active_route: Optional[str] = Header(default=None),
    x_radar_hash: Optional[str] = Header(default=None),
):
    if not authorization or not authorization.startswith("Bearer "):
        return {"ok": True}
    tok = authorization[7:].strip()
    root_to_sync = 0
    with get_db() as db:
        dev = db.execute("SELECT * FROM devices WHERE session_token = ?", (tok,)).fetchone()
        if dev:
            acc = db.execute("SELECT * FROM accounts WHERE id = ?", (dev["account_id"],)).fetchone()
            if acc:
                root_to_sync = _record_device_traffic_delta(
                    db, dev, acc, x_device_code, x_device_model, x_os_version,
                    x_traffic_down, x_traffic_up, x_traffic_sec, x_traffic_batch,
                    x_active_server_key, x_isp_id=x_isp_id, x_radar_hash=x_radar_hash
                )
            db.execute("DELETE FROM devices WHERE id = ?", (dev["id"],))
            db.commit()
    if root_to_sync > 0:
        asyncio.create_task(sync_pending_ssh_to_pasarguard(root_to_sync, min_chunk_bytes=1))
    return {"ok": True}

class ClientUpdateCredentialsRequest(BaseModel):
    current_password: str
    new_username: Optional[str] = None
    new_password: Optional[str] = None

@app.post("/api/v1/client/account/credentials")
async def client_update_credentials(
    req: ClientUpdateCredentialsRequest,
    authorization: Optional[str] = Header(default=None),
):
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="نشست کاربری معتبر نیست / Unauthorized")
    tok = authorization[7:].strip()
    cur_pw = req.current_password or ""
    new_u = (req.new_username or "").strip()
    new_pw = req.new_password or ""
    if not new_u and not new_pw:
        raise HTTPException(status_code=400, detail="نام کاربری یا رمز عبور جدید را وارد کنید")
    if new_u:
        if len(new_u) < 3 or len(new_u) > 32 or not re.match(r"^[A-Za-z0-9_.-]+$", new_u):
            raise HTTPException(status_code=400, detail="نام کاربری باید ۳ تا ۳۲ کاراکتر (حروف انگلیسی، عدد، _ . -) باشد")
    if new_pw and len(new_pw) < 4:
        raise HTTPException(status_code=400, detail="رمز عبور جدید باید حداقل ۴ کاراکتر باشد")

    with get_db() as db:
        dev = db.execute("SELECT * FROM devices WHERE session_token = ?", (tok,)).fetchone()
        if not dev:
            raise HTTPException(status_code=401, detail="نشست کاربری منقضی شده است")
        acc = db.execute("SELECT * FROM accounts WHERE id = ?", (dev["account_id"],)).fetchone()
        if not acc:
            raise HTTPException(status_code=404, detail="حساب کاربری یافت نشد")
        if not verify_password(cur_pw, acc["password_hash"]):
            raise HTTPException(status_code=400, detail="رمز عبور فعلی اشتباه است / Wrong current password")

        final_username = acc["app_username"] or acc["pg_username"]
        if new_u and new_u.lower() != (acc["app_username"] or "").lower():
            dup = db.execute(
                "SELECT id FROM accounts WHERE LOWER(app_username) = ? AND id != ?",
                (new_u.lower(), acc["id"])
            ).fetchone()
            if dup:
                raise HTTPException(status_code=409, detail="این نام کاربری قبلاً انتخاب شده است / Username already taken")
            db.execute("UPDATE accounts SET app_username = ? WHERE id = ?", (new_u, acc["id"]))
            final_username = new_u
        if new_pw:
            db.execute("UPDATE accounts SET password_hash = ? WHERE id = ?", (hash_password(new_pw), acc["id"]))
        db.commit()

    return {"ok": True, "app_username": final_username}

@app.post("/api/v1/client/sync")
async def client_sync(
    request: Request,
    fresh: int = 0,
    authorization: Optional[str] = Header(default=None),
    x_device_id: Optional[str] = Header(default=None),
    x_device_code: Optional[str] = Header(default=None),
    x_device_model: Optional[str] = Header(default=None),
    x_os_version: Optional[str] = Header(default=None),
    x_app_version: Optional[str] = Header(default=None),
    x_app_build: Optional[str] = Header(default=None),
    x_traffic_down: Optional[str] = Header(default=None),
    x_traffic_up: Optional[str] = Header(default=None),
    x_traffic_sec: Optional[str] = Header(default=None),
    x_traffic_batch: Optional[str] = Header(default=None),
    x_force_refresh: Optional[str] = Header(default=None),
    x_isp_id: Optional[str] = Header(default=None),
    x_active_server_key: Optional[str] = Header(default=None),
    x_active_route: Optional[str] = Header(default=None),
    x_radar_hash: Optional[str] = Header(default=None),
):
    if not authorization or not authorization.startswith("Bearer "):
        return JSONResponse(status_code=401, content={
            "detail": "نشست کاربری معتبر نیست / Session missing",
            "kick": True,
            "svpn_kick": True
        })
    tok = authorization[7:].strip()
    dev_id = (x_device_id or "").strip()
    force_fresh = (fresh == 1) or ((x_force_refresh or "").strip().lower() in ("1", "true", "yes"))
    cip = extract_client_ip(request)

    with get_db() as db:
        dev = db.execute("SELECT * FROM devices WHERE session_token = ?", (tok,)).fetchone()
        if not dev:
            return JSONResponse(status_code=401, content={
                "detail": "نشست شما منقضی یا توسط ادمین ریست شده است / Session revoked",
                "kick": True,
                "svpn_kick": True
            })
        acc = db.execute("SELECT * FROM accounts WHERE id = ?", (dev["account_id"],)).fetchone()
        dev_ban_reason = _is_device_banned(db, device_id=dev_id or str(dev["device_id"] or ""), device_code=x_device_code or "")
        if dev_ban_reason:
            return JSONResponse(status_code=403, content={
                "detail": f"🚫 دسترسی این دستگاه به‌صورت کامل مسدود شده است ({dev_ban_reason})",
                "kick": True,
                "svpn_kick": True,
                "banned": True,
            })
        if not acc or acc["is_blocked"] or (int(acc["is_banned"] or 0) if "is_banned" in acc.keys() else 0):
            is_perm_ban = bool(acc and "is_banned" in acc.keys() and int(acc["is_banned"] or 0))
            return JSONResponse(status_code=403, content={
                "detail": (
                    f"🚫 دسترسی شما به‌صورت کامل مسدود شده است ({acc['ban_reason'] or 'ارسال رسید جعلی'})"
                    if is_perm_ban
                    else "حساب کاربری شما غیرفعال یا مسدود شده است / Account suspended"
                ),
                "kick": True,
                "svpn_kick": True,
                "banned": is_perm_ban,
            })
        if acc["parent_account_id"]:
            parent_acc = db.execute("SELECT id, is_blocked FROM accounts WHERE id = ?", (acc["parent_account_id"],)).fetchone()
            if not parent_acc or parent_acc["is_blocked"]:
                return JSONResponse(status_code=403, content={
                    "detail": "اشتراک اصلی مسدود شده است / Parent subscription suspended",
                    "kick": True,
                    "svpn_kick": True
                })
        effective_dev_id = _refresh_device_telemetry_row(
            db, dev, dev_id, x_device_code, x_device_model, x_os_version, x_app_version, x_app_build, cip
        )
        _record_device_traffic_delta(
            db, dev, acc, x_device_code, x_device_model, x_os_version,
            x_traffic_down, x_traffic_up, x_traffic_sec, x_traffic_batch,
            x_active_server_key, x_isp_id=x_isp_id, x_radar_hash=x_radar_hash, client_ip=cip
        )
        _touch_active_radar_link_from_headers(
            db, x_isp_id, x_active_server_key, x_active_route, x_radar_hash,
            cip=cip, dev=dev, allow_clear_on_empty=False
        )
        db.commit()
        acc = db.execute("SELECT * FROM accounts WHERE id = ?", (acc["id"],)).fetchone()

    return await build_sync_response(acc, tok, effective_dev_id, force_fresh=force_fresh)

# Cache PasarGuard user status for 30s per pg_username so 5s heartbeats don't flood PasarGuard API
_pg_status_cache: dict[str, tuple[float, str, int, int, int]] = {}

@app.get("/api/v1/client/heartbeat")
async def client_heartbeat(
    request: Request,
    authorization: Optional[str] = Header(default=None),
    x_device_id: Optional[str] = Header(default=None),
    x_device_code: Optional[str] = Header(default=None),
    x_device_model: Optional[str] = Header(default=None),
    x_os_version: Optional[str] = Header(default=None),
    x_app_version: Optional[str] = Header(default=None),
    x_app_build: Optional[str] = Header(default=None),
    x_traffic_down: Optional[str] = Header(default=None),
    x_traffic_up: Optional[str] = Header(default=None),
    x_traffic_sec: Optional[str] = Header(default=None),
    x_traffic_batch: Optional[str] = Header(default=None),
    x_isp_id: Optional[str] = Header(default=None),
    x_active_server_key: Optional[str] = Header(default=None),
    x_active_route: Optional[str] = Header(default=None),
    x_radar_hash: Optional[str] = Header(default=None),
):
    if not authorization or not authorization.startswith("Bearer "):
        return JSONResponse(status_code=401, content={
            "ok": False, "kick": True, "svpn_kick": True,
            "reason_fa": "نشست کاربری معتبر نیست.",
            "reason_en": "Invalid session."
        })
    tok = authorization[7:].strip()
    dev_id = (x_device_id or "").strip()
    cip = extract_client_ip(request)

    with get_db() as db:
        dev = db.execute("SELECT * FROM devices WHERE session_token = ?", (tok,)).fetchone()
        if not dev:
            return JSONResponse(status_code=401, content={
                "ok": False, "kick": True, "svpn_kick": True,
                "reason_fa": "نشست دستگاه شما توسط مدیریت ریست یا بسته شد.",
                "reason_en": "Your device session was revoked by administrator."
            })
        acc = db.execute("SELECT * FROM accounts WHERE id = ?", (dev["account_id"],)).fetchone()
        if not acc or acc["is_blocked"]:
            return JSONResponse(status_code=403, content={
                "ok": False, "kick": True, "svpn_kick": True,
                "reason_fa": "دسترسی حساب کاربری شما متوقف شد و اتصال قطع گردید.",
                "reason_en": "Your account access was suspended."
            })

        root_pg_u = acc["pg_username"]
        if acc["parent_account_id"]:
            parent_acc = db.execute("SELECT id, pg_username, is_blocked FROM accounts WHERE id = ?", (acc["parent_account_id"],)).fetchone()
            if not parent_acc or parent_acc["is_blocked"]:
                return JSONResponse(status_code=403, content={
                    "ok": False, "kick": True, "svpn_kick": True,
                    "reason_fa": "اشتراک اصلی متوقف شده است و اتصال قطع گردید.",
                    "reason_en": "Primary subscription was suspended."
                })
            root_pg_u = parent_acc["pg_username"]

        _refresh_device_telemetry_row(
            db, dev, dev_id, x_device_code, x_device_model, x_os_version, x_app_version, x_app_build, cip
        )
        root_to_sync = _record_device_traffic_delta(
            db, dev, acc, x_device_code, x_device_model, x_os_version,
            x_traffic_down, x_traffic_up, x_traffic_sec, x_traffic_batch,
            x_active_server_key, x_isp_id=x_isp_id, x_radar_hash=x_radar_hash, client_ip=cip
        )
        _touch_active_radar_link_from_headers(
            db, x_isp_id, x_active_server_key, x_active_route, x_radar_hash,
            cip=cip, dev=dev, allow_clear_on_empty=True
        )
        root_acc_id = int(acc["parent_account_id"] or acc["id"])
        root_state = db.execute(
            "SELECT id, ext_used_bytes, ssh_pg_pending_bytes, cached_pg_json FROM accounts WHERE id = ?",
            (root_acc_id,)
        ).fetchone()
        root_ext_used = max(0, int(root_state["ext_used_bytes"] or 0)) if root_state else 0
        root_pending_pg = max(0, int(root_state["ssh_pg_pending_bytes"] or 0)) if root_state else 0
        fallback_cached_pg = (root_state["cached_pg_json"] or "{}") if root_state else "{}"

        if acc["parent_account_id"]:
            fresh_sub = db.execute("SELECT sub_quota_bytes, sub_used_bytes FROM accounts WHERE id = ?", (acc["id"],)).fetchone()
            sq = int(fresh_sub["sub_quota_bytes"] or 0) if fresh_sub else 0
            su = int(fresh_sub["sub_used_bytes"] or 0) if fresh_sub else 0
            if sq > 0 and su >= sq:
                db.commit()
                if root_to_sync > 0:
                    asyncio.create_task(sync_pending_ssh_to_pasarguard(root_to_sync, min_chunk_bytes=1))
                return JSONResponse(status_code=403, content={
                    "ok": False,
                    "quota_exhausted": True,
                    "exhaust_kind": "limited",
                    "kick": True,
                    "svpn_kick": True,
                    "reason_fa": "حجم اختصاصی سرویس شما به پایان رسیده است؛ جهت ادامه استفاده، اشتراک خود را تمدید کنید.",
                    "reason_en": "Your allocated data quota has ended. Please renew your subscription to reconnect."
                })
        db.commit()

    if root_to_sync > 0 and root_pending_pg >= 1 * 1024 * 1024:
        asyncio.create_task(sync_pending_ssh_to_pasarguard(root_to_sync, min_chunk_bytes=1 * 1024 * 1024))

    # Check PasarGuard status, expiry timestamp, and data_limit every 10s (or immediately when quota/expiry threshold reached)
    pg_u = root_pg_u
    now = time.time()
    now_int = int(now)
    cached = _pg_status_cache.get(pg_u)
    pg_status = "active"
    pg_used = 0
    pg_lim = 0
    pg_exp_unix = 0
    try:
        fb_obj = json.loads(fallback_cached_pg)
        pg_status = str(fb_obj.get("status") or "active").lower()
        pg_used = safe_int(fb_obj.get("used_traffic"))
        pg_lim = safe_int(fb_obj.get("data_limit"))
        pg_exp_unix = parse_pg_expire_unix(fb_obj.get("expire"))
    except Exception:
        pass

    near_exhaustion = (
        (pg_lim > 0 and (pg_used + root_ext_used) >= pg_lim) or
        (pg_exp_unix > 0 and pg_exp_unix <= now_int)
    )
    if cached and (now - cached[0] < 10.0) and not (root_to_sync > 0 and near_exhaustion):
        _, pg_status, pg_used, pg_lim, pg_exp_unix = cached
    else:
        try:
            u_info = await pg.get_user(pg_u)
            if u_info:
                pg_status = str(u_info.get("status") or "active").lower()
                pg_used = safe_int(u_info.get("used_traffic"))
                pg_lim = safe_int(u_info.get("data_limit"))
                pg_exp_unix = parse_pg_expire_unix(u_info.get("expire"))
                _pg_status_cache[pg_u] = (now, pg_status, pg_used, pg_lim, pg_exp_unix)
                with get_db() as db2:
                    db2.execute(
                        "UPDATE accounts SET cached_pg_json = ? WHERE id = ?",
                        (json.dumps(u_info, ensure_ascii=False), root_acc_id)
                    )
                    db2.commit()
                    fresh_rt = db2.execute("SELECT ext_used_bytes FROM accounts WHERE id = ?", (root_acc_id,)).fetchone()
                    if fresh_rt is not None:
                        root_ext_used = max(0, int(fresh_rt["ext_used_bytes"] or 0))
        except Exception:
            pass

    if pg_status in ("disabled", "expired", "limited"):
        fa_map = {
            "expired": "مهلت زمانی سرویس شما به پایان رسیده است؛ جهت ادامه استفاده، سرویس خود را تمدید کنید.",
            "limited": "حجم بسته سرویس شما به پایان رسیده است؛ جهت ادامه استفاده، سرویس خود را تمدید کنید.",
            "disabled": "سرویس شما غیرفعال شده است؛ جهت فعال‌سازی و تمدید سرویس اقدام کنید.",
        }
        return JSONResponse(status_code=403, content={
            "ok": False,
            "quota_exhausted": True,
            "exhaust_kind": pg_status,
            "kick": True,
            "svpn_kick": True,
            "reason_fa": fa_map.get(pg_status, "سرویس شما به پایان رسیده است؛ جهت تمدید سرویس اقدام کنید."),
            "reason_en": f"Your subscription has ended ({pg_status}). Please renew your service to reconnect."
        })

    if pg_exp_unix > 0 and pg_exp_unix <= now_int:
        return JSONResponse(status_code=403, content={
            "ok": False,
            "quota_exhausted": True,
            "exhaust_kind": "expired",
            "kick": True,
            "svpn_kick": True,
            "reason_fa": "مهلت زمانی سرویس شما به پایان رسیده است؛ جهت ادامه استفاده، سرویس خود را تمدید کنید.",
            "reason_en": "Your subscription has expired. Please renew your service to reconnect."
        })

    if pg_lim > 0 and (pg_used + root_ext_used) >= pg_lim:
        async def _exhaust_in_pg():
            await sync_pending_ssh_to_pasarguard(root_acc_id, min_chunk_bytes=1)
            await pg.mark_user_limited(pg_u)
        asyncio.create_task(_exhaust_in_pg())
        _pg_status_cache.pop(pg_u, None)
        return JSONResponse(status_code=403, content={
            "ok": False,
            "quota_exhausted": True,
            "exhaust_kind": "limited",
            "kick": True,
            "svpn_kick": True,
            "reason_fa": "حجم بسته سرویس شما به پایان رسیده است؛ جهت ادامه استفاده، سرویس خود را تمدید کنید.",
            "reason_en": "Your subscription data limit has been reached. Please renew your service to reconnect."
        })

    return {"ok": True, "kick": False, "servers_rev": get_servers_rev()}

# ==================== LINK OWNER SUB-USERS & CLOUD ANALYTICS API ====================

def _require_authenticated_account(db: sqlite3.Connection, authorization: Optional[str]) -> tuple[sqlite3.Row, sqlite3.Row]:
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="نشست کاربری معتبر نیست / Unauthorized")
    tok = authorization[7:].strip()
    dev = db.execute("SELECT * FROM devices WHERE session_token = ?", (tok,)).fetchone()
    if not dev:
        raise HTTPException(status_code=401, detail="نشست منقضی شده است / Session expired")
    acc = db.execute("SELECT * FROM accounts WHERE id = ?", (dev["account_id"],)).fetchone()
    if not acc or acc["is_blocked"]:
        raise HTTPException(status_code=403, detail="حساب کاربری مسدود است / Account suspended")
    return dev, acc

def _require_owner_account(db: sqlite3.Connection, authorization: Optional[str]) -> tuple[sqlite3.Row, sqlite3.Row]:
    dev, acc = _require_authenticated_account(db, authorization)
    if acc["parent_account_id"]:
        raise HTTPException(status_code=403, detail="فقط مدیر اصلی اشتراک به بخش مدیریت کاربران زیرمجموعه دسترسی دارد / Only link owner can manage sub-users")
    return dev, acc

async def _get_owner_pg_traffic(owner_row: sqlite3.Row) -> tuple[int, int]:
    try:
        u = await asyncio.wait_for(pg.get_user(owner_row["pg_username"]), timeout=4.2)
        if u:
            return safe_int(u.get("used_traffic")), safe_int(u.get("data_limit"))
    except Exception:
        pass
    try:
        cached_pg = json.loads(owner_row["cached_pg_json"] or "{}")
        return safe_int(cached_pg.get("used_traffic")), safe_int(cached_pg.get("data_limit"))
    except Exception:
        return 0, 0

class SubUserCreateReq(BaseModel):
    username: str
    password: str
    quota_gb: float
    note: str = ""
    adblock_enabled: bool = False
    family_safe_enabled: bool = False

class SubUserUpdateReq(BaseModel):
    quota_gb: float
    password: str = ""
    note: str = ""
    adblock_enabled: bool = False
    family_safe_enabled: bool = False

def _build_owner_sub_users_payload(db: sqlite3.Connection, owner_acc: sqlite3.Row, pg_used: int, pg_total: int) -> dict:
    now = int(time.time())
    fresh_owner = db.execute("SELECT * FROM accounts WHERE id = ?", (owner_acc["id"],)).fetchone() or owner_acc
    q_info = compute_owner_quota_breakdown(db, fresh_owner, pg_used, pg_total)

    sub_rows = db.execute(
        "SELECT * FROM accounts WHERE parent_account_id = ? ORDER BY id DESC",
        (fresh_owner["id"],)
    ).fetchall()

    subs_out = []
    for sr in sub_rows:
        sid = int(sr["id"])
        dev = db.execute("SELECT * FROM devices WHERE account_id = ? ORDER BY last_seen_at DESC LIMIT 1", (sid,)).fetchone()
        ledgers = db.execute("SELECT * FROM usage_device_ledger WHERE account_id = ?", (sid,)).fetchall()
        and_b = sum(int(r["down_bytes"] or 0) + int(r["up_bytes"] or 0) for r in ledgers if (r["platform"] or "").lower() == "android")
        win_b = sum(int(r["down_bytes"] or 0) + int(r["up_bytes"] or 0) for r in ledgers if (r["platform"] or "").lower() != "android")
        conn_s = sum(int(r["connected_seconds"] or 0) for r in ledgers)

        active_dev = None
        if dev and not str(dev["session_token"]).startswith("WL_PENDING_"):
            active_dev = {
                "device_code": dev["device_code"],
                "device_model": dev["device_model"] or dev["device_name"] or dev["platform"],
                "platform": dev["platform"],
                "os_version": dev["os_version"],
                "app_version": dev["app_version"],
                "is_online_now": (now - int(dev["last_seen_at"] or 0)) <= 45,
                "last_seen_at": int(dev["last_seen_at"] or 0),
            }

        subs_out.append({
            "id": sid,
            "username": sr["app_username"] or "",
            "note": sr["note"] or "",
            "quota_bytes": max(0, int(sr["sub_quota_bytes"] or 0)),
            "used_bytes": max(0, int(sr["sub_used_bytes"] or 0)),
            "android_bytes": and_b,
            "windows_bytes": win_b,
            "connected_seconds": conn_s,
            "is_blocked": bool(sr["is_blocked"]),
            "adblock_enabled": bool(sr["adblock_enabled"]),
            "family_safe_enabled": bool(sr["family_safe_enabled"]),
            "created_at": int(sr["created_at"] or 0),
            "last_login_at": int(sr["last_login_at"] or 0),
            "active_device": active_dev,
        })

    return {
        "ok": True,
        "max_sub_users": q_info["max_sub_users"],
        "active_sub_users_count": q_info["sub_count"],
        "is_unlimited_plan": (pg_total == 0),
        "raw_plan_total_bytes": pg_total,
        "raw_plan_used_bytes": pg_used,
        "owner_effective_total_bytes": q_info["owner_effective_total"],
        "owner_personal_used_bytes": q_info["owner_personal_used"],
        "allocated_to_subs_bytes": q_info["sum_sub_quota"],
        "deleted_subs_used_bytes": q_info["deleted_sub_used"],
        "max_allocatable_new_bytes": q_info["max_allocatable_new"],
        "sub_users": subs_out,
    }

@app.get("/api/v1/client/sub-users")
async def client_list_sub_users(authorization: Optional[str] = Header(default=None)):
    with get_db() as db:
        _, owner = _require_owner_account(db, authorization)
    pg_used, pg_total = await _get_owner_pg_traffic(owner)
    with get_db() as db:
        return _build_owner_sub_users_payload(db, owner, pg_used, pg_total)

@app.post("/api/v1/client/sub-users/create")
async def client_create_sub_user(req: SubUserCreateReq, authorization: Optional[str] = Header(default=None)):
    uname = (req.username or "").strip().lower()
    if len(uname) < 3 or not re.match(r"^[a-z0-9_.\-]+$", uname):
        raise HTTPException(status_code=400, detail="نام کاربری باید حداقل ۳ کاراکتر انگلیسی/عدد باشد / Username must be >= 3 alphanumeric chars")
    if len(req.password or "") < 4:
        raise HTTPException(status_code=400, detail="رمز عبور باید حداقل ۴ کاراکتر باشد / Password must be >= 4 chars")
    if req.quota_gb <= 0.05:
        raise HTTPException(status_code=400, detail="حجم اختصاصی باید بزرگ‌تر از ۰.۱ گیگابایت باشد / Allocated quota must be > 0.1 GB")

    quota_bytes = int(round(req.quota_gb * (1024 ** 3)))
    with get_db() as db:
        _, owner = _require_owner_account(db, authorization)
    pg_used, pg_total = await _get_owner_pg_traffic(owner)

    now = int(time.time())
    with get_db() as db:
        _, owner = _require_owner_account(db, authorization)
        q_info = compute_owner_quota_breakdown(db, owner, pg_used, pg_total)
        if q_info["sub_count"] >= q_info["max_sub_users"]:
            raise HTTPException(
                status_code=403,
                detail=f"سقف مجاز ساخت کاربر زیرمجموعه برای اشتراک شما ({q_info['max_sub_users']} کاربر) تکمیل است. / Maximum sub-users ({q_info['max_sub_users']}) reached."
            )
        if pg_total > 0 and quota_bytes > q_info["max_allocatable_new"]:
            avail_gb = q_info["max_allocatable_new"] / (1024 ** 3)
            raise HTTPException(
                status_code=400,
                detail=f"حجم قابل اختصاص باقی‌مانده شما {avail_gb:.2f} گیگابایت است. / Available quota to allocate is {avail_gb:.2f} GB."
            )
        dup = db.execute("SELECT id FROM accounts WHERE LOWER(app_username) = ?", (uname,)).fetchone()
        if dup:
            raise HTTPException(status_code=409, detail="این نام کاربری قبلاً ثبت شده است؛ نام دیگری انتخاب کنید / Username already taken")

        sub_pg_marker = f"@sub:{owner['id']}:{uname}"
        db.execute(
            """INSERT INTO accounts
               (app_username, password_hash, pg_username, sub_url, access_code, allow_direct_code,
                max_devices, max_sub_users, parent_account_id, sub_quota_bytes, sub_used_bytes,
                adblock_enabled, family_safe_enabled, note, created_at)
               VALUES (?, ?, ?, '', ?, 0, 1, 0, ?, ?, 0, ?, ?, ?, ?)""",
            (
                uname,
                hash_password(req.password),
                sub_pg_marker,
                generate_access_code(),
                owner["id"],
                quota_bytes,
                1 if req.adblock_enabled else 0,
                1 if req.family_safe_enabled else 0,
                (req.note or "").strip()[:100],
                now,
            )
        )
        db.commit()
        return _build_owner_sub_users_payload(db, owner, pg_used, pg_total)

@app.post("/api/v1/client/sub-users/{sub_id}/update")
async def client_update_sub_user(sub_id: int, req: SubUserUpdateReq, authorization: Optional[str] = Header(default=None)):
    if req.quota_gb <= 0.05:
        raise HTTPException(status_code=400, detail="حجم اختصاصی باید بزرگ‌تر از ۰.۱ گیگابایت باشد")
    new_quota = int(round(req.quota_gb * (1024 ** 3)))

    with get_db() as db:
        _, owner = _require_owner_account(db, authorization)
    pg_used, pg_total = await _get_owner_pg_traffic(owner)

    with get_db() as db:
        _, owner = _require_owner_account(db, authorization)
        sub = db.execute("SELECT * FROM accounts WHERE id = ? AND parent_account_id = ?", (sub_id, owner["id"])).fetchone()
        if not sub:
            raise HTTPException(status_code=404, detail="کاربر زیرمجموعه یافت نشد")
        cur_used = int(sub["sub_used_bytes"] or 0)
        cur_quota = int(sub["sub_quota_bytes"] or 0)
        if new_quota < cur_used:
            used_gb = cur_used / (1024 ** 3)
            raise HTTPException(status_code=400, detail=f"حجم جدید نمی‌تواند کمتر از مصرف فعلی کاربر ({used_gb:.2f} GB) باشد")

        q_info = compute_owner_quota_breakdown(db, owner, pg_used, pg_total)
        delta_increase = new_quota - cur_quota
        if pg_total > 0 and delta_increase > q_info["max_allocatable_new"]:
            max_possible_gb = (cur_quota + q_info["max_allocatable_new"]) / (1024 ** 3)
            raise HTTPException(status_code=400, detail=f"حداکثر حجم قابل تنظیم برای این کاربر {max_possible_gb:.2f} GB است")

        adb_val = 1 if req.adblock_enabled else 0
        fam_val = 1 if req.family_safe_enabled else 0
        if req.password and len(req.password.strip()) > 0:
            if len(req.password.strip()) < 4:
                raise HTTPException(status_code=400, detail="رمز عبور باید حداقل ۴ کاراکتر باشد")
            db.execute(
                "UPDATE accounts SET sub_quota_bytes = ?, password_hash = ?, note = ?, adblock_enabled = ?, family_safe_enabled = ? WHERE id = ?",
                (new_quota, hash_password(req.password.strip()), (req.note or "").strip()[:100], adb_val, fam_val, sub_id)
            )
        else:
            db.execute(
                "UPDATE accounts SET sub_quota_bytes = ?, note = ?, adblock_enabled = ?, family_safe_enabled = ? WHERE id = ?",
                (new_quota, (req.note or "").strip()[:100], adb_val, fam_val, sub_id)
            )
        db.commit()
        return _build_owner_sub_users_payload(db, owner, pg_used, pg_total)

@app.post("/api/v1/client/sub-users/{sub_id}/toggle-block")
async def client_toggle_block_sub_user(sub_id: int, authorization: Optional[str] = Header(default=None)):
    with get_db() as db:
        _, owner = _require_owner_account(db, authorization)
    pg_used, pg_total = await _get_owner_pg_traffic(owner)

    with get_db() as db:
        _, owner = _require_owner_account(db, authorization)
        sub = db.execute("SELECT * FROM accounts WHERE id = ? AND parent_account_id = ?", (sub_id, owner["id"])).fetchone()
        if not sub:
            raise HTTPException(status_code=404, detail="کاربر زیرمجموعه یافت نشد")
        new_val = 0 if sub["is_blocked"] else 1
        db.execute("UPDATE accounts SET is_blocked = ? WHERE id = ?", (new_val, sub_id))
        if new_val == 1:
            db.execute("DELETE FROM devices WHERE account_id = ?", (sub_id,))
        db.commit()
        return _build_owner_sub_users_payload(db, owner, pg_used, pg_total)

@app.post("/api/v1/client/sub-users/{sub_id}/logout-device")
async def client_logout_sub_user_device(sub_id: int, authorization: Optional[str] = Header(default=None)):
    with get_db() as db:
        _, owner = _require_owner_account(db, authorization)
    pg_used, pg_total = await _get_owner_pg_traffic(owner)

    with get_db() as db:
        _, owner = _require_owner_account(db, authorization)
        sub = db.execute("SELECT id FROM accounts WHERE id = ? AND parent_account_id = ?", (sub_id, owner["id"])).fetchone()
        if not sub:
            raise HTTPException(status_code=404, detail="کاربر زیرمجموعه یافت نشد")
        db.execute("DELETE FROM devices WHERE account_id = ?", (sub_id,))
        db.commit()
        return _build_owner_sub_users_payload(db, owner, pg_used, pg_total)

@app.delete("/api/v1/client/sub-users/{sub_id}")
async def client_delete_sub_user(sub_id: int, authorization: Optional[str] = Header(default=None)):
    with get_db() as db:
        _, owner = _require_owner_account(db, authorization)
    pg_used, pg_total = await _get_owner_pg_traffic(owner)

    with get_db() as db:
        _, owner = _require_owner_account(db, authorization)
        sub = db.execute("SELECT * FROM accounts WHERE id = ? AND parent_account_id = ?", (sub_id, owner["id"])).fetchone()
        if not sub:
            raise HTTPException(status_code=404, detail="کاربر زیرمجموعه یافت نشد")
        consumed = max(0, int(sub["sub_used_bytes"] or 0))
        # Permanently deduct whatever bytes the deleted sub-user already consumed from the Owner's quota!
        db.execute(
            "UPDATE accounts SET deleted_sub_used_bytes = COALESCE(deleted_sub_used_bytes, 0) + ? WHERE id = ?",
            (consumed, owner["id"])
        )
        db.execute("DELETE FROM devices WHERE account_id = ?", (sub_id,))
        db.execute("DELETE FROM usage_device_ledger WHERE account_id = ?", (sub_id,))
        db.execute("DELETE FROM usage_daily_buckets WHERE account_id = ?", (sub_id,))
        db.execute("DELETE FROM accounts WHERE id = ?", (sub_id,))
        db.commit()
        return _build_owner_sub_users_payload(db, owner, pg_used, pg_total)

@app.get("/api/v1/client/usage-overview")
async def client_usage_overview(
    authorization: Optional[str] = Header(default=None),
    x_device_code: Optional[str] = Header(default=None),
):
    now = int(time.time())
    with get_db() as db:
        caller_dev, acc = _require_authenticated_account(db, authorization)
        caller_code = normalize_device_code(x_device_code, caller_dev["platform"], "") or caller_dev["device_code"]
        is_sub = bool(acc["parent_account_id"])
        owner_row = acc
        if is_sub:
            owner_row = db.execute("SELECT * FROM accounts WHERE id = ?", (acc["parent_account_id"],)).fetchone() or acc

    pg_used, pg_total = await _get_owner_pg_traffic(owner_row)

    def _summarize_ledgers(rows_list: list[sqlite3.Row], active_devs_by_code: dict[str, sqlite3.Row]):
        and_down = and_up = and_sec = 0
        win_down = win_up = win_sec = 0
        dev_items = []
        seen_codes = set()
        for lr in rows_list:
            dc = (lr["device_code"] or "").upper()
            seen_codes.add(dc)
            plat = (lr["platform"] or "windows").lower()
            d_b = max(0, int(lr["down_bytes"] or 0))
            u_b = max(0, int(lr["up_bytes"] or 0))
            s_c = max(0, int(lr["connected_seconds"] or 0))
            if plat == "android":
                and_down += d_b; and_up += u_b; and_sec += s_c
            else:
                win_down += d_b; win_up += u_b; win_sec += s_c

            live_d = active_devs_by_code.get(dc)
            is_online = bool(live_d and (now - int(live_d["last_seen_at"] or 0)) <= 45)
            model_lbl = (live_d["device_model"] if live_d and live_d["device_model"] else lr["device_model"]) or plat
            os_lbl = (live_d["os_version"] if live_d and live_d["os_version"] else lr["os_version"]) or ""
            dev_items.append({
                "device_code": dc,
                "platform": plat,
                "device_model": model_lbl,
                "os_version": os_lbl,
                "down_bytes": d_b,
                "up_bytes": u_b,
                "total_bytes": d_b + u_b,
                "connected_seconds": s_c,
                "last_active_at": max(int(lr["last_active_at"] or 0), int(live_d["last_seen_at"] or 0) if live_d else 0),
                "is_online_now": is_online,
                "is_current_device": (dc == caller_code),
            })

        for dc, live_d in active_devs_by_code.items():
            if dc in seen_codes or str(live_d["session_token"]).startswith("WL_PENDING_"):
                continue
            plat = (live_d["platform"] or "windows").lower()
            dev_items.append({
                "device_code": dc,
                "platform": plat,
                "device_model": live_d["device_model"] or live_d["device_name"] or plat,
                "os_version": live_d["os_version"] or "",
                "down_bytes": 0,
                "up_bytes": 0,
                "total_bytes": 0,
                "connected_seconds": 0,
                "last_active_at": int(live_d["last_seen_at"] or 0),
                "is_online_now": (now - int(live_d["last_seen_at"] or 0)) <= 45,
                "is_current_device": (dc == caller_code),
            })

        dev_items.sort(key=lambda x: (0 if x["is_current_device"] else 1, -x["total_bytes"], -x["last_active_at"]))
        platforms = {
            "android": {"down_bytes": and_down, "up_bytes": and_up, "total_bytes": and_down + and_up, "connected_seconds": and_sec},
            "windows": {"down_bytes": win_down, "up_bytes": win_up, "total_bytes": win_down + win_up, "connected_seconds": win_sec},
            "combined": {
                "down_bytes": and_down + win_down,
                "up_bytes": and_up + win_up,
                "total_bytes": and_down + and_up + win_down + win_up,
                "connected_seconds": and_sec + win_sec,
            },
        }
        return dev_items, platforms

    with get_db() as db:
        fresh_acc = db.execute("SELECT * FROM accounts WHERE id = ?", (acc["id"],)).fetchone() or acc
        my_live_devs = {
            (r["device_code"] or "").upper(): r
            for r in db.execute("SELECT * FROM devices WHERE account_id = ?", (fresh_acc["id"],)).fetchall()
            if (r["device_code"] or "").strip()
        }
        my_ledgers = db.execute("SELECT * FROM usage_device_ledger WHERE account_id = ?", (fresh_acc["id"],)).fetchall()
        my_devices, my_platforms = _summarize_ledgers(my_ledgers, my_live_devs)
        this_dev = next((d for d in my_devices if d["is_current_device"]), None) or {
            "device_code": caller_code,
            "platform": caller_dev["platform"],
            "device_model": caller_dev["device_model"] or caller_dev["device_name"] or caller_dev["platform"],
            "os_version": caller_dev["os_version"] or "",
            "down_bytes": 0,
            "up_bytes": 0,
            "total_bytes": 0,
            "connected_seconds": 0,
            "is_online_now": True,
            "is_current_device": True,
        }

        if is_sub:
            return {
                "ok": True,
                "is_sub_user": True,
                "username": fresh_acc["app_username"] or "",
                "quota_bytes": max(0, int(fresh_acc["sub_quota_bytes"] or 0)),
                "used_bytes": max(0, int(fresh_acc["sub_used_bytes"] or 0)),
                "this_device": this_dev,
                "platforms": my_platforms,
                "my_devices": my_devices,
                "sub_users_usage": [],
            }

        # Primary Link Owner: include all own devices + all sub-users' device & platform breakdowns + grand total!
        sub_payload = _build_owner_sub_users_payload(db, fresh_acc, pg_used, pg_total)
        sub_ids = [s["id"] for s in sub_payload["sub_users"]]
        subs_and = sum(int(s["android_bytes"]) for s in sub_payload["sub_users"])
        subs_win = sum(int(s["windows_bytes"]) for s in sub_payload["sub_users"])
        subs_sec = sum(int(s["connected_seconds"]) for s in sub_payload["sub_users"])

        grand_platforms = {
            "android": my_platforms["android"]["total_bytes"] + subs_and,
            "windows": my_platforms["windows"]["total_bytes"] + subs_win,
            "combined": max(
                sub_payload["raw_plan_used_bytes"],
                my_platforms["combined"]["total_bytes"] + subs_and + subs_win + sub_payload["deleted_subs_used_bytes"],
            ),
            "connected_seconds": my_platforms["combined"]["connected_seconds"] + subs_sec,
        }

        return {
            "ok": True,
            "is_sub_user": False,
            "username": fresh_acc["app_username"] or fresh_acc["pg_username"],
            "quota_bytes": sub_payload["owner_effective_total_bytes"],
            "used_bytes": sub_payload["owner_personal_used_bytes"],
            "raw_plan_total_bytes": sub_payload["raw_plan_total_bytes"],
            "raw_plan_used_bytes": sub_payload["raw_plan_used_bytes"],
            "allocated_to_subs_bytes": sub_payload["allocated_to_subs_bytes"],
            "deleted_subs_used_bytes": sub_payload["deleted_subs_used_bytes"],
            "max_sub_users": sub_payload["max_sub_users"],
            "this_device": this_dev,
            "platforms": my_platforms,
            "grand_platforms": grand_platforms,
            "my_devices": my_devices,
            "sub_users_usage": sub_payload["sub_users"],
        }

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

    portable_dl = ""
    gh_dl = ""
    gh_portable_dl = ""
    v_name = rel["version_name"]
    v_code = rel["version_code"]
    gh_base = f"https://github.com/Mowjiii/SeyyedVPN/releases/download/v{v_name}"
    if plat == "windows":
        port_fname = f"SeyyedVPN-Portable-v{v_name}-code{v_code}.exe"
        if (DOWNLOADS_DIR / port_fname).exists() and (DOWNLOADS_DIR / port_fname).stat().st_size > 1_000_000:
            portable_dl = f"{PUBLIC_BASE_URL}/downloads/{port_fname}"
        gh_dl = f"{gh_base}/SeyyedVPN-Setup-v{v_name}-code{v_code}.exe"
        gh_portable_dl = f"{gh_base}/SeyyedVPN-Portable-v{v_name}-code{v_code}.exe"
    elif plat == "android":
        gh_dl = f"{gh_base}/SeyyedVPN-Android-arm64-v{v_name}-code{v_code}.apk"

    return {
        "has_update": True,
        "is_force": bool(rel["is_force"]),
        "version_name": v_name,
        "version_code": v_code,
        "download_url": rel["download_url"],
        "portable_download_url": portable_dl or rel["download_url"],
        "github_download_url": gh_dl,
        "github_portable_download_url": gh_portable_dl,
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
    <title>SeyyedVPN - ورود اختصاصی</title>
    <style>
      body {{ background:#000; color:#fff; font-family:Tahoma,sans-serif; display:flex; align-items:center; justify-content:center; min-height:100vh; margin:0; }}
      .card {{ background:#14213d; border:1px solid #fca311; border-radius:18px; padding:28px; max-width:380px; text-align:center; }}
      .code {{ background:#000; color:#fca311; font-family:monospace; font-size:20px; padding:12px; border-radius:10px; margin:16px 0; letter-spacing:2px; }}
      a.btn {{ display:inline-block; background:#fca311; color:#000; font-weight:bold; text-decoration:none; padding:12px 24px; border-radius:10px; margin-top:8px; }}
    </style></head><body><div class="card">
      <h2 style="color:#fca311;margin-top:0">ورود اختصاصی SeyyedVPN</h2>
      <p style="color:#e5e5e5;font-size:14px">کد اختصاصی زیر را کپی کرده و در اپلیکیشن ویندوز یا اندروید SeyyedVPN در بخش «کد اختصاصی» وارد کنید:</p>
      <div class="code">{clean}</div>
      <a class="btn" href="{deep}">باز کردن مستقیم در اپلیکیشن</a>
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
    raise HTTPException(status_code=401, detail="نام کاربری یا رمز ادمین اشتباه است")

@app.get("/api/admin/overview")
async def admin_overview(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    pg_stats = {}
    try:
        pg_stats = await pg.get_system_stats()
    except Exception as e:
        pg_stats = {"error": str(e)}

    now = int(time.time())
    with get_db() as db:
        acc_count = db.execute("SELECT COUNT(*) AS c FROM accounts").fetchone()["c"]
        dev_count = db.execute("SELECT COUNT(*) AS c FROM devices").fetchone()["c"]
        win_count = db.execute("SELECT COUNT(*) AS c FROM devices WHERE platform = 'windows'").fetchone()["c"]
        and_count = db.execute("SELECT COUNT(*) AS c FROM devices WHERE platform = 'android'").fetchone()["c"]
        accounts = db.execute("""
            SELECT a.*,
                   (SELECT COUNT(*) FROM devices d WHERE d.account_id = a.id) AS active_devices,
                   (SELECT COUNT(*) FROM accounts s WHERE s.parent_account_id = a.id) AS sub_users_count,
                   p.app_username AS parent_app_username,
                   p.pg_username AS parent_pg_username
            FROM accounts a
            LEFT JOIN accounts p ON p.id = a.parent_account_id
            ORDER BY COALESCE(a.parent_account_id, a.id) DESC, (CASE WHEN a.parent_account_id IS NULL THEN 0 ELSE 1 END) ASC, a.id DESC
            LIMIT 400
        """).fetchall()
        releases = db.execute("SELECT * FROM app_releases ORDER BY id DESC").fetchall()
        anns = db.execute("SELECT * FROM announcements ORDER BY id DESC").fetchall()
        srv_count = db.execute("SELECT COUNT(*) AS c FROM server_catalog").fetchone()["c"]
        _, aether_traffic_summary = _enrich_global_links_and_aether_summary(db)
        dev_rows = db.execute("""
            SELECT d.id, d.account_id, d.device_id, d.device_code, d.device_name, d.device_model,
                   d.platform, d.os_version, d.app_version, d.app_version_code, d.last_ip,
                   d.created_at, d.last_seen_at, d.is_whitelisted,
                   (CASE WHEN d.session_token LIKE 'WL_PENDING_%' THEN 1 ELSE 0 END) AS is_pending_login,
                   a.app_username, a.pg_username, a.max_devices, a.is_blocked
            FROM devices d
            JOIN accounts a ON a.id = d.account_id
            ORDER BY d.last_seen_at DESC, d.id DESC
        """).fetchall()

    latest_by_plat: dict[str, dict] = {}
    for r in releases:
        p = (r["platform"] or "").lower()
        if r["is_active"] and (p not in latest_by_plat or int(r["version_code"]) > latest_by_plat[p]["version_code"]):
            latest_by_plat[p] = {"version_name": r["version_name"], "version_code": int(r["version_code"])}

    all_devices = []
    devs_by_acc: dict[int, list[dict]] = {}
    online_devs = 0
    outdated_devs = 0
    for dr in dev_rows:
        d_obj = dict(dr)
        plat = (d_obj.get("platform") or "windows").lower()
        latest_meta = latest_by_plat.get(plat) or {"version_name": "", "version_code": 0}
        v_code = int(d_obj.get("app_version_code") or 0)
        is_online = (not d_obj["is_pending_login"]) and ((now - int(d_obj.get("last_seen_at") or 0)) <= 45)
        is_latest = (v_code > 0 and latest_meta["version_code"] > 0 and v_code >= latest_meta["version_code"])
        is_outdated = (not d_obj["is_pending_login"]) and (latest_meta["version_code"] > 0) and (v_code < latest_meta["version_code"])
        if is_online:
            online_devs += 1
        if is_outdated:
            outdated_devs += 1
        d_obj["is_online_now"] = is_online
        d_obj["is_latest_version"] = is_latest
        d_obj["is_outdated_version"] = is_outdated
        d_obj["latest_version_name"] = latest_meta["version_name"]
        d_obj["latest_version_code"] = latest_meta["version_code"]
        d_obj["seconds_ago"] = max(0, now - int(d_obj.get("last_seen_at") or now))
        all_devices.append(d_obj)
        devs_by_acc.setdefault(int(d_obj["account_id"]), []).append(d_obj)

    return {
        "pasarguard": pg_stats,
        "latest_releases": latest_by_plat,
        "stats": {
            "accounts": acc_count,
            "devices": dev_count,
            "online_devices": online_devs,
            "outdated_devices": outdated_devs,
            "windows_devices": win_count,
            "android_devices": and_count,
            "servers": srv_count,
            "aether_links": aether_traffic_summary.get("links_total", 0),
            "aether_online": aether_traffic_summary.get("online_sessions", 0),
            "aether_raw_bytes": aether_traffic_summary.get("total_raw_bytes", 0),
            "aether_billed_bytes": aether_traffic_summary.get("total_billed_bytes", 0),
        },
        "aether_traffic": aether_traffic_summary,
        "accounts": [
            {
                **{k: v for k, v in dict(a).items() if k != "password_hash"},
                "has_password": bool(a["password_hash"]),
                "dedicated_link": f"{PUBLIC_BASE_URL}/l/{a['access_code']}",
                "devices": devs_by_acc.get(int(a["id"]), [])
            }
            for a in accounts
        ],
        "devices": all_devices,
        "releases": [dict(r) for r in releases],
        "announcements": [dict(an) for an in anns]
    }

def _enrich_server_catalog_rows(db: sqlite3.Connection) -> list[dict]:
    now_ts = int(time.time())
    active_map: dict[str, int] = {}
    try:
        for ar in db.execute(
            "SELECT server_key, COUNT(*) AS cnt FROM isp_active_links WHERE updated_at >= ? AND server_key != '' GROUP BY server_key",
            (now_ts - 120,),
        ).fetchall():
            active_map[str(ar["server_key"])] = int(ar["cnt"] or 0)
    except Exception:
        pass
    rows = db.execute("SELECT * FROM server_catalog ORDER BY sort_order ASC, id ASC").fetchall()
    out: list[dict] = []
    for r in rows:
        d = dict(r)
        sk = str(d.get("server_key") or "")
        down_b = max(0, int(d.get("total_down_bytes") or 0))
        up_b = max(0, int(d.get("total_up_bytes") or 0))
        d["total_down_bytes"] = down_b
        d["total_up_bytes"] = up_b
        d["total_raw_bytes"] = down_b + up_b
        d["online_sessions"] = active_map.get(sk, 0)
        out.append(d)
    return out

@app.get("/api/admin/servers")
async def admin_list_servers(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    if (time.time() - _last_auto_pg_discover_ts) >= 3.0:
        try:
            await discover_pasarguard_servers(prune_stale=True)
        except Exception:
            pass
    with get_db() as db:
        srv_list = _enrich_server_catalog_rows(db)
    return {
        "countries": SUPPORTED_COUNTRIES,
        "servers": srv_list,
        "servers_rev": get_servers_rev(),
    }

@app.post("/api/admin/servers/sync")
async def admin_sync_servers(prune: bool = True, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    added, removed = await discover_pasarguard_servers(prune_stale=prune)
    with get_db() as db:
        srv_list = _enrich_server_catalog_rows(db)
    return {
        "ok": True,
        "added": added,
        "removed": removed,
        "countries": SUPPORTED_COUNTRIES,
        "servers": srv_list,
        "servers_rev": get_servers_rev(),
    }

class ServerBulkDeleteReq(BaseModel):
    ids: list[int]

@app.post("/api/admin/servers/bulk-delete")
async def admin_bulk_delete_servers(req: ServerBulkDeleteReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    clean_ids = [int(x) for x in (req.ids or []) if int(x) > 0]
    if not clean_ids:
        return {"ok": True, "deleted": 0, "servers_rev": get_servers_rev()}
    now = int(time.time())
    with get_db() as db:
        prev_rev = get_servers_rev(db)
        new_rev = max(now, prev_rev + 1)
        placeholders = ",".join("?" for _ in clean_ids)
        cur = db.execute(f"DELETE FROM server_catalog WHERE id IN ({placeholders})", clean_ids)
        db.execute("UPDATE server_catalog SET updated_at = ? WHERE id = (SELECT id FROM server_catalog LIMIT 1)", (new_rev,))
        db.commit()
        srv_list = _enrich_server_catalog_rows(db)
    return {"ok": True, "deleted": cur.rowcount, "servers_rev": new_rev, "servers": srv_list}

@app.post("/api/admin/servers/sync-multipliers")
async def admin_sync_server_multipliers(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    res = await sync_multipliers_from_pasarguard_nodes(force_override_manual=True)
    with get_db() as db:
        srv_list = _enrich_server_catalog_rows(db)
    return {
        "ok": True,
        **res,
        "servers": srv_list,
        "servers_rev": get_servers_rev(),
    }


class ServerCatalogUpdateItem(BaseModel):
    id: int
    custom_name_fa: str = ""
    custom_name_en: str = ""
    country_code: str = "GL"
    sort_order: int = 100
    is_enabled: bool = True
    is_ipv6: bool = False
    traffic_multiplier: float = 1.0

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
            mult = max(0.1, min(20.0, round(float(item.traffic_multiplier or 1.0), 2)))
            cur_r = db.execute("SELECT pg_node_coef FROM server_catalog WHERE id = ?", (item.id,)).fetchone()
            pg_coef = float(cur_r["pg_node_coef"] or 0.0) if cur_r and "pg_node_coef" in cur_r.keys() else 0.0
            is_man = 1 if (pg_coef > 0.0 and abs(mult - pg_coef) > 0.01) else 0
            db.execute(
                """UPDATE server_catalog
                   SET custom_name_fa = ?, custom_name_en = ?, country_code = ?,
                       sort_order = ?, is_enabled = ?, is_ipv6 = ?,
                       traffic_multiplier = ?, mult_manual = ?, updated_at = ?
                   WHERE id = ?""",
                (
                    item.custom_name_fa.strip(),
                    item.custom_name_en.strip(),
                    cc,
                    int(item.sort_order),
                    1 if item.is_enabled else 0,
                    1 if item.is_ipv6 else 0,
                    mult,
                    is_man,
                    new_rev,
                    item.id,
                ),
            )
        db.commit()
        srv_list = _enrich_server_catalog_rows(db)
    return {"ok": True, "servers_rev": new_rev, "servers": srv_list}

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
    max_sub_users: int = 3
    note: str = ""

class AdminSetMaxSubUsersReq(BaseModel):
    max_sub_users: int

@app.post("/api/admin/accounts/{acc_id}/set-max-sub-users")
async def admin_set_max_sub_users(acc_id: int, req: AdminSetMaxSubUsersReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    val = max(0, min(int(req.max_sub_users), 100))
    with get_db() as db:
        db.execute("UPDATE accounts SET max_sub_users = ? WHERE id = ?", (val, acc_id))
        db.commit()
    return {"ok": True, "max_sub_users": val}

@app.post("/api/admin/accounts/create")
async def admin_create_account(req: AdminCreateAccountReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    pg_user = await pg.get_user(req.pg_username.strip())
    if not pg_user:
        raise HTTPException(status_code=404, detail="کاربر در پنل پاسارگارد یافت نشد")

    sub_url = pg_user.get("subscription_url") or ""
    if sub_url and not sub_url.startswith("http"):
        sub_url = f"{PG_BASE_URL}{sub_url}"

    app_u = req.app_username.strip().lower() or None
    pw_h = hash_password(req.password) if req.password.strip() else ""
    code = generate_access_code()
    now = int(time.time())
    max_subs = max(0, min(int(req.max_sub_users), 100))

    with get_db() as db:
        existing = db.execute("SELECT * FROM accounts WHERE pg_username = ?", (pg_user["username"],)).fetchone()
        if existing:
            db.execute(
                """UPDATE accounts SET
                   app_username = COALESCE(?, app_username),
                   password_hash = CASE WHEN ? != '' THEN ? ELSE password_hash END,
                   allow_direct_code = ?,
                   max_devices = ?,
                   max_sub_users = ?,
                   note = ?,
                   sub_url = ?
                   WHERE id = ?""",
                (app_u, pw_h, pw_h, 1 if req.allow_direct_code else 0, req.max_devices, max_subs, req.note, sub_url, existing["id"])
            )
            db.commit()
            code = existing["access_code"]
        else:
            db.execute(
                """INSERT INTO accounts
                   (app_username, password_hash, pg_username, sub_url, access_code, allow_direct_code, max_devices, max_sub_users, note, created_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                (app_u, pw_h, pg_user["username"], sub_url, code, 1 if req.allow_direct_code else 0, req.max_devices, max_subs, req.note, now)
            )
            db.commit()

    return {
        "ok": True,
        "access_code": code,
        "dedicated_link": f"{PUBLIC_BASE_URL}/l/{code}"
    }

class AdminRegisterDeviceCodeReq(BaseModel):
    device_code: str
    device_label: str = ""
    platform: str = "android"

@app.post("/api/admin/accounts/{acc_id}/register-device-code")
async def admin_register_device_code(
    acc_id: int,
    req: AdminRegisterDeviceCodeReq,
    authorization: Optional[str] = Header(default=None),
):
    verify_admin_header(authorization)
    plat = (req.platform or "android").lower().strip()
    if plat not in ("windows", "android"):
        plat = "windows" if "win" in (req.device_code or "").lower() else "android"
    code = normalize_device_code(req.device_code, plat, "")
    if len(code) < 8:
        raise HTTPException(status_code=400, detail="کد دیوایس معتبر نیست (مثلاً SVPN-AND-XXXXXXXXXX)")
    label = (req.device_label or "").strip()[:100] or "ثبت‌شده توسط مدیریت"
    now = int(time.time())

    with get_db() as db:
        acc = db.execute("SELECT id FROM accounts WHERE id = ?", (acc_id,)).fetchone()
        if not acc:
            raise HTTPException(status_code=404, detail="حساب کاربری یافت نشد")
        existing = db.execute(
            "SELECT id FROM devices WHERE account_id = ? AND UPPER(device_code) = ?",
            (acc_id, code)
        ).fetchone()
        if existing:
            db.execute(
                "UPDATE devices SET is_whitelisted = 1, device_model = CASE WHEN device_model = '' THEN ? ELSE device_model END WHERE id = ?",
                (label, existing["id"])
            )
        else:
            db.execute(
                """INSERT INTO devices
                   (account_id, device_id, device_code, device_name, device_model, platform,
                    os_version, app_version, app_version_code, last_ip, session_token, created_at, last_seen_at, is_whitelisted)
                   VALUES (?, ?, ?, ?, ?, ?, '', '', 0, '', ?, ?, ?, 1)""",
                (
                    acc_id,
                    f"WL-{code}-{secrets.token_hex(3)}",
                    code,
                    label,
                    label,
                    plat,
                    f"WL_PENDING_{secrets.token_urlsafe(24)}",
                    now,
                    now,
                )
            )
        db.commit()
    return {"ok": True, "device_code": code}

@app.delete("/api/admin/devices/{dev_id}")
async def admin_delete_single_device(dev_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        db.execute("DELETE FROM devices WHERE id = ?", (dev_id,))
        db.commit()
    return {"ok": True}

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
            db.execute(
                "DELETE FROM devices WHERE account_id = ? OR account_id IN (SELECT id FROM accounts WHERE parent_account_id = ?)",
                (acc_id, acc_id)
            )
        db.commit()
        _pg_status_cache.pop(row["pg_username"], None)
    return {"ok": True, "is_blocked": bool(new_val)}

class AdminMaxDevicesReq(BaseModel):
    max_devices: int


@app.patch("/api/admin/accounts/{acc_id}/max-devices")
async def admin_set_account_max_devices(acc_id: int, req: AdminMaxDevicesReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    val = max(1, min(50, int(req.max_devices)))
    with get_db() as db:
        cur = db.execute("UPDATE accounts SET max_devices = ? WHERE id = ?", (val, acc_id))
        if cur.rowcount == 0:
            raise HTTPException(status_code=404, detail="کاربر یافت نشد")
        db.commit()
    return {"ok": True, "account_id": acc_id, "max_devices": val}


@app.delete("/api/admin/accounts/{acc_id}")
async def admin_delete_account(acc_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        row = db.execute("SELECT id, parent_account_id, sub_used_bytes FROM accounts WHERE id = ?", (acc_id,)).fetchone()
        if row and row["parent_account_id"]:
            consumed = max(0, int(row["sub_used_bytes"] or 0))
            db.execute(
                "UPDATE accounts SET deleted_sub_used_bytes = COALESCE(deleted_sub_used_bytes, 0) + ? WHERE id = ?",
                (consumed, row["parent_account_id"])
            )
        db.execute(
            "DELETE FROM devices WHERE account_id = ? OR account_id IN (SELECT id FROM accounts WHERE parent_account_id = ?)",
            (acc_id, acc_id)
        )
        db.execute("DELETE FROM accounts WHERE parent_account_id = ?", (acc_id,))
        db.execute("DELETE FROM accounts WHERE id = ?", (acc_id,))
        db.commit()
    return {"ok": True}

def internet_provider_catalog():
    deployed = ISP_LOGO_DEFAULTS / "providers.tsv"
    catalog = deployed if deployed.is_file() else BASE_DIR.parent / "windows/Assets/InternetProviders/providers.tsv"
    if not catalog.is_file():
        return {}
    with catalog.open(encoding="utf-8") as file:
        rows = (line.rstrip("\n").split("\t") for line in file if line.strip() and not line.startswith("#"))
        return {key: (fa, en) for key, fa, en, *_ in rows if re.fullmatch(r"[a-z0-9]+", key)}


def internet_provider_logo_paths(provider: str):
    if provider not in internet_provider_catalog():
        raise HTTPException(status_code=404, detail="اپراتور پیدا نشد")
    override = ISP_LOGO_OVERRIDES / f"{provider}.png"
    default = ISP_LOGO_DEFAULTS / f"{provider}.png"
    if not default.is_file():
        default = BASE_DIR.parent / "windows/Assets/InternetProviders" / default.name
    return override, default


def normalize_logo_png(data: bytes) -> bytes:
    signature = b"\x89PNG\r\n\x1a\n"
    if not data.startswith(signature):
        raise ValueError("Not a PNG")

    offset = len(signature)
    image_header = b""
    compressed = bytearray()
    while offset + 12 <= len(data):
        size, kind = struct.unpack_from(">I4s", data, offset)
        end = offset + size + 12
        if end > len(data):
            break
        chunk = data[offset + 8:end - 4]
        if zlib.crc32(kind + chunk) != struct.unpack_from(">I", data, end - 4)[0]:
            break
        if kind == b"IHDR" and offset == len(signature) and size == 13:
            width, height, depth, color, compression, filtering, interlace = struct.unpack(">IIBBBBB", chunk)
            if (not 0 < width <= ISP_LOGO_MAX_EDGE or not 0 < height <= ISP_LOGO_MAX_EDGE or
                    depth != 8 or color not in (2, 6) or compression or filtering or interlace):
                break
            image_header = chunk
            stride = 1 + width * (4 if color == 6 else 3)
        elif kind == b"IDAT" and image_header:
            compressed.extend(chunk)
        elif kind == b"IEND" and size == 0 and end == len(data) and compressed:
            decoder = zlib.decompressobj()
            limit = stride * height
            pixels = decoder.decompress(compressed, limit + 1)
            if (len(pixels) != limit or not decoder.eof or decoder.unused_data or
                    any(value > 4 for value in pixels[::stride])):
                break

            def png_chunk(tag, payload):
                return struct.pack(">I", len(payload)) + tag + payload + struct.pack(">I", zlib.crc32(tag + payload))

            return signature + png_chunk(b"IHDR", image_header) + png_chunk(b"IDAT", zlib.compress(pixels)) + png_chunk(b"IEND", b"")
        elif not (kind[0] & 32):  # Reject unknown critical chunks.
            break
        offset = end
    raise ValueError("Invalid logo PNG")


@app.get("/api/v1/client/internet-providers/{provider}/logo")
def get_internet_provider_logo(provider: str):
    override, default = internet_provider_logo_paths(provider)
    try:
        try:
            image = override.read_bytes()
            source = "custom"
        except FileNotFoundError:
            image = default.read_bytes()
            source = "default"
    except FileNotFoundError:
        raise HTTPException(status_code=404, detail="لوگو پیدا نشد")
    return Response(image, media_type="image/png", headers={
        "Cache-Control": "no-store",
        "X-Content-Type-Options": "nosniff",
        "X-SeyyedVPN-Logo": source,
    })


_ISP_RANGES_CACHE = {"mtime": 0.0, "v4": ([], [], []), "v6": ([], [], [])}
_ISP_LIVE_WHOIS_CACHE: dict[str, tuple[float, str]] = {}
_ISP_ASN_MAP = {
    "197207": "mci",
    "44244": "irancell",
    "57218": "rightel",
    "34369": "shatelmobile",
    "49100": "pishgaman",
    "3263": "pishgaman",
    "34918": "pishgaman",
    "31549": "shatel",
    "205647": "shatel",
    "43754": "asiatech",
    "41689": "asiatech",
    "58224": "tci",
    "56402": "hiweb",
    "16322": "parsonline",
    "60976": "parsonline",
    "50810": "mobinnet",
    "47330": "mobinnet",
    "39501": "sabanet",
    "24631": "fanap",
    "25124": "datak",
}


def _load_isp_ranges():
    deployed = ISP_LOGO_DEFAULTS / "ranges.tsv"
    src = deployed if deployed.is_file() else BASE_DIR.parent / "windows/Assets/InternetProviders/ranges.tsv"
    if not src.is_file():
        return _ISP_RANGES_CACHE["v4"], _ISP_RANGES_CACHE["v6"]
    mt = src.stat().st_mtime
    if mt == _ISP_RANGES_CACHE["mtime"]:
        return _ISP_RANGES_CACHE["v4"], _ISP_RANGES_CACHE["v6"]
    v4_s, v4_e, v4_p = [], [], []
    v6_s, v6_e, v6_p = [], [], []
    with src.open(encoding="utf-8") as f:
        for line in f:
            if not line.strip() or line.startswith("#"):
                continue
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 3:
                continue
            a = ipaddress.ip_address(parts[0].strip())
            b = ipaddress.ip_address(parts[1].strip())
            if a.version == 4:
                v4_s.append(int(a)); v4_e.append(int(b)); v4_p.append(parts[2].strip())
            else:
                v6_s.append(int(a)); v6_e.append(int(b)); v6_p.append(parts[2].strip())
    _ISP_RANGES_CACHE["v4"] = (v4_s, v4_e, v4_p)
    _ISP_RANGES_CACHE["v6"] = (v6_s, v6_e, v6_p)
    _ISP_RANGES_CACHE["mtime"] = mt
    return _ISP_RANGES_CACHE["v4"], _ISP_RANGES_CACHE["v6"]


def _resolve_isp_for_ip_sync(ip_str: str) -> str:
    try:
        addr = ipaddress.ip_address(ip_str)
    except ValueError:
        return ""
    if addr.is_private or addr.is_loopback or addr.is_link_local:
        return ""
    if addr.version == 6 and addr.ipv4_mapped:
        addr = addr.ipv4_mapped
    v4, v6 = _load_isp_ranges()
    starts, ends, provs = v4 if addr.version == 4 else v6
    if starts:
        val = int(addr)
        idx = bisect.bisect_right(starts, val) - 1
        if idx >= 0 and val <= ends[idx]:
            return provs[idx]
    return ""


async def _resolve_isp_with_ripe_fallback(ip_str: str) -> str:
    isp = _resolve_isp_for_ip_sync(ip_str)
    if isp:
        return isp
    now = time.time()
    cached = _ISP_LIVE_WHOIS_CACHE.get(ip_str)
    if cached and now - cached[0] < 86400:
        return cached[1]
    resolved = ""
    try:
        async with httpx.AsyncClient(timeout=3.5) as client:
            r = await client.get(f"https://stat.ripe.net/data/network-info/data.json?resource={urllib.parse.quote(ip_str)}")
            if r.status_code == 200:
                asns = r.json().get("data", {}).get("asns", [])
                for asn in asns:
                    clean_asn = str(asn).lstrip("ASas").strip()
                    if clean_asn in _ISP_ASN_MAP:
                        resolved = _ISP_ASN_MAP[clean_asn]
                        break
            if not resolved:
                w = await client.get(f"https://stat.ripe.net/data/whois/data.json?resource={urllib.parse.quote(ip_str)}")
                if w.status_code == 200:
                    blob = w.text.lower()
                    for kw, pid in (
                        ("pishgaman", "pishgaman"),
                        ("shatel", "shatel"),
                        ("asiatech", "asiatech"),
                        ("parsonline", "parsonline"),
                        ("pars online", "parsonline"),
                        ("hiweb", "hiweb"),
                        ("mobinnet", "mobinnet"),
                        ("sabanet", "sabanet"),
                        ("fanap", "fanap"),
                        ("datak", "datak"),
                        ("rightel", "rightel"),
                        ("irancell", "irancell"),
                        ("mci", "mci"),
                        ("mcci", "mci"),
                        ("telecommunication company of iran", "tci"),
                    ):
                        if kw in blob:
                            resolved = pid
                            break
    except Exception:
        pass
    _ISP_LIVE_WHOIS_CACHE[ip_str] = (now, resolved)
    if len(_ISP_LIVE_WHOIS_CACHE) > 4096:
        _ISP_LIVE_WHOIS_CACHE.clear()
    return resolved


@app.get("/api/v1/client/my-ip")
async def get_client_my_ip(request: Request):
    ip_str = extract_client_ip(request)
    isp_id = await _resolve_isp_with_ripe_fallback(ip_str) if ip_str else ""
    cat = internet_provider_catalog()
    fa_name, en_name = cat.get(isp_id, ("", "")) if isp_id else ("", "")
    return {
        "ok": bool(ip_str),
        "ip": ip_str,
        "isp_id": isp_id,
        "isp_name_fa": fa_name,
        "isp_name_en": en_name,
    }


@app.get("/api/admin/internet-provider-logos")
def admin_internet_provider_logos(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    return {"providers": [
        {"id": key, "name_fa": fa, "name_en": en, "custom": (ISP_LOGO_OVERRIDES / f"{key}.png").is_file()}
        for key, (fa, en) in internet_provider_catalog().items()
    ]}


@app.put("/api/admin/internet-provider-logos/{provider}")
async def admin_upload_internet_provider_logo(provider: str, request: Request,
                                            authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    override, _ = internet_provider_logo_paths(provider)
    if request.headers.get("content-type", "").split(";", 1)[0].strip().lower() != "image/png":
        raise HTTPException(status_code=415, detail="تصویر باید به صورت PNG ارسال شود")
    data = bytearray()
    async for chunk in request.stream():
        if len(data) + len(chunk) > ISP_LOGO_MAX_BYTES:
            raise HTTPException(status_code=413, detail="حجم تصویر بیش از حد مجاز است")
        data.extend(chunk)
    try:
        png = normalize_logo_png(bytes(data))
    except (ValueError, zlib.error):
        raise HTTPException(status_code=422, detail="تصویر PNG معتبر نیست")

    ISP_LOGO_OVERRIDES.mkdir(mode=0o700, parents=True, exist_ok=True)
    temp_path = None
    try:
        with tempfile.NamedTemporaryFile(dir=ISP_LOGO_OVERRIDES, delete=False) as temp:
            temp_path = Path(temp.name)
            temp.write(png)
        temp_path.replace(override)
    finally:
        if temp_path:
            temp_path.unlink(missing_ok=True)
    return {"ok": True}


@app.delete("/api/admin/internet-provider-logos/{provider}")
def admin_reset_internet_provider_logo(provider: str, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    override, _ = internet_provider_logo_paths(provider)
    override.unlink(missing_ok=True)
    return {"ok": True}


# ==================== ANONYMOUS CROWD ISP SERVER HEALTH MONITORING ====================

ISP_HEALTH_WINDOW_SECONDS = 6 * 3600
ISP_HEALTH_RETENTION_SECONDS = 48 * 3600


class IspProbeSample(BaseModel):
    server_key: str
    latency_ms: int


class IspProbesSubmitReq(BaseModel):
    isp_id: str
    samples: list[IspProbeSample]


def _classify_isp_health(ok_count: int, total_count: int, avg_ms: int, isp_fa: str, isp_en: str) -> dict:
    total = max(1, int(total_count))
    ok = max(0, int(ok_count))
    pct = round((ok * 100.0) / total, 1)
    ms_val = max(0, int(avg_ms or 0)) if ok > 0 else 0

    if pct < 45.0 and total >= 2:
        status = "outage"
        label_fa = f"اختلال موقت روی {isp_fa}"
        label_en = f"Outage on {isp_en}"
        short_fa = f"اختلال {isp_fa}"
        short_en = f"{isp_en} Outage"
    elif ok == 0:
        status = "degraded"
        label_fa = f"ناپایدار روی {isp_fa}"
        label_en = f"Unstable on {isp_en}"
        short_fa = f"ناپایدار {isp_fa}"
        short_en = f"{isp_en} Slow"
    elif pct < 75.0 or ms_val > 340:
        status = "degraded"
        label_fa = f"کند روی {isp_fa}"
        label_en = f"Slow on {isp_en}"
        short_fa = f"کند {isp_fa}"
        short_en = f"{isp_en} Slow"
    elif pct >= 88.0 and 0 < ms_val <= 170:
        status = "excellent"
        label_fa = f"پیشنهادی روی {isp_fa}"
        label_en = f"Best on {isp_en}"
        short_fa = f"پیشنهادی {isp_fa}"
        short_en = f"Best {isp_en}"
    else:
        status = "good"
        label_fa = f"پایدار روی {isp_fa}"
        label_en = f"Stable on {isp_en}"
        short_fa = f"پایدار {isp_fa}"
        short_en = f"Stable {isp_en}"

    return {
        "status": status,
        "avg_ms": ms_val,
        "success_rate": pct,
        "samples": total,
        "ok_samples": ok,
        "label_fa": label_fa,
        "label_en": label_en,
        "short_fa": short_fa,
        "short_en": short_en,
    }


def _query_client_isp_health(db: sqlite3.Connection, isp_id: str) -> dict:
    catalog = internet_provider_catalog()
    clean_isp = (isp_id or "").strip().lower()
    if clean_isp not in catalog:
        return {}
    isp_fa, isp_en = catalog[clean_isp]
    cutoff = int(time.time()) - ISP_HEALTH_WINDOW_SECONDS
    rows = db.execute(
        """SELECT server_key,
                  COUNT(*) AS total_cnt,
                  SUM(is_ok) AS ok_cnt,
                  COALESCE(AVG(CASE WHEN is_ok = 1 THEN latency_ms END), 0) AS avg_ok_ms,
                  MAX(reported_at) AS last_at
           FROM isp_server_probes
           WHERE isp_id = ? AND reported_at >= ?
           GROUP BY server_key""",
        (clean_isp, cutoff),
    ).fetchall()

    out = {}
    for r in rows:
        item = _classify_isp_health(r["ok_cnt"], r["total_cnt"], int(round(r["avg_ok_ms"] or 0)), isp_fa, isp_en)
        item["last_at"] = int(r["last_at"] or 0)
        out[r["server_key"]] = item
    return out


@app.post("/api/v1/client/isp-probes")
async def client_submit_isp_probes(
    req: IspProbesSubmitReq,
    authorization: Optional[str] = Header(default=None),
):
    isp_id = (req.isp_id or "").strip().lower()
    catalog = internet_provider_catalog()
    if isp_id not in catalog:
        raise HTTPException(status_code=400, detail="شناسه اپراتور معتبر نیست / Unknown ISP id")
    if not req.samples:
        return {"ok": True, "accepted": 0, "servers": {}}

    now = int(time.time())
    retention_cutoff = now - ISP_HEALTH_RETENTION_SECONDS
    with get_db() as db:
        _require_authenticated_account(db, authorization)
        valid_keys = {r["server_key"] for r in db.execute("SELECT server_key FROM server_catalog").fetchall()}

        inserts = []
        seen_keys = set()
        for sample in req.samples[:60]:
            skey = (sample.server_key or "").strip()
            if not skey or skey not in valid_keys or skey in seen_keys:
                continue
            ms = int(sample.latency_ms)
            if ms < 0 or ms > 15000:
                continue
            seen_keys.add(skey)
            inserts.append((skey, isp_id, ms, 1 if ms > 0 else 0, now))

        if inserts:
            db.executemany(
                "INSERT INTO isp_server_probes (server_key, isp_id, latency_ms, is_ok, reported_at) VALUES (?, ?, ?, ?, ?)",
                inserts,
            )
            db.execute("DELETE FROM isp_server_probes WHERE reported_at < ?", (retention_cutoff,))
            db.commit()

        servers_health = _query_client_isp_health(db, isp_id)
    isp_fa, isp_en = catalog[isp_id]
    return {
        "ok": True,
        "accepted": len(inserts),
        "isp_id": isp_id,
        "isp_name_fa": isp_fa,
        "isp_name_en": isp_en,
        "window_hours": 6,
        "servers": servers_health,
    }


@app.get("/api/v1/client/isp-health")
async def client_get_isp_health(
    isp_id: str = "",
    authorization: Optional[str] = Header(default=None),
):
    clean_isp = (isp_id or "").strip().lower()
    catalog = internet_provider_catalog()
    if clean_isp not in catalog:
        return {"ok": True, "isp_id": clean_isp, "window_hours": 6, "servers": {}}

    with get_db() as db:
        _require_authenticated_account(db, authorization)
        servers_health = _query_client_isp_health(db, clean_isp)

    isp_fa, isp_en = catalog[clean_isp]
    return {
        "ok": True,
        "isp_id": clean_isp,
        "isp_name_fa": isp_fa,
        "isp_name_en": isp_en,
        "window_hours": 6,
        "servers": servers_health,
    }


@app.get("/api/admin/isp-health")
async def admin_isp_health(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    catalog = internet_provider_catalog()
    now = int(time.time())
    cutoff = now - ISP_HEALTH_WINDOW_SECONDS

    with get_db() as db:
        srv_rows = db.execute(
            "SELECT * FROM server_catalog WHERE is_enabled = 1 ORDER BY sort_order ASC, id ASC"
        ).fetchall()
        probe_rows = db.execute(
            """SELECT server_key, isp_id,
                      COUNT(*) AS total_cnt,
                      SUM(is_ok) AS ok_cnt,
                      COALESCE(AVG(CASE WHEN is_ok = 1 THEN latency_ms END), 0) AS avg_ok_ms,
                      MAX(reported_at) AS last_at
               FROM isp_server_probes
               WHERE reported_at >= ?
               GROUP BY server_key, isp_id""",
            (cutoff,),
        ).fetchall()

    matrix: dict[str, dict[str, dict]] = {}
    isp_totals: dict[str, dict] = {
        k: {"total": 0, "ok": 0, "weighted_ms": 0}
        for k in catalog
    }
    total_probes = 0
    outage_pairs = 0
    best_pairs = 0
    active_server_keys = set()

    for r in probe_rows:
        skey = r["server_key"]
        isp_id = r["isp_id"]
        if isp_id not in catalog:
            continue
        isp_fa, isp_en = catalog[isp_id]
        tot = int(r["total_cnt"] or 0)
        ok = int(r["ok_cnt"] or 0)
        avg_ms = int(round(r["avg_ok_ms"] or 0))
        cell = _classify_isp_health(ok, tot, avg_ms, isp_fa, isp_en)
        cell["last_at"] = int(r["last_at"] or 0)
        matrix.setdefault(skey, {})[isp_id] = cell

        active_server_keys.add(skey)
        total_probes += tot
        if cell["status"] == "outage":
            outage_pairs += 1
        elif cell["status"] == "excellent":
            best_pairs += 1

        st = isp_totals[isp_id]
        st["total"] += tot
        st["ok"] += ok
        if ok > 0 and avg_ms > 0:
            st["weighted_ms"] += avg_ms * ok

    isps_list = []
    active_isps = 0
    for isp_id, (fa, en) in catalog.items():
        st = isp_totals[isp_id]
        tot = st["total"]
        ok = st["ok"]
        if tot > 0:
            active_isps += 1
        isps_list.append({
            "id": isp_id,
            "name_fa": fa,
            "name_en": en,
            "total_samples": tot,
            "success_rate": round((ok * 100.0) / tot, 1) if tot > 0 else 0.0,
            "avg_ms": int(round(st["weighted_ms"] / ok)) if ok > 0 else 0,
        })

    servers_list = []
    for s in srv_rows:
        cc = (s["country_code"] or "GL").upper()
        fa_def = _COUNTRY_BY_CODE.get(cc, _COUNTRY_BY_CODE["GL"])["fa"]
        en_def = _COUNTRY_BY_CODE.get(cc, _COUNTRY_BY_CODE["GL"])["en"]
        servers_list.append({
            "id": s["id"],
            "server_key": s["server_key"],
            "country_code": cc,
            "name_fa": (s["custom_name_fa"] or "").strip() or fa_def,
            "name_en": (s["custom_name_en"] or "").strip() or en_def,
            "raw_remark": s["raw_remark"] or "",
            "protocol": s["protocol"] or "vless",
            "host": s["host"] or "",
            "port": s["port"] or 443,
        })

    return {
        "ok": True,
        "window_hours": 6,
        "generated_at": now,
        "summary": {
            "total_probes": total_probes,
            "active_isps": active_isps,
            "active_servers": len(active_server_keys),
            "outage_pairs": outage_pairs,
            "best_pairs": best_pairs,
        },
        "isps": isps_list,
        "servers": servers_list,
        "matrix": matrix,
    }


@app.delete("/api/admin/isp-health")
async def admin_clear_isp_health(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        db.execute("DELETE FROM isp_server_probes")
        db.commit()
    return {"ok": True}


# ==================== MY INTERNET STATUS & ROUTE RADAR API ====================

ROUTE_RADAR_META = {
    "ipv4_direct": ("IPv4 مستقیم", "Direct IPv4"),
    "ipv6_direct": ("IPv6 مستقیم", "Direct IPv6"),
    "warp_chain": ("مسیر با WARP", "WARP Route"),
}
ROUTE_RADAR_RETENTION_SECONDS = 48 * 3600
ACTIVE_LINK_TTL_SECONDS = 95
RADAR_MIN_UNIQUE_DEVICES = 3
RADAR_MIN_SAMPLES = 5
MOBILE_ISP_IDS = {"mci", "irancell", "rightel", "shatelmobile"}


def _build_radar_server_directory(db: sqlite3.Connection) -> tuple[dict[str, dict], dict[str, str]]:
    srv_by_key: dict[str, dict] = {}
    legacy_alias: dict[str, str] = {}
    city_counts_fa: dict[tuple[str, str], int] = {}
    city_seen_fa: dict[tuple[str, str], int] = {}
    raw_items: list[tuple[str, dict, str, str]] = []

    for s in db.execute(
        "SELECT * FROM server_catalog ORDER BY is_enabled DESC, sort_order ASC, id ASC"
    ).fetchall():
        ck = (s["server_key"] or "").strip()
        if not ck:
            continue
        cc = (s["country_code"] or "GL").upper()
        fa_def = _COUNTRY_BY_CODE.get(cc, _COUNTRY_BY_CODE["GL"])["fa"]
        en_def = _COUNTRY_BY_CODE.get(cc, _COUNTRY_BY_CODE["GL"])["en"]
        proto = ((s["protocol"] if "protocol" in s.keys() else "vless") or "vless").strip().upper()
        td = max(0, int((s["total_down_bytes"] if "total_down_bytes" in s.keys() else 0) or 0))
        tu = max(0, int((s["total_up_bytes"] if "total_up_bytes" in s.keys() else 0) or 0))
        mult = float((s["traffic_multiplier"] if "traffic_multiplier" in s.keys() and s["traffic_multiplier"] is not None else 1.0))
        city_fa = (s["city_fa"] if "city_fa" in s.keys() else "") or ""
        city_en = (s["city_en"] if "city_en" in s.keys() else "") or ""
        base_fa = (s["custom_name_fa"] or "").strip() or city_fa.strip() or fa_def
        base_en = (s["custom_name_en"] or "").strip() or city_en.strip() or en_def
        raw_items.append((ck, {
            "server_key": ck,
            "country_code": cc,
            "protocol": proto,
            "city_fa": city_fa.strip(),
            "city_en": city_en.strip(),
            "traffic_multiplier": round(mult, 2),
            "server_total_bytes": td + tu,
        }, base_fa, base_en))
        city_counts_fa[(cc, base_fa.lower())] = city_counts_fa.get((cc, base_fa.lower()), 0) + 1
        base_k = ck.split("?", 1)[0].strip().lower()
        if base_k and base_k not in legacy_alias:
            legacy_alias[base_k] = ck

    for g in db.execute(
        "SELECT * FROM global_extra_links ORDER BY is_enabled DESC, sort_order ASC, id ASC"
    ).fetchall():
        ck = f"global_{g['id']}"
        cc = (g["country_code"] or "GL").upper()
        fa_def = _COUNTRY_BY_CODE.get(cc, _COUNTRY_BY_CODE["GL"])["fa"]
        en_def = _COUNTRY_BY_CODE.get(cc, _COUNTRY_BY_CODE["GL"])["en"]
        raw_u = (g["raw_uri"] or "").strip().lower()
        if raw_u.startswith("aether://"):
            proto = "AETHER"
        elif "://" in raw_u:
            proto = raw_u.split("://", 1)[0].upper()
        else:
            proto = "AETHER"
        td = max(0, int((g["total_down_bytes"] if "total_down_bytes" in g.keys() else 0) or 0))
        tu = max(0, int((g["total_up_bytes"] if "total_up_bytes" in g.keys() else 0) or 0))
        mult = float((g["traffic_multiplier"] if "traffic_multiplier" in g.keys() and g["traffic_multiplier"] is not None else 1.0))
        city_fa = (g["city_fa"] if "city_fa" in g.keys() else "") or ""
        city_en = (g["city_en"] if "city_en" in g.keys() else "") or ""
        base_fa = (g["custom_name_fa"] or "").strip() or city_fa.strip() or fa_def
        base_en = (g["custom_name_en"] or "").strip() or city_en.strip() or en_def
        raw_items.append((ck, {
            "server_key": ck,
            "country_code": cc,
            "protocol": proto,
            "city_fa": city_fa.strip(),
            "city_en": city_en.strip(),
            "traffic_multiplier": round(mult, 2),
            "server_total_bytes": td + tu,
        }, base_fa, base_en))
        city_counts_fa[(cc, base_fa.lower())] = city_counts_fa.get((cc, base_fa.lower()), 0) + 1

    for sh in db.execute(
        "SELECT * FROM ssh_servers ORDER BY is_enabled DESC, sort_order ASC, id ASC"
    ).fetchall():
        ck = f"ssh_{sh['id']}"
        cc = (sh["country_code"] or "GL").upper()
        fa_def = _COUNTRY_BY_CODE.get(cc, _COUNTRY_BY_CODE["GL"])["fa"]
        en_def = _COUNTRY_BY_CODE.get(cc, _COUNTRY_BY_CODE["GL"])["en"]
        td = max(0, int((sh["total_down_bytes"] if "total_down_bytes" in sh.keys() else 0) or 0))
        tu = max(0, int((sh["total_up_bytes"] if "total_up_bytes" in sh.keys() else 0) or 0))
        mult = float((sh["traffic_multiplier"] if "traffic_multiplier" in sh.keys() and sh["traffic_multiplier"] is not None else 1.0))
        city_fa = (sh["city_fa"] if "city_fa" in sh.keys() else "") or ""
        city_en = (sh["city_en"] if "city_en" in sh.keys() else "") or ""
        base_fa = (sh["name_fa"] or "").strip() or city_fa.strip() or fa_def
        base_en = (sh["name_en"] or "").strip() or city_en.strip() or en_def
        raw_items.append((ck, {
            "server_key": ck,
            "country_code": cc,
            "protocol": "SSH",
            "city_fa": city_fa.strip(),
            "city_en": city_en.strip(),
            "traffic_multiplier": round(mult, 2),
            "server_total_bytes": td + tu,
        }, base_fa, base_en))
        city_counts_fa[(cc, base_fa.lower())] = city_counts_fa.get((cc, base_fa.lower()), 0) + 1

    for ck, obj, base_fa, base_en in raw_items:
        k_freq = (obj["country_code"], base_fa.lower())
        if city_counts_fa.get(k_freq, 0) > 1 and not re.search(r"\d+$", base_fa):
            seq = city_seen_fa.get(k_freq, 0) + 1
            city_seen_fa[k_freq] = seq
            obj["name_fa"] = f"{base_fa} {seq}"
            obj["name_en"] = f"{base_en} {seq}" if not re.search(r"\d+$", base_en) else base_en
        else:
            obj["name_fa"] = base_fa
            obj["name_en"] = base_en
        srv_by_key[ck] = obj

    return srv_by_key, legacy_alias


def _resolve_radar_server_meta(
    raw_skey: str,
    srv_by_key: dict[str, dict],
    legacy_alias: dict[str, str],
) -> tuple[str, Optional[dict]]:
    sk = (raw_skey or "").strip()
    if not sk:
        return "", None
    if sk in srv_by_key:
        return sk, srv_by_key[sk]
    low_base = sk.split("?", 1)[0].strip().lower()
    if low_base in legacy_alias:
        ck = legacy_alias[low_base]
        return ck, srv_by_key.get(ck)
    for k, meta in srv_by_key.items():
        if k.lower() == sk.lower():
            return k, meta
    proto = "AETHER" if sk.startswith("global_") else ("SSH" if sk.startswith("ssh_") else (sk.split("://", 1)[0].upper() if "://" in sk else "VLESS"))
    fallback = {
        "server_key": sk,
        "country_code": "GL",
        "protocol": proto,
        "name_fa": f"سرور {proto}",
        "name_en": f"{proto} Server",
        "traffic_multiplier": 1.0,
        "server_total_bytes": 0,
    }
    srv_by_key[sk] = fallback
    return sk, fallback


def _touch_active_radar_link_from_headers(
    db: sqlite3.Connection,
    x_isp_id: Optional[str],
    x_active_server_key: Optional[str],
    x_active_route: Optional[str],
    x_radar_hash: Optional[str],
    cip: str = "",
    dev: Optional[sqlite3.Row] = None,
    allow_clear_on_empty: bool = False,
):
    now = int(time.time())
    rhash = (x_radar_hash or "").strip()[:64]
    if len(rhash) < 12 and dev is not None and "device_id" in dev.keys() and dev["device_id"]:
        day_k = datetime.fromtimestamp(now, tz=timezone.utc).strftime("%Y-%m-%d")
        rhash = hashlib.sha256(f"svpn-auto-radar|{day_k}|{dev['device_id']}".encode("utf-8")).hexdigest()[:24]

    skey = _canonicalize_single_server_key(db, x_active_server_key)
    if not skey:
        if allow_clear_on_empty and len(rhash) >= 12:
            db.execute("DELETE FROM isp_active_links WHERE reporter_hash = ?", (rhash,))
        return

    if len(rhash) < 12:
        return

    catalog = internet_provider_catalog()
    isp_id = (x_isp_id or "").strip().lower()
    if isp_id not in catalog:
        isp_id = _resolve_device_isp_for_telemetry(db, x_isp_id, rhash, cip, dev)
    if not isp_id or isp_id not in catalog:
        return

    rkey = (x_active_route or "ipv4_direct").strip().lower()
    if rkey not in ROUTE_RADAR_META:
        rkey = "ipv4_direct"

    db.execute(
        """INSERT INTO isp_active_links (reporter_hash, isp_id, server_key, route_key, latency_ms, updated_at)
           VALUES (?, ?, ?, ?, 0, ?)
           ON CONFLICT(reporter_hash) DO UPDATE SET
               isp_id = excluded.isp_id,
               server_key = excluded.server_key,
               route_key = excluded.route_key,
               latency_ms = CASE
                   WHEN isp_active_links.server_key = excluded.server_key AND isp_active_links.latency_ms > 0
                   THEN isp_active_links.latency_ms
                   ELSE 0
               END,
               updated_at = excluded.updated_at""",
        (rhash, isp_id, skey, rkey, now),
    )


class RouteRadarReportReq(BaseModel):
    isp_id: str = ""
    route_key: str = "ipv4_direct"
    route_type: Optional[str] = None
    reporter_hash: str = ""
    is_ok: bool = True
    success: Optional[bool] = None
    latency_ms: int = 0
    server_key: str = ""
    disconnected: bool = False
    clear_active: Optional[bool] = None
    connected_now: Optional[bool] = None


def _format_ago_fa_en(ts: int, now: int) -> tuple[str, str]:
    if ts <= 0:
        return "—", "—"
    diff = max(0, now - ts)
    if diff < 60:
        return "همین الان", "Just now"
    mins = diff // 60
    if mins < 60:
        return f"{mins} دقیقه پیش", f"{mins}m ago"
    hrs = mins // 60
    return f"{hrs} ساعت پیش", f"{hrs}h ago"


def _build_route_radar_payload(db: sqlite3.Connection, user_isp_id: str, window: str) -> dict:
    catalog = internet_provider_catalog()
    now = int(time.time())
    win_norm = "60m" if str(window or "").strip().lower() in ("60", "60m", "1h") else "15m"
    win_sec = 3600 if win_norm == "60m" else 900
    radar_cutoff = now - win_sec
    active_cutoff = now - ACTIVE_LINK_TTL_SECONDS

    srv_by_key, legacy_alias = _build_radar_server_directory(db)

    # Live active tunnel connections per (isp_id) and (isp_id, canonical_server_key)
    active_rows = db.execute(
        """SELECT isp_id, server_key, route_key,
                  COUNT(*) AS cnt,
                  COALESCE(AVG(CASE WHEN latency_ms > 0 THEN latency_ms END), 0) AS avg_live_ms,
                  SUM(CASE WHEN latency_ms > 0 THEN 1 ELSE 0 END) AS ms_cnt
           FROM isp_active_links
           WHERE updated_at >= ? AND TRIM(COALESCE(server_key, '')) != ''
           GROUP BY isp_id, server_key, route_key""",
        (active_cutoff,),
    ).fetchall()
    isp_srv_online: dict[str, dict[str, int]] = {}
    isp_srv_live_ms_num: dict[str, dict[str, float]] = {}
    isp_srv_live_ms_den: dict[str, dict[str, int]] = {}
    isp_route_online: dict[str, dict[str, int]] = {}
    for r in active_rows:
        iid = (r["isp_id"] or "").strip().lower()
        if iid not in catalog:
            continue
        raw_sk = (r["server_key"] or "").strip()
        ck, meta = _resolve_radar_server_meta(raw_sk, srv_by_key, legacy_alias)
        if not ck or not meta:
            continue
        cnt = int(r["cnt"] or 0)
        if cnt <= 0:
            continue
        rk = r["route_key"] or "ipv4_direct"
        isp_route_online.setdefault(iid, {})[rk] = isp_route_online.get(iid, {}).get(rk, 0) + cnt
        isp_srv_online.setdefault(iid, {})[ck] = isp_srv_online.get(iid, {}).get(ck, 0) + cnt
        ms_c = int(r["ms_cnt"] or 0)
        avg_l = float(r["avg_live_ms"] or 0.0)
        if ms_c > 0 and avg_l > 0:
            isp_srv_live_ms_num.setdefault(iid, {})[ck] = isp_srv_live_ms_num.get(iid, {}).get(ck, 0.0) + (avg_l * ms_c)
            isp_srv_live_ms_den.setdefault(iid, {})[ck] = isp_srv_live_ms_den.get(iid, {}).get(ck, 0) + ms_c

    isp_online: dict[str, int] = {
        iid: sum(smap.values()) for iid, smap in isp_srv_online.items()
    }

    # Per-(isp_id, server_key) cumulative passed data
    traffic_by_isp_srv: dict[str, dict[str, tuple[int, int, int]]] = {}
    try:
        tr_rows = db.execute(
            "SELECT isp_id, server_key, down_bytes, up_bytes, connected_seconds FROM isp_server_traffic"
        ).fetchall()
        for tr in tr_rows:
            iid = (tr["isp_id"] or "").strip().lower()
            if iid not in catalog:
                continue
            raw_sk = (tr["server_key"] or "").strip()
            if not raw_sk:
                continue
            ck = raw_sk if raw_sk in srv_by_key else legacy_alias.get(raw_sk.split("?", 1)[0].strip().lower(), raw_sk)
            d_b = max(0, int(tr["down_bytes"] or 0))
            u_b = max(0, int(tr["up_bytes"] or 0))
            s_c = max(0, int(tr["connected_seconds"] or 0))
            if d_b <= 0 and u_b <= 0:
                continue
            prev_d, prev_u, prev_s = traffic_by_isp_srv.get(iid, {}).get(ck, (0, 0, 0))
            traffic_by_isp_srv.setdefault(iid, {})[ck] = (prev_d + d_b, prev_u + u_b, prev_s + s_c)
    except Exception:
        pass

    # Deduplicated route radar stats over window
    radar_rows = db.execute(
        """SELECT isp_id, route_key,
                  COUNT(*) AS total_cnt,
                  SUM(is_ok) AS ok_cnt,
                  COUNT(DISTINCT reporter_hash) AS uniq_devs,
                  COALESCE(AVG(CASE WHEN is_ok = 1 AND latency_ms > 0 THEN latency_ms END), 0) AS avg_ok_ms,
                  MAX(CASE WHEN is_ok = 1 THEN reported_at ELSE 0 END) AS last_ok_at
           FROM isp_route_radar
           WHERE reported_at >= ?
           GROUP BY isp_id, route_key""",
        (radar_cutoff,),
    ).fetchall()
    radar_map: dict[tuple[str, str], sqlite3.Row] = {
        (r["isp_id"], r["route_key"]): r for r in radar_rows
    }

    # Per-server probes on each ISP over at least 1h for server quality alongside online count
    probe_cutoff = now - max(win_sec, 3600)
    probe_rows = db.execute(
        """SELECT isp_id, server_key,
                  COUNT(*) AS total_cnt,
                  SUM(is_ok) AS ok_cnt,
                  COALESCE(AVG(CASE WHEN is_ok = 1 THEN latency_ms END), 0) AS avg_ok_ms
           FROM isp_server_probes
           WHERE reported_at >= ?
           GROUP BY isp_id, server_key""",
        (probe_cutoff,),
    ).fetchall()
    probes_by_isp: dict[str, dict[str, dict]] = {}
    for pr in probe_rows:
        iid = (pr["isp_id"] or "").strip().lower()
        raw_sk = (pr["server_key"] or "").strip()
        if iid not in catalog or not raw_sk:
            continue
        ck = raw_sk if raw_sk in srv_by_key else legacy_alias.get(raw_sk.split("?", 1)[0].strip().lower(), "")
        if not ck or ck not in srv_by_key:
            continue
        tot = int(pr["total_cnt"] or 0)
        ok = int(pr["ok_cnt"] or 0)
        avg_p_ms = int(round(pr["avg_ok_ms"] or 0))
        prev = probes_by_isp.get(iid, {}).get(ck)
        if prev:
            new_tot = prev["total"] + tot
            new_ok = prev["ok"] + ok
            w_ms = ((prev["avg_ms"] * prev["ok"]) + (avg_p_ms * ok)) / new_ok if new_ok > 0 else 0
            probes_by_isp[iid][ck] = {
                "total": new_tot,
                "ok": new_ok,
                "pct": round((new_ok * 100.0) / new_tot, 1) if new_tot > 0 else 0.0,
                "avg_ms": int(round(w_ms)),
            }
        else:
            probes_by_isp.setdefault(iid, {})[ck] = {
                "total": tot,
                "ok": ok,
                "pct": round((ok * 100.0) / tot, 1) if tot > 0 else 0.0,
                "avg_ms": avg_p_ms,
            }

    clean_user_isp = (user_isp_id or "").strip().lower()
    if clean_user_isp not in catalog:
        clean_user_isp = ""

    total_online_global = sum(isp_online.values())

    def build_isp_card(iid: str) -> dict:
        isp_fa, isp_en = catalog[iid]
        online_now = isp_online.get(iid, 0)
        routes_list = []
        best_route_obj = None
        best_route_score = -1.0
        tot_radar_tests = 0
        tot_radar_ok = 0
        max_unique = 0

        for rkey, (rfa, ren) in ROUTE_RADAR_META.items():
            rr = radar_map.get((iid, rkey))
            ok_c = int(rr["ok_cnt"] or 0) if rr else 0
            tot_c = int(rr["total_cnt"] or 0) if rr else 0
            uniq = int(rr["uniq_devs"] or 0) if rr else 0
            avg_ms = int(round(rr["avg_ok_ms"] or 0)) if rr and ok_c > 0 else 0
            last_ok = int(rr["last_ok_at"] or 0) if rr else 0
            ago_fa, ago_en = _format_ago_fa_en(last_ok, now)
            sufficient = (uniq >= RADAR_MIN_UNIQUE_DEVICES and tot_c >= RADAR_MIN_SAMPLES)
            pct = round((ok_c * 100.0) / tot_c, 1) if tot_c > 0 else 0.0
            tot_radar_tests += tot_c
            tot_radar_ok += ok_c
            if uniq > max_unique:
                max_unique = uniq

            route_obj = {
                "route_key": rkey,
                "title_fa": rfa,
                "title_en": ren,
                "ok_count": ok_c,
                "total_count": tot_c,
                "unique_devices": uniq,
                "online_count": isp_route_online.get(iid, {}).get(rkey, 0),
                "success_rate": pct,
                "avg_ms": avg_ms,
                "last_ok_at": last_ok,
                "last_ok_fa": ago_fa,
                "last_ok_en": ago_en,
                "sufficient": sufficient,
                "recommended": False,
            }
            routes_list.append(route_obj)
            if sufficient and pct >= 55.0:
                rscore = pct - (avg_ms * 0.03 if avg_ms > 0 else 10.0)
                if rscore > best_route_score:
                    best_route_score = rscore
                    best_route_obj = route_obj

        if best_route_obj is not None:
            best_route_obj["recommended"] = True

        # Active & traffic-bearing server links on this ISP (NO truncation — all connected servers included!)
        srv_online_map = isp_srv_online.get(iid, {})
        srv_probe_map = probes_by_isp.get(iid, {})
        srv_tr_map = traffic_by_isp_srv.get(iid, {})
        link_keys = set(srv_online_map.keys()) | set(srv_probe_map.keys()) | set(srv_tr_map.keys())
        active_links = []
        probe_ok_sum = 0
        probe_tot_sum = 0
        for skey in link_keys:
            meta = srv_by_key.get(skey)
            if not meta:
                continue
            on_cnt = srv_online_map.get(skey, 0)
            pr = srv_probe_map.get(skey)
            if pr:
                probe_ok_sum += pr["ok"]
                probe_tot_sum += pr["total"]
            tr_d, tr_u, _ = srv_tr_map.get(skey, (0, 0, 0))
            tr_tot = tr_d + tr_u
            if on_cnt <= 0 and tr_tot <= 0 and not pr:
                continue
            pct_s = pr["pct"] if pr else (100.0 if on_cnt > 0 else 0.0)
            live_den = isp_srv_live_ms_den.get(iid, {}).get(skey, 0)
            live_ms = int(round(isp_srv_live_ms_num[iid][skey] / live_den)) if live_den > 0 else 0
            ms_s = live_ms if live_ms > 0 else (pr["avg_ms"] if pr else 0)
            active_links.append({
                "server_key": skey,
                "country_code": meta["country_code"],
                "protocol": meta.get("protocol", "VLESS"),
                "name_fa": meta["name_fa"],
                "name_en": meta["name_en"],
                "online_count": on_cnt,
                "success_rate": pct_s,
                "avg_ms": ms_s,
                "traffic_multiplier": meta.get("traffic_multiplier", 1.0),
                "passed_bytes": tr_tot,
                "down_bytes": tr_d,
                "up_bytes": tr_u,
                "server_total_bytes": meta.get("server_total_bytes", 0),
            })
        active_links.sort(key=lambda x: (
            0 if x["online_count"] > 0 else 1,
            -x["online_count"],
            -x["passed_bytes"],
            -x["success_rate"],
            x["avg_ms"] if x["avg_ms"] > 0 else 9999,
        ))

        isp_down_total = sum(v[0] for v in srv_tr_map.values())
        isp_up_total = sum(v[1] for v in srv_tr_map.values())
        isp_passed_total = isp_down_total + isp_up_total
        connected_srv_cnt = sum(1 for x in active_links if x["online_count"] > 0)
        share_pct = round((online_now * 100.0) / total_online_global, 1) if total_online_global > 0 and online_now > 0 else 0.0

        # Overall ISP network stability classification
        has_enough_radar = any(r["sufficient"] for r in routes_list)
        if has_enough_radar:
            overall_pct = max((r["success_rate"] for r in routes_list if r["sufficient"]), default=0.0)
        elif probe_tot_sum >= 5:
            overall_pct = round((probe_ok_sum * 100.0) / probe_tot_sum, 1)
        elif tot_radar_tests > 0:
            overall_pct = round((tot_radar_ok * 100.0) / tot_radar_tests, 1)
        elif online_now >= 2:
            overall_pct = 96.0
        else:
            overall_pct = 0.0

        has_confident_signal = has_enough_radar or probe_tot_sum >= 6 or online_now >= 2
        if not has_confident_signal:
            if online_now > 0 or tot_radar_tests > 0:
                net_status, st_fa, st_en = "limited", "فعال", "Active"
                score = 65.0 + min(online_now, 10)
            else:
                net_status, st_fa, st_en = "insufficient", "بدون اتصال فعال", "Idle"
                score = 0.0
        elif overall_pct >= 84.0:
            net_status, st_fa, st_en = "stable", "پایدار", "Stable"
            score = overall_pct + min(online_now * 0.5, 10.0)
        elif overall_pct >= 62.0:
            net_status, st_fa, st_en = "fair", "نسبتاً پایدار", "Fair"
            score = overall_pct + min(online_now * 0.3, 6.0)
        elif overall_pct >= 35.0:
            net_status, st_fa, st_en = "unstable", "ناپایدار", "Unstable"
            score = overall_pct
        else:
            net_status, st_fa, st_en = "outage", "اختلال شدید", "Outage"
            score = overall_pct

        return {
            "isp_id": iid,
            "name_fa": isp_fa,
            "name_en": isp_en,
            "category": "mobile" if iid in MOBILE_ISP_IDS else "broadband",
            "status": net_status,
            "status_fa": st_fa,
            "status_en": st_en,
            "score": round(score, 1),
            "success_rate": overall_pct,
            "online_count": online_now,
            "share_pct": share_pct,
            "connected_servers_count": connected_srv_cnt,
            "total_passed_bytes": isp_passed_total,
            "total_down_bytes": isp_down_total,
            "total_up_bytes": isp_up_total,
            "total_tests": tot_radar_tests,
            "recommended_route_key": best_route_obj["route_key"] if best_route_obj else "",
            "recommended_route_fa": best_route_obj["title_fa"] if best_route_obj else "",
            "recommended_route_en": best_route_obj["title_en"] if best_route_obj else "",
            "routes": routes_list,
            "active_links": active_links,
        }

    cards = {iid: build_isp_card(iid) for iid in catalog}
    user_card = cards.get(clean_user_isp)
    others = [c for iid, c in cards.items() if iid != clean_user_isp]
    others.sort(key=lambda c: (
        -c["online_count"],
        -c["total_passed_bytes"],
        -len(c["active_links"]),
        c["name_fa"],
    ))

    total_online = sum(c["online_count"] for c in cards.values())
    total_tests = sum(c["total_tests"] for c in cards.values())
    total_passed_bytes = sum(c["total_passed_bytes"] for c in cards.values())
    active_isps_count = sum(1 for c in cards.values() if c["online_count"] > 0)

    all_sorted = sorted(cards.values(), key=lambda c: (-c["online_count"], -c["total_passed_bytes"], c["name_fa"]))
    top_isp = all_sorted[0] if all_sorted and all_sorted[0]["online_count"] > 0 else None
    top_isp_id = top_isp["isp_id"] if top_isp else ""
    top_isp_fa = top_isp["name_fa"] if top_isp else ""
    top_isp_en = top_isp["name_en"] if top_isp else ""
    top_isp_online = top_isp["online_count"] if top_isp else 0
    top_isp_share_pct = round((top_isp_online * 100.0) / total_online, 1) if total_online > 0 and top_isp_online > 0 else 0.0

    if top_isp is not None:
        verdict_fa = f"بیشترین اتصال زنده الان روی «{top_isp_fa}» است ({top_isp_online} از {total_online} متصل)"
        verdict_en = f"Most live connections right now: {top_isp_en} ({top_isp_online} of {total_online} online)"
    else:
        verdict_fa = "در حال حاضر اتصال زنده‌ای ثبت نشده است"
        verdict_en = "No active connections reported right now"

    return {
        "ok": True,
        "window": win_norm,
        "generated_at": now,
        "user_isp_id": clean_user_isp,
        "verdict_fa": verdict_fa,
        "verdict_en": verdict_en,
        "total_online": total_online,
        "active_isps_count": active_isps_count,
        "total_passed_bytes": total_passed_bytes,
        "total_tests": total_tests,
        "top_isp_id": top_isp_id,
        "top_isp_fa": top_isp_fa,
        "top_isp_en": top_isp_en,
        "top_isp_online": top_isp_online,
        "top_isp_share_pct": top_isp_share_pct,
        "user_isp": user_card,
        "other_isps": others,
    }


@app.post("/api/v1/client/route-radar/report")
async def client_report_route_radar(
    req: RouteRadarReportReq,
    authorization: Optional[str] = Header(default=None),
):
    isp_id = (req.isp_id or "").strip().lower()
    raw_rkey = (req.route_type or req.route_key or "ipv4_direct").strip().lower()
    rkey = raw_rkey if raw_rkey in ROUTE_RADAR_META else "ipv4_direct"
    rhash = (req.reporter_hash or "").strip()[:64]
    is_disc = bool(req.disconnected) or bool(req.clear_active) or (req.connected_now is False)
    eff_ok = req.is_ok if req.success is None else bool(req.success)
    catalog = internet_provider_catalog()

    with get_db() as db:
        _require_authenticated_account(db, authorization)
        if is_disc:
            if len(rhash) >= 12:
                db.execute("DELETE FROM isp_active_links WHERE reporter_hash = ?", (rhash,))
                db.commit()
            return {"ok": True, "cleared": True}

        if isp_id not in catalog:
            raise HTTPException(status_code=400, detail="شناسه اپراتور معتبر نیست / Unknown ISP id")
        if len(rhash) < 12:
            raise HTTPException(status_code=400, detail="شناسه موقت معتبر نیست / Invalid reporter hash")

        now = int(time.time())
        bucket = now // 900
        ms = max(0, min(int(req.latency_ms or 0), 20000))
        ok_int = 1 if eff_ok else 0

        db.execute(
            """INSERT INTO isp_route_radar
               (isp_id, route_key, bucket_id, reporter_hash, is_ok, latency_ms, reported_at)
               VALUES (?, ?, ?, ?, ?, ?, ?)
               ON CONFLICT(isp_id, route_key, bucket_id, reporter_hash) DO UPDATE SET
                   is_ok = excluded.is_ok,
                   latency_ms = excluded.latency_ms,
                   reported_at = excluded.reported_at""",
            (isp_id, rkey, bucket, rhash, ok_int, ms, now),
        )
        skey = _canonicalize_single_server_key(db, req.server_key)
        if ok_int == 1 and skey:
            db.execute(
                """INSERT INTO isp_active_links (reporter_hash, isp_id, server_key, route_key, latency_ms, updated_at)
                   VALUES (?, ?, ?, ?, ?, ?)
                   ON CONFLICT(reporter_hash) DO UPDATE SET
                       isp_id = excluded.isp_id,
                       server_key = excluded.server_key,
                       route_key = excluded.route_key,
                       latency_ms = CASE WHEN excluded.latency_ms > 0 THEN excluded.latency_ms ELSE isp_active_links.latency_ms END,
                       updated_at = excluded.updated_at""",
                (rhash, isp_id, skey, rkey, ms, now),
            )
        elif ok_int == 0:
            db.execute("DELETE FROM isp_active_links WHERE reporter_hash = ?", (rhash,))

        db.execute("DELETE FROM isp_route_radar WHERE reported_at < ?", (now - ROUTE_RADAR_RETENTION_SECONDS,))
        db.execute("DELETE FROM isp_active_links WHERE updated_at < ?", (now - 300,))
        db.commit()

    return {"ok": True}


@app.get("/api/v1/client/route-radar")
async def client_get_route_radar(
    isp_id: str = "",
    window: str = "15m",
    authorization: Optional[str] = Header(default=None),
):
    with get_db() as db:
        _require_authenticated_account(db, authorization)
        return _build_route_radar_payload(db, isp_id, window)


@app.get("/api/admin/route-radar")
async def admin_get_route_radar(
    window: str = "15m",
    authorization: Optional[str] = Header(default=None),
):
    verify_admin_header(authorization)
    with get_db() as db:
        return _build_route_radar_payload(db, "", window)


@app.delete("/api/admin/route-radar")
async def admin_clear_route_radar(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        db.execute("DELETE FROM isp_route_radar")
        db.execute("DELETE FROM isp_active_links")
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
        raise HTTPException(status_code=400, detail="فایل آپدیت یا لینک دانلود الزامی است")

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

class GlobalExtraLinkReq(BaseModel):
    raw_uri: str
    custom_name_fa: str = ""
    custom_name_en: str = ""
    country_code: str = "GL"
    is_enabled: bool = True
    sort_order: int = 50
    traffic_multiplier: float = 1.0


class AetherBuildReq(BaseModel):
    endpoint: str = "162.159.198.1:8443"
    protocol: str = "masque"
    scan: str = "balanced"
    ip: str = "both"
    transport: str = "h3"
    sni: str = ""
    noize: str = "auto"
    opener: str = "auto"
    fingerprint: str = "chrome"
    fragment: bool = False
    fragment_size: str = ""
    fragment_delay: str = ""
    ech: bool = False
    ech_dns: str = ""
    ech_domain: str = ""
    handshake_via: str = ""
    nat64: str = ""
    outer: str = ""
    inner: str = ""
    psiphon: str = "chain"
    psiphon_mode: str = "direct"
    psiphon_tactics: str = "auto"
    cdn_ips: str = ""
    cdn_sni: str = ""
    cdn_sets: str = ""
    region: str = "ES"
    extra_regions: list[str] = []
    tor: str = "off"
    tor_bridges: str = "auto"
    tor_relays: str = "auto"
    dns: str = ""
    exit_loc: str = ""
    custom_name_fa: str = ""
    custom_name_en: str = ""
    country_code: str = ""
    traffic_multiplier: float = 1.0
    sort_order: int = 45
    is_enabled: bool = True
    publish: bool = True


def _extract_aether_meta(uri: str) -> dict:
    try:
        raw = (uri or "").strip()
        if not raw.lower().startswith("aether://"):
            return {}
        no_scheme = raw[len("aether://"):]
        before_frag = no_scheme.split("#", 1)[0]
        q_str = before_frag.split("?", 1)[1] if "?" in before_frag else ""
        q = dict(urllib.parse.parse_qsl(q_str, keep_blank_values=False))
        reg = (q.get("region") or q.get("handshake_via") or q.get("exit_loc") or "").strip().upper()
        if "," in reg:
            reg = reg.split(",", 1)[0].lstrip("!").strip()
        reg = reg.lstrip("!")
        proto = (q.get("protocol") or "masque").strip().lower()
        psi = (q.get("psiphon") or "off").strip().lower()
        return {"region": reg if len(reg) == 2 else "", "protocol": proto, "psiphon": psi}
    except Exception:
        return {}


def build_canonical_aether_uri(req: AetherBuildReq, region_override: Optional[str] = None, remark_override: Optional[str] = None) -> str:
    proto = (req.protocol or "masque").strip().lower()
    if proto not in ("masque", "wg", "gool", "mim", "wg-over-masque"):
        proto = "masque"
    over_masque = proto in ("masque", "mim", "wg-over-masque")
    two_hops = proto in ("gool", "mim", "wg-over-masque")

    scan = (req.scan or "balanced").strip().lower()
    if scan not in ("turbo", "balanced", "thorough", "verified", "ironclad"):
        scan = "balanced"

    ip_ver = (req.ip or "both").strip().lower()
    if ip_ver not in ("v4", "v6", "both"):
        ip_ver = "both"

    transport = (req.transport or "h3").strip().lower()
    if transport not in ("h3", "h2"):
        transport = "h3"

    psiphon = (req.psiphon or "off").strip().lower()
    if psiphon not in ("off", "chain", "reverse", "only"):
        psiphon = "off"

    tor = (req.tor or "off").strip().lower()
    if tor not in ("off", "chain", "reverse", "only"):
        tor = "off"

    masque_over_h2 = over_masque and (transport == "h2" or tor == "reverse" or psiphon == "reverse")

    params: list[tuple[str, str]] = [
        ("protocol", proto),
        ("scan", scan),
    ]
    noize = (req.noize or "auto").strip().lower()
    if noize in ("off", "light", "firewall", "balanced", "gfw", "aggressive") and not masque_over_h2:
        params.append(("noize", noize))

    params.append(("ip", ip_ver))
    if (req.dns or "").strip():
        params.append(("dns", req.dns.strip()))
    if (req.exit_loc or "").strip():
        params.append(("exit_loc", req.exit_loc.strip().upper()))

    if over_masque:
        params.append(("transport", transport))
        sni = (req.sni or "").strip()
        if sni and sni != "www.chess.com":
            params.append(("sni", sni))
        if req.fragment:
            params.append(("fragment", "1"))
            if (req.fragment_size or "").strip():
                params.append(("fragment_size", req.fragment_size.strip()))
            if (req.fragment_delay or "").strip():
                params.append(("fragment_delay", req.fragment_delay.strip()))
        warp_used = psiphon != "only" and tor != "only"
        if req.ech and warp_used:
            params.append(("ech", "1"))
            if (req.ech_dns or "").strip():
                params.append(("ech_dns", req.ech_dns.strip()))
            if (req.ech_domain or "").strip():
                params.append(("ech_domain", req.ech_domain.strip()))
        fp = (req.fingerprint or "chrome").strip().lower()
        if fp and fp != "chrome":
            params.append(("fingerprint", fp))
        opener = (req.opener or "auto").strip().lower()
        if opener in ("stun", "quic-v2", "off") and not masque_over_h2:
            params.append(("opener", opener))

    hv = (req.handshake_via or "").strip().upper()
    if len(hv) == 2 and hv.isalpha() and over_masque and not masque_over_h2 and psiphon != "only" and tor != "only":
        params.append(("handshake_via", hv))
    else:
        hv = ""

    if two_hops:
        if (req.outer or "").strip():
            params.append(("outer", req.outer.strip()))
        if (req.inner or "").strip():
            params.append(("inner", req.inner.strip()))
    if proto == "wg-over-masque" and (req.nat64 or "").strip() and req.nat64.strip().lower() != "auto":
        params.append(("nat64", req.nat64.strip()))

    eff_region = (region_override if region_override is not None else (req.region or "")).strip().upper()
    if eff_region == "AUTO":
        eff_region = ""

    if psiphon != "off" or hv:
        if psiphon != "off":
            params.append(("psiphon", psiphon))
        p_mode = (req.psiphon_mode or "direct").strip().lower()
        if p_mode not in ("auto", "cdn", "direct"):
            p_mode = "direct"
        params.append(("psiphon_mode", p_mode))
        p_tac = (req.psiphon_tactics or "auto").strip().lower()
        if p_tac in ("on", "off"):
            params.append(("psiphon_tactics", p_tac))
        if p_mode != "direct":
            if (req.cdn_ips or "").strip():
                params.append(("cdn_ips", req.cdn_ips.strip()))
            if (req.cdn_sni or "").strip():
                params.append(("cdn_sni", req.cdn_sni.strip()))
            if (req.cdn_sets or "").strip():
                params.append(("cdn_sets", req.cdn_sets.strip()))
        if psiphon != "off" and len(eff_region) == 2 and eff_region.isalpha():
            params.append(("region", eff_region))

    if tor != "off":
        params.append(("tor", tor))
        tb = (req.tor_bridges or "auto").strip().lower()
        if tb not in ("auto", "first", "never", "own"):
            tb = "auto"
        params.append(("tor_bridges", tb))
        tr = (req.tor_relays or "auto").strip().lower()
        if tr not in ("auto", "only", "off"):
            tr = "auto"
        params.append(("tor_relays", tr))

    ep = "" if two_hops else (req.endpoint or "").strip()
    query_str = "&".join(f"{k}={urllib.parse.quote(str(v), safe=':,!')}" for k, v in params)
    remark = (remark_override or req.custom_name_fa or req.custom_name_en or "Aether").strip()
    return f"aether://{ep}?{query_str}#{urllib.parse.quote(remark, safe='')}"


@app.post("/api/admin/aether/build")
def admin_build_and_publish_aether(req: AetherBuildReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    regions_list: list[str] = []
    if req.extra_regions:
        for r in req.extra_regions:
            rc = (r or "").strip().upper()
            if (len(rc) == 2 and rc.isalpha()) or rc == "AUTO":
                if rc not in regions_list:
                    regions_list.append(rc)
    base_reg = (req.region or "").strip().upper()
    if not regions_list:
        regions_list = [base_reg]

    mult = max(0.0, min(20.0, round(float(req.traffic_multiplier if req.traffic_multiplier is not None else 1.0), 2)))
    now = int(time.time())
    built_items = []

    with get_db() as db:
        for idx, reg in enumerate(regions_list):
            clean_reg = "" if reg == "AUTO" else reg
            cc = (req.country_code or "").strip().upper()[:4]
            if (not cc or len(regions_list) > 1) and clean_reg in _COUNTRY_BY_CODE:
                cc = clean_reg
            if not cc or cc not in _COUNTRY_BY_CODE:
                cc = clean_reg if clean_reg in _COUNTRY_BY_CODE else "GL"

            c_info = _COUNTRY_BY_CODE.get(cc, _COUNTRY_BY_CODE["GL"])
            if len(regions_list) > 1 or not req.custom_name_fa.strip():
                suffix_fa = "Aether سایفون" if req.psiphon != "off" else "Aether MASQUE"
                name_fa = f"{c_info['fa']} • {suffix_fa}" if cc != "GL" else suffix_fa
            else:
                name_fa = req.custom_name_fa.strip()[:80]

            if len(regions_list) > 1 or not req.custom_name_en.strip():
                suffix_en = "Aether Psiphon" if req.psiphon != "off" else "Aether MASQUE"
                name_en = f"{c_info['en']} • {suffix_en}" if cc != "GL" else suffix_en
            else:
                name_en = req.custom_name_en.strip()[:80]

            uri = build_canonical_aether_uri(req, region_override=clean_reg, remark_override=name_fa)
            built_items.append({"uri": uri, "name_fa": name_fa, "name_en": name_en, "country_code": cc})

            if req.publish:
                db.execute(
                    """INSERT INTO global_extra_links (raw_uri, custom_name_fa, custom_name_en, country_code, is_enabled, sort_order, traffic_multiplier, created_at)
                       VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                    (uri, name_fa, name_en, cc, 1 if req.is_enabled else 0, int(req.sort_order) + idx, mult, now + idx)
                )
        if req.publish:
            db.commit()
            bump_global_servers_rev()
        enriched_links, aether_summary = _enrich_global_links_and_aether_summary(db)
    return {
        "ok": True,
        "uri": built_items[0]["uri"] if built_items else "",
        "built": built_items,
        "links": enriched_links,
        "aether_summary": aether_summary,
    }


_glink_live_lock = threading.Lock()
_glink_live_ring: dict[int, list[tuple[float, int, int]]] = {}


def _push_glink_live_sample(link_id: int, down_bytes: int, up_bytes: int) -> None:
    if link_id <= 0 or (down_bytes <= 0 and up_bytes <= 0):
        return
    now_f = time.time()
    cutoff = now_f - 105.0
    with _glink_live_lock:
        arr = _glink_live_ring.get(link_id)
        if arr is None:
            arr = []
            _glink_live_ring[link_id] = arr
        arr.append((now_f, int(down_bytes), int(up_bytes)))
        if len(arr) > 400 or (arr and arr[0][0] < cutoff):
            _glink_live_ring[link_id] = [x for x in arr if x[0] >= cutoff]


def _compute_glink_live_metrics(link_id: int, now_f: float) -> tuple[int, int, list[int], list[int]]:
    """Returns (live_down_bps, live_up_bps, spark_down_18, spark_up_18) over a 12s rate window & 90s (18x5s) history."""
    cutoff_90 = now_f - 90.0
    win_sec = 12.0
    cutoff_rate = now_f - win_sec
    down_18 = [0] * 18
    up_18 = [0] * 18
    rate_down_sum = 0
    rate_up_sum = 0
    with _glink_live_lock:
        samples = list(_glink_live_ring.get(link_id) or ())
    for ts, db_v, ub_v in samples:
        if ts < cutoff_90:
            continue
        if ts >= cutoff_rate:
            rate_down_sum += db_v
            rate_up_sum += ub_v
        age = max(0.0, now_f - ts)
        b_idx = 17 - min(17, int(age // 5.0))
        down_18[b_idx] += db_v
        up_18[b_idx] += ub_v
    spark_down_bps = [int(round(v / 5.0)) for v in down_18]
    spark_up_bps = [int(round(v / 5.0)) for v in up_18]
    return (
        int(round(rate_down_sum / win_sec)),
        int(round(rate_up_sum / win_sec)),
        spark_down_bps,
        spark_up_bps,
    )


def _get_setting_int(db: sqlite3.Connection, key: str, default_val: int = 0) -> int:
    try:
        r = db.execute("SELECT v FROM push_settings WHERE k = ?", (key,)).fetchone()
        return max(0, int(r["v"])) if r and r["v"] else default_val
    except Exception:
        return default_val


def _set_setting_int(db: sqlite3.Connection, key: str, val: int) -> None:
    db.execute(
        "INSERT INTO push_settings (k, v) VALUES (?, ?) ON CONFLICT(k) DO UPDATE SET v = excluded.v",
        (key, str(max(0, int(val)))),
    )


def _enrich_global_links_and_aether_summary(db: sqlite3.Connection) -> tuple[list[dict], dict]:
    now_f = time.time()
    now_ts = int(now_f)
    today_key = datetime.fromtimestamp(now_ts, tz=timezone.utc).strftime("%Y-%m-%d")

    active_by_key: dict[str, int] = {}
    try:
        for ar in db.execute(
            "SELECT server_key, COUNT(*) AS cnt FROM isp_active_links WHERE updated_at >= ? AND server_key LIKE 'global_%' GROUP BY server_key",
            (now_ts - 120,),
        ).fetchall():
            active_by_key[str(ar["server_key"])] = int(ar["cnt"] or 0)
    except Exception:
        pass

    today_by_id: dict[int, dict] = {}
    try:
        for tr in db.execute(
            "SELECT link_id, down_bytes, up_bytes, billed_bytes, connected_seconds FROM global_link_daily_usage WHERE day_key = ?",
            (today_key,),
        ).fetchall():
            today_by_id[int(tr["link_id"])] = dict(tr)
    except Exception:
        pass

    rows = db.execute("SELECT * FROM global_extra_links ORDER BY sort_order ASC, id ASC").fetchall()

    aether_links_total = 0
    aether_links_enabled = 0
    aether_online_total = 0
    aether_down_sum = 0
    aether_up_sum = 0
    aether_billed_sum = 0
    aether_today_raw_sum = 0
    aether_today_billed_sum = 0
    aether_sec_sum = 0
    aether_live_down_bps = 0
    aether_live_up_bps = 0
    aether_series_down = [0] * 18
    aether_series_up = [0] * 18

    all_global_raw_sum = 0
    all_global_online_sum = 0
    top_aether_item: Optional[dict] = None

    enriched: list[dict] = []
    for r in rows:
        d = dict(r)
        lid = int(d["id"])
        raw_uri = str(d.get("raw_uri") or "").strip()
        proto = raw_uri.split("://", 1)[0].lower() if "://" in raw_uri else "custom"
        is_ae = proto == "aether"
        down_b = max(0, int(d.get("total_down_bytes") or 0))
        up_b = max(0, int(d.get("total_up_bytes") or 0))
        raw_b = down_b + up_b
        billed_b = max(0, int(d.get("total_billed_bytes") or 0))
        sec_b = max(0, int(d.get("connected_seconds") or 0))
        td = today_by_id.get(lid) or {}
        td_down = max(0, int(td.get("down_bytes") or 0))
        td_up = max(0, int(td.get("up_bytes") or 0))
        td_raw = td_down + td_up
        td_billed = max(0, int(td.get("billed_bytes") or 0))
        onl = active_by_key.get(f"global_{lid}", 0)

        ae_meta = {}
        if is_ae:
            try:
                no_scheme = raw_uri[len("aether://"):]
                before_frag = no_scheme.split("#", 1)[0]
                ep_part = before_frag.split("?", 1)[0]
                q_part = before_frag.split("?", 1)[1] if "?" in before_frag else ""
                qp = dict(urllib.parse.parse_qsl(q_part, keep_blank_values=False))
                ae_meta = {
                    "endpoint": ep_part,
                    "protocol": (qp.get("protocol") or "masque").lower(),
                    "transport": (qp.get("transport") or "h3").lower(),
                    "psiphon": (qp.get("psiphon") or "off").lower(),
                    "region": (qp.get("region") or "").upper(),
                    "scan": (qp.get("scan") or "balanced").lower(),
                }
            except Exception:
                ae_meta = {}

        lv_down_bps, lv_up_bps, sp_down, sp_up = _compute_glink_live_metrics(lid, now_f)
        lv_total_bps = lv_down_bps + lv_up_bps
        sp_tot = [sp_down[i] + sp_up[i] for i in range(18)]

        d["protocol"] = proto
        d["is_aether"] = is_ae
        d["aether_meta"] = ae_meta
        d["total_down_bytes"] = down_b
        d["total_up_bytes"] = up_b
        d["total_raw_bytes"] = raw_b
        d["total_billed_bytes"] = billed_b
        d["today_down_bytes"] = td_down
        d["today_up_bytes"] = td_up
        d["today_raw_bytes"] = td_raw
        d["today_billed_bytes"] = td_billed
        d["connected_seconds"] = sec_b
        d["online_sessions"] = onl
        d["live_down_bps"] = lv_down_bps
        d["live_up_bps"] = lv_up_bps
        d["live_bps"] = lv_total_bps
        d["live_spark"] = sp_tot
        enriched.append(d)

        all_global_raw_sum += raw_b
        all_global_online_sum += onl

        if is_ae:
            aether_links_total += 1
            if d.get("is_enabled"):
                aether_links_enabled += 1
            aether_online_total += onl
            aether_down_sum += down_b
            aether_up_sum += up_b
            aether_billed_sum += billed_b
            aether_today_raw_sum += td_raw
            aether_today_billed_sum += td_billed
            aether_sec_sum += sec_b
            aether_live_down_bps += lv_down_bps
            aether_live_up_bps += lv_up_bps
            for bi in range(18):
                aether_series_down[bi] += sp_down[bi]
                aether_series_up[bi] += sp_up[bi]
            if top_aether_item is None or (raw_b, onl) > (top_aether_item["total_raw_bytes"], top_aether_item["online_sessions"]):
                top_aether_item = {
                    "id": lid,
                    "name_fa": d.get("custom_name_fa") or d.get("custom_name_en") or "Aether",
                    "country_code": d.get("country_code") or "GL",
                    "total_raw_bytes": raw_b,
                    "online_sessions": onl,
                }

    legacy_billed = _get_setting_int(db, "aether_legacy_billed_bytes", 0)
    legacy_raw = _get_setting_int(db, "aether_legacy_raw_bytes", 0)
    del_billed = _get_setting_int(db, "aether_deleted_billed_bytes", 0)
    del_raw = _get_setting_int(db, "aether_deleted_raw_bytes", 0)
    del_down = _get_setting_int(db, "aether_deleted_down_bytes", 0)
    del_up = _get_setting_int(db, "aether_deleted_up_bytes", 0)

    tracked_down = aether_down_sum + del_down
    tracked_up = aether_up_sum + del_up
    tracked_raw = (aether_down_sum + aether_up_sum) + del_raw
    tracked_billed = aether_billed_sum + del_billed

    total_raw_all_time = legacy_raw + tracked_raw
    total_billed_all_time = legacy_billed + tracked_billed

    summary = {
        "links_total": aether_links_total,
        "links_enabled": aether_links_enabled,
        "online_sessions": aether_online_total,
        "tracked_down_bytes": tracked_down,
        "tracked_up_bytes": tracked_up,
        "tracked_raw_bytes": tracked_raw,
        "tracked_billed_bytes": tracked_billed,
        "legacy_raw_bytes": legacy_raw,
        "legacy_billed_bytes": legacy_billed,
        "total_raw_bytes": total_raw_all_time,
        "total_billed_bytes": total_billed_all_time,
        "today_raw_bytes": aether_today_raw_sum,
        "today_billed_bytes": aether_today_billed_sum,
        "connected_seconds": aether_sec_sum,
        "live_down_bps": aether_live_down_bps,
        "live_up_bps": aether_live_up_bps,
        "live_bps": aether_live_down_bps + aether_live_up_bps,
        "live_series_down": aether_series_down,
        "live_series_up": aether_series_up,
        "all_global_raw_bytes": legacy_raw + all_global_raw_sum + del_raw,
        "all_global_online_sessions": all_global_online_sum,
        "top_link": top_aether_item,
    }
    return enriched, summary


@app.get("/api/admin/global-links")
def admin_list_global_links(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        enriched_links, aether_summary = _enrich_global_links_and_aether_summary(db)
        return {
            "ok": True,
            "links": enriched_links,
            "aether_summary": aether_summary,
            "countries": SUPPORTED_COUNTRIES,
        }


@app.post("/api/admin/global-links")
def admin_add_global_link(req: GlobalExtraLinkReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    uri = (req.raw_uri or "").strip()
    if not uri or "://" not in uri:
        raise HTTPException(status_code=400, detail="لینک معتبر نیست (مثلاً aether://، sudoku:// یا vless://)")
    cc = (req.country_code or "").strip().upper()[:4]
    fa_name = req.custom_name_fa.strip()[:80]
    en_name = req.custom_name_en.strip()[:80]
    if uri.lower().startswith("aether://"):
        am = _extract_aether_meta(uri)
        a_reg = am.get("region") or ""
        if a_reg in _COUNTRY_BY_CODE and (not cc or cc in ("GL", "US")):
            cc = a_reg
        c_info = _COUNTRY_BY_CODE.get(cc or "GL", _COUNTRY_BY_CODE["GL"])
        if not fa_name:
            fa_name = f"{c_info['fa']} • Aether" if (cc and cc != "GL") else "سرور Aether MASQUE"
        if not en_name:
            en_name = f"{c_info['en']} • Aether" if (cc and cc != "GL") else "Aether MASQUE"
    cc = cc or "GL"
    mult = max(0.0, min(20.0, round(float(req.traffic_multiplier if req.traffic_multiplier is not None else 1.0), 2)))
    now = int(time.time())
    with get_db() as db:
        db.execute(
            """INSERT INTO global_extra_links (raw_uri, custom_name_fa, custom_name_en, country_code, is_enabled, sort_order, traffic_multiplier, created_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
            (uri, fa_name, en_name, cc, 1 if req.is_enabled else 0, int(req.sort_order), mult, now)
        )
        db.commit()
        bump_global_servers_rev()
        enriched_links, aether_summary = _enrich_global_links_and_aether_summary(db)
    return {"ok": True, "links": enriched_links, "aether_summary": aether_summary}


@app.patch("/api/admin/global-links/{link_id}")
def admin_toggle_global_link(link_id: int, req: dict, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    now = int(time.time())
    with get_db() as db:
        row = db.execute("SELECT * FROM global_extra_links WHERE id = ?", (link_id,)).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="لینک پیدا نشد")
        is_en = int(bool(req.get("is_enabled", row["is_enabled"])))
        fa = str(req.get("custom_name_fa", row["custom_name_fa"])).strip()[:80]
        en = str(req.get("custom_name_en", row["custom_name_en"])).strip()[:80]
        cc = (str(req.get("country_code", row["country_code"])).strip().upper()[:4] or "GL")
        raw_uri = str(req.get("raw_uri", row["raw_uri"]) or row["raw_uri"]).strip()
        if fa and "://" in raw_uri:
            raw_uri = rewrite_share_link_remark(raw_uri, fa)
        cur_mult = float(row["traffic_multiplier"] if row["traffic_multiplier"] is not None else 1.0) if "traffic_multiplier" in row.keys() else 1.0
        raw_m = req.get("traffic_multiplier", cur_mult)
        mult = max(0.0, min(20.0, round(float(cur_mult if raw_m is None else raw_m), 2)))
        sort_ord = safe_int(req.get("sort_order", row["sort_order"])) if "sort_order" in req else int(row["sort_order"] or 50)
        db.execute(
            "UPDATE global_extra_links SET raw_uri = ?, is_enabled = ?, custom_name_fa = ?, custom_name_en = ?, country_code = ?, traffic_multiplier = ?, sort_order = ?, created_at = ? WHERE id = ?",
            (raw_uri, is_en, fa, en, cc, mult, sort_ord, now, link_id)
        )
        db.commit()
        bump_global_servers_rev()
    return {"ok": True}


class GlobalLinksReorderReq(BaseModel):
    ids: list[int]


@app.post("/api/admin/global-links/reorder")
def admin_reorder_global_links(req: GlobalLinksReorderReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    now = int(time.time())
    with get_db() as db:
        for idx, lid in enumerate(req.ids or []):
            db.execute(
                "UPDATE global_extra_links SET sort_order = ?, created_at = ? WHERE id = ?",
                ((idx + 1) * 10, now, int(lid)),
            )
        db.commit()
        bump_global_servers_rev()
        enriched_links, aether_summary = _enrich_global_links_and_aether_summary(db)
    return {"ok": True, "links": enriched_links, "aether_summary": aether_summary}


class GlobalLinksResetTrafficReq(BaseModel):
    link_id: int = 0


@app.post("/api/admin/global-links/reset-traffic")
def admin_reset_global_link_traffic(req: GlobalLinksResetTrafficReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    lid = int(req.link_id or 0)
    with get_db() as db:
        if lid > 0:
            with _glink_live_lock:
                _glink_live_ring.pop(lid, None)
            db.execute(
                "UPDATE global_extra_links SET total_down_bytes = 0, total_up_bytes = 0, total_billed_bytes = 0, connected_seconds = 0 WHERE id = ?",
                (lid,),
            )
            db.execute("DELETE FROM global_link_daily_usage WHERE link_id = ?", (lid,))
        else:
            with _glink_live_lock:
                _glink_live_ring.clear()
            db.execute("UPDATE global_extra_links SET total_down_bytes = 0, total_up_bytes = 0, total_billed_bytes = 0, connected_seconds = 0")
            db.execute("DELETE FROM global_link_daily_usage")
            for k_name in (
                "aether_legacy_billed_bytes",
                "aether_legacy_raw_bytes",
                "aether_deleted_billed_bytes",
                "aether_deleted_raw_bytes",
                "aether_deleted_down_bytes",
                "aether_deleted_up_bytes",
            ):
                _set_setting_int(db, k_name, 0)
        db.commit()
        enriched_links, aether_summary = _enrich_global_links_and_aether_summary(db)
    return {"ok": True, "links": enriched_links, "aether_summary": aether_summary}


@app.delete("/api/admin/global-links/{link_id}")
def admin_delete_global_link(link_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        row = db.execute("SELECT * FROM global_extra_links WHERE id = ?", (link_id,)).fetchone()
        if row and str(row["raw_uri"] or "").lower().startswith("aether://"):
            d_down = max(0, int(row["total_down_bytes"] or 0)) if "total_down_bytes" in row.keys() else 0
            d_up = max(0, int(row["total_up_bytes"] or 0)) if "total_up_bytes" in row.keys() else 0
            d_billed = max(0, int(row["total_billed_bytes"] or 0)) if "total_billed_bytes" in row.keys() else 0
            if d_down > 0 or d_up > 0 or d_billed > 0:
                _set_setting_int(db, "aether_deleted_down_bytes", _get_setting_int(db, "aether_deleted_down_bytes") + d_down)
                _set_setting_int(db, "aether_deleted_up_bytes", _get_setting_int(db, "aether_deleted_up_bytes") + d_up)
                _set_setting_int(db, "aether_deleted_raw_bytes", _get_setting_int(db, "aether_deleted_raw_bytes") + d_down + d_up)
                _set_setting_int(db, "aether_deleted_billed_bytes", _get_setting_int(db, "aether_deleted_billed_bytes") + d_billed)
        db.execute("DELETE FROM global_extra_links WHERE id = ?", (link_id,))
        db.execute("DELETE FROM global_link_daily_usage WHERE link_id = ?", (link_id,))
        db.commit()
        bump_global_servers_rev()
    return {"ok": True}


# ==================== SSH SERVERS & SERVER-SIDE QUOTA ACCOUNTING ====================

_ssh_pg_sync_locks: dict[int, asyncio.Lock] = {}

def _get_ssh_pg_lock(root_account_id: int) -> asyncio.Lock:
    lk = _ssh_pg_sync_locks.get(root_account_id)
    if lk is None:
        lk = asyncio.Lock()
        _ssh_pg_sync_locks[root_account_id] = lk
    return lk

async def sync_pending_ssh_to_pasarguard(root_account_id: int, min_chunk_bytes: int = 5 * 1024 * 1024) -> int:
    """
    Deducts accumulated ssh_pg_pending_bytes from the user's PasarGuard data_limit in clean batches,
    moving deducted bytes out of ext_used_bytes -> ssh_pg_deducted_bytes so we NEVER double-count.
    """
    lock = _get_ssh_pg_lock(root_account_id)
    async with lock:
        with get_db() as db:
            acc = db.execute(
                "SELECT id, pg_username, ext_used_bytes, ssh_pg_pending_bytes FROM accounts WHERE id = ?",
                (root_account_id,)
            ).fetchone()
            if not acc:
                return 0
            pending = max(0, int(acc["ssh_pg_pending_bytes"] or 0))
            pg_username = (acc["pg_username"] or "").strip()
            if pending < min_chunk_bytes or not pg_username:
                return 0

        deducted = await pg.deduct_user_data_limit(pg_username, pending)
        if deducted > 0:
            with get_db() as db:
                db.execute(
                    """UPDATE accounts
                       SET ssh_pg_pending_bytes = MAX(0, COALESCE(ssh_pg_pending_bytes, 0) - ?),
                           ext_used_bytes = MAX(0, COALESCE(ext_used_bytes, 0) - ?),
                           ssh_pg_deducted_bytes = COALESCE(ssh_pg_deducted_bytes, 0) + ?
                       WHERE id = ?""",
                    (deducted, deducted, deducted, root_account_id)
                )
                db.commit()
        return deducted


def _verify_ssh_gateway_secret(db: sqlite3.Connection, server_id: int, header_secret: Optional[str]) -> sqlite3.Row:
    srv = db.execute("SELECT * FROM ssh_servers WHERE id = ?", (int(server_id),)).fetchone()
    if not srv:
        raise HTTPException(status_code=404, detail="SSH server not found")
    expected = (srv["gateway_secret"] or "").strip()
    provided = (header_secret or "").strip()
    if not expected or not provided or not hmac.compare_digest(expected, provided):
        raise HTTPException(status_code=401, detail="Invalid SSH gateway secret")
    return srv


def _evaluate_account_ssh_quota(db: sqlite3.Connection, acc: sqlite3.Row) -> tuple[bool, int, bool, str]:
    """Returns (allowed, remaining_bytes, unlimited, reason)."""
    if int(acc["is_blocked"] or 0) == 1:
        return False, 0, False, "account_blocked"

    is_sub = acc["parent_account_id"] is not None
    root_acc = db.execute("SELECT * FROM accounts WHERE id = ?", (acc["parent_account_id"],)).fetchone() if is_sub else acc
    if not root_acc or int(root_acc["is_blocked"] or 0) == 1:
        return False, 0, False, "parent_blocked"

    cached_pg = {}
    try:
        cached_pg = json.loads(root_acc["cached_pg_json"] or "{}")
    except Exception:
        cached_pg = {}

    pg_st = str(cached_pg.get("status") or "active").strip().lower()
    if pg_st not in ("active", "on_hold", ""):
        return False, 0, False, f"pg_status_{pg_st}"

    exp = parse_pg_expire_unix(cached_pg.get("expire"))
    if exp > 0 and exp < int(time.time()):
        return False, 0, False, "expired"

    if is_sub:
        sub_lim = max(0, int(acc["sub_quota_bytes"] or 0))
        sub_used = max(0, int(acc["sub_used_bytes"] or 0))
        if sub_lim > 0:
            rem = max(0, sub_lim - sub_used)
            if rem <= 0:
                return False, 0, False, "sub_quota_exhausted"
            return True, rem, False, "ok"

    pg_lim = safe_int(cached_pg.get("data_limit"))
    pg_used = safe_int(cached_pg.get("used_traffic"))
    ext_used = max(0, int(root_acc["ext_used_bytes"] or 0))
    if pg_lim <= 0:
        return True, 0, True, "ok"
    rem = max(0, pg_lim - (pg_used + ext_used))
    if rem <= 0:
        return False, 0, False, "quota_exhausted"
    return True, rem, False, "ok"


class SshServerReq(BaseModel):
    name_fa: str = ""
    name_en: str = ""
    country_code: str = "GL"
    host: str
    port: int = 2222
    transport: str = "direct"  # direct | ws | wss
    ws_path: str = "/ssh-ws"
    ws_host: str = ""
    tls_insecure: bool = False
    auth_mode: str = "gateway"  # gateway | static
    static_user: str = ""
    static_pass: str = ""
    deduct_pasarguard: bool = True
    is_enabled: bool = True
    sort_order: int = 40
    traffic_multiplier: float = 1.0


class SshGatewayAuthReq(BaseModel):
    username: str
    password: str
    server_id: int
    client_ip: str = ""


class SshGatewayUsageReq(BaseModel):
    server_id: int
    account_id: int
    down_bytes: int = 0
    up_bytes: int = 0
    duration_sec: int = 0
    batch_id: str = ""


class SshGatewayHeartbeatReq(BaseModel):
    server_id: int
    active_sessions: int = 0


@app.post("/api/internal/ssh/auth")
async def internal_ssh_auth(
    req: SshGatewayAuthReq,
    x_ssh_gateway_secret: Optional[str] = Header(default=None),
):
    with get_db() as db:
        srv = _verify_ssh_gateway_secret(db, req.server_id, x_ssh_gateway_secret)
        if not int(srv["is_enabled"] or 0):
            return {"ok": False, "account_id": 0, "remaining_bytes": 0, "unlimited": False, "reason": "server_disabled"}

        uname = (req.username or "").strip()
        pwd = (req.password or "").strip()
        acc = None
        if uname.startswith("svpn_") and uname[5:].isdigit():
            acc_id = int(uname[5:])
            expected_tok = make_ssh_user_token(acc_id, str(srv["gateway_secret"] or ""))
            if hmac.compare_digest(expected_tok, pwd):
                acc = db.execute("SELECT * FROM accounts WHERE id = ?", (acc_id,)).fetchone()

        if not acc:
            # Also allow direct app_username + password login as fallback
            row = db.execute("SELECT * FROM accounts WHERE lower(app_username) = lower(?)", (uname,)).fetchone()
            if row and verify_password(pwd, row["password_hash"]):
                acc = row

        if not acc:
            return {"ok": False, "account_id": 0, "remaining_bytes": 0, "unlimited": False, "reason": "invalid_credentials"}

        allowed, rem, unlim, reason = _evaluate_account_ssh_quota(db, acc)
        return {
            "ok": bool(allowed),
            "account_id": int(acc["id"]),
            "remaining_bytes": int(rem),
            "unlimited": bool(unlim),
            "reason": reason,
        }


@app.post("/api/internal/ssh/usage")
async def internal_ssh_usage(
    req: SshGatewayUsageReq,
    x_ssh_gateway_secret: Optional[str] = Header(default=None),
):
    down_b = max(0, int(req.down_bytes or 0))
    up_b = max(0, int(req.up_bytes or 0))
    sec_d = max(0, min(int(req.duration_sec or 0), 3600))
    total_b = down_b + up_b
    now_ts = int(time.time())
    root_to_sync = 0
    deduct_pg = False

    with get_db() as db:
        srv = _verify_ssh_gateway_secret(db, req.server_id, x_ssh_gateway_secret)
        acc = db.execute("SELECT * FROM accounts WHERE id = ?", (int(req.account_id),)).fetchone()
        if not acc:
            return {"ok": False, "allow_continue": False, "remaining_bytes": 0}

        batch_id = (req.batch_id or "").strip()[:80]
        is_dup = False
        if batch_id:
            ex = db.execute("SELECT 1 FROM ssh_usage_batches WHERE batch_id = ?", (batch_id,)).fetchone()
            if ex:
                is_dup = True
            else:
                db.execute(
                    "INSERT INTO ssh_usage_batches (batch_id, server_id, account_id, bytes_total, created_at) VALUES (?, ?, ?, ?, ?)",
                    (batch_id, int(req.server_id), int(acc["id"]), total_b, now_ts)
                )

        if not is_dup and (total_b > 0 or sec_d > 0):
            deduct_pg = bool(int(srv["deduct_pasarguard"] or 0))
            db.execute(
                "UPDATE ssh_servers SET total_down_bytes = total_down_bytes + ?, total_up_bytes = total_up_bytes + ?, last_seen_at = ? WHERE id = ?",
                (down_b, up_b, now_ts, int(req.server_id))
            )

            day_key = datetime.fromtimestamp(now_ts, tz=timezone.utc).strftime("%Y-%m-%d")
            db.execute(
                """INSERT INTO usage_daily_buckets (account_id, day_key, platform, down_bytes, up_bytes, connected_seconds)
                   VALUES (?, ?, 'ssh', ?, ?, ?)
                   ON CONFLICT(account_id, day_key, platform) DO UPDATE SET
                       down_bytes = usage_daily_buckets.down_bytes + excluded.down_bytes,
                       up_bytes = usage_daily_buckets.up_bytes + excluded.up_bytes,
                       connected_seconds = usage_daily_buckets.connected_seconds + excluded.connected_seconds""",
                (int(acc["id"]), day_key, down_b, up_b, sec_d)
            )

            if acc["parent_account_id"]:
                db.execute(
                    "UPDATE accounts SET sub_used_bytes = COALESCE(sub_used_bytes, 0) + ? WHERE id = ?",
                    (total_b, int(acc["id"]))
                )
                root_id = int(acc["parent_account_id"])
                db.execute(
                    "UPDATE accounts SET ext_used_bytes = COALESCE(ext_used_bytes, 0) + ?, ssh_pg_pending_bytes = COALESCE(ssh_pg_pending_bytes, 0) + ? WHERE id = ?",
                    (total_b, total_b if deduct_pg else 0, root_id)
                )
                root_to_sync = root_id
            else:
                db.execute(
                    "UPDATE accounts SET ext_used_bytes = COALESCE(ext_used_bytes, 0) + ?, ssh_pg_pending_bytes = COALESCE(ssh_pg_pending_bytes, 0) + ? WHERE id = ?",
                    (total_b, total_b if deduct_pg else 0, int(acc["id"]))
                )
                root_to_sync = int(acc["id"])

            db.commit()

        fresh_acc = db.execute("SELECT * FROM accounts WHERE id = ?", (int(req.account_id),)).fetchone() or acc
        allowed, rem, unlim, _ = _evaluate_account_ssh_quota(db, fresh_acc)
        if not int(srv["is_enabled"] or 0):
            allowed = False

    if deduct_pg and root_to_sync > 0:
        asyncio.create_task(sync_pending_ssh_to_pasarguard(root_to_sync, min_chunk_bytes=5 * 1024 * 1024))

    return {"ok": True, "allow_continue": bool(allowed), "remaining_bytes": int(rem)}


@app.post("/api/internal/ssh/heartbeat")
def internal_ssh_heartbeat(
    req: SshGatewayHeartbeatReq,
    x_ssh_gateway_secret: Optional[str] = Header(default=None),
):
    with get_db() as db:
        _verify_ssh_gateway_secret(db, req.server_id, x_ssh_gateway_secret)
        db.execute(
            "UPDATE ssh_servers SET active_sessions = ?, last_seen_at = ? WHERE id = ?",
            (max(0, int(req.active_sessions or 0)), int(time.time()), int(req.server_id))
        )
        db.commit()
    return {"ok": True}


@app.get("/api/admin/ssh-servers")
def admin_list_ssh_servers(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    now_ts = int(time.time())
    with get_db() as db:
        rows = db.execute("SELECT * FROM ssh_servers ORDER BY sort_order ASC, id DESC").fetchall()
        out = []
        for r in rows:
            d = dict(r)
            d["is_online"] = (now_ts - int(d.get("last_seen_at") or 0)) <= 90
            out.append(d)
        return {"ok": True, "servers": out}


@app.post("/api/admin/ssh-servers")
def admin_add_ssh_server(req: SshServerReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    host = (req.host or "").strip()
    if not host:
        raise HTTPException(status_code=400, detail="آدرس هاست یا IP سرور SSH الزامی است")
    port = max(1, min(65535, int(req.port or 2222)))
    transport = (req.transport or "direct").strip().lower()
    if transport not in ("direct", "ws", "wss"):
        transport = "direct"
    auth_mode = (req.auth_mode or "gateway").strip().lower()
    if auth_mode not in ("gateway", "static"):
        auth_mode = "gateway"
    ws_path = (req.ws_path or "/ssh-ws").strip()
    if not ws_path.startswith("/"):
        ws_path = "/" + ws_path
    cc = (req.country_code or "GL").strip().upper()[:4] or "GL"
    mult = max(0.1, min(20.0, round(float(req.traffic_multiplier or 1.0), 2)))
    secret = secrets.token_hex(24)
    now_ts = int(time.time())
    with get_db() as db:
        cur = db.execute(
            """INSERT INTO ssh_servers
               (name_fa, name_en, country_code, host, port, transport, ws_path, ws_host, tls_insecure,
                auth_mode, static_user, static_pass, gateway_secret, deduct_pasarguard, is_enabled, sort_order, traffic_multiplier, created_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            (
                req.name_fa.strip()[:80], req.name_en.strip()[:80], cc, host, port, transport,
                ws_path[:80], req.ws_host.strip()[:120], 1 if req.tls_insecure else 0,
                auth_mode, req.static_user.strip()[:80], req.static_pass.strip()[:160],
                secret, 1 if req.deduct_pasarguard else 0, 1 if req.is_enabled else 0,
                int(req.sort_order), mult, now_ts
            )
        )
        new_id = cur.lastrowid
        db.commit()
        row = db.execute("SELECT * FROM ssh_servers WHERE id = ?", (new_id,)).fetchone()
    return {"ok": True, "server": dict(row)}


@app.patch("/api/admin/ssh-servers/{server_id}")
def admin_update_ssh_server(server_id: int, req: dict, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    now_ts = int(time.time())
    with get_db() as db:
        row = db.execute("SELECT * FROM ssh_servers WHERE id = ?", (server_id,)).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="سرور SSH پیدا نشد")
        is_en = int(bool(req.get("is_enabled", row["is_enabled"])))
        deduct_pg = int(bool(req.get("deduct_pasarguard", row["deduct_pasarguard"])))
        name_fa = str(req.get("name_fa", row["name_fa"])).strip()[:80]
        name_en = str(req.get("name_en", row["name_en"])).strip()[:80]
        cc = (str(req.get("country_code", row["country_code"])).strip().upper()[:4] or "GL")
        host = str(req.get("host", row["host"])).strip()
        port = max(1, min(65535, int(req.get("port", row["port"]) or 2222)))
        transport = str(req.get("transport", row["transport"])).strip().lower()
        if transport not in ("direct", "ws", "wss"):
            transport = "direct"
        ws_path = str(req.get("ws_path", row["ws_path"])).strip() or "/ssh-ws"
        if not ws_path.startswith("/"):
            ws_path = "/" + ws_path
        ws_host = str(req.get("ws_host", row["ws_host"])).strip()[:120]
        tls_ins = int(bool(req.get("tls_insecure", row["tls_insecure"])))
        cur_mult = float(row["traffic_multiplier"] or 1.0) if "traffic_multiplier" in row.keys() else 1.0
        mult = max(0.1, min(20.0, round(float(req.get("traffic_multiplier", cur_mult) or 1.0), 2)))
        db.execute(
            """UPDATE ssh_servers
               SET is_enabled=?, deduct_pasarguard=?, name_fa=?, name_en=?, country_code=?,
                   host=?, port=?, transport=?, ws_path=?, ws_host=?, tls_insecure=?, traffic_multiplier=?, created_at=?
               WHERE id=?""",
            (is_en, deduct_pg, name_fa, name_en, cc, host, port, transport, ws_path, ws_host, tls_ins, mult, now_ts, server_id)
        )
        db.commit()
    return {"ok": True}


@app.delete("/api/admin/ssh-servers/{server_id}")
def admin_delete_ssh_server(server_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        db.execute("DELETE FROM ssh_servers WHERE id = ?", (server_id,))
        db.commit()
    return {"ok": True}


@app.get("/api/public/ssh-install.sh")
def public_ssh_install_script():
    for candidate in (BASE_DIR / "ssh-gateway" / "install.sh", BASE_DIR.parent / "ssh-gateway" / "install.sh"):
        if candidate.exists():
            return PlainTextResponse(candidate.read_text(encoding="utf-8"), media_type="text/x-shellscript")
    raise HTTPException(status_code=404, detail="install.sh not found")


@app.get("/api/public/seyyed-ssh-gw-linux-{arch}")
def public_ssh_gateway_binary(arch: str):
    if arch not in ("amd64", "arm64"):
        raise HTTPException(status_code=400, detail="Unsupported arch")
    bin_path = DOWNLOADS_DIR / f"seyyed-ssh-gw-linux-{arch}"
    if not bin_path.exists():
        raise HTTPException(status_code=404, detail="Prebuilt binary not found")
    return FileResponse(str(bin_path), media_type="application/octet-stream", filename=bin_path.name)


# ==================== FIREBASE FCM PUSH & AUTOMATIC SUBSCRIPTION ALERTS ====================

def _get_push_cfg(db: sqlite3.Connection) -> dict:
    rows = {r["k"]: r["v"] for r in db.execute("SELECT k, v FROM push_settings").fetchall()}
    sa_raw = rows.get("firebase_sa_json", "").strip()
    proj_id = ""
    if sa_raw:
        try:
            proj_id = str(json.loads(sa_raw).get("project_id") or "").strip()
        except Exception:
            proj_id = ""
    return {
        "auto_alerts_enabled": rows.get("auto_alerts_enabled", "1") != "0",
        "warn_days_before": max(0, int(rows.get("warn_days_before", "3") or "3")),
        "warn_quota_gb": max(0.0, float(rows.get("warn_quota_gb", "2.0") or "2.0")),
        "firebase_sa_json": sa_raw,
        "firebase_project_id": proj_id,
    }


def _set_push_cfg_kv(db: sqlite3.Connection, key: str, val: str):
    db.execute("INSERT INTO push_settings (k, v) VALUES (?, ?) ON CONFLICT(k) DO UPDATE SET v = excluded.v", (key, val))


def _b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).decode("ascii").rstrip("=")


async def _get_fcm_access_token(sa_obj: dict) -> tuple[str, str]:
    """Generates Google OAuth2 access token for FCM HTTP v1 using cryptography RS256 JWT (zero extra deps)."""
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import padding

    project_id = str(sa_obj.get("project_id") or "").strip()
    client_email = str(sa_obj.get("client_email") or "").strip()
    priv_pem = str(sa_obj.get("private_key") or "").strip()
    token_uri = str(sa_obj.get("token_uri") or "https://oauth2.googleapis.com/token").strip()
    if not (project_id and client_email and priv_pem):
        return "", ""

    now = int(time.time())
    hdr = _b64url(json.dumps({"alg": "RS256", "typ": "JWT"}, separators=(",", ":")).encode("utf-8"))
    claims = _b64url(json.dumps({
        "iss": client_email,
        "scope": "https://www.googleapis.com/auth/firebase.messaging",
        "aud": token_uri,
        "iat": now,
        "exp": now + 3500,
    }, separators=(",", ":")).encode("utf-8"))
    signing_input = f"{hdr}.{claims}".encode("ascii")
    private_key = serialization.load_pem_private_key(priv_pem.encode("utf-8"), password=None)
    sig = private_key.sign(signing_input, padding.PKCS1v15(), hashes.SHA256())
    jwt_token = f"{hdr}.{claims}.{_b64url(sig)}"

    async with make_ipv4_client(timeout=10.0) as client:
        r = await client.post(
            token_uri,
            data={"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer", "assertion": jwt_token},
        )
        if r.status_code != 200:
            return "", ""
        return str(r.json().get("access_token") or ""), project_id


async def _send_fcm_v1_to_tokens(sa_raw: str, tokens: list[str], title: str, body: str, kind: str = "promo") -> int:
    clean_tokens = [t.strip() for t in tokens if t and t.strip()]
    if not sa_raw or not clean_tokens:
        return 0
    try:
        sa_obj = json.loads(sa_raw)
        access_token, project_id = await _get_fcm_access_token(sa_obj)
        if not access_token or not project_id:
            return 0
        url = f"https://fcm.googleapis.com/v1/projects/{project_id}/messages:send"
        headers = {"Authorization": f"Bearer {access_token}", "Content-Type": "application/json"}
        channel_id = "seyyed_alerts" if kind == "alert" else "seyyed_promos"
        sent = 0
        async with make_ipv4_client(timeout=10.0) as client:
            for tok in clean_tokens:
                payload = {
                    "message": {
                        "token": tok,
                        "notification": {"title": title, "body": body},
                        "data": {"title": title, "body": body, "kind": kind},
                        "android": {
                            "priority": "HIGH" if kind == "alert" else "NORMAL",
                            "notification": {"channel_id": channel_id},
                        },
                    }
                }
                try:
                    resp = await client.post(url, headers=headers, json=payload)
                    if resp.status_code == 200:
                        sent += 1
                except Exception:
                    pass
        return sent
    except Exception:
        return 0


class PushTokenReq(BaseModel):
    fcm_token: str


class AdminPushSendReq(BaseModel):
    title: str
    body: str
    target_username: str = ""
    target_platform: str = "android"
    kind: str = "promo"


class AdminPushConfigReq(BaseModel):
    auto_alerts_enabled: bool = True
    warn_days_before: int = 3
    warn_quota_gb: float = 2.0
    firebase_sa_json: Optional[str] = None


@app.post("/api/v1/client/push-token")
def client_register_push_token(
    req: PushTokenReq,
    authorization: Optional[str] = Header(default=None),
):
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Unauthorized")
    tok = authorization[7:].strip()
    fcm = (req.fcm_token or "").strip()[:512]
    if not fcm:
        return {"ok": False}
    with get_db() as db:
        db.execute("UPDATE devices SET fcm_token = ? WHERE session_token = ?", (fcm, tok))
        db.commit()
    return {"ok": True}


@app.get("/api/v1/client/notifications/pending")
def client_pending_notifications(
    since_id: int = 0,
    authorization: Optional[str] = Header(default=None),
):
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Unauthorized")
    tok = authorization[7:].strip()
    with get_db() as db:
        dev = db.execute("SELECT account_id, platform FROM devices WHERE session_token = ?", (tok,)).fetchone()
        if not dev:
            raise HTTPException(status_code=401, detail="Invalid session")
        acc_id = int(dev["account_id"])
        plat = (dev["platform"] or "android").lower()
        cfg = _get_push_cfg(db)
        min_ts = int(time.time()) - (7 * 86400)
        rows = db.execute(
            """SELECT id, title, body, kind, created_at FROM push_notifications
               WHERE id > ? AND created_at >= ?
                 AND (target_account_id IS NULL OR target_account_id = ?)
                 AND (target_platform = 'all' OR lower(target_platform) = ?)
               ORDER BY id ASC LIMIT 20""",
            (max(0, int(since_id)), min_ts, acc_id, plat)
        ).fetchall()
    return {
        "ok": True,
        "notifications": [dict(r) for r in rows],
        "auto_alerts_enabled": cfg["auto_alerts_enabled"],
        "warn_days_before": cfg["warn_days_before"],
        "warn_quota_gb": cfg["warn_quota_gb"],
    }


async def run_auto_subscription_alerts() -> dict:
    """Scans all active accounts and sends deduplicated low-days & low-quota alerts via FCM + App Push."""
    now_ts = int(time.time())
    to_dispatch = []
    with get_db() as db:
        cfg = _get_push_cfg(db)
        if not cfg["auto_alerts_enabled"]:
            return {"ok": True, "alerts_queued": 0, "fcm_sent": 0}
        warn_days = cfg["warn_days_before"]
        warn_gb = cfg["warn_quota_gb"]
        sa_raw = cfg["firebase_sa_json"]

        accounts = db.execute("SELECT * FROM accounts WHERE is_blocked = 0").fetchall()
        for acc in accounts:
            acc_id = int(acc["id"])
            is_sub = acc["parent_account_id"] is not None
            root_acc = db.execute("SELECT * FROM accounts WHERE id = ?", (acc["parent_account_id"],)).fetchone() if is_sub else acc
            if not root_acc or int(root_acc["is_blocked"] or 0) == 1:
                continue
            try:
                pg_obj = json.loads(root_acc["cached_pg_json"] or "{}")
            except Exception:
                pg_obj = {}
            pg_st = str(pg_obj.get("status") or "active").lower()
            if pg_st not in ("active", "on_hold", ""):
                continue

            # 1) Check remaining days
            exp_unix = parse_pg_expire_unix(pg_obj.get("expire"))
            if warn_days > 0 and exp_unix > now_ts:
                days_left = int(((exp_unix - now_ts) // 86400) + 1)
                if days_left <= warn_days:
                    akey = f"exp_{exp_unix}_d{warn_days}"
                    ex = db.execute("SELECT 1 FROM push_alert_state WHERE account_id=? AND alert_key=?", (acc_id, akey)).fetchone()
                    if not ex:
                        db.execute("INSERT INTO push_alert_state (account_id, alert_key, sent_at) VALUES (?, ?, ?)", (acc_id, akey, now_ts))
                        title = "⏳ یادآوری تمدید اشتراک Seyyed"
                        body = f"تنها {days_left} روز تا پایان اشتراک شما باقی مانده است؛ برای جلوگیری از قطعی، اشتراک خود را تمدید کنید."
                        cur = db.execute(
                            "INSERT INTO push_notifications (title, body, kind, target_account_id, target_platform, sent_fcm_count, created_at) VALUES (?, ?, 'alert', ?, 'all', 0, ?)",
                            (title, body, acc_id, now_ts)
                        )
                        toks = [r["fcm_token"] for r in db.execute("SELECT fcm_token FROM devices WHERE account_id=? AND fcm_token != ''", (acc_id,)).fetchall()]
                        to_dispatch.append((cur.lastrowid, toks, title, body))

            # 2) Check remaining quota
            if warn_gb > 0:
                if is_sub:
                    tot_b = max(0, int(acc["sub_quota_bytes"] or 0))
                    used_b = max(0, int(acc["sub_used_bytes"] or 0))
                else:
                    tot_b = safe_int(pg_obj.get("data_limit"))
                    used_b = safe_int(pg_obj.get("used_traffic")) + max(0, int(root_acc["ext_used_bytes"] or 0))
                if tot_b > 0:
                    rem_gb = max(0.0, (tot_b - used_b) / (1024.0 * 1024.0 * 1024.0))
                    if rem_gb <= warn_gb:
                        bucket = tot_b // (1024 * 1024 * 512)
                        akey = f"quota_{bucket}_g{int(warn_gb)}"
                        ex = db.execute("SELECT 1 FROM push_alert_state WHERE account_id=? AND alert_key=?", (acc_id, akey)).fetchone()
                        if not ex:
                            db.execute("INSERT INTO push_alert_state (account_id, alert_key, sent_at) VALUES (?, ?, ?)", (acc_id, akey, now_ts))
                            title = "⚠️ هشدار اتمام حجم اشتراک Seyyed"
                            body = f"تنها {rem_gb:.1f} گیگابایت از حجم اشتراک شما باقی مانده است؛ برای جلوگیری از قطعی نسبت به تمدید اقدام کنید."
                            cur = db.execute(
                                "INSERT INTO push_notifications (title, body, kind, target_account_id, target_platform, sent_fcm_count, created_at) VALUES (?, ?, 'alert', ?, 'all', 0, ?)",
                                (title, body, acc_id, now_ts)
                            )
                            toks = [r["fcm_token"] for r in db.execute("SELECT fcm_token FROM devices WHERE account_id=? AND fcm_token != ''", (acc_id,)).fetchall()]
                            to_dispatch.append((cur.lastrowid, toks, title, body))
        db.commit()

    fcm_total = 0
    for nid, toks, title, body in to_dispatch:
        if toks and sa_raw:
            cnt = await _send_fcm_v1_to_tokens(sa_raw, toks, title, body, kind="alert")
            fcm_total += cnt
            if cnt > 0:
                with get_db() as db:
                    db.execute("UPDATE push_notifications SET sent_fcm_count = ? WHERE id = ?", (cnt, nid))
                    db.commit()

    return {"ok": True, "alerts_queued": len(to_dispatch), "fcm_sent": fcm_total}


@app.on_event("startup")
async def _start_push_alerts_scheduler():
    async def _loop():
        await asyncio.sleep(45)
        while True:
            try:
                await run_auto_subscription_alerts()
            except Exception:
                pass
            await asyncio.sleep(1800)
    asyncio.create_task(_loop())


@app.get("/api/admin/push/config")
def admin_get_push_config(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        cfg = _get_push_cfg(db)
        fcm_cnt = int(db.execute("SELECT COUNT(*) FROM devices WHERE fcm_token != ''").fetchone()[0] or 0)
        hist = [dict(r) for r in db.execute(
            "SELECT id, title, body, kind, target_account_id, target_platform, sent_fcm_count, created_at FROM push_notifications ORDER BY id DESC LIMIT 20"
        ).fetchall()]
    return {
        "ok": True,
        "auto_alerts_enabled": cfg["auto_alerts_enabled"],
        "warn_days_before": cfg["warn_days_before"],
        "warn_quota_gb": cfg["warn_quota_gb"],
        "firebase_connected": bool(cfg["firebase_project_id"]),
        "firebase_project_id": cfg["firebase_project_id"],
        "fcm_devices_count": fcm_cnt,
        "history": hist,
    }


@app.post("/api/admin/push/config")
def admin_save_push_config(req: AdminPushConfigReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        _set_push_cfg_kv(db, "auto_alerts_enabled", "1" if req.auto_alerts_enabled else "0")
        _set_push_cfg_kv(db, "warn_days_before", str(max(0, min(60, int(req.warn_days_before)))))
        _set_push_cfg_kv(db, "warn_quota_gb", f"{max(0.0, min(500.0, float(req.warn_quota_gb))):.1f}")
        if req.firebase_sa_json is not None and req.firebase_sa_json.strip():
            try:
                parsed = json.loads(req.firebase_sa_json.strip())
                if not parsed.get("project_id") or not parsed.get("private_key") or not parsed.get("client_email"):
                    raise ValueError("missing fields")
            except Exception:
                raise HTTPException(status_code=400, detail="فایل Service Account JSON فایربیس معتبر نیست")
            _set_push_cfg_kv(db, "firebase_sa_json", req.firebase_sa_json.strip())
        db.commit()
        cfg = _get_push_cfg(db)
    return {"ok": True, "firebase_project_id": cfg["firebase_project_id"]}


@app.post("/api/admin/push/send")
async def admin_send_manual_push(req: AdminPushSendReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    title = (req.title or "").strip()[:120]
    body = (req.body or "").strip()[:500]
    if not title or not body:
        raise HTTPException(status_code=400, detail="عنوان و متن نوتیفیکیشن الزامی است")
    plat = (req.target_platform or "android").strip().lower()
    if plat not in ("all", "android", "windows", "macos"):
        plat = "android"
    kind = "alert" if req.kind == "alert" else "promo"
    now_ts = int(time.time())
    target_acc_id = None

    with get_db() as db:
        cfg = _get_push_cfg(db)
        sa_raw = cfg["firebase_sa_json"]
        if req.target_username and req.target_username.strip():
            u = req.target_username.strip()
            ar = db.execute("SELECT id FROM accounts WHERE lower(app_username)=lower(?) OR lower(pg_username)=lower(?)", (u, u)).fetchone()
            if not ar:
                raise HTTPException(status_code=404, detail="کاربر مورد نظر یافت نشد")
            target_acc_id = int(ar["id"])

        cur = db.execute(
            "INSERT INTO push_notifications (title, body, kind, target_account_id, target_platform, sent_fcm_count, created_at) VALUES (?, ?, ?, ?, ?, 0, ?)",
            (title, body, kind, target_acc_id, plat, now_ts)
        )
        nid = cur.lastrowid

        if target_acc_id is not None:
            toks = [r["fcm_token"] for r in db.execute("SELECT fcm_token FROM devices WHERE account_id=? AND fcm_token != ''", (target_acc_id,)).fetchall()]
        elif plat == "all":
            toks = [r["fcm_token"] for r in db.execute("SELECT fcm_token FROM devices WHERE fcm_token != ''").fetchall()]
        else:
            toks = [r["fcm_token"] for r in db.execute("SELECT fcm_token FROM devices WHERE lower(platform)=? AND fcm_token != ''", (plat,)).fetchall()]
        db.commit()

    fcm_sent = await _send_fcm_v1_to_tokens(sa_raw, toks, title, body, kind=kind) if (sa_raw and toks) else 0
    if fcm_sent > 0:
        with get_db() as db:
            db.execute("UPDATE push_notifications SET sent_fcm_count = ? WHERE id = ?", (fcm_sent, nid))
            db.commit()

    return {"ok": True, "id": nid, "fcm_sent": fcm_sent, "fcm_targets": len(toks)}


@app.post("/api/admin/push/run-auto-check")
async def admin_run_auto_push_check(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    return await run_auto_subscription_alerts()


@app.delete("/api/admin/push/{notif_id}")
def admin_delete_push_notification(notif_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        db.execute("DELETE FROM push_notifications WHERE id = ?", (int(notif_id),))
        db.commit()
    return {"ok": True}


class AdminDevicePushReq(BaseModel):
    fcm_token: str
    device_model: str = "Android Admin"
    app_version: str = "1.0.0"
    notify_new_order: bool = True
    notify_receipt: bool = True
    notify_paid: bool = True
    notify_unmatched_sms: bool = True


async def notify_admins_fcm(
    title: str,
    body: str,
    event_type: str = "tx_alert",
    order_id: int = 0,
    order_code: str = "",
    extra_data: Optional[dict] = None,
) -> int:
    """Sends a high-priority Google Firebase Heads-Up Popup notification to all registered SeyyedAdmin devices."""
    col_map = {
        "new_order": "notify_new_order",
        "manual_receipt": "notify_receipt",
        "order_paid": "notify_paid",
        "unmatched_sms": "notify_unmatched_sms",
    }
    filter_col = col_map.get(event_type, "")
    with get_db() as db:
        cfg = _get_push_cfg(db)
        sa_raw = cfg.get("firebase_sa_json") or ""
        if not sa_raw:
            return 0
        q = "SELECT fcm_token FROM admin_push_devices WHERE fcm_token != ''"
        if filter_col:
            q += f" AND {filter_col} = 1"
        tokens = [r["fcm_token"].strip() for r in db.execute(q).fetchall() if (r["fcm_token"] or "").strip()]

    if not tokens:
        return 0

    try:
        sa_obj = json.loads(sa_raw)
        access_token, project_id = await _get_fcm_access_token(sa_obj)
        if not access_token or not project_id:
            return 0
        url = f"https://fcm.googleapis.com/v1/projects/{project_id}/messages:send"
        headers = {"Authorization": f"Bearer {access_token}", "Content-Type": "application/json"}
        data_map = {
            "title": str(title),
            "body": str(body),
            "kind": "admin_alert",
            "event_type": str(event_type),
            "order_id": str(order_id or 0),
            "order_code": str(order_code or ""),
            "ts": str(int(time.time())),
        }
        if extra_data:
            for k, v in extra_data.items():
                data_map[str(k)] = str(v)

        sent = 0
        dead_tokens: list[str] = []
        async with make_ipv4_client(timeout=10.0) as client:
            for tok in tokens:
                payload = {
                    "message": {
                        "token": tok,
                        "notification": {"title": title, "body": body},
                        "data": data_map,
                        "android": {
                            "priority": "HIGH",
                            "ttl": "86400s",
                            "notification": {
                                "channel_id": "seyyed_admin_high_v2",
                                "notification_priority": "PRIORITY_MAX",
                                "visibility": "PUBLIC",
                                "default_sound": True,
                                "default_vibrate_timings": True,
                                "tag": f"adm_{event_type}_{order_code or int(time.time())}",
                            },
                        },
                    }
                }
                try:
                    resp = await client.post(url, headers=headers, json=payload)
                    if resp.status_code == 200:
                        sent += 1
                    elif resp.status_code in (404, 410) or "UNREGISTERED" in resp.text:
                        dead_tokens.append(tok)
                except Exception:
                    pass
        if dead_tokens:
            with get_db() as db:
                for dt in dead_tokens:
                    db.execute("DELETE FROM admin_push_devices WHERE fcm_token = ?", (dt,))
                db.commit()
        return sent
    except Exception:
        return 0


@app.post("/api/admin/push/register-admin-device")
def admin_register_push_device(req: AdminDevicePushReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    tok = (req.fcm_token or "").strip()[:512]
    if not tok:
        raise HTTPException(status_code=400, detail="توکن FCM معتبر نیست")
    now_ts = int(time.time())
    with get_db() as db:
        db.execute(
            """INSERT INTO admin_push_devices
               (fcm_token, device_model, app_version, notify_new_order, notify_receipt, notify_paid, notify_unmatched_sms, updated_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?)
               ON CONFLICT(fcm_token) DO UPDATE SET
                   device_model=excluded.device_model,
                   app_version=excluded.app_version,
                   notify_new_order=excluded.notify_new_order,
                   notify_receipt=excluded.notify_receipt,
                   notify_paid=excluded.notify_paid,
                   notify_unmatched_sms=excluded.notify_unmatched_sms,
                   updated_at=excluded.updated_at""",
            (
                tok,
                (req.device_model or "Android Admin").strip()[:80],
                (req.app_version or "1.0.0").strip()[:30],
                1 if req.notify_new_order else 0,
                1 if req.notify_receipt else 0,
                1 if req.notify_paid else 0,
                1 if req.notify_unmatched_sms else 0,
                now_ts,
            ),
        )
        cnt = int(db.execute("SELECT COUNT(*) FROM admin_push_devices").fetchone()[0] or 0)
        db.commit()
    return {"ok": True, "registered_admin_devices": cnt}


@app.get("/api/admin/push/admin-devices")
def admin_list_push_devices(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        rows = [dict(r) for r in db.execute("SELECT id, device_model, app_version, notify_new_order, notify_receipt, notify_paid, notify_unmatched_sms, updated_at FROM admin_push_devices ORDER BY updated_at DESC").fetchall()]
    return {"ok": True, "devices": rows}


@app.post("/api/admin/push/test-admin-popup")
async def admin_test_popup_push(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    sent = await notify_admins_fcm(
        title="🔔 تست نوتیفیکیشن پاپ‌آپ SeyyedAdmin",
        body="اتصال گوگل فایربیس ادمین برقرار است! تمامی تراکنش‌ها، رسیدها و پیامک‌های بانکی به صورت لحظه‌ای نمایش داده می‌شوند.",
        event_type="test_popup",
    )
    return {"ok": True, "sent": sent}


@app.delete("/api/admin/push")
def admin_clear_push_notifications(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        db.execute("DELETE FROM push_notifications")
        db.commit()
    return {"ok": True}


# ==================== IN-APP SUBSCRIPTION SHOP (CARD-TO-CARD AUTO SMS + USDT BEP20) ====================

BSC_USDT_CONTRACT = "0x55d398326f99059ff775485246999027b3197955"
ERC20_TRANSFER_TOPIC = "0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef"
BSC_RPC_ENDPOINTS = [
    "https://bsc-dataseed.binance.org",
    "https://bsc-dataseed1.defibit.io",
    "https://bsc.publicnode.com",
]

_shop_fulfill_lock = asyncio.Lock()


def _normalize_digits_and_fa(text: str) -> str:
    if not text:
        return ""
    trans = str.maketrans("۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩يك", "01234567890123456789یک")
    return text.translate(trans)


_NOBITEX_RATE_LOCK = threading.Lock()
_NOBITEX_RATE_CACHE = {"rate_toman": 0, "updated_at": 0, "source": "cached"}


def _fetch_nobitex_usdt_toman() -> Optional[int]:
    """Fetches live USDT/IRT price from Nobitex (Rials -> divided by 10 for Tomans)."""
    headers = {"User-Agent": "Mozilla/5.0 (compatible; SeyyedVPN-Shop/1.0)", "Accept": "application/json"}
    endpoints = (
        ("https://apiv2.nobitex.ir/v3/orderbook/USDTIRT", "orderbook"),
        ("https://apiv2.nobitex.ir/market/stats?srcCurrency=usdt&dstCurrency=rls", "stats"),
    )
    for url, kind in endpoints:
        try:
            req = urllib.request.Request(url, headers=headers)
            with urllib.request.urlopen(req, timeout=4.5) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            if data.get("status") != "ok":
                continue
            raw_rial = None
            if kind == "orderbook":
                raw_rial = data.get("lastTradePrice")
                if not raw_rial and data.get("bids"):
                    raw_rial = data["bids"][0][0]
            else:
                st = (data.get("stats") or {}).get("usdt-rls") or {}
                raw_rial = st.get("latest") or st.get("bestBuy") or st.get("bestSell")
            if raw_rial:
                toman = int(round(float(raw_rial) / 10.0))
                if 20_000 <= toman <= 5_000_000:
                    return toman
        except Exception:
            continue
    return None


def _resolve_live_usdt_rate(db: sqlite3.Connection, stored_fallback: int, force_refresh: bool = False) -> tuple[int, str, int]:
    now_ts = int(time.time())
    with _NOBITEX_RATE_LOCK:
        cached_rate = int(_NOBITEX_RATE_CACHE.get("rate_toman") or 0)
        cached_ts = int(_NOBITEX_RATE_CACHE.get("updated_at") or 0)
        if not force_refresh and cached_rate >= 20_000 and (now_ts - cached_ts) < 180:
            return cached_rate, str(_NOBITEX_RATE_CACHE.get("source") or "nobitex"), cached_ts

_nobitex_bg_inflight = False


def _refresh_nobitex_rate_bg():
    global _nobitex_bg_inflight
    try:
        live_toman = _fetch_nobitex_usdt_toman()
        if live_toman and live_toman >= 20_000:
            now_ts = int(time.time())
            with _NOBITEX_RATE_LOCK:
                _NOBITEX_RATE_CACHE["rate_toman"] = live_toman
                _NOBITEX_RATE_CACHE["updated_at"] = now_ts
                _NOBITEX_RATE_CACHE["source"] = "nobitex"
            try:
                with get_db() as db:
                    _set_shop_cfg_kv(db, "usdt_rate_toman", str(live_toman))
                    _set_shop_cfg_kv(db, "usdt_rate_updated_at", str(now_ts))
                    db.commit()
            except Exception:
                pass
    finally:
        _nobitex_bg_inflight = False


def _resolve_live_usdt_rate(db: sqlite3.Connection, stored_fallback: int = 290_000, force_refresh: bool = False) -> tuple[int, str, int]:
    """Returns (rate_toman, source, updated_at) without blocking client HTTP requests when a stored/cached rate exists."""
    global _nobitex_bg_inflight
    now_ts = int(time.time())
    with _NOBITEX_RATE_LOCK:
        cached_rate = int(_NOBITEX_RATE_CACHE.get("rate_toman") or 0)
        cached_ts = int(_NOBITEX_RATE_CACHE.get("updated_at") or 0)
        if not force_refresh and cached_rate >= 20_000 and (now_ts - cached_ts) < 180:
            return cached_rate, str(_NOBITEX_RATE_CACHE.get("source") or "nobitex"), cached_ts

    if not force_refresh:
        fb = cached_rate if cached_rate >= 20_000 else max(20_000, int(stored_fallback or 290_000))
        if not _nobitex_bg_inflight:
            _nobitex_bg_inflight = True
            import threading
            threading.Thread(target=_refresh_nobitex_rate_bg, daemon=True).start()
        return fb, ("nobitex" if cached_rate >= 20_000 else "cached"), (cached_ts or now_ts)

    live_toman = _fetch_nobitex_usdt_toman()
    if live_toman and live_toman >= 20_000:
        with _NOBITEX_RATE_LOCK:
            _NOBITEX_RATE_CACHE["rate_toman"] = live_toman
            _NOBITEX_RATE_CACHE["updated_at"] = now_ts
            _NOBITEX_RATE_CACHE["source"] = "nobitex"
        try:
            _set_shop_cfg_kv(db, "usdt_rate_toman", str(live_toman))
            _set_shop_cfg_kv(db, "usdt_rate_updated_at", str(now_ts))
            db.commit()
        except Exception:
            pass
        return live_toman, "nobitex", now_ts

    fb = max(20_000, int(stored_fallback or 290_000))
    with _NOBITEX_RATE_LOCK:
        if int(_NOBITEX_RATE_CACHE.get("rate_toman") or 0) >= 20_000:
            return int(_NOBITEX_RATE_CACHE["rate_toman"]), "cached", int(_NOBITEX_RATE_CACHE.get("updated_at") or now_ts)
        _NOBITEX_RATE_CACHE["rate_toman"] = fb
        _NOBITEX_RATE_CACHE["updated_at"] = now_ts
        _NOBITEX_RATE_CACHE["source"] = "cached"
    return fb, "cached", now_ts


def _compute_auto_usdt(price_toman: float, usdt_rate_toman: int) -> float:
    rate = max(20_000, int(usdt_rate_toman or 290_000))
    return round(max(0.1, float(price_toman) / float(rate)), 2)


def _get_shop_cfg(db: sqlite3.Connection, force_nobitex: bool = False) -> dict:
    rows = {r["k"]: r["v"] for r in db.execute("SELECT k, v FROM shop_settings").fetchall()}
    sms_sec = rows.get("sms_bridge_secret", "").strip()
    if not sms_sec:
        sms_sec = secrets.token_hex(16)
        db.execute("INSERT OR REPLACE INTO shop_settings (k, v) VALUES ('sms_bridge_secret', ?)", (sms_sec,))
        db.commit()
    stored_rate = max(20000, int(float(rows.get("usdt_rate_toman", "290000") or "290000")))
    live_rate, rate_src, rate_ts = _resolve_live_usdt_rate(db, stored_rate, force_refresh=force_nobitex)
    if not rate_ts:
        rate_ts = int(rows.get("usdt_rate_updated_at", "0") or "0")
    return {
        "shop_enabled": rows.get("shop_enabled", "1") != "0",
        "card_number": rows.get("card_number", "").strip(),
        "card_holder": rows.get("card_holder", "").strip(),
        "bank_name": rows.get("bank_name", "").strip(),
        "bep20_wallet": rows.get("bep20_wallet", "").strip(),
        "usdt_rate_toman": live_rate,
        "usdt_rate_source": rate_src,
        "usdt_rate_updated_at": rate_ts,
        "sms_bridge_secret": sms_sec,
        "sms_allowed_senders": rows.get("sms_allowed_senders", "Bank Mellat,MELLAT,ملت,SADERAT,BLU,SEPAH,TEJARAT,PASARGAD,SAMAN,RESALAT,AYANDEH,983000,982000").strip(),
        "pg_default_group_ids": rows.get("pg_default_group_ids", "1,4").strip(),
        "order_expire_minutes": max(10, min(120, int(rows.get("order_expire_minutes", "30") or "30"))),
        "default_max_devices": max(1, min(20, int(rows.get("default_max_devices", "3") or "3"))),
        "tg_bot_token": (os.environ.get("SEYYED_TG_BOT_TOKEN", "").strip() or rows.get("tg_bot_token", "").strip()),
        "tg_admin_chat_id": (os.environ.get("SEYYED_TG_ADMIN_CHAT_ID", "").strip() or rows.get("tg_admin_chat_id", "").strip()),
        "tg_bot_configured": bool(
            (os.environ.get("SEYYED_TG_BOT_TOKEN", "").strip() or rows.get("tg_bot_token", "").strip())
            and (os.environ.get("SEYYED_TG_ADMIN_CHAT_ID", "").strip() or rows.get("tg_admin_chat_id", "").strip())
        ),
        "temp_service_delay_sec": max(60, min(3600, int(rows.get("temp_service_delay_sec", "300") or "300"))),
        "temp_service_mb": max(100, min(2048, int(rows.get("temp_service_mb", "500") or "500"))),
        "temp_service_hours": max(1, min(72, int(rows.get("temp_service_hours", "24") or "24"))),
        "vision_api_key": rows.get("vision_api_key", "").strip(),
        "vision_provider": rows.get("vision_provider", "auto").strip() or "auto",
    }


def _set_shop_cfg_kv(db: sqlite3.Connection, key: str, val: str):
    db.execute("INSERT INTO shop_settings (k, v) VALUES (?, ?) ON CONFLICT(k) DO UPDATE SET v = excluded.v", (key, val))


def _ensure_default_shop_plans(db: sqlite3.Connection):
    cnt = db.execute("SELECT COUNT(*) AS c FROM shop_plans").fetchone()["c"]
    if cnt == 0:
        now_ts = int(time.time())
        defaults = [
            ("یک‌ماهه ۵۰ گیگ", "1 Month • 50 GB", "اقتصادی", "مناسب استفاده روزمره، وب‌گردی و شبکه‌های اجتماعی", 50.0, 30, 3, 145000, 0.0, 0, 1, 10, now_ts),
            ("یک‌ماهه ۱۰۰ گیگ", "1 Month • 100 GB", "پرفروش‌ترین 🔥", "سرعت نامحدود، مناسب استریم، یوتیوب و کار روزانه", 100.0, 30, 3, 245000, 0.0, 1, 1, 20, now_ts),
            ("سه‌ماهه ۲۵۰ گیگ", "3 Months • 250 GB", "به‌صرفه ✦", "۳ ماه اتصال پایدار بدون دغدغه تمدید ماهانه", 250.0, 90, 4, 590000, 0.0, 0, 1, 30, now_ts),
        ]
        db.executemany(
            """INSERT INTO shop_plans
               (name_fa, name_en, badge_text, description_fa, data_gb, duration_days, max_devices,
                price_toman, price_usdt, is_featured, is_enabled, sort_order, created_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            defaults,
        )
        db.commit()
    else:
        # Ensure all plans calculate USDT dynamically from live Nobitex rate (clears any accidental Toman-in-USDT entries like 280000)
        cur = db.execute("UPDATE shop_plans SET price_usdt = 0.0 WHERE price_usdt != 0.0")
        if cur.rowcount:
            db.commit()


def _parse_group_ids(raw: str) -> list[int]:
    out = []
    for part in (raw or "").replace(";", ",").split(","):
        p = part.strip()
        if p.isdigit():
            out.append(int(p))
    return out or [1, 4]


def _evaluate_coupon(db: sqlite3.Connection, code_raw: str, base_toman: int) -> tuple[bool, str, int, str]:
    code = (code_raw or "").strip().upper()
    if not code:
        return True, "", 0, ""
    row = db.execute("SELECT * FROM shop_coupons WHERE upper(code) = ? AND is_enabled = 1", (code,)).fetchone()
    if not row:
        return False, "", 0, "کد تخفیف معتبر نیست"
    now_ts = int(time.time())
    if int(row["expires_at"] or 0) > 0 and int(row["expires_at"]) < now_ts:
        return False, "", 0, "مهلت این کد تخفیف به پایان رسیده است"
    if int(row["max_uses"] or 0) > 0 and int(row["used_count"] or 0) >= int(row["max_uses"]):
        return False, "", 0, "ظرفیت استفاده از این کد تخفیف تکمیل شده است"
    dtype = (row["discount_type"] or "percent").lower()
    dval = float(row["discount_value"] or 0.0)
    if dtype == "fixed_toman":
        disc = min(max(0, int(round(dval))), max(0, base_toman - 1000))
    else:
        pct = max(0.0, min(95.0, dval))
        disc = int(round(base_toman * (pct / 100.0)))
        disc = min(disc, max(0, base_toman - 1000))
    return True, row["code"].upper(), disc, ""


def _allocate_unique_toman(db: sqlite3.Connection, base_toman: int, now_ts: int) -> int:
    active = {
        int(r["exact_toman"])
        for r in db.execute(
            "SELECT exact_toman FROM shop_orders WHERE status IN ('pending', 'expired') AND payment_method = 'card' AND expires_at > ?",
            (now_ts - 3600,),
        ).fetchall()
    }
    # Add a unique 3-digit Toman suffix (111..989) so every pending card order has an unmistakable amount
    for _ in range(120):
        offset = secrets.randbelow(879) + 111
        cand = int(base_toman) + offset
        if cand not in active:
            return cand
    return int(base_toman) + (now_ts % 899) + 101


def _allocate_unique_usdt(db: sqlite3.Connection, base_usdt: float, now_ts: int) -> float:
    active = {
        round(float(r["exact_usdt"]), 3)
        for r in db.execute(
            "SELECT exact_usdt FROM shop_orders WHERE status IN ('pending', 'expired') AND payment_method = 'bep20' AND expires_at > ?",
            (now_ts - 3600,),
        ).fetchall()
    }
    base_clean = max(0.05, round(float(base_usdt), 2))
    # Prefer +0.001 .. +0.009 first so e.g. 0.17 USDT becomes 0.171 .. 0.179 USDT (keeps exact 2-decimal price!)
    milli_candidates = list(range(1, 10))
    secrets.SystemRandom().shuffle(milli_candidates)
    for m in milli_candidates:
        cand = round(base_clean + (m / 1000.0), 3)
        if cand not in active:
            return cand
    for _ in range(120):
        micro = (secrets.randbelow(89) + 10) / 1000.0
        cand = round(base_clean + micro, 3)
        if cand not in active:
            return cand
    return round(base_clean + 0.007, 3)


def parse_iran_bank_sms(body_raw: str) -> tuple[bool, list[int]]:
    """
    Parses Iranian bank SMS text.
    Returns (is_deposit, candidate_toman_amounts).
    Handles both Rial and Toman automatically and ignores withdrawals/debits.
    """
    txt = _normalize_digits_and_fa(body_raw or "")
    low = txt.lower()
    deposit_kw = ("واریز", "واريز", "انتقال به", "دریافت", "بستانکار", "افزایش", "شارژ حساب", "مبلغ:+", "مبلغ:+ ", "+")
    withdraw_kw = ("برداشت", "انتقال از", "کسر از", "خرید", "پرداخت", "بدهکار", "کاهش", "مبلغ:-")

    has_dep = any(k in low for k in deposit_kw)
    has_wd = any(k in low for k in withdraw_kw)
    # Must look like a deposit (not a withdrawal)
    if has_wd and not any(k in low for k in ("واریز", "واريز", "انتقال به", "بستانکار")):
        return False, []
    if not has_dep:
        return False, []

    # Extract deposit amount(s): FIRST prioritize numbers immediately following deposit keywords (e.g. واريز1,456,290 or واریز: 150,000)
    nums: list[int] = []
    # Strip dates & times (e.g., 1405/09/24, 05/09/24-01:15) and masked card numbers
    cleaned = re.sub(r"\b\d{2,4}[/-]\d{1,2}[/-]\d{1,4}\b", " ", txt)
    cleaned = re.sub(r"\b\d{1,2}:\d{2}(?::\d{2})?\b", " ", cleaned)
    cleaned = re.sub(r"\d{4}[-*]+\d{2,4}", " ", cleaned)

    is_explicit_toman = ("تومان" in low or "تومن" in low) and ("ریال" not in low)
    is_explicit_rial = ("ریال" in low or "rial" in low) and ("تومان" not in low)

    def _add_amount_val(val: int):
        if val < 1000:
            return
        if is_explicit_rial:
            if val % 10 == 0 and val >= 10000:
                nums.append(val // 10)
            nums.append(val)
        elif is_explicit_toman:
            nums.append(val)
        else:
            # Iranian banks (like Bank Mellat: واريز1,456,290) almost always report in Rials when unit is omitted
            if val % 10 == 0 and val >= 10000:
                nums.append(val // 10)
            nums.append(val)

    # Priority 1: Number right after واریز / انتقال به / مبلغ / بستانکار (even with ZERO space, e.g. واريز1,456,290)
    for m in re.finditer(r"(?:واریز|انتقال\s*به|بستانکار|دریافت|مبلغ)\s*[:+\-]?\s*(\d{1,3}(?:[,،.]\d{3})+|\d{4,11})", cleaned):
        raw_num = re.sub(r"[^\d]", "", m.group(1))
        if raw_num and len(raw_num) <= 11:
            _add_amount_val(int(raw_num))

    # Priority 2: Other numbers excluding account numbers (حساب...) and balances (مانده...)
    no_acc_bal = re.sub(r"(?:حساب|شماره\s*حساب|مانده|موجودی)\s*[:]?\s*[\d,،.]+", " ", cleaned)
    for m in re.finditer(r"(?<![\d/:-])(\d{1,3}(?:[,،.]\d{3})+|\d{4,11})(?![\d/:-])", no_acc_bal):
        raw_num = re.sub(r"[^\d]", "", m.group(1))
        if raw_num and len(raw_num) <= 11:
            _add_amount_val(int(raw_num))

    # Deduplicate preserving order
    seen: set[int] = set()
    uniq: list[int] = []
    for n in nums:
        if n not in seen:
            seen.add(n)
            uniq.append(n)
    return True, uniq


async def fulfill_shop_order(order_id: int, verified_by: str, tx_ref: str = "") -> dict:
    """
    Atomically marks a pending order as paid and provisions/renews the user on PasarGuard + Seyyed DB.
    Sends an instant FCM/in-app notification upon completion.
    """
    async with _shop_fulfill_lock:
        with get_db() as db:
            order = db.execute("SELECT * FROM shop_orders WHERE id = ?", (int(order_id),)).fetchone()
            if not order:
                raise HTTPException(status_code=404, detail="سفارش پیدا نشد")
            if order["status"] == "paid":
                return {"ok": True, "already_paid": True, "order_code": order["order_code"]}
            cfg = _get_shop_cfg(db)
            order_dict = dict(order)

        now_ts = int(time.time())
        group_ids = _parse_group_ids(cfg["pg_default_group_ids"])
        created_pg_user = ""
        created_acc_id = order_dict.get("account_id")
        notif_title = "✅ اشتراک Seyyed شما فعال شد!"
        notif_body = f"پلن «{order_dict['plan_name_fa']}» با موفقیت روی حساب شما اعمال شد. لذت ببرید!"

        if order_dict["order_type"] == "new_account":
            base_u = re.sub(r"[^a-zA-Z0-9_]", "", (order_dict["desired_username"] or "").strip()) or f"user{secrets.randbelow(90000)+10000}"
            pg_uname = f"sy_{base_u.lower()[:18]}_{secrets.token_hex(2)}"
            pg_res = await pg.create_shop_user(
                pg_username=pg_uname,
                data_gb=float(order_dict["data_gb"]),
                duration_days=int(order_dict["duration_days"]),
                group_ids=group_ids,
                note=f"Seyyed Shop #{order_dict['order_code']} ({verified_by})",
            )
            created_pg_user = str(pg_res.get("username") or pg_uname)
            sub_path = str(pg_res.get("subscription_url") or "")
            sub_full = sub_path if sub_path.startswith("http") else (f"{PG_BASE_URL}{sub_path}" if sub_path else "")

            with get_db() as db:
                desired_u = (order_dict["desired_username"] or created_pg_user).strip()
                ex = db.execute("SELECT id FROM accounts WHERE lower(app_username) = lower(?)", (desired_u,)).fetchone()
                if ex:
                    desired_u = f"{desired_u}_{secrets.token_hex(2)}"
                access_code = f"SVPN-{secrets.token_hex(4).upper()}"
                cur = db.execute(
                    """INSERT INTO accounts
                       (pg_username, sub_url, app_username, password_hash, access_code,
                        max_devices, is_blocked, created_at, last_login_at)
                       VALUES (?, ?, ?, ?, ?, ?, 0, ?, ?)""",
                    (
                        created_pg_user,
                        sub_full,
                        desired_u,
                        order_dict["desired_password_hash"],
                        access_code,
                        max(1, int(order_dict["max_devices"] or cfg["default_max_devices"])),
                        now_ts,
                        now_ts,
                    ),
                )
                created_acc_id = int(cur.lastrowid)
                shop_identity.bind_paid(db,int(order_id),created_acc_id)
                if order_dict["coupon_code"]:
                    db.execute("UPDATE shop_coupons SET used_count = used_count + 1 WHERE upper(code) = upper(?)", (order_dict["coupon_code"],))
                db.execute(
                    """UPDATE shop_orders
                       SET status = 'paid', verified_by = ?, tx_ref = ?, created_pg_username = ?,
                           created_account_id = ?, desired_username = ?, paid_at = ?,
                           temp_status = CASE WHEN temp_status = 'active' THEN 'converted' ELSE temp_status END
                       WHERE id = ?""",
                    (verified_by, tx_ref[:140], created_pg_user, created_acc_id, desired_u, now_ts, int(order_id)),
                )
                db.execute(
                    "UPDATE temp_service_grants SET status = 'converted' WHERE order_id = ? AND status = 'active'",
                    (int(order_id),),
                )
                db.commit()
            prev_tmp_new = str(order_dict.get("temp_pg_username") or "").strip()
            if prev_tmp_new and prev_tmp_new.startswith("sy_tmp_") and prev_tmp_new != created_pg_user:
                asyncio.create_task(pg.delete_user(prev_tmp_new))
            if verified_by in ("auto_sms", "auto_bep20"):
                amt_lbl = f"{float(order_dict['exact_usdt']):.3f} USDT" if order_dict["payment_method"] == "bep20" else f"{int(order_dict['exact_toman']) * 10:,} ریال"
                asyncio.create_task(notify_admins_fcm(
                    title=f"💰 خرید خودکار جدید ({order_dict['order_code']})",
                    body=f"اکانت جدید «{desired_u}» با پلن «{order_dict['plan_name_fa']}» ({amt_lbl}) خودکار فعال شد.",
                    event_type="order_paid",
                    order_id=int(order_id),
                    order_code=str(order_dict["order_code"]),
                ))
            return {"ok": True, "order_code": order_dict["order_code"], "created_username": desired_u, "account_id": created_acc_id}
        else:
            # Renew / Top-up existing account
            with get_db() as db:
                acc = db.execute("SELECT * FROM accounts WHERE id = ?", (int(order_dict["account_id"]),)).fetchone()
                if not acc:
                    raise HTTPException(status_code=404, detail="حساب کاربری سفارش پیدا نشد")
                root_acc = db.execute("SELECT * FROM accounts WHERE id = ?", (acc["parent_account_id"],)).fetchone() if acc["parent_account_id"] else acc
                if not root_acc:
                    raise HTTPException(status_code=404, detail="حساب اصلی پیدا نشد")
                pg_uname = (root_acc["pg_username"] or "").strip()
                sub_url = (root_acc["sub_url"] or "").strip()
                root_id = int(root_acc["id"])

            try:
                await sync_pending_ssh_to_pasarguard(root_id, min_chunk_bytes=1)
            except Exception:
                pass

            # Clear any leftover un-deducted external bytes from an already-exhausted old package
            # so they NEVER subtract from or falsely exhaust the newly purchased package!
            with get_db() as db:
                rt_chk = db.execute("SELECT ext_used_bytes, ssh_pg_pending_bytes FROM accounts WHERE id = ?", (root_id,)).fetchone()
                rem_ext = max(0, int((rt_chk["ext_used_bytes"] if rt_chk else 0) or 0))
                if rem_ext > 0:
                    db.execute(
                        """UPDATE accounts
                           SET ext_used_bytes = 0,
                               ssh_pg_pending_bytes = 0,
                               ssh_pg_deducted_bytes = COALESCE(ssh_pg_deducted_bytes, 0) + ?
                           WHERE id = ?""",
                        (rem_ext, root_id),
                    )
                    db.commit()

            await pg.extend_shop_user(
                pg_username=pg_uname,
                data_gb=float(order_dict["data_gb"]),
                duration_days=int(order_dict["duration_days"]),
            )
            _pg_status_cache.pop(pg_uname, None)
            try:
                await asyncio.wait_for(_fetch_live_pg_and_cache(root_id, pg_uname, sub_url), timeout=8.0)
            except Exception:
                pass

            # Clear any active temporary service marker cleanly upon full order approval
            prev_temp_pg = str(order_dict.get("temp_pg_username") or "").strip()
            with get_db() as db:
                if order_dict["coupon_code"]:
                    db.execute("UPDATE shop_coupons SET used_count = used_count + 1 WHERE upper(code) = upper(?)", (order_dict["coupon_code"],))
                db.execute(
                    """UPDATE shop_orders
                       SET status = 'paid', verified_by = ?, tx_ref = ?, created_pg_username = ?,
                           paid_at = ?, temp_status = CASE WHEN temp_status = 'active' THEN 'converted' ELSE temp_status END
                       WHERE id = ?""",
                    (verified_by, tx_ref[:140], pg_uname, now_ts, int(order_id)),
                )
                db.execute(
                    "UPDATE temp_service_grants SET status = 'converted' WHERE order_id = ? AND status = 'active'",
                    (int(order_id),),
                )
                push_cfg = _get_push_cfg(db)
                db.execute(
                    "INSERT INTO push_notifications (title, body, kind, target_account_id, target_platform, sent_fcm_count, created_at) VALUES (?, ?, 'alert', ?, 'all', 0, ?)",
                    (notif_title, notif_body, int(order_dict["account_id"]), now_ts),
                )
                toks = [r["fcm_token"] for r in db.execute("SELECT fcm_token FROM devices WHERE account_id = ? AND fcm_token != ''", (int(order_dict["account_id"]),)).fetchall()]
                db.commit()

            if prev_temp_pg and prev_temp_pg.startswith("sy_tmp_") and prev_temp_pg != pg_uname:
                asyncio.create_task(pg.delete_user(prev_temp_pg))

            if push_cfg.get("firebase_sa_json") and toks:
                try:
                    await _send_fcm_v1_to_tokens(push_cfg["firebase_sa_json"], toks, notif_title, notif_body, kind="alert")
                except Exception:
                    pass
            if verified_by in ("auto_sms", "auto_bep20"):
                amt_lbl = f"{float(order_dict['exact_usdt']):.3f} USDT" if order_dict["payment_method"] == "bep20" else f"{int(order_dict['exact_toman']) * 10:,} ریال"
                asyncio.create_task(notify_admins_fcm(
                    title=f"💰 تمدید خودکار موفق ({order_dict['order_code']})",
                    body=f"پلن «{order_dict['plan_name_fa']}» برای «{pg_uname}» ({amt_lbl}) خودکار شارژ شد.",
                    event_type="order_paid",
                    order_id=int(order_id),
                    order_code=str(order_dict["order_code"]),
                ))
            return {"ok": True, "order_code": order_dict["order_code"], "pg_username": pg_uname}


async def fulfill_shop_order_with_retry(order_id: int, verified_by: str, tx_ref: str = "", attempts: int = 3) -> dict:
    """Calls fulfill_shop_order with automatic retry on transient PasarGuard 502/503/network errors."""
    last_exc = None
    for attempt in range(1, max(1, attempts) + 1):
        try:
            return await fulfill_shop_order(int(order_id), verified_by=verified_by, tx_ref=tx_ref)
        except HTTPException as he:
            # Don't retry client/business errors (4xx); only retry 5xx
            if he.status_code < 500:
                raise
            last_exc = he
        except Exception as exc:
            last_exc = exc
        print(f"[SHOP] fulfill_shop_order(id={order_id}, by={verified_by}) attempt {attempt}/{attempts} failed: {last_exc}", flush=True)
        if attempt < attempts:
            await asyncio.sleep(2.0 * attempt)
    raise last_exc


async def reconcile_matched_sms_orders() -> int:
    """Self-healing loop: if a bank SMS matched an order while PasarGuard had a momentary 503, auto-fulfill it."""
    cutoff = int(time.time()) - 7200  # last 2 hours
    with get_db() as db:
        rows = db.execute(
            """SELECT o.id AS order_id, o.order_code, l.id AS log_id, l.sender
               FROM shop_sms_logs l
               JOIN shop_orders o ON upper(o.order_code) = upper(l.matched_order_code)
               WHERE l.status = 'matched'
                 AND l.matched_order_code != ''
                 AND l.received_at >= ?
                 AND o.status IN ('pending', 'expired')
               ORDER BY l.id DESC LIMIT 10""",
            (cutoff,),
        ).fetchall()
    healed = 0
    for r in rows:
        try:
            await fulfill_shop_order_with_retry(
                int(r["order_id"]),
                verified_by="auto_sms",
                tx_ref=f"SMS:{str(r['sender'] or '')[:30]}#{r['log_id']}",
                attempts=2,
            )
            print(f"[SHOP] Self-healed matched SMS order {r['order_code']} (id={r['order_id']})", flush=True)
            healed += 1
        except Exception as exc:
            print(f"[SHOP] Self-heal retry failed for {r['order_code']}: {exc}", flush=True)
    return healed


async def _bsc_rpc_call(method: str, params: list) -> Optional[dict]:
    payload = {"jsonrpc": "2.0", "id": 1, "method": method, "params": params}
    for ep in BSC_RPC_ENDPOINTS:
        try:
            async with make_ipv4_client(timeout=10.0) as client:
                r = await client.post(ep, json=payload)
                if r.status_code == 200:
                    data = r.json()
                    if "result" in data and data["result"] is not None:
                        return data
        except Exception:
            continue
    return None


async def poll_bep20_pending_orders() -> int:
    """Checks BSC USDT Transfer logs to admin wallet and auto-fulfills matching pending (or 60m grace expired) BEP20 orders."""
    now_ts = int(time.time())
    with get_db() as db:
        db.execute("UPDATE shop_orders SET status = 'expired' WHERE status = 'pending' AND expires_at > 0 AND expires_at < ?", (now_ts,))
        db.commit()
        pending = db.execute(
            """SELECT * FROM shop_orders
               WHERE status IN ('pending', 'expired') AND payment_method = 'bep20' AND expires_at >= ?
               ORDER BY CASE WHEN status = 'pending' THEN 0 ELSE 1 END ASC, id DESC""",
            (now_ts - 3600,),
        ).fetchall()
        if not pending:
            return 0
        cfg = _get_shop_cfg(db)
        wallet = (cfg["bep20_wallet"] or "").strip().lower()
        used_txs = {
            (r["tx_ref"] or "").lower()
            for r in db.execute("SELECT tx_ref FROM shop_orders WHERE status = 'paid' AND tx_ref != ''").fetchall()
        }

    if not re.fullmatch(r"0x[a-f0-9]{40}", wallet):
        return 0

    blk_res = await _bsc_rpc_call("eth_blockNumber", [])
    if not blk_res:
        return 0
    latest_blk = int(blk_res["result"], 16)
    from_blk = max(0, latest_blk - 650)  # ~32 minutes on BSC (3s/block)
    padded_wallet = "0x" + ("0" * 24) + wallet[2:]

    logs_res = await _bsc_rpc_call(
        "eth_getLogs",
        [{
            "fromBlock": hex(from_blk),
            "toBlock": "latest",
            "address": BSC_USDT_CONTRACT,
            "topics": [ERC20_TRANSFER_TOPIC, None, padded_wallet],
        }],
    )
    if not logs_res or not isinstance(logs_res.get("result"), list):
        return 0

    matched = 0
    for lg in logs_res["result"]:
        tx_hash = str(lg.get("transactionHash") or "").lower()
        if not tx_hash or tx_hash in used_txs:
            continue
        raw_data = str(lg.get("data") or "0x0")
        try:
            amt_usdt = int(raw_data, 16) / (10 ** 18)
        except Exception:
            continue
        for ord_row in pending:
            target = float(ord_row["exact_usdt"] or 0.0)
            if target > 0 and abs(amt_usdt - target) <= 0.0006:
                try:
                    await fulfill_shop_order_with_retry(int(ord_row["id"]), verified_by="auto_bep20", tx_ref=tx_hash, attempts=3)
                    used_txs.add(tx_hash)
                    matched += 1
                except Exception as exc:
                    print(f"[SHOP] BEP20 auto-fulfill failed for order {ord_row['order_code']}: {exc}", flush=True)
                break
    return matched


async def verify_single_bep20_tx(order_row: dict, wallet_raw: str, tx_hash_raw: str) -> tuple[bool, str]:
    tx_hash = (tx_hash_raw or "").strip().lower()
    if not re.fullmatch(r"0x[a-f0-9]{64}", tx_hash):
        return False, "فرمت TxHash نامعتبر است (باید با 0x شروع شود و ۶۶ کاراکتر باشد)"
    wallet = (wallet_raw or "").strip().lower()
    if not re.fullmatch(r"0x[a-f0-9]{40}", wallet):
        return False, "آدرس ولت BEP20 در پنل ادمین تنظیم نشده است"

    with get_db() as db:
        dup = db.execute("SELECT id FROM shop_orders WHERE lower(tx_ref) = ? AND status = 'paid'", (tx_hash,)).fetchone()
        if dup:
            return False, "این تراکنش قبلاً برای سفارش دیگری ثبت شده است"

    rcpt = await _bsc_rpc_call("eth_getTransactionReceipt", [tx_hash])
    if not rcpt or not isinstance(rcpt.get("result"), dict):
        return False, "تراکنش هنوز روی شبکه BSC تایید نشده؛ ۳۰ ثانیه دیگر دوباره بزنید"
    res = rcpt["result"]
    if str(res.get("status") or "").lower() != "0x1":
        return False, "تراکنش روی بلاک‌چین ناموفق (Failed) بوده است"

    padded_wallet = "0x" + ("0" * 24) + wallet[2:]
    target = float(order_row["exact_usdt"] or 0.0)
    for lg in res.get("logs") or []:
        if str(lg.get("address") or "").lower() != BSC_USDT_CONTRACT:
            continue
        topics = [str(t).lower() for t in (lg.get("topics") or [])]
        if len(topics) >= 3 and topics[0] == ERC20_TRANSFER_TOPIC and topics[2] == padded_wallet:
            try:
                amt = int(str(lg.get("data") or "0x0"), 16) / (10 ** 18)
            except Exception:
                continue
            if abs(amt - target) <= 0.0006:
                await fulfill_shop_order_with_retry(int(order_row["id"]), verified_by="auto_bep20", tx_ref=tx_hash, attempts=3)
                return True, "تراکنش BEP20 تایید و اشتراک شما فعال شد ✅"
            return False, f"مبلغ واریزی ({amt:.3f} USDT) با مبلغ دقیق سفارش ({target:.3f} USDT) مطابقت ندارد"
    return False, "در این تراکنش واریز USDT به ولت مقصد پیدا نشد"


@app.on_event("startup")
async def _start_bep20_shop_poller():
    async def _geo_startup_and_periodic():
        await asyncio.sleep(2)
        try:
            await refresh_all_server_geo_cities()
        except Exception:
            pass
        while True:
            await asyncio.sleep(1800)
            try:
                await refresh_all_server_geo_cities()
            except Exception:
                pass

    async def _bep20_loop():
        await asyncio.to_thread(_refresh_nobitex_rate_bg)
        await asyncio.sleep(15)
        tick = 0
        while True:
            tick += 1
            if tick % 7 == 0:
                asyncio.create_task(asyncio.to_thread(_refresh_nobitex_rate_bg))
            try:
                await poll_bep20_pending_orders()
            except Exception:
                pass
            try:
                await reconcile_matched_sms_orders()
            except Exception:
                pass
            await asyncio.sleep(18)

    asyncio.create_task(_geo_startup_and_periodic())
    asyncio.create_task(_bep20_loop())
    asyncio.create_task(_temp_service_scheduler_loop())
    asyncio.create_task(_tg_admin_bot.run_polling_forever())


class ShopCouponCheckReq(BaseModel):
    plan_id: int
    coupon_code: str = ""


class ShopLookupAccountReq(BaseModel):
    identifier: str
    device_id: str = ""


class ShopCreateOrderReq(BaseModel):
    telegram_proof: str = ""
    plan_id: int
    payment_method: str = "card"  # card | bep20
    order_type: str = "renew"  # renew | new_account
    coupon_code: str = ""
    desired_username: str = ""
    desired_password: str = ""
    renew_target_token: str = ""
    renew_identifier: str = ""
    device_id: str = ""
    client_platform: str = ""


class ShopVerifyTxReq(BaseModel):
    tx_hash: str = ""
    receipt_note: str = ""
    receipt_image_b64: str = ""
    device_id: str = ""
    client_platform: str = ""


class IncomingSmsReq(BaseModel):
    sender: str = ""
    body: str = ""
    received_at: int = 0
    client_trusted_sender: bool = False


class SyncSmsSendersReq(BaseModel):
    senders: str = ""


class AdminShopSettingsReq(BaseModel):
    shop_enabled: bool = True
    card_number: str = ""
    card_holder: str = ""
    bank_name: str = ""
    bep20_wallet: str = ""
    usdt_rate_toman: int = 85000
    sms_allowed_senders: str = ""
    pg_default_group_ids: str = "1,4"
    order_expire_minutes: int = 30
    default_max_devices: int = 3
    tg_bot_token: str = ""
    tg_admin_chat_id: str = ""
    temp_service_delay_sec: int = 300
    temp_service_mb: int = 500
    temp_service_hours: int = 24
    vision_api_key: str = ""
    vision_provider: str = "auto"


class AdminShopPlanReq(BaseModel):
    id: int = 0
    name_fa: str
    name_en: str = ""
    badge_text: str = ""
    description_fa: str = ""
    data_gb: float = 50.0
    duration_days: int = 30
    max_devices: int = 3
    price_toman: int = 150000
    price_usdt: float = 0.0
    is_featured: bool = False
    is_enabled: bool = True
    sort_order: int = 10


class AdminShopCouponReq(BaseModel):
    code: str
    discount_type: str = "percent"  # percent | fixed_toman
    discount_value: float = 10.0
    max_uses: int = 0
    expires_days: int = 0


@app.get("/api/v1/shop/catalog")
def client_shop_catalog():
    with get_db() as db:
        _ensure_default_shop_plans(db)
        cfg = _get_shop_cfg(db)
        rows = db.execute("SELECT * FROM shop_plans WHERE is_enabled = 1 ORDER BY sort_order ASC, id ASC").fetchall()
    rate = cfg["usdt_rate_toman"]
    plans = []
    for r in rows:
        d = dict(r)
        d["price_usdt"] = _compute_auto_usdt(d["price_toman"], rate)
        plans.append(d)
    return {
        "ok": True,
        "shop_enabled": cfg["shop_enabled"],
        "telegram_required":shop_identity.enabled(),
        "card_enabled": bool(cfg["card_number"]),
        "bep20_enabled": bool(re.fullmatch(r"0x[a-fA-F0-9]{40}", cfg["bep20_wallet"])),
        "usdt_rate_toman": rate,
        "usdt_rate_source": cfg.get("usdt_rate_source", "nobitex"),
        "plans": plans,
    }


@app.post("/api/v1/shop/validate-coupon")
def client_validate_coupon(req: ShopCouponCheckReq):
    with get_db() as db:
        plan = db.execute("SELECT * FROM shop_plans WHERE id = ? AND is_enabled = 1", (int(req.plan_id),)).fetchone()
        if not plan:
            raise HTTPException(status_code=404, detail="پلن انتخابی پیدا نشد")
        cfg = _get_shop_cfg(db)
        ok, code, disc_toman, err = _evaluate_coupon(db, req.coupon_code, int(plan["price_toman"]))
        if not ok:
            raise HTTPException(status_code=400, detail=err)
        final_toman = max(1000, int(plan["price_toman"]) - disc_toman)
        final_usdt = _compute_auto_usdt(final_toman, cfg["usdt_rate_toman"])
    return {
        "ok": True,
        "coupon_code": code,
        "original_toman": int(plan["price_toman"]),
        "discount_toman": disc_toman,
        "final_toman": final_toman,
        "final_usdt": final_usdt,
    }


def make_renew_target_token(account_id: int, ttl_sec: int = 7200) -> str:
    exp = int(time.time()) + max(300, int(ttl_sec))
    msg = f"shop_renew:{int(account_id)}:{exp}".encode("utf-8")
    sig = hmac.new(JWT_SECRET.encode("utf-8"), msg, hashlib.sha256).hexdigest()[:32]
    return f"{int(account_id)}.{exp}.{sig}"


def verify_renew_target_token(token: str) -> Optional[int]:
    t = (token or "").strip()
    if not t:
        return None
    parts = t.split(".")
    if len(parts) != 3:
        return None
    try:
        aid = int(parts[0])
        exp = int(parts[1])
        sig = parts[2]
    except Exception:
        return None
    if aid <= 0 or exp < int(time.time()):
        return None
    msg = f"shop_renew:{aid}:{exp}".encode("utf-8")
    expected = hmac.new(JWT_SECRET.encode("utf-8"), msg, hashlib.sha256).hexdigest()[:32]
    if not hmac.compare_digest(sig, expected):
        return None
    return aid


async def _resolve_account_for_shop_renewal(raw_identifier: str) -> dict:
    """
    Identifies an existing Seyyed or PasarGuard subscription for pre-login renewal.
    Accepts: app_username, pg_username, full PasarGuard subscription link (any domain /sub/<slug>),
    /sub/<slug> path, bare PasarGuard v3 sub token (djM...), or SVPN-XXXX-XXXX access code.
    Works seamlessly even when the subscription is expired or out of data.
    """
    ident = re.sub(r"[\u200b-\u200f\u202a-\u202e\u2066-\u2069]", "", (raw_identifier or "")).strip()
    if len(ident) < 2:
        raise HTTPException(status_code=400, detail="لطفاً نام کاربری یا لینک اشتراک خود را وارد کنید")

    now_ts = int(time.time())
    acc_row = None

    # 1) Check dedicated SVPN-XXXX-XXXX access code
    m_svpn = re.search(r"(SVPN-[A-Z0-9]{4,12}(?:-[A-Z0-9]{4,12})?)", ident, re.IGNORECASE)
    if m_svpn:
        svpn_code = m_svpn.group(1).upper()
        with get_db() as db:
            acc_row = db.execute("SELECT * FROM accounts WHERE UPPER(access_code) = ?", (svpn_code,)).fetchone()
        if not acc_row:
            raise HTTPException(status_code=404, detail="کد اختصاصی واردشده معتبر نیست")

    # 2) Check Subscription URL / /sub/<slug> / bare PasarGuard djM... token
    elif (
        ident.lower().startswith(("http://", "https://"))
        or "/sub/" in ident
        or re.fullmatch(r"djM[a-zA-Z0-9_-]{8,}\.[a-zA-Z0-9_-]{12,}", ident)
    ):
        if "/sub/" in ident:
            slug = ident.split("/sub/", 1)[1].split("?")[0].split("#")[0].strip().strip("/")
        elif re.fullmatch(r"djM[a-zA-Z0-9_-]{8,}\.[a-zA-Z0-9_-]{12,}", ident):
            slug = ident
        else:
            raise HTTPException(status_code=400, detail="لینک اشتراک معتبر نیست؛ لینک ساب باید شامل /sub/ باشد")

        if not slug or len(slug) < 6:
            raise HTTPException(status_code=400, detail="لینک اشتراک ناقص است")

        canonical_url = f"{PG_BASE_URL}/sub/{slug}"
        with get_db() as db:
            acc_row = db.execute(
                "SELECT * FROM accounts WHERE LOWER(sub_url) = LOWER(?) OR sub_url LIKE ? ORDER BY parent_account_id IS NOT NULL ASC, id ASC LIMIT 1",
                (canonical_url, f"%/sub/{slug}%"),
            ).fetchone()

        if not acc_row:
            probe_url = ident if ident.lower().startswith(("http://", "https://")) else canonical_url
            pg_username, resolved_url, _ = await pg.resolve_sub_url(probe_url)
            with get_db() as db:
                acc_row = db.execute("SELECT * FROM accounts WHERE LOWER(pg_username) = LOWER(?)", (pg_username,)).fetchone()
                if acc_row:
                    if not (acc_row["sub_url"] or "").strip():
                        db.execute("UPDATE accounts SET sub_url = ? WHERE id = ?", (resolved_url, acc_row["id"]))
                        db.commit()
                        acc_row = db.execute("SELECT * FROM accounts WHERE id = ?", (acc_row["id"],)).fetchone()
                else:
                    cur = db.execute(
                        "INSERT INTO accounts (app_username, password_hash, pg_username, sub_url, access_code, created_at) VALUES (NULL, '', ?, ?, ?, ?)",
                        (pg_username, resolved_url, generate_access_code(), now_ts),
                    )
                    db.commit()
                    acc_row = db.execute("SELECT * FROM accounts WHERE id = ?", (int(cur.lastrowid),)).fetchone()

    # 3) Plain username (app_username or pg_username)
    else:
        with get_db() as db:
            acc_row = db.execute(
                "SELECT * FROM accounts WHERE LOWER(app_username) = LOWER(?) OR LOWER(pg_username) = LOWER(?) ORDER BY (LOWER(COALESCE(app_username,'')) = LOWER(?)) DESC, id ASC LIMIT 1",
                (ident, ident, ident),
            ).fetchone()

        if not acc_row:
            pg_user = await pg.get_user(ident)
            if not pg_user and ident != ident.lower():
                pg_user = await pg.get_user(ident.lower())
            if not pg_user:
                raise HTTPException(status_code=404, detail="اکانتی با این نام کاربری یا لینک اشتراک پیدا نشد")
            real_pg_u = str(pg_user.get("username") or ident).strip()
            sub_path = str(pg_user.get("subscription_url") or "")
            sub_full = sub_path if sub_path.startswith("http") else (f"{PG_BASE_URL}{sub_path}" if sub_path else "")
            with get_db() as db:
                acc_row = db.execute("SELECT * FROM accounts WHERE LOWER(pg_username) = LOWER(?)", (real_pg_u,)).fetchone()
                if not acc_row:
                    cur = db.execute(
                        "INSERT INTO accounts (app_username, password_hash, pg_username, sub_url, access_code, created_at) VALUES (NULL, '', ?, ?, ?, ?)",
                        (real_pg_u, sub_full, generate_access_code(), now_ts),
                    )
                    db.commit()
                    acc_row = db.execute("SELECT * FROM accounts WHERE id = ?", (int(cur.lastrowid),)).fetchone()

    if not acc_row:
        raise HTTPException(status_code=404, detail="اکانت مورد نظر یافت نشد")
    if acc_row["is_blocked"] or (int(acc_row["is_banned"] or 0) if "is_banned" in acc_row.keys() else 0):
        raise HTTPException(status_code=403, detail="این حساب کاربری توسط مدیریت مسدود شده است")

    root_acc = acc_row
    if acc_row["parent_account_id"]:
        with get_db() as db:
            parent_row = db.execute("SELECT * FROM accounts WHERE id = ?", (acc_row["parent_account_id"],)).fetchone()
        if not parent_row or parent_row["is_blocked"]:
            raise HTTPException(status_code=403, detail="اشتراک اصلی این حساب مسدود یا غیرفعال است")
        root_acc = parent_row

    pg_uname = (root_acc["pg_username"] or "").strip()
    pg_info = None
    try:
        pg_info = await pg.get_user(pg_uname)
    except Exception:
        pg_info = None

    if not pg_info:
        try:
            pg_info = json.loads(root_acc["cached_pg_json"] or "{}")
        except Exception:
            pg_info = {}

    ext_used = max(0, int(root_acc["ext_used_bytes"] or 0)) if "ext_used_bytes" in root_acc.keys() else 0
    used_bytes = safe_int((pg_info or {}).get("used_traffic")) + ext_used
    limit_bytes = safe_int((pg_info or {}).get("data_limit"))
    exp_unix = parse_pg_expire_unix((pg_info or {}).get("expire"))
    raw_st = str((pg_info or {}).get("status") or "active").strip().lower()

    if raw_st == "disabled":
        eff_status = "disabled"
        status_fa = "غیرفعال"
    elif raw_st == "expired" or (exp_unix > 0 and exp_unix <= now_ts):
        eff_status = "expired"
        status_fa = "منقضی‌شده (اتمام زمان)"
    elif raw_st == "limited" or (limit_bytes > 0 and used_bytes >= limit_bytes):
        eff_status = "limited"
        status_fa = "اتمام حجم بسته"
    else:
        eff_status = "active"
        status_fa = "فعال (قابل تمدید و افزایش حجم)"

    used_gb = round(used_bytes / (1024 ** 3), 2)
    limit_gb = round(limit_bytes / (1024 ** 3), 2) if limit_bytes > 0 else 0.0
    rem_gb = round(max(0, limit_bytes - used_bytes) / (1024 ** 3), 2) if limit_bytes > 0 else -1.0
    rem_days = max(0, int((exp_unix - now_ts + 86399) // 86400)) if exp_unix > 0 else -1

    login_u = (acc_row["app_username"] or root_acc["app_username"] or "").strip()
    has_creds = bool(login_u and ((acc_row["password_hash"] or "").strip() or (root_acc["password_hash"] or "").strip()))
    disp_name = login_u or pg_uname

    return {
        "ok": True,
        "account_id": int(root_acc["id"]),
        "renew_target_token": make_renew_target_token(int(root_acc["id"])),
        "display_username": disp_name,
        "login_username": login_u,
        "has_app_credentials": has_creds,
        "status": eff_status,
        "status_fa": status_fa,
        "used_gb": used_gb,
        "limit_gb": limit_gb,
        "remaining_gb": rem_gb,
        "remaining_days": rem_days,
    }


@app.post("/api/v1/shop/lookup-account")
async def client_shop_lookup_account(req: ShopLookupAccountReq, x_device_id: Optional[str] = Header(default=None)):
    did = (req.device_id or x_device_id or "").strip()
    if did:
        with get_db() as db_ban:
            br = _is_device_banned(db_ban, device_id=did)
            if br:
                raise HTTPException(status_code=403, detail=f"🚫 دسترسی این دستگاه به‌صورت کامل مسدود شده است: {br}")
    info = await _resolve_account_for_shop_renewal(req.identifier)
    info.pop("account_id", None)
    return info


def _month_key_tehran(ts: int = 0) -> str:
    tz = receipt_guard.TEHRAN_TZ
    dt = datetime.fromtimestamp(ts or int(time.time()), tz=tz)
    return dt.strftime("%Y-%m")


def _get_order_dict_for_tg(order_id: int) -> Optional[dict]:
    with get_db() as db:
        row = db.execute(
            """SELECT o.*, a.app_username AS linked_username
               FROM shop_orders o
               LEFT JOIN accounts a ON a.id = COALESCE(o.account_id, o.created_account_id)
               WHERE o.id = ?""",
            (int(order_id),),
        ).fetchone()
    return dict(row) if row else None


def _get_pending_orders_for_tg() -> list[dict]:
    with get_db() as db:
        rows = db.execute(
            """SELECT o.*, a.app_username AS linked_username
               FROM shop_orders o
               LEFT JOIN accounts a ON a.id = COALESCE(o.account_id, o.created_account_id)
               WHERE o.status = 'pending' AND (o.review_requested_at > 0 OR o.receipt_file != '' OR o.receipt_note != '' OR o.receipt_submitted_at > 0)
               ORDER BY o.id DESC LIMIT 15"""
        ).fetchall()
    return [dict(r) for r in rows]


def _get_shop_stats_for_tg() -> dict:
    now_ts = int(time.time())
    today_start = now_ts - 86400
    with get_db() as db:
        pending = int(db.execute("SELECT COUNT(*) AS c FROM shop_orders WHERE status = 'pending' AND (review_requested_at > 0 OR receipt_submitted_at > 0 OR receipt_file != '' OR receipt_note != '')").fetchone()["c"])
        temp_active = int(db.execute("SELECT COUNT(*) AS c FROM temp_service_grants WHERE status = 'active' AND expires_at > ?", (now_ts,)).fetchone()["c"])
        paid_today = int(db.execute("SELECT COUNT(*) AS c FROM shop_orders WHERE status = 'paid' AND paid_at >= ?", (today_start,)).fetchone()["c"])
        rejected = int(db.execute("SELECT COUNT(*) AS c FROM shop_orders WHERE status = 'rejected'").fetchone()["c"])
        banned_acc = int(db.execute("SELECT COUNT(*) AS c FROM accounts WHERE is_banned = 1").fetchone()["c"])
        banned_dev = int(db.execute("SELECT COUNT(*) AS c FROM banned_devices").fetchone()["c"])
    return {
        "pending": pending,
        "temp_active": temp_active,
        "paid_today": paid_today,
        "rejected": rejected,
        "banned_accounts": banned_acc,
        "banned_devices": banned_dev,
    }


def _save_tg_msg_id(order_id: int, msg_id: int, msg_map: Optional[dict] = None) -> None:
    with get_db() as db:
        if msg_map is not None:
            db.execute(
                "UPDATE shop_orders SET tg_admin_message_id = ?, tg_admin_messages_json = ? WHERE id = ?",
                (int(msg_id), json.dumps(msg_map, ensure_ascii=False), int(order_id)),
            )
        else:
            db.execute("UPDATE shop_orders SET tg_admin_message_id = ? WHERE id = ?", (int(msg_id), int(order_id)))
        db.commit()


async def _push_user_notif(account_id: Optional[int], title: str, body: str) -> None:
    if not account_id:
        return
    now_ts = int(time.time())
    with get_db() as db:
        push_cfg = _get_push_cfg(db)
        db.execute(
            "INSERT INTO push_notifications (title, body, kind, target_account_id, target_platform, sent_fcm_count, created_at) VALUES (?, ?, 'alert', ?, 'all', 0, ?)",
            (title, body, int(account_id), now_ts),
        )
        toks = [r["fcm_token"] for r in db.execute("SELECT fcm_token FROM devices WHERE account_id = ? AND fcm_token != ''", (int(account_id),)).fetchall()]
        db.commit()
    if push_cfg.get("firebase_sa_json") and toks:
        try:
            await _send_fcm_v1_to_tokens(push_cfg["firebase_sa_json"], toks, title, body, kind="alert")
        except Exception:
            pass


async def _revoke_temp_service_for_order(order_dict: dict, new_status: str = "revoked") -> None:
    """Immediately disables/rolls back any temporary 500MB service granted for an order."""
    oid = int(order_dict["id"])
    temp_pg = str(order_dict.get("temp_pg_username") or "").strip()
    prev_limit = int(order_dict.get("temp_prev_limit_bytes") or 0)
    prev_exp = int(order_dict.get("temp_prev_expire_ts") or 0)
    otype = str(order_dict.get("order_type") or "renew")

    if temp_pg:
        if temp_pg.startswith("sy_tmp_"):
            await pg.set_user_fields(temp_pg, {"status": "disabled"})
            await pg.delete_user(temp_pg)
        elif otype == "renew":
            # Restore original limit & expire and disable if previously exhausted/expired
            now_ts = int(time.time())
            restore_payload: dict = {"data_limit": max(0, prev_limit)}
            if prev_exp > 0:
                restore_payload["expire"] = datetime.fromtimestamp(prev_exp, tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
                if prev_exp <= now_ts:
                    restore_payload["status"] = "expired"
            else:
                restore_payload["status"] = "disabled"
            await pg.set_user_fields(temp_pg, restore_payload)
            _pg_status_cache.pop(temp_pg, None)

    with get_db() as db:
        db.execute("UPDATE shop_orders SET temp_status = ? WHERE id = ?", (new_status, oid))
        db.execute("UPDATE temp_service_grants SET status = ? WHERE order_id = ? AND status = 'active'", (new_status, oid))
        db.commit()


async def reject_shop_order_full(order_id: int, reason: str = "رد توسط ادمین") -> dict:
    with get_db() as db:
        row = db.execute("SELECT * FROM shop_orders WHERE id = ?", (int(order_id),)).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="سفارش پیدا نشد")
        if row["status"] == "paid":
            raise HTTPException(status_code=400, detail="این سفارش قبلاً تایید شده است")
        od = dict(row)

    await _revoke_temp_service_for_order(od, new_status="revoked")

    with get_db() as db:
        db.execute(
            "UPDATE shop_orders SET status = 'rejected', verified_by = 'admin', reject_reason = ? WHERE id = ? AND status != 'paid'",
            (reason[:200], int(order_id)),
        )
        # Permanently block temp service capability on account & device when receipt is rejected!
        acc_id = od.get("account_id") or od.get("created_account_id")
        if acc_id:
            db.execute(
                "UPDATE accounts SET temp_service_blocked = 1, temp_blocked_reason = ? WHERE id = ?",
                (reason[:160], int(acc_id)),
            )
        dev_id = (od.get("device_id") or "").strip()
        if dev_id:
            db.execute(
                """INSERT INTO temp_service_grants (account_id, device_id, order_id, order_type, month_key, status, pg_username, created_at, expires_at)
                   VALUES (?, ?, ?, ?, ?, 'revoked', '', ?, ?)""",
                (acc_id, dev_id, int(order_id), str(od.get("order_type") or "renew"), _month_key_tehran(), int(time.time()), 0),
            )
        db.commit()

    if od.get("account_id"):
        await _push_user_notif(
            int(od["account_id"]),
            "❌ رسید پرداخت شما رد شد",
            f"سفارش {od['order_code']} تایید نشد ({reason}). در صورت وجود سرویس موقت، قطع گردید.",
        )
    return {"ok": True, "order_code": od["order_code"]}


async def fake_ban_shop_order_full(order_id: int, reason: str = "ارسال رسید جعلی") -> dict:
    now_ts = int(time.time())
    with get_db() as db:
        row = db.execute("SELECT * FROM shop_orders WHERE id = ?", (int(order_id),)).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="سفارش پیدا نشد")
        od = dict(row)

    await _revoke_temp_service_for_order(od, new_status="denied_blocked")

    pg_users_to_disable: list[str] = []
    target_acc_id = od.get("account_id") or od.get("created_account_id")
    order_dev_id = (od.get("device_id") or "").strip()

    with get_db() as db:
        db.execute(
            """UPDATE shop_orders
               SET status = 'rejected', is_fake_receipt = 1, temp_status = 'denied_blocked',
                   verified_by = 'admin_fake_ban', reject_reason = ?
               WHERE id = ?""",
            (reason[:200], int(order_id)),
        )
        if order_dev_id:
            db.execute(
                """INSERT INTO banned_devices (device_id, device_code, account_id, order_code, reason, banned_at)
                   VALUES (?, '', ?, ?, ?, ?)
                   ON CONFLICT(device_id) DO UPDATE SET reason=excluded.reason, banned_at=excluded.banned_at""",
                (order_dev_id, target_acc_id, str(od["order_code"]), reason[:180], now_ts),
            )
        if target_acc_id:
            acc = db.execute("SELECT * FROM accounts WHERE id = ?", (int(target_acc_id),)).fetchone()
            if acc:
                db.execute(
                    """UPDATE accounts
                       SET is_blocked = 1, is_banned = 1, ban_reason = ?, banned_at = ?,
                           temp_service_blocked = 1, temp_blocked_reason = ?
                       WHERE id = ?""",
                    (reason[:180], now_ts, reason[:180], int(target_acc_id)),
                )
                if (acc["pg_username"] or "").strip():
                    pg_users_to_disable.append(str(acc["pg_username"]).strip())
                # Ban every device associated with this fraudulent account & kill all active sessions
                devs = db.execute("SELECT device_id, device_code FROM devices WHERE account_id = ?", (int(target_acc_id),)).fetchall()
                for dv in devs:
                    did = (dv["device_id"] or "").strip()
                    dcode = (dv["device_code"] or "").strip()
                    if did:
                        db.execute(
                            """INSERT INTO banned_devices (device_id, device_code, account_id, order_code, reason, banned_at)
                               VALUES (?, ?, ?, ?, ?, ?)
                               ON CONFLICT(device_id) DO UPDATE SET reason=excluded.reason, banned_at=excluded.banned_at""",
                            (did, dcode, int(target_acc_id), str(od["order_code"]), reason[:180], now_ts),
                        )
                db.execute("DELETE FROM devices WHERE account_id = ?", (int(target_acc_id),))
        db.commit()

    for pgu in pg_users_to_disable:
        _pg_status_cache.pop(pgu, None)
        await pg.set_user_fields(pgu, {"status": "disabled"})

    return {"ok": True, "order_code": od["order_code"], "banned_account_id": target_acc_id, "banned_device": order_dev_id}


async def unban_account_by_identifier(ident: str) -> dict:
    clean = (ident or "").strip()
    with get_db() as db:
        acc = db.execute(
            "SELECT * FROM accounts WHERE LOWER(app_username) = LOWER(?) OR LOWER(pg_username) = LOWER(?) OR id = ?",
            (clean, clean, int(clean) if clean.isdigit() else -1),
        ).fetchone()
        if not acc:
            raise HTTPException(status_code=404, detail="کاربر پیدا نشد")
        aid = int(acc["id"])
        pgu = (acc["pg_username"] or "").strip()
        db.execute(
            "UPDATE accounts SET is_blocked = 0, is_banned = 0, ban_reason = '', banned_at = 0, temp_service_blocked = 0, temp_blocked_reason = '' WHERE id = ?",
            (aid,),
        )
        db.execute("DELETE FROM banned_devices WHERE account_id = ?", (aid,))
        db.commit()
    if pgu:
        _pg_status_cache.pop(pgu, None)
        await pg.set_user_fields(pgu, {"status": "active"})
    return {"ok": True, "message": f"اکانت #{aid} ({acc['app_username'] or pgu}) و دستگاه‌هایش رفع مسدودیت شدند."}


async def _activate_temp_service_for_order(order_id: int) -> bool:
    """
    Evaluates all trust, OCR, duplicate, single-device, and monthly/lifetime limits,
    and activates a temporary 500MB / 24h service if eligible.
    """
    now_ts = int(time.time())
    month_key = _month_key_tehran(now_ts)
    with get_db() as db:
        row = db.execute("SELECT * FROM shop_orders WHERE id = ?", (int(order_id),)).fetchone()
        if not row or row["status"] != "pending":
            return False
        od = dict(row)
        cfg = _get_shop_cfg(db)

        if str(od.get("temp_status") or "") not in ("", "eligible"):
            return False
        if str(od.get("receipt_ocr_verdict") or "") != "verified":
            db.execute("UPDATE shop_orders SET temp_status = 'denied_ocr' WHERE id = ?", (int(order_id),))
            db.commit()
            return False

        dev_id = (od.get("device_id") or "").strip()
        acc_id = od.get("account_id")
        is_trusted = bool(od.get("is_renewal_trusted"))
        otype = str(od.get("order_type") or "renew")

        # Device ban check
        if _is_device_banned(db, device_id=dev_id):
            db.execute("UPDATE shop_orders SET temp_status = 'denied_blocked' WHERE id = ?", (int(order_id),))
            db.commit()
            return False

        # Account ban / temp_service_blocked check
        if acc_id:
            acc = db.execute("SELECT * FROM accounts WHERE id = ?", (int(acc_id),)).fetchone()
            if not acc or int(acc["is_banned"] or 0) == 1 or int(acc["is_blocked"] or 0) == 1:
                db.execute("UPDATE shop_orders SET temp_status = 'denied_blocked' WHERE id = ?", (int(order_id),))
                db.commit()
                return False
            if int(acc["temp_service_blocked"] or 0) == 1:
                db.execute("UPDATE shop_orders SET temp_status = 'denied_limit' WHERE id = ?", (int(order_id),))
                db.commit()
                return False

        # Check if device was previously blocked due to rejected receipt
        if dev_id:
            prev_rej = db.execute(
                "SELECT id FROM temp_service_grants WHERE device_id = ? AND status = 'revoked' LIMIT 1",
                (dev_id,),
            ).fetchone()
            if prev_rej:
                db.execute("UPDATE shop_orders SET temp_status = 'denied_limit' WHERE id = ?", (int(order_id),))
                db.commit()
                return False

        # Enforce temp service frequency limits:
        # - Renewal users: max 1 time per month per account AND per device
        # - New users: max 1 time EVER before first approved purchase per device
        if is_trusted and otype == "renew":
            if acc_id:
                c_acc = db.execute(
                    "SELECT COUNT(*) AS c FROM temp_service_grants WHERE account_id = ? AND month_key = ? AND status IN ('active', 'converted', 'expired', 'revoked')",
                    (int(acc_id), month_key),
                ).fetchone()["c"]
                if int(c_acc) >= 1:
                    db.execute("UPDATE shop_orders SET temp_status = 'denied_limit' WHERE id = ?", (int(order_id),))
                    db.commit()
                    return False
            if dev_id:
                c_dev = db.execute(
                    "SELECT COUNT(*) AS c FROM temp_service_grants WHERE device_id = ? AND month_key = ? AND status IN ('active', 'converted', 'expired', 'revoked')",
                    (dev_id, month_key),
                ).fetchone()["c"]
                if int(c_dev) >= 1:
                    db.execute("UPDATE shop_orders SET temp_status = 'denied_limit' WHERE id = ?", (int(order_id),))
                    db.commit()
                    return False
        else:
            if dev_id:
                c_ever = db.execute(
                    "SELECT COUNT(*) AS c FROM temp_service_grants WHERE device_id = ? AND status IN ('active', 'converted', 'expired', 'revoked')",
                    (dev_id,),
                ).fetchone()["c"]
                if int(c_ever) >= 1:
                    db.execute("UPDATE shop_orders SET temp_status = 'denied_limit' WHERE id = ?", (int(order_id),))
                    db.commit()
                    return False

        temp_mb = int(cfg.get("temp_service_mb") or 500)
        temp_hours = int(cfg.get("temp_service_hours") or 24)
        temp_gb = temp_mb / 1024.0
        exp_ts = now_ts + (temp_hours * 3600)
        group_ids = _parse_group_ids(cfg["pg_default_group_ids"])

    # Provision temp service on PasarGuard
    temp_pg_user = ""
    prev_limit = 0
    prev_exp = 0
    try:
        if otype == "renew" and acc_id:
            with get_db() as db:
                acc_row = db.execute("SELECT * FROM accounts WHERE id = ?", (int(acc_id),)).fetchone()
                root_acc = db.execute("SELECT * FROM accounts WHERE id = ?", (acc_row["parent_account_id"],)).fetchone() if acc_row and acc_row["parent_account_id"] else acc_row
                pg_uname = (root_acc["pg_username"] or "").strip() if root_acc else ""
            if not pg_uname:
                return False
            pg_u = await pg.get_user(pg_uname)
            if not pg_u:
                return False
            prev_limit = safe_int(pg_u.get("data_limit"))
            prev_exp = parse_pg_expire_unix(pg_u.get("expire"))
            cur_used = safe_int(pg_u.get("used_traffic"))
            add_bytes = int(temp_mb * 1024 * 1024)
            new_limit = (max(prev_limit, cur_used) + add_bytes) if prev_limit > 0 else (cur_used + add_bytes)
            new_exp_ts = max(now_ts + temp_hours * 3600, prev_exp)
            ok_put = await pg.set_user_fields(pg_uname, {
                "status": "active",
                "data_limit": new_limit,
                "expire": datetime.fromtimestamp(new_exp_ts, tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
            })
            if not ok_put:
                return False
            temp_pg_user = pg_uname
            _pg_status_cache.pop(pg_uname, None)
        else:
            # New account: create a strictly limited 500MB / 24h temp PasarGuard user
            tmp_name = f"sy_tmp_{str(od['order_code']).replace('-', '').lower()}"
            res_pg = await pg.create_shop_user(
                pg_username=tmp_name,
                data_gb=temp_gb,
                duration_days=1,
                group_ids=group_ids,
                note=f"TEMP 500MB #{od['order_code']}",
            )
            temp_pg_user = str(res_pg.get("username") or tmp_name)
    except Exception as exc:
        print(f"[TEMP_SVC] provision failed for {od['order_code']}: {exc}", flush=True)
        return False

    with get_db() as db:
        db.execute(
            """UPDATE shop_orders
               SET temp_status = 'active', temp_activated_at = ?, temp_expires_at = ?,
                   temp_pg_username = ?, temp_prev_limit_bytes = ?, temp_prev_expire_ts = ?
               WHERE id = ?""",
            (now_ts, exp_ts, temp_pg_user, prev_limit, prev_exp, int(order_id)),
        )
        db.execute(
            """INSERT INTO temp_service_grants
               (account_id, device_id, order_id, order_type, month_key, status, pg_username, created_at, expires_at)
               VALUES (?, ?, ?, ?, ?, 'active', ?, ?, ?)""",
            (acc_id, dev_id, int(order_id), otype, month_key, temp_pg_user, now_ts, exp_ts),
        )
        db.commit()

    if acc_id:
        await _push_user_notif(
            int(acc_id),
            f"⏳ سرویس موقت {temp_mb} مگابایتی فعال شد",
            f"تا تایید نهایی رسید سفارش {od['order_code']}، می‌توانید از سرویس موقت {temp_mb} مگابایت ({temp_hours} ساعته) استفاده کنید.",
        )

    await _tg_admin_bot.sync_order_message(
        int(order_id),
        f"⚡ <b>سرویس موقت {temp_mb} مگابایتی پس از ۵ دقیقه به‌صورت خودکار فعال شد.</b>",
    )
    return True


async def _temp_service_scheduler_loop() -> None:
    await asyncio.sleep(10)
    while True:
        try:
            now_ts = int(time.time())
            with get_db() as db:
                cfg = _get_shop_cfg(db)
                delay_sec = int(cfg.get("temp_service_delay_sec") or 300)
                due_rows = db.execute(
                    """SELECT id FROM shop_orders
                       WHERE status = 'pending'
                         AND receipt_submitted_at > 0
                         AND receipt_ocr_verdict = 'verified'
                         AND temp_status IN ('', 'eligible')
                         AND (? - receipt_submitted_at) >= ?
                       ORDER BY id ASC LIMIT 10""",
                    (now_ts, delay_sec),
                ).fetchall()
            for r in due_rows:
                try:
                    await _activate_temp_service_for_order(int(r["id"]))
                except Exception as exc:
                    print(f"[TEMP_SVC] loop item error: {exc}", flush=True)
        except Exception as exc:
            print(f"[TEMP_SVC] scheduler error: {exc}", flush=True)
        await asyncio.sleep(15)


_tg_admin_bot = SeyyedAdminTelegramBot(
    get_config_fn=lambda: (
        _get_shop_cfg_creds()[0],
        _get_shop_cfg_creds()[1],
    ),
    get_order_fn=_get_order_dict_for_tg,
    get_pending_orders_fn=_get_pending_orders_for_tg,
    get_stats_fn=_get_shop_stats_for_tg,
    approve_fn=lambda oid, by: fulfill_shop_order_with_retry(oid, verified_by=by, tx_ref="TELEGRAM_BOT", attempts=3),
    reject_fn=reject_shop_order_full,
    fake_ban_fn=fake_ban_shop_order_full,
    unban_fn=unban_account_by_identifier,
    save_msg_id_fn=_save_tg_msg_id,
    receipts_dir=DATA_DIR / "receipts",
)


def _get_shop_cfg_creds() -> tuple[str, str]:
    with get_db() as db:
        rows = {r["k"]: r["v"] for r in db.execute("SELECT k, v FROM shop_settings WHERE k IN ('tg_bot_token','tg_admin_chat_id')").fetchall()}
    return rows.get("tg_bot_token", "").strip(), rows.get("tg_admin_chat_id", "").strip()


@app.post("/api/v1/shop/orders")
async def client_create_shop_order(
    req: ShopCreateOrderReq,
    authorization: Optional[str] = Header(default=None),
    x_session_token: Optional[str] = Header(default=None),
    x_device_id: Optional[str] = Header(default=None),
):
    now_ts = int(time.time())
    method = (req.payment_method or "card").strip().lower()
    if method not in ("card", "bep20"):
        raise HTTPException(status_code=400, detail="روش پرداخت نامعتبر است")
    otype = (req.order_type or "renew").strip().lower()
    if otype not in ("renew", "new_account"):
        otype = "renew"

    tok = ""
    if authorization and authorization.startswith("Bearer "):
        tok = authorization[7:].strip()
    elif x_session_token:
        tok = x_session_token.strip()

    pre_resolved_account_id: Optional[int] = None
    if otype == "renew":
        verified_aid = verify_renew_target_token(req.renew_target_token)
        if verified_aid:
            pre_resolved_account_id = verified_aid
        elif tok:
            with get_db() as db_chk:
                dev_chk = db_chk.execute("SELECT account_id FROM devices WHERE session_token = ?", (tok,)).fetchone()
                if dev_chk:
                    pre_resolved_account_id = int(dev_chk["account_id"])
        if not pre_resolved_account_id and (req.renew_identifier or "").strip():
            resolved = await _resolve_account_for_shop_renewal(req.renew_identifier)
            pre_resolved_account_id = int(resolved["account_id"])

    with get_db() as db:
        _ensure_default_shop_plans(db)
        cfg = _get_shop_cfg(db)
        if not cfg["shop_enabled"]:
            raise HTTPException(status_code=403, detail="فروشگاه موقتاً غیرفعال است")
        if method == "card" and not cfg["card_number"]:
            raise HTTPException(status_code=400, detail="پرداخت کارت به کارت هنوز تنظیم نشده است")
        if method == "bep20" and not re.fullmatch(r"0x[a-fA-F0-9]{40}", cfg["bep20_wallet"]):
            raise HTTPException(status_code=400, detail="آدرس ولت BEP20 هنوز تنظیم نشده است")

        plan = db.execute("SELECT * FROM shop_plans WHERE id = ? AND is_enabled = 1", (int(req.plan_id),)).fetchone()
        if not plan:
            raise HTTPException(status_code=404, detail="پلن انتخابی پیدا نشد")

        account_id = None
        desired_u = ""
        desired_pw_hash = ""
        if otype == "renew":
            if pre_resolved_account_id:
                chk_acc = db.execute("SELECT id, is_blocked FROM accounts WHERE id = ?", (pre_resolved_account_id,)).fetchone()
                if not chk_acc:
                    raise HTTPException(status_code=404, detail="اکانت انتخاب‌شده برای تمدید یافت نشد")
                if chk_acc["is_blocked"]:
                    raise HTTPException(status_code=403, detail="این حساب توسط مدیریت مسدود شده است")
                account_id = int(chk_acc["id"])
            else:
                if not tok:
                    raise HTTPException(status_code=400, detail="لطفاً ابتدا نام کاربری یا لینک اشتراک خود را برای تمدید شناسایی کنید")
                dev = db.execute("SELECT account_id FROM devices WHERE session_token = ?", (tok,)).fetchone()
                if not dev:
                    if (req.renew_identifier or "").strip():
                        pass
                    raise HTTPException(status_code=401, detail="نشست کاربری منقضی شده؛ نام کاربری یا لینک اشتراک خود را وارد و شناسایی کنید")
                account_id = int(dev["account_id"])
        else:
            desired_u = (req.desired_username or "").strip()
            desired_pw = (req.desired_password or "").strip()
            if len(desired_u) < 3 or len(desired_u) > 32 or not re.fullmatch(r"[a-zA-Z0-9_.-]+", desired_u):
                raise HTTPException(status_code=400, detail="نام کاربری باید ۳ تا ۳۲ کاراکتر انگلیسی/عدد باشد")
            if len(desired_pw) < 4:
                raise HTTPException(status_code=400, detail="رمز عبور باید حداقل ۴ کاراکتر باشد")
            ex_acc = db.execute("SELECT id FROM accounts WHERE lower(app_username) = lower(?)", (desired_u,)).fetchone()
            if ex_acc:
                raise HTTPException(status_code=409, detail="این نام کاربری قبلاً ثبت شده؛ نام دیگری انتخاب کنید")
            desired_pw_hash = hash_password(desired_pw)

        ok_c, code_norm, disc_toman, err_c = _evaluate_coupon(db, req.coupon_code, int(plan["price_toman"]))
        if not ok_c:
            raise HTTPException(status_code=400, detail=err_c)

        orig_toman = int(plan["price_toman"])
        after_disc_toman = max(1000, orig_toman - disc_toman)
        after_disc_usdt = _compute_auto_usdt(after_disc_toman, cfg["usdt_rate_toman"])

        # Expire old pending orders first
        db.execute("UPDATE shop_orders SET status = 'expired' WHERE status = 'pending' AND expires_at < ?", (now_ts,))

        exact_toman = _allocate_unique_toman(db, after_disc_toman, now_ts) if method == "card" else after_disc_toman
        exact_usdt = _allocate_unique_usdt(db, after_disc_usdt, now_ts) if method == "bep20" else after_disc_usdt
        exp_ts = now_ts + (cfg["order_expire_minutes"] * 60)
        order_code = f"SY-{secrets.token_hex(3).upper()}"
        client_dev_id = (req.device_id or x_device_id or "").strip()[:100]
        client_plat = (req.client_platform or "").strip()[:32]

        verified_uid = shop_identity.owner(db,client_dev_id,req.telegram_proof) if shop_identity.enabled() else None
        if method=="card" and shop_identity.enabled() and not verified_uid:
            raise HTTPException(403,"ابتدا حساب تلگرام را تأیید کنید")
        # Block banned devices & banned accounts from creating orders
        dev_ban = _is_device_banned(db, device_id=client_dev_id)
        if dev_ban:
            raise HTTPException(status_code=403, detail=f"🚫 دسترسی این دستگاه به‌صورت کامل مسدود شده است: {dev_ban}")
        is_renewal_trusted = 0
        if otype == "renew" and account_id:
            acc_chk_ban = db.execute("SELECT is_banned, ban_reason FROM accounts WHERE id = ?", (account_id,)).fetchone()
            if acc_chk_ban and int(acc_chk_ban["is_banned"] or 0) == 1:
                raise HTTPException(status_code=403, detail=f"🚫 دسترسی شما به‌صورت کامل مسدود شده است ({acc_chk_ban['ban_reason'] or 'ارسال رسید جعلی'}).")
            prior_paid = db.execute(
                "SELECT COUNT(*) AS c FROM shop_orders WHERE (account_id = ? OR created_account_id = ?) AND status = 'paid'",
                (account_id, account_id),
            ).fetchone()["c"]
            is_renewal_trusted = 1 if int(prior_paid) >= 1 else 0

        cur = db.execute(
            """INSERT INTO shop_orders
               (order_code, order_type, account_id, desired_username, desired_password_hash,
                plan_id, plan_name_fa, data_gb, duration_days, max_devices, payment_method,
                coupon_code, original_toman, discount_toman, exact_toman, exact_usdt,
                device_id, client_platform, is_renewal_trusted,
                status, expires_at, created_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'pending', ?, ?)""",
            (
                order_code, otype, account_id, desired_u, desired_pw_hash,
                int(plan["id"]), plan["name_fa"], float(plan["data_gb"]), int(plan["duration_days"]),
                int(plan["max_devices"] or cfg["default_max_devices"]), method,
                code_norm, orig_toman, disc_toman, exact_toman, exact_usdt,
                client_dev_id, client_plat, is_renewal_trusted,
                exp_ts, now_ts,
            ),
        )
        order_id_new = int(cur.lastrowid)
        shop_identity.bind_order(db,order_id_new,verified_uid)
        db.commit()

    return {
        "ok": True,
        "order": {
            "id": order_id_new,
            "order_code": order_code,
            "order_type": otype,
            "plan_name_fa": plan["name_fa"],
            "payment_method": method,
            "original_toman": orig_toman,
            "discount_toman": disc_toman,
            "exact_toman": exact_toman,
            "exact_usdt": exact_usdt,
            "card_number": cfg["card_number"] if method == "card" else "",
            "card_holder": cfg["card_holder"] if method == "card" else "",
            "bank_name": cfg["bank_name"] if method == "card" else "",
            "bep20_wallet": cfg["bep20_wallet"] if method == "bep20" else "",
            "status": "pending",
            "expires_at": exp_ts,
            "expires_in_sec": max(0, exp_ts - now_ts),
        },
    }


@app.get("/api/v1/shop/orders/{order_code}")
def client_get_shop_order(order_code: str, device_id: str = "", x_device_id: Optional[str] = Header(default=None)):
    now_ts = int(time.time())
    caller_dev_id = (device_id or x_device_id or "").strip()
    renewed_login_u = ""
    renewed_disp_u = ""
    renewed_has_creds = False
    with get_db() as db:
        row = db.execute("SELECT * FROM shop_orders WHERE upper(order_code) = upper(?)", (order_code.strip(),)).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="سفارش پیدا نشد")
        st = row["status"]
        if st == "pending" and int(row["expires_at"] or 0) < now_ts:
            db.execute("UPDATE shop_orders SET status = 'expired' WHERE id = ?", (row["id"],))
            db.commit()
            st = "expired"
        cfg = _get_shop_cfg(db)
        if row["order_type"] == "renew" and row["account_id"]:
            ar = db.execute("SELECT app_username, password_hash, pg_username FROM accounts WHERE id = ?", (int(row["account_id"]),)).fetchone()
            if ar:
                renewed_login_u = (ar["app_username"] or "").strip()
                renewed_disp_u = renewed_login_u or (ar["pg_username"] or "").strip()
                renewed_has_creds = bool(renewed_login_u and (ar["password_hash"] or "").strip())
    rcpt_sub_at = int(row["receipt_submitted_at"] or 0) if "receipt_submitted_at" in row.keys() else 0
    delay_sec = int(cfg.get("temp_service_delay_sec") or 300)
    temp_in_sec = max(0, (rcpt_sub_at + delay_sec) - now_ts) if rcpt_sub_at > 0 else 0
    order_dev_id = (row["device_id"] or "").strip() if "device_id" in row.keys() else ""
    device_mismatch = bool(
        row["order_type"] == "renew"
        and order_dev_id
        and caller_dev_id
        and order_dev_id != caller_dev_id
    )
    device_mismatch_msg = "شما با یک دیوایس دیگر اقدام به تمدید کرده‌اید؛ سرویس موقت فقط روی همان دستگاه فعال می‌شود." if device_mismatch else ""
    return {
        "ok": True,
        "order_code": row["order_code"],
        "order_type": row["order_type"],
        "plan_name_fa": row["plan_name_fa"],
        "payment_method": row["payment_method"],
        "exact_toman": int(row["exact_toman"]),
        "exact_usdt": float(row["exact_usdt"]),
        "status": st,
        "verified_by": row["verified_by"],
        "created_username": row["desired_username"] if st == "paid" and row["order_type"] == "new_account" else "",
        "renewed_username": renewed_login_u,
        "renewed_display_name": renewed_disp_u,
        "has_app_credentials": renewed_has_creds,
        "expires_at": int(row["expires_at"]),
        "expires_in_sec": max(0, int(row["expires_at"]) - now_ts),
        "manual_unlock_in_sec": max(0, (int(row["created_at"]) + 45) - now_ts),
        "has_receipt": bool((row["receipt_file"] or "").strip()) if "receipt_file" in row.keys() else False,
        "receipt_note": row["receipt_note"] or "",
        "receipt_submitted_at": rcpt_sub_at,
        "receipt_ocr_verdict": (row["receipt_ocr_verdict"] or "") if "receipt_ocr_verdict" in row.keys() else "",
        "receipt_ocr_summary": (row["receipt_ocr_summary"] or "") if "receipt_ocr_summary" in row.keys() else "",
        "is_renewal_trusted": bool(row["is_renewal_trusted"]) if "is_renewal_trusted" in row.keys() else False,
        "is_fake_receipt": bool(row["is_fake_receipt"]) if "is_fake_receipt" in row.keys() else False,
        "temp_status": (row["temp_status"] or "") if "temp_status" in row.keys() else "",
        "temp_service_in_sec": temp_in_sec,
        "temp_service_mb": int(cfg.get("temp_service_mb") or 500),
        "temp_service_hours": int(cfg.get("temp_service_hours") or 24),
        "device_mismatch": device_mismatch,
        "device_mismatch_msg": device_mismatch_msg,
        "card_number": cfg["card_number"] if row["payment_method"] == "card" and not shop_identity.enabled() else "",
        "card_holder": cfg["card_holder"] if row["payment_method"] == "card" and not shop_identity.enabled() else "",
        "bank_name": cfg["bank_name"] if row["payment_method"] == "card" and not shop_identity.enabled() else "",
        "bep20_wallet": cfg["bep20_wallet"] if row["payment_method"] == "bep20" else "",
    }


def _request_payment_review(order: dict, device: str):
    # A claim is neither a receipt nor proof of payment.
    now = int(time.time())
    with get_db() as db:
        if _is_device_banned(db, device_id=device):
            raise HTTPException(status_code=403, detail="دستگاه مسدود است")
        claimed = db.execute(
            """UPDATE shop_orders SET review_requested_at = ?
               WHERE id = ? AND status = 'pending' AND review_requested_at = 0
                 AND (expires_at = 0 OR expires_at >= ?)
                 AND receipt_submitted_at = 0 AND tg_admin_message_id = 0
                 AND receipt_file = '' AND receipt_note = ''
                 AND (device_id = '' OR device_id = ?)""",
            (now, order["id"], now, device),
        ).rowcount
    if claimed:
        asyncio.create_task(notify_admins_fcm(
            title=f"در انتظار بررسی واریز ({order['order_code']})",
            body=f"کاربر برای «{order['plan_name_fa']}» اعلام واریز کرده است. پرداخت هنوز تأیید نشده است.",
            event_type="new_order",
            order_id=order["id"],
            order_code=order["order_code"],
        ))


@app.post("/api/v1/shop/orders/{order_code}/verify-tx")
async def client_verify_shop_order_tx(order_code: str, req: ShopVerifyTxReq, x_device_id: Optional[str] = Header(default=None)):
    with get_db() as db:
        row = db.execute("SELECT * FROM shop_orders WHERE upper(order_code) = upper(?)", (order_code.strip(),)).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="سفارش پیدا نشد")
        if row["status"] == "paid":
            return {"ok": True, "status": "paid", "message": "این سفارش قبلاً تایید و فعال شده است ✅"}
        cfg = _get_shop_cfg(db)
        row_d = dict(row)

    device = (req.device_id or x_device_id or "").strip()[:100]
    if row_d["status"] == "rejected":
        return {"ok": False, "status": "rejected", "message": row_d.get("reject_reason") or "سفارش رد شده است"}
    if row_d.get("device_id") and row_d["device_id"] != device:
        return {"ok": False, "status": row_d["status"], "device_mismatch": True,
                "message": "بررسی پرداخت را با دستگاه ثبت‌کننده سفارش انجام دهید."}
    if row_d["payment_method"] == "bep20":
        if not (req.tx_hash or "").strip():
            # Trigger immediate on-chain poll
            await poll_bep20_pending_orders()
            with get_db() as db:
                fresh = db.execute("SELECT status FROM shop_orders WHERE id = ?", (row_d["id"],)).fetchone()
            if fresh and fresh["status"] == "paid":
                return {"ok": True, "status": "paid", "message": "پرداخت BEP20 تایید و اشتراک شما فعال شد ✅"}
            _request_payment_review(row_d, device)
            return {"ok": False, "status": "pending", "message": "هنوز واریز روی شبکه BSC دیده نشد؛ چند لحظه بعد دوباره بررسی می‌شود."}
        ok_v, msg = await verify_single_bep20_tx(row_d, cfg["bep20_wallet"], req.tx_hash)
        if not ok_v:
            _request_payment_review(row_d, device)
        return {"ok": ok_v, "status": "paid" if ok_v else "pending", "message": msg}
    else:
        now_ts = int(time.time())
        exact_toman = int(row_d.get("exact_toman") or 0)
        # First check if an unmatched bank deposit SMS with this exact amount arrived recently!
        matched_sms_id = 0
        matched_sms_sender = ""
        if exact_toman > 0:
            with get_db() as db:
                sms_hit = db.execute(
                    """SELECT id, sender FROM shop_sms_logs
                       WHERE status = 'unmatched' AND is_deposit = 1 AND parsed_toman = ? AND received_at >= ?
                       ORDER BY id DESC LIMIT 1""",
                    (exact_toman, max(0, int(row_d.get("created_at") or now_ts) - 180)),
                ).fetchone()
                if sms_hit:
                    matched_sms_id = int(sms_hit["id"])
                    matched_sms_sender = str(sms_hit["sender"] or "")[:30]
                    db.execute(
                        "UPDATE shop_sms_logs SET status = 'matched', matched_order_code = ? WHERE id = ?",
                        (row_d["order_code"], matched_sms_id),
                    )
                    db.commit()
        if matched_sms_id > 0:
            await fulfill_shop_order_with_retry(
                int(row_d["id"]),
                verified_by="auto_sms",
                tx_ref=f"SMS:{matched_sms_sender}#{matched_sms_id}",
                attempts=3,
            )
            return {"ok": True, "status": "paid", "message": "واریز بانکی شما تایید و اشتراک به‌صورت خودکار فعال شد ✅"}

        note = (req.receipt_note or req.tx_hash or "").strip()[:240]
        img_b64 = (req.receipt_image_b64 or "").strip()
        caller_dev_id = (req.device_id or x_device_id or row_d.get("device_id") or "").strip()[:100]
        caller_plat = (req.client_platform or row_d.get("client_platform") or "").strip()[:32]

        # Enforce device ban check on receipt submission
        with get_db() as db_ban:
            db_ban_reason = _is_device_banned(db_ban, device_id=caller_dev_id)
            if db_ban_reason:
                raise HTTPException(status_code=403, detail=f"🚫 دسترسی این دستگاه مسدود شده است: {db_ban_reason}")

        # Single-send guard: if a receipt was already submitted for this order, do NOT send duplicate Telegram/FCM alerts
        if int(row_d.get("receipt_submitted_at") or 0) > 0 or int(row_d.get("tg_admin_message_id") or 0) > 0:
            return {
                "ok": True,
                "status": row_d["status"],
                "has_receipt": bool((row_d.get("receipt_file") or "").strip()),
                "already_submitted": True,
                "message": "رسید این سفارش قبلاً ثبت و برای ادمین ارسال شده است ⏳ لطفاً منتظر تایید بمانید.",
            }

        if not note and not img_b64:
            _request_payment_review(row_d, device)
            return {
                "ok": False,
                "status": row_d["status"],
                "message": "هنوز پیامک واریز از بانک دریافت نشده است؛ در صورت کسر وجه، عکس رسید یا شماره پیگیری را ارسال کنید.",
            }
        saved_rel = ""
        raw_img: Optional[bytes] = None
        if img_b64:
            if "," in img_b64[:60]:
                img_b64 = img_b64.split(",", 1)[1]
            try:
                raw_img = base64.b64decode(img_b64)
                if len(raw_img) > 4 * 1024 * 1024:
                    raise HTTPException(status_code=400, detail="حجم تصویر رسید نباید بیشتر از ۴ مگابایت باشد")
                rcpt_dir = DATA_DIR / "receipts"
                rcpt_dir.mkdir(parents=True, exist_ok=True)
                ext = "png" if raw_img[:4] == b"\x89PNG" else "jpg"
                fname = f"{row_d['order_code']}.{ext}"
                (rcpt_dir / fname).write_bytes(raw_img)
                saved_rel = fname
            except HTTPException:
                raise
            except Exception:
                raise HTTPException(status_code=400, detail="تصویر رسید معتبر نیست")

        # Smart Anti-Fake + OCR/AI Vision Analysis
        analysis = await receipt_guard.analyze_receipt(
            raw_img=raw_img,
            receipt_note=note,
            expected_toman=exact_toman,
            expected_card=str(cfg.get("card_number") or ""),
            vision_api_key=str(cfg.get("vision_api_key") or ""),
            vision_provider=str(cfg.get("vision_provider") or "auto"),
        )

        # Duplicate Check: exact SHA-256, perceptual dHash, or tracking code already used in another order
        dup_order_code = ""
        with get_db() as db:
            if analysis.sha256:
                dup_r = db.execute(
                    "SELECT order_code FROM shop_orders WHERE id != ? AND receipt_sha256 = ? AND receipt_sha256 != '' LIMIT 1",
                    (int(row_d["id"]), analysis.sha256),
                ).fetchone()
                if dup_r:
                    dup_order_code = str(dup_r["order_code"])
            if not dup_order_code and analysis.tracking_code and len(analysis.tracking_code) >= 6:
                dup_t = db.execute(
                    "SELECT order_code FROM shop_orders WHERE id != ? AND receipt_tracking_code = ? AND receipt_tracking_code != '' LIMIT 1",
                    (int(row_d["id"]), analysis.tracking_code),
                ).fetchone()
                if dup_t:
                    dup_order_code = str(dup_t["order_code"])
            if not dup_order_code and analysis.dhash:
                prev_hashes = db.execute(
                    "SELECT order_code, receipt_dhash FROM shop_orders WHERE id != ? AND receipt_dhash != '' ORDER BY id DESC LIMIT 300",
                    (int(row_d["id"]),),
                ).fetchall()
                for ph in prev_hashes:
                    if receipt_guard.dhash_distance(analysis.dhash, str(ph["receipt_dhash"])) <= 5:
                        dup_order_code = str(ph["order_code"])
                        break

        if dup_order_code:
            dup_msg = f"⛔ این رسید یا کد پیگیری قبلاً برای سفارش {dup_order_code} ثبت شده است و تکراری می‌باشد."
            with get_db() as db:
                updated = db.execute(
                    """UPDATE shop_orders
                       SET status = 'rejected', receipt_file = COALESCE(NULLIF(?, ''), receipt_file),
                           receipt_note = ?, receipt_submitted_at = ?,
                           receipt_sha256 = ?, receipt_dhash = ?, receipt_tracking_code = ?,
                           receipt_ocr_verdict = 'duplicate', receipt_ocr_summary = ?,
                           temp_status = 'denied_duplicate', reject_reason = ?
                       WHERE id = ? AND status IN ('pending', 'expired') AND receipt_submitted_at = 0""",
                    (
                        saved_rel, note, now_ts,
                        analysis.sha256, analysis.dhash, analysis.tracking_code,
                        dup_msg, dup_msg, int(row_d["id"]),
                    ),
                )
                if updated.rowcount != 1:
                    raise HTTPException(status_code=409, detail="وضعیت سفارش تغییر کرده است. دوباره بررسی کنید.")
                db.commit()
            asyncio.create_task(_tg_admin_bot.notify_order_receipt(int(row_d["id"])))
            return {
                "ok": False,
                "status": "rejected",
                "duplicate": True,
                "receipt_ocr_verdict": "duplicate",
                "message": dup_msg,
            }

        temp_initial = "eligible" if analysis.verdict == "verified" else "denied_ocr"
        new_exp = max(int(row_d.get("expires_at") or 0), now_ts + 3600)
        with get_db() as db:
            updated = db.execute(
                """UPDATE shop_orders
                   SET status = 'pending', expires_at = ?, receipt_note = ?,
                       receipt_file = COALESCE(NULLIF(?, ''), receipt_file),
                       device_id = COALESCE(NULLIF(?, ''), device_id),
                       client_platform = COALESCE(NULLIF(?, ''), client_platform),
                       receipt_submitted_at = ?, receipt_sha256 = ?, receipt_dhash = ?,
                       receipt_tracking_code = ?, receipt_ocr_verdict = ?,
                       receipt_ocr_summary = ?, receipt_ocr_json = ?,
                       temp_status = ?
                   WHERE id = ? AND status IN ('pending', 'expired') AND receipt_submitted_at = 0""",
                (
                    new_exp, note, saved_rel,
                    caller_dev_id, caller_plat,
                    now_ts, analysis.sha256, analysis.dhash,
                    analysis.tracking_code, analysis.verdict,
                    analysis.summary_fa, analysis.to_json(),
                    temp_initial, int(row_d["id"]),
                ),
            )
            u_lbl = row_d.get("desired_username") or ""
            if not u_lbl and row_d.get("account_id"):
                ar_r = db.execute("SELECT app_username, pg_username FROM accounts WHERE id = ?", (int(row_d["account_id"]),)).fetchone()
                if ar_r:
                    u_lbl = ar_r["app_username"] or ar_r["pg_username"] or ""
            if updated.rowcount != 1:
                raise HTTPException(status_code=409, detail="وضعیت سفارش تغییر کرده است. دوباره بررسی کنید.")
            db.commit()

        rial_str = f"{int(row_d.get('exact_toman') or 0) * 10:,} ریال"
        asyncio.create_task(notify_admins_fcm(
            title=f"📤 رسید جدید منتظر تایید ({row_d['order_code']})",
            body=f"کاربر «{u_lbl or 'مشتری'}» برای «{row_d['plan_name_fa']}» ({rial_str}) رسید واریزی ارسال کرد.",
            event_type="manual_receipt",
            order_id=int(row_d["id"]),
            order_code=str(row_d["order_code"]),
            extra_data={"has_receipt": "1" if saved_rel else "0", "ocr_verdict": analysis.verdict},
        ))
        asyncio.create_task(_tg_admin_bot.notify_order_receipt(int(row_d["id"])))

        if analysis.verdict == "verified":
            user_msg = "رسید دریافت شد ✅ اگر ظرف ۵ دقیقه توسط ادمین تایید نشود، سرویس موقت ۵۰۰ مگابایتی (۱ روزه) خودکار فعال می‌شود."
        else:
            user_msg = "رسید ثبت شد و برای بررسی دستی به ادمین (تلگرام و پنل) ارسال گردید. پس از بررسی نهایی اشتراک فعال می‌شود."

        return {
            "ok": True,
            "status": "pending",
            "has_receipt": bool(saved_rel),
            "receipt_ocr_verdict": analysis.verdict,
            "receipt_ocr_summary": analysis.summary_fa,
            "temp_status": temp_initial,
            "temp_service_in_sec": int(cfg.get("temp_service_delay_sec") or 300) if temp_initial == "eligible" else 0,
            "message": user_msg,
        }


@app.get("/api/admin/shop/orders/{order_id}/receipt")
def admin_get_order_receipt(order_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        row = db.execute("SELECT receipt_file FROM shop_orders WHERE id = ?", (int(order_id),)).fetchone()
    if not row or not (row["receipt_file"] or "").strip():
        raise HTTPException(status_code=404, detail="رسیدی برای این سفارش آپلود نشده است")
    fpath = (DATA_DIR / "receipts" / Path(row["receipt_file"]).name)
    if not fpath.exists():
        raise HTTPException(status_code=404, detail="فایل رسید یافت نشد")
    media = "image/png" if fpath.suffix.lower() == ".png" else "image/jpeg"
    return FileResponse(str(fpath), media_type=media)


@app.get("/api/v1/shop/my-orders")
def client_my_shop_orders(
    authorization: Optional[str] = Header(default=None),
    x_session_token: Optional[str] = Header(default=None),
):
    tok = (authorization[7:].strip() if (authorization and authorization.startswith("Bearer ")) else (x_session_token or "").strip())
    if not tok:
        raise HTTPException(status_code=401, detail="Unauthorized")
    with get_db() as db:
        dev = db.execute("SELECT account_id FROM devices WHERE session_token = ?", (tok,)).fetchone()
        if not dev:
            raise HTTPException(status_code=401, detail="Invalid session")
        rows = db.execute(
            """SELECT order_code, order_type, plan_name_fa, payment_method, exact_toman, exact_usdt,
                      status, verified_by, created_at, paid_at
               FROM shop_orders
               WHERE account_id = ? OR created_account_id = ?
               ORDER BY id DESC LIMIT 25""",
            (int(dev["account_id"]), int(dev["account_id"])),
        ).fetchall()
    return {"ok": True, "orders": [dict(r) for r in rows]}


@app.post("/api/internal/sms/ping")
def internal_sms_ping(x_sms_secret: Optional[str] = Header(default=None)):
    now_ts = int(time.time())
    with get_db() as db:
        cfg = _get_shop_cfg(db)
        expected = cfg["sms_bridge_secret"]
        provided = (x_sms_secret or "").strip()
        if not expected or not provided or not hmac.compare_digest(expected, provided):
            raise HTTPException(status_code=401, detail="Invalid SMS bridge secret")
        row = db.execute(
            "SELECT COUNT(*) AS c FROM shop_orders WHERE status = 'pending' AND payment_method = 'card' AND expires_at >= ?",
            (now_ts - 900,),
        ).fetchone()
    return {
        "ok": True,
        "shop_enabled": bool(cfg["shop_enabled"]),
        "sms_allowed_senders": cfg["sms_allowed_senders"],
        "pending_card_orders": int(row["c"]) if row else 0,
    }


@app.post("/api/internal/sms/sync-senders")
def internal_sms_sync_senders(
    req: SyncSmsSendersReq,
    x_sms_secret: Optional[str] = Header(default=None),
):
    with get_db() as db:
        cfg = _get_shop_cfg(db)
        expected = cfg["sms_bridge_secret"]
        provided = (x_sms_secret or "").strip()
        if not expected or not provided or not hmac.compare_digest(expected, provided):
            raise HTTPException(status_code=401, detail="Invalid SMS bridge secret")
        cleaned = (req.senders or "").strip()[:500]
        _set_shop_cfg_kv(db, "sms_allowed_senders", cleaned)
        db.commit()
    return {"ok": True, "sms_allowed_senders": cleaned}


@app.post("/api/internal/sms/incoming")
async def internal_incoming_bank_sms(
    req: IncomingSmsReq,
    x_sms_secret: Optional[str] = Header(default=None),
):
    now_ts = int(time.time())
    sender = (req.sender or "").strip()
    body = (req.body or "").strip()
    with get_db() as db:
        cfg = _get_shop_cfg(db)
        expected = cfg["sms_bridge_secret"]
        provided = (x_sms_secret or "").strip()
        if not expected or not provided or not hmac.compare_digest(expected, provided):
            raise HTTPException(status_code=401, detail="Invalid SMS bridge secret")

        dup = db.execute(
            "SELECT id, status, matched_order_code, parsed_toman FROM shop_sms_logs WHERE sender = ? AND body = ? AND received_at >= ? ORDER BY id DESC LIMIT 1",
            (sender[:80], body[:600], now_ts - 60),
        ).fetchone()
        if dup:
            return {
                "ok": True,
                "duplicate": True,
                "matched": dup["status"] == "matched",
                "status": dup["status"],
                "order_code": dup["matched_order_code"] or "",
                "parsed_toman": int(dup["parsed_toman"] or 0),
                "reason_fa": "پیامک تکراری (قبلاً در ۶۰ ثانیه اخیر ثبت شده است)",
            }

        allowed_raw = [s.strip().lower() for s in cfg["sms_allowed_senders"].split(",") if s.strip()]
        sender_low = sender.lower()
        body_low = _normalize_digits_and_fa(body).lower()
        sender_ok = bool(req.client_trusted_sender) or (not allowed_raw) or any((k in sender_low or k in body_low) for k in allowed_raw)

        if not sender_ok:
            db.execute(
                "INSERT INTO shop_sms_logs (sender, body, parsed_toman, is_deposit, matched_order_code, status, received_at) VALUES (?, ?, 0, 0, '', 'ignored_sender', ?)",
                (sender[:80], body[:600], now_ts),
            )
            db.commit()
            return {
                "ok": True,
                "matched": False,
                "status": "ignored_sender",
                "parsed_toman": 0,
                "order_code": "",
                "reason_fa": "سرشماره در لیست مجاز سرور نیست",
            }

        is_dep, cands = parse_iran_bank_sms(body)
        if not is_dep or not cands:
            db.execute(
                "INSERT INTO shop_sms_logs (sender, body, parsed_toman, is_deposit, matched_order_code, status, received_at) VALUES (?, ?, 0, 0, '', 'ignored_withdrawal', ?)",
                (sender[:80], body[:600], now_ts),
            )
            db.commit()
            return {
                "ok": True,
                "matched": False,
                "status": "ignored_withdrawal",
                "parsed_toman": 0,
                "order_code": "",
                "reason_fa": "پیامک واریزی تشخیص داده نشد (برداشت یا پیام اطلاع‌رسانی)",
            }

        # Match against active pending card orders FIRST, plus 60-min grace window for late SMS on expired orders
        pending_orders = db.execute(
            """SELECT id, order_code, exact_toman, status FROM shop_orders
               WHERE status IN ('pending', 'expired') AND payment_method = 'card' AND expires_at >= ?
               ORDER BY CASE WHEN status = 'pending' THEN 0 ELSE 1 END ASC, id DESC""",
            (now_ts - 3600,),
        ).fetchall()

        matched_ord = None
        matched_amt = cands[0]
        for cand in cands:
            for po in pending_orders:
                if int(po["exact_toman"]) == int(cand):
                    matched_ord = dict(po)
                    matched_amt = int(cand)
                    break
            if matched_ord:
                break

        log_cur = db.execute(
            "INSERT INTO shop_sms_logs (sender, body, parsed_toman, is_deposit, matched_order_code, status, received_at) VALUES (?, ?, ?, 1, ?, ?, ?)",
            (
                sender[:80], body[:600], matched_amt,
                matched_ord["order_code"] if matched_ord else "",
                "matched" if matched_ord else "unmatched",
                now_ts,
            ),
        )
        log_id = log_cur.lastrowid
        db.commit()

    if matched_ord:
        try:
            await fulfill_shop_order_with_retry(
                int(matched_ord["id"]),
                verified_by="auto_sms",
                tx_ref=f"SMS:{sender[:30]}#{log_id}",
                attempts=3,
            )
            return {
                "ok": True,
                "matched": True,
                "status": "matched",
                "order_code": matched_ord["order_code"],
                "amount_toman": matched_amt,
                "parsed_toman": matched_amt,
                "reason_fa": f"تطبیق موفق با سفارش {matched_ord['order_code']} و شارژ خودکار اشتراک",
            }
        except Exception as exc:
            print(f"[SHOP] SMS matched {matched_ord['order_code']} but immediate fulfill failed (will self-heal): {exc}", flush=True)
            return {
                "ok": True,
                "matched": True,
                "status": "matched_healing",
                "order_code": matched_ord["order_code"],
                "amount_toman": matched_amt,
                "parsed_toman": matched_amt,
                "reason_fa": f"تطبیق با سفارش {matched_ord['order_code']} ثبت شد (در حال تکمیل خودکار در پس‌زمینه)",
                "error": str(exc),
            }
    asyncio.create_task(notify_admins_fcm(
        title="⚠️ پیامک واریز بانکی بدون سفارش منطبق",
        body=f"واریز {int(matched_amt) * 10:,} ریال از «{sender[:35]}» دریافت شد؛ برای تطبیق دستی بررسی کنید.",
        event_type="unmatched_sms",
        extra_data={"sms_id": str(log_id), "parsed_toman": str(matched_amt)},
    ))
    return {
        "ok": True,
        "matched": False,
        "status": "unmatched",
        "parsed_toman": matched_amt,
        "parsed_candidates": cands,
        "order_code": "",
        "reason_fa": f"واریز {matched_amt:,} تومان ثبت شد، اما سفارش کارت‌به‌کارت منتظری با این مبلغ دقیق وجود نداشت",
    }


@app.get("/api/admin/shop/overview")
def admin_shop_overview(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    now_ts = int(time.time())
    with get_db() as db:
        _ensure_default_shop_plans(db)
        db.execute("UPDATE shop_orders SET status = 'expired' WHERE status = 'pending' AND expires_at > 0 AND expires_at < ?", (now_ts,))
        db.commit()
        cfg = _get_shop_cfg(db)
        rate = cfg["usdt_rate_toman"]
        plans = []
        for r in db.execute("SELECT * FROM shop_plans ORDER BY sort_order ASC, id ASC").fetchall():
            d = dict(r)
            d["computed_usdt"] = _compute_auto_usdt(d["price_toman"], rate)
            plans.append(d)
        coupons = [dict(r) for r in db.execute("SELECT * FROM shop_coupons ORDER BY id DESC").fetchall()]
        orders = [
            dict(r)
            for r in db.execute(
                """SELECT o.*, a.app_username AS linked_username
                   FROM shop_orders o
                   LEFT JOIN accounts a ON a.id = COALESCE(o.account_id, o.created_account_id)
                   WHERE o.status NOT IN ('pending', 'expired') OR o.review_requested_at > 0
                      OR o.receipt_submitted_at > 0 OR o.receipt_file != '' OR o.receipt_note != ''
                   ORDER BY o.id DESC LIMIT 60"""
            ).fetchall()
        ]
        sms_logs = [dict(r) for r in db.execute("SELECT * FROM shop_sms_logs ORDER BY id DESC LIMIT 30").fetchall()]
    return {"ok": True, "settings": cfg, "plans": plans, "coupons": coupons, "orders": orders, "sms_logs": sms_logs}


@app.post("/api/admin/shop/settings")
def admin_save_shop_settings(req: AdminShopSettingsReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        _set_shop_cfg_kv(db, "shop_enabled", "1" if req.shop_enabled else "0")
        _set_shop_cfg_kv(db, "card_number", req.card_number.strip()[:40])
        _set_shop_cfg_kv(db, "card_holder", req.card_holder.strip()[:80])
        _set_shop_cfg_kv(db, "bank_name", req.bank_name.strip()[:60])
        _set_shop_cfg_kv(db, "bep20_wallet", req.bep20_wallet.strip()[:80])
        _set_shop_cfg_kv(db, "sms_allowed_senders", req.sms_allowed_senders.strip()[:500])
        _set_shop_cfg_kv(db, "pg_default_group_ids", req.pg_default_group_ids.strip()[:80] or "1,4")
        _set_shop_cfg_kv(db, "order_expire_minutes", str(max(10, min(120, int(req.order_expire_minutes or 30)))))
        _set_shop_cfg_kv(db, "default_max_devices", str(max(1, min(20, int(req.default_max_devices or 3)))))
        if req.tg_bot_token.strip():
            _set_shop_cfg_kv(db, "tg_bot_token", req.tg_bot_token.strip()[:160])
        if req.tg_admin_chat_id.strip():
            _set_shop_cfg_kv(db, "tg_admin_chat_id", req.tg_admin_chat_id.strip()[:60])
        _set_shop_cfg_kv(db, "temp_service_delay_sec", str(max(60, min(3600, int(req.temp_service_delay_sec or 300)))))
        _set_shop_cfg_kv(db, "temp_service_mb", str(max(100, min(2048, int(req.temp_service_mb or 500)))))
        _set_shop_cfg_kv(db, "temp_service_hours", str(max(1, min(72, int(req.temp_service_hours or 24)))))
        if req.vision_api_key.strip():
            _set_shop_cfg_kv(db, "vision_api_key", req.vision_api_key.strip()[:200])
        _set_shop_cfg_kv(db, "vision_provider", (req.vision_provider or "auto").strip()[:20])
        db.commit()
        cfg = _get_shop_cfg(db, force_nobitex=True)
    return {"ok": True, "settings": cfg}


@app.post("/api/admin/shop/refresh-nobitex")
def admin_refresh_nobitex_rate(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        cfg = _get_shop_cfg(db, force_nobitex=True)
    return {
        "ok": True,
        "usdt_rate_toman": cfg["usdt_rate_toman"],
        "usdt_rate_source": cfg.get("usdt_rate_source", "nobitex"),
        "usdt_rate_updated_at": cfg.get("usdt_rate_updated_at", 0),
    }


@app.post("/api/admin/shop/plans")
def admin_save_shop_plan(req: AdminShopPlanReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    now_ts = int(time.time())
    with get_db() as db:
        if req.id > 0:
            ex = db.execute("SELECT sort_order, is_enabled FROM shop_plans WHERE id=?", (int(req.id),)).fetchone()
            keep_sort = int(req.sort_order) if req.sort_order != 10 else int(ex["sort_order"] if ex else 10)
            keep_en = 1 if req.is_enabled else 0
            db.execute(
                """UPDATE shop_plans
                   SET name_fa=?, name_en=?, badge_text=?, description_fa=?, data_gb=?,
                       duration_days=?, max_devices=?, price_toman=?, price_usdt=0.0,
                       is_featured=?, is_enabled=?, sort_order=?
                   WHERE id=?""",
                (
                    req.name_fa.strip()[:80], req.name_en.strip()[:80], req.badge_text.strip()[:40],
                    req.description_fa.strip()[:200], max(0.0, float(req.data_gb)),
                    max(1, int(req.duration_days)), max(1, int(req.max_devices)),
                    max(1000, int(req.price_toman)),
                    1 if req.is_featured else 0, keep_en,
                    keep_sort, int(req.id),
                ),
            )
        else:
            db.execute(
                """INSERT INTO shop_plans
                   (name_fa, name_en, badge_text, description_fa, data_gb, duration_days, max_devices,
                    price_toman, price_usdt, is_featured, is_enabled, sort_order, created_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0.0, ?, ?, ?, ?)""",
                (
                    req.name_fa.strip()[:80], req.name_en.strip()[:80], req.badge_text.strip()[:40],
                    req.description_fa.strip()[:200], max(0.0, float(req.data_gb)),
                    max(1, int(req.duration_days)), max(1, int(req.max_devices)),
                    max(1000, int(req.price_toman)),
                    1 if req.is_featured else 0, 1 if req.is_enabled else 0,
                    int(req.sort_order), now_ts,
                ),
            )
        db.commit()
    return {"ok": True}


@app.delete("/api/admin/shop/plans/{plan_id}")
def admin_delete_shop_plan(plan_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        db.execute("DELETE FROM shop_plans WHERE id = ?", (int(plan_id),))
        db.commit()
    return {"ok": True}


@app.post("/api/admin/shop/coupons")
def admin_add_shop_coupon(req: AdminShopCouponReq, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    code = (req.code or "").strip().upper()
    if len(code) < 2 or len(code) > 32:
        raise HTTPException(status_code=400, detail="کد تخفیف باید ۲ تا ۳۲ کاراکتر باشد")
    dtype = "fixed_toman" if (req.discount_type or "").lower() == "fixed_toman" else "percent"
    now_ts = int(time.time())
    exp_ts = (now_ts + int(req.expires_days) * 86400) if int(req.expires_days or 0) > 0 else 0
    with get_db() as db:
        try:
            db.execute(
                """INSERT INTO shop_coupons (code, discount_type, discount_value, max_uses, used_count, expires_at, is_enabled, created_at)
                   VALUES (?, ?, ?, ?, 0, ?, 1, ?)""",
                (code, dtype, max(1.0, float(req.discount_value)), max(0, int(req.max_uses or 0)), exp_ts, now_ts),
            )
            db.commit()
        except sqlite3.IntegrityError:
            raise HTTPException(status_code=409, detail="این کد تخفیف قبلاً ثبت شده است")
    return {"ok": True}


@app.delete("/api/admin/shop/coupons/{coupon_id}")
def admin_delete_shop_coupon(coupon_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        db.execute("DELETE FROM shop_coupons WHERE id = ?", (int(coupon_id),))
        db.commit()
    return {"ok": True}


@app.post("/api/admin/shop/orders/{order_id}/approve")
async def admin_approve_shop_order(order_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    res = await fulfill_shop_order_with_retry(int(order_id), verified_by="admin", tx_ref="ADMIN_MANUAL", attempts=3)
    asyncio.create_task(_tg_admin_bot.sync_order_message(int(order_id), "✅ <b>تاییدشده از پنل ادمین وب</b>"))
    return res


@app.post("/api/admin/shop/orders/{order_id}/reject")
async def admin_reject_shop_order(order_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    res = await reject_shop_order_full(int(order_id), reason="رد توسط ادمین از پنل وب")
    asyncio.create_task(_tg_admin_bot.sync_order_message(int(order_id), "❌ <b>رد شده از پنل ادمین وب (سرویس موقت قطع شد)</b>"))
    return res


@app.post("/api/admin/shop/orders/{order_id}/fake-ban")
async def admin_fake_ban_shop_order(order_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    res = await fake_ban_shop_order_full(int(order_id), reason="ارسال رسید جعلی (فیک)")
    asyncio.create_task(_tg_admin_bot.sync_order_message(int(order_id), "🚫 <b>رسید فیک — از پنل ادمین وب بن کامل شد</b>"))
    return res


@app.post("/api/admin/shop/unban/{identifier}")
async def admin_unban_shop_account(identifier: str, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    return await unban_account_by_identifier(identifier)


@app.post("/api/admin/shop/sms/{sms_id}/match/{order_id}")
async def admin_match_sms_to_order(sms_id: int, order_id: int, authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    with get_db() as db:
        sms_row = db.execute("SELECT * FROM shop_sms_logs WHERE id = ?", (int(sms_id),)).fetchone()
        if not sms_row:
            raise HTTPException(status_code=404, detail="پیامک انتخاب‌شده پیدا نشد")
        ord_row = db.execute("SELECT * FROM shop_orders WHERE id = ?", (int(order_id),)).fetchone()
        if not ord_row:
            raise HTTPException(status_code=404, detail="سفارش انتخاب‌شده پیدا نشد")
        if ord_row["status"] == "paid":
            raise HTTPException(status_code=400, detail="این سفارش قبلاً تایید و شارژ شده است")
        ord_code = ord_row["order_code"]
        sender = str(sms_row["sender"] or "")[:30]

    res = await fulfill_shop_order_with_retry(
        int(order_id),
        verified_by="admin_sms_match",
        tx_ref=f"SMS_MANUAL:{sender}#{sms_id}",
        attempts=3,
    )
    with get_db() as db:
        db.execute(
            "UPDATE shop_sms_logs SET status = 'matched', matched_order_code = ? WHERE id = ?",
            (ord_code, int(sms_id)),
        )
        db.commit()
    return {"ok": True, "matched_order_code": ord_code, **res}


@app.post("/api/admin/shop/poll-bep20")
async def admin_trigger_bep20_poll(authorization: Optional[str] = Header(default=None)):
    verify_admin_header(authorization)
    matched = await poll_bep20_pending_orders()
    return {"ok": True, "matched": matched}


@app.get("/admin", response_class=HTMLResponse)
async def admin_page():
    html_file = BASE_DIR / "admin.html"
    return HTMLResponse(html_file.read_text(encoding="utf-8"))

@app.get("/")
async def root_redirect():
    return RedirectResponse("/admin")

import shop_identity
shop_identity.install(globals())
