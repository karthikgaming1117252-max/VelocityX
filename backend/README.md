# Velocity X Cloud Bridge (Direct Bridge — No Google Drive / No Gmail)

This tiny zero-dependency Node.js server keeps your **Telegram Bot Token secret on the server** so **any user** can simply:

1. Open **Velocity X → Bot → Connect Telegram**.
2. Tap **Start** in your Telegram bot (deep-link pairing — no typing tokens or IDs!).
3. Forward any link or file to your bot.
4. Open **Velocity X → Bot Inbox** → tap **Watch** or **Download in TURBO Mode**!

No Gmail. No Google Drive OAuth. No bot tokens inside the APK.

## 3-Step Deploy (Render / Railway / Fly.io / VPS)

1. Create a bot via `@BotFather` and note your **Bot Token** and **Bot Username** (without `@`).
2. Deploy `backend/` (Render Blueprint `render.yaml` or `Dockerfile` included) with environment variables:
   - `TELEGRAM_BOT_TOKEN` — your `@BotFather` token (secret)
   - `TELEGRAM_BOT_USERNAME` — your bot username (without `@`)
   - `TELEGRAM_WEBHOOK_SECRET` — any random secret string
   - `PUBLIC_BASE_URL` — your deployed HTTPS URL (e.g. `https://velocityx-bridge.onrender.com`)
   - `TELEGRAM_API_BASE_URL` — `https://api.telegram.org` (20 MB file limit) **or** your self-hosted `telegram-bot-api --local` URL (up to **2 GB** files!)
3. Register the webhook once:
   ```bash
   curl -X POST "https://api.telegram.org/bot<YOUR_BOT_TOKEN>/setWebhook" \
     -d "url=https://<YOUR_SERVER_URL>/telegram/webhook" \
     -d "secret_token=<YOUR_WEBHOOK_SECRET>"
   ```

## Local Test

```bash
node --check server.js
TELEGRAM_BOT_USERNAME=my_bot TELEGRAM_BOT_TOKEN=demo node server.js
```
Check `GET http://localhost:8080/health`.
