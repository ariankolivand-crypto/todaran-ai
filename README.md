# توداران AI

وب‌اپ فارسی چت هوشمند با رابط واکنش‌گرا، تاریخچه محلی و بک‌اند امن برای Gemini.

## اجرا
1. Node.js نسخه 20 یا بالاتر نصب باشد.
2. `npm install`
3. فایل `.env.example` را به `.env` کپی کن.
4. مقدار `GEMINI_API_KEY` را در `.env` قرار بده.
5. `npm start` و سپس آدرس `http://localhost:3000` را باز کن.

## تنظیمات Render
- Runtime: Node
- Build command: `npm install`
- Start command: `npm start`
- Environment variables:
  - `GEMINI_API_KEY` = کلید محرمانه Gemini
  - `GEMINI_MODEL` = `gemini-3.8-flash` (اختیاری)
- کلید را داخل کد یا فایل‌های عمومی قرار نده.

## API
- `GET /api/health` وضعیت سرور و تنظیم بودن کلید را نشان می‌دهد.
- `POST /api/chat` بدنه: `{ "messages": [{ "role": "user", "text": "سلام" }] }`

تاریخچه گفتگو در مرورگر همان دستگاه ذخیره می‌شود. برای حساب کاربری و همگام‌سازی ابری باید احراز هویت و پایگاه داده اضافه شود.
