# Readwiser

**Readwiser** is a **pure Vector / LSPosed injection module** for **[Readest](https://github.com/readest/readest)** (`com.bilingify.readest`) — **no standalone app icon, no separate permissions**. It injects directly inside Readest, syncs your book highlights into a **Cloudflare D1** database, and lets **Cloudflare Workers + Cron Triggers** email selected highlights to your chosen recipients on schedule — while **every Cloudflare setting, email rule, schedule, and highlight selection is controlled inside Readest**.

Built on the `libxposed` API 101 template from [TextReplacer](https://github.com/cod-md/TextReplacer).

## Architecture

```
Readest (com.bilingify.readest)
 └── Injected by Readwiser (Vector / LSPosed, no launcher app)
      ├── Reads Readest/Books/library.json & <bookHash>/config.json (read-only)
      ├── Injects native theme-aware UI into:
      │    ├── Settings → Integrations → Reading Sync → Readwiser
      │    ├── Library Menu → Readwiser
      │    └── Optional draggable RW badge
      ├── Stores connection settings inside Readest's own SharedPreferences
      └── HTTPS Bearer-authenticated bridge (Java, bypasses WebView CORS/CSP)
           ↕
Cloudflare Worker + D1 Database (`cloudflare/`)
 ├── D1 SQLite: books, highlights, settings, sent_state, dispatch_slots, delivery_log
 ├── Minute Cron Trigger (`* * * * *`) checking each rule's IANA timezone & schedule
 └── Email dispatch: Resend API, Brevo API, Cloudflare Email Service (`send_email`), or Webhook
```

## Features

- **Zero standalone app** — removes the launcher icon and all Android permissions. Runs 100% inside Readest.
- **Native theme matching** — reads Readest's live DaisyUI CSS tokens (`--color-base-100`, `--color-base-content`, `--color-primary`, `data-theme`) so it adapts automatically to **Light, Dark, Sepia, and E-Ink** themes.
- **Cloudflare D1 Highlight Sync** — automatic SHA-256 fingerprint-deduplicated sync on Readest open/pause (and manual **Sync Now**). Soft-deletes books/highlights removed in Readest.
- **Multi-Rule Email Control Inside Readest** — configure unlimited rules directly in Readest (all saved to Cloudflare D1):
  - Recipient email(s) (comma-separated)
  - IANA timezone (auto-detected from phone)
  - Multiple daily send times + active days of the week
  - Digest mode: **Random selection**, **Specific highlights only**, **New since last email**, or **All matching**
  - Max highlights per email, anti-repeat cycle tracking (+ reset), **with notes only**
  - Filter by note **types** (`annotation`, `excerpt`, `bookmark`, `notebook`), **colors**, **specific books**, and **individual highlights** (searchable book → highlight checklist)
- **Cloudflare-side Delivery Logs** — view synced DB counts, next scheduled send per rule, and recent email delivery results/errors directly inside Readest.

## Setup

### 1. Deploy the Cloudflare Backend (once)

See [`cloudflare/README.md`](cloudflare/README.md) for full details:

```bash
cd cloudflare
npm install
npx wrangler login
npx wrangler d1 create readwiser-db   # copy database_id into wrangler.toml
npm run db:init
npx wrangler secret put API_KEY       # choose a strong Bearer token
npm run deploy
```

*(Optionally trigger `.github/workflows/deploy-cloudflare.yml` with `CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_ACCOUNT_ID`, `D1_DATABASE_ID`, and `READWISER_API_KEY` GitHub secrets.)*

### 2. Install the Readwiser Module APK

1. Download `Readwiser-debug` from GitHub Actions artifacts (or build from source below) and install it.
2. Enable **Readwiser** in **Vector / LSPosed**. Scope is statically locked to `com.bilingify.readest`.
3. Force-stop and reopen **Readest**.
4. Open Readwiser from **Settings → Integrations → Readwiser**, the **Library menu → Readwiser**, or the floating **RW** badge.
5. In the **Cloudflare** tab:
   - Enter your **Worker URL** and **API Key** → tap **Save & Connect**.
   - Choose your **Email Provider** (`Resend`, `Brevo`, `Cloudflare Email Service`, or `Custom Webhook`), enter your **From email** and optional API key → tap **Save Provider Settings**.
   - Tap **Sync Highlights Now** and **Send Test Email**.
6. In the **Rules & Emails** tab:
   - Turn on the **Master Switch**, configure recipient(s), timezone, send times, days, and filters/specific highlights → tap **Save Rules to Cloudflare D1**.

## Build from Source

```bash
# Android LSPosed module
git clone --recurse-submodules https://github.com/cod-md/Readwiser.git
cd Readwiser
./gradlew testDebugUnitTest assembleDebug

# Cloudflare Worker
cd cloudflare
npm install && npm run typecheck && npm test
```

## Security

- **Origin + token-verified WebView bridge**: `ReadwiserNative` only accepts calls carrying the per-session random bridge token from exact Readest origins (`tauri.localhost` / `localhost:3000`). Untrusted EPUB iframes or external webpages cannot access the bridge.
- **Masked API keys**: Both the Worker API key and email provider API key are masked when returned to the UI; blank updates preserve the saved secret.
- **Constant-time Worker auth**: All `/api/*` endpoints require `Authorization: Bearer <API_KEY>` checked in constant time.
- **Idempotent Cron**: `dispatch_slots` prevents duplicate emails even if a cron tick retries.
