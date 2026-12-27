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
        return dict(username=name,status="active",subscription_url="https://example.invalid/"+name,
            data_limit=2**30,used_traffic=0,expire=int(time.time())+86400)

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

