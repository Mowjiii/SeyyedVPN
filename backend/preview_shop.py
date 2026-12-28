"""Dedicated sandbox. Never run from a production data directory."""
import asyncio
import os
import secrets
import time
from pathlib import Path
from fastapi import HTTPException
from fastapi.responses import JSONResponse,HTMLResponse

here=Path(__file__).resolve().parent
if here.name!="seyyedvpn-preview" or not (here/"bridge.key").exists():
    raise RuntimeError("Sandbox directory required")
os.environ.update(SALES_BRIDGE_KEY=(here/"bridge.key").read_text().strip(),
    SALES_BOT_NAME="seyyedwithdettestbot", JWT_SECRET=secrets.token_urlsafe(),
    ADMIN_PANEL_PASS=secrets.token_urlsafe(), OTA_DEPLOY_TOKEN=secrets.token_urlsafe())
import app as core
app=core.app
with core.get_db() as db:
    db.execute("""CREATE TABLE IF NOT EXISTS demo_plans(
        pg TEXT PRIMARY KEY, gb REAL NOT NULL, expires INTEGER NOT NULL)""")
    for k,v in {"card_number":"0000000000000000","bank_name":"آزمایشی","card_holder":"واریز نکنید",
        "bep20_wallet":"0x"+"0"*40,"shop_enabled":"1"}.items():
        core._set_shop_cfg_kv(db,k,v)

class Sandbox:
    def __init__(self):
        self.rescue=core.pg

    async def get_user(self, name):
        if name.startswith("sv_help_"):
            with core.get_db() as db:
                if not db.execute("SELECT 1 FROM rescue WHERE pg=? AND expires>?",(name,int(time.time()))).fetchone():
                    return None
            return await self.rescue.get_user(name)
        if not name.startswith(("demo_","sy_")):
            return None
        with core.get_db() as db:
            order=db.execute("""SELECT data_gb,paid_at+duration_days*86400 FROM shop_orders
                WHERE created_pg_username=? AND status='paid' ORDER BY id DESC LIMIT 1""",(name,)).fetchone()
            plan=order or db.execute("SELECT gb,expires FROM demo_plans WHERE pg=?",(name,)).fetchone()
            gb,end=plan or (1,int(time.time())+86400)
            renewals=db.execute("""SELECT o.data_gb,o.duration_days,o.paid_at FROM shop_orders o
                JOIN accounts a ON a.id=o.account_id WHERE o.status='paid' AND o.order_type='renew'
                AND a.pg_username=? ORDER BY o.paid_at""",(name,)).fetchall()
            for volume,days,paid in renewals:
                gb+=volume
                end=max(paid,end)+days*86400
        return dict(username=name,status="active" if end>time.time() else "expired",
            subscription_url="https://example.invalid/"+name,data_limit=int(gb*2**30),used_traffic=0,expire=end)

    async def create_shop_user(self,*args,**kwargs):
        if args and args[0].startswith("sv_help_") and kwargs.get("expires_at"):
            return await self.rescue.create_shop_user(*args,**kwargs)
        return await self.get_user(kwargs["pg_username"])

    async def fetch_links_for_pg_user(self,user,*args):
        if str(user.get("username","")).startswith("sv_help_"):
            return await self.rescue.fetch_links_for_pg_user(user)
        return []

    async def extend_shop_user(self,**kwargs):
        return await self.get_user(kwargs["pg_username"])

core.pg=Sandbox()

async def approve(oid):
    await asyncio.sleep(6)
    await core.fulfill_shop_order(oid,"preview","SIMULATED")

@app.middleware("http")
async def restrict(request,call_next):
    path=request.url.path
    if path=="/open":
        return HTMLResponse("""<!doctype html><html dir=rtl lang=fa><meta name="viewport" content="width=device-width, initial-scale=1">
        <meta name="referrer" content="no-referrer"><title>ورود به سید</title>
        <style>body{background:#10141c;color:#f3f5fa;text-align:center;padding:15vh 7%;font:17px/2 Tahoma}
        a{display:block;color:#78e6c6;margin:22px auto}#go{background:#78e6c6;color:#10212c;border-radius:14px;max-width:320px;padding:8px;text-decoration:none}</style>
        <h2>ورود به اپ اختصاصی</h2><a id="go">باز کردن Seyyed Preview</a>
        <p>اگر اپ باز نشد، ممکن است نصب نباشد یا مرورگر اجازهٔ باز شدن ندهد. دکمهٔ بالا را بزنید یا نسخهٔ آزمایشی را نصب کنید.</p>
        <p>اگر بیش از ۵ دقیقه گذشته، از «سرویس‌های من» و «مدیریت ورود به اپ» لینک تازه بگیرید.</p>
        <a href="https://t.me/seyyedwithdettestbot?start=apk">دریافت فایل اندروید از ربات</a>
        <script>
        const key=location.hash.slice(1);
        history.replaceState(null,'',location.pathname);
        const go=document.getElementById('go');
        if(/^[A-Za-z0-9_-]{43}$/.test(key)){
          go.href='intent://auth/login#'+key+'#Intent;scheme=seyyedpreview;package=com.seyyedvpn.client.preview;end';
          location.href=go.href;
        }else go.textContent='از ربات لینک ورود جدید بگیرید';
        </script></html>""",headers={"Cache-Control":"no-store","Referrer-Policy":"no-referrer",
            "X-Frame-Options":"DENY","X-Robots-Tag":"noindex"})
    if path=="/api/v1/shop/telegram/bot" and request.method=="POST":
        import hmac
        if not hmac.compare_digest(request.headers.get("authorization",""),"Bearer "+os.environ["SALES_BRIDGE_KEY"]):
            return JSONResponse({},403)
        payload=await request.json()
        if payload.get("action") in ("plan","deliver") and "gb" in payload:
            name=payload.get("service","")
            gb=float(payload["gb"])
            days=int(payload["days"])
            if not name.startswith("demo_") or not 0<gb<=100000 or not 0<days<=3650:
                return JSONResponse({},400)
            with core.get_db() as db:
                db.execute("INSERT OR IGNORE INTO demo_plans VALUES (?,?,?)",(name,gb,int(time.time())+86400*days))
            if payload["action"]=="plan":
                return JSONResponse({"ok":True})
    if path=="/return":
        return HTMLResponse("""<!doctype html><html dir=rtl lang=fa><meta name=viewport content="width=device-width,initial-scale=1">
        <body style="background:#10141c;color:white;text-align:center;padding:20vh 20px;font:18px Tahoma">
        <h3>به برنامه برگردید</h3><a style="color:#76e6c6" href="seyyedpreview://auth">باز کردن Seyyed Preview</a>
        <p>اگر برنامه باز نشد، از برنامه‌های اخیر وارد شوید.</p><script>location.href="seyyedpreview://auth"</script></body></html>""")
    if not (path.startswith("/api/v1/shop/") or path in ("/api/v1/auth/login","/api/v1/auth/logout",
            "/api/v1/auth/check-username","/api/v1/client/sync","/api/v1/client/heartbeat")):
        return JSONResponse({},404)
    if path.endswith("/verify-tx") and request.method=="POST":
        code=path.split("/")[-2]
        payload=await request.json()
        with core.get_db() as db:
            row=db.execute("SELECT * FROM shop_orders WHERE order_code=? AND device_id=? AND expires_at>?",
                (code,payload.get("device_id",""),time.time())).fetchone()
            if not row:
                return JSONResponse({},404)
            if row["status"]=="pending":
                core._request_payment_review(dict(row),row["device_id"])
                asyncio.create_task(approve(row["id"]))
        return JSONResponse({"ok":True,"status":row["status"],"message":"پرداخت شبیه‌سازی شده؛ هیچ وجهی واریز نکنید."})
    response=await call_next(request)
    if path.startswith("/api/v1/shop/orders") and response.status_code==200:
        import json
        data=json.loads(b"".join([part async for part in response.body_iterator]))
        order=data.get("order",data)
        if order.get("payment_method")=="bep20":
            order["bep20_wallet"]="TEST-ONLY-DO-NOT-SEND"
        if order.get("payment_method")=="card":
            order["card_number"]="TEST"
        return JSONResponse(data,headers={"Cache-Control":"no-store"})
    response.headers["Cache-Control"]="private, no-store"
    return response

