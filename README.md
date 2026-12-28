# Readwiser

**Readwiser** is an Android **Vector / LSPosed** module built on the same `libxposed` API 101 template as [TextReplacer](https://github.com/cod-md/TextReplacer). It hooks **[Readest](https://github.com/readest/readest)** (`com.bilingify.readest`) to read your book highlights and automatically email selected highlights to your chosen email address at scheduled times.

## Features

- **Direct Readest Integration**
  - Reads Readest's local `Readest/Books/library.json` and per-book `<bookHash>/config.json` `booknotes` directly inside Readest's process (respecting `customRootDir` in `settings.json` when present).
  - Supports **highlights (`annotation`)**, **excerpts**, **bookmarks**, and **notebooks** (skipping soft-deleted items, ink blobs, and form fields).
  - Streams library snapshots to Readwiser through a token-authenticated `ContentProvider` (`com.codmd.readwiser.sync`), avoiding Binder's 1 MB Intent limit.
- **In-App Floating Button Inside Readest**
  - Injects a subtle, draggable **RW** button into `com.bilingify.readest.MainActivity` (can be toggled off in settings).
  - Tap to send a digest now, pick specific highlights from any book and email them immediately, send a test email, sync your library, or open Readwiser settings.
- **Scheduled Background Emails**
  - Add multiple daily send times (e.g. `08:00`, `20:30`) and pick active days of the week.
  - Uses `AlarmManager` (`setExactAndAllowWhileIdle` with automatic fallback to `setAndAllowWhileIdle`) inside Readwiser so emails still send on time when Readest is closed or after a device reboot.
- **Granular Highlight Selection**
  - Digest modes: **Random selection**, **Specific highlights only**, **New highlights since last email**, or **All matching highlights**.
  - Filter by **specific books**, **specific highlight IDs**, **note types**, **highlight colors**, and **with notes only**.
  - Anti-repeat cycle tracking (with a one-tap reset) and configurable highlights per email.
- **Zero-Dependency SMTP Emailer**
  - Pure Java SMTP client supporting **SSL (port 465)**, **STARTTLS (port 587)**, and plain SMTP (`NONE`).
  - Sends UTF-8 `multipart/alternative` emails (clean HTML cards grouped by book + plain-text fallback).
  - Works with Gmail (using an App Password), Outlook, Fastmail, Proton Bridge, or any self-hosted SMTP server.

## Requirements

- Android 12+ (`minSdk 31`, `compileSdk 36`, `targetSdk 36`)
- Rooted device with **Vector** or **LSPosed** supporting `libxposed` API 101+
- **Readest** (`com.bilingify.readest`)

## Setup & Usage

1. Download the APK from GitHub Actions artifacts (or build from source below) and install it.
2. Enable **Readwiser** in your **Vector / LSPosed** manager.
   - Scope is statically declared for `com.bilingify.readest` (Readest) and `com.codmd.readwiser` (Readwiser).
3. Force-stop or restart Readest so the module attaches.
4. Open **Readwiser** and confirm the status says **LSPosed/Vector connected**.
5. Enter your **Recipient email**, **SMTP host/port/security**, **SMTP username**, and **Password / App Password** (for Gmail, create an App Password).
6. Tap **Save Settings & Update Schedule**, then tap **Open Readest** once so your books and highlights sync automatically into Readwiser.
7. Return to **Readwiser** (or tap the floating **RW** button inside Readest) to:
   - Pick your schedule times & active days
   - Choose specific books, colors, types, or **exact highlights**
   - Tap **Send Test Email** to verify SMTP
   - Enable **automatic scheduled emails** and tap **Save Settings & Update Schedule**

> **Tip:** On Android 12+, tap **Allow Exact Alarms (Recommended)** inside Readwiser so digests fire at the exact configured minute.

## Architecture

- `MainModule.java` — `libxposed` API 101 hook targeting `com.bilingify.readest.MainActivity` (lifecycle sync + draggable floating **RW** button + in-app picker & send dialog).
- `ReadestLibraryReader.java` — parses Readest's `library.json` and `<hash>/config.json` `booknotes`.
- `SyncProvider.java` — token-authenticated streaming `ContentProvider` (`com.codmd.readwiser.sync`) using the per-install `syncToken` shared via `libxposed` remote preferences.
- `HighlightSelector.java` — filtering, digest modes, and repeat-cycle state management.
- `EmailFormatter.java` — HTML + plain-text highlight digest formatter.
- `SmtpClient.java` — lightweight pure-Java SMTP client (`SSL` / `STARTTLS` / `NONE`, `AUTH PLAIN` / `AUTH LOGIN`, UTF-8 Base64 MIME).
- `ScheduleHelper.java` & `DigestReceiver.java` — exact/fallback `AlarmManager` scheduling, boot rescheduling, and background WakeLock send runner.
- `MainActivity.java` — companion configuration UI connected to `XposedServiceHelper`.

## Build from Source

```sh
git clone --recurse-submodules https://github.com/cod-md/Readwiser.git
cd Readwiser
./gradlew testDebugUnitTest assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Security Notes

- SMTP credentials are stored in Readwiser's private preferences and `libxposed` remote preferences (readable only by Readwiser and the scoped Readest process) and are never logged.
- `SyncProvider` requires a per-install random `syncToken` shared via `libxposed` remote preferences.
- `DigestReceiver` is `android:exported="false"`, so external apps cannot trigger email sends.
- Readest's `library.json` and `config.json` files are accessed strictly read-only.

## Acknowledgements

- Module template & `libxposed` API 101 setup based on [cod-md/TextReplacer](https://github.com/cod-md/TextReplacer) and `libxposed/api`.
- Target reader: [readest/readest](https://github.com/readest/readest).
