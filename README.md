# اپلیکیشن اندروید مبینا مووی (`ir.mobinamovie.app`)

این پروژه یک اپلیکیشن بومی سبک اندروید (Kotlin + WebView اختصاصی) است که مستقیماً به سایت زیر متصل می‌شود:

`https://mobina-movie.meysam10babayy147.workers.dev/`

## امکانات کلیدی
- باز شدن مستقیم **MX Player**، **MX Pro**، **VLC**، **ADM** و پلیر پیش‌فرض گوشی بدون محدودیت مرورگرهای داخلی پیام‌رسان‌ها
- دانلود مستقیم لینک‌های `.mkv` و `.mp4` (حتی روی `http://`) از طریق **Download Manager** خود اندروید
- آیکون سه‌بعدی قرمز **M** مطابق لوگوی اصلی سایت (مناسب همه شکل‌های آیکون اندروید ۸ تا ۱۶)
- پشتیبانی از تمام‌صفحه برای تریلر و ویدیو، دکمه برگشت واقعی اندروید، آپلود تصویر پروفایل و سازگاری کامل با Edge-to-Edge اندروید ۱۵
- خروجی **Release APK امضاشده** با بهینه‌سازی **R8/ProGuard** و حذف خودکار لاگ‌های دیباگ

## مراحل ساخت خودکار APK روی گیت‌هاب
1. یک مخزن جدید در گیت‌هاب بسازید (مثلاً `mobina-movie-app`).
2. **محتوای داخل پوشه `mobina-movie-app`** (شامل پوشه مخفی `.github/workflows/build-apk.yml`) را روی برنچ `main` آپلود کنید.
3. یک‌بار فایل Keystore اختصاصی بسازید (روی ویندوز / لینوکس / مک):
   ```bash
   keytool -genkeypair -v -keystore mobina-release.jks -alias mobina -keyalg RSA -keysize 2048 -validity 10000
   ```
   > **مهم:** فایل `mobina-release.jks` و رمزهایش را حتماً در **دو جای امن** بکاپ بگیرید. در صورت گم شدن، آپدیت‌های بعدی روی نسخه نصب‌شده کاربران نصب نمی‌شوند.
4. خروجی Base64 فایل Keystore را بگیرید:
   - لینوکس/مک: `base64 -w 0 mobina-release.jks` (یا `base64 mobina-release.jks | tr -d '\n'`)
   - ویندوز (PowerShell): `[Convert]::ToBase64String([IO.File]::ReadAllBytes("mobina-release.jks")) | Set-Clipboard`
5. در مخزن گیت‌هاب به مسیر **Settings → Secrets and variables → Actions → New repository secret** بروید و این ۴ مقدار را بسازید:
   - `KEYSTORE_BASE64` (متن Base64 فایل `.jks`)
   - `KEYSTORE_PASSWORD` (رمز Keystore)
   - `KEY_ALIAS` (مثلاً `mobina`)
   - `KEY_PASSWORD` (رمز کلید)
6. از تب **Actions** روی **Build Mobina Movie Release APK** و سپس **Run workflow** بزنید.
7. بعد از ۲ تا ۳ دقیقه، فایل `MobinaMovie.apk` در بخش **Releases** با لینک ثابت زیر آماده است:
   `https://github.com/USERNAME/REPO/releases/latest/download/MobinaMovie.apk`
