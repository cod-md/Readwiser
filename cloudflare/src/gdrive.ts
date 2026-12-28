import type { GoogleDriveBackupConfig, StoredHighlight } from './types';

export interface DriveBackupResult {
  folderId: string;
  folderName: string;
  files: string[];
  bookCount: number;
  highlightCount: number;
  backedUpAt: number;
}

export function escapeDriveQueryValue(value: string): string {
  return value.replace(/\\/g, '\\\\').replace(/'/g, "\\'");
}

export interface BackupBookGroup {
  hash: string;
  title: string;
  author: string;
  highlights: StoredHighlight[];
}

export function groupHighlightsByBook(highlights: StoredHighlight[]): BackupBookGroup[] {
  const byHash = new Map<string, BackupBookGroup>();
  for (const h of highlights) {
    let group = byHash.get(h.bookHash);
    if (!group) {
      group = {
        hash: h.bookHash,
        title: h.bookTitle || 'Untitled Book',
        author: h.bookAuthor || '',
        highlights: [],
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

export function buildJsonBackup(highlights: StoredHighlight[], generatedAt = Date.now()): string {
  const books = groupHighlightsByBook(highlights);
  const payload = {
    source: 'Readwiser',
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
        updatedAt: h.updatedAt,
      })),
    })),
  };
  return JSON.stringify(payload, null, 2);
}

export function buildMarkdownBackup(highlights: StoredHighlight[], generatedAt = Date.now()): string {
  const books = groupHighlightsByBook(highlights);
  const lines: string[] = [
    '# Readwiser Highlights Backup',
    '',
    `- **Generated:** ${new Date(generatedAt).toISOString()}`,
    `- **Books:** ${books.length}`,
    `- **Highlights:** ${highlights.length}`,
    '',
  ];

  if (books.length === 0) {
    lines.push('_No highlights synced yet._', '');
    return lines.join('\n');
  }

  for (const b of books) {
    lines.push(`## ${b.title}`);
    if (b.author) {
      lines.push(`*${b.author}*`);
    }
    lines.push('');
    for (const h of b.highlights) {
      if (h.text) {
        const quoted = h.text.replace(/\r?\n/g, '\n> ');
        lines.push(`> ${quoted}`);
        lines.push('');
      }
      if (h.note) {
        lines.push(`**Note:** ${h.note}`);
        lines.push('');
      }
      const meta: string[] = [];
      if (h.page > 0) meta.push(`p. ${h.page}`);
      if (h.type) meta.push(h.type);
      if (h.color) meta.push(h.color);
      if (h.createdAt > 0) meta.push(new Date(h.createdAt).toISOString().slice(0, 10));
      if (meta.length > 0) {
        lines.push(`_${meta.join(' · ')}_`);
        lines.push('');
      }
      lines.push('---', '');
    }
  }
  return lines.join('\n');
}

export function isGdriveConfigured(cfg?: Partial<GoogleDriveBackupConfig>): boolean {
  return Boolean(
    cfg &&
      cfg.clientId &&
      cfg.clientId.trim() &&
      cfg.clientSecret &&
      cfg.clientSecret.trim() &&
      cfg.refreshToken &&
      cfg.refreshToken.trim(),
  );
}

export async function refreshGoogleAccessToken(
  clientId: string,
  clientSecret: string,
  refreshToken: string,
): Promise<string> {
  const form = new URLSearchParams({
    client_id: clientId.trim(),
    client_secret: clientSecret.trim(),
    refresh_token: refreshToken.trim(),
    grant_type: 'refresh_token',
  });
  const resp = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: form.toString(),
  });
  const data = (await resp.json().catch(() => ({}))) as {
    access_token?: string;
    error?: string;
    error_description?: string;
  };
  if (!resp.ok || !data.access_token) {
    const detail = data.error_description || data.error || `HTTP ${resp.status}`;
    throw new Error(`Google OAuth token refresh failed: ${detail}`);
  }
  return data.access_token;
}

export async function exchangeGoogleAuthCode(
  clientId: string,
  clientSecret: string,
  code: string,
  redirectUri = 'https://developers.google.com/oauthplayground',
): Promise<string> {
  const form = new URLSearchParams({
    client_id: clientId.trim(),
    client_secret: clientSecret.trim(),
    code: code.trim(),
    redirect_uri: redirectUri.trim(),
    grant_type: 'authorization_code',
  });
  const resp = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: form.toString(),
  });
  const data = (await resp.json().catch(() => ({}))) as {
    refresh_token?: string;
    error?: string;
    error_description?: string;
  };
  if (!resp.ok || !data.refresh_token) {
    const detail =
      data.error_description ||
      data.error ||
      (resp.ok ? 'Google did not return a refresh_token (add access_type=offline&prompt=consent).' : `HTTP ${resp.status}`);
    throw new Error(`Google OAuth code exchange failed: ${detail}`);
  }
  return data.refresh_token;
}

async function driveJson<T>(url: string, accessToken: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  headers.set('Authorization', `Bearer ${accessToken}`);
  const resp = await fetch(url, { ...init, headers });
  const text = await resp.text();
  if (!resp.ok) {
    let detail = text || `HTTP ${resp.status}`;
    try {
      const parsed = JSON.parse(text) as { error?: { message?: string } };
      if (parsed.error?.message) detail = parsed.error.message;
    } catch {
      // keep raw text
    }
    throw new Error(`Google Drive API error (${resp.status}): ${detail}`);
  }
  return (text ? JSON.parse(text) : {}) as T;
}

async function findOrCreateFolder(accessToken: string, folderName: string): Promise<string> {
  const cleanName = folderName.trim() || 'Readwiser Backups';
  const q = `name = '${escapeDriveQueryValue(cleanName)}' and mimeType = 'application/vnd.google-apps.folder' and trashed = false`;
  const searchUrl =
    'https://www.googleapis.com/drive/v3/files?' +
    new URLSearchParams({ q, fields: 'files(id,name)', pageSize: '5' }).toString();
  const found = await driveJson<{ files?: Array<{ id: string; name: string }> }>(searchUrl, accessToken);
  if (found.files && found.files.length > 0 && found.files[0].id) {
    return found.files[0].id;
  }

  const created = await driveJson<{ id?: string }>('https://www.googleapis.com/drive/v3/files', accessToken, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json; charset=utf-8' },
    body: JSON.stringify({
      name: cleanName,
      mimeType: 'application/vnd.google-apps.folder',
    }),
  });
  if (!created.id) {
    throw new Error('Google Drive did not return a folder ID.');
  }
  return created.id;
}

function buildMultipartBody(
  metadata: Record<string, unknown>,
  contentMime: string,
  content: string,
): { body: string; contentType: string } {
  const boundary = 'readwiser_drive_boundary_7f3a91c2';
  const parts = [
    `--${boundary}\r\n`,
    'Content-Type: application/json; charset=UTF-8\r\n\r\n',
    JSON.stringify(metadata),
    `\r\n--${boundary}\r\n`,
    `Content-Type: ${contentMime}; charset=UTF-8\r\n\r\n`,
    content,
    `\r\n--${boundary}--\r\n`,
  ];
  return {
    body: parts.join(''),
    contentType: `multipart/related; boundary=${boundary}`,
  };
}

async function upsertDriveFile(
  accessToken: string,
  folderId: string,
  filename: string,
  mimeType: string,
  content: string,
): Promise<string> {
  const q = `name = '${escapeDriveQueryValue(filename)}' and '${escapeDriveQueryValue(folderId)}' in parents and trashed = false`;
  const searchUrl =
    'https://www.googleapis.com/drive/v3/files?' +
    new URLSearchParams({ q, fields: 'files(id,name)', pageSize: '5' }).toString();
  const found = await driveJson<{ files?: Array<{ id: string }> }>(searchUrl, accessToken);
  const existingId = found.files && found.files.length > 0 ? found.files[0].id : '';

  if (existingId) {
    const mp = buildMultipartBody({ name: filename, mimeType }, mimeType, content);
    const updated = await driveJson<{ id?: string }>(
      `https://www.googleapis.com/upload/drive/v3/files/${encodeURIComponent(existingId)}?uploadType=multipart`,
      accessToken,
      {
        method: 'PATCH',
        headers: { 'Content-Type': mp.contentType },
        body: mp.body,
      },
    );
    return updated.id || existingId;
  }

  const mp = buildMultipartBody({ name: filename, mimeType, parents: [folderId] }, mimeType, content);
  const created = await driveJson<{ id?: string }>(
    'https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart',
    accessToken,
    {
      method: 'POST',
      headers: { 'Content-Type': mp.contentType },
      body: mp.body,
    },
  );
  if (!created.id) {
    throw new Error(`Google Drive did not return a file ID for ${filename}.`);
  }
  return created.id;
}

export async function backupHighlightsToGoogleDrive(
  cfg: GoogleDriveBackupConfig,
  highlights: StoredHighlight[],
  nowMs = Date.now(),
): Promise<DriveBackupResult> {
  if (!isGdriveConfigured(cfg)) {
    throw new Error('Google Drive backup needs Client ID, Client Secret, and Refresh Token.');
  }
  const accessToken = await refreshGoogleAccessToken(cfg.clientId, cfg.clientSecret, cfg.refreshToken);
  const folderName = (cfg.folderName || 'Readwiser Backups').trim();
  const folderId = await findOrCreateFolder(accessToken, folderName);

  const files: string[] = [];
  if (cfg.format === 'both' || cfg.format === 'json') {
    await upsertDriveFile(
      accessToken,
      folderId,
      'readwiser-highlights.json',
      'application/json',
      buildJsonBackup(highlights, nowMs),
    );
    files.push('readwiser-highlights.json');
  }
  if (cfg.format === 'both' || cfg.format === 'markdown') {
    await upsertDriveFile(
      accessToken,
      folderId,
      'readwiser-highlights.md',
      'text/markdown',
      buildMarkdownBackup(highlights, nowMs),
    );
    files.push('readwiser-highlights.md');
  }

  const bookCount = new Set(highlights.map((h) => h.bookHash)).size;
  return {
    folderId,
    folderName,
    files,
    bookCount,
    highlightCount: highlights.length,
    backedUpAt: nowMs,
  };
}
