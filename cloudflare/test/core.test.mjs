import test from 'node:test';
import assert from 'node:assert/strict';
import {
  computeNextRunIso,
  findDueSlotKey,
  parseRecipients,
  selectHighlightsForRule,
} from '../dist-test/selector.js';
import { formatDigestEmail } from '../dist-test/email.js';
import {
  backupHighlightsToGoogleDrive,
  buildJsonBackup,
  buildMarkdownBackup,
  escapeDriveQueryValue,
} from '../dist-test/gdrive.js';
import {
  defaultRule,
  defaultSettings,
  maskSettingsForClient,
  normalizeSettings,
} from '../dist-test/types.js';

function sampleHighlights() {
  return [
    {
      id: 'b1::n1',
      bookHash: 'b1',
      bookTitle: 'Deep Work',
      bookAuthor: 'Cal Newport',
      noteId: 'n1',
      type: 'annotation',
      text: 'Clarity about what matters provides clarity about what does not.',
      note: 'Core principle',
      color: 'yellow',
      style: 'highlight',
      page: 12,
      cfi: 'cfi1',
      createdAt: 1000,
      updatedAt: 1000,
    },
    {
      id: 'b1::n2',
      bookHash: 'b1',
      bookTitle: 'Deep Work',
      bookAuthor: 'Cal Newport',
      noteId: 'n2',
      type: 'excerpt',
      text: 'x < y & "quoted"',
      note: '',
      color: 'blue',
      style: 'highlight',
      page: 45,
      cfi: 'cfi2',
      createdAt: 2000,
      updatedAt: 2000,
    },
  ];
}

test('normalizeSettings preserves existing API key when client sends masked/blank value', () => {
  const existing = defaultSettings();
  existing.email.providerApiKey = 're_supersecret_9999';

  const masked = maskSettingsForClient(existing);
  assert.equal(masked.email.providerApiKey, '••••9999');
  assert.equal(masked.email.hasProviderApiKey, true);

  const merged = normalizeSettings(
    { enabled: true, email: { ...existing.email, providerApiKey: masked.email.providerApiKey } },
    existing,
  );
  assert.equal(merged.enabled, true);
  assert.equal(merged.email.providerApiKey, 're_supersecret_9999');

  const cleared = normalizeSettings(
    { email: { ...existing.email, providerApiKey: '__CLEAR__' } },
    existing,
  );
  assert.equal(cleared.email.providerApiKey, '');
});

test('findDueSlotKey matches rule timezone (Asia/Baghdad UTC+3) and builds idempotent key', () => {
  const rule = defaultRule('Asia/Baghdad');
  rule.scheduleTimes = ['08:00'];
  rule.daysOfWeek = [1]; // Monday

  const ts = Date.parse('2026-12-28T05:00:00Z');
  assert.equal(findDueSlotKey(rule, ts, 2), 'default_2026-12-28_08:00');
  assert.equal(findDueSlotKey(rule, ts + 60_000, 2), 'default_2026-12-28_08:00');
  assert.equal(findDueSlotKey(rule, ts + 10 * 60_000, 2), null);

  const next = computeNextRunIso(rule, ts + 60_000);
  assert.ok(next && next.includes('2027-01-04 08:00'));
});

test('selectHighlightsForRule handles SELECTED_ONLY and anti-repeat cycle reset', () => {
  const items = sampleHighlights();
  const rule = defaultRule('UTC');
  rule.digestMode = 'SELECTED_ONLY';
  rule.selectedHighlightIds = ['b1::n2'];
  const picked = selectHighlightsForRule(items, rule, new Set());
  assert.equal(picked.chosen.length, 1);
  assert.equal(picked.chosen[0].id, 'b1::n2');

  rule.digestMode = 'RANDOM';
  rule.maxPerEmail = 1;
  rule.avoidRepeats = true;
  const sent = new Set(['b1::n1']);
  const second = selectHighlightsForRule(items, rule, sent, () => 0.1);
  assert.equal(second.chosen[0].id, 'b1::n2');
  assert.equal(second.resetCycle, false);

  sent.add('b1::n2');
  const wrapped = selectHighlightsForRule(items, rule, sent, () => 0.1);
  assert.equal(wrapped.chosen.length, 1);
  assert.equal(wrapped.resetCycle, true);
});

test('formatDigestEmail escapes HTML and supports placeholders', () => {
  const rule = defaultRule('UTC');
  rule.name = 'Morning Review';
  rule.subjectTemplate = '{rule}: {count} from {books}';
  const email = formatDigestEmail(rule, sampleHighlights(), Date.parse('2026-12-28T08:00:00Z'));
  assert.equal(email.subject, 'Morning Review: 2 from Deep Work');
  assert.ok(email.html.includes('x &lt; y &amp; &quot;quoted&quot;'));
  assert.ok(email.plainText.includes('Core principle'));

  rule.includeNotes = false;
  const noNotes = formatDigestEmail(rule, sampleHighlights(), Date.parse('2026-12-28T08:00:00Z'));
  assert.ok(noNotes.plainText.includes('Clarity about what matters'));
  assert.ok(!noNotes.plainText.includes('Core principle'));
  assert.ok(!noNotes.html.includes('Core principle'));
  assert.ok(!noNotes.html.includes('<strong>Note:</strong>'));

  const normalized = normalizeSettings({ rules: [{ ...rule, includeNotes: false }] });
  assert.equal(normalized.rules[0].includeNotes, false);
  const defaulted = normalizeSettings({ rules: [{ id: 'r1', name: 'Default' }] });
  assert.equal(defaulted.rules[0].includeNotes, true);
});

test('parseRecipients deduplicates and validates comma-separated emails', () => {
  assert.deepEqual(parseRecipients('a@b.com, c@d.org; a@b.com  invalid'), ['a@b.com', 'c@d.org']);
});

test('normalizeSettings masks, preserves, and clears Google Drive OAuth secrets', () => {
  const existing = defaultSettings();
  existing.gdrive.clientId = '123.apps.googleusercontent.com';
  existing.gdrive.clientSecret = 'GOCSPX-secret-1234';
  existing.gdrive.refreshToken = '1//refresh-5678';

  const masked = maskSettingsForClient(existing);
  assert.equal(masked.gdrive.clientSecret, '••••1234');
  assert.equal(masked.gdrive.refreshToken, '••••5678');
  assert.equal(masked.gdrive.hasClientSecret, true);
  assert.equal(masked.gdrive.hasRefreshToken, true);

  const preserved = normalizeSettings(
    { gdrive: { ...masked.gdrive, enabled: true, folderName: 'My Books' } },
    existing,
  );
  assert.equal(preserved.gdrive.enabled, true);
  assert.equal(preserved.gdrive.folderName, 'My Books');
  assert.equal(preserved.gdrive.clientSecret, 'GOCSPX-secret-1234');
  assert.equal(preserved.gdrive.refreshToken, '1//refresh-5678');

  const cleared = normalizeSettings(
    { gdrive: { clientSecret: '__CLEAR__', refreshToken: '__CLEAR__' } },
    existing,
  );
  assert.equal(cleared.gdrive.clientSecret, '');
  assert.equal(cleared.gdrive.refreshToken, '');
});

test('buildJsonBackup and buildMarkdownBackup format books and highlights cleanly', () => {
  const ts = Date.parse('2026-12-28T12:00:00Z');
  const items = sampleHighlights();
  const jsonText = buildJsonBackup(items, ts);
  const parsed = JSON.parse(jsonText);
  assert.equal(parsed.bookCount, 1);
  assert.equal(parsed.highlightCount, 2);
  assert.equal(parsed.books[0].title, 'Deep Work');
  assert.equal(parsed.books[0].highlights[0].page, 12);

  const md = buildMarkdownBackup(items, ts);
  assert.ok(md.includes('## Deep Work'));
  assert.ok(md.includes('*Cal Newport*'));
  assert.ok(md.includes('> Clarity about what matters'));
  assert.ok(md.includes('**Note:** Core principle'));
  assert.equal(escapeDriveQueryValue("O'Brien\\Books"), "O\\'Brien\\\\Books");
});

test('backupHighlightsToGoogleDrive refreshes token, creates folder, and uploads JSON + Markdown', async () => {
  const origFetch = globalThis.fetch;
  const calls = [];
  globalThis.fetch = async (url, init = {}) => {
    const u = String(url);
    calls.push({ url: u, method: init.method || 'GET', body: init.body });
    if (u === 'https://oauth2.googleapis.com/token') {
      return new Response(JSON.stringify({ access_token: 'tok_abc' }), { status: 200 });
    }
    if (u.startsWith('https://www.googleapis.com/drive/v3/files?')) {
      return new Response(JSON.stringify({ files: [] }), { status: 200 });
    }
    if (u === 'https://www.googleapis.com/drive/v3/files' && init.method === 'POST') {
      return new Response(JSON.stringify({ id: 'folder_1' }), { status: 200 });
    }
    if (u.startsWith('https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart')) {
      return new Response(JSON.stringify({ id: `file_${calls.length}` }), { status: 200 });
    }
    return new Response('unexpected', { status: 500 });
  };

  try {
    const cfg = {
      enabled: true,
      autoBackupOnSync: true,
      clientId: 'cid',
      clientSecret: 'csec',
      refreshToken: 'rtok',
      folderName: 'Readwiser Backups',
      format: 'both',
      lastBackupAt: 0,
      lastBackupError: '',
      lastBackupFiles: [],
    };
    const res = await backupHighlightsToGoogleDrive(cfg, sampleHighlights(), 1700000000000);
    assert.equal(res.folderId, 'folder_1');
    assert.deepEqual(res.files, ['readwiser-highlights.json', 'readwiser-highlights.md']);
    assert.equal(res.bookCount, 1);
    assert.equal(res.highlightCount, 2);
    const uploads = calls.filter((c) => c.url.includes('/upload/drive/v3/files'));
    assert.equal(uploads.length, 2);
    assert.ok(String(uploads[0].body).includes('readwiser-highlights.json'));
    assert.ok(String(uploads[1].body).includes('readwiser-highlights.md'));
  } finally {
    globalThis.fetch = origFetch;
  }
});
