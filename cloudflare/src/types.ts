export type DigestMode = 'RANDOM' | 'SELECTED_ONLY' | 'NEW_ONLY' | 'ALL_MATCHING';
export type EmailProvider = 'resend' | 'brevo' | 'cloudflare' | 'webhook';
export type BackupFormat = 'both' | 'json' | 'markdown';

export interface GoogleDriveBackupConfig {
  enabled: boolean;
  autoBackupOnSync: boolean;
  clientId: string;
  clientSecret: string;
  refreshToken: string;
  folderName: string;
  format: BackupFormat;
  lastBackupAt: number;
  lastBackupError: string;
  lastBackupFiles: string[];
}

export interface EmailRule {
  id: string;
  name: string;
  enabled: boolean;
  recipientEmail: string; // comma-separated addresses supported
  timezone: string; // IANA timezone, e.g. "Asia/Baghdad"
  scheduleTimes: string[]; // ["08:00", "20:30"]
  daysOfWeek: number[]; // 0 = Sun .. 6 = Sat
  digestMode: DigestMode;
  maxPerEmail: number;
  avoidRepeats: boolean;
  withNotesOnly: boolean;
  includeNotes: boolean;
  allowedTypes: string[]; // ["annotation", "excerpt", "bookmark", "notebook"]
  allowedColors: string[]; // empty = all colors
  selectedBookHashes: string[]; // empty = all books
  selectedHighlightIds: string[]; // "<bookHash>::<noteId>"
  subjectTemplate: string;
  lastSentAt?: number;
}

export interface EmailProviderConfig {
  provider: EmailProvider;
  fromEmail: string;
  fromName: string;
  providerApiKey: string; // Resend / Brevo API key (optional if set via Worker secret)
  webhookUrl: string;
}

export interface CloudSettings {
  enabled: boolean;
  timezone: string;
  email: EmailProviderConfig;
  rules: EmailRule[];
  gdrive?: GoogleDriveBackupConfig;
}

export interface SyncHighlightInput {
  id: string;
  type?: string;
  text?: string;
  note?: string;
  color?: string;
  style?: string;
  page?: number;
  cfi?: string;
  createdAt?: number;
  updatedAt?: number;
}

export interface SyncBookInput {
  hash: string;
  title?: string;
  author?: string;
  highlights?: SyncHighlightInput[];
}

export interface SyncPayload {
  version?: number;
  syncedAt?: number;
  replaceMissing?: boolean;
  books: SyncBookInput[];
}

export interface StoredHighlight {
  id: string; // "<bookHash>::<noteId>"
  bookHash: string;
  bookTitle: string;
  bookAuthor: string;
  noteId: string;
  type: string;
  text: string;
  note: string;
  color: string;
  style: string;
  page: number;
  cfi: string;
  createdAt: number;
  updatedAt: number;
}

export interface FormattedEmail {
  subject: string;
  plainText: string;
  html: string;
}

export interface CloudflareEmailBinding {
  send(message: {
    from: string | { email: string; name?: string };
    to: string | string[];
    subject: string;
    html?: string;
    text?: string;
  }): Promise<{ messageId?: string }>;
}

export function defaultRule(timezone = 'UTC'): EmailRule {
  return {
    id: 'default',
    name: 'Daily Digest',
    enabled: true,
    recipientEmail: '',
    timezone,
    scheduleTimes: ['08:00'],
    daysOfWeek: [0, 1, 2, 3, 4, 5, 6],
    digestMode: 'RANDOM',
    maxPerEmail: 5,
    avoidRepeats: true,
    withNotesOnly: false,
    includeNotes: true,
    allowedTypes: ['annotation', 'excerpt'],
    allowedColors: [],
    selectedBookHashes: [],
    selectedHighlightIds: [],
    subjectTemplate: 'Readwiser — {count} highlight(s) from {books}',
    lastSentAt: 0,
  };
}

export function defaultGdriveConfig(): GoogleDriveBackupConfig {
  return {
    enabled: false,
    autoBackupOnSync: true,
    clientId: '',
    clientSecret: '',
    refreshToken: '',
    folderName: 'Readwiser Backups',
    format: 'both',
    lastBackupAt: 0,
    lastBackupError: '',
    lastBackupFiles: [],
  };
}

export function defaultSettings(): CloudSettings {
  return {
    enabled: false,
    timezone: 'UTC',
    email: {
      provider: 'resend',
      fromEmail: '',
      fromName: 'Readwiser',
      providerApiKey: '',
      webhookUrl: '',
    },
    rules: [defaultRule('UTC')],
    gdrive: defaultGdriveConfig(),
  };
}

export function sanitizeTimezone(tz: unknown): string {
  if (typeof tz !== 'string' || !tz.trim()) return 'UTC';
  const candidate = tz.trim();
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: candidate });
    return candidate;
  } catch {
    return 'UTC';
  }
}

export function normalizeRule(raw: Partial<EmailRule>, fallbackTz: string, idx = 0): EmailRule {
  const base = defaultRule(fallbackTz);
  const mode = raw.digestMode;
  const validMode: DigestMode =
    mode === 'RANDOM' || mode === 'SELECTED_ONLY' || mode === 'NEW_ONLY' || mode === 'ALL_MATCHING'
      ? mode
      : 'RANDOM';

  const times = Array.isArray(raw.scheduleTimes)
    ? Array.from(
        new Set(
          raw.scheduleTimes
            .map((t) => (typeof t === 'string' ? t.trim() : ''))
            .filter((t) => /^([01]\d|2[0-3]):[0-5]\d$/.test(t)),
        ),
      ).sort()
    : base.scheduleTimes;

  const days = Array.isArray(raw.daysOfWeek)
    ? Array.from(
        new Set(raw.daysOfWeek.map((d) => Number(d)).filter((d) => Number.isInteger(d) && d >= 0 && d <= 6)),
      ).sort((a, b) => a - b)
    : base.daysOfWeek;

  return {
    id: typeof raw.id === 'string' && raw.id.trim() ? raw.id.trim() : `rule_${idx + 1}`,
    name: typeof raw.name === 'string' && raw.name.trim() ? raw.name.trim() : `Rule ${idx + 1}`,
    enabled: typeof raw.enabled === 'boolean' ? raw.enabled : true,
    recipientEmail: typeof raw.recipientEmail === 'string' ? raw.recipientEmail.trim() : '',
    timezone: sanitizeTimezone(raw.timezone ?? fallbackTz),
    scheduleTimes: times,
    daysOfWeek: days,
    digestMode: validMode,
    maxPerEmail: Math.max(1, Math.min(200, Math.floor(Number(raw.maxPerEmail) || 5))),
    avoidRepeats: typeof raw.avoidRepeats === 'boolean' ? raw.avoidRepeats : true,
    withNotesOnly: Boolean(raw.withNotesOnly),
    includeNotes: typeof raw.includeNotes === 'boolean' ? raw.includeNotes : true,
    allowedTypes: cleanStringArray(raw.allowedTypes, base.allowedTypes),
    allowedColors: cleanStringArray(raw.allowedColors, []),
    selectedBookHashes: cleanStringArray(raw.selectedBookHashes, []),
    selectedHighlightIds: cleanStringArray(raw.selectedHighlightIds, []),
    subjectTemplate:
      typeof raw.subjectTemplate === 'string' && raw.subjectTemplate.trim()
        ? raw.subjectTemplate.trim()
        : base.subjectTemplate,
    lastSentAt: typeof raw.lastSentAt === 'number' && Number.isFinite(raw.lastSentAt) ? raw.lastSentAt : 0,
  };
}

export function normalizeSettings(
  incoming: Partial<CloudSettings>,
  existing?: CloudSettings,
): CloudSettings {
  const prev = existing ?? defaultSettings();
  const tz = sanitizeTimezone(incoming.timezone ?? prev.timezone);

  const rawEmail: Partial<EmailProviderConfig> = incoming.email ?? {};
  const p = rawEmail.provider ?? prev.email.provider;
  const provider: EmailProvider =
    p === 'resend' || p === 'brevo' || p === 'cloudflare' || p === 'webhook' ? p : 'resend';

  // Preserve stored API key if UI sends blank/masked placeholder
  let providerApiKey = prev.email.providerApiKey;
  if (typeof rawEmail.providerApiKey === 'string') {
    const trimmed = rawEmail.providerApiKey.trim();
    if (trimmed === '__CLEAR__') {
      providerApiKey = '';
    } else if (trimmed.length > 0 && !trimmed.startsWith('••••')) {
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

  // Preserve stored Google Drive OAuth secrets if client sends blank/masked placeholder
  const prevGdrive: GoogleDriveBackupConfig = { ...defaultGdriveConfig(), ...(prev.gdrive ?? {}) };
  const rawGdrive: Partial<GoogleDriveBackupConfig> = incoming.gdrive ?? {};
  const gdriveFormat: BackupFormat =
    rawGdrive.format === 'both' || rawGdrive.format === 'json' || rawGdrive.format === 'markdown'
      ? rawGdrive.format
      : prevGdrive.format;
  const mergeSecret = (incomingVal: unknown, existingVal: string): string => {
    if (typeof incomingVal !== 'string') return existingVal;
    const trimmed = incomingVal.trim();
    if (trimmed === '__CLEAR__') return '';
    if (trimmed.length > 0 && !trimmed.startsWith('••••')) return trimmed;
    return existingVal;
  };
  const gdrive: GoogleDriveBackupConfig = {
    enabled: typeof rawGdrive.enabled === 'boolean' ? rawGdrive.enabled : prevGdrive.enabled,
    autoBackupOnSync:
      typeof rawGdrive.autoBackupOnSync === 'boolean'
        ? rawGdrive.autoBackupOnSync
        : prevGdrive.autoBackupOnSync,
    clientId:
      typeof rawGdrive.clientId === 'string' ? rawGdrive.clientId.trim() : prevGdrive.clientId,
    clientSecret: mergeSecret(rawGdrive.clientSecret, prevGdrive.clientSecret),
    refreshToken: mergeSecret(rawGdrive.refreshToken, prevGdrive.refreshToken),
    folderName:
      typeof rawGdrive.folderName === 'string' && rawGdrive.folderName.trim()
        ? rawGdrive.folderName.trim().slice(0, 120)
        : prevGdrive.folderName || 'Readwiser Backups',
    format: gdriveFormat,
    lastBackupAt: prevGdrive.lastBackupAt,
    lastBackupError: prevGdrive.lastBackupError,
    lastBackupFiles: prevGdrive.lastBackupFiles,
  };

  return {
    enabled: typeof incoming.enabled === 'boolean' ? incoming.enabled : prev.enabled,
    timezone: tz,
    email: {
      provider,
      fromEmail:
        typeof rawEmail.fromEmail === 'string' ? rawEmail.fromEmail.trim() : prev.email.fromEmail,
      fromName:
        typeof rawEmail.fromName === 'string' && rawEmail.fromName.trim()
          ? rawEmail.fromName.trim()
          : prev.email.fromName || 'Readwiser',
      providerApiKey,
      webhookUrl:
        typeof rawEmail.webhookUrl === 'string' ? rawEmail.webhookUrl.trim() : prev.email.webhookUrl,
    },
    rules: rules.length > 0 ? rules : [defaultRule(tz)],
    gdrive,
  };
}

export function maskSettingsForClient(settings: CloudSettings): CloudSettings & {
  email: EmailProviderConfig & { hasProviderApiKey: boolean };
  gdrive: GoogleDriveBackupConfig & { hasClientSecret: boolean; hasRefreshToken: boolean };
} {
  const key = settings.email.providerApiKey;
  const masked = key ? `••••${key.slice(-4)}` : '';
  const gd: GoogleDriveBackupConfig = { ...defaultGdriveConfig(), ...(settings.gdrive ?? {}) };
  return {
    ...settings,
    email: {
      ...settings.email,
      providerApiKey: masked,
      hasProviderApiKey: Boolean(key),
    },
    gdrive: {
      ...gd,
      clientSecret: gd.clientSecret ? `••••${gd.clientSecret.slice(-4)}` : '',
      refreshToken: gd.refreshToken ? `••••${gd.refreshToken.slice(-4)}` : '',
      hasClientSecret: Boolean(gd.clientSecret),
      hasRefreshToken: Boolean(gd.refreshToken),
    },
  };
}

function cleanStringArray(val: unknown, fallback: string[]): string[] {
  if (!Array.isArray(val)) return [...fallback];
  return Array.from(
    new Set(val.map((v) => (typeof v === 'string' ? v.trim() : '')).filter(Boolean)),
  );
}
