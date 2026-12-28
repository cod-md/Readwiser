import type { EmailRule, StoredHighlight } from './types';

export interface LocalTimeParts {
  dateKey: string; // YYYY-MM-DD
  timeKey: string; // HH:mm
  dayOfWeek: number; // 0 = Sun .. 6 = Sat
}

const WEEKDAY_MAP: Record<string, number> = {
  Sun: 0,
  Mon: 1,
  Tue: 2,
  Wed: 3,
  Thu: 4,
  Fri: 5,
  Sat: 6,
};

export function getLocalTimeParts(timestampMs: number, timeZone: string): LocalTimeParts {
  const fmt = new Intl.DateTimeFormat('en-US', {
    timeZone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
    weekday: 'short',
  });
  const parts = fmt.formatToParts(new Date(timestampMs));
  const get = (type: string) => parts.find((p) => p.type === type)?.value ?? '';
  const year = get('year');
  const month = get('month');
  const day = get('day');
  const hour = get('hour').padStart(2, '0');
  const minute = get('minute').padStart(2, '0');
  const wd = WEEKDAY_MAP[get('weekday')] ?? 0;
  return {
    dateKey: `${year}-${month}-${day}`,
    timeKey: `${hour}:${minute}`,
    dayOfWeek: wd,
  };
}

/**
 * Checks whether a rule has a scheduled slot matching `nowMs` (or up to
 * `windowMinutes` prior, so a briefly delayed cron invocation still fires).
 */
export function findDueSlotKey(
  rule: EmailRule,
  nowMs: number,
  windowMinutes = 2,
): string | null {
  if (!rule.enabled || rule.scheduleTimes.length === 0 || rule.daysOfWeek.length === 0) {
    return null;
  }
  const timeSet = new Set(rule.scheduleTimes);
  const daySet = new Set(rule.daysOfWeek);

  for (let offset = 0; offset <= windowMinutes; offset++) {
    const checkMs = nowMs - offset * 60_000;
    const local = getLocalTimeParts(checkMs, rule.timezone);
    if (daySet.has(local.dayOfWeek) && timeSet.has(local.timeKey)) {
      return `${rule.id}_${local.dateKey}_${local.timeKey}`;
    }
  }
  return null;
}

export function computeNextRunIso(rule: EmailRule, nowMs: number): string | null {
  if (!rule.enabled || rule.scheduleTimes.length === 0 || rule.daysOfWeek.length === 0) {
    return null;
  }
  const timeSet = new Set(rule.scheduleTimes);
  const daySet = new Set(rule.daysOfWeek);

  // Align to the next whole minute and scan up to 8 days (11,520 minutes).
  const start = Math.ceil((nowMs + 1000) / 60_000) * 60_000;
  for (let i = 0; i < 8 * 24 * 60; i++) {
    const ts = start + i * 60_000;
    const local = getLocalTimeParts(ts, rule.timezone);
    if (daySet.has(local.dayOfWeek) && timeSet.has(local.timeKey)) {
      return `${local.dateKey} ${local.timeKey} (${rule.timezone})`;
    }
  }
  return null;
}

export function filterHighlightsForRule(
  allHighlights: StoredHighlight[],
  rule: EmailRule,
): StoredHighlight[] {
  const bookFilter = new Set(rule.selectedBookHashes);
  const selectedIds = new Set(rule.selectedHighlightIds);
  const typeFilter = new Set(rule.allowedTypes.map((t) => t.toLowerCase()));
  const colorFilter = new Set(rule.allowedColors.map((c) => c.toLowerCase()));
  const selectedOnly = rule.digestMode === 'SELECTED_ONLY';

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

export interface SelectionResult {
  chosen: StoredHighlight[];
  resetCycle: boolean;
}

export function selectHighlightsForRule(
  allHighlights: StoredHighlight[],
  rule: EmailRule,
  sentIds: Set<string>,
  randomFn: () => number = Math.random,
): SelectionResult {
  const candidates = filterHighlightsForRule(allHighlights, rule);
  if (candidates.length === 0) {
    return { chosen: [], resetCycle: false };
  }

  const limit = Math.max(1, rule.maxPerEmail || 5);

  if (rule.digestMode === 'NEW_ONLY') {
    const since = rule.lastSentAt ?? 0;
    const newer = candidates
      .filter((h) => Math.max(h.createdAt, h.updatedAt) > since)
      .sort((a, b) => Math.max(a.createdAt, a.updatedAt) - Math.max(b.createdAt, b.updatedAt));
    return { chosen: newer.slice(0, limit), resetCycle: false };
  }

  if (rule.digestMode === 'ALL_MATCHING') {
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

  if (rule.digestMode === 'RANDOM') {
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

export function parseRecipients(raw: string): string[] {
  return Array.from(
    new Set(
      (raw || '')
        .split(/[,;\s]+/)
        .map((s) => s.trim())
        .filter((s) => s.includes('@') && s.length >= 5),
    ),
  );
}
