<p align="center">
  <img src="docs/images/logo.png" width="220" alt="MooshVpn">
</p>

<h1 align="center">MooshVpn</h1>

<p align="center">
  <img src="https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white" alt="android">
  <img src="https://img.shields.io/badge/ABI-arm64--v8a%20%7C%20armeabi--v7a-555" alt="abi">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0-blue" alt="license"></a>
</p>

### تصاویر اپ / Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/images/home-light-on.png" width="240" alt="home light"><br><sub>صفحه اصلی (روشن)</sub></td>
    <td align="center"><img src="docs/images/home-dark-on.png" width="240" alt="home dark"><br><sub>صفحه اصلی (تیره)</sub></td>
    <td align="center"><img src="docs/images/home-light-off.png" width="240" alt="disconnected"><br><sub>قبل از اتصال</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/images/servers.png" width="240" alt="servers"><br><sub>انتخاب سرور</sub></td>
    <td align="center"><img src="docs/images/speed.png" width="240" alt="speed"><br><sub>تست سرعت</sub></td>
    <td align="center"><img src="docs/images/engines.png" width="240" alt="engines"><br><sub>موتورهای اتصال</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/images/personalize.png" width="240" alt="personalize"><br><sub>شخصی‌سازی · رقص نور</sub></td>
    <td align="center"><img src="docs/images/profile.png" width="240" alt="profile"><br><sub>پروفایل و اشتراک</sub></td>
    <td align="center"><img src="docs/images/guide.png" width="240" alt="guide"><br><sub>راهنما</sub></td>
  </tr>
</table>

<sub>۵۶ اسکرین‌شات کامل‌تر در [`docs/images/`](docs/images/) و [`docs/images/pages/`](docs/images/pages/) — همه به‌صورت خودکار توسط GitHub Actions از همین کد گرفته می‌شوند.</sub>

<div dir="rtl">

## فارسی

**MooshVpn** یک کلاینت VPN اندروید، فارسی و راست‌به‌چپ است که چند موتور اتصال را در یک برنامه جمع کرده و خودش بهترین راه را برای شبکه‌ی شما پیدا می‌کند.

### رقص نور (ویژگی اختصاصی)
- دکمه‌ی اتصال: **زرد قناری** قبل از اتصال، و بعد از اتصال **رنگین‌کمانی چرخان** — هر ثانیه یک رنگ تازه.
- هاله‌ی رنگین‌کمانی دور کارت‌های **دانلود/آپلود**، **پروتکل/سرور** و **موتور اتصال**؛ رنگ هر ثانیه عوض می‌شود.
- کارت زنده‌ی «دانلود و آپلود» با نمودار **موج دریا** (بالا/پایین بی‌وقفه + تغییر رنگ هر ثانیه).
- در تنظیمات ‹شخصی‌سازی›: **دکمه‌ی خاموش/روشن رقص نور** و انتخاب شکل آن (حلقه‌ها، تپش، موج، نگین).
- کد آن در `ui/shell/LightDance.kt`.

### موتورها
- **Auto**: موتورها را به ترتیب امتحان می‌کند و راهی را که روی شبکه‌ی شما جواب داده به خاطر می‌سپارد.
- **Xray**: کانفیگ و اشتراک خودتان (VLESS، VMess، Trojan، Shadowsocks، Reality، WS، gRPC و …).
- **Firefox VPN**: با حساب رایگان فایرفاکس، همراه روش‌های ضدفیلتر.
- **Cloudflare WARP**، **Psiphon**، **Psiphon + WARP** و **WARP داخل WARP**.
- **Geph**: رایگان و بدون ایمیل، رمز یا فایل؛ انتخاب کشور خروجی و «خودکار» بر اساس کمترین پینگ.
- **Tor + WebTunnel** با انتخاب کشور خروجی.
- **WireGuard**: کانفیگ خودتان، Proton VPN، Windscribe.
- **Direct** و **DNS گیم**.

### امکانات
- اشتراک خصوصی با نمایش حجم مصرفی، حجم کل و تاریخ انقضا.
- انتخاب مکان با پرچم، پینگ، علاقه‌مندی‌ها و مکان‌های اخیر.
- برنامه‌های خارج از تونل (Split tunnel)، تست سرعت، تست مسیر، سازنده‌ی SNI و لاگ زنده.
- به‌روزرسانی داخل برنامه از همین مخزن.

### دانلود و نصب
آخرین نسخه را از بخش Releases بگیرید و برای گوشی‌های ۶۴ بیتی فایل `MooshVpn-<نسخه>-arm64-v8a.apk` و برای گوشی‌های ۳۲ بیتی قدیمی‌تر `MooshVpn-<نسخه>-armeabi-v7a.apk` را نصب کنید (اندروید ۷ به بالا).

### ساخت از سورس
ساخت فقط با GitHub Actions انجام می‌شود (`.github/workflows/build.yml`). برای امضای نسخه‌ی release باید دو Secret تنظیم شود: `SIGNING_KEYSTORE_B64` و `SIGNING_PASSWORD`.

### مجوز
این برنامه تحت مجوز GNU AGPL-3.0 منتشر می‌شود؛ اطلاعیه‌های پروژه‌های Third-Party در `THIRD_PARTY_NOTICES.md` آمده است.

</div>

---

## English

**MooshVpn** is a Persian-first (RTL) Android VPN client that bundles several connection engines in one app and picks the route that works on your network.

### Light dance (signature feature)
- Connect button: **canary yellow** before connect, a **spinning rainbow** after — a new colour every second.
- Rainbow halo around the **download**, **upload**, **protocol/server** and **engine** cards, its colour stepping once per second.
- Live "download & upload" card with a **sea-wave** graph that rolls up and down and recolours every second.
- In Settings › Personalize: an **on/off switch for the light dance** and its shape (rings, pulse, wave, gem).

### Engines
- **Auto**, **Xray**, **Firefox VPN**, **Cloudflare WARP**, **Psiphon**, **Geph**, **Tor + WebTunnel**, **WireGuard**, **Direct** and **Game DNS**.

### Features
- Private subscriptions with used/total data and expiry; location picker with flags and ping; split tunnelling; speed and route tests; SNI builder; live log; in-app updates.

### License
Released under GNU AGPL-3.0. See `LICENSE` and `THIRD_PARTY_NOTICES.md`.
