import type {
  CloudflareEmailBinding,
  EmailProviderConfig,
  EmailRule,
  FormattedEmail,
  StoredHighlight,
} from './types';

function escapeHtml(s: string): string {
  return (s || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function sanitizeHeader(s: string): string {
  return (s || '').replace(/[\r\n]+/g, ' ').trim();
}

function colorHex(color: string): string {
  const c = (color || '').trim().toLowerCase();
  if (/^#[0-9a-f]{3}([0-9a-f]{3})?$/.test(c)) return c;
  switch (c) {
    case 'red':
      return '#ef4444';
    case 'green':
      return '#22c55e';
    case 'blue':
      return '#3b82f6';
    case 'violet':
      return '#8b5cf6';
    case 'yellow':
    default:
      return '#eab308';
  }
}

function displayText(h: StoredHighlight): string {
  if (h.text.trim()) return h.text;
  if (h.type === 'bookmark') return h.page >= 0 ? `Bookmark — Page ${h.page}` : 'Bookmark';
  return h.note;
}

export function formatDigestEmail(
  rule: EmailRule,
  items: StoredHighlight[],
  nowMs = Date.now(),
): FormattedEmail {
  const byBook = new Map<string, { title: string; author: string; items: StoredHighlight[] }>();
  for (const item of items) {
    const existing = byBook.get(item.bookHash);
    if (existing) {
      existing.items.push(item);
    } else {
      byBook.set(item.bookHash, {
        title: item.bookTitle || 'Untitled Book',
        author: item.bookAuthor || '',
        items: [item],
      });
    }
  }

  const bookTitles = Array.from(byBook.values()).map((b) => b.title);
  const booksLabel =
    bookTitles.join(', ').length > 80 ? `${byBook.size} books` : bookTitles.join(', ') || 'Readest';
  const dateStr = new Intl.DateTimeFormat('en-US', {
    timeZone: rule.timezone || 'UTC',
    month: 'short',
    day: 'numeric',
    year: 'numeric',
  }).format(new Date(nowMs));

  const template = rule.subjectTemplate?.trim() || 'Readwiser — {count} highlight(s) from {books}';
  const subject = sanitizeHeader(
    template
      .replace(/\{count\}/g, String(items.length))
      .replace(/\{books\}/g, booksLabel)
      .replace(/\{date\}/g, dateStr)
      .replace(/\{rule\}/g, rule.name || 'Digest'),
  );

  const txtLines: string[] = [
    `Readwiser · ${rule.name} (${dateStr})`,
    `${items.length} highlight(s) from ${byBook.size} book(s)`,
    '',
  ];

  const htmlSections: string[] = [];
  for (const group of byBook.values()) {
    txtLines.push(`=== ${group.title}${group.author ? ` — ${group.author}` : ''} ===`);
    txtLines.push('');

    htmlSections.push(
      `<h2 style="font-size:16px;font-weight:600;color:#111827;margin:22px 0 4px;">${escapeHtml(group.title)}</h2>` +
        (group.author
          ? `<div style="font-size:13px;color:#6b7280;margin-bottom:10px;">${escapeHtml(group.author)}</div>`
          : ''),
    );

    for (const h of group.items) {
      const content = displayText(h);
      const showNote = rule.includeNotes !== false && Boolean(h.note.trim()) && content !== h.note;
      txtLines.push(`> ${content}`);
      const meta: string[] = [];
      if (h.page >= 0) meta.push(`Page ${h.page}`);
      if (h.type) meta.push(h.type);
      if (h.color) meta.push(h.color);
      if (showNote) txtLines.push(`  Note: ${h.note}`);
      if (meta.length) txtLines.push(`  [${meta.join(' · ')}]`);
      txtLines.push('');

      htmlSections.push(
        `<div style="border-left:4px solid ${colorHex(h.color)};background:#f9fafb;padding:12px 16px;border-radius:0 8px 8px 0;margin:10px 0;">` +
          `<div style="font-size:15px;line-height:1.58;color:#111827;white-space:pre-wrap;">${escapeHtml(content)}</div>` +
          (showNote
            ? `<div style="margin-top:8px;padding-top:8px;border-top:1px dashed #d1d5db;font-size:13px;color:#374151;white-space:pre-wrap;"><strong>Note:</strong> ${escapeHtml(h.note)}</div>`
            : '') +
          (meta.length
            ? `<div style="margin-top:6px;font-size:11px;color:#6b7280;">${escapeHtml(meta.join(' · '))}</div>`
            : '') +
          `</div>`,
      );
    }
  }

  txtLines.push('— Sent automatically from Cloudflare D1 by Readwiser');

  const html =
    `<!DOCTYPE html><html><body style="margin:0;padding:24px;background:#f4f5f7;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;color:#1f2937;">` +
    `<div style="max-width:640px;margin:0 auto;background:#ffffff;border-radius:12px;padding:28px;border:1px solid #e5e7eb;">` +
    `<div style="border-bottom:1px solid #e5e7eb;padding-bottom:14px;margin-bottom:18px;">` +
    `<div style="font-size:20px;font-weight:700;color:#111827;">Readwiser · ${escapeHtml(rule.name)}</div>` +
    `<div style="font-size:13px;color:#6b7280;margin-top:4px;">${items.length} highlight${items.length === 1 ? '' : 's'} · ${byBook.size} book${byBook.size === 1 ? '' : 's'} · ${escapeHtml(dateStr)}</div>` +
    `</div>` +
    htmlSections.join('') +
    `<div style="margin-top:26px;padding-top:12px;border-top:1px solid #e5e7eb;font-size:11px;color:#9ca3af;text-align:center;">Sent automatically from Cloudflare D1 by Readwiser</div>` +
    `</div></body></html>`;

  return { subject, plainText: txtLines.join('\n'), html };
}

export function formatTestEmail(bookCount: number, highlightCount: number): FormattedEmail {
  const now = new Date().toISOString();
  return {
    subject: 'Readwiser Cloudflare Test — Connection Successful',
    plainText:
      `Your Readwiser Cloudflare Worker + D1 email setup is working!\n\n` +
      `Database contents: ${bookCount} book(s), ${highlightCount} highlight(s).\n` +
      `Sent at: ${now}\n`,
    html:
      `<!DOCTYPE html><html><body style="font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;padding:24px;color:#111827;">` +
      `<h2 style="margin:0 0 8px;">Readwiser Cloudflare Test</h2>` +
      `<p>Your Cloudflare Worker + D1 email dispatcher is configured properly.</p>` +
      `<p style="color:#4b5563;font-size:14px;">Database contents: <strong>${bookCount}</strong> book(s), <strong>${highlightCount}</strong> highlight(s).<br/>Sent at: ${escapeHtml(now)}</p>` +
      `</body></html>`,
  };
}

export interface DispatchEnv {
  EMAIL?: CloudflareEmailBinding;
  RESEND_API_KEY?: string;
  BREVO_API_KEY?: string;
  WEBHOOK_SECRET?: string;
}

export async function dispatchEmail(
  env: DispatchEnv,
  providerCfg: EmailProviderConfig,
  recipients: string[],
  email: FormattedEmail,
): Promise<string> {
  if (recipients.length === 0) {
    throw new Error('No valid recipient email address configured');
  }
  const fromEmail = providerCfg.fromEmail.trim();
  const fromName = (providerCfg.fromName || 'Readwiser').trim();
  const formattedFrom = fromEmail
    ? (fromName ? `${sanitizeHeader(fromName)} <${fromEmail}>` : fromEmail)
    : '';

  switch (providerCfg.provider) {
    case 'cloudflare': {
      if (!env.EMAIL) {
        throw new Error(
          'Cloudflare EMAIL binding is missing. Uncomment [[send_email]] name = "EMAIL" in wrangler.toml and redeploy, or switch provider to Resend/Brevo.',
        );
      }
      if (!fromEmail) {
        throw new Error('From email is required (must belong to your onboarded Cloudflare domain).');
      }
      const res = await env.EMAIL.send({
        from: fromName ? { email: fromEmail, name: fromName } : fromEmail,
        to: recipients.length === 1 ? recipients[0] : recipients,
        subject: email.subject,
        html: email.html,
        text: email.plainText,
      });
      return res?.messageId || 'cf-sent';
    }

    case 'resend': {
      const apiKey = (providerCfg.providerApiKey || env.RESEND_API_KEY || '').trim();
      if (!apiKey) {
        throw new Error('Resend API key missing (enter it in Readest or set RESEND_API_KEY secret).');
      }
      const sender = formattedFrom || (fromName ? `${sanitizeHeader(fromName)} <onboarding@resend.dev>` : 'onboarding@resend.dev');
      const resp = await fetch('https://api.resend.com/emails', {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${apiKey}`,
          'Content-Type': 'application/json',
          'User-Agent': 'Readwiser-Cloudflare/2.0',
        },
        body: JSON.stringify({
          from: sender,
          to: recipients,
          subject: email.subject,
          html: email.html,
          text: email.plainText,
        }),
      });
      const body = await resp.text();
      if (!resp.ok) {
        throw new Error(`Resend HTTP ${resp.status}: ${body.slice(0, 300)}`);
      }
      try {
        const parsed = JSON.parse(body) as { id?: string };
        return parsed.id || 'resend-sent';
      } catch {
        return 'resend-sent';
      }
    }

    case 'brevo': {
      const apiKey = (providerCfg.providerApiKey || env.BREVO_API_KEY || '').trim();
      if (!apiKey) {
        throw new Error('Brevo API key missing (enter it in Readest or set BREVO_API_KEY secret).');
      }
      if (!fromEmail) {
        throw new Error('From email is required for Brevo (must be a verified Brevo sender).');
      }
      const resp = await fetch('https://api.brevo.com/v3/smtp/email', {
        method: 'POST',
        headers: {
          'api-key': apiKey,
          accept: 'application/json',
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({
          sender: { name: fromName, email: fromEmail },
          to: recipients.map((r) => ({ email: r })),
          subject: email.subject,
          htmlContent: email.html,
          textContent: email.plainText,
        }),
      });
      const body = await resp.text();
      if (!resp.ok) {
        throw new Error(`Brevo HTTP ${resp.status}: ${body.slice(0, 300)}`);
      }
      return 'brevo-sent';
    }

    case 'webhook': {
      const url = providerCfg.webhookUrl.trim();
      if (!url || !/^https?:\/\//i.test(url)) {
        throw new Error('Valid webhook URL is required.');
      }
      const headers: Record<string, string> = { 'Content-Type': 'application/json' };
      const secret = (providerCfg.providerApiKey || env.WEBHOOK_SECRET || '').trim();
      if (secret) headers['X-Readwiser-Secret'] = secret;
      const resp = await fetch(url, {
        method: 'POST',
        headers,
        body: JSON.stringify({
          from: { email: fromEmail, name: fromName },
          to: recipients,
          subject: email.subject,
          html: email.html,
          text: email.plainText,
        }),
      });
      if (!resp.ok) {
        const body = await resp.text();
        throw new Error(`Webhook HTTP ${resp.status}: ${body.slice(0, 300)}`);
      }
      return 'webhook-sent';
    }

    default:
      throw new Error(`Unsupported email provider: ${String(providerCfg.provider)}`);
  }
}
