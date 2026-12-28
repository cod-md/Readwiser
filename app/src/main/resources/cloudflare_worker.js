// src/types.ts
function defaultRule(timezone = "UTC") {
  return {
    id: "default",
    name: "Daily Digest",
    enabled: true,
    recipientEmail: "",
    timezone,
    scheduleTimes: ["08:00"],
    daysOfWeek: [0, 1, 2, 3, 4, 5, 6],
    digestMode: "RANDOM",
    maxPerEmail: 5,
    avoidRepeats: true,
    withNotesOnly: false,
    includeNotes: true,
    allowedTypes: ["annotation", "excerpt"],
    allowedColors: [],
    selectedBookHashes: [],
    selectedHighlightIds: [],
    subjectTemplate: "Readwiser \u2014 {count} highlight(s) from {books}",
    lastSentAt: 0
  };
}
function defaultGdriveConfig() {
  return {
    enabled: false,
    autoBackupOnSync: true,
    clientId: "",
    clientSecret: "",
    refreshToken: "",
    folderName: "Readwiser Backups",
    format: "both",
    lastBackupAt: 0,
    lastBackupError: "",
    lastBackupFiles: []
  };
}
function defaultSettings() {
  return {
    enabled: false,
    timezone: "UTC",
    email: {
      provider: "resend",
      fromEmail: "",
      fromName: "Readwiser",
      providerApiKey: "",
      webhookUrl: ""
    },
    rules: [defaultRule("UTC")],
    gdrive: defaultGdriveConfig()
  };
}
function sanitizeTimezone(tz) {
  if (typeof tz !== "string" || !tz.trim()) return "UTC";
  const candidate = tz.trim();
  try {
    new Intl.DateTimeFormat("en-US", { timeZone: candidate });
    return candidate;
  } catch {
    return "UTC";
  }
}
function normalizeRule(raw, fallbackTz, idx = 0) {
  const base = defaultRule(fallbackTz);
  const mode = raw.digestMode;
  const validMode = mode === "RANDOM" || mode === "SELECTED_ONLY" || mode === "NEW_ONLY" || mode === "ALL_MATCHING" ? mode : "RANDOM";
  const times = Array.isArray(raw.scheduleTimes) ? Array.from(
    new Set(
      raw.scheduleTimes.map((t) => typeof t === "string" ? t.trim() : "").filter((t) => /^([01]\d|2[0-3]):[0-5]\d$/.test(t))
    )
  ).sort() : base.scheduleTimes;
  const days = Array.isArray(raw.daysOfWeek) ? Array.from(
    new Set(raw.daysOfWeek.map((d) => Number(d)).filter((d) => Number.isInteger(d) && d >= 0 && d <= 6))
  ).sort((a, b) => a - b) : base.daysOfWeek;
  return {
    id: typeof raw.id === "string" && raw.id.trim() ? raw.id.trim() : `rule_${idx + 1}`,
    name: typeof raw.name === "string" && raw.name.trim() ? raw.name.trim() : `Rule ${idx + 1}`,
    enabled: typeof raw.enabled === "boolean" ? raw.enabled : true,
    recipientEmail: typeof raw.recipientEmail === "string" ? raw.recipientEmail.trim() : "",
    timezone: sanitizeTimezone(raw.timezone ?? fallbackTz),
    scheduleTimes: times,
    daysOfWeek: days,
    digestMode: validMode,
    maxPerEmail: Math.max(1, Math.min(200, Math.floor(Number(raw.maxPerEmail) || 5))),
    avoidRepeats: typeof raw.avoidRepeats === "boolean" ? raw.avoidRepeats : true,
    withNotesOnly: Boolean(raw.withNotesOnly),
    includeNotes: typeof raw.includeNotes === "boolean" ? raw.includeNotes : true,
    allowedTypes: cleanStringArray(raw.allowedTypes, base.allowedTypes),
    allowedColors: cleanStringArray(raw.allowedColors, []),
    selectedBookHashes: cleanStringArray(raw.selectedBookHashes, []),
    selectedHighlightIds: cleanStringArray(raw.selectedHighlightIds, []),
    subjectTemplate: typeof raw.subjectTemplate === "string" && raw.subjectTemplate.trim() ? raw.subjectTemplate.trim() : base.subjectTemplate,
    lastSentAt: typeof raw.lastSentAt === "number" && Number.isFinite(raw.lastSentAt) ? raw.lastSentAt : 0
  };
}
function normalizeSettings(incoming, existing) {
  const prev = existing ?? defaultSettings();
  const tz = sanitizeTimezone(incoming.timezone ?? prev.timezone);
  const rawEmail = incoming.email ?? {};
  const p = rawEmail.provider ?? prev.email.provider;
  const provider = p === "resend" || p === "brevo" || p === "cloudflare" || p === "webhook" ? p : "resend";
  let providerApiKey = prev.email.providerApiKey;
  if (typeof rawEmail.providerApiKey === "string") {
    const trimmed = rawEmail.providerApiKey.trim();
    if (trimmed === "__CLEAR__") {
      providerApiKey = "";
    } else if (trimmed.length > 0 && !trimmed.startsWith("\u2022\u2022\u2022\u2022")) {
      providerApiKey = trimmed;
    }
  }
  const rawRules = Array.isArray(incoming.rules) ? incoming.rules : prev.rules;
  const prevById = new Map(prev.rules.map((r) => [r.id, r]));
  const rules = rawRules.map((r, i) => {
    const normalized = normalizeRule(r, tz, i);
    const old = prevById.get(normalized.id);
    if (old && !r.lastSentAt) {
      normalized.lastSentAt = old.lastSentAt ?? 0;
    }
    return normalized;
  });
  const prevGdrive = { ...defaultGdriveConfig(), ...prev.gdrive ?? {} };
  const rawGdrive = incoming.gdrive ?? {};
  const gdriveFormat = rawGdrive.format === "both" || rawGdrive.format === "json" || rawGdrive.format === "markdown" ? rawGdrive.format : prevGdrive.format;
  const mergeSecret = (incomingVal, existingVal) => {
    if (typeof incomingVal !== "string") return existingVal;
    const trimmed = incomingVal.trim();
    if (trimmed === "__CLEAR__") return "";
    if (trimmed.length > 0 && !trimmed.startsWith("\u2022\u2022\u2022\u2022")) return trimmed;
    return existingVal;
  };
  const gdrive = {
    enabled: typeof rawGdrive.enabled === "boolean" ? rawGdrive.enabled : prevGdrive.enabled,
    autoBackupOnSync: typeof rawGdrive.autoBackupOnSync === "boolean" ? rawGdrive.autoBackupOnSync : prevGdrive.autoBackupOnSync,
    clientId: typeof rawGdrive.clientId === "string" ? rawGdrive.clientId.trim() : prevGdrive.clientId,
    clientSecret: mergeSecret(rawGdrive.clientSecret, prevGdrive.clientSecret),
    refreshToken: mergeSecret(rawGdrive.refreshToken, prevGdrive.refreshToken),
    folderName: typeof rawGdrive.folderName === "string" && rawGdrive.folderName.trim() ? rawGdrive.folderName.trim().slice(0, 120) : prevGdrive.folderName || "Readwiser Backups",
    format: gdriveFormat,
    lastBackupAt: prevGdrive.lastBackupAt,
    lastBackupError: prevGdrive.lastBackupError,
    lastBackupFiles: prevGdrive.lastBackupFiles
  };
  return {
    enabled: typeof incoming.enabled === "boolean" ? incoming.enabled : prev.enabled,
    timezone: tz,
    email: {
      provider,
      fromEmail: typeof rawEmail.fromEmail === "string" ? rawEmail.fromEmail.trim() : prev.email.fromEmail,
      fromName: typeof rawEmail.fromName === "string" && rawEmail.fromName.trim() ? rawEmail.fromName.trim() : prev.email.fromName || "Readwiser",
      providerApiKey,
      webhookUrl: typeof rawEmail.webhookUrl === "string" ? rawEmail.webhookUrl.trim() : prev.email.webhookUrl
    },
    rules: rules.length > 0 ? rules : [defaultRule(tz)],
    gdrive
  };
}
function maskSettingsForClient(settings) {
  const key = settings.email.providerApiKey;
  const masked = key ? `\u2022\u2022\u2022\u2022${key.slice(-4)}` : "";
  const gd = { ...defaultGdriveConfig(), ...settings.gdrive ?? {} };
  return {
    ...settings,
    email: {
      ...settings.email,
      providerApiKey: masked,
      hasProviderApiKey: Boolean(key)
    },
    gdrive: {
      ...gd,
      clientSecret: gd.clientSecret ? `\u2022\u2022\u2022\u2022${gd.clientSecret.slice(-4)}` : "",
      refreshToken: gd.refreshToken ? `\u2022\u2022\u2022\u2022${gd.refreshToken.slice(-4)}` : "",
      hasClientSecret: Boolean(gd.clientSecret),
      hasRefreshToken: Boolean(gd.refreshToken)
    }
  };
}
function cleanStringArray(val, fallback) {
  if (!Array.isArray(val)) return [...fallback];
  return Array.from(
    new Set(val.map((v) => typeof v === "string" ? v.trim() : "").filter(Boolean))
  );
}

// src/db.ts
async function loadSettings(db) {
  const row = await db.prepare("SELECT config_json FROM settings WHERE id = 1").first();
  if (!row?.config_json) return defaultSettings();
  try {
    return normalizeSettings(JSON.parse(row.config_json));
  } catch {
    return defaultSettings();
  }
}
async function saveSettings(db, settings) {
  await db.prepare(
    `INSERT INTO settings (id, config_json, updated_at)
       VALUES (1, ?, ?)
       ON CONFLICT(id) DO UPDATE SET config_json = excluded.config_json, updated_at = excluded.updated_at`
  ).bind(JSON.stringify(settings), Date.now()).run();
}
async function syncLibrary(db, payload) {
  const now = Date.now();
  const books = Array.isArray(payload.books) ? payload.books : [];
  const replaceMissing = payload.replaceMissing !== false;
  const statements = [];
  const seenBookHashes = /* @__PURE__ */ new Set();
  const seenHighlightIds = /* @__PURE__ */ new Set();
  let syncedHighlights = 0;
  for (const book of books) {
    const hash = (book.hash || "").trim();
    if (!hash) continue;
    seenBookHashes.add(hash);
    const title = (book.title || "Untitled Book").trim() || "Untitled Book";
    const author = (book.author || "").trim();
    statements.push(
      db.prepare(
        `INSERT INTO books (hash, title, author, updated_at, synced_at, deleted)
           VALUES (?, ?, ?, ?, ?, 0)
           ON CONFLICT(hash) DO UPDATE SET
             title = excluded.title,
             author = excluded.author,
             updated_at = excluded.updated_at,
             synced_at = excluded.synced_at,
             deleted = 0`
      ).bind(hash, title, author, now, now)
    );
    const highlights = Array.isArray(book.highlights) ? book.highlights : [];
    for (const h of highlights) {
      const noteId = (h.id || "").trim();
      if (!noteId) continue;
      const compositeId = `${hash}::${noteId}`;
      seenHighlightIds.add(compositeId);
      syncedHighlights++;
      statements.push(
        db.prepare(
          `INSERT INTO highlights (
               id, book_hash, note_id, type, text, note, color, style, page, cfi, created_at, updated_at, synced_at, deleted
             ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
             ON CONFLICT(id) DO UPDATE SET
               type = excluded.type,
               text = excluded.text,
               note = excluded.note,
               color = excluded.color,
               style = excluded.style,
               page = excluded.page,
               cfi = excluded.cfi,
               created_at = excluded.created_at,
               updated_at = excluded.updated_at,
               synced_at = excluded.synced_at,
               deleted = 0`
        ).bind(
          compositeId,
          hash,
          noteId,
          h.type || "annotation",
          h.text || "",
          h.note || "",
          h.color || "",
          h.style || "",
          Number.isFinite(h.page) ? Math.floor(h.page) : -1,
          h.cfi || "",
          Number(h.createdAt) || 0,
          Number(h.updatedAt) || 0,
          now
        )
      );
    }
  }
  for (let i = 0; i < statements.length; i += 80) {
    await db.batch(statements.slice(i, i + 80));
  }
  const allowEmptyReplace = Boolean(payload.allowEmptyReplace);
  if (replaceMissing && (seenBookHashes.size > 0 || allowEmptyReplace)) {
    await db.prepare("UPDATE books SET deleted = 1 WHERE deleted = 0 AND synced_at < ?").bind(now).run();
    await db.prepare("UPDATE highlights SET deleted = 1 WHERE deleted = 0 AND synced_at < ?").bind(now).run();
  }
  const counts = await getLibraryCounts(db);
  return {
    syncedBooks: seenBookHashes.size,
    syncedHighlights,
    totalBooks: counts.totalBooks,
    totalHighlights: counts.totalHighlights,
    syncedAt: now
  };
}
async function getLibraryCounts(db) {
  const b = await db.prepare("SELECT COUNT(*) AS cnt, MAX(synced_at) AS max_sync FROM books WHERE deleted = 0").first();
  const h = await db.prepare(
    `SELECT COUNT(*) AS cnt
       FROM highlights h
       JOIN books b ON b.hash = h.book_hash
       WHERE h.deleted = 0 AND b.deleted = 0`
  ).first();
  return {
    totalBooks: Number(b?.cnt ?? 0),
    totalHighlights: Number(h?.cnt ?? 0),
    lastSyncedAt: Number(b?.max_sync ?? 0)
  };
}
async function loadAllHighlights(db, bookHash) {
  const query = bookHash ? db.prepare(
    `SELECT h.id, h.book_hash, b.title, b.author, h.note_id, h.type, h.text, h.note,
                  h.color, h.style, h.page, h.cfi, h.created_at, h.updated_at
           FROM highlights h
           JOIN books b ON b.hash = h.book_hash
           WHERE h.deleted = 0 AND b.deleted = 0 AND h.book_hash = ?
           ORDER BY h.page ASC, h.created_at ASC`
  ).bind(bookHash) : db.prepare(
    `SELECT h.id, h.book_hash, b.title, b.author, h.note_id, h.type, h.text, h.note,
                h.color, h.style, h.page, h.cfi, h.created_at, h.updated_at
         FROM highlights h
         JOIN books b ON b.hash = h.book_hash
         WHERE h.deleted = 0 AND b.deleted = 0
         ORDER BY b.title COLLATE NOCASE ASC, h.page ASC, h.created_at ASC`
  );
  const res = await query.all();
  return (res.results ?? []).map((r) => ({
    id: r.id,
    bookHash: r.book_hash,
    bookTitle: r.title,
    bookAuthor: r.author,
    noteId: r.note_id,
    type: r.type,
    text: r.text,
    note: r.note,
    color: r.color,
    style: r.style,
    page: Number(r.page ?? -1),
    cfi: r.cfi,
    createdAt: Number(r.created_at ?? 0),
    updatedAt: Number(r.updated_at ?? 0)
  }));
}
async function loadSentIds(db, ruleId) {
  const res = await db.prepare("SELECT highlight_id FROM sent_state WHERE rule_id = ?").bind(ruleId).all();
  return new Set((res.results ?? []).map((r) => r.highlight_id));
}
async function resetSentIds(db, ruleId) {
  if (ruleId) {
    await db.prepare("DELETE FROM sent_state WHERE rule_id = ?").bind(ruleId).run();
  } else {
    await db.prepare("DELETE FROM sent_state").run();
  }
}
async function recordSentHighlights(db, ruleId, highlightIds, slotKey, resetBefore, sentAt) {
  const stmts = [];
  if (resetBefore) {
    stmts.push(db.prepare("DELETE FROM sent_state WHERE rule_id = ?").bind(ruleId));
  }
  for (const id of highlightIds) {
    stmts.push(
      db.prepare(
        `INSERT INTO sent_state (rule_id, highlight_id, sent_at, slot_key)
           VALUES (?, ?, ?, ?)
           ON CONFLICT(rule_id, highlight_id) DO UPDATE SET
             sent_at = excluded.sent_at,
             slot_key = excluded.slot_key`
      ).bind(ruleId, id, sentAt, slotKey)
    );
  }
  for (let i = 0; i < stmts.length; i += 80) {
    await db.batch(stmts.slice(i, i + 80));
  }
}
async function claimDispatchSlot(db, slotKey, nowMs) {
  const res = await db.prepare("INSERT OR IGNORE INTO dispatch_slots (slot_key, dispatched_at) VALUES (?, ?)").bind(slotKey, nowMs).run();
  return Number(res.meta?.changes ?? 0) > 0;
}
async function pruneOldDispatchSlots(db, nowMs) {
  const cutoff = nowMs - 14 * 24 * 60 * 60 * 1e3;
  await db.prepare("DELETE FROM dispatch_slots WHERE dispatched_at < ?").bind(cutoff).run();
}
async function logDelivery(db, entry) {
  await db.prepare(
    `INSERT INTO delivery_log (
         rule_id, rule_name, recipient, subject, highlight_count, slot_key, status, error, created_at
       ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`
  ).bind(
    entry.ruleId,
    entry.ruleName,
    entry.recipient,
    entry.subject,
    entry.highlightCount,
    entry.slotKey,
    entry.status,
    entry.error || "",
    entry.createdAt ?? Date.now()
  ).run();
}
async function getRecentLogs(db, limit = 25) {
  const res = await db.prepare(
    `SELECT id, rule_id, rule_name, recipient, subject, highlight_count, slot_key, status, error, created_at
       FROM delivery_log
       ORDER BY created_at DESC
       LIMIT ?`
  ).bind(Math.min(100, Math.max(1, limit))).all();
  return res.results ?? [];
}

// src/email.ts
function escapeHtml(s) {
  return (s || "").replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;").replace(/'/g, "&#39;");
}
function sanitizeHeader(s) {
  return (s || "").replace(/[\r\n]+/g, " ").trim();
}
function colorHex(color) {
  const c = (color || "").trim().toLowerCase();
  if (/^#[0-9a-f]{3}([0-9a-f]{3})?$/.test(c)) return c;
  switch (c) {
    case "red":
      return "#ef4444";
    case "green":
      return "#22c55e";
    case "blue":
      return "#3b82f6";
    case "violet":
      return "#8b5cf6";
    case "yellow":
    default:
      return "#eab308";
  }
}
function displayText(h) {
  if (h.text.trim()) return h.text;
  if (h.type === "bookmark") return h.page >= 0 ? `Bookmark \u2014 Page ${h.page}` : "Bookmark";
  return h.note;
}
function formatDigestEmail(rule, items, nowMs = Date.now()) {
  const byBook = /* @__PURE__ */ new Map();
  for (const item of items) {
    const existing = byBook.get(item.bookHash);
    if (existing) {
      existing.items.push(item);
    } else {
      byBook.set(item.bookHash, {
        title: item.bookTitle || "Untitled Book",
        author: item.bookAuthor || "",
        items: [item]
      });
    }
  }
  const bookTitles = Array.from(byBook.values()).map((b) => b.title);
  const booksLabel = bookTitles.join(", ").length > 80 ? `${byBook.size} books` : bookTitles.join(", ") || "Readest";
  const dateStr = new Intl.DateTimeFormat("en-US", {
    timeZone: rule.timezone || "UTC",
    month: "short",
    day: "numeric",
    year: "numeric"
  }).format(new Date(nowMs));
  const template = rule.subjectTemplate?.trim() || "Readwiser \u2014 {count} highlight(s) from {books}";
  const subject = sanitizeHeader(
    template.replace(/\{count\}/g, String(items.length)).replace(/\{books\}/g, booksLabel).replace(/\{date\}/g, dateStr).replace(/\{rule\}/g, rule.name || "Digest")
  );
  const txtLines = [
    `Readwiser \xB7 ${rule.name} (${dateStr})`,
    `${items.length} highlight(s) from ${byBook.size} book(s)`,
    ""
  ];
  const htmlSections = [];
  for (const group of byBook.values()) {
    txtLines.push(`=== ${group.title}${group.author ? ` \u2014 ${group.author}` : ""} ===`);
    txtLines.push("");
    htmlSections.push(
      `<h2 style="font-size:16px;font-weight:600;color:#111827;margin:22px 0 4px;">${escapeHtml(group.title)}</h2>` + (group.author ? `<div style="font-size:13px;color:#6b7280;margin-bottom:10px;">${escapeHtml(group.author)}</div>` : "")
    );
    for (const h of group.items) {
      const content = displayText(h);
      const showNote = rule.includeNotes !== false && Boolean(h.note.trim()) && content !== h.note;
      txtLines.push(`> ${content}`);
      const meta = [];
      if (h.page >= 0) meta.push(`Page ${h.page}`);
      if (h.type) meta.push(h.type);
      if (h.color) meta.push(h.color);
      if (showNote) txtLines.push(`  Note: ${h.note}`);
      if (meta.length) txtLines.push(`  [${meta.join(" \xB7 ")}]`);
      txtLines.push("");
      htmlSections.push(
        `<div style="border-left:4px solid ${colorHex(h.color)};background:#f9fafb;padding:12px 16px;border-radius:0 8px 8px 0;margin:10px 0;"><div style="font-size:15px;line-height:1.58;color:#111827;white-space:pre-wrap;">${escapeHtml(content)}</div>` + (showNote ? `<div style="margin-top:8px;padding-top:8px;border-top:1px dashed #d1d5db;font-size:13px;color:#374151;white-space:pre-wrap;"><strong>Note:</strong> ${escapeHtml(h.note)}</div>` : "") + (meta.length ? `<div style="margin-top:6px;font-size:11px;color:#6b7280;">${escapeHtml(meta.join(" \xB7 "))}</div>` : "") + `</div>`
      );
    }
  }
  txtLines.push("\u2014 Sent automatically from Cloudflare D1 by Readwiser");
  const html = `<!DOCTYPE html><html><body style="margin:0;padding:24px;background:#f4f5f7;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;color:#1f2937;"><div style="max-width:640px;margin:0 auto;background:#ffffff;border-radius:12px;padding:28px;border:1px solid #e5e7eb;"><div style="border-bottom:1px solid #e5e7eb;padding-bottom:14px;margin-bottom:18px;"><div style="font-size:20px;font-weight:700;color:#111827;">Readwiser \xB7 ${escapeHtml(rule.name)}</div><div style="font-size:13px;color:#6b7280;margin-top:4px;">${items.length} highlight${items.length === 1 ? "" : "s"} \xB7 ${byBook.size} book${byBook.size === 1 ? "" : "s"} \xB7 ${escapeHtml(dateStr)}</div></div>` + htmlSections.join("") + `<div style="margin-top:26px;padding-top:12px;border-top:1px solid #e5e7eb;font-size:11px;color:#9ca3af;text-align:center;">Sent automatically from Cloudflare D1 by Readwiser</div></div></body></html>`;
  return { subject, plainText: txtLines.join("\n"), html };
}
function formatTestEmail(bookCount, highlightCount) {
  const now = (/* @__PURE__ */ new Date()).toISOString();
  return {
    subject: "Readwiser Cloudflare Test \u2014 Connection Successful",
    plainText: `Your Readwiser Cloudflare Worker + D1 email setup is working!

Database contents: ${bookCount} book(s), ${highlightCount} highlight(s).
Sent at: ${now}
`,
    html: `<!DOCTYPE html><html><body style="font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;padding:24px;color:#111827;"><h2 style="margin:0 0 8px;">Readwiser Cloudflare Test</h2><p>Your Cloudflare Worker + D1 email dispatcher is configured properly.</p><p style="color:#4b5563;font-size:14px;">Database contents: <strong>${bookCount}</strong> book(s), <strong>${highlightCount}</strong> highlight(s).<br/>Sent at: ${escapeHtml(now)}</p></body></html>`
  };
}
async function dispatchEmail(env, providerCfg, recipients, email) {
  if (recipients.length === 0) {
    throw new Error("No valid recipient email address configured");
  }
  const fromEmail = providerCfg.fromEmail.trim();
  const fromName = (providerCfg.fromName || "Readwiser").trim();
  const formattedFrom = fromEmail ? fromName ? `${sanitizeHeader(fromName)} <${fromEmail}>` : fromEmail : "";
  switch (providerCfg.provider) {
    case "cloudflare": {
      if (!env.EMAIL) {
        throw new Error(
          'Cloudflare EMAIL binding is missing. Uncomment [[send_email]] name = "EMAIL" in wrangler.toml and redeploy, or switch provider to Resend/Brevo.'
        );
      }
      if (!fromEmail) {
        throw new Error("From email is required (must belong to your onboarded Cloudflare domain).");
      }
      const res = await env.EMAIL.send({
        from: fromName ? { email: fromEmail, name: fromName } : fromEmail,
        to: recipients.length === 1 ? recipients[0] : recipients,
        subject: email.subject,
        html: email.html,
        text: email.plainText
      });
      return res?.messageId || "cf-sent";
    }
    case "resend": {
      const apiKey = (providerCfg.providerApiKey || env.RESEND_API_KEY || "").trim();
      if (!apiKey) {
        throw new Error("Resend API key missing (enter it in Readest or set RESEND_API_KEY secret).");
      }
      const sender = formattedFrom || (fromName ? `${sanitizeHeader(fromName)} <onboarding@resend.dev>` : "onboarding@resend.dev");
      const resp = await fetch("https://api.resend.com/emails", {
        method: "POST",
        headers: {
          Authorization: `Bearer ${apiKey}`,
          "Content-Type": "application/json",
          "User-Agent": "Readwiser-Cloudflare/2.0"
        },
        body: JSON.stringify({
          from: sender,
          to: recipients,
          subject: email.subject,
          html: email.html,
          text: email.plainText
        })
      });
      const body = await resp.text();
      if (!resp.ok) {
        throw new Error(`Resend HTTP ${resp.status}: ${body.slice(0, 300)}`);
      }
      try {
        const parsed = JSON.parse(body);
        return parsed.id || "resend-sent";
      } catch {
        return "resend-sent";
      }
    }
    case "brevo": {
      const apiKey = (providerCfg.providerApiKey || env.BREVO_API_KEY || "").trim();
      if (!apiKey) {
        throw new Error("Brevo API key missing (enter it in Readest or set BREVO_API_KEY secret).");
      }
      if (!fromEmail) {
        throw new Error("From email is required for Brevo (must be a verified Brevo sender).");
      }
      const resp = await fetch("https://api.brevo.com/v3/smtp/email", {
        method: "POST",
        headers: {
          "api-key": apiKey,
          accept: "application/json",
          "Content-Type": "application/json"
        },
        body: JSON.stringify({
          sender: { name: fromName, email: fromEmail },
          to: recipients.map((r) => ({ email: r })),
          subject: email.subject,
          htmlContent: email.html,
          textContent: email.plainText
        })
      });
      const body = await resp.text();
      if (!resp.ok) {
        throw new Error(`Brevo HTTP ${resp.status}: ${body.slice(0, 300)}`);
      }
      return "brevo-sent";
    }
    case "webhook": {
      const url = providerCfg.webhookUrl.trim();
      if (!url || !/^https?:\/\//i.test(url)) {
        throw new Error("Valid webhook URL is required.");
      }
      const headers = { "Content-Type": "application/json" };
      const secret = (providerCfg.providerApiKey || env.WEBHOOK_SECRET || "").trim();
      if (secret) headers["X-Readwiser-Secret"] = secret;
      const resp = await fetch(url, {
        method: "POST",
        headers,
        body: JSON.stringify({
          from: { email: fromEmail, name: fromName },
          to: recipients,
          subject: email.subject,
          html: email.html,
          text: email.plainText
        })
      });
      if (!resp.ok) {
        const body = await resp.text();
        throw new Error(`Webhook HTTP ${resp.status}: ${body.slice(0, 300)}`);
      }
      return "webhook-sent";
    }
    default:
      throw new Error(`Unsupported email provider: ${String(providerCfg.provider)}`);
  }
}

// src/gdrive.ts
function escapeDriveQueryValue(value) {
  return value.replace(/\\/g, "\\\\").replace(/'/g, "\\'");
}
function groupHighlightsByBook(highlights) {
  const byHash = /* @__PURE__ */ new Map();
  for (const h of highlights) {
    let group = byHash.get(h.bookHash);
    if (!group) {
      group = {
        hash: h.bookHash,
        title: h.bookTitle || "Untitled Book",
        author: h.bookAuthor || "",
        highlights: []
      };
      byHash.set(h.bookHash, group);
    }
    group.highlights.push(h);
  }
  const groups = Array.from(byHash.values()).sort((a, b) => a.title.localeCompare(b.title));
  for (const g of groups) {
    g.highlights.sort((a, b) => {
      const pa = Number(a.page) || 0;
      const pb = Number(b.page) || 0;
      if (pa !== pb) return pa - pb;
      return (a.createdAt || 0) - (b.createdAt || 0);
    });
  }
  return groups;
}
function buildJsonBackup(highlights, generatedAt = Date.now()) {
  const books = groupHighlightsByBook(highlights);
  const payload = {
    source: "Readwiser",
    version: 1,
    generatedAt: new Date(generatedAt).toISOString(),
    bookCount: books.length,
    highlightCount: highlights.length,
    books: books.map((b) => ({
      hash: b.hash,
      title: b.title,
      author: b.author,
      highlights: b.highlights.map((h) => ({
        id: h.noteId,
        type: h.type,
        text: h.text,
        note: h.note,
        color: h.color,
        style: h.style,
        page: h.page,
        cfi: h.cfi,
        createdAt: h.createdAt,
        updatedAt: h.updatedAt
      }))
    }))
  };
  return JSON.stringify(payload, null, 2);
}
function buildMarkdownBackup(highlights, generatedAt = Date.now()) {
  const books = groupHighlightsByBook(highlights);
  const lines = [
    "# Readwiser Highlights Backup",
    "",
    `- **Generated:** ${new Date(generatedAt).toISOString()}`,
    `- **Books:** ${books.length}`,
    `- **Highlights:** ${highlights.length}`,
    ""
  ];
  if (books.length === 0) {
    lines.push("_No highlights synced yet._", "");
    return lines.join("\n");
  }
  for (const b of books) {
    lines.push(`## ${b.title}`);
    if (b.author) {
      lines.push(`*${b.author}*`);
    }
    lines.push("");
    for (const h of b.highlights) {
      if (h.text) {
        const quoted = h.text.replace(/\r?\n/g, "\n> ");
        lines.push(`> ${quoted}`);
        lines.push("");
      }
      if (h.note) {
        lines.push(`**Note:** ${h.note}`);
        lines.push("");
      }
      const meta = [];
      if (h.page > 0) meta.push(`p. ${h.page}`);
      if (h.type) meta.push(h.type);
      if (h.color) meta.push(h.color);
      if (h.createdAt > 0) meta.push(new Date(h.createdAt).toISOString().slice(0, 10));
      if (meta.length > 0) {
        lines.push(`_${meta.join(" \xB7 ")}_`);
        lines.push("");
      }
      lines.push("---", "");
    }
  }
  return lines.join("\n");
}
function isGdriveConfigured(cfg) {
  return Boolean(
    cfg && cfg.clientId && cfg.clientId.trim() && cfg.clientSecret && cfg.clientSecret.trim() && cfg.refreshToken && cfg.refreshToken.trim()
  );
}
async function refreshGoogleAccessToken(clientId, clientSecret, refreshToken) {
  const form = new URLSearchParams({
    client_id: clientId.trim(),
    client_secret: clientSecret.trim(),
    refresh_token: refreshToken.trim(),
    grant_type: "refresh_token"
  });
  const resp = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: form.toString()
  });
  const data = await resp.json().catch(() => ({}));
  if (!resp.ok || !data.access_token) {
    const detail = data.error_description || data.error || `HTTP ${resp.status}`;
    throw new Error(`Google OAuth token refresh failed: ${detail}`);
  }
  return data.access_token;
}
async function exchangeGoogleAuthCode(clientId, clientSecret, code, redirectUri = "https://developers.google.com/oauthplayground") {
  const form = new URLSearchParams({
    client_id: clientId.trim(),
    client_secret: clientSecret.trim(),
    code: code.trim(),
    redirect_uri: redirectUri.trim(),
    grant_type: "authorization_code"
  });
  const resp = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: form.toString()
  });
  const data = await resp.json().catch(() => ({}));
  if (!resp.ok || !data.refresh_token) {
    const detail = data.error_description || data.error || (resp.ok ? "Google did not return a refresh_token (add access_type=offline&prompt=consent)." : `HTTP ${resp.status}`);
    throw new Error(`Google OAuth code exchange failed: ${detail}`);
  }
  return data.refresh_token;
}
async function driveJson(url, accessToken, init = {}) {
  const headers = new Headers(init.headers);
  headers.set("Authorization", `Bearer ${accessToken}`);
  const resp = await fetch(url, { ...init, headers });
  const text = await resp.text();
  if (!resp.ok) {
    let detail = text || `HTTP ${resp.status}`;
    try {
      const parsed = JSON.parse(text);
      if (parsed.error?.message) detail = parsed.error.message;
    } catch {
    }
    throw new Error(`Google Drive API error (${resp.status}): ${detail}`);
  }
  return text ? JSON.parse(text) : {};
}
async function findOrCreateFolder(accessToken, folderName) {
  const cleanName = folderName.trim() || "Readwiser Backups";
  const q = `name = '${escapeDriveQueryValue(cleanName)}' and mimeType = 'application/vnd.google-apps.folder' and trashed = false`;
  const searchUrl = "https://www.googleapis.com/drive/v3/files?" + new URLSearchParams({ q, fields: "files(id,name)", pageSize: "5" }).toString();
  const found = await driveJson(searchUrl, accessToken);
  if (found.files && found.files.length > 0 && found.files[0].id) {
    return found.files[0].id;
  }
  const created = await driveJson("https://www.googleapis.com/drive/v3/files", accessToken, {
    method: "POST",
    headers: { "Content-Type": "application/json; charset=utf-8" },
    body: JSON.stringify({
      name: cleanName,
      mimeType: "application/vnd.google-apps.folder"
    })
  });
  if (!created.id) {
    throw new Error("Google Drive did not return a folder ID.");
  }
  return created.id;
}
function buildMultipartBody(metadata, contentMime, content) {
  const boundary = "readwiser_drive_boundary_7f3a91c2";
  const parts = [
    `--${boundary}\r
`,
    "Content-Type: application/json; charset=UTF-8\r\n\r\n",
    JSON.stringify(metadata),
    `\r
--${boundary}\r
`,
    `Content-Type: ${contentMime}; charset=UTF-8\r
\r
`,
    content,
    `\r
--${boundary}--\r
`
  ];
  return {
    body: parts.join(""),
    contentType: `multipart/related; boundary=${boundary}`
  };
}
async function upsertDriveFile(accessToken, folderId, filename, mimeType, content) {
  const q = `name = '${escapeDriveQueryValue(filename)}' and '${escapeDriveQueryValue(folderId)}' in parents and trashed = false`;
  const searchUrl = "https://www.googleapis.com/drive/v3/files?" + new URLSearchParams({ q, fields: "files(id,name)", pageSize: "5" }).toString();
  const found = await driveJson(searchUrl, accessToken);
  const existingId = found.files && found.files.length > 0 ? found.files[0].id : "";
  if (existingId) {
    const mp2 = buildMultipartBody({ name: filename, mimeType }, mimeType, content);
    const updated = await driveJson(
      `https://www.googleapis.com/upload/drive/v3/files/${encodeURIComponent(existingId)}?uploadType=multipart`,
      accessToken,
      {
        method: "PATCH",
        headers: { "Content-Type": mp2.contentType },
        body: mp2.body
      }
    );
    return updated.id || existingId;
  }
  const mp = buildMultipartBody({ name: filename, mimeType, parents: [folderId] }, mimeType, content);
  const created = await driveJson(
    "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart",
    accessToken,
    {
      method: "POST",
      headers: { "Content-Type": mp.contentType },
      body: mp.body
    }
  );
  if (!created.id) {
    throw new Error(`Google Drive did not return a file ID for ${filename}.`);
  }
  return created.id;
}
async function backupHighlightsToGoogleDrive(cfg, highlights, nowMs = Date.now()) {
  if (!isGdriveConfigured(cfg)) {
    throw new Error("Google Drive backup needs Client ID, Client Secret, and Refresh Token.");
  }
  const accessToken = await refreshGoogleAccessToken(cfg.clientId, cfg.clientSecret, cfg.refreshToken);
  const folderName = (cfg.folderName || "Readwiser Backups").trim();
  const folderId = await findOrCreateFolder(accessToken, folderName);
  const files = [];
  if (cfg.format === "both" || cfg.format === "json") {
    await upsertDriveFile(
      accessToken,
      folderId,
      "readwiser-highlights.json",
      "application/json",
      buildJsonBackup(highlights, nowMs)
    );
    files.push("readwiser-highlights.json");
  }
  if (cfg.format === "both" || cfg.format === "markdown") {
    await upsertDriveFile(
      accessToken,
      folderId,
      "readwiser-highlights.md",
      "text/markdown",
      buildMarkdownBackup(highlights, nowMs)
    );
    files.push("readwiser-highlights.md");
  }
  const bookCount = new Set(highlights.map((h) => h.bookHash)).size;
  return {
    folderId,
    folderName,
    files,
    bookCount,
    highlightCount: highlights.length,
    backedUpAt: nowMs
  };
}

// src/selector.ts
var WEEKDAY_MAP = {
  Sun: 0,
  Mon: 1,
  Tue: 2,
  Wed: 3,
  Thu: 4,
  Fri: 5,
  Sat: 6
};
function getLocalTimeParts(timestampMs, timeZone) {
  const fmt = new Intl.DateTimeFormat("en-US", {
    timeZone,
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    hourCycle: "h23",
    weekday: "short"
  });
  const parts = fmt.formatToParts(new Date(timestampMs));
  const get = (type) => parts.find((p) => p.type === type)?.value ?? "";
  const year = get("year");
  const month = get("month");
  const day = get("day");
  const hour = get("hour").padStart(2, "0");
  const minute = get("minute").padStart(2, "0");
  const wd = WEEKDAY_MAP[get("weekday")] ?? 0;
  return {
    dateKey: `${year}-${month}-${day}`,
    timeKey: `${hour}:${minute}`,
    dayOfWeek: wd
  };
}
function findDueSlotKey(rule, nowMs, windowMinutes = 2) {
  if (!rule.enabled || rule.scheduleTimes.length === 0 || rule.daysOfWeek.length === 0) {
    return null;
  }
  const timeSet = new Set(rule.scheduleTimes);
  const daySet = new Set(rule.daysOfWeek);
  for (let offset = 0; offset <= windowMinutes; offset++) {
    const checkMs = nowMs - offset * 6e4;
    const local = getLocalTimeParts(checkMs, rule.timezone);
    if (daySet.has(local.dayOfWeek) && timeSet.has(local.timeKey)) {
      return `${rule.id}_${local.dateKey}_${local.timeKey}`;
    }
  }
  return null;
}
function computeNextRunIso(rule, nowMs) {
  if (!rule.enabled || rule.scheduleTimes.length === 0 || rule.daysOfWeek.length === 0) {
    return null;
  }
  const timeSet = new Set(rule.scheduleTimes);
  const daySet = new Set(rule.daysOfWeek);
  const start = Math.ceil((nowMs + 1e3) / 6e4) * 6e4;
  for (let i = 0; i < 8 * 24 * 60; i++) {
    const ts = start + i * 6e4;
    const local = getLocalTimeParts(ts, rule.timezone);
    if (daySet.has(local.dayOfWeek) && timeSet.has(local.timeKey)) {
      return `${local.dateKey} ${local.timeKey} (${rule.timezone})`;
    }
  }
  return null;
}
function filterHighlightsForRule(allHighlights, rule) {
  const bookFilter = new Set(rule.selectedBookHashes);
  const selectedIds = new Set(rule.selectedHighlightIds);
  const typeFilter = new Set(rule.allowedTypes.map((t) => t.toLowerCase()));
  const colorFilter = new Set(rule.allowedColors.map((c) => c.toLowerCase()));
  const selectedOnly = rule.digestMode === "SELECTED_ONLY";
  return allHighlights.filter((h) => {
    if (bookFilter.size > 0 && !bookFilter.has(h.bookHash)) return false;
    if (selectedOnly) {
      return selectedIds.has(h.id);
    }
    if (typeFilter.size > 0 && !typeFilter.has(h.type.toLowerCase())) return false;
    if (rule.withNotesOnly && !h.note.trim()) return false;
    if (colorFilter.size > 0 && !colorFilter.has(h.color.trim().toLowerCase())) return false;
    return true;
  });
}
function selectHighlightsForRule(allHighlights, rule, sentIds, randomFn = Math.random) {
  const candidates = filterHighlightsForRule(allHighlights, rule);
  if (candidates.length === 0) {
    return { chosen: [], resetCycle: false };
  }
  const limit = Math.max(1, rule.maxPerEmail || 5);
  if (rule.digestMode === "NEW_ONLY") {
    const since = rule.lastSentAt ?? 0;
    const newer = candidates.filter((h) => Math.max(h.createdAt, h.updatedAt) > since).sort((a, b) => Math.max(a.createdAt, a.updatedAt) - Math.max(b.createdAt, b.updatedAt));
    return { chosen: newer.slice(0, limit), resetCycle: false };
  }
  if (rule.digestMode === "ALL_MATCHING") {
    return { chosen: [...candidates], resetCycle: false };
  }
  let pool = candidates;
  let resetCycle = false;
  if (rule.avoidRepeats && sentIds.size > 0) {
    const unsent = candidates.filter((h) => !sentIds.has(h.id));
    if (unsent.length > 0) {
      pool = unsent;
    } else {
      pool = [...candidates];
      resetCycle = true;
    }
  } else {
    pool = [...candidates];
  }
  if (rule.digestMode === "RANDOM") {
    for (let i = pool.length - 1; i > 0; i--) {
      const j = Math.floor(randomFn() * (i + 1));
      const tmp = pool[i];
      pool[i] = pool[j];
      pool[j] = tmp;
    }
  } else {
    pool.sort((a, b) => {
      const bt = a.bookTitle.toLowerCase().localeCompare(b.bookTitle.toLowerCase());
      if (bt !== 0) return bt;
      const ap = a.page < 0 ? Number.MAX_SAFE_INTEGER : a.page;
      const bp = b.page < 0 ? Number.MAX_SAFE_INTEGER : b.page;
      if (ap !== bp) return ap - bp;
      return a.createdAt - b.createdAt;
    });
  }
  return { chosen: pool.slice(0, limit), resetCycle };
}
function parseRecipients(raw) {
  return Array.from(
    new Set(
      (raw || "").split(/[,;\s]+/).map((s) => s.trim()).filter((s) => s.includes("@") && s.length >= 5)
    )
  );
}

// src/index.ts
var CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, PUT, OPTIONS",
  "Access-Control-Allow-Headers": "Authorization, Content-Type"
};
function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", ...CORS_HEADERS }
  });
}
function timingSafeEqual(a, b) {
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
function isAuthorized(request, env) {
  if (!env.API_KEY || !env.API_KEY.trim()) {
    return json({ ok: false, error: "Server API_KEY secret is not configured." }, 500);
  }
  const auth = request.headers.get("Authorization") || "";
  const token = auth.startsWith("Bearer ") ? auth.slice(7).trim() : "";
  if (!token || !timingSafeEqual(token, env.API_KEY.trim())) {
    return json({ ok: false, error: "Unauthorized: invalid API key." }, 401);
  }
  return null;
}
async function runRule(env, settings, rule, options = {}) {
  const now = Date.now();
  const recipients = parseRecipients(options.overrideRecipient || rule.recipientEmail);
  if (recipients.length === 0) {
    const msg = `Rule "${rule.name}" has no valid recipient email.`;
    await logDelivery(env.DB, {
      ruleId: rule.id,
      ruleName: rule.name,
      recipient: rule.recipientEmail,
      subject: "",
      highlightCount: 0,
      slotKey: options.slotKey || "",
      status: "skipped",
      error: msg,
      createdAt: now
    });
    return { ok: false, status: "skipped", message: msg, sentCount: 0 };
  }
  const allHighlights = await loadAllHighlights(env.DB);
  if (allHighlights.length === 0) {
    const msg = "No highlights synced to Cloudflare D1 yet.";
    await logDelivery(env.DB, {
      ruleId: rule.id,
      ruleName: rule.name,
      recipient: recipients.join(", "),
      subject: "",
      highlightCount: 0,
      slotKey: options.slotKey || "",
      status: "skipped",
      error: msg,
      createdAt: now
    });
    return { ok: false, status: "skipped", message: msg, sentCount: 0 };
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
      recipient: recipients.join(", "),
      subject: "",
      highlightCount: 0,
      slotKey: options.slotKey || "",
      status: "skipped",
      error: msg,
      createdAt: now
    });
    return { ok: false, status: "skipped", message: msg, sentCount: 0 };
  }
  const email = formatDigestEmail(rule, chosen, now);
  try {
    await dispatchEmail(env, settings.email, recipients, email);
    await recordSentHighlights(
      env.DB,
      rule.id,
      chosen.map((h) => h.id),
      options.slotKey || "",
      resetCycle,
      now
    );
    if (options.persistLastSent !== false) {
      rule.lastSentAt = now;
      await saveSettings(env.DB, settings);
    }
    const msg = `Sent ${chosen.length} highlight(s) to ${recipients.join(", ")}`;
    await logDelivery(env.DB, {
      ruleId: rule.id,
      ruleName: rule.name,
      recipient: recipients.join(", "),
      subject: email.subject,
      highlightCount: chosen.length,
      slotKey: options.slotKey || "",
      status: "ok",
      createdAt: now
    });
    return { ok: true, status: "ok", message: msg, sentCount: chosen.length };
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    await logDelivery(env.DB, {
      ruleId: rule.id,
      ruleName: rule.name,
      recipient: recipients.join(", "),
      subject: email.subject,
      highlightCount: chosen.length,
      slotKey: options.slotKey || "",
      status: "error",
      error: msg,
      createdAt: now
    });
    return { ok: false, status: "error", message: `Email failed: ${msg}`, sentCount: 0 };
  }
}
async function runGoogleDriveBackup(env) {
  const settings = await loadSettings(env.DB);
  const gd = { ...defaultGdriveConfig(), ...settings.gdrive ?? {} };
  if (!isGdriveConfigured(gd)) {
    return {
      ok: false,
      error: "Google Drive backup needs Client ID, Client Secret, and Refresh Token."
    };
  }
  const highlights = await loadAllHighlights(env.DB);
  try {
    const res = await backupHighlightsToGoogleDrive(gd, highlights);
    settings.gdrive = {
      ...gd,
      lastBackupAt: res.backedUpAt,
      lastBackupError: "",
      lastBackupFiles: res.files
    };
    await saveSettings(env.DB, settings);
    return {
      ok: true,
      message: `Backed up ${res.highlightCount} highlight(s) across ${res.bookCount} book(s) to Google Drive/${res.folderName}.`,
      folderName: res.folderName,
      files: res.files,
      bookCount: res.bookCount,
      highlightCount: res.highlightCount,
      backedUpAt: res.backedUpAt
    };
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    settings.gdrive = { ...gd, lastBackupError: msg };
    await saveSettings(env.DB, settings);
    return { ok: false, error: msg };
  }
}
var index_default = {
  async fetch(request, env, ctx) {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: CORS_HEADERS });
    }
    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";
    if (path === "/" || path === "/health") {
      return json({ ok: true, service: "readwiser-cloudflare", version: "2.2.0" });
    }
    const authErr = isAuthorized(request, env);
    if (authErr) return authErr;
    try {
      if (path === "/api/sync" && request.method === "POST") {
        const payload = await request.json();
        const result = await syncLibrary(env.DB, payload);
        const settings = await loadSettings(env.DB);
        if (settings.gdrive?.enabled && settings.gdrive.autoBackupOnSync && isGdriveConfigured(settings.gdrive)) {
          const task = runGoogleDriveBackup(env).catch(() => {
          });
          if (ctx && typeof ctx.waitUntil === "function") {
            ctx.waitUntil(task);
          } else {
            await task;
          }
        }
        return json({ ok: true, ...result });
      }
      if (path === "/api/settings" && request.method === "GET") {
        const settings = await loadSettings(env.DB);
        return json({ ok: true, settings: maskSettingsForClient(settings) });
      }
      if (path === "/api/settings" && request.method === "PUT") {
        const incoming = await request.json();
        const existing = await loadSettings(env.DB);
        const merged = normalizeSettings(incoming, existing);
        await saveSettings(env.DB, merged);
        return json({ ok: true, settings: maskSettingsForClient(merged) });
      }
      if (path === "/api/status" && request.method === "GET") {
        const [settings, counts, logs] = await Promise.all([
          loadSettings(env.DB),
          getLibraryCounts(env.DB),
          getRecentLogs(env.DB, 20)
        ]);
        const now = Date.now();
        const ruleStatus = settings.rules.map((r) => ({
          id: r.id,
          name: r.name,
          enabled: r.enabled,
          recipientEmail: r.recipientEmail,
          nextRun: settings.enabled && r.enabled ? computeNextRunIso(r, now) : null,
          lastSentAt: r.lastSentAt || 0
        }));
        return json({
          ok: true,
          enabled: settings.enabled,
          provider: settings.email.provider,
          hasProviderApiKey: Boolean(
            settings.email.providerApiKey || settings.email.provider === "resend" && env.RESEND_API_KEY || settings.email.provider === "brevo" && env.BREVO_API_KEY || settings.email.provider === "cloudflare" && env.EMAIL
          ),
          ...counts,
          rules: ruleStatus,
          logs,
          gdrive: {
            enabled: Boolean(settings.gdrive?.enabled),
            autoBackupOnSync: Boolean(settings.gdrive?.autoBackupOnSync),
            configured: isGdriveConfigured(settings.gdrive),
            folderName: settings.gdrive?.folderName || "Readwiser Backups",
            format: settings.gdrive?.format || "both",
            lastBackupAt: settings.gdrive?.lastBackupAt || 0,
            lastBackupError: settings.gdrive?.lastBackupError || "",
            lastBackupFiles: settings.gdrive?.lastBackupFiles || []
          }
        });
      }
      if (path === "/api/highlights" && request.method === "GET") {
        const bookHash = url.searchParams.get("bookHash") || void 0;
        const highlights = await loadAllHighlights(env.DB, bookHash);
        return json({ ok: true, count: highlights.length, highlights });
      }
      if (path === "/api/reset-cycle" && request.method === "POST") {
        let ruleId;
        try {
          const body = await request.json();
          ruleId = body.ruleId;
        } catch {
        }
        await resetSentIds(env.DB, ruleId);
        return json({ ok: true, message: ruleId ? `Cycle reset for ${ruleId}` : "All cycles reset" });
      }
      if (path === "/api/test-email" && request.method === "POST") {
        const body = await request.json().catch(() => ({}));
        const settings = await loadSettings(env.DB);
        const counts = await getLibraryCounts(env.DB);
        const target = body.recipientEmail || settings.rules.find((r) => r.recipientEmail)?.recipientEmail || "";
        const recipients = parseRecipients(target);
        if (recipients.length === 0) {
          return json({ ok: false, error: "Add a recipient email to at least one rule first." }, 400);
        }
        const email = formatTestEmail(counts.totalBooks, counts.totalHighlights);
        await dispatchEmail(env, settings.email, recipients, email);
        await logDelivery(env.DB, {
          ruleId: "test",
          ruleName: "Test Email",
          recipient: recipients.join(", "),
          subject: email.subject,
          highlightCount: 0,
          slotKey: "",
          status: "ok"
        });
        return json({ ok: true, message: `Test email sent to ${recipients.join(", ")}` });
      }
      if (path === "/api/send-now" && request.method === "POST") {
        const body = await request.json().catch(() => ({}));
        const settings = await loadSettings(env.DB);
        const rule = settings.rules.find((r) => r.id === body.ruleId) || settings.rules[0];
        if (!rule) {
          return json({ ok: false, error: "No rules configured." }, 400);
        }
        const result = await runRule(env, settings, rule, {
          explicitHighlightIds: body.highlightIds,
          overrideRecipient: body.recipientEmail,
          persistLastSent: !body.highlightIds?.length
        });
        return json(result, result.ok ? 200 : 400);
      }
      if (path === "/api/gdrive-backup" && request.method === "POST") {
        const result = await runGoogleDriveBackup(env);
        const latest = await loadSettings(env.DB);
        return json({ ...result, settings: maskSettingsForClient(latest) }, result.ok ? 200 : 400);
      }
      if (path === "/api/gdrive-exchange" && request.method === "POST") {
        const body = await request.json().catch(() => ({}));
        const settings = await loadSettings(env.DB);
        const gd = { ...defaultGdriveConfig(), ...settings.gdrive ?? {} };
        const clientId = (body.clientId || gd.clientId || "").trim();
        const clientSecret = body.clientSecret && !body.clientSecret.startsWith("\u2022\u2022\u2022\u2022") ? body.clientSecret.trim() : gd.clientSecret;
        const code = (body.code || "").trim();
        if (!clientId || !clientSecret || !code) {
          return json(
            { ok: false, error: "Client ID, Client Secret, and Authorization Code are required." },
            400
          );
        }
        const refreshToken = await exchangeGoogleAuthCode(
          clientId,
          clientSecret,
          code,
          body.redirectUri || "https://developers.google.com/oauthplayground"
        );
        settings.gdrive = {
          ...gd,
          clientId,
          clientSecret,
          refreshToken
        };
        await saveSettings(env.DB, settings);
        return json({
          ok: true,
          message: "Google OAuth refresh token saved to Cloudflare D1.",
          settings: maskSettingsForClient(settings)
        });
      }
      return json({ ok: false, error: `Not found: ${path}` }, 404);
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      return json({ ok: false, error: msg }, 500);
    }
  },
  async scheduled(controller, env, ctx) {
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
        const d = new Date(now);
        if (d.getUTCHours() === 3 && d.getUTCMinutes() === 17) {
          await pruneOldDispatchSlots(env.DB, now);
        }
      })()
    );
  }
};
export {
  index_default as default
};
