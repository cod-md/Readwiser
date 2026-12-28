import {
  claimDispatchSlot,
  getLibraryCounts,
  getRecentLogs,
  loadAllHighlights,
  loadSentIds,
  loadSettings,
  logDelivery,
  pruneOldDispatchSlots,
  recordSentHighlights,
  resetSentIds,
  saveSettings,
  syncLibrary,
} from './db';
import { dispatchEmail, formatDigestEmail, formatTestEmail } from './email';
import {
  backupHighlightsToGoogleDrive,
  exchangeGoogleAuthCode,
  isGdriveConfigured,
} from './gdrive';
import {
  computeNextRunIso,
  findDueSlotKey,
  parseRecipients,
  selectHighlightsForRule,
} from './selector';
import type {
  CloudSettings,
  CloudflareEmailBinding,
  EmailRule,
  SyncPayload,
} from './types';
import { defaultGdriveConfig, maskSettingsForClient, normalizeSettings } from './types';

export interface Env {
  DB: D1Database;
  API_KEY: string;
  EMAIL?: CloudflareEmailBinding;
  RESEND_API_KEY?: string;
  BREVO_API_KEY?: string;
  WEBHOOK_SECRET?: string;
}

const CORS_HEADERS: Record<string, string> = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET, POST, PUT, OPTIONS',
  'Access-Control-Allow-Headers': 'Authorization, Content-Type',
};

function json(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { 'Content-Type': 'application/json; charset=utf-8', ...CORS_HEADERS },
  });
}

function timingSafeEqual(a: string, b: string): boolean {
  const enc = new TextEncoder();
  const ab = enc.encode(a);
  const bb = enc.encode(b);
  if (ab.length !== bb.length) return false;
  let diff = 0;
  for (let i = 0; i < ab.length; i++) {
    diff |= ab[i] ^ bb[i];
  }
  return diff === 0;
}

function isAuthorized(request: Request, env: Env): Response | null {
  if (!env.API_KEY || !env.API_KEY.trim()) {
    return json({ ok: false, error: 'Server API_KEY secret is not configured.' }, 500);
  }
  const auth = request.headers.get('Authorization') || '';
  const token = auth.startsWith('Bearer ') ? auth.slice(7).trim() : '';
  if (!token || !timingSafeEqual(token, env.API_KEY.trim())) {
    return json({ ok: false, error: 'Unauthorized: invalid API key.' }, 401);
  }
  return null;
}

async function runRule(
  env: Env,
  settings: CloudSettings,
  rule: EmailRule,
  options: {
    slotKey?: string;
    explicitHighlightIds?: string[];
    overrideRecipient?: string;
    persistLastSent?: boolean;
  } = {},
): Promise<{ ok: boolean; status: 'ok' | 'error' | 'skipped'; message: string; sentCount: number }> {
  const now = Date.now();
  const recipients = parseRecipients(options.overrideRecipient || rule.recipientEmail);
  if (recipients.length === 0) {
    const msg = `Rule "${rule.name}" has no valid recipient email.`;
    await logDelivery(env.DB, {
      ruleId: rule.id,
      ruleName: rule.name,
      recipient: rule.recipientEmail,
      subject: '',
      highlightCount: 0,
      slotKey: options.slotKey || '',
      status: 'skipped',
      error: msg,
      createdAt: now,
    });
    return { ok: false, status: 'skipped', message: msg, sentCount: 0 };
  }

  const allHighlights = await loadAllHighlights(env.DB);
  if (allHighlights.length === 0) {
    const msg = 'No highlights synced to Cloudflare D1 yet.';
    await logDelivery(env.DB, {
      ruleId: rule.id,
      ruleName: rule.name,
      recipient: recipients.join(', '),
      subject: '',
      highlightCount: 0,
      slotKey: options.slotKey || '',
      status: 'skipped',
      error: msg,
      createdAt: now,
    });
    return { ok: false, status: 'skipped', message: msg, sentCount: 0 };
  }

  let chosen = [];
  let resetCycle = false;

  if (options.explicitHighlightIds && options.explicitHighlightIds.length > 0) {
    const want = new Set(options.explicitHighlightIds);
    chosen = allHighlights.filter((h) => want.has(h.id));
  } else {
    const sentIds = await loadSentIds(env.DB, rule.id);
    const sel = selectHighlightsForRule(allHighlights, rule, sentIds);
    chosen = sel.chosen;
    resetCycle = sel.resetCycle;
  }

  if (chosen.length === 0) {
    const msg = `No highlights match rule "${rule.name}".`;
    await logDelivery(env.DB, {
      ruleId: rule.id,
      ruleName: rule.name,
      recipient: recipients.join(', '),
      subject: '',
      highlightCount: 0,
      slotKey: options.slotKey || '',
      status: 'skipped',
      error: msg,
      createdAt: now,
    });
    return { ok: false, status: 'skipped', message: msg, sentCount: 0 };
  }

  const email = formatDigestEmail(rule, chosen, now);

  try {
    await dispatchEmail(env, settings.email, recipients, email);
    await recordSentHighlights(
      env.DB,
      rule.id,
      chosen.map((h) => h.id),
      options.slotKey || '',
      resetCycle,
      now,
    );
    if (options.persistLastSent !== false) {
      rule.lastSentAt = now;
      await saveSettings(env.DB, settings);
    }
    const msg = `Sent ${chosen.length} highlight(s) to ${recipients.join(', ')}`;
    await logDelivery(env.DB, {
      ruleId: rule.id,
      ruleName: rule.name,
      recipient: recipients.join(', '),
      subject: email.subject,
      highlightCount: chosen.length,
      slotKey: options.slotKey || '',
      status: 'ok',
      createdAt: now,
    });
    return { ok: true, status: 'ok', message: msg, sentCount: chosen.length };
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    await logDelivery(env.DB, {
      ruleId: rule.id,
      ruleName: rule.name,
      recipient: recipients.join(', '),
      subject: email.subject,
      highlightCount: chosen.length,
      slotKey: options.slotKey || '',
      status: 'error',
      error: msg,
      createdAt: now,
    });
    return { ok: false, status: 'error', message: `Email failed: ${msg}`, sentCount: 0 };
  }
}

async function runGoogleDriveBackup(env: Env): Promise<{
  ok: boolean;
  message?: string;
  error?: string;
  folderName?: string;
  files?: string[];
  bookCount?: number;
  highlightCount?: number;
  backedUpAt?: number;
}> {
  const settings = await loadSettings(env.DB);
  const gd = { ...defaultGdriveConfig(), ...(settings.gdrive ?? {}) };
  if (!isGdriveConfigured(gd)) {
    return {
      ok: false,
      error: 'Google Drive backup needs Client ID, Client Secret, and Refresh Token.',
    };
  }
  const highlights = await loadAllHighlights(env.DB);
  try {
    const res = await backupHighlightsToGoogleDrive(gd, highlights);
    settings.gdrive = {
      ...gd,
      lastBackupAt: res.backedUpAt,
      lastBackupError: '',
      lastBackupFiles: res.files,
    };
    await saveSettings(env.DB, settings);
    return {
      ok: true,
      message: `Backed up ${res.highlightCount} highlight(s) across ${res.bookCount} book(s) to Google Drive/${res.folderName}.`,
      folderName: res.folderName,
      files: res.files,
      bookCount: res.bookCount,
      highlightCount: res.highlightCount,
      backedUpAt: res.backedUpAt,
    };
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    settings.gdrive = { ...gd, lastBackupError: msg };
    await saveSettings(env.DB, settings);
    return { ok: false, error: msg };
  }
}

export default {
  async fetch(request: Request, env: Env, ctx?: ExecutionContext): Promise<Response> {
    if (request.method === 'OPTIONS') {
      return new Response(null, { status: 204, headers: CORS_HEADERS });
    }

    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, '') || '/';

    if (path === '/' || path === '/health') {
      return json({ ok: true, service: 'readwiser-cloudflare', version: '2.2.0' });
    }

    const authErr = isAuthorized(request, env);
    if (authErr) return authErr;

    try {
      if (path === '/api/sync' && request.method === 'POST') {
        const payload = (await request.json()) as SyncPayload;
        const result = await syncLibrary(env.DB, payload);
        const settings = await loadSettings(env.DB);
        if (settings.gdrive?.enabled && settings.gdrive.autoBackupOnSync && isGdriveConfigured(settings.gdrive)) {
          const task = runGoogleDriveBackup(env).catch(() => {});
          if (ctx && typeof ctx.waitUntil === 'function') {
            ctx.waitUntil(task);
          } else {
            await task;
          }
        }
        return json({ ok: true, ...result });
      }

      if (path === '/api/settings' && request.method === 'GET') {
        const settings = await loadSettings(env.DB);
        return json({ ok: true, settings: maskSettingsForClient(settings) });
      }

      if (path === '/api/settings' && request.method === 'PUT') {
        const incoming = (await request.json()) as Partial<CloudSettings>;
        const existing = await loadSettings(env.DB);
        const merged = normalizeSettings(incoming, existing);
        await saveSettings(env.DB, merged);
        return json({ ok: true, settings: maskSettingsForClient(merged) });
      }

      if (path === '/api/status' && request.method === 'GET') {
        const [settings, counts, logs] = await Promise.all([
          loadSettings(env.DB),
          getLibraryCounts(env.DB),
          getRecentLogs(env.DB, 20),
        ]);
        const now = Date.now();
        const ruleStatus = settings.rules.map((r) => ({
          id: r.id,
          name: r.name,
          enabled: r.enabled,
          recipientEmail: r.recipientEmail,
          nextRun: settings.enabled && r.enabled ? computeNextRunIso(r, now) : null,
          lastSentAt: r.lastSentAt || 0,
        }));
        return json({
          ok: true,
          enabled: settings.enabled,
          provider: settings.email.provider,
          hasProviderApiKey: Boolean(
            settings.email.providerApiKey ||
              (settings.email.provider === 'resend' && env.RESEND_API_KEY) ||
              (settings.email.provider === 'brevo' && env.BREVO_API_KEY) ||
              (settings.email.provider === 'cloudflare' && env.EMAIL),
          ),
          ...counts,
          rules: ruleStatus,
          logs,
          gdrive: {
            enabled: Boolean(settings.gdrive?.enabled),
            autoBackupOnSync: Boolean(settings.gdrive?.autoBackupOnSync),
            configured: isGdriveConfigured(settings.gdrive),
            folderName: settings.gdrive?.folderName || 'Readwiser Backups',
            format: settings.gdrive?.format || 'both',
            lastBackupAt: settings.gdrive?.lastBackupAt || 0,
            lastBackupError: settings.gdrive?.lastBackupError || '',
            lastBackupFiles: settings.gdrive?.lastBackupFiles || [],
          },
        });
      }

      if (path === '/api/highlights' && request.method === 'GET') {
        const bookHash = url.searchParams.get('bookHash') || undefined;
        const highlights = await loadAllHighlights(env.DB, bookHash);
        return json({ ok: true, count: highlights.length, highlights });
      }

      if (path === '/api/reset-cycle' && request.method === 'POST') {
        let ruleId: string | undefined;
        try {
          const body = (await request.json()) as { ruleId?: string };
          ruleId = body.ruleId;
        } catch {
          // Optional body
        }
        await resetSentIds(env.DB, ruleId);
        return json({ ok: true, message: ruleId ? `Cycle reset for ${ruleId}` : 'All cycles reset' });
      }

      if (path === '/api/test-email' && request.method === 'POST') {
        const body = (await request.json().catch(() => ({}))) as {
          recipientEmail?: string;
        };
        const settings = await loadSettings(env.DB);
        const counts = await getLibraryCounts(env.DB);
        const target =
          body.recipientEmail || settings.rules.find((r) => r.recipientEmail)?.recipientEmail || '';
        const recipients = parseRecipients(target);
        if (recipients.length === 0) {
          return json({ ok: false, error: 'Add a recipient email to at least one rule first.' }, 400);
        }
        const email = formatTestEmail(counts.totalBooks, counts.totalHighlights);
        await dispatchEmail(env, settings.email, recipients, email);
        await logDelivery(env.DB, {
          ruleId: 'test',
          ruleName: 'Test Email',
          recipient: recipients.join(', '),
          subject: email.subject,
          highlightCount: 0,
          slotKey: '',
          status: 'ok',
        });
        return json({ ok: true, message: `Test email sent to ${recipients.join(', ')}` });
      }

      if (path === '/api/send-now' && request.method === 'POST') {
        const body = (await request.json().catch(() => ({}))) as {
          ruleId?: string;
          highlightIds?: string[];
          recipientEmail?: string;
        };
        const settings = await loadSettings(env.DB);
        const rule =
          settings.rules.find((r) => r.id === body.ruleId) ||
          settings.rules[0];
        if (!rule) {
          return json({ ok: false, error: 'No rules configured.' }, 400);
        }
        const result = await runRule(env, settings, rule, {
          explicitHighlightIds: body.highlightIds,
          overrideRecipient: body.recipientEmail,
          persistLastSent: !body.highlightIds?.length,
        });
        return json(result, result.ok ? 200 : 400);
      }

      if (path === '/api/gdrive-backup' && request.method === 'POST') {
        const result = await runGoogleDriveBackup(env);
        const latest = await loadSettings(env.DB);
        return json({ ...result, settings: maskSettingsForClient(latest) }, result.ok ? 200 : 400);
      }

      if (path === '/api/gdrive-exchange' && request.method === 'POST') {
        const body = (await request.json().catch(() => ({}))) as {
          clientId?: string;
          clientSecret?: string;
          code?: string;
          redirectUri?: string;
        };
        const settings = await loadSettings(env.DB);
        const gd = { ...defaultGdriveConfig(), ...(settings.gdrive ?? {}) };
        const clientId = (body.clientId || gd.clientId || '').trim();
        const clientSecret =
          body.clientSecret && !body.clientSecret.startsWith('••••')
            ? body.clientSecret.trim()
            : gd.clientSecret;
        const code = (body.code || '').trim();
        if (!clientId || !clientSecret || !code) {
          return json(
            { ok: false, error: 'Client ID, Client Secret, and Authorization Code are required.' },
            400,
          );
        }
        const refreshToken = await exchangeGoogleAuthCode(
          clientId,
          clientSecret,
          code,
          body.redirectUri || 'https://developers.google.com/oauthplayground',
        );
        settings.gdrive = {
          ...gd,
          clientId,
          clientSecret,
          refreshToken,
        };
        await saveSettings(env.DB, settings);
        return json({
          ok: true,
          message: 'Google OAuth refresh token saved to Cloudflare D1.',
          settings: maskSettingsForClient(settings),
        });
      }

      return json({ ok: false, error: `Not found: ${path}` }, 404);
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      return json({ ok: false, error: msg }, 500);
    }
  },

  async scheduled(controller: ScheduledController, env: Env, ctx: ExecutionContext): Promise<void> {
    ctx.waitUntil(
      (async () => {
        const now = controller.scheduledTime || Date.now();
        const settings = await loadSettings(env.DB);
        if (!settings.enabled) return;

        for (const rule of settings.rules) {
          const slotKey = findDueSlotKey(rule, now, 2);
          if (!slotKey) continue;

          const claimed = await claimDispatchSlot(env.DB, slotKey, now);
          if (!claimed) continue;

          await runRule(env, settings, rule, { slotKey, persistLastSent: true });
        }

        // Light housekeeping once per day at 03:17 UTC
        const d = new Date(now);
        if (d.getUTCHours() === 3 && d.getUTCMinutes() === 17) {
          await pruneOldDispatchSlots(env.DB, now);
        }
      })(),
    );
  },
};
