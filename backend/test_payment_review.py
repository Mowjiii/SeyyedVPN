import asyncio
import gc
import importlib.util
import shutil
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import AsyncMock, Mock


class ReviewTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.addCleanup(gc.collect)
        shutil.copy(Path(__file__).with_name("shop_identity.py"), tmp.name)
        path = shutil.copy(Path(__file__).with_name("app.py"), tmp.name)
        spec = importlib.util.spec_from_file_location("review_backend", path)
        self.api = api = importlib.util.module_from_spec(spec)
        sys.modules[spec.name] = api
        self.addCleanup(sys.modules.pop, spec.name)
        spec.loader.exec_module(api)
        original_connect = api.get_db
        def tracked_connect():
            connection = original_connect()
            self.addCleanup(connection.close)
            return connection
        api.get_db = tracked_connect
        api.init_db()
        api.verify_admin_header = Mock()
        api.notify_admins_fcm = AsyncMock()
        api.poll_bep20_pending_orders = AsyncMock()
        api._refresh_nobitex_rate_bg = Mock()
        with api.get_db() as db:
            api._ensure_default_shop_plans(db)
            api._set_shop_cfg_kv(db, "shop_enabled", "1")
            api._set_shop_cfg_kv(db, "card_number", "1234567890123456")
            api._set_shop_cfg_kv(db, "bep20_wallet", "0x" + "1"*40)
            self.plan = db.execute("SELECT id FROM shop_plans WHERE is_enabled=1").fetchone()[0]

    async def create(self, method="card"):
        api = self.api
        req = api.ShopCreateOrderReq(order_type="new_account", desired_username="demo",
            desired_password="test_only", device_id="demo", payment_method=method, plan_id=self.plan)
        result = await api.client_create_shop_order(req, None, None, "demo")
        await asyncio.sleep(0)
        api.notify_admins_fcm.assert_not_called()
        self.assertFalse(api.admin_shop_overview(None)["orders"])
        self.assertFalse(api._get_pending_orders_for_tg())
        return result["order"]["order_code"]

    async def verify(self, code):
        api = self.api
        await api.client_verify_shop_order_tx(code, api.ShopVerifyTxReq(device_id="demo"), "demo")
        await asyncio.sleep(0)

    async def check_flow(self, method):
        api = self.api
        code = await self.create(method)
        await self.verify(code)
        await self.verify(code)
        api.notify_admins_fcm.assert_awaited_once()
        self.assertEqual(api._get_shop_stats_for_tg()["pending"], 1)
        self.assertEqual(len(api._get_pending_orders_for_tg()), 1)
        order, = api.admin_shop_overview(None)["orders"]
        self.assertEqual(order["status"], "pending")
        self.assertEqual(order["receipt_submitted_at"], 0)

    async def test_card(self):
        await self.check_flow("card")

    async def test_crypto(self):
        await self.check_flow("bep20")

    async def test_wrong_device(self):
        code = await self.create()
        api = self.api
        res = await api.client_verify_shop_order_tx(code, api.ShopVerifyTxReq(device_id="other"), "other")
        self.assertTrue(res["device_mismatch"])
        api.notify_admins_fcm.assert_not_called()
        self.assertFalse(api.admin_shop_overview(None)["orders"])

    async def test_rejected(self):
        code = await self.create()
        with self.api.get_db() as db:
            db.execute("UPDATE shop_orders SET status='rejected'")
        await self.verify(code)
        self.api.notify_admins_fcm.assert_not_called()

    async def test_paid(self):
        code = await self.create()
        with self.api.get_db() as db:
            db.execute("UPDATE shop_orders SET status='paid'")
        await self.verify(code)
        self.api.notify_admins_fcm.assert_not_called()


if __name__ == "__main__":
    unittest.main()
