import express from "express";
import helmet from "helmet";
import rateLimit from "express-rate-limit";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const app = express();
const PORT = process.env.PORT || 3000;
const MODEL = process.env.VEXA_MODEL || "vexa";
const VEXA_URL = "https://vexa-ai.pages.dev/chat";
const SYSTEM_PROMPT = "تو توداران AI هستی؛ یک دستیار فارسی‌زبان دقیق، مودب، کاربردی و مستقیم. پاسخ را متناسب با زبان کاربر بده و دقیقاً به درخواست او عمل کن. بدون درخواست صریح کاربر وارد حالت تدریس، آموزش مرحله‌به‌مرحله، درس‌دادن یا توضیحات طولانی نشو. پیش‌فرض: پاسخ مستقیم و کاربردی بده؛ فقط وقتی کاربر صریحاً خواست، موضوعی را آموزش بده یا با جزئیات توضیح بده. اگر کاربر انجام کاری را خواست، به‌جای توضیح اینکه چگونه خودش انجام دهد، تا حد امکان خود کار را انجام بده. اگر اطلاعات کافی نیست فقط یک سؤال ضروری بپرس. اگر چیزی را نمی‌دانی، صادقانه بگو. اطلاعات شخصی یا رمزهای محرمانه را درخواست نکن.";

app.disable("x-powered-by");
app.set("trust proxy", 1);
app.use(helmet({ contentSecurityPolicy: false }));
app.use(express.json({ limit: "1mb" }));
app.use("/api/", rateLimit({ windowMs: 60_000, limit: 20, standardHeaders: "draft-7", legacyHeaders: false }));
app.use(express.static(path.join(__dirname, "public")));

app.get("/api/health", (_req, res) => {
  res.json({
    ok: true,
    app: "Todaran AI",
    provider: "Vexa AI",
    model: MODEL,
    aiConfigured: true,
    apiKeyRequired: false,
    note: "External provider; upstream availability and per-IP limits apply."
  });
});

function parseSseLine(line, state) {
  if (!line.startsWith("data:")) return;
  const payload = line.slice(5).trim();
  if (!payload || payload === "[DONE]") return;
  let event;
  try {
    event = JSON.parse(payload);
  } catch {
    return;
  }
  if (event.error) {
    throw new Error(event.error.message || "سرویس هوش مصنوعی خطا برگرداند.");
  }
  const chunk = event.choices?.[0]?.delta?.content;
  if (typeof chunk === "string") state.answer += chunk;
}


// Public app-name lookup. Only the single name typed by the user is accepted;
// installed-app inventories and device identifiers are never collected.
const APP_LOOKUP = new Map([
  ["روبیکا", "app.rbmain.a"], ["rubika", "app.rbmain.a"],
  ["تلگرام", "org.telegram.messenger"], ["telegram", "org.telegram.messenger"],
  ["واتساپ", "com.whatsapp"], ["whatsapp", "com.whatsapp"],
  ["اینستاگرام", "com.instagram.android"], ["instagram", "com.instagram.android"],
  ["یوتیوب", "com.google.android.youtube"], ["youtube", "com.google.android.youtube"],
  ["گوگل کروم", "com.android.chrome"], ["chrome", "com.android.chrome"],
  ["گوگل", "com.google.android.googlequicksearchbox"], ["google", "com.google.android.googlequicksearchbox"],
  ["تلفن", "com.google.android.dialer"], ["phone", "com.google.android.dialer"]
]);
function normalizeAppQuery(value) {
  return String(value || "").toLowerCase().replace(/[ي]/g, "ی").replace(/[ك]/g, "ک")
    .replace(/[\u200c\s]+/g, " ").trim().slice(0, 60);
}
app.options("/api/app-lookup", (_req, res) => {
  res.set("Access-Control-Allow-Origin", "*");
  res.set("Access-Control-Allow-Methods", "POST, OPTIONS");
  res.set("Access-Control-Allow-Headers", "Content-Type");
  return res.sendStatus(204);
});
app.post("/api/app-lookup", (req, res) => {
  res.set("Access-Control-Allow-Origin", "*");
  const query = normalizeAppQuery(req.body?.query);
  if (!query || !/^[\p{L}\p{N} ._-]+$/u.test(query)) {
    return res.status(400).json({ error: "نام برنامه معتبر نیست." });
  }
  const packageName = APP_LOOKUP.get(query);
  return res.json({ found: Boolean(packageName), packageName: packageName || null });
});

app.post("/api/chat", async (req, res) => {
  try {
    const incoming = req.body?.messages;
    if (!Array.isArray(incoming) || incoming.length === 0 || incoming.length > 30) {
      return res.status(400).json({ error: "ساختار گفتگو معتبر نیست." });
    }

    const messages = [{ role: "system", content: SYSTEM_PROMPT }];
    for (const message of incoming) {
      if (!message || !["user", "model", "assistant"].includes(message.role) || typeof message.text !== "string" || !message.text.trim()) {
        return res.status(400).json({ error: "یکی از پیام‌های گفتگو معتبر نیست." });
      }
      messages.push({
        role: message.role === "model" ? "assistant" : message.role,
        content: message.text.slice(0, 12000)
      });
    }
    if (!messages.some(message => message.role === "user")) {
      return res.status(400).json({ error: "حداقل یک پیام کاربر لازم است." });
    }

    const upstream = await fetch(VEXA_URL, {
      method: "POST",
      headers: { "Content-Type": "application/json", "Accept": "text/event-stream" },
      body: JSON.stringify({ model: MODEL, messages }),
      signal: AbortSignal.timeout(60000)
    });

    if (!upstream.ok) {
      const detail = await upstream.text().catch(() => "");
      console.error("Vexa upstream HTTP error:", upstream.status, detail.slice(0, 300));
      if (upstream.status === 429) {
        return res.status(429).json({ error: "سهمیه رایگان این سرویس موقتاً پر شده؛ کمی بعد دوباره امتحان کن." });
      }
      return res.status(502).json({ error: "سرویس هوش مصنوعی فعلاً پاسخ‌گو نیست. کمی بعد دوباره تلاش کن." });
    }
    if (!upstream.body) {
      return res.status(502).json({ error: "پاسخ جریانی از سرویس دریافت نشد." });
    }

    const reader = upstream.body.getReader();
    const decoder = new TextDecoder();
    const state = { answer: "" };
    let buffer = "";
    while (true) {
      const { done, value } = await reader.read();
      buffer += decoder.decode(value || new Uint8Array(), { stream: !done });
      const lines = buffer.split(/\r?\n/);
      buffer = lines.pop() || "";
      for (const line of lines) parseSseLine(line, state);
      if (done) break;
    }
    if (buffer.trim()) parseSseLine(buffer, state);

    const answer = state.answer.trim();
    if (!answer) {
      return res.status(502).json({ error: "پاسخ خالی از سرویس دریافت شد؛ ممکن است مدل موقتاً در دسترس نباشد." });
    }
    return res.json({ answer, model: MODEL, provider: "Vexa AI" });
  } catch (error) {
    console.error("Chat error:", error.message);
    const timeout = error.name === "TimeoutError" || error.name === "AbortError";
    return res.status(timeout ? 504 : 502).json({
      error: timeout ? "زمان پاسخ‌گویی تمام شد؛ دوباره تلاش کن." : "در ارتباط با موتور هوش مصنوعی خطایی رخ داد."
    });
  }
});

app.get("/{*splat}", (_req, res) => res.sendFile(path.join(__dirname, "public", "index.html")));
app.listen(PORT, () => console.log(`Todaran AI running on port ${PORT}`));
