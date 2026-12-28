import asyncio
import os
import time
from unittest.mock import patch,AsyncMock
from test_payment_review import ReviewTests
from fastapi import HTTPException
from shop_identity import BotAction,Identity,redeem

class IdentityTests(ReviewTests):
    async def asyncSetUp(self):
        await super().asyncSetUp()
        env=patch.dict(os.environ,SALES_BRIDGE_KEY='x'*40,SALES_BOT_NAME='sandbox_bot')
        env.start()
        self.addCleanup(env.stop)
        self.api.pg.get_user=AsyncMock(side_effect=lambda n: {"username":n,"subscription_url":"/sub/demo"})
        self.routes={r.path.split("/")[-1]:r.endpoint for r in self.api.app.routes if "/shop/telegram/" in r.path}
        self.device='test-device'
        self.uid=424242

    async def bot(self,action,uid=None,**kw):
        return await self.routes["bot"](BotAction(action=action,uid=uid or self.uid,**kw),"Bearer "+'x'*40)

    def start(self,purpose="verify"):
        res=self.routes["start"](Identity(device_id=self.device,action=purpose))
        return Identity(device_id=self.device,**res)

    async def order(self,method,proof=""):
        return await self.api.client_create_shop_order(self.api.ShopCreateOrderReq(order_type="new_account",
            desired_username="sample",desired_password="test-only",device_id=self.device,telegram_proof=proof,
            payment_method=method,plan_id=self.plan),None,None,self.device)

    async def test_card(self):
        with self.assertRaises(HTTPException):
            await self.order("card")
        session=self.start()
        self.assertFalse(self.routes["status"](session)["verified"])
        await self.bot("approve",ticket=session.ticket)
        with self.assertRaises(HTTPException):
            await self.bot("approve",ticket=session.ticket)
        self.assertTrue(self.routes["status"](session)["verified"])
        self.assertTrue((await self.order("card",session.proof))["ok"])
        self.device='other-device'
        with self.assertRaises(HTTPException):
            await self.order("card",session.proof)
        self.api.notify_admins_fcm.assert_not_called()

    async def test_crypto(self):
        self.assertTrue((await self.order("bep20"))["ok"])

    async def test_lifecycle(self):
        for i in [1,2]:
            args=dict(service="demo_"+str(i),invoice=str(i),name="testuser")
            account=await self.bot("deliver",**args)
            self.assertEqual(account["username"],"testuser" if i==1 else "testuser2")
            self.assertTrue((await self.bot("deliver",**args))["already"])
        aid=(await self.bot("list"))["services"][0]["id"]
        with self.assertRaises(HTTPException):
            await self.bot("rename",uid=77,account=aid,name="new")
        await self.bot("rename",account=aid,name="renamed")
        session=self.start("login")
        with self.assertRaises(HTTPException):
            await self.bot("approve",uid=77,ticket=session.ticket,account=aid)
        await self.bot("approve",ticket=session.ticket,account=aid)
        token=self.routes["status"](session)["login"]
        with self.api.get_db() as db:
            self.assertEqual(redeem(db,token,self.device)["app_username"],"renamed")
            with self.assertRaises(HTTPException): redeem(db,token,self.device)
        await self.bot("reset",account=aid)

    async def test_expired(self):
        session=self.start()
        with self.api.get_db() as db: db.execute("UPDATE sales_tickets SET expires=0")
        with self.assertRaises(HTTPException): await self.bot("approve",ticket=session.ticket)

    async def test_reminders(self):
        import shop_identity
        await self.bot("deliver",service="demo_reminder",invoice="888",name="aUser")
        aid=(await self.bot("list"))["services"][0]["id"]
        summary=dict(expire=int(time.time())+600,data_limit=100,used_traffic=97)
        with self.api.get_db() as db:
            for _ in range(2): shop_identity.usage_events(db,aid,summary)
        self.assertEqual(len((await self.bot("events"))["events"]),2)
        await self.bot("quiet")
        self.assertFalse((await self.bot("events"))["events"])

    async def test_checkout_handoff(self):
        name="chosen_12"
        self.assertTrue((await self.bot("reserve",name=name))["ok"])
        self.assertFalse((await self.bot("reserve",uid=51,name=name))["ok"])
        args=dict(service="demo_44",name=name,invoice="abc",chosen_hash=self.api.hash_password("example-only"))
        with self.assertRaises(HTTPException): await self.bot("deliver",uid=51,**args)
        result=await self.bot("deliver",**args)
        self.assertNotIn("password",result)
        self.assertFalse((await self.bot("reserve",name=name))["ok"])
        aid=result["account"]
        with self.assertRaises(HTTPException): await self.bot("handoff",uid=51,account=aid)
        first=(await self.bot("handoff",account=aid))["ticket"]
        token=(await self.bot("handoff",account=aid))["ticket"]
        with self.api.get_db() as db:
            with self.assertRaises(HTTPException): redeem(db,first,self.device)
            db.rollback()
            acc=redeem(db,token,self.device)
            self.assertEqual(acc["app_username"],name)
            self.assertTrue(self.api.verify_password("example-only",acc["password_hash"]))
            with self.assertRaises(HTTPException): redeem(db,token,self.device)

    async def test_cancel_and_expiry(self):
        self.assertTrue((await self.bot("reserve",name="demo_a"))["ok"])
        await self.bot("release")
        self.assertFalse((await self.bot("ready",name="demo_a"))["ok"])
        self.assertTrue((await self.bot("reserve",uid=51,name="demo_a"))["ok"])
        with self.api.get_db() as db:
            db.execute("UPDATE sales_names SET expires=0")
        self.assertTrue((await self.bot("reserve",name="demo_a"))["ok"])
        result=await self.bot("deliver",service="demo_45",name="demo_a",invoice="i45",
                              chosen_hash=self.api.hash_password("example-only"))
        ticket=(await self.bot("handoff",account=result["account"]))["ticket"]
        with self.api.get_db() as db:
            db.execute("UPDATE sales_tickets SET expires=0")
        with self.api.get_db() as db:
            with self.assertRaises(HTTPException): redeem(db,ticket,self.device)

    async def test_device_visibility(self):
        await self.bot("deliver",service="demo_phone",invoice="780",name="Owner")
        aid=(await self.bot("list"))["services"][0]["id"]
        self.assertEqual((await self.bot("devices",account=aid))["devices"],[])
        with self.api.get_db() as db:
            for idx in range(2):
                db.execute("""INSERT INTO devices(account_id,device_id,session_token,platform,device_model,
                   os_version,last_seen_at) VALUES (?,?,?,'android','Oneplus15+(PLK110)','Android+17+(SDK+37)',?)""",
                   (aid,'hardware'+str(idx),'secret'+str(idx),100+idx))
        data=await self.bot("devices",invoice="780")
        self.assertEqual(data,await self.bot("devices",account=aid))
        first,second=data["devices"]
        self.assertEqual(first["model"],"OnePlus 15 (PLK110)")
        self.assertEqual(first["os"],"Android 17")
        self.assertNotEqual(first["label"],second["label"])
        self.assertNotIn("secret",str(data))
        self.assertNotIn("hardware",str(data))
        for request in (dict(account=aid),dict(invoice="780")):
            with self.assertRaises(HTTPException):
                await self.bot("devices",uid=888,**request)

    async def test_rescue(self):
        from types import SimpleNamespace
        api=self.api
        api.pg.create_shop_user=AsyncMock(return_value={"status":"active"})
        api.pg.get_user=AsyncMock(return_value={"status":"active"})
        api.pg.fetch_links_for_pg_user=AsyncMock(return_value=["vless://test"])
        for _ in range(2):
            await self.routes["rescue"](Identity(device_id=self.device),SimpleNamespace(client=SimpleNamespace(host="192.0.2.1")))
        api.pg.create_shop_user.assert_awaited_once()
        self.assertEqual(api.pg.create_shop_user.call_args.args[1]*1024,500)

    async def create(self,method="card"):
        session=self.start()
        await self.bot("approve",ticket=session.ticket)
        self.routes["status"](session)
        return (await self.order(method,session.proof))["order"]["order_code"]

    async def verify(self,code):
        await self.api.client_verify_shop_order_tx(code,self.api.ShopVerifyTxReq(device_id=self.device),self.device)
        await asyncio.sleep(0)

