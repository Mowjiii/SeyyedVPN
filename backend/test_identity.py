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

