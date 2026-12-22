"""
Smart receipt verification & anti-fake engine for SeyyedVPN.

Provides:
- Exact SHA-256 hash + perceptual dHash duplicate detection (via Pillow if available)
- Persian/Arabic digit normalization
- Tracking code (کد پیگیری / شماره مرجع / ارجاع) extraction
- Exact pure-Python Gregorian -> Jalali (Shamsi) conversion (Asia/Tehran)
- Optional AI Vision verification (Gemini / OpenAI) + local Tesseract OCR fallback
- Structured verdict: 'verified' | 'suspicious' | 'duplicate' | 'no_image'
"""

from __future__ import annotations

import base64
import hashlib
import io
import json
import os
import re
import shutil
import subprocess
import tempfile
from dataclasses import dataclass, asdict
from datetime import datetime, timezone, timedelta
from typing import Optional

import httpx

TEHRAN_TZ = timezone(timedelta(hours=3, minutes=30))

_DIGIT_MAP = str.maketrans(
    "۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩",
    "01234567890123456789",
)

RECEIPT_KEYWORDS = (
    "موفق", "تراکنش", "واریز", "انتقال", "کارت", "پیگیری", "رهگیری",
    "مرجع", "ارجاع", "مبلغ", "بانک", "مقصد", "مبدا", "مبدأ", "شبا",
    "رسید", "تاریخ", "زمان", "ریال", "تومان", "حساب", "پرداخت", "شاپرک",
    "شتاب", "سپا", "ملت", "صادرات", "تجارت", "ملی", "سامان", "پاسارگاد",
    "بلوبانک", "بلو", "رسالت", "آینده", "پارسیان", "کشاورزی", "رفاه",
    "success", "successful", "transfer", "receipt", "amount", "card", "ref",
    "trace", "rrn", "date", "irr", "toman",
)

JALALI_MONTHS = (
    "", "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
    "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند",
)


def normalize_digits(text: str) -> str:
    return (text or "").translate(_DIGIT_MAP)


def gregorian_to_jalali(gy: int, gm: int, gd: int) -> tuple[int, int, int]:
    g_d_m = [0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334]
    gy2 = gy + 1 if gm > 2 else gy
    days = (
        355666
        + (365 * gy)
        + ((gy2 + 3) // 4)
        - ((gy2 + 99) // 100)
        + ((gy2 + 399) // 400)
        + gd
        + g_d_m[gm - 1]
    )
    jy = -1595 + (33 * (days // 12053))
    days %= 12053
    jy += 4 * (days // 1461)
    days %= 1461
    if days > 365:
        jy += (days - 1) // 365
        days = (days - 1) % 365
    if days < 186:
        jm = 1 + (days // 31)
        jd = 1 + (days % 31)
    else:
        jm = 7 + ((days - 186) // 30)
        jd = 1 + ((days - 186) % 30)
    return jy, jm, jd


def tehran_today() -> tuple[tuple[int, int, int], tuple[int, int, int]]:
    now = datetime.now(TEHRAN_TZ)
    j = gregorian_to_jalali(now.year, now.month, now.day)
    g = (now.year, now.month, now.day)
    return j, g


def compute_sha256(raw: bytes) -> str:
    return hashlib.sha256(raw).hexdigest()


def compute_dhash(raw: bytes) -> str:
    """Computes a 64-bit perceptual difference hash if Pillow is installed."""
    try:
        from PIL import Image
        img = Image.open(io.BytesIO(raw)).convert("L").resize((9, 8))
        px = list(img.getdata())
        bits = []
        for row in range(8):
            base = row * 9
            for col in range(8):
                bits.append("1" if px[base + col] > px[base + col + 1] else "0")
        val = int("".join(bits), 2)
        return f"{val:016x}"
    except Exception:
        return ""


def dhash_distance(h1: str, h2: str) -> int:
    if not h1 or not h2 or len(h1) != 16 or len(h2) != 16:
        return 999
    try:
        return bin(int(h1, 16) ^ int(h2, 16)).count("1")
    except Exception:
        return 999


def extract_tracking_code(text: str) -> str:
    t = normalize_digits(text or "")
    patterns = [
        r"(?:کد\s*پیگیری|شماره\s*پیگیری|پیگیری|رهگیری|شماره\s*مرجع|کد\s*مرجع|کد\s*ارجاع|شماره\s*ارجاع|trace|rrn|ref(?:erence)?)\s*[:#\-]?\s*([0-9]{5,20})",
        r"\b([0-9]{6,18})\b",
    ]
    for idx, pat in enumerate(patterns):
        m = re.search(pat, t, flags=re.IGNORECASE)
        if m:
            cand = m.group(1).strip()
            # On generic fallback, skip card prefixes / obvious dates/years
            if idx == 1 and (cand.startswith("140") and len(cand) == 8):
                continue
            if idx == 1 and len(cand) == 16:
                continue
            return cand
    return ""


def extract_amounts_toman(text: str) -> list[int]:
    """Returns candidate amounts normalized in Toman (handles both Rial & Toman strings)."""
    t = normalize_digits(text or "")
    found: set[int] = set()
    # Explicit Rial / Toman mentions
    for m in re.finditer(r"(\d{1,3}(?:[,،.\s]\d{3})+|\d{4,11})\s*(ریال|ريال|تومان|تومن|irr|rial|toman)", t, re.IGNORECASE):
        raw_num = re.sub(r"[^\d]", "", m.group(1))
        unit = m.group(2).lower()
        if not raw_num or len(raw_num) > 11:
            continue
        val = int(raw_num)
        if unit in ("ریال", "ريال", "irr", "rial"):
            found.add(val // 10)
            found.add(val)
        else:
            found.add(val)
    # Plain formatted currency numbers
    for m in re.finditer(r"(\d{1,3}(?:[,،.]\d{3})+|\d{5,11})", t):
        raw_num = re.sub(r"[^\d]", "", m.group(1))
        if not raw_num or len(raw_num) > 11:
            continue
        val = int(raw_num)
        if val >= 1000:
            found.add(val)
            if val % 10 == 0 and val >= 10000:
                found.add(val // 10)
    return sorted(found)


def check_date_is_today(text: str) -> tuple[bool, str]:
    t = normalize_digits(text or "")
    (jy, jm, jd), (gy, gm, gd) = tehran_today()
    jy2 = jy % 100
    gy2 = gy % 100

    # Numeric Jalali YYYY/MM/DD or YY/MM/DD (with / - .)
    j_pats = [
        rf"{jy}\s*[/\-.\s]\s*0?{jm}\s*[/\-.\s]\s*0?{jd}(?!\d)",
        rf"(?<!\d){jy2:02d}\s*[/\-.]\s*0?{jm}\s*[/\-.]\s*0?{jd}(?!\d)",
        rf"0?{jd}\s+{JALALI_MONTHS[jm]}\s+{jy}",
        rf"0?{jd}\s+{JALALI_MONTHS[jm]}",
    ]
    for pat in j_pats:
        m = re.search(pat, t)
        if m:
            return True, m.group(0).strip()

    # Numeric Gregorian YYYY-MM-DD or YY/MM/DD
    g_pats = [
        rf"{gy}\s*[/\-.]\s*0?{gm}\s*[/\-.]\s*0?{gd}(?!\d)",
        rf"0?{gd}\s*[/\-.]\s*0?{gm}\s*[/\-.]\s*{gy}(?!\d)",
        rf"(?<!\d){gy2:02d}\s*[/\-.]\s*0?{gm}\s*[/\-.]\s*0?{gd}(?!\d)",
    ]
    for pat in g_pats:
        m = re.search(pat, t)
        if m:
            return True, m.group(0).strip()

    # Extract any visible date string for reporting
    any_d = re.search(r"(14\d{2}|20\d{2}|0\d)[/\-.]\d{1,2}[/\-.]\d{1,2}", t)
    return False, (any_d.group(0) if any_d else "")


def check_destination_card(text: str, expected_card: str) -> tuple[bool, str]:
    clean_exp = re.sub(r"[^\d]", "", normalize_digits(expected_card or ""))
    if len(clean_exp) < 4:
        return True, ""
    last4 = clean_exp[-4:]
    first6 = clean_exp[:6] if len(clean_exp) >= 6 else ""
    t = re.sub(r"[\s\-*•xX×]+", "", normalize_digits(text or ""))
    if clean_exp in t:
        return True, last4
    if first6 and first6 in t and last4 in t:
        return True, last4
    if re.search(rf"(?<!\d){re.escape(last4)}(?!\d)", normalize_digits(text or "")):
        return True, last4
    # Fallback: stripped contiguous match for masked cards like 6104****1234
    if last4 in t:
        return True, last4
    return False, ""


def _run_tesseract_ocr(raw: bytes) -> str:
    tess = shutil.which("tesseract")
    if not tess:
        return ""
    suffix = ".png" if raw[:4] == b"\x89PNG" else ".jpg"
    tmp_path = ""
    try:
        with tempfile.NamedTemporaryFile(delete=False, suffix=suffix) as tf:
            tf.write(raw)
            tmp_path = tf.name
        # Detect available languages
        lang = "eng"
        try:
            lp = subprocess.run([tess, "--list-langs"], capture_output=True, text=True, timeout=5)
            langs = lp.stdout.lower()
            if "fas" in langs and "eng" in langs:
                lang = "fas+eng"
            elif "fas" in langs:
                lang = "fas"
        except Exception:
            pass
        res = subprocess.run(
            [tess, tmp_path, "stdout", "-l", lang, "--psm", "6"],
            capture_output=True,
            text=True,
            timeout=18,
            encoding="utf-8",
            errors="ignore",
        )
        return (res.stdout or "").strip()
    except Exception:
        return ""
    finally:
        if tmp_path and os.path.exists(tmp_path):
            try:
                os.unlink(tmp_path)
            except Exception:
                pass


async def _call_gemini_vision(
    raw: bytes,
    api_key: str,
    expected_toman: int,
    expected_card: str,
) -> Optional[dict]:
    mime = "image/png" if raw[:4] == b"\x89PNG" else "image/jpeg"
    (jy, jm, jd), (gy, gm, gd) = tehran_today()
    last4 = re.sub(r"[^\d]", "", normalize_digits(expected_card or ""))[-4:]
    prompt = (
        "Analyze this image strictly as an Iranian bank transfer receipt validator. "
        f"Expected invoice amount: {expected_toman} Toman ({expected_toman * 10} Rial). "
        f"Expected destination card last 4 digits: '{last4}'. "
        f"Today's Tehran date: Jalali {jy}/{jm:02d}/{jd:02d} (Gregorian {gy}-{gm:02d}-{gd:02d}). "
        "Return ONLY valid JSON with keys: "
        "is_bank_receipt (bool), looks_edited_or_fake (bool), amount_toman (int or null), "
        "amount_matches (bool), date_text (string), is_today (bool), "
        "destination_last4 (string), card_matches (bool), tracking_code (string), "
        "confidence (0.0-1.0), reason_fa (short Persian string)."
    )
    url = f"https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key={api_key}"
    payload = {
        "contents": [{
            "parts": [
                {"text": prompt},
                {"inline_data": {"mime_type": mime, "data": base64.b64encode(raw).decode("ascii")}},
            ]
        }],
        "generationConfig": {"temperature": 0.1, "responseMimeType": "application/json"},
    }
    try:
        async with httpx.AsyncClient(timeout=20.0) as client:
            r = await client.post(url, json=payload)
            if r.status_code != 200:
                return None
            data = r.json()
            txt = data["candidates"][0]["content"]["parts"][0]["text"]
            return json.loads(txt)
    except Exception:
        return None


async def _call_openai_vision(
    raw: bytes,
    api_key: str,
    expected_toman: int,
    expected_card: str,
) -> Optional[dict]:
    mime = "image/png" if raw[:4] == b"\x89PNG" else "image/jpeg"
    (jy, jm, jd), (gy, gm, gd) = tehran_today()
    last4 = re.sub(r"[^\d]", "", normalize_digits(expected_card or ""))[-4:]
    prompt = (
        "Analyze this image strictly as an Iranian bank transfer receipt validator. "
        f"Expected invoice amount: {expected_toman} Toman ({expected_toman * 10} Rial). "
        f"Expected destination card last 4 digits: '{last4}'. "
        f"Today's Tehran date: Jalali {jy}/{jm:02d}/{jd:02d} (Gregorian {gy}-{gm:02d}-{gd:02d}). "
        "Return ONLY valid JSON with keys: "
        "is_bank_receipt (bool), looks_edited_or_fake (bool), amount_toman (int or null), "
        "amount_matches (bool), date_text (string), is_today (bool), "
        "destination_last4 (string), card_matches (bool), tracking_code (string), "
        "confidence (0.0-1.0), reason_fa (short Persian string)."
    )
    payload = {
        "model": "gpt-4o-mini",
        "response_format": {"type": "json_object"},
        "messages": [{
            "role": "user",
            "content": [
                {"type": "text", "text": prompt},
                {"type": "image_url", "image_url": {"url": f"data:{mime};base64,{base64.b64encode(raw).decode('ascii')}"}},
            ],
        }],
        "max_tokens": 350,
        "temperature": 0.1,
    }
    try:
        async with httpx.AsyncClient(timeout=20.0) as client:
            r = await client.post(
                "https://api.openai.com/v1/chat/completions",
                headers={"Authorization": f"Bearer {api_key}"},
                json=payload,
            )
            if r.status_code != 200:
                return None
            txt = r.json()["choices"][0]["message"]["content"]
            return json.loads(txt)
    except Exception:
        return None


@dataclass
class ReceiptAnalysis:
    verdict: str  # verified | suspicious | duplicate | no_image
    summary_fa: str
    sha256: str = ""
    dhash: str = ""
    tracking_code: str = ""
    is_bank_receipt: bool = False
    amount_matches: bool = False
    date_is_today: bool = False
    card_matches: bool = False
    detected_date: str = ""
    detected_last4: str = ""
    looks_fake: bool = False
    engine: str = "none"
    raw_flags: list = None

    def to_json(self) -> str:
        d = asdict(self)
        if d["raw_flags"] is None:
            d["raw_flags"] = []
        return json.dumps(d, ensure_ascii=False)


async def analyze_receipt(
    raw_img: Optional[bytes],
    receipt_note: str,
    expected_toman: int,
    expected_card: str,
    vision_api_key: str = "",
    vision_provider: str = "auto",
) -> ReceiptAnalysis:
    """Runs hash + optional AI Vision + Tesseract OCR checks on a submitted receipt."""
    flags: list[str] = []
    note_tracking = extract_tracking_code(receipt_note)

    if not raw_img:
        return ReceiptAnalysis(
            verdict="no_image",
            summary_fa="تصویر رسید ارسال نشده است (نیاز به بررسی دستی ادمین).",
            tracking_code=note_tracking,
            engine="note_only",
            raw_flags=["no_image"],
        )

    sha = compute_sha256(raw_img)
    dh = compute_dhash(raw_img)

    # Sanity check: tiny corrupted images are suspicious
    if len(raw_img) < 4096:
        return ReceiptAnalysis(
            verdict="suspicious",
            summary_fa="حجم تصویر رسید بسیار کم یا نامعتبر است.",
            sha256=sha,
            dhash=dh,
            tracking_code=note_tracking,
            looks_fake=True,
            engine="size_check",
            raw_flags=["too_small"],
        )

    # 1) Try AI Vision first if API key configured
    g_key = (vision_api_key or "").strip() if vision_provider in ("auto", "gemini") else ""
    o_key = (vision_api_key or "").strip() if vision_provider == "openai" else ""
    if not g_key and vision_provider in ("auto", "gemini"):
        g_key = os.environ.get("GEMINI_API_KEY", "").strip()
    if not o_key and vision_provider in ("auto", "openai"):
        o_key = os.environ.get("OPENAI_API_KEY", "").strip()

    vis_res: Optional[dict] = None
    engine_used = "none"
    if g_key and g_key.startswith("AIza"):
        vis_res = await _call_gemini_vision(raw_img, g_key, expected_toman, expected_card)
        if vis_res:
            engine_used = "gemini_vision"
    if not vis_res and o_key and o_key.startswith("sk-"):
        vis_res = await _call_openai_vision(raw_img, o_key, expected_toman, expected_card)
        if vis_res:
            engine_used = "openai_vision"

    if vis_res:
        is_rcpt = bool(vis_res.get("is_bank_receipt"))
        looks_fake = bool(vis_res.get("looks_edited_or_fake"))
        amt_ok = bool(vis_res.get("amount_matches"))
        today_ok = bool(vis_res.get("is_today"))
        card_ok = bool(vis_res.get("card_matches"))
        trk = normalize_digits(str(vis_res.get("tracking_code") or "")).strip() or note_tracking
        dt_txt = str(vis_res.get("date_text") or "").strip()
        last4 = str(vis_res.get("destination_last4") or "").strip()
        conf = float(vis_res.get("confidence") or 0.0)
        reason = str(vis_res.get("reason_fa") or "").strip()

        if not is_rcpt:
            flags.append("not_receipt")
        if looks_fake:
            flags.append("edited_or_fake")
        if not amt_ok:
            flags.append("amount_mismatch")
        if not today_ok:
            flags.append("date_not_today")
        if expected_card and not card_ok:
            flags.append("card_mismatch")

        verified = is_rcpt and not looks_fake and amt_ok and today_ok and (card_ok or not expected_card) and conf >= 0.65
        if verified:
            summary = f"✅ بررسی هوشمند ({engine_used}): رسید بانکی معتبر، مبلغ و تاریخ امروز و کارت مقصد تطابق دارد."
            verdict = "verified"
        else:
            summary = f"⚠️ مشکوک ({engine_used}): " + (reason or ", ".join(flags) or "عدم تطابق اطلاعات رسید")
            verdict = "suspicious"

        return ReceiptAnalysis(
            verdict=verdict,
            summary_fa=summary[:280],
            sha256=sha,
            dhash=dh,
            tracking_code=trk,
            is_bank_receipt=is_rcpt,
            amount_matches=amt_ok,
            date_is_today=today_ok,
            card_matches=card_ok,
            detected_date=dt_txt,
            detected_last4=last4,
            looks_fake=looks_fake,
            engine=engine_used,
            raw_flags=flags,
        )

    # 2) Fallback to local Tesseract OCR
    ocr_text = _run_tesseract_ocr(raw_img)
    if not ocr_text:
        return ReceiptAnalysis(
            verdict="suspicious",
            summary_fa="⚠️ امکان خواندن خودکار تصویر نبود (نیاز به بررسی دستی ادمین پیش از سرویس موقت).",
            sha256=sha,
            dhash=dh,
            tracking_code=note_tracking,
            engine="no_ocr",
            raw_flags=["ocr_unavailable"],
        )

    norm_low = normalize_digits(ocr_text).lower()
    kw_hits = sum(1 for k in RECEIPT_KEYWORDS if k in norm_low)
    is_rcpt = kw_hits >= 2
    amounts = extract_amounts_toman(ocr_text)
    amt_ok = any(abs(a - expected_toman) <= 15 or abs(a - (expected_toman * 10)) <= 150 for a in amounts)
    today_ok, dt_txt = check_date_is_today(ocr_text)
    card_ok, found_last4 = check_destination_card(ocr_text, expected_card)
    trk = extract_tracking_code(ocr_text) or note_tracking

    if not is_rcpt:
        flags.append("not_receipt")
    if not amt_ok:
        flags.append("amount_mismatch")
    if not today_ok:
        flags.append("date_not_today")
    if expected_card and not card_ok:
        flags.append("card_mismatch")

    verified = is_rcpt and amt_ok and today_ok and card_ok
    if verified:
        verdict = "verified"
        summary = "✅ بررسی OCR: رسید بانکی معتبر، مبلغ و تاریخ امروز و کارت مقصد تایید شد."
    else:
        verdict = "suspicious"
        missing_fa = []
        if not is_rcpt:
            missing_fa.append("عدم تشخیص رسید بانکی")
        if not amt_ok:
            missing_fa.append("عدم تطابق مبلغ")
        if not today_ok:
            missing_fa.append("تاریخ رسید امروز نیست یا ناخوانا است")
        if expected_card and not card_ok:
            missing_fa.append("کارت مقصد تطابق نداشت")
        summary = "⚠️ بررسی OCR (نیاز به تایید دستی): " + "، ".join(missing_fa)

    return ReceiptAnalysis(
        verdict=verdict,
        summary_fa=summary[:280],
        sha256=sha,
        dhash=dh,
        tracking_code=trk,
        is_bank_receipt=is_rcpt,
        amount_matches=amt_ok,
        date_is_today=today_ok,
        card_matches=card_ok,
        detected_date=dt_txt,
        detected_last4=found_last4,
        looks_fake=False,
        engine="tesseract",
        raw_flags=flags,
    )
