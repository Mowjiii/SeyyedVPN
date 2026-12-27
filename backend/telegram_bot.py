"""
Async Telegram Admin Bot for SeyyedVPN receipt review & order management.

Uses pure httpx against the Telegram Bot API (zero extra dependencies).
All bot commands and inline button callbacks are strictly restricted to
the configured admin_chat_id.
"""

from __future__ import annotations

import asyncio
import html
import os
from pathlib import Path
from typing import Any, Awaitable, Callable, Optional

import httpx


def _tg_url(token: str, method: str) -> str:
    return f"https://api.telegram.org/bot{token}/{method}"


def format_order_caption(order: dict[str, Any]) -> str:
    oid = order.get("id", 0)
    code = html.escape(str(order.get("order_code") or ""))
    otype = str(order.get("order_type") or "renew")
    type_fa = "🆕 خرید اکانت جدید" if otype == "new_account" else "🔄 تمدید اشتراک"
    uname = html.escape(str(
        order.get("desired_username") if otype == "new_account"
        else (order.get("linked_username") or f"#{order.get('account_id')}")
    ))
    plan_fa = html.escape(str(order.get("plan_name_fa") or ""))
    exact_toman = int(order.get("exact_toman") or 0)
    exact_rial = exact_toman * 10
    method = str(order.get("payment_method") or "card")
    amt_line = (
        f"<code>{float(order.get('exact_usdt') or 0):.3f} USDT (BEP20)</code>"
        if method == "bep20"
        else f"<b>{exact_rial:,} ریال</b> ({exact_toman:,} تومان)"
    )

    is_trusted = bool(order.get("is_renewal_trusted"))
    trust_fa = "🟢 کاربر تمدیدی (سابقه خرید موفق)" if is_trusted else "🟡 کاربر جدید (خرید اول)"

    plat = html.escape(str(order.get("client_platform") or "نامشخص"))
    dev_id = html.escape(str(order.get("device_id") or "ثبت نشده")[:28])
    trk = html.escape(str(order.get("receipt_tracking_code") or "نامشخص"))
    note = html.escape(str(order.get("receipt_note") or "")[:180])

    verdict = str(order.get("receipt_ocr_verdict") or "")
    ocr_sum = html.escape(str(order.get("receipt_ocr_summary") or "")[:240])
    verdict_badge = {
        "verified": "✅ تایید اولیه هوشمند",
        "suspicious": "⚠️ مشکوک / نیاز به بررسی دقیق",
        "duplicate": "⛔ رسید تکراری (رد خودکار)",
        "no_image": "📝 بدون تصویر (فقط متن)",
    }.get(verdict, "⏳ در انتظار بررسی")

    temp_st = str(order.get("temp_status") or "")
    temp_fa = {
        "active": "⚡ فعال (۵۰۰ مگ / ۱ روز)",
        "revoked": "❌ لغو و مسدود شده",
        "converted": "✅ تبدیل به اشتراک اصلی",
        "denied_duplicate": "⛔ رد شده (تکراری)",
        "denied_ocr": "⚠️ مسدود تا تایید دستی",
        "denied_device": "📵 قفل دستگاه تمدید",
        "denied_limit": "⛔ سقف سرویس موقت پر شده",
        "denied_blocked": "🚫 مسدود (رسید فیک)",
    }.get(temp_st, "⏱ پس از ۵ دقیقه (اگر تایید نشود و OCR معتبر باشد)")

    st = str(order.get("status") or "pending")
    st_badge = {
        "pending": "🟡 در انتظار تایید ادمین",
        "paid": "✅ تایید و شارژ شده",
        "rejected": "❌ رد شده",
        "expired": "⌛ منقضی",
    }.get(st, st)
    if order.get("is_fake_receipt"):
        st_badge = "🚫 رسید فیک — کاربر بن کامل شد"

    lines = [
        f"🧾 <b>رسید پرداخت جدید</b> | <code>{code}</code>",
        f"📌 وضعیت: {st_badge}",
        f"📦 نوع: {type_fa}",
        f"👤 کاربر: <code>{uname}</code>",
        f"🛡 سطح اعتماد: {trust_fa}",
        f"💎 پلن: {plan_fa}",
        f"💰 مبلغ فاکتور: {amt_line}",
        f"📱 پلتفرم: <code>{plat}</code> | دستگاه: <code>{dev_id}</code>",
        f"🔢 کد پیگیری: <code>{trk}</code>",
    ]
    if note:
        lines.append(f"📝 یادداشت: {note}")
    lines.append(f"🤖 بررسی هوشمند: {verdict_badge}")
    if ocr_sum:
        lines.append(f"<i>{ocr_sum}</i>")
    lines.append(f"⏳ سرویس موقت: {temp_fa}")
    lines.append(f"<i>ID داخلی: #{oid}</i>")
    return "\n".join(lines)


def build_order_keyboard(order_id: int, status: str) -> dict[str, Any]:
    if status != "pending":
        return {"inline_keyboard": []}
    return {
        "inline_keyboard": [
            [
                {"text": "✅ تایید و فعال‌سازی", "callback_data": f"ord_approve:{order_id}"},
                {"text": "❌ رد رسید", "callback_data": f"ord_reject:{order_id}"},
            ],
            [
                {"text": "🚫 رسید فیک (بن کامل کاربر + دستگاه)", "callback_data": f"ord_fake:{order_id}"},
            ],
        ]
    }


class SeyyedAdminTelegramBot:
    def __init__(
        self,
        get_config_fn: Callable[[], tuple[str, str]],
        get_order_fn: Callable[[int], Optional[dict[str, Any]]],
        get_pending_orders_fn: Callable[[], list[dict[str, Any]]],
        get_stats_fn: Callable[[], dict[str, Any]],
        approve_fn: Callable[[int, str], Awaitable[dict[str, Any]]],
        reject_fn: Callable[[int, str], Awaitable[dict[str, Any]]],
        fake_ban_fn: Callable[[int, str], Awaitable[dict[str, Any]]],
        unban_fn: Callable[[str], Awaitable[dict[str, Any]]],
        save_msg_id_fn: Callable[..., None],
        receipts_dir: Path,
    ):
        self._get_config = get_config_fn
        self._get_order = get_order_fn
        self._get_pending_orders = get_pending_orders_fn
        self._get_stats = get_stats_fn
        self._approve = approve_fn
        self._reject = reject_fn
        self._fake_ban = fake_ban_fn
        self._unban = unban_fn
        self._save_msg_id = save_msg_id_fn
        self._receipts_dir = receipts_dir
        self._offset = 0
        self._running = False
        self._order_locks: dict[int, asyncio.Lock] = {}
        self._notified_orders: set[int] = set()

    def _lock_for(self, order_id: int) -> asyncio.Lock:
        lk = self._order_locks.get(order_id)
        if lk is None:
            lk = asyncio.Lock()
            self._order_locks[order_id] = lk
        return lk

    def _creds(self) -> tuple[str, list[str]]:
        env_tok = os.environ.get("SEYYED_TG_BOT_TOKEN", "").strip()
        env_chat = os.environ.get("SEYYED_TG_ADMIN_CHAT_ID", "").strip()
        if not env_tok or not env_chat:
            db_tok, db_chat = self._get_config()
            tok = (env_tok or db_tok).strip()
            raw_chats = (env_chat or db_chat).strip()
        else:
            tok = env_tok
            raw_chats = env_chat
        chat_ids: list[str] = []
        for part in raw_chats.replace(";", ",").replace(" ", ",").split(","):
            cid = part.strip()
            if cid and cid not in chat_ids:
                chat_ids.append(cid)
        return tok, chat_ids

    async def send_text(self, text: str, reply_markup: Optional[dict] = None, target_chat_id: str = "") -> int:
        tok, chat_ids = self._creds()
        if not tok or not chat_ids:
            return 0
        targets = [target_chat_id] if target_chat_id else chat_ids
        first_msg_id = 0
        for cid in targets:
            payload: dict[str, Any] = {
                "chat_id": cid,
                "text": text,
                "parse_mode": "HTML",
                "disable_web_page_preview": True,
            }
            if reply_markup is not None:
                payload["reply_markup"] = reply_markup
            try:
                async with httpx.AsyncClient(timeout=15.0) as client:
                    r = await client.post(_tg_url(tok, "sendMessage"), json=payload)
                    if r.status_code == 200:
                        mid = int((r.json().get("result") or {}).get("message_id") or 0)
                        if first_msg_id == 0 and mid > 0:
                            first_msg_id = mid
            except Exception as exc:
                print(f"[TGBOT] sendMessage({cid}) error: {exc}", flush=True)
        return first_msg_id

    async def notify_order_receipt(self, order_id: int, target_chat_id: str = "", force_resend: bool = False) -> int:
        tok, chat_ids = self._creds()
        if not tok or not chat_ids:
            return 0
        oid = int(order_id)
        async with self._lock_for(oid):
            order = self._get_order(oid)
            if not order:
                return 0
            # Strict single-send guard: never send duplicate receipt messages for the same order!
            if not target_chat_id and not force_resend:
                prev_mid = int(order.get("tg_admin_message_id") or 0)
                prev_json = str(order.get("tg_admin_messages_json") or "").strip()
                if oid in self._notified_orders or prev_mid > 0 or (prev_json and prev_json != "{}"):
                    return prev_mid

            caption = format_order_caption(order)
            kb = build_order_keyboard(oid, str(order.get("status") or "pending"))
            rcpt_file = str(order.get("receipt_file") or "").strip()
            targets = [target_chat_id] if target_chat_id else chat_ids
            raw_photo: Optional[bytes] = None
            photo_name = ""
            photo_mime = "image/jpeg"
            if rcpt_file:
                fpath = self._receipts_dir / Path(rcpt_file).name
                if fpath.exists():
                    try:
                        raw_photo = fpath.read_bytes()
                        photo_name = fpath.name
                        photo_mime = "image/png" if fpath.suffix.lower() == ".png" else "image/jpeg"
                    except Exception:
                        raw_photo = None

            import json as _json
            sent_map: dict[str, int] = {}
            try:
                old_m = _json.loads(str(order.get("tg_admin_messages_json") or "{}"))
                if isinstance(old_m, dict):
                    for k, v in old_m.items():
                        if str(v).isdigit():
                            sent_map[str(k)] = int(v)
            except Exception:
                pass

            first_msg_id = 0
            for cid in targets:
                msg_id = 0
                if raw_photo:
                    try:
                        data = {
                            "chat_id": cid,
                            "caption": caption[:1024],
                            "parse_mode": "HTML",
                            "reply_markup": _json.dumps(kb, ensure_ascii=False),
                        }
                        async with httpx.AsyncClient(timeout=25.0) as client:
                            r = await client.post(
                                _tg_url(tok, "sendPhoto"),
                                data=data,
                                files={"photo": (photo_name, raw_photo, photo_mime)},
                            )
                            if r.status_code == 200:
                                msg_id = int((r.json().get("result") or {}).get("message_id") or 0)
                    except Exception as exc:
                        print(f"[TGBOT] sendPhoto({cid}) error: {exc}", flush=True)

                if msg_id == 0:
                    msg_id = await self.send_text(caption, reply_markup=kb, target_chat_id=cid)

                if msg_id > 0:
                    sent_map[str(cid)] = msg_id
                    if first_msg_id == 0:
                        first_msg_id = msg_id

            if first_msg_id > 0:
                if not target_chat_id:
                    self._notified_orders.add(oid)
                try:
                    self._save_msg_id(oid, first_msg_id, sent_map)
                except TypeError:
                    try:
                        self._save_msg_id(oid, first_msg_id)
                    except Exception:
                        pass
                except Exception:
                    pass
            return first_msg_id

    async def sync_order_message(self, order_id: int, suffix_note: str = "", specific_chat_id: str = "", specific_msg_id: int = 0) -> None:
        tok, chat_ids = self._creds()
        if not tok or not chat_ids:
            return
        order = self._get_order(int(order_id))
        if not order:
            return
        caption = format_order_caption(order)
        if suffix_note:
            caption += f"\n\n{suffix_note}"
        kb = build_order_keyboard(int(order_id), str(order.get("status") or "pending"))

        import json as _json
        targets: list[tuple[str, int]] = []
        seen_pairs: set[tuple[str, int]] = set()
        try:
            stored_map = _json.loads(str(order.get("tg_admin_messages_json") or "{}"))
            if isinstance(stored_map, dict):
                for k, v in stored_map.items():
                    if str(v).isdigit() and int(v) > 0:
                        pair = (str(k), int(v))
                        if pair not in seen_pairs:
                            seen_pairs.add(pair)
                            targets.append(pair)
        except Exception:
            pass

        if specific_chat_id and specific_msg_id > 0:
            pair = (str(specific_chat_id), int(specific_msg_id))
            if pair not in seen_pairs:
                seen_pairs.add(pair)
                targets.append(pair)

        legacy_mid = int(order.get("tg_admin_message_id") or 0)
        if not targets and legacy_mid > 0:
            targets.append((chat_ids[0], legacy_mid))

        async with httpx.AsyncClient(timeout=15.0) as client:
            for edit_chat, edit_mid in targets:
                try:
                    if order.get("receipt_file"):
                        r = await client.post(
                            _tg_url(tok, "editMessageCaption"),
                            json={
                                "chat_id": edit_chat,
                                "message_id": edit_mid,
                                "caption": caption[:1024],
                                "parse_mode": "HTML",
                                "reply_markup": kb,
                            },
                        )
                        if r.status_code == 200:
                            continue
                    await client.post(
                        _tg_url(tok, "editMessageText"),
                        json={
                            "chat_id": edit_chat,
                            "message_id": edit_mid,
                            "text": caption[:4000],
                            "parse_mode": "HTML",
                            "reply_markup": kb,
                        },
                    )
                except Exception as exc:
                    print(f"[TGBOT] sync_order_message({edit_chat},{edit_mid}) error: {exc}", flush=True)

    async def _answer_cb(self, tok: str, cb_id: str, text: str, show_alert: bool = False) -> None:
        try:
            async with httpx.AsyncClient(timeout=10.0) as client:
                await client.post(
                    _tg_url(tok, "answerCallbackQuery"),
                    json={"callback_query_id": cb_id, "text": text[:190], "show_alert": show_alert},
                )
        except Exception:
            pass

    async def _handle_callback(self, tok: str, admin_chat_ids: list[str], cb: dict[str, Any]) -> None:
        cb_id = str(cb.get("id") or "")
        from_id = str((cb.get("from") or {}).get("id") or "")
        msg_obj = cb.get("message") or {}
        msg_chat_id = str((msg_obj.get("chat") or {}).get("id") or "")
        msg_id = int(msg_obj.get("message_id") or 0)
        if from_id not in admin_chat_ids and msg_chat_id not in admin_chat_ids:
            await self._answer_cb(tok, cb_id, "⛔ دسترسی غیرمجاز", show_alert=True)
            return

        data = str(cb.get("data") or "")
        if ":" not in data:
            await self._answer_cb(tok, cb_id, "دستور نامعتبر")
            return
        action, raw_id = data.split(":", 1)
        if not raw_id.isdigit():
            await self._answer_cb(tok, cb_id, "شناسه سفارش نامعتبر")
            return
        order_id = int(raw_id)

        async with self._lock_for(order_id):
            cur_ord = self._get_order(order_id)
            if not cur_ord:
                await self._answer_cb(tok, cb_id, "سفارش پیدا نشد", show_alert=True)
                return
            cur_st = str(cur_ord.get("status") or "pending")
            if cur_st == "paid":
                await self._answer_cb(tok, cb_id, "ℹ️ این سفارش قبلاً تایید و شارژ شده است.", show_alert=True)
                await self.sync_order_message(order_id, "✅ <b>این سفارش قبلاً تایید شده است</b>", specific_chat_id=msg_chat_id, specific_msg_id=msg_id)
                return
            if cur_st == "rejected":
                await self._answer_cb(tok, cb_id, "ℹ️ این سفارش قبلاً رد شده است.", show_alert=True)
                await self.sync_order_message(order_id, "❌ <b>این سفارش قبلاً رد شده است</b>", specific_chat_id=msg_chat_id, specific_msg_id=msg_id)
                return

            try:
                if action == "ord_approve":
                    res = await self._approve(order_id, "telegram_admin")
                    if isinstance(res, dict) and res.get("already_paid"):
                        await self._answer_cb(tok, cb_id, "ℹ️ این سفارش قبلاً تایید شده بود.", show_alert=True)
                    else:
                        await self._answer_cb(tok, cb_id, "✅ سفارش تایید و فعال شد!", show_alert=True)
                    await self.sync_order_message(order_id, "✅ <b>تاییدشده توسط ادمین از طریق ربات تلگرام</b>", specific_chat_id=msg_chat_id, specific_msg_id=msg_id)
                elif action == "ord_reject":
                    await self._reject(order_id, "رد توسط ادمین از تلگرام")
                    await self._answer_cb(tok, cb_id, "❌ رسید رد و سرویس موقت قطع/مسدود شد.", show_alert=True)
                    await self.sync_order_message(order_id, "❌ <b>رد شده — سرویس موقت قطع و مسدود شد</b>", specific_chat_id=msg_chat_id, specific_msg_id=msg_id)
                elif action == "ord_fake":
                    await self._fake_ban(order_id, "ارسال رسید جعلی (فیک)")
                    await self._answer_cb(tok, cb_id, "🚫 رسید فیک ثبت شد و کاربر + دستگاه کامل بن شدند!", show_alert=True)
                    await self.sync_order_message(order_id, "🚫 <b>رسید فیک — دسترسی اکانت و دستگاه برای همیشه مسدود شد</b>", specific_chat_id=msg_chat_id, specific_msg_id=msg_id)
                else:
                    await self._answer_cb(tok, cb_id, "عملیات ناشناخته")
            except Exception as exc:
                err_msg = str(getattr(exc, "detail", exc))[:160]
                await self._answer_cb(tok, cb_id, f"⚠️ خطا: {err_msg}", show_alert=True)

    async def _handle_message(self, admin_chat_ids: list[str], msg: dict[str, Any]) -> None:
        chat_id = str((msg.get("chat") or {}).get("id") or "")
        from_id = str((msg.get("from") or {}).get("id") or "")
        if chat_id not in admin_chat_ids and from_id not in admin_chat_ids:
            return
        reply_to = chat_id or from_id
        text = str(msg.get("text") or "").strip()
        if not text.startswith("/"):
            return
        parts = text.split(maxsplit=1)
        cmd = parts[0].split("@")[0].lower()
        arg = parts[1].strip() if len(parts) > 1 else ""

        if cmd in ("/start", "/help"):
            await self.send_text(
                "🤖 <b>ربات مدیریت رسیدهای SeyyedVPN فعال است.</b>\n\n"
                "دستورات مجاز:\n"
                "• /pending — نمایش سفارش‌های در انتظار تایید\n"
                "• /stats — آمار سریع سفارش‌ها و سرویس‌های موقت\n"
                "• /unban <code>username</code> — رفع مسدودیت کامل یک کاربر\n"
                "• /check — تست زنده اتصال ربات به بک‌اند",
                target_chat_id=reply_to,
            )
        elif cmd == "/check":
            await self.send_text("✅ اتصال ربات تلگرام به سرور SeyyedVPN برقرار است.", target_chat_id=reply_to)
        elif cmd == "/stats":
            st = self._get_stats()
            await self.send_text(
                "📊 <b>آمار سیستم خرید و رسیدها</b>\n\n"
                f"🟡 در انتظار بررسی: <b>{st.get('pending', 0)}</b>\n"
                f"⚡ سرویس موقت فعال (۵۰۰ مگ): <b>{st.get('temp_active', 0)}</b>\n"
                f"✅ تاییدشده امروز: <b>{st.get('paid_today', 0)}</b>\n"
                f"❌ ردشده: <b>{st.get('rejected', 0)}</b>\n"
                f"🚫 بن‌شده (رسید فیک): <b>{st.get('banned_accounts', 0)}</b> اکانت | <b>{st.get('banned_devices', 0)}</b> دستگاه",
                target_chat_id=reply_to,
            )
        elif cmd == "/pending":
            pend = self._get_pending_orders()
            if not pend:
                await self.send_text("✨ هیچ سفارشی در انتظار تایید وجود ندارد.", target_chat_id=reply_to)
                return
            await self.send_text(f"📋 <b>{len(pend)} سفارش در انتظار بررسی:</b>", target_chat_id=reply_to)
            for o in pend[:10]:
                await self.notify_order_receipt(int(o["id"]), target_chat_id=reply_to)
        elif cmd == "/unban":
            if not arg:
                await self.send_text("استفاده صحیح:\n<code>/unban username</code>", target_chat_id=reply_to)
                return
            try:
                res = await self._unban(arg)
                await self.send_text(f"✅ مسدودیت کاربر <code>{html.escape(arg)}</code> برداشته شد.\n{html.escape(str(res.get('message') or ''))}", target_chat_id=reply_to)
            except Exception as exc:
                await self.send_text(f"⚠️ خطا در رفع مسدودیت: {html.escape(str(getattr(exc, 'detail', exc)))}", target_chat_id=reply_to)

    async def run_polling_forever(self) -> None:
        self._running = True
        print("[TGBOT] Polling loop started.", flush=True)
        while self._running:
            tok, admin_chat_ids = self._creds()
            if not tok or not admin_chat_ids:
                await asyncio.sleep(10)
                continue
            try:
                async with httpx.AsyncClient(timeout=35.0) as client:
                    r = await client.get(
                        _tg_url(tok, "getUpdates"),
                        params={"offset": self._offset, "timeout": 25, "allowed_updates": '["message","callback_query"]'},
                    )
                    if r.status_code != 200:
                        await asyncio.sleep(5)
                        continue
                    data = r.json()
                    for upd in data.get("result") or []:
                        upd_id = int(upd.get("update_id") or 0)
                        if upd_id >= self._offset:
                            self._offset = upd_id + 1
                        if "callback_query" in upd:
                            asyncio.create_task(self._handle_callback(tok, admin_chat_ids, upd["callback_query"]))
                        elif "message" in upd:
                            asyncio.create_task(self._handle_message(admin_chat_ids, upd["message"]))
            except asyncio.CancelledError:
                break
            except Exception as exc:
                print(f"[TGBOT] poll error: {exc}", flush=True)
                await asyncio.sleep(5)
