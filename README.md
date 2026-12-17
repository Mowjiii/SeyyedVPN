# SeyyedVPN — Open-Source Cross-Platform VPN Client (Windows & Android)

<p align="center">
  <a href="https://github.com/Mowjiii/SeyyedVPN/releases/latest">
    <img src="https://img.shields.io/github/v/release/Mowjiii/SeyyedVPN?color=6D4AFF&label=Latest%20Release&style=for-the-badge" alt="Latest Release" />
  </a>
  <a href="https://github.com/Mowjiii/SeyyedVPN/actions">
    <img src="https://img.shields.io/github/actions/workflow/status/Mowjiii/SeyyedVPN/build-and-ota.yml?branch=main&color=4CD08A&label=Build%20%26%20OTA&style=for-the-badge" alt="CI/CD Status" />
  </a>
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/License-MIT-38BDF8?style=for-the-badge" alt="MIT License" />
  </a>
</p>

**SeyyedVPN** is a modern, high-performance, open-source VPN client for **Windows (`.NET 8 WPF`)** and **Android (`Kotlin Native`)**, powered by a hybrid **Xray 26 (`mlkem768x25519plus` Post-Quantum VLESS, Reality `mldsa65Verify`, XHTTP, TCP-HTTP, WS, gRPC)** and **sing-box (`TUN`, `Hysteria2`, `TUIC`)** core architecture.

---

## ✨ Key Features

- **100% Unified UI/UX Across Windows & Android**:
  - Bilingual (**Persian `Vazirmatn` RTL** & **English LTR**) and Dual Theme (**Obsidian Dark** & **Clean Light**).
  - Uncropped `3:2` vector/high-DPI country flags with automatic clean country naming.
  - Chronograph HUD connection timer, procedural cyber-globe backdrop, and bidirectional spring **Slide-to-Disconnect**.
- **Next-Gen Protocol Support (`Xray 26` + `sing-box`)**:
  - Full support for **Aether (`MASQUE` + `Psiphon` Chain)**, **VLESS Post-Quantum Native Encryption (`mlkem768x25519plus`)**, **Reality (`pbk`, `sid`, `pqv` / `mldsa65Verify`)**, **TCP HTTP-Header Obfuscation (`headerType=http`)**, **XHTTP / SplitHTTP**, **WebSocket**, **gRPC**, **VMess**, **Trojan**, **Shadowsocks**, **Hysteria2**, and **TUIC**.
- **True 4-Metric Tunnel Speedtest Studio**:
  - Interactive 180° semicircular speedometer gauge measuring **1) Real HTTP 204 Ping**, **2) Keep-Alive Jitter**, **3) Cloudflare Anycast Edge Download**, and **4) Server-Acknowledged Upload**.
  - One-tap **Connect Best Ping** & **Connect Best Speed**.
- **Zero-Leak Security & Encrypted Vault**:
  - AES-256-GCM hardware-bound local vault (`DPAPI` / `SHA-256` device key) with locked server URIs, Windows Firewall **Kill Switch**, domestic `.ir` & LAN split-tunneling, and external third-party subscription support.
- **Direct In-App Auto-Updater (OTA)**:
  - Every release pushed to GitHub automatically compiles Windows (`Setup.exe` & `Portable.exe`) and Android (`arm64-v8a` & `universal` `.apk`), publishes a **GitHub Release**, and dispatches a live **Over-The-Air (OTA)** update notification directly to Windows and Android clients.

---

## 📂 Repository Structure

| Directory | Description |
|---|---|
| [`windows/`](windows/) | Native Windows `.NET 8 WPF` client + custom self-contained `Setup.exe` & `Uninstall.exe` builder (`InstallerSrc/`) |
| [`android/`](android/) | Native Android `Kotlin` client (`minSdk 24`, `targetSdk 35`) powered by `AndroidLibXrayLite (Xray 26)` |
| [`scripts/publish-update.ps1`](scripts/publish-update.ps1) | Automated release script: syncs source, builds Windows & Android packages, pushes to GitHub, and dispatches live OTA updates |
| [`.github/workflows/build-and-ota.yml`](.github/workflows/build-and-ota.yml) | GitHub Actions CI/CD pipeline: builds Windows & Android in the cloud, creates GitHub Releases, and pushes live OTA updates |

---

## 🚀 Building From Source

### 1. Windows (`.NET 8 SDK` on Windows x64)
1. Download official [`xray.exe`](https://github.com/XTLS/Xray-core/releases/latest) and [`sing-box.exe`](https://github.com/SagerNet/sing-box/releases/latest) into `windows/core/` (and optional gzip copies `windows/Assets/xray.gz` & `windows/Assets/sing-box.gz` for single-file portable mode).
2. Build & run:
   ```powershell
   cd windows
   dotnet publish -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true
   ```

### 2. Android (`JDK 17` + `Android SDK 35`)
1. Download [`libv2ray.aar`](https://github.com/2dust/AndroidLibXrayLite/releases/latest/download/libv2ray.aar) into `android/app/libs/libv2ray.aar`.
2. Build APKs:
   ```bash
   cd android
   ./gradlew assembleRelease
   ```
   *(If `keystore.properties` is not present, Gradle automatically builds an installable debug-signed APK for local testing.)*

---

## 🔄 Automated Direct OTA Updates (Windows & Android)

Whenever code is pushed to `main` (or triggered via **Actions → Build, Release & Direct OTA Update**):
1. **GitHub Actions** automatically checks the live OTA version code, increments it if needed so upgrades always install cleanly over existing installations, and compiles signed Windows & Android binaries.
2. Publishes all assets (`Setup.exe`, `Portable.exe`, `arm64.apk`, `universal.apk`) to **GitHub Releases**.
3. Pushes the new Windows & Android binaries directly to the OTA API (`/api/admin/releases`) so all active users receive an immediate in-app update prompt.
   - Tip: Include `[force]` in a commit message (or check `is_force` in manual workflow dispatch) to mark an update as **mandatory (Force Update)**.

---

## 🇮🇷 راهنمای فارسی

پروژه متن‌باز **SeyyedVPN** شامل نسخه کامل **ویندوز (`.NET 8 WPF`)** و **اندروید (`Kotlin`)** با هسته ترکیبی **Xray 26** و **sing-box** است:
- پشتیبانی کامل از پروتکل **Aether (`MASQUE / Psiphon`)** و کانفیگ‌های کوانتومی جدید `VLESS (mlkem768x25519plus)`، `Reality (pqv)`، `TCP-HTTP`، `XHTTP`، `WS`، `gRPC`، `VMess`، `Trojan`، `Shadowsocks`، `Hysteria2` و `TUIC`.
- سرعت‌سنج واقعی ۴ مرحله‌ای (**پینگ، جیتر، دانلود و آپلود**) به همراه اتصال هوشمند به **بهترین پینگ** و **بهترین سرعت**.
- **سیستم بیلد و ارسال مستقیم آپدیت درون‌برنامه‌ای (OTA):** با هر بار Push شدن تغییرات جدید روی شاخه `main` (یا اجرای اسکریپت `scripts/publish-update.ps1`)، نسخه‌های جدید ویندوز و اندروید به‌صورت خودکار ساخته شده، در بخش **GitHub Releases** منتشر می‌شوند و هم‌زمان به‌طور مستقیم روی سرور آپدیت ثبت می‌گردند تا اعلان آپدیت بلافاصله روی اپلیکیشن کاربران اندروید و ویندوز نمایش داده شود.

---

## 🙏 Special Thanks & Credits | تشکر و قدردانی ویژه

We extend our sincere gratitude to **[patterniha](https://github.com/patterniha)** and the **[PattN](https://github.com/patterniha/PattN)** project for pioneering the **Aether (`MASQUE` / `Psiphon`)** protocol integration and custom **Xray-core** advancements that inspired and powered key connectivity capabilities in **SeyyedVPN**.

تشکر و قدردانی ویژه از **[patterniha](https://github.com/patterniha)** و پروژه ارزشمند **[PattN](https://github.com/patterniha/PattN)** بابت توسعه و متن‌باز کردن هسته پیشرفته **Aether (`MASQUE / Psiphon`)** و بهبودهای اختصاصی **Xray-core** که نقش مهمی در پایداری اتصال در این پروژه داشته‌اند. ❤️

- 🔗 **PattN Repository:** [https://github.com/patterniha/PattN](https://github.com/patterniha/PattN)

---

## 📄 License

Released under the [MIT License](LICENSE).
