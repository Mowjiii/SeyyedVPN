"""Telegram verification and sales account ownership. No phone numbers leave the bot."""
import hashlib
import hmac
import os
import re
import secrets
import time
from urllib.parse import unquote_plus
from fastapi import Header, HTTPException, Request
from pydantic import BaseModel

def device_display(row):
    def clean(value):
        text = str(value or "")
        # Older Android sync requests stored form-encoded headers.
        if "%" in text or "+" in text.rstrip("+"):
            text = unquote_plus(text)
        return " ".join(re.sub(r"[\u200e\u200f\u202a-\u202e\u2066-\u2069]", "", text).split())[:72]

    platform = clean(row["platform"])
    model = clean(row["device_model"]) or clean(row["device_name"])
    model = re.sub(r"^oneplus\s*(?=\d)", "OnePlus ", model, flags=re.I)
    os_name = clean(row["os_version"]).split(" (SDK")[0].split(" •")[0]
    return {"model": model or platform.capitalize() or "مدل نامشخص",
            "os": os_name or platform.capitalize(), "version": clean(row["app_version"])[:18],
            "label": "D" + str(row["id"]), "seen": int(row["last_seen_at"] or 0)}

def digest(value):
    return hashlib.sha256(value.encode()).hexdigest()

def require(ok, message="دسترسی تأیید نشد", code=403):
    if not ok:
        raise HTTPException(code, message)

class Identity(BaseModel):
    device_id: str
    proof: str = ""
    ticket: str = ""
    action: str = "verify"

class Controls(BaseModel):
    mb: int=500
    minutes: int=30
    days: int=7
    available: bool=True
    uid: int=0
    operation: str="save"

class BotAction(BaseModel):
    uid: int
    action: str
    ticket: str = ""
    name: str = ""
    service: str = ""
    account: int = 0
    invoice: str = ""
    chosen_hash: str = ""

def enabled():
    return bool(os.getenv("SALES_BOT_NAME") and len(os.getenv("SALES_BRIDGE_KEY","")) >= 32)

def owner(db, device, proof):
    row = db.execute("""SELECT uid FROM sales_devices WHERE device=? AND proof=?
        AND expires>? AND uid NOT IN (SELECT uid FROM sales_bans)""",
        (digest(device), digest(proof), int(time.time()))).fetchone()
    return row[0] if row else None

def bind_order(db, oid, uid):
    if uid:
        db.execute("INSERT INTO sales_orders VALUES (?,?)", (oid,uid))

def bind_paid(db, oid, aid):
    # A payer renewing somebody else's account never gets control of it.
    db.execute("""INSERT OR IGNORE INTO sales_accounts(account,uid,invoice)
        SELECT ?,uid,'shop:'||oid FROM sales_orders WHERE oid=?""", (aid,oid))

def install(api):
    app, connect = api["app"], api["get_db"]
    with connect() as db:
        db.executescript("""
        CREATE TABLE IF NOT EXISTS sales_events(id INTEGER PRIMARY KEY,uid INTEGER,account INTEGER,
            kind TEXT,stamp TEXT,created INTEGER,ack INTEGER DEFAULT 0,UNIQUE(uid,account,kind,stamp));
        CREATE TABLE IF NOT EXISTS sales_optout(uid INTEGER PRIMARY KEY);
        CREATE TABLE IF NOT EXISTS sales_devices(device TEXT PRIMARY KEY,proof TEXT UNIQUE,uid INTEGER,expires INTEGER);
        CREATE TABLE IF NOT EXISTS sales_bans(uid INTEGER PRIMARY KEY);
        CREATE TABLE IF NOT EXISTS sales_accounts(account INTEGER PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,
            uid INTEGER,invoice TEXT UNIQUE);
        CREATE TABLE IF NOT EXISTS sales_orders(oid INTEGER PRIMARY KEY,uid INTEGER);
        CREATE TABLE IF NOT EXISTS sales_names(name TEXT PRIMARY KEY COLLATE NOCASE,uid INTEGER UNIQUE,expires INTEGER);
        CREATE TABLE IF NOT EXISTS sales_tickets(ticket TEXT PRIMARY KEY,device TEXT,secret TEXT,expires INTEGER,uid INTEGER,action TEXT,account INTEGER);
        CREATE TABLE IF NOT EXISTS rescue(device TEXT PRIMARY KEY,network TEXT,created INTEGER,pg TEXT,expires INTEGER);
        CREATE TABLE IF NOT EXISTS sales_settings(id INTEGER PRIMARY KEY,mb INTEGER,minutes INTEGER,days INTEGER,available INTEGER);
        INSERT OR IGNORE INTO sales_settings VALUES (1,500,30,7,1);
        """)

    @app.post("/api/admin/shop/identity")
    def controls(body: Controls, authorization: str=Header(default="")):
        api["verify_admin_header"](authorization)
        with connect() as db:
            if body.operation=="save":
                require(1<=body.mb<=500 and 1<=body.minutes<=60 and 1<=body.days<=90,"محدوده نامعتبر است",400)
                db.execute("UPDATE sales_settings SET mb=?,minutes=?,days=?,available=? WHERE id=1",
                           (body.mb,body.minutes,body.days,int(body.available)))
            elif body.operation!="read":
                require(body.uid>0 and body.operation in ("block","unblock","revoke"))
                if body.operation=="unblock":
                    db.execute("DELETE FROM sales_bans WHERE uid=?",(body.uid,))
                else:
                    db.execute("DELETE FROM sales_devices WHERE uid=?",(body.uid,))
                    db.execute("DELETE FROM sales_tickets WHERE uid=?",(body.uid,))
                    if body.operation=="block":
                        db.execute("INSERT OR IGNORE INTO sales_bans VALUES(?)",(body.uid,))
                    else:
                        db.execute("DELETE FROM sales_accounts WHERE uid=?",(body.uid,))
            return dict(settings=dict(db.execute("SELECT * FROM sales_settings").fetchone()),
                enabled=enabled(),linked=db.execute("SELECT COUNT(*) FROM sales_accounts").fetchone()[0],
                devices=db.execute("SELECT COUNT(*) FROM sales_devices WHERE expires>?",(time.time(),)).fetchone()[0],
                active=db.execute("SELECT COUNT(*) FROM rescue WHERE expires>?",(time.time(),)).fetchone()[0])

    @app.post("/api/v1/shop/telegram/start")
    def start(body: Identity):
        require(enabled(), "ربات فروش در دسترس نیست",503)
        require(5 <= len(body.device_id) <= 100 and body.action in ("verify","login"))
        now = int(time.time())
        device = digest(body.device_id)
        with connect() as db:
            if body.action == "verify" and owner(db,body.device_id,body.proof):
                return {"verified":True}
            require(not api["_is_device_banned"](db,device_id=body.device_id))
            ticket = secrets.token_urlsafe(24)
            proof = secrets.token_urlsafe(32)
            db.execute("DELETE FROM sales_tickets WHERE expires<=? OR device=?", (now,device))
            db.execute("INSERT INTO sales_tickets VALUES(?,?,?,?,NULL,?,NULL)",
                       (digest(ticket),device,digest(proof),now+300,body.action))
        return {"ticket":ticket,"proof":proof,"url":"https://t.me/"+os.environ["SALES_BOT_NAME"]+"?start=sv_"+ticket}

    @app.post("/api/v1/shop/telegram/status")
    def status(body: Identity):
        require(enabled())
        now = int(time.time())
        with connect() as db:
            db.execute("BEGIN IMMEDIATE")
            row = db.execute("""SELECT * FROM sales_tickets WHERE ticket=? AND secret=? AND device=? AND expires>?""",
                (digest(body.ticket),digest(body.proof),digest(body.device_id),now)).fetchone()
            if not row:
                return {"verified":bool(owner(db,body.device_id,body.proof)), "expired":True}
            if not row["uid"]:
                return {"verified":False}
            require(not db.execute("SELECT 1 FROM sales_bans WHERE uid=?",(row["uid"],)).fetchone())
            db.execute("INSERT OR REPLACE INTO sales_devices VALUES(?,?,?,?)",
                       (row["device"],row["secret"],row["uid"],now+180*86400))
            db.execute("DELETE FROM sales_tickets WHERE ticket=?",(row["ticket"],))
            res = {"verified":True}
            if row["account"]:
                token = secrets.token_urlsafe(32)
                db.execute("INSERT INTO sales_tickets VALUES(?,?,?,?,?,?,?)",
                    (digest(token),row["device"],"",now+60,row["uid"],"redeem",row["account"]))
                res.update(login=token)
            return res

    @app.post("/api/v1/shop/telegram/bot")
    async def bot(b: BotAction, authorization: str = Header(default="")):
        require(enabled() and hmac.compare_digest(authorization,"Bearer "+os.environ["SALES_BRIDGE_KEY"]))
        require(b.uid>0)
        now = int(time.time())
        with connect() as db:
            require(not db.execute("SELECT 1 FROM sales_bans WHERE uid=?", (b.uid,)).fetchone())
            if b.action=="events":
                rows=db.execute("""SELECT e.id,e.uid,e.account,e.kind,a.app_username FROM sales_events e
                    JOIN sales_accounts s ON s.uid=e.uid AND s.account=e.account JOIN accounts a ON a.id=e.account
                    WHERE e.ack=0 AND e.created>? AND e.uid NOT IN (SELECT uid FROM sales_bans)
                    AND (e.kind='login' OR e.uid NOT IN (SELECT uid FROM sales_optout))
                    ORDER BY e.id LIMIT 10""",(now-86400,)).fetchall()
                return {"events":[dict(row) for row in rows]}
            if b.action=="ack":
                db.execute("UPDATE sales_events SET ack=1 WHERE uid=? AND id=?",(b.uid,b.account))
                return {"ok":True}
            if b.action in ("quiet","remind"):
                if b.action=="quiet":
                    db.execute("INSERT OR IGNORE INTO sales_optout VALUES(?)",(b.uid,))
                else:
                    db.execute("DELETE FROM sales_optout WHERE uid=?",(b.uid,))
                return {"ok":True}
            if b.action == "list":
                return {"services":[dict(r) for r in db.execute("""SELECT a.id,a.app_username FROM accounts a
                    JOIN sales_accounts s ON s.account=a.id WHERE s.uid=? ORDER BY a.id""",(b.uid,))]}
            if b.action in ("inspect","approve","cancel"):
                db.execute("BEGIN IMMEDIATE")
                row = db.execute("""SELECT * FROM sales_tickets WHERE ticket=? AND uid IS NULL AND expires>?
                    AND action IN ('verify','login')""",(digest(b.ticket),now)).fetchone()
                require(row,"درخواست منقضی شده است",410)
                if b.action=="inspect":
                    return {"purpose":row["action"]}
                if b.action=="cancel":
                    db.execute("DELETE FROM sales_tickets WHERE ticket=?",(row["ticket"],))
                    return {"ok":True}
                if row["action"]=="login":
                    require(db.execute("SELECT 1 FROM sales_accounts WHERE account=? AND uid=?",(b.account,b.uid)).fetchone())
                db.execute("UPDATE sales_tickets SET uid=?,account=? WHERE ticket=?",
                    (b.uid,b.account if row["action"]=="login" else None,row["ticket"]))
                return {"ok":True}
            if b.action in ("reserve","release","ready"):
                db.execute("BEGIN IMMEDIATE")
                db.execute("DELETE FROM sales_names WHERE expires<=?",(now,))
                if b.action=="release":
                    db.execute("DELETE FROM sales_names WHERE uid=?",(b.uid,))
                    return {"ok":True}
                require(re.fullmatch(r"[a-z][a-z0-9_]{1,30}[a-z0-9]",b.name),"نام نامعتبر است",400)
                held=db.execute("SELECT uid FROM sales_names WHERE name=?",(b.name,)).fetchone()
                if (held and held[0]!=b.uid) or db.execute("SELECT 1 FROM accounts WHERE lower(app_username)=?",(b.name,)).fetchone():
                    return {"ok":False}
                if b.action=="ready" and not held:
                    return {"ok":False}
                db.execute("INSERT OR REPLACE INTO sales_names VALUES(?,?,?)",(b.name,b.uid,now+1800))
                return {"ok":True}
            if b.action=="handoff":
                db.execute("BEGIN IMMEDIATE")
                require(db.execute("SELECT 1 FROM sales_accounts WHERE account=? AND uid=?",(b.account,b.uid)).fetchone())
                token=secrets.token_urlsafe(32)
                db.execute("DELETE FROM sales_tickets WHERE expires<=? OR (account=? AND action='handoff')",(now,b.account))
                db.execute("INSERT INTO sales_tickets VALUES(?,?,?,?,?,?,?)",
                    (digest(token),"","",now+300,b.uid,"handoff",b.account))
                return {"ticket":token}
            if b.action=="deliver":
                require(b.invoice and re.fullmatch(r"[a-zA-Z0-9_-]{1,60}",b.invoice))
                key="bot:"+b.invoice
                existing=db.execute("SELECT uid FROM sales_accounts WHERE invoice=?",(key,)).fetchone()
                if existing:
                    require(existing[0]==b.uid)
                    return {"already":True}
                require(re.fullmatch(r"[a-zA-Z0-9_-]{3,64}",b.service))
                pg=await api["pg"].get_user(b.service)
                require(pg and pg.get("username")==b.service and pg.get("subscription_url"))
                url=pg["subscription_url"]
                if url.startswith("/"):
                    url=api["PG_BASE_URL"]+url
                db.execute("BEGIN IMMEDIATE")
                if db.execute("SELECT 1 FROM sales_accounts WHERE invoice=?",(key,)).fetchone():
                    return {"already":True}
                require(not db.execute("SELECT 1 FROM accounts WHERE lower(pg_username)=lower(?)",(b.service,)).fetchone(),
                        "حساب موجود را با ورود به اپ متصل کنید",409)
                base=b.name if re.fullmatch("[a-zA-Z0-9_]{3,32}",b.name) else "Seyyed"+str(10000+secrets.randbelow(90000))
                name=base
                n=1
                if b.chosen_hash:
                    require(re.fullmatch(r"[0-9a-f]{32}\$[0-9a-f]{64}",b.chosen_hash))
                    require(name==b.name and db.execute("SELECT 1 FROM sales_names WHERE name=? AND uid=? AND expires>?",
                            (name,b.uid,now)).fetchone(),"زمان رزرو تمام شده است",409)
                    db.execute("DELETE FROM sales_names WHERE uid=?",(b.uid,))
                while db.execute("""SELECT 1 FROM accounts WHERE lower(app_username)=lower(?)
                    UNION ALL SELECT 1 FROM sales_names WHERE name=? AND expires>?""",(name,name,now)).fetchone():
                    require(not b.chosen_hash,"نام تکراری است",409)
                    n+=1
                    name=base[:32-len(str(n))]+str(n)
                password=None if b.chosen_hash else secrets.token_urlsafe(15)
                aid=db.execute("""INSERT INTO accounts(pg_username,sub_url,app_username,password_hash,access_code,
                    max_devices,is_blocked,created_at,last_login_at) VALUES(?,?,?,?,?,3,0,?,0)""",
                    (b.service,url,name,b.chosen_hash or api["hash_password"](password),api["generate_access_code"](),now)).lastrowid
                db.execute("INSERT INTO sales_accounts VALUES(?,?,?)",(aid,b.uid,key))
                if b.chosen_hash:
                    return {"username":name,"account":aid}
                return {"username":name,"password":password,"account":aid}
            if b.action=="devices":
                account=db.execute("""SELECT a.id,a.app_username FROM sales_accounts s
                    JOIN accounts a ON a.id=s.account WHERE s.uid=? AND
                    ((? != '' AND s.invoice=?) OR (?='' AND s.account=?))""",
                    (b.uid,b.invoice,"bot:"+b.invoice,b.invoice,b.account)).fetchone()
                require(account)
                rows=db.execute("""SELECT id,platform,device_model,device_name,os_version,app_version,last_seen_at
                    FROM devices WHERE account_id=? AND session_token!='' ORDER BY last_seen_at DESC,id""",
                    (account["id"],)).fetchall()
                return {"account":account["id"],"username":account["app_username"],
                        "devices":[device_display(r) for r in rows]}
            db.execute("BEGIN IMMEDIATE")
            require(db.execute("SELECT 1 FROM sales_accounts WHERE account=? AND uid=?",(b.account,b.uid)).fetchone())
            if b.action=="rename":
                require(not db.execute("SELECT 1 FROM sales_names WHERE name=? AND expires>?",(b.name,now)).fetchone(),"نام رزرو شده است",409)
                require(re.fullmatch(r"[a-zA-Z0-9_.-]{3,32}",b.name),"نام نامعتبر است",400)
                require(not db.execute("SELECT 1 FROM accounts WHERE lower(app_username)=lower(?) AND id!=?",(b.name,b.account)).fetchone(),"نام تکراری است",409)
                db.execute("UPDATE accounts SET app_username=? WHERE id=?",(b.name,b.account))
                return {"username":b.name}
            require(b.action in ("reset","logout"))
            db.execute("DELETE FROM devices WHERE account_id=?",(b.account,))
            db.execute("DELETE FROM sales_tickets WHERE account=?",(b.account,))
            if b.action=="logout":
                return {"ok":True}
            password=secrets.token_urlsafe(15)
            db.execute("UPDATE accounts SET password_hash=? WHERE id=?",(api["hash_password"](password),b.account))
            return {"password":password}

    @app.post("/api/v1/shop/telegram/link")
    def link(body: Identity, authorization: str=Header(default="")):
        with connect() as db:
            uid=owner(db,body.device_id,body.proof)
            require(enabled() and uid)
            dev,acc=api["_require_authenticated_account"](db,authorization)
            require(dev["device_id"]==body.device_id)
            db.execute("INSERT OR IGNORE INTO sales_accounts VALUES(?,?,?)",(acc["id"],uid,"linked:"+str(acc["id"])))
            require(db.execute("SELECT 1 FROM sales_accounts WHERE account=? AND uid=?",(acc["id"],uid)).fetchone())
        return {"ok":True}

    @app.post("/api/v1/shop/telegram/rescue")
    async def rescue(body: Identity, request: Request):
        require(enabled() and 8<=len(body.device_id)<=100)
        dev=digest(body.device_id)
        network=digest(request.client.host)
        now=int(time.time())
        with connect() as db:
            db.execute("BEGIN IMMEDIATE")
            cfg=db.execute("SELECT * FROM sales_settings").fetchone()
            require(cfg["available"] and not api["_is_device_banned"](db,device_id=body.device_id))
            recent=now-cfg["days"]*86400
            old=db.execute("SELECT * FROM rescue WHERE device=? AND created>?",(dev,recent)).fetchone()
            if old:
                require(old["expires"]>now,"سهمیه اضطراری قبلاً استفاده شده است",429)
                name=old["pg"]
                until=old["expires"]
            else:
                require(db.execute("SELECT count(*) FROM rescue WHERE network=? AND created>?",(network,now-86400)).fetchone()[0]<3,"محدودیت درخواست",429)
                require(db.execute("SELECT count(*) FROM rescue WHERE created>?",(now-86400,)).fetchone()[0]<50,"محدودیت روزانه",429)
                name="sv_help_"+secrets.token_hex(8)
                until=now+60*cfg["minutes"]
                db.execute("INSERT OR REPLACE INTO rescue VALUES(?,?,?,?,?)",(dev,network,now,name,until))
        if old:
            user=await api["pg"].get_user(name)
        else:
            try:
                user=await api["pg"].create_shop_user(name,cfg["mb"]/1024,1,
                        api["_parse_group_ids"](os.getenv("RESCUE_GROUPS","1,4")),note="Checkout access",expires_at=until)
            except Exception:
                with connect() as db:
                    db.execute("DELETE FROM rescue WHERE pg=?",(name,))
                raise HTTPException(503,"اتصال اضطراری در دسترس نیست")
        require(user and user.get("status")=="active","سهمیه در دسترس نیست",409)
        links=await api["pg"].fetch_links_for_pg_user(user)
        require(links,"سرور در دسترس نیست",503)
        remaining=until-int(time.time())
        require(remaining>0,"زمان استفاده از سهمیه تمام شده است",410)
        return {"links":links[:30],"seconds":remaining}

def redeem(db, token, device):
    require(enabled())
    db.execute("BEGIN IMMEDIATE")
    row=db.execute("""SELECT account FROM sales_tickets t JOIN sales_accounts s USING(account,uid)
        WHERE ticket=? AND ((device=? AND action='redeem') OR (device='' AND action='handoff'))
        AND expires>? AND uid NOT IN (SELECT uid FROM sales_bans)""",
        (digest(token),digest(device),int(time.time()))).fetchone()
    require(row)
    db.execute("DELETE FROM sales_tickets WHERE ticket=?",(digest(token),))
    db.commit()
    return db.execute("SELECT * FROM accounts WHERE id=?",(row[0],)).fetchone()


def record_event(db,aid,kind,stamp):
    db.execute('''INSERT OR IGNORE INTO sales_events(uid,account,kind,stamp,created)
        SELECT uid,account,?,?,? FROM sales_accounts WHERE account=?''',
        (kind,str(stamp),int(time.time()),aid))

def usage_events(db,aid,summary):
    expiry=int(summary.get("expire") or 0)
    remaining=expiry-int(time.time())
    if 0<remaining<=259200:
        record_event(db,aid,"day" if remaining<=86400 else "three",expiry)
    cap=int(summary.get("data_limit") or 0)
    used=int(summary.get("used_traffic") or 0)
    if 0<cap and 80*cap<=100*used<100*cap:
        record_event(db,aid,"critical" if 100*used>=95*cap else "low",str(expiry)+"-"+str(cap))
