import type { CloudSettings, StoredHighlight, SyncPayload } from './types';
import { defaultSettings, normalizeSettings } from './types';

export async function loadSettings(db: D1Database): Promise<CloudSettings> {
  const row = await db
    .prepare('SELECT config_json FROM settings WHERE id = 1')
    .first<{ config_json: string }>();
  if (!row?.config_json) return defaultSettings();
  try {
    return normalizeSettings(JSON.parse(row.config_json) as Partial<CloudSettings>);
  } catch {
    return defaultSettings();
  }
}

export async function saveSettings(db: D1Database, settings: CloudSettings): Promise<void> {
  await db
    .prepare(
      `INSERT INTO settings (id, config_json, updated_at)
       VALUES (1, ?, ?)
       ON CONFLICT(id) DO UPDATE SET config_json = excluded.config_json, updated_at = excluded.updated_at`,
    )
    .bind(JSON.stringify(settings), Date.now())
    .run();
}

export async function syncLibrary(
  db: D1Database,
  payload: SyncPayload,
): Promise<{ syncedBooks: number; syncedHighlights: number; totalBooks: number; totalHighlights: number; syncedAt: number }> {
  const now = Date.now();
  const books = Array.isArray(payload.books) ? payload.books : [];
  const replaceMissing = payload.replaceMissing !== false;

  const statements: D1PreparedStatement[] = [];
  const seenBookHashes = new Set<string>();
  const seenHighlightIds = new Set<string>();
  let syncedHighlights = 0;

  for (const book of books) {
    const hash = (book.hash || '').trim();
    if (!hash) continue;
    seenBookHashes.add(hash);

    const title = (book.title || 'Untitled Book').trim() || 'Untitled Book';
    const author = (book.author || '').trim();

    statements.push(
      db
        .prepare(
          `INSERT INTO books (hash, title, author, updated_at, synced_at, deleted)
           VALUES (?, ?, ?, ?, ?, 0)
           ON CONFLICT(hash) DO UPDATE SET
             title = excluded.title,
             author = excluded.author,
             updated_at = excluded.updated_at,
             synced_at = excluded.synced_at,
             deleted = 0`,
        )
        .bind(hash, title, author, now, now),
    );

    const highlights = Array.isArray(book.highlights) ? book.highlights : [];
    for (const h of highlights) {
      const noteId = (h.id || '').trim();
      if (!noteId) continue;
      const compositeId = `${hash}::${noteId}`;
      seenHighlightIds.add(compositeId);
      syncedHighlights++;

      statements.push(
        db
          .prepare(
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
               deleted = 0`,
          )
          .bind(
            compositeId,
            hash,
            noteId,
            h.type || 'annotation',
            h.text || '',
            h.note || '',
            h.color || '',
            h.style || '',
            Number.isFinite(h.page) ? Math.floor(h.page as number) : -1,
            h.cfi || '',
            Number(h.createdAt) || 0,
            Number(h.updatedAt) || 0,
            now,
          ),
      );
    }
  }

  // Batch in chunks of 80 statements (D1 handles batches atomically & efficiently)
  for (let i = 0; i < statements.length; i += 80) {
    await db.batch(statements.slice(i, i + 80));
  }

  const allowEmptyReplace = Boolean((payload as { allowEmptyReplace?: boolean }).allowEmptyReplace);
  if (replaceMissing && (seenBookHashes.size > 0 || allowEmptyReplace)) {
    // Reconcile soft-deletes using synced_at < now so books/highlights deleted in Readest stop being emailed.
    await db
      .prepare('UPDATE books SET deleted = 1 WHERE deleted = 0 AND synced_at < ?')
      .bind(now)
      .run();
    await db
      .prepare('UPDATE highlights SET deleted = 1 WHERE deleted = 0 AND synced_at < ?')
      .bind(now)
      .run();
  }

  const counts = await getLibraryCounts(db);
  return {
    syncedBooks: seenBookHashes.size,
    syncedHighlights,
    totalBooks: counts.totalBooks,
    totalHighlights: counts.totalHighlights,
    syncedAt: now,
  };
}

export async function getLibraryCounts(
  db: D1Database,
): Promise<{ totalBooks: number; totalHighlights: number; lastSyncedAt: number }> {
  const b = await db
    .prepare('SELECT COUNT(*) AS cnt, MAX(synced_at) AS max_sync FROM books WHERE deleted = 0')
    .first<{ cnt: number; max_sync: number | null }>();
  const h = await db
    .prepare(
      `SELECT COUNT(*) AS cnt
       FROM highlights h
       JOIN books b ON b.hash = h.book_hash
       WHERE h.deleted = 0 AND b.deleted = 0`,
    )
    .first<{ cnt: number }>();
  return {
    totalBooks: Number(b?.cnt ?? 0),
    totalHighlights: Number(h?.cnt ?? 0),
    lastSyncedAt: Number(b?.max_sync ?? 0),
  };
}

export async function loadAllHighlights(db: D1Database, bookHash?: string): Promise<StoredHighlight[]> {
  const query = bookHash
    ? db
        .prepare(
          `SELECT h.id, h.book_hash, b.title, b.author, h.note_id, h.type, h.text, h.note,
                  h.color, h.style, h.page, h.cfi, h.created_at, h.updated_at
           FROM highlights h
           JOIN books b ON b.hash = h.book_hash
           WHERE h.deleted = 0 AND b.deleted = 0 AND h.book_hash = ?
           ORDER BY h.page ASC, h.created_at ASC`,
        )
        .bind(bookHash)
    : db.prepare(
        `SELECT h.id, h.book_hash, b.title, b.author, h.note_id, h.type, h.text, h.note,
                h.color, h.style, h.page, h.cfi, h.created_at, h.updated_at
         FROM highlights h
         JOIN books b ON b.hash = h.book_hash
         WHERE h.deleted = 0 AND b.deleted = 0
         ORDER BY b.title COLLATE NOCASE ASC, h.page ASC, h.created_at ASC`,
      );

  const res = await query.all<{
    id: string;
    book_hash: string;
    title: string;
    author: string;
    note_id: string;
    type: string;
    text: string;
    note: string;
    color: string;
    style: string;
    page: number;
    cfi: string;
    created_at: number;
    updated_at: number;
  }>();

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
    updatedAt: Number(r.updated_at ?? 0),
  }));
}

export async function loadSentIds(db: D1Database, ruleId: string): Promise<Set<string>> {
  const res = await db
    .prepare('SELECT highlight_id FROM sent_state WHERE rule_id = ?')
    .bind(ruleId)
    .all<{ highlight_id: string }>();
  return new Set((res.results ?? []).map((r) => r.highlight_id));
}

export async function resetSentIds(db: D1Database, ruleId?: string): Promise<void> {
  if (ruleId) {
    await db.prepare('DELETE FROM sent_state WHERE rule_id = ?').bind(ruleId).run();
  } else {
    await db.prepare('DELETE FROM sent_state').run();
  }
}

export async function recordSentHighlights(
  db: D1Database,
  ruleId: string,
  highlightIds: string[],
  slotKey: string,
  resetBefore: boolean,
  sentAt: number,
): Promise<void> {
  const stmts: D1PreparedStatement[] = [];
  if (resetBefore) {
    stmts.push(db.prepare('DELETE FROM sent_state WHERE rule_id = ?').bind(ruleId));
  }
  for (const id of highlightIds) {
    stmts.push(
      db
        .prepare(
          `INSERT INTO sent_state (rule_id, highlight_id, sent_at, slot_key)
           VALUES (?, ?, ?, ?)
           ON CONFLICT(rule_id, highlight_id) DO UPDATE SET
             sent_at = excluded.sent_at,
             slot_key = excluded.slot_key`,
        )
        .bind(ruleId, id, sentAt, slotKey),
    );
  }
  for (let i = 0; i < stmts.length; i += 80) {
    await db.batch(stmts.slice(i, i + 80));
  }
}

export async function claimDispatchSlot(db: D1Database, slotKey: string, nowMs: number): Promise<boolean> {
  const res = await db
    .prepare('INSERT OR IGNORE INTO dispatch_slots (slot_key, dispatched_at) VALUES (?, ?)')
    .bind(slotKey, nowMs)
    .run();
  return Number(res.meta?.changes ?? 0) > 0;
}

export async function pruneOldDispatchSlots(db: D1Database, nowMs: number): Promise<void> {
  const cutoff = nowMs - 14 * 24 * 60 * 60 * 1000;
  await db.prepare('DELETE FROM dispatch_slots WHERE dispatched_at < ?').bind(cutoff).run();
}

export async function logDelivery(
  db: D1Database,
  entry: {
    ruleId: string;
    ruleName: string;
    recipient: string;
    subject: string;
    highlightCount: number;
    slotKey: string;
    status: 'ok' | 'error' | 'skipped';
    error?: string;
    createdAt?: number;
  },
): Promise<void> {
  await db
    .prepare(
      `INSERT INTO delivery_log (
         rule_id, rule_name, recipient, subject, highlight_count, slot_key, status, error, created_at
       ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
    )
    .bind(
      entry.ruleId,
      entry.ruleName,
      entry.recipient,
      entry.subject,
      entry.highlightCount,
      entry.slotKey,
      entry.status,
      entry.error || '',
      entry.createdAt ?? Date.now(),
    )
    .run();
}

export async function getRecentLogs(db: D1Database, limit = 25) {
  const res = await db
    .prepare(
      `SELECT id, rule_id, rule_name, recipient, subject, highlight_count, slot_key, status, error, created_at
       FROM delivery_log
       ORDER BY created_at DESC
       LIMIT ?`,
    )
    .bind(Math.min(100, Math.max(1, limit)))
    .all();
  return res.results ?? [];
}
