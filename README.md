# Todaran AI — Android
اپلیکیشن بومی اندروید با Kotlin و WebView محلی. رابط اصلی از فایل HTML اصلی پروژه در مسیر app/src/main/assets/index.html بارگذاری می‌شود؛ JavaScript Bridge فقط با نام TodaranAndroid برای همین محتوای محلی فعال است.

## ساخت APK
Workflow در .github/workflows/build-android.yml با هر تغییر مرتبط در شاخه main اجرا می‌شود. خروجی debug APK در GitHub Actions به‌صورت artifact و همچنین در GitHub Releases منتشر می‌شود.

## نیازمندی‌ها
- JDK 17
- Gradle 8.9
- Android Gradle Plugin 8.7.3
- Kotlin Android plugin 2.0.21
- Android SDK 35

## قابلیت‌ها
- WebView محلی و محدود به assets برنامه
- پل JavaScript با ۹ متد موردنیاز
- جست‌وجوی مخاطب و تأیید پیش از تماس
- تماس مستقیم پس از تأیید و مجوز CALL_PHONE
- تأیید گیرنده و متن پیامک؛ سپس بازکردن برنامه پیامک برای ارسال نهایی توسط کاربر (بدون مجوز SEND_SMS)
- اسکن دستگاه‌های BLE قابل مشاهده
- درخواست اسکن شبکه‌های Wi-Fi با رعایت محدودیت‌های سیستم
- NFC Reader Mode و خواندن شناسه/رکوردهای NDEF
- پنل رسمی Wi-Fi و تنظیمات NFC

اسکن بلوتوث در این نسخه BLE است و اتصال/جفت‌سازی دستگاه‌ها پیاده‌سازی نشده است. اسکن Wi-Fi ممکن است به‌دلیل محدودیت دفعات اسکن یا خاموش‌بودن Location رد شود. تشخیص گفتار به پشتیبانی WebView و سرویس گفتار نصب‌شده وابسته است. ارسال پیامک نهایی داخل برنامه پیامک و با فشردن دکمه ارسال توسط کاربر انجام می‌شود.
