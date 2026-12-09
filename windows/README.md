# WindRay VPN Client (Windows)

کلاینت نیتیو و سبک ویندوز با طراحی الهام‌گرفته از **Windscribe** برای اتصال به لینک‌های **V2Ray / Sing-box**.

## قابلیت‌ها
- **پشتیبانی کامل پروتکل‌ها:** `VLESS` (شامل Reality، XTLS-Vision، WS، gRPC، HTTPUpgrade)، `VMess`، `Trojan`، `Shadowsocks`، `Hysteria2` و `TUIC`.
- **مدیریت لینک‌های سابسکریپشن (Subscription):** دریافت خودکار سرورها، نمایش حجم مصرف‌شده و روزهای باقی‌مانده (`Subscription-Userinfo`) و بروزرسانی با یک کلیک.
- **دو حالت اتصال شبکه:**
  - **System Proxy:** سبک و بدون نیاز به دسترسی Administrator.
  - **TUN Mode (Full VPN):** ایجاد کارت شبکه مجازی `WindRayTUN` برای عبور ترافیک تمامی برنامه‌ها و بازی‌ها (مشابه Windscribe).
- **فایروال ضد نشت (Kill Switch / Firewall):** جلوگیری از نشت IP واقعی در صورت قطع ناگهانی VPN.
- **پرچم‌های برداری اختصاصی:** تشخیص خودکار کشور از ایموجی یا نام سرور و رسم پرچم‌های دایره‌ای رنگی بدون وابستگی به فونت ویندوز.
- **تست پینگ موازی و مرتب‌سازی خودکار** + **نمودار زنده سرعت دانلود/آپلود** + **System Tray**.

## اجرا
فایل اجرایی آماده در مسیر زیر قرار دارد:
- `Release\WindRay.exe` (به همراه هسته `Release\core\sing-box.exe`)

## کامپایل مجدد از سورس
```powershell
dotnet publish -c Release -r win-x64 --self-contained false -p:PublishSingleFile=true -o Release
```
