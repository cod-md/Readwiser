# Readwiser Cloudflare Backend (Worker + D1)

This serverless Cloudflare Worker receives synced highlights from **Readest** (via the Readwiser Xposed module), stores everything in a **Cloudflare D1** SQLite database, and emails highlights to your configured recipients on schedule via a **Cron Trigger** (`* * * * *`).

Every schedule, email rule, recipient, highlight selection, and provider setting is **controlled directly from inside Readest** (`Settings → Integrations → Readwiser` or the menu / `RW` badge).

## Quick Setup (5 steps, free tier compatible)

```bash
cd cloudflare
npm install

# 1. Authenticate Wrangler with your Cloudflare account
npx wrangler login

# 2. Create the D1 database and copy the returned database_id into wrangler.toml
npx wrangler d1 create readwiser-db

# 3. Create the tables in D1
npm run db:init

# 4. Set your Readwiser Bearer API key (use this exact value inside Readest)
npx wrangler secret put API_KEY

# 5. Deploy the Worker + Cron Trigger
npm run deploy
```

Wrangler will print your Worker URL, e.g.:
`https://readwiser-backend.<your-subdomain>.workers.dev`

Paste that **Worker URL** and your **API Key** into Readest → **Readwiser** → **Cloudflare**.

## Email Providers

Pick any provider right inside Readest (no Worker code changes needed):

| Provider | Free Tier | Notes |
| --- | --- | --- |
| **Resend** *(easiest)* | 100 emails/day | Paste your `re_...` API key in Readest (or `npx wrangler secret put RESEND_API_KEY`). Verify a domain in Resend to email any recipient. |
| **Brevo** | 300 emails/day | Paste your Brevo **v3 API key** in Readest (or `npx wrangler secret put BREVO_API_KEY`). Verify any sender email (even Gmail!). |
| **Cloudflare Email Service** | Verified destinations free (Paid for arbitrary recipients) | Onboard a domain in Cloudflare → **Compute → Email Service**, uncomment `[[send_email]] name = "EMAIL"` in `wrangler.toml`, and redeploy. |
| **Custom Webhook** | Free / self-hosted | POSTs JSON `{ from, to, subject, html, text }` to any URL (e.g. n8n, Make, Zapier, self-hosted SMTP relay). |

## API Endpoints (Bearer `API_KEY` required except `/health`)

- `GET /health` — health check
- `POST /api/sync` — upsert Readest books & highlights into D1 (soft-deletes removed entries)
- `GET /api/settings` — read Cloudflare config (masks `providerApiKey`)
- `PUT /api/settings` — update Cloudflare config & digest rules from Readest
- `GET /api/status` — library counts, per-rule next run, and recent delivery logs
- `GET /api/highlights` — query highlights stored in D1 (`?bookHash=...`)
- `POST /api/test-email` — send an immediate test email
- `POST /api/send-now` — immediately run a rule or email explicitly selected highlight IDs
- `POST /api/reset-cycle` — reset anti-repeat history for a rule (or all rules)
