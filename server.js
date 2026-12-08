import express from "express";
import helmet from "helmet";
import rateLimit from "express-rate-limit";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const app = express();
const PORT = process.env.PORT || 3000;
const MODEL = process.env.GEMINI_MODEL || "gemini-3.8-flash";

app.disable("x-powered-by");
app.use(helmet({ contentSecurityPolicy: false }));
app.use(express.json({ limit: "1mb" }));
app.use("/api/", rateLimit({ windowMs: 60_000, limit: 25, standardHeaders: "draft-7", legacyHeaders: false }));
app.use(express.static(path.join(__dirname, "public")));

app.get("/api/health", (_req, res) => {
  res.json({ ok: true, app: "Todaran AI", model: MODEL, aiConfigured: Boolean(process.env.GEMINI_API_KEY) });
});

app.post("/api/chat", async (req, res) => {
  try {
    const apiKey = process.env.GEMINI_API_KEY;
    if (!apiKey) return res.status(503).json({ error: "کلید Gemini هنوز در تنظیمات سرور ثبت نشده است." });

    const messages = req.body?.messages;
    if (!Array.isArray(messages) || messages.length === 0 || messages.length > 30) {
      return res.status(400).json({ error: "ساختار گفتگو معتبر نیست." });
    }

    const contents = messages.map((m) => {
      if (!m || !["user", "model"].includes(m.role) || typeof m.text !== "string") {
        throw new Error("پیام نامعتبر است.");
      }
      return { role: m.role, parts: [{ text: m.text.slice(0, 12000) }] };
    });

    const response = await fetch(
      `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(MODEL)}:generateContent`,
      {
        method: "POST",
        headers: { "Content-Type": "application/json", "x-goog-api-key": apiKey },
        body: JSON.stringify({
          systemInstruction: {
            parts: [{ text: "تو توداران AI هستی؛ یک دستیار فارسی‌زبان دقیق، مودب، مفید و شفاف. پاسخ را متناسب با زبان کاربر بده. اگر چیزی را نمی‌دانی، صادقانه بگو. اطلاعات شخصی و کلیدهای محرمانه را درخواست نکن." }]
          },
          contents,
          generationConfig: { temperature: 0.7, maxOutputTokens: 2048 }
        }),
        signal: AbortSignal.timeout(45000)
      }
    );

    const data = await response.json().catch(() => ({}));
    if (!response.ok) {
      console.error("Gemini API error:", response.status, data?.error?.status || "UNKNOWN");
      return res.status(502).json({ error: "ارتباط با موتور هوش مصنوعی ناموفق بود. تنظیمات مدل و کلید API را بررسی کن." });
    }
    const answer = data?.candidates?.[0]?.content?.parts?.map(p => p.text || "").join("").trim();
    if (!answer) return res.status(502).json({ error: "پاسخ معتبری از موتور هوش مصنوعی دریافت نشد." });
    res.json({ answer, model: MODEL });
  } catch (error) {
    console.error("Chat error:", error.message);
    res.status(500).json({ error: error.name === "TimeoutError" ? "زمان پاسخ‌گویی تمام شد؛ دوباره تلاش کن." : "در پردازش پیام خطایی رخ داد." });
  }
});

app.get("/{*splat}", (_req, res) => res.sendFile(path.join(__dirname, "public", "index.html")));
app.listen(PORT, () => console.log(`Todaran AI running on port ${PORT}`));
