-- Readwiser Cloudflare D1 Schema

CREATE TABLE IF NOT EXISTS books (
  hash TEXT PRIMARY KEY,
  title TEXT NOT NULL,
  author TEXT NOT NULL DEFAULT '',
  updated_at INTEGER NOT NULL DEFAULT 0,
  synced_at INTEGER NOT NULL,
  deleted INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS highlights (
  id TEXT PRIMARY KEY, -- "<bookHash>::<noteId>"
  book_hash TEXT NOT NULL,
  note_id TEXT NOT NULL,
  type TEXT NOT NULL DEFAULT 'annotation',
  text TEXT NOT NULL DEFAULT '',
  note TEXT NOT NULL DEFAULT '',
  color TEXT NOT NULL DEFAULT '',
  style TEXT NOT NULL DEFAULT '',
  page INTEGER NOT NULL DEFAULT -1,
  cfi TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL DEFAULT 0,
  updated_at INTEGER NOT NULL DEFAULT 0,
  synced_at INTEGER NOT NULL,
  deleted INTEGER NOT NULL DEFAULT 0,
  FOREIGN KEY (book_hash) REFERENCES books(hash)
);

CREATE INDEX IF NOT EXISTS idx_highlights_book_hash ON highlights(book_hash);
CREATE INDEX IF NOT EXISTS idx_highlights_deleted ON highlights(deleted);
CREATE INDEX IF NOT EXISTS idx_highlights_created_at ON highlights(created_at);

CREATE TABLE IF NOT EXISTS settings (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  config_json TEXT NOT NULL,
  updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS sent_state (
  rule_id TEXT NOT NULL,
  highlight_id TEXT NOT NULL,
  sent_at INTEGER NOT NULL,
  slot_key TEXT NOT NULL DEFAULT '',
  PRIMARY KEY (rule_id, highlight_id)
);

CREATE INDEX IF NOT EXISTS idx_sent_state_rule ON sent_state(rule_id);

CREATE TABLE IF NOT EXISTS dispatch_slots (
  slot_key TEXT PRIMARY KEY,
  dispatched_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS delivery_log (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  rule_id TEXT NOT NULL DEFAULT '',
  rule_name TEXT NOT NULL DEFAULT '',
  recipient TEXT NOT NULL DEFAULT '',
  subject TEXT NOT NULL DEFAULT '',
  highlight_count INTEGER NOT NULL DEFAULT 0,
  slot_key TEXT NOT NULL DEFAULT '',
  status TEXT NOT NULL, -- 'ok' | 'error' | 'skipped'
  error TEXT NOT NULL DEFAULT '',
  created_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_delivery_log_created_at ON delivery_log(created_at DESC);
