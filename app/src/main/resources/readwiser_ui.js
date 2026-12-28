(function () {
  if (window.__readwiserLoaded) return;
  var okOrigin =
    location.hostname === 'tauri.localhost' ||
    location.hostname === 'localhost' ||
    location.protocol === 'tauri:';
  if (!okOrigin) return;
  window.__readwiserLoaded = true;

  var pending = {};
  var reqSeq = 1;

  window.__readwiserResolve = function (id, payload) {
    var fn = pending[id];
    if (fn) {
      delete pending[id];
      fn(payload || { ok: false, error: 'Empty response' });
    }
  };

  function callNative(method, args) {
    return new Promise(function (resolve) {
      if (!window.ReadwiserNative || typeof window.ReadwiserNative.call !== 'function') {
        resolve({ ok: false, error: 'Readwiser native bridge not ready yet. Reload Readest once.' });
        return;
      }
      var id = reqSeq++;
      pending[id] = resolve;
      try {
        window.ReadwiserNative.call(
          window.__readwiserToken || '',
          id,
          method,
          JSON.stringify(args || {}),
        );
      } catch (e) {
        delete pending[id];
        resolve({ ok: false, error: String(e) });
      }
      var timeoutMs = method === 'gd_sync_now' ? 180000 : (method === 'cf_auto_setup' ? 120000 : 30000);
      setTimeout(function () {
        if (pending[id]) {
          delete pending[id];
          resolve({ ok: false, error: 'Request timed out: ' + method });
        }
      }, timeoutMs);
    });
  }

  function esc(s) {
    return String(s == null ? '' : s)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  function isDarkTheme() {
    var dt = (document.documentElement.getAttribute('data-theme') || '').toLowerCase();
    if (dt.indexOf('dark') !== -1) return true;
    if (dt.indexOf('light') !== -1) return false;
    try {
      return window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches;
    } catch (e) {
      return false;
    }
  }

  function readCssVar(name, fallback) {
    try {
      var v = getComputedStyle(document.documentElement).getPropertyValue(name).trim();
      return v || fallback;
    } catch (e) {
      return fallback;
    }
  }

  function applyThemeVars(el) {
    if (!el) return;
    var dark = isDarkTheme();
    var bg = readCssVar('--color-base-100', dark ? '#18181b' : '#ffffff');
    var bg2 = readCssVar('--color-base-200', dark ? '#27272a' : '#f4f4f5');
    var bg3 = readCssVar('--color-base-300', dark ? '#3f3f46' : '#e4e4e7');
    var fg = readCssVar('--color-base-content', dark ? '#f4f4f5' : '#18181b');
    var pri = readCssVar('--color-primary', dark ? '#818cf8' : '#4f46e5');
    var prifg = readCssVar('--color-primary-content', '#ffffff');

    el.style.setProperty('--rw-bg', bg);
    el.style.setProperty('--rw-bg2', bg2);
    el.style.setProperty('--rw-border', bg3);
    el.style.setProperty('--rw-fg', fg);
    el.style.setProperty('--rw-muted', dark ? 'rgba(244,244,245,0.65)' : 'rgba(24,24,27,0.62)');
    el.style.setProperty('--rw-primary', pri);
    el.style.setProperty('--rw-primary-fg', prifg);
    el.style.setProperty('--rw-ok', dark ? '#4ade80' : '#15803d');
    el.style.setProperty('--rw-err', dark ? '#f87171' : '#b91c1c');
    el.style.setProperty('--rw-backdrop', dark ? 'rgba(0,0,0,0.65)' : 'rgba(15,23,42,0.42)');
  }

  function injectStyles() {
    if (document.getElementById('rw-styles')) return;
    var css = [
      '#rw-overlay{position:fixed;inset:0;z-index:2147483500;background:var(--rw-backdrop,rgba(0,0,0,.5));display:flex;align-items:flex-end;justify-content:center;font-family:Inter,ui-sans-serif,system-ui,-apple-system,sans-serif;}',
      '@media(min-width:640px){#rw-overlay{align-items:center;padding:16px;}}',
      '#rw-sheet{width:100%;max-width:720px;max-height:92vh;background:var(--rw-bg,#fff);color:var(--rw-fg,#111);border:1px solid var(--rw-border,#ddd);border-radius:18px 18px 0 0;display:flex;flex-direction:column;overflow:hidden;box-shadow:0 20px 50px rgba(0,0,0,.35);}',
      '@media(min-width:640px){#rw-sheet{border-radius:18px;max-height:86vh;}}',
      '#rw-header{flex:0 0 auto;display:flex;align-items:center;justify-content:space-between;padding:14px 16px;border-bottom:1px solid var(--rw-border,#ddd);background:var(--rw-bg,#fff);}',
      '#rw-header h2{margin:0;font-size:18px;font-weight:700;color:var(--rw-fg,#111);}',
      '#rw-header small{display:block;font-size:12px;color:var(--rw-muted,#666);margin-top:2px;}',
      '.rw-close{border:1px solid var(--rw-border,#ddd);background:var(--rw-bg2,#f4f4f5);color:var(--rw-fg,#111);border-radius:10px;padding:6px 12px;font-size:13px;font-weight:600;cursor:pointer;}',
      '#rw-tabs{flex:0 0 auto;display:flex;align-items:center;gap:6px;padding:8px 12px;border-bottom:1px solid var(--rw-border,#ddd);overflow-x:auto;overflow-y:hidden;-webkit-overflow-scrolling:touch;background:var(--rw-bg2,#f4f4f5);}',
      '.rw-tab{flex:1 0 auto;white-space:nowrap;border:none;background:transparent;color:var(--rw-muted,#666);padding:9px 12px;line-height:1.25;border-radius:10px;font-size:13px;font-weight:600;cursor:pointer;}',
      '.rw-tab.active{background:var(--rw-bg,#fff);color:var(--rw-fg,#111);box-shadow:0 1px 4px rgba(0,0,0,.1);}',
      '#rw-body{flex:1 1 auto;min-height:0;overflow-y:auto;padding:14px 16px 44px;-webkit-overflow-scrolling:touch;}',
      '.rw-card{background:var(--rw-bg2,#f4f4f5);border:1px solid var(--rw-border,#ddd);border-radius:14px;padding:13px;margin-bottom:12px;}',
      '.rw-card h3{margin:0 0 8px;font-size:14px;font-weight:700;color:var(--rw-fg,#111);display:flex;align-items:center;justify-content:space-between;gap:8px;}',
      '.rw-label{display:block;font-size:12px;color:var(--rw-muted,#666);margin:9px 0 4px;font-weight:600;}',
      '.rw-input,.rw-select{width:100%;box-sizing:border-box;background:var(--rw-bg,#fff);color:var(--rw-fg,#111);border:1px solid var(--rw-border,#ccc);border-radius:10px;padding:9px 11px;font-size:14px;outline:none;}',
      '.rw-select{padding-right:28px;}',
      '.rw-input:focus,.rw-select:focus{border-color:var(--rw-primary,#4f46e5);}',
      '.rw-row{display:flex;gap:8px;align-items:center;}',
      '.rw-row > *{flex:1;min-width:0;}',
      '.rw-btn{display:inline-flex;align-items:center;justify-content:center;gap:6px;padding:9px 13px;border-radius:10px;border:1px solid var(--rw-border,#ccc);background:var(--rw-bg,#fff);color:var(--rw-fg,#111);font-size:13px;font-weight:600;cursor:pointer;}',
      '.rw-btn-primary{background:var(--rw-primary,#4f46e5);color:var(--rw-primary-fg,#fff);border-color:transparent;}',
      '.rw-btn-danger{color:var(--rw-err,#b91c1c);border-color:var(--rw-err,#b91c1c);background:transparent;}',
      '.rw-btn-sm{padding:6px 10px;font-size:12px;border-radius:8px;}',
      '.rw-btn-row{display:flex;flex-wrap:wrap;gap:8px;margin-top:10px;}',
      '.rw-toggle{display:flex;align-items:center;justify-content:space-between;gap:10px;padding:7px 0;font-size:13px;color:var(--rw-fg,#111);cursor:pointer;}',
      '.rw-toggle input{width:18px;height:18px;accent-color:var(--rw-primary,#4f46e5);}',
      '.rw-chips{display:flex;flex-wrap:wrap;gap:6px;margin-top:6px;}',
      '.rw-chip{padding:5px 10px;border-radius:999px;border:1px solid var(--rw-border,#ccc);background:var(--rw-bg,#fff);color:var(--rw-fg,#111);font-size:12px;font-weight:600;cursor:pointer;}',
      '.rw-chip.active{background:var(--rw-primary,#4f46e5);color:var(--rw-primary-fg,#fff);border-color:transparent;}',
      '.rw-banner{padding:10px 12px;border-radius:10px;font-size:12.5px;margin-bottom:10px;border:1px solid var(--rw-border,#ccc);background:var(--rw-bg,#fff);color:var(--rw-fg,#111);line-height:1.4;}',
      '.rw-banner.ok{border-color:var(--rw-ok,#15803d);color:var(--rw-ok,#15803d);}',
      '.rw-banner.err{border-color:var(--rw-err,#b91c1c);color:var(--rw-err,#b91c1c);}',
      '.rw-book-item{border:1px solid var(--rw-border,#ccc);border-radius:12px;margin-bottom:8px;overflow:hidden;background:var(--rw-bg,#fff);}',
      '.rw-book-head{display:flex;align-items:center;justify-content:space-between;padding:10px 12px;cursor:pointer;gap:8px;}',
      '.rw-book-head b{font-size:13.5px;color:var(--rw-fg,#111);display:block;}',
      '.rw-book-head span{font-size:11.5px;color:var(--rw-muted,#666);}',
      '.rw-hl-row{display:flex;gap:8px;align-items:flex-start;padding:9px 12px;border-top:1px solid var(--rw-border,#eee);font-size:12.5px;line-height:1.45;}',
      '.rw-hl-row input{margin-top:3px;width:16px;height:16px;flex-shrink:0;accent-color:var(--rw-primary,#4f46e5);}',
      '.rw-dot{display:inline-block;width:8px;height:8px;border-radius:999px;margin-right:4px;vertical-align:middle;}',
      '.rw-log-row{padding:8px 0;border-top:1px solid var(--rw-border,#ddd);font-size:12px;line-height:1.4;}',
      '.rw-muted{color:var(--rw-muted,#666);font-size:12px;}',
    ].join('\n');
    var style = document.createElement('style');
    style.id = 'rw-styles';
    style.textContent = css;
    document.head.appendChild(style);
  }

  var state = {
    open: false,
    tab: 'cloudflare',
    banner: null,
    setupBusy: false,
    setupSteps: [],
    local: window.__readwiserBootPrefs || {
      workerUrl: '',
      hasApiKey: false,
      apiKeyMasked: '',
      autoSync: true,
      showFloatingButton: true,
      showMenuEntry: true,
      lastSyncTime: 0,
      lastSyncStatus: 'Not synced yet',
      configured: false,
      deviceTimezone: Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC',
    },
    librarySummary: { bookCount: 0, highlightCount: 0, sourceDir: '' },
    libraryBooks: [],
    expandedBooks: {},
    searchQuery: '',
    activeRuleIdx: 0,
    cloudStatus: null,
    cloud: {
      enabled: false,
      timezone: Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC',
      email: {
        provider: 'resend',
        fromEmail: '',
        fromName: 'Readwiser',
        providerApiKey: '',
        hasProviderApiKey: false,
        webhookUrl: '',
      },
      rules: [newRule(Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC', 'default', 'Daily Digest')],
    },
  };

  function newRule(tz, id, name) {
    return {
      id: id || 'rule_' + Math.random().toString(36).slice(2, 8),
      name: name || 'New Rule',
      enabled: true,
      recipientEmail: '',
      timezone: tz || 'UTC',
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

  function setBanner(kind, text) {
    state.banner = text ? { kind: kind, text: text } : null;
    renderModal();
  }

  function fmtTime(ms) {
    if (!ms) return 'Never';
    try {
      return new Date(ms).toLocaleString();
    } catch (e) {
      return String(ms);
    }
  }

  function colorDot(c) {
    var map = { yellow: '#eab308', red: '#ef4444', green: '#22c55e', blue: '#3b82f6', violet: '#8b5cf6' };
    var hex = map[(c || '').toLowerCase()] || (c && c.charAt(0) === '#' ? c : '#eab308');
    return '<span class="rw-dot" style="background:' + esc(hex) + '"></span>';
  }

  function integrationSubtitle() {
    if (!state.local.configured) return 'Tap to connect Cloudflare D1';
    var count = state.librarySummary.highlightCount || 0;
    return 'Synced ' + count + ' highlight' + (count === 1 ? '' : 's') + (state.cloud.enabled ? ' · Active' : ' · Paused');
  }

  function deviceTz() {
    var fromJava = state.local && state.local.deviceTimezone;
    if (fromJava && fromJava.trim()) return fromJava.trim();
    try {
      var fromJs = Intl.DateTimeFormat().resolvedOptions().timeZone;
      if (fromJs && fromJs.trim()) return fromJs.trim();
    } catch (e) {}
    return 'UTC';
  }

  function applyDefaultTimezone() {
    var dtz = deviceTz();
    if (!state.cloud) return;
    if (!state.cloud.timezone || (state.cloud.timezone === 'UTC' && dtz !== 'UTC')) {
      state.cloud.timezone = dtz;
    }
    if (Array.isArray(state.cloud.rules)) {
      state.cloud.rules.forEach(function (r) {
        if (!r.timezone || (r.timezone === 'UTC' && dtz !== 'UTC')) {
          r.timezone = dtz;
        }
      });
    }
  }

  function tzOffsetLabel(tz) {
    try {
      var parts = new Intl.DateTimeFormat('en-US', {
        timeZone: tz,
        timeZoneName: 'shortOffset',
      }).formatToParts(new Date());
      var off = parts.find(function (p) { return p.type === 'timeZoneName'; });
      return off ? off.value : '';
    } catch (e) {
      return '';
    }
  }

  function removeLegacyInjectedButtons() {
    var fab = document.getElementById('rw-fab');
    if (fab) fab.remove();
    document.querySelectorAll('[data-rw-row="menu"]').forEach(function (el) { el.remove(); });
  }

  function injectSettingsIntegrationRow() {
    var section = document.querySelector('[data-setting-id="settings.integrations.sync"] .divide-y');
    if (!section) return;
    var row = section.querySelector('[data-rw-row="integration"]');
    if (row) {
      var sub = row.querySelector('[data-rw-status]');
      if (sub) sub.textContent = integrationSubtitle();
      return;
    }
    row = document.createElement('button');
    row.type = 'button';
    row.setAttribute('data-rw-row', 'integration');
    row.className = 'group flex w-full items-center gap-3 px-4 py-3 text-start transition-colors duration-150 focus-visible:outline-hidden';
    row.innerHTML =
      '<span class="flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-base-200 text-base-content/70 transition-colors duration-150 group-hover:bg-base-300/70">' +
      '<svg viewBox="0 0 24 24" class="h-5 w-5" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">' +
      '<path d="M4 6h16v12H4z"/><path d="M4 7l8 6 8-6"/>' +
      '</svg></span>' +
      '<div class="flex min-w-0 flex-1 flex-col gap-0.5">' +
      '<span class="text-base-content text-[0.95em] font-medium">Readwiser</span>' +
      '<span data-rw-status class="text-base-content/65 truncate text-[0.85em]">' + esc(integrationSubtitle()) + '</span>' +
      '</div>' +
      '<svg viewBox="0 0 24 24" class="text-base-content/50 h-5 w-5 shrink-0" fill="none" stroke="currentColor" stroke-width="2"><path d="M9 18l6-6-6-6"/></svg>';
    row.addEventListener('click', function (e) {
      e.preventDefault();
      e.stopPropagation();
      openModal();
    });
    section.appendChild(row);
  }

  async function refreshAllState() {
    var res = await callNative('get_state', {});
    if (res && res.ok) {
      state.local = res.local || state.local;
      if (res.gdSync) state.gdSync = res.gdSync;
      state.librarySummary = res.library || state.librarySummary;
      if (res.cachedCloudSettings && res.cachedCloudSettings.rules) {
        state.cloud = res.cachedCloudSettings;
      }
      applyDefaultTimezone();
    }
    removeLegacyInjectedButtons();
    injectSettingsIntegrationRow();

    if (state.local.configured) {
      var cf = await callNative('cf_get_settings', {});
      if (cf && cf.ok && cf.settings) {
        state.cloud = cf.settings;
        applyDefaultTimezone();
      }
    }
    if (state.open) renderModal();
  }

  async function loadLibraryForModal() {
    var res = await callNative('get_library', {});
    if (res && res.ok) {
      state.libraryBooks = res.books || [];
      state.librarySummary = {
        bookCount: res.bookCount || 0,
        highlightCount: res.highlightCount || 0,
        sourceDir: res.sourceDir || '',
      };
      if (state.open) renderModal();
    }
  }

  async function loadCloudStatus() {
    if (!state.local.configured) return;
    var res = await callNative('cf_get_status', {});
    if (res && res.ok) {
      state.cloudStatus = res;
      if (state.open) renderModal();
    }
  }

  function openModal() {
    if (state.open) return;
    state.open = true;
    state.banner = null;
    try {
      history.pushState({ readwiserModal: true }, '');
    } catch (e) {}
    renderModal();
    refreshAllState().then(function () {
      loadLibraryForModal();
      if (state.local.configured) loadCloudStatus();
    });
  }

  function closeModal(fromPopState) {
    if (!state.open) return;
    state.open = false;
    var ov = document.getElementById('rw-overlay');
    if (ov) ov.remove();
    if (!fromPopState && history.state && history.state.readwiserModal) {
      try { history.back(); } catch (e) {}
    }
  }

  window.addEventListener('popstate', function () {
    if (state.open) closeModal(true);
  });

  document.addEventListener('keydown', function (e) {
    if (e.key === 'Escape' && state.open) closeModal(false);
  });

  function activeRule() {
    if (!state.cloud.rules || state.cloud.rules.length === 0) {
      state.cloud.rules = [newRule(state.cloud.timezone || state.local.deviceTimezone || 'UTC', 'default', 'Daily Digest')];
    }
    if (state.activeRuleIdx < 0 || state.activeRuleIdx >= state.cloud.rules.length) {
      state.activeRuleIdx = 0;
    }
    return state.cloud.rules[state.activeRuleIdx];
  }

  function renderCloudflareTab() {
    var l = state.local;
    var em = state.cloud.email || {};
    var stepsHtml = (state.setupSteps && state.setupSteps.length > 0)
      ? '<div class="rw-banner" style="margin-top:10px;white-space:pre-line;font-family:ui-monospace,monospace;font-size:11.5px;">' +
          esc(state.setupSteps.join('\n')) + '</div>'
      : '';

    return (
      '<div class="rw-card">' +
      '<h3>' + (l.configured ? 'Re-deploy / Update Cloudflare Backend' : 'One-Tap Auto-Setup Cloudflare') + '</h3>' +
      '<div class="rw-muted">Paste a Cloudflare API Token and Readwiser creates your D1 database, runs the schema, deploys the Worker, sets the secret key, turns on the Cron schedule, and syncs your Readest highlights automatically. <strong>Your token is used once and never saved.</strong></div>' +
      '<div class="rw-muted" style="margin-top:5px;">Token permissions (<em>dash.cloudflare.com → Profile → API Tokens → Custom Token</em>): <strong>Workers Scripts: Edit</strong>, <strong>D1: Edit</strong>, and <strong>Account Settings: Read</strong> (optional if you paste Account ID).</div>' +
      '<label class="rw-label">Cloudflare API Token</label>' +
      '<input id="rw-cf-token" class="rw-input" type="password" placeholder="Paste Cloudflare API token…"/>' +
      '<label class="rw-label">Account ID (optional — auto-detected)</label>' +
      '<input id="rw-cf-account-id" class="rw-input" type="text" placeholder="Leave blank to auto-detect"/>' +
      (!l.configured
        ? '<label class="rw-label">Initial recipient email (optional — sets up first rule)</label>' +
          '<input id="rw-setup-to" class="rw-input" type="email" placeholder="you@gmail.com"/>' +
          '<div class="rw-row" style="margin-top:4px;">' +
          '<div><label class="rw-label">Email provider</label><select id="rw-setup-provider" class="rw-select">' +
          '<option value="resend">Resend (free)</option>' +
          '<option value="brevo">Brevo (free)</option>' +
          '<option value="cloudflare">CF Email</option>' +
          '</select></div>' +
          '<div><label class="rw-label">From email (optional)</label><input id="rw-setup-from" class="rw-input" type="email" placeholder="you@domain.com"/></div>' +
          '</div>' +
          '<label class="rw-label">Provider API key (optional — can add later)</label>' +
          '<input id="rw-setup-pkey" class="rw-input" type="password" placeholder="re_... or xkeysib-..."/>' +
          '<label class="rw-toggle" style="margin-top:4px;"><span>Enable scheduled emails right away</span><input id="rw-setup-enable" type="checkbox" checked/></label>'
        : '') +
      '<div class="rw-btn-row">' +
      '<button id="rw-auto-setup" class="rw-btn rw-btn-primary"' + (state.setupBusy ? ' disabled' : '') + '>' +
      (state.setupBusy ? 'Setting up Cloudflare…' : (l.configured ? 'Update / Re-deploy Worker' : 'Auto-Setup Everything on Cloudflare')) +
      '</button></div>' +
      stepsHtml +
      '</div>' +

      '<div class="rw-card">' +
      '<h3>Connection &amp; Display Settings</h3>' +
      '<label class="rw-label">Worker URL' + (l.configured ? '' : ' (auto-filled by setup, or enter manually)') + '</label>' +
      '<input id="rw-worker-url" class="rw-input" type="url" placeholder="https://readwiser-backend.you.workers.dev" value="' + esc(l.workerUrl || '') + '"/>' +
      '<label class="rw-label">Worker API Key (auto-generated by setup)</label>' +
      '<input id="rw-api-key" class="rw-input" type="password" placeholder="' + esc(l.hasApiKey ? ('Saved (' + l.apiKeyMasked + ') — leave blank to keep') : 'Auto-generated during setup') + '"/>' +
      '<label class="rw-toggle" style="margin-top:8px;"><span>Auto-sync highlights to Cloudflare D1</span><input id="rw-auto-sync" type="checkbox"' + (l.autoSync ? ' checked' : '') + '/></label>' +
      '<div class="rw-btn-row">' +
      '<button id="rw-save-cf" class="rw-btn">Save Connection</button>' +
      '<button id="rw-pull-cf" class="rw-btn">Pull from Cloudflare</button>' +
      '<button id="rw-sync-now" class="rw-btn">Sync Highlights Now</button>' +
      '</div></div>' +

      '<div class="rw-card">' +
      '<h3>Email Provider (Stored in Cloudflare D1)</h3>' +
      '<label class="rw-label">Provider</label>' +
      '<select id="rw-provider" class="rw-select">' +
      '<option value="resend"' + (em.provider === 'resend' ? ' selected' : '') + '>Resend API (100/day free)</option>' +
      '<option value="brevo"' + (em.provider === 'brevo' ? ' selected' : '') + '>Brevo API (300/day free, any verified sender)</option>' +
      '<option value="cloudflare"' + (em.provider === 'cloudflare' ? ' selected' : '') + '>Cloudflare Email Service (send_email binding)</option>' +
      '<option value="webhook"' + (em.provider === 'webhook' ? ' selected' : '') + '>Custom HTTP Webhook</option>' +
      '</select>' +
      '<div class="rw-row" style="margin-top:4px;">' +
      '<div><label class="rw-label">From email</label><input id="rw-from-email" class="rw-input" type="email" placeholder="digest@yourdomain.com" value="' + esc(em.fromEmail || '') + '"/></div>' +
      '<div><label class="rw-label">From name</label><input id="rw-from-name" class="rw-input" type="text" placeholder="Readwiser" value="' + esc(em.fromName || 'Readwiser') + '"/></div>' +
      '</div>' +
      '<label class="rw-label">Provider API Key (optional if set as Worker secret)</label>' +
      '<input id="rw-provider-key" class="rw-input" type="password" placeholder="' + esc(em.hasProviderApiKey ? ('Saved (' + em.providerApiKey + ') — leave blank to keep') : 're_... or xkeysib-...') + '"/>' +
      (em.provider === 'webhook'
        ? '<label class="rw-label">Webhook URL</label><input id="rw-webhook-url" class="rw-input" type="url" placeholder="https://example.com/email-hook" value="' + esc(em.webhookUrl || '') + '"/>'
        : '') +
      '<div class="rw-btn-row">' +
      '<button id="rw-save-provider" class="rw-btn rw-btn-primary">Save Provider Settings</button>' +
      '<button id="rw-test-email" class="rw-btn">Send Test Email</button>' +
      (em.hasProviderApiKey ? '<button id="rw-clear-pkey" class="rw-btn rw-btn-danger rw-btn-sm">Clear Stored Key</button>' : '') +
      '</div></div>'
    );
  }

  function renderRulesTab() {
    var rule = activeRule();
    var dayNames = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
    var types = [
      ['annotation', 'Highlights'],
      ['excerpt', 'Excerpts'],
      ['bookmark', 'Bookmarks'],
      ['notebook', 'Notebooks'],
    ];
    var colors = ['yellow', 'red', 'green', 'blue', 'violet'];

    var rulePills = state.cloud.rules.map(function (r, i) {
      return '<button class="rw-chip' + (i === state.activeRuleIdx ? ' active' : '') + '" data-rw-rule-idx="' + i + '">' +
        esc(r.name || 'Rule ' + (i + 1)) + (r.enabled ? '' : ' (off)') + '</button>';
    }).join('');

    var timeChips = (rule.scheduleTimes || []).map(function (t) {
      return '<button class="rw-chip active" data-rw-del-time="' + esc(t) + '">' + esc(t) + ' ×</button>';
    }).join('');

    var dayChips = dayNames.map(function (lbl, d) {
      var on = (rule.daysOfWeek || []).indexOf(d) !== -1;
      return '<button class="rw-chip' + (on ? ' active' : '') + '" data-rw-day="' + d + '">' + lbl + '</button>';
    }).join('');

    var typeChips = types.map(function (pair) {
      var on = (rule.allowedTypes || []).indexOf(pair[0]) !== -1;
      return '<button class="rw-chip' + (on ? ' active' : '') + '" data-rw-type="' + pair[0] + '">' + pair[1] + '</button>';
    }).join('');

    var colorChips = colors.map(function (c) {
      var on = (rule.allowedColors || []).indexOf(c) !== -1;
      return '<button class="rw-chip' + (on ? ' active' : '') + '" data-rw-color="' + c + '">' + colorDot(c) + c + '</button>';
    }).join('');

    var bookChips = state.libraryBooks.map(function (b) {
      var on = (rule.selectedBookHashes || []).indexOf(b.hash) !== -1;
      return '<button class="rw-chip' + (on ? ' active' : '') + '" data-rw-book="' + esc(b.hash) + '">' +
        esc(b.title) + ' (' + (b.highlights ? b.highlights.length : 0) + ')</button>';
    }).join('');

    return (
      '<div class="rw-card">' +
      '<label class="rw-toggle"><span><strong>Enable Cloudflare Scheduled Emails (Master Switch)</strong></span><input id="rw-master-enabled" type="checkbox"' + (state.cloud.enabled ? ' checked' : '') + '/></label>' +
      '<div class="rw-chips">' + rulePills + '<button id="rw-add-rule" class="rw-chip">+ Add Email Rule</button></div>' +
      '</div>' +

      '<div class="rw-card">' +
      '<h3><span>Rule: ' + esc(rule.name) + '</span>' +
      (state.cloud.rules.length > 1 ? '<button id="rw-del-rule" class="rw-btn rw-btn-danger rw-btn-sm">Delete</button>' : '') +
      '</h3>' +
      '<label class="rw-toggle"><span>Rule enabled</span><input id="rw-rule-enabled" type="checkbox"' + (rule.enabled ? ' checked' : '') + '/></label>' +
      '<div class="rw-row">' +
      '<div><label class="rw-label">Rule name</label><input id="rw-rule-name" class="rw-input" value="' + esc(rule.name || '') + '"/></div>' +
      '<div><label class="rw-label">Timezone (' + esc(tzOffsetLabel(rule.timezone || deviceTz()) || 'IANA') + ')</label><input id="rw-rule-tz" class="rw-input" placeholder="' + esc(deviceTz()) + '" value="' + esc(rule.timezone || deviceTz()) + '"/></div>' +
      '</div>' +
      '<label class="rw-label">Recipient email(s) — comma-separated</label>' +
      '<input id="rw-rule-to" class="rw-input" type="email" placeholder="you@gmail.com, friend@example.com" value="' + esc(rule.recipientEmail || '') + '"/>' +
      '<label class="rw-label">Subject template ({count}, {books}, {date}, {rule})</label>' +
      '<input id="rw-rule-subject" class="rw-input" value="' + esc(rule.subjectTemplate || '') + '"/>' +

      '<label class="rw-label">Send times (tap a chip to remove)</label>' +
      '<div class="rw-chips">' + (timeChips || '<span class="rw-muted">No times added yet</span>') + '</div>' +
      '<div class="rw-row" style="margin-top:8px;">' +
      '<input id="rw-new-time" class="rw-input" type="time" value="08:00"/>' +
      '<button id="rw-add-time" class="rw-btn" style="flex:0 0 auto;">+ Add Time</button>' +
      '</div>' +

      '<label class="rw-label">Active days</label>' +
      '<div class="rw-chips">' + dayChips + '</div>' +

      '<div class="rw-row" style="margin-top:4px;">' +
      '<div><label class="rw-label">Digest mode</label><select id="rw-rule-mode" class="rw-select">' +
      '<option value="RANDOM"' + (rule.digestMode === 'RANDOM' ? ' selected' : '') + '>Random selection</option>' +
      '<option value="SELECTED_ONLY"' + (rule.digestMode === 'SELECTED_ONLY' ? ' selected' : '') + '>Specific highlights only</option>' +
      '<option value="NEW_ONLY"' + (rule.digestMode === 'NEW_ONLY' ? ' selected' : '') + '>New since last email</option>' +
      '<option value="ALL_MATCHING"' + (rule.digestMode === 'ALL_MATCHING' ? ' selected' : '') + '>All matching highlights</option>' +
      '</select></div>' +
      '<div><label class="rw-label">Max per email</label><input id="rw-rule-max" class="rw-input" type="number" min="1" max="200" value="' + esc(rule.maxPerEmail || 5) + '"/></div>' +
      '</div>' +

      '<label class="rw-toggle" style="margin-top:6px;"><span>Avoid repeating highlights until cycled</span><input id="rw-rule-norepeat" type="checkbox"' + (rule.avoidRepeats ? ' checked' : '') + '/></label>' +
      '<label class="rw-toggle"><span>Only highlights with personal notes</span><input id="rw-rule-notesonly" type="checkbox"' + (rule.withNotesOnly ? ' checked' : '') + '/></label>' +
      '<label class="rw-toggle"><span>Include associated notes in email</span><input id="rw-rule-includenotes" type="checkbox"' + (rule.includeNotes !== false ? ' checked' : '') + '/></label>' +

      '<label class="rw-label">Types</label><div class="rw-chips">' + typeChips + '</div>' +
      '<label class="rw-label">Colors (none selected = all)</label><div class="rw-chips">' + colorChips + '</div>' +
      '<label class="rw-label">Specific books (none selected = all books)</label>' +
      '<div class="rw-chips">' + (bookChips || '<span class="rw-muted">Open Highlights tab to load books</span>') + '</div>' +
      '<label class="rw-label">Specific highlights selected for this rule: ' + (rule.selectedHighlightIds ? rule.selectedHighlightIds.length : 0) + '</label>' +
      '<div class="rw-btn-row">' +
      '<button id="rw-goto-highlights" class="rw-btn rw-btn-sm">Pick Specific Highlights</button>' +
      '<button id="rw-reset-cycle" class="rw-btn rw-btn-sm">Reset Sent Cycle</button>' +
      '</div>' +

      '<div class="rw-btn-row">' +
      '<button id="rw-save-rules" class="rw-btn rw-btn-primary">Save Rules to Cloudflare D1</button>' +
      '<button id="rw-send-rule" class="rw-btn">Send This Rule Now</button>' +
      '</div></div>'
    );
  }

  function renderHighlightsTab() {
    var rule = activeRule();
    var selectedSet = {};
    (rule.selectedHighlightIds || []).forEach(function (id) { selectedSet[id] = true; });
    var q = (state.searchQuery || '').toLowerCase().trim();

    var booksHtml = state.libraryBooks
      .filter(function (b) { return b.highlights && b.highlights.length > 0; })
      .map(function (b) {
        var matchingHls = b.highlights.filter(function (h) {
          if (!q) return true;
          return (
            (b.title || '').toLowerCase().indexOf(q) !== -1 ||
            (h.text || '').toLowerCase().indexOf(q) !== -1 ||
            (h.note || '').toLowerCase().indexOf(q) !== -1
          );
        });
        if (matchingHls.length === 0) return '';
        var checkedCount = b.highlights.filter(function (h) { return selectedSet[b.hash + '::' + h.id]; }).length;
        var expanded = Boolean(state.expandedBooks[b.hash]) || q.length > 0;

        var rows = expanded ? matchingHls.map(function (h) {
          var cid = b.hash + '::' + h.id;
          var text = (h.text || h.note || (h.type === 'bookmark' ? 'Bookmark' : '')).slice(0, 220);
          return '<label class="rw-hl-row">' +
            '<input type="checkbox" data-rw-hl="' + esc(cid) + '"' + (selectedSet[cid] ? ' checked' : '') + '/>' +
            '<div style="flex:1;min-width:0;">' +
            '<div>' + colorDot(h.color) + '<span>' + esc(text) + '</span></div>' +
            (h.note ? '<div class="rw-muted" style="margin-top:3px;">Note: ' + esc(h.note.slice(0, 140)) + '</div>' : '') +
            '<div class="rw-muted" style="margin-top:2px;">' + esc((h.page >= 0 ? 'p.' + h.page + ' · ' : '') + (h.type || 'annotation')) + '</div>' +
            '</div></label>';
        }).join('') : '';

        return '<div class="rw-book-item">' +
          '<div class="rw-book-head" data-rw-toggle-book="' + esc(b.hash) + '">' +
          '<div><b>' + esc(b.title) + '</b><span>' + esc(b.author || '') + (b.author ? ' · ' : '') + '<span data-rw-book-sel="' + esc(b.hash) + '">' + checkedCount + '</span>/' + b.highlights.length + ' selected</span></div>' +
          '<span style="font-size:15px;">' + (expanded ? '▾' : '▸') + '</span></div>' +
          rows + '</div>';
      }).join('');

    return (
      '<div class="rw-card">' +
      '<h3>Assigning to rule: ' + esc(rule.name) + ' (<span data-rw-sel-count>' + Object.keys(selectedSet).length + '</span> selected)</h3>' +
      '<input id="rw-search" class="rw-input" placeholder="Search books, highlights, or notes…" value="' + esc(state.searchQuery) + '"/>' +
      '<div class="rw-btn-row">' +
      '<button id="rw-save-hl" class="rw-btn rw-btn-primary">Save Selection to Cloudflare</button>' +
      '<button id="rw-email-hl" class="rw-btn">Email Selected Now</button>' +
      '<button id="rw-clear-hl" class="rw-btn rw-btn-danger rw-btn-sm">Clear Selection</button>' +
      '</div></div>' +
      (booksHtml || '<div class="rw-card rw-muted">No highlights found in Readest yet.</div>')
    );
  }

  function ensureLocalGdState() {
    if (!state.gdSync || typeof state.gdSync !== 'object') {
      state.gdSync = {
        enabled: false,
        autoSync: true,
        syncBooks: true,
        folderName: 'Readwiser Sync',
        clientId: '',
        hasClientSecret: false,
        clientSecretMasked: '',
        hasRefreshToken: false,
        refreshTokenMasked: '',
        configured: false,
        lastSyncTime: 0,
        lastSyncStatus: 'Not synced yet',
        lastSyncOk: false,
      };
    }
    return state.gdSync;
  }

  function ensureGdriveState() {
    if (!state.cloud) state.cloud = {};
    if (!state.cloud.gdrive || typeof state.cloud.gdrive !== 'object') {
      state.cloud.gdrive = {
        enabled: false,
        autoBackupOnSync: true,
        clientId: '',
        clientSecret: '',
        refreshToken: '',
        hasClientSecret: false,
        hasRefreshToken: false,
        folderName: 'Readwiser Backups',
        format: 'both',
        lastBackupAt: 0,
        lastBackupError: '',
        lastBackupFiles: [],
      };
    }
    return state.cloud.gdrive;
  }

  function renderDriveTab() {
    var lgs = ensureLocalGdState();
    var gd = ensureGdriveState();
    var cfReady = Boolean(gd.clientId && gd.hasClientSecret && gd.hasRefreshToken);
    var cfStatusText = cfReady
      ? (gd.lastBackupAt ? ('Last export: ' + fmtTime(gd.lastBackupAt) + ((gd.lastBackupFiles && gd.lastBackupFiles.length) ? (' (' + gd.lastBackupFiles.join(', ') + ')') : '')) : 'Credentials saved — ready to export')
      : 'Optional: export JSON/Markdown highlight snapshots via your Cloudflare Worker.';

    return (
      '<div class="rw-card">' +
      '<h3>Two-Way Library Sync <span class="rw-muted" style="font-size:12px;font-weight:600;">' + (lgs.configured ? (lgs.enabled ? 'Enabled' : 'Ready') : 'Setup needed') + '</span></h3>' +
      '<div class="rw-muted" style="margin-bottom:8px;">Readwiser’s own independent <strong>two-way Google Drive sync</strong> for Android using <strong>your own</strong> Google OAuth credentials (<code>drive.file</code> scope). Syncs <code>library.json</code>, reading progress, union-merged highlights/notes/bookmarks (<code>config.json</code>), covers, and optionally full book files (resumable upload for files &gt; 5 MB). <em>Android ↔ Google Drive only — Readest on iPad continues using Readest Cloud.</em></div>' +
      '<label class="rw-toggle"><span>Enable two-way Google Drive sync</span><input id="rw-lgs-enabled" type="checkbox"' + (lgs.enabled ? ' checked' : '') + '/></label>' +
      '<label class="rw-toggle"><span>Auto-sync when Readest opens / pauses</span><input id="rw-lgs-auto" type="checkbox"' + (lgs.autoSync !== false ? ' checked' : '') + '/></label>' +
      '<label class="rw-toggle"><span>Sync full book files (.epub / .pdf / etc.)</span><input id="rw-lgs-books" type="checkbox"' + (lgs.syncBooks !== false ? ' checked' : '') + '/></label>' +
      '<label class="rw-label">Google Drive root folder name</label>' +
      '<input id="rw-lgs-folder" class="rw-input" placeholder="Readwiser Sync" value="' + esc(lgs.folderName || 'Readwiser Sync') + '"/>' +
      '<label class="rw-label">Your Google OAuth Client ID</label>' +
      '<input id="rw-lgs-client-id" class="rw-input" placeholder="123456-abc.apps.googleusercontent.com" value="' + esc(lgs.clientId || '') + '"/>' +
      '<label class="rw-label">Your Google OAuth Client Secret</label>' +
      '<input id="rw-lgs-client-secret" class="rw-input" type="password" placeholder="' + esc(lgs.hasClientSecret ? ('Saved (' + lgs.clientSecretMasked + ') — leave blank to keep') : 'GOCSPX-...') + '"/>' +
      '<label class="rw-label">Refresh Token</label>' +
      '<input id="rw-lgs-refresh-token" class="rw-input" type="password" placeholder="' + esc(lgs.hasRefreshToken ? ('Saved (' + lgs.refreshTokenMasked + ') — leave blank to keep') : '1//0g...') + '"/>' +
      '<div class="rw-muted" style="margin-top:8px;">Last sync: ' + esc(fmtTime(lgs.lastSyncTime)) + ' — <span style="color:' + (lgs.lastSyncTime ? (lgs.lastSyncOk ? 'var(--rw-ok)' : 'var(--rw-err)') : 'var(--rw-muted)') + ';">' + esc(lgs.lastSyncStatus || 'Not synced yet') + '</span></div>' +
      '<div class="rw-btn-row">' +
      '<button id="rw-lgs-save" class="rw-btn rw-btn-primary">Save Sync Settings</button>' +
      '<button id="rw-lgs-sync-now" class="rw-btn">Sync Library Now</button>' +
      '<button id="rw-lgs-reload" class="rw-btn">Reload Readest</button>' +
      '<button id="rw-lgs-clear" class="rw-btn">Clear Secrets</button>' +
      '</div>' +
      '<details style="margin-top:10px;"><summary class="rw-label" style="cursor:pointer;margin:0;">Optional: exchange a one-time OAuth code for a Refresh Token</summary>' +
      '<label class="rw-label">Authorization Code</label>' +
      '<input id="rw-lgs-auth-code" class="rw-input" placeholder="4/0A..."/>' +
      '<label class="rw-label">Redirect URI</label>' +
      '<input id="rw-lgs-redirect-uri" class="rw-input" value="https://developers.google.com/oauthplayground"/>' +
      '<div class="rw-btn-row"><button id="rw-lgs-exchange" class="rw-btn">Exchange Code &amp; Save Token</button></div>' +
      '</details></div>' +

      '<div class="rw-card">' +
      '<h3>Quick Setup (Free, Works Without Cloudflare)</h3>' +
      '<ol class="rw-muted" style="margin:4px 0 0 18px;padding:0;line-height:1.55;font-size:12px;">' +
      '<li>Create a project in <strong>console.cloud.google.com</strong> and enable the <strong>Google Drive API</strong>.</li>' +
      '<li>Create an <strong>OAuth Client ID (Web application)</strong> with redirect URI <code>https://developers.google.com/oauthplayground</code>.</li>' +
      '<li>Open <strong>developers.google.com/oauthplayground</strong> → gear icon → check <em>Use your own OAuth credentials</em>, paste Client ID &amp; Secret.</li>' +
      '<li>Authorize scope <code>https://www.googleapis.com/auth/drive.file</code>, get a <strong>Refresh token</strong>, paste all 3 values above, and tap <strong>Save Sync Settings</strong> → <strong>Sync Library Now</strong>.</li>' +
      '</ol></div>' +

      '<details class="rw-card"><summary style="cursor:pointer;font-size:14px;font-weight:700;color:var(--rw-fg,#111);">Cloudflare Highlight Export (JSON / Markdown)</summary>' +
      '<div style="margin-top:10px;">' +
      '<div class="rw-muted" style="margin-bottom:8px;">' + esc(cfStatusText) + '</div>' +
      '<label class="rw-toggle"><span>Enable Cloudflare-side Drive export</span><input id="rw-gd-enabled" type="checkbox"' + (gd.enabled ? ' checked' : '') + '/></label>' +
      '<label class="rw-toggle"><span>Auto-export after every Cloudflare sync</span><input id="rw-gd-auto" type="checkbox"' + (gd.autoBackupOnSync !== false ? ' checked' : '') + '/></label>' +
      '<div class="rw-row" style="margin-top:6px;">' +
      '<div><label class="rw-label">Export folder name</label><input id="rw-gd-folder" class="rw-input" placeholder="Readwiser Backups" value="' + esc(gd.folderName || 'Readwiser Backups') + '"/></div>' +
      '<div><label class="rw-label">Format</label>' +
      '<select id="rw-gd-format" class="rw-input">' +
      '<option value="both"' + (gd.format === 'both' || !gd.format ? ' selected' : '') + '>JSON + Markdown</option>' +
      '<option value="markdown"' + (gd.format === 'markdown' ? ' selected' : '') + '>Markdown only (.md)</option>' +
      '<option value="json"' + (gd.format === 'json' ? ' selected' : '') + '>JSON only (.json)</option>' +
      '</select></div>' +
      '</div>' +
      '<label class="rw-label">OAuth Client ID</label>' +
      '<input id="rw-gd-client-id" class="rw-input" placeholder="123456-abc.apps.googleusercontent.com" value="' + esc(gd.clientId || '') + '"/>' +
      '<label class="rw-label">OAuth Client Secret</label>' +
      '<input id="rw-gd-client-secret" class="rw-input" type="password" placeholder="' + esc(gd.hasClientSecret ? ('Saved (' + gd.clientSecret + ') — leave blank to keep') : 'GOCSPX-...') + '"/>' +
      '<label class="rw-label">Refresh Token</label>' +
      '<input id="rw-gd-refresh-token" class="rw-input" type="password" placeholder="' + esc(gd.hasRefreshToken ? ('Saved (' + gd.refreshToken + ') — leave blank to keep') : '1//0g...') + '"/>' +
      (gd.lastBackupError ? '<div style="color:var(--rw-err);font-size:12px;margin-top:4px;">Last error: ' + esc(gd.lastBackupError) + '</div>' : '') +
      '<div class="rw-btn-row">' +
      '<button id="rw-gd-save" class="rw-btn">Save Export Settings</button>' +
      '<button id="rw-gd-backup-now" class="rw-btn">Export Now</button>' +
      '<button id="rw-gd-clear-secrets" class="rw-btn">Clear Secrets</button>' +
      '</div></div></details>'
    );
  }

  function renderStatusTab() {
    var st = state.cloudStatus;
    var logsHtml = (st && st.logs && st.logs.length > 0)
      ? st.logs.map(function (lg) {
          var ok = lg.status === 'ok';
          var color = ok ? 'var(--rw-ok)' : (lg.status === 'error' ? 'var(--rw-err)' : 'var(--rw-muted)');
          return '<div class="rw-log-row">' +
            '<div style="display:flex;justify-content:space-between;gap:8px;">' +
            '<strong style="color:' + color + ';">' + esc((lg.status || '').toUpperCase()) + ' · ' + esc(lg.rule_name || '') + '</strong>' +
            '<span class="rw-muted">' + esc(fmtTime(lg.created_at)) + '</span></div>' +
            '<div class="rw-muted">' + esc(lg.recipient || '') + ' · ' + esc(lg.highlight_count || 0) + ' highlight(s)</div>' +
            (lg.error ? '<div style="color:var(--rw-err);margin-top:2px;">' + esc(lg.error) + '</div>' : '') +
            '</div>';
        }).join('')
      : '<div class="rw-muted" style="margin-top:6px;">No deliveries recorded yet.</div>';

    var rulesHtml = (st && st.rules && st.rules.length > 0)
      ? st.rules.map(function (r) {
          return '<div class="rw-log-row"><strong>' + esc(r.name) + '</strong> (' + esc(r.recipientEmail || 'no email') + ')' +
            '<div class="rw-muted">Next: ' + esc(r.nextRun || 'Paused') + ' · Last sent: ' + esc(fmtTime(r.lastSentAt)) + '</div></div>';
        }).join('')
      : '<div class="rw-muted">Connect Cloudflare to see scheduled rules.</div>';

    var gdSt = (st && st.gdrive) ? st.gdrive : null;
    var driveHtml = gdSt
      ? '<div>Status: <strong>' + (gdSt.enabled ? (gdSt.configured ? 'ENABLED' : 'NEEDS CREDENTIALS') : 'OFF') + '</strong> · Folder: <code>' + esc(gdSt.folderName || 'Readwiser Backups') + '</code></div>' +
        '<div class="rw-muted" style="margin-top:3px;">Last backup: ' + esc(fmtTime(gdSt.lastBackupAt)) + (gdSt.autoBackupOnSync ? ' · Auto on sync' : ' · Manual') + '</div>' +
        (gdSt.lastBackupError ? '<div style="color:var(--rw-err);font-size:12px;margin-top:3px;">' + esc(gdSt.lastBackupError) + '</div>' : '')
      : '<div class="rw-muted">Refresh cloud status after updating the Worker to v2.2.0.</div>';

    return (
      '<div class="rw-card">' +
      '<h3>Local Readest Library</h3>' +
      '<div>' + esc(state.librarySummary.bookCount || 0) + ' book(s) · ' + esc(state.librarySummary.highlightCount || 0) + ' highlight(s)</div>' +
      '<div class="rw-muted" style="margin-top:4px;">Last sync: ' + esc(fmtTime(state.local.lastSyncTime)) + ' — ' + esc(state.local.lastSyncStatus || 'Not synced') + '</div>' +
      '<div class="rw-btn-row">' +
      '<button id="rw-status-sync" class="rw-btn rw-btn-primary">Sync to Cloudflare Now</button>' +
      '<button id="rw-status-refresh" class="rw-btn">Refresh Cloud Status</button>' +
      '</div></div>' +

      '<div class="rw-card">' +
      '<h3>Cloudflare D1 Database</h3>' +
      (st
        ? '<div>' + esc(st.totalBooks) + ' book(s) · ' + esc(st.totalHighlights) + ' highlight(s) · Provider: <strong>' + esc(st.provider) + '</strong></div>' +
          '<div class="rw-muted" style="margin-top:3px;">Cron master switch: ' + (st.enabled ? 'ENABLED' : 'PAUSED') + ' · Provider key ready: ' + (st.hasProviderApiKey ? 'Yes' : 'No') + '</div>'
        : '<div class="rw-muted">Not loaded yet.</div>') +
      '<div style="margin-top:8px;">' + rulesHtml + '</div></div>' +

      '<div class="rw-card"><h3>Google Drive (Two-Way Sync &amp; Export)</h3>' +
      (function () {
        var lgs = ensureLocalGdState();
        return '<div style="margin-bottom:6px;">Android two-way sync: <strong>' + (lgs.enabled ? (lgs.configured ? 'ENABLED' : 'NEEDS CREDENTIALS') : 'OFF') + '</strong> · Folder: <code>' + esc(lgs.folderName || 'Readwiser Sync') + '</code>' +
          '<div class="rw-muted" style="margin-top:2px;">Last sync: ' + esc(fmtTime(lgs.lastSyncTime)) + ' — ' + esc(lgs.lastSyncStatus || 'Not synced yet') + '</div></div>';
      })() +
      driveHtml + '</div>' +

      '<div class="rw-card"><h3>Recent Email Deliveries</h3>' + logsHtml + '</div>'
    );
  }

  function snapshotRuleInputs() {
    var r = activeRule();
    var me = document.getElementById('rw-master-enabled');
    if (me) state.cloud.enabled = me.checked;
    var el;
    if ((el = document.getElementById('rw-rule-enabled'))) r.enabled = el.checked;
    if ((el = document.getElementById('rw-rule-name'))) r.name = el.value.trim() || 'Digest';
    if ((el = document.getElementById('rw-rule-tz'))) {
      r.timezone = el.value.trim() || state.local.deviceTimezone || 'UTC';
      state.cloud.timezone = r.timezone;
    }
    if ((el = document.getElementById('rw-rule-to'))) r.recipientEmail = el.value.trim();
    if ((el = document.getElementById('rw-rule-subject'))) r.subjectTemplate = el.value.trim();
    if ((el = document.getElementById('rw-rule-mode'))) r.digestMode = el.value;
    if ((el = document.getElementById('rw-rule-max'))) r.maxPerEmail = Math.max(1, parseInt(el.value, 10) || 5);
    if ((el = document.getElementById('rw-rule-norepeat'))) r.avoidRepeats = el.checked;
    if ((el = document.getElementById('rw-rule-notesonly'))) r.withNotesOnly = el.checked;
    if ((el = document.getElementById('rw-rule-includenotes'))) r.includeNotes = el.checked;
  }

  function snapshotCloudflareInputs() {
    var el;
    if ((el = document.getElementById('rw-provider'))) state.cloud.email.provider = el.value;
    if ((el = document.getElementById('rw-from-email'))) state.cloud.email.fromEmail = el.value.trim();
    if ((el = document.getElementById('rw-from-name'))) state.cloud.email.fromName = el.value.trim() || 'Readwiser';
    if ((el = document.getElementById('rw-webhook-url'))) state.cloud.email.webhookUrl = el.value.trim();
  }

  function snapshotDriveInputs() {
    var lgs = ensureLocalGdState();
    var el;
    if ((el = document.getElementById('rw-lgs-enabled'))) lgs.enabled = el.checked;
    if ((el = document.getElementById('rw-lgs-auto'))) lgs.autoSync = el.checked;
    if ((el = document.getElementById('rw-lgs-books'))) lgs.syncBooks = el.checked;
    if ((el = document.getElementById('rw-lgs-folder'))) lgs.folderName = el.value.trim() || 'Readwiser Sync';
    if ((el = document.getElementById('rw-lgs-client-id'))) lgs.clientId = el.value.trim();

    var gd = ensureGdriveState();
    if ((el = document.getElementById('rw-gd-enabled'))) gd.enabled = el.checked;
    if ((el = document.getElementById('rw-gd-auto'))) gd.autoBackupOnSync = el.checked;
    if ((el = document.getElementById('rw-gd-folder'))) gd.folderName = el.value.trim() || 'Readwiser Backups';
    if ((el = document.getElementById('rw-gd-format'))) gd.format = el.value || 'both';
    if ((el = document.getElementById('rw-gd-client-id'))) gd.clientId = el.value.trim();
  }

  async function saveLocalGdConfig(clearSecrets) {
    snapshotDriveInputs();
    var lgs = ensureLocalGdState();
    var secEl = document.getElementById('rw-lgs-client-secret');
    var rtEl = document.getElementById('rw-lgs-refresh-token');
    var args = {
      enabled: Boolean(lgs.enabled),
      autoSync: lgs.autoSync !== false,
      syncBooks: lgs.syncBooks !== false,
      folderName: lgs.folderName || 'Readwiser Sync',
      clientId: lgs.clientId || '',
    };
    if (clearSecrets) {
      args.clientSecret = '__CLEAR__';
      args.refreshToken = '__CLEAR__';
    } else {
      if (secEl && secEl.value.trim()) args.clientSecret = secEl.value.trim();
      if (rtEl && rtEl.value.trim()) args.refreshToken = rtEl.value.trim();
    }
    var res = await callNative('gd_save_config', args);
    if (res && res.ok && res.gdSync) {
      state.gdSync = res.gdSync;
      setBanner('ok', clearSecrets ? 'Cleared local Google Drive secrets.' : 'Saved two-way Google Drive sync settings on Android.');
      renderModal();
      return true;
    }
    setBanner('err', (res && res.error) || 'Failed saving Google Drive sync settings.');
    return false;
  }

  async function saveCloudSettings(clearProviderKey) {
    snapshotCloudflareInputs();
    snapshotRuleInputs();
    snapshotDriveInputs();
    var payload = JSON.parse(JSON.stringify(state.cloud));
    var pkInput = document.getElementById('rw-provider-key');
    if (clearProviderKey) {
      payload.email.providerApiKey = '__CLEAR__';
    } else if (pkInput && pkInput.value.trim()) {
      payload.email.providerApiKey = pkInput.value.trim();
    } else {
      payload.email.providerApiKey = state.cloud.email.hasProviderApiKey ? state.cloud.email.providerApiKey : '';
    }
    var res = await callNative('cf_save_settings', { settings: payload });
    if (res && res.ok && res.settings) {
      state.cloud = res.settings;
      setBanner('ok', 'Saved settings directly to Cloudflare D1.');
      injectSettingsIntegrationRow();
      loadCloudStatus();
    } else {
      setBanner('err', (res && res.error) || 'Failed saving to Cloudflare.');
    }
  }

  async function saveDriveSettings(clearSecrets) {
    snapshotDriveInputs();
    var gd = ensureGdriveState();
    var payload = JSON.parse(JSON.stringify(state.cloud));
    payload.gdrive = JSON.parse(JSON.stringify(gd));
    var secEl = document.getElementById('rw-gd-client-secret');
    var rtEl = document.getElementById('rw-gd-refresh-token');
    if (clearSecrets) {
      payload.gdrive.clientSecret = '__CLEAR__';
      payload.gdrive.refreshToken = '__CLEAR__';
    } else {
      payload.gdrive.clientSecret = (secEl && secEl.value.trim())
        ? secEl.value.trim()
        : (gd.hasClientSecret ? gd.clientSecret : '');
      payload.gdrive.refreshToken = (rtEl && rtEl.value.trim())
        ? rtEl.value.trim()
        : (gd.hasRefreshToken ? gd.refreshToken : '');
    }
    var res = await callNative('cf_save_settings', { settings: payload });
    if (res && res.ok && res.settings) {
      state.cloud = res.settings;
      setBanner('ok', clearSecrets ? 'Cleared Google Drive secrets.' : 'Saved Google Drive backup settings to Cloudflare D1.');
      renderModal();
      return true;
    }
    setBanner('err', (res && res.error) || 'Failed saving Drive settings.');
    return false;
  }

  function renderModal() {
    if (!state.open) return;
    injectStyles();
    var ov = document.getElementById('rw-overlay');
    if (!ov) {
      ov = document.createElement('div');
      ov.id = 'rw-overlay';
      ov.addEventListener('click', function (e) {
        if (e.target === ov) closeModal(false);
      });
      document.body.appendChild(ov);
    }
    applyThemeVars(ov);

    var bodyHtml = '';
    if (state.tab === 'cloudflare') bodyHtml = renderCloudflareTab();
    else if (state.tab === 'rules') bodyHtml = renderRulesTab();
    else if (state.tab === 'highlights') bodyHtml = renderHighlightsTab();
    else if (state.tab === 'gdrive') bodyHtml = renderDriveTab();
    else bodyHtml = renderStatusTab();

    var bannerHtml = state.banner
      ? '<div class="rw-banner ' + esc(state.banner.kind || '') + '">' + esc(state.banner.text) + '</div>'
      : '';

    var subtitle = state.local.configured
      ? ('Cloudflare D1 · ' + (state.librarySummary.highlightCount || 0) + ' local highlights')
      : 'Not connected to Cloudflare yet';

    ov.innerHTML =
      '<div id="rw-sheet">' +
      '<div id="rw-header"><div><h2>Readwiser</h2><small>' + esc(subtitle) + '</small></div>' +
      '<button id="rw-close-btn" class="rw-close">Close</button></div>' +
      '<div id="rw-tabs">' +
      '<button class="rw-tab' + (state.tab === 'cloudflare' ? ' active' : '') + '" data-rw-tab="cloudflare">Cloudflare</button>' +
      '<button class="rw-tab' + (state.tab === 'rules' ? ' active' : '') + '" data-rw-tab="rules">Rules &amp; Emails</button>' +
      '<button class="rw-tab' + (state.tab === 'highlights' ? ' active' : '') + '" data-rw-tab="highlights">Highlights</button>' +
      '<button class="rw-tab' + (state.tab === 'gdrive' ? ' active' : '') + '" data-rw-tab="gdrive">Google Drive</button>' +
      '<button class="rw-tab' + (state.tab === 'status' ? ' active' : '') + '" data-rw-tab="status">Status</button>' +
      '</div>' +
      '<div id="rw-body">' + bannerHtml + bodyHtml + '</div>' +
      '</div>';

    bindModalEvents(ov);
  }

  function bindModalEvents(ov) {
    ov.querySelector('#rw-close-btn').onclick = function () { closeModal(false); };
    ov.querySelectorAll('[data-rw-tab]').forEach(function (btn) {
      btn.onclick = function () {
        if (state.tab === 'cloudflare') snapshotCloudflareInputs();
        if (state.tab === 'rules') snapshotRuleInputs();
        if (state.tab === 'gdrive') snapshotDriveInputs();
        state.tab = btn.getAttribute('data-rw-tab');
        renderModal();
        if (state.tab === 'highlights' && state.libraryBooks.length === 0) loadLibraryForModal();
        if (state.tab === 'status') loadCloudStatus();
      };
    });

    var bind = function (id, fn) {
      var el = ov.querySelector('#' + id);
      if (el) el.onclick = fn;
    };

    // Cloudflare tab
    var provSel = ov.querySelector('#rw-provider');
    if (provSel) {
      provSel.onchange = function () {
        snapshotCloudflareInputs();
        renderModal();
      };
    }

    bind('rw-auto-setup', async function () {
      var tokenEl = ov.querySelector('#rw-cf-token');
      var accEl = ov.querySelector('#rw-cf-account-id');
      var cfToken = tokenEl ? tokenEl.value.trim() : '';
      if (!cfToken) return setBanner('err', 'Paste your Cloudflare API Token first.');

      var toEl = ov.querySelector('#rw-setup-to');
      var provEl = ov.querySelector('#rw-setup-provider');
      var fromEl = ov.querySelector('#rw-setup-from');
      var pkeyEl = ov.querySelector('#rw-setup-pkey');
      var enEl = ov.querySelector('#rw-setup-enable');

      var payload = {
        cfApiToken: cfToken,
        accountId: accEl ? accEl.value.trim() : '',
        recipientEmail: toEl ? toEl.value.trim() : '',
        timezone: state.local.deviceTimezone || Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC',
        provider: provEl ? provEl.value : (state.cloud.email ? state.cloud.email.provider : ''),
        fromEmail: fromEl ? fromEl.value.trim() : '',
        fromName: (state.cloud.email && state.cloud.email.fromName) || 'Readwiser',
        providerApiKey: pkeyEl ? pkeyEl.value.trim() : '',
        enableScheduleNow: enEl ? enEl.checked : false,
      };

      state.setupBusy = true;
      state.setupSteps = ['Provisioning D1 database, Worker script, routes & Cron Trigger…'];
      setBanner('', 'Setting up Cloudflare (takes ~5–15 seconds)…');

      var res = await callNative('cf_auto_setup', payload);
      state.setupBusy = false;
      state.setupSteps = (res && Array.isArray(res.steps)) ? res.steps : [];
      if (res && res.ok) {
        if (res.local) state.local = res.local;
        if (res.settings) state.cloud = res.settings;
        setBanner('ok', res.message || 'Cloudflare auto-setup complete!');
        injectSettingsIntegrationRow();
        loadCloudStatus();
      } else {
        setBanner('err', (res && res.error) || 'Cloudflare auto-setup failed.');
      }
    });

    bind('rw-save-cf', async function () {
      var url = ov.querySelector('#rw-worker-url').value.trim();
      var key = ov.querySelector('#rw-api-key').value.trim();
      var autoSync = ov.querySelector('#rw-auto-sync').checked;
      var res = await callNative('save_local_config', {
        workerUrl: url,
        apiKey: key,
        autoSync: autoSync,
        showFloatingButton: false,
        showMenuEntry: false,
      });
      if (!res.ok) return setBanner('err', res.error || 'Failed to save local config.');
      state.local = res.local;
      removeLegacyInjectedButtons();
      injectSettingsIntegrationRow();
      var cf = await callNative('cf_get_settings', {});
      if (cf.ok && cf.settings) {
        state.cloud = cf.settings;
        setBanner('ok', 'Connected to Cloudflare D1 successfully!');
        loadCloudStatus();
      } else {
        setBanner('err', 'Saved URL/key locally, but Cloudflare returned: ' + ((cf && cf.error) || 'error'));
      }
    });

    bind('rw-pull-cf', async function () {
      var cf = await callNative('cf_get_settings', {});
      if (cf.ok && cf.settings) {
        state.cloud = cf.settings;
        setBanner('ok', 'Loaded latest settings from Cloudflare D1.');
      } else {
        setBanner('err', (cf && cf.error) || 'Could not reach Cloudflare.');
      }
    });

    bind('rw-sync-now', async function () {
      setBanner('', 'Syncing Readest highlights to Cloudflare D1…');
      var res = await callNative('sync_now', { force: true });
      if (res.local) state.local = res.local;
      if (res.ok) setBanner('ok', res.message || 'Synced to Cloudflare D1.');
      else setBanner('err', res.error || 'Sync failed.');
      injectSettingsIntegrationRow();
    });

    bind('rw-save-provider', function () { saveCloudSettings(false); });
    bind('rw-clear-pkey', function () { saveCloudSettings(true); });
    bind('rw-test-email', async function () {
      setBanner('', 'Sending test email via Cloudflare…');
      var r = activeRule();
      var res = await callNative('cf_test_email', { recipientEmail: r.recipientEmail || '' });
      if (res.ok) setBanner('ok', res.message || 'Test email sent!');
      else setBanner('err', res.error || 'Test email failed.');
    });

    // Rules tab
    ov.querySelectorAll('[data-rw-rule-idx]').forEach(function (el) {
      el.onclick = function () {
        snapshotRuleInputs();
        state.activeRuleIdx = parseInt(el.getAttribute('data-rw-rule-idx'), 10) || 0;
        renderModal();
      };
    });
    bind('rw-add-rule', function () {
      snapshotRuleInputs();
      var nr = newRule(state.cloud.timezone || state.local.deviceTimezone || 'UTC', null, 'Rule ' + (state.cloud.rules.length + 1));
      state.cloud.rules.push(nr);
      state.activeRuleIdx = state.cloud.rules.length - 1;
      renderModal();
    });
    bind('rw-del-rule', function () {
      if (state.cloud.rules.length <= 1) return;
      state.cloud.rules.splice(state.activeRuleIdx, 1);
      state.activeRuleIdx = 0;
      renderModal();
    });
    bind('rw-add-time', function () {
      snapshotRuleInputs();
      var t = (ov.querySelector('#rw-new-time').value || '').trim();
      var r = activeRule();
      if (/^([01]\d|2[0-3]):[0-5]\d$/.test(t) && r.scheduleTimes.indexOf(t) === -1) {
        r.scheduleTimes.push(t);
        r.scheduleTimes.sort();
        renderModal();
      }
    });
    ov.querySelectorAll('[data-rw-del-time]').forEach(function (el) {
      el.onclick = function () {
        snapshotRuleInputs();
        var t = el.getAttribute('data-rw-del-time');
        var r = activeRule();
        r.scheduleTimes = r.scheduleTimes.filter(function (x) { return x !== t; });
        renderModal();
      };
    });
    ov.querySelectorAll('[data-rw-day]').forEach(function (el) {
      el.onclick = function () {
        snapshotRuleInputs();
        var d = parseInt(el.getAttribute('data-rw-day'), 10);
        var r = activeRule();
        var idx = r.daysOfWeek.indexOf(d);
        if (idx === -1) r.daysOfWeek.push(d);
        else r.daysOfWeek.splice(idx, 1);
        r.daysOfWeek.sort();
        renderModal();
      };
    });
    ov.querySelectorAll('[data-rw-type]').forEach(function (el) {
      el.onclick = function () {
        snapshotRuleInputs();
        var t = el.getAttribute('data-rw-type');
        var r = activeRule();
        var idx = r.allowedTypes.indexOf(t);
        if (idx === -1) r.allowedTypes.push(t);
        else r.allowedTypes.splice(idx, 1);
        renderModal();
      };
    });
    ov.querySelectorAll('[data-rw-color]').forEach(function (el) {
      el.onclick = function () {
        snapshotRuleInputs();
        var c = el.getAttribute('data-rw-color');
        var r = activeRule();
        var idx = r.allowedColors.indexOf(c);
        if (idx === -1) r.allowedColors.push(c);
        else r.allowedColors.splice(idx, 1);
        renderModal();
      };
    });
    ov.querySelectorAll('[data-rw-book]').forEach(function (el) {
      el.onclick = function () {
        snapshotRuleInputs();
        var h = el.getAttribute('data-rw-book');
        var r = activeRule();
        var idx = r.selectedBookHashes.indexOf(h);
        if (idx === -1) r.selectedBookHashes.push(h);
        else r.selectedBookHashes.splice(idx, 1);
        renderModal();
      };
    });
    bind('rw-goto-highlights', function () {
      snapshotRuleInputs();
      state.tab = 'highlights';
      renderModal();
      if (state.libraryBooks.length === 0) loadLibraryForModal();
    });
    bind('rw-reset-cycle', async function () {
      var res = await callNative('cf_reset_cycle', { ruleId: activeRule().id });
      if (res.ok) setBanner('ok', res.message || 'Cycle reset.');
      else setBanner('err', res.error || 'Failed resetting cycle.');
    });
    bind('rw-save-rules', function () { saveCloudSettings(false); });
    bind('rw-send-rule', async function () {
      await saveCloudSettings(false);
      setBanner('', 'Triggering email from Cloudflare D1…');
      var res = await callNative('cf_send_now', { ruleId: activeRule().id });
      if (res.ok) setBanner('ok', res.message || 'Digest sent!');
      else setBanner('err', res.error || res.message || 'Send failed.');
    });

    // Highlights tab
    var searchEl = ov.querySelector('#rw-search');
    if (searchEl) {
      searchEl.oninput = function () {
        state.searchQuery = searchEl.value;
        renderModal();
        var ref = document.getElementById('rw-search');
        if (ref) { ref.focus(); ref.setSelectionRange(ref.value.length, ref.value.length); }
      };
    }
    ov.querySelectorAll('[data-rw-toggle-book]').forEach(function (el) {
      el.onclick = function () {
        var hash = el.getAttribute('data-rw-toggle-book');
        state.expandedBooks[hash] = !state.expandedBooks[hash];
        renderModal();
      };
    });
    ov.querySelectorAll('[data-rw-hl]').forEach(function (chk) {
      chk.onchange = function () {
        var cid = chk.getAttribute('data-rw-hl');
        var r = activeRule();
        if (!Array.isArray(r.selectedHighlightIds)) r.selectedHighlightIds = [];
        var idx = r.selectedHighlightIds.indexOf(cid);
        if (chk.checked && idx === -1) r.selectedHighlightIds.push(cid);
        else if (!chk.checked && idx !== -1) r.selectedHighlightIds.splice(idx, 1);

        var totalEl = ov.querySelector('[data-rw-sel-count]');
        if (totalEl) totalEl.textContent = String(r.selectedHighlightIds.length);
        var sep = cid.indexOf('::');
        if (sep > 0) {
          var bookHash = cid.slice(0, sep);
          var bookEl = ov.querySelector('[data-rw-book-sel="' + bookHash.replace(/"/g, '\\"') + '"]');
          if (bookEl) {
            var prefix = bookHash + '::';
            var count = r.selectedHighlightIds.filter(function (id) { return id.indexOf(prefix) === 0; }).length;
            bookEl.textContent = String(count);
          }
        }
      };
    });
    bind('rw-save-hl', async function () {
      await callNative('sync_now', { force: false });
      await saveCloudSettings(false);
    });
    bind('rw-email-hl', async function () {
      var r = activeRule();
      if (!r.selectedHighlightIds || r.selectedHighlightIds.length === 0) {
        return setBanner('err', 'Check at least one highlight first.');
      }
      setBanner('', 'Syncing and emailing selected highlights via Cloudflare…');
      await callNative('sync_now', { force: true });
      var res = await callNative('cf_send_now', {
        ruleId: r.id,
        highlightIds: r.selectedHighlightIds,
        recipientEmail: r.recipientEmail || '',
      });
      if (res.ok) setBanner('ok', res.message || 'Sent selected highlights!');
      else setBanner('err', res.error || res.message || 'Send failed.');
    });
    bind('rw-clear-hl', function () {
      activeRule().selectedHighlightIds = [];
      renderModal();
    });

    // Google Drive tab: Two-Way Library Sync (Android <-> Google Drive)
    bind('rw-lgs-save', function () { saveLocalGdConfig(false); });
    bind('rw-lgs-clear', function () { saveLocalGdConfig(true); });
    bind('rw-lgs-reload', async function () {
      await callNative('reload_readest', {});
    });
    bind('rw-lgs-exchange', async function () {
      snapshotDriveInputs();
      var lgs = ensureLocalGdState();
      var secEl = document.getElementById('rw-lgs-client-secret');
      var codeEl = document.getElementById('rw-lgs-auth-code');
      var redirEl = document.getElementById('rw-lgs-redirect-uri');
      var clientSecret = (secEl && secEl.value.trim()) ? secEl.value.trim() : '';
      var code = codeEl ? codeEl.value.trim() : '';
      if (!lgs.clientId || (!clientSecret && !lgs.hasClientSecret) || !code) {
        return setBanner('err', 'Fill in Client ID, Client Secret, and Authorization Code first.');
      }
      setBanner('', 'Exchanging authorization code for Google refresh token…');
      var res = await callNative('gd_exchange_code', {
        clientId: lgs.clientId,
        clientSecret: clientSecret,
        code: code,
        redirectUri: (redirEl && redirEl.value.trim()) || 'https://developers.google.com/oauthplayground',
      });
      if (res && res.ok) {
        if (res.gdSync) state.gdSync = res.gdSync;
        setBanner('ok', res.message || 'Refresh token saved on Android!');
        renderModal();
      } else {
        setBanner('err', (res && res.error) || 'Code exchange failed.');
      }
    });
    bind('rw-lgs-sync-now', async function () {
      var saved = await saveLocalGdConfig(false);
      if (!saved) return;
      setBanner('', 'Running two-way Google Drive sync (library, progress, highlights, covers/books)…');
      var res = await callNative('gd_sync_now', {});
      if (res && res.gdSync) state.gdSync = res.gdSync;
      if (res && res.ok) {
        setBanner('ok', res.message || 'Two-way Google Drive sync complete!');
        renderModal();
      } else {
        setBanner('err', (res && res.error) || 'Two-way Google Drive sync failed.');
        renderModal();
      }
    });

    // Google Drive tab: Cloudflare Highlight Export (JSON + Markdown)
    bind('rw-gd-save', function () { saveDriveSettings(false); });
    bind('rw-gd-clear-secrets', function () { saveDriveSettings(true); });
    bind('rw-gd-backup-now', async function () {
      var saved = await saveDriveSettings(false);
      if (!saved) return;
      setBanner('', 'Exporting JSON/Markdown highlights via Cloudflare Worker…');
      var res = await callNative('cf_gdrive_backup', {});
      if (res && res.settings) state.cloud = res.settings;
      if (res && res.ok) {
        setBanner('ok', res.message || 'Exported to Google Drive!');
        renderModal();
        loadCloudStatus();
      } else {
        setBanner('err', (res && res.error) || 'Cloudflare Drive export failed.');
        renderModal();
      }
    });

    // Status tab
    bind('rw-status-sync', async function () {
      setBanner('', 'Syncing to Cloudflare D1…');
      var res = await callNative('sync_now', { force: true });
      if (res.local) state.local = res.local;
      if (res.ok) {
        setBanner('ok', res.message || 'Synced.');
        loadCloudStatus();
      } else {
        setBanner('err', res.error || 'Sync failed.');
      }
    });
    bind('rw-status-refresh', loadCloudStatus);
  }

  window.__readwiserRefresh = function () {
    removeLegacyInjectedButtons();
    injectSettingsIntegrationRow();
  };

  function boot() {
    injectStyles();
    refreshAllState();

    var obsTimer = null;
    var domObserver = new MutationObserver(function () {
      if (obsTimer) return;
      obsTimer = setTimeout(function () {
        obsTimer = null;
        removeLegacyInjectedButtons();
        injectSettingsIntegrationRow();
      }, 150);
    });
    domObserver.observe(document.documentElement, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ['data-theme'],
    });
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', boot);
  } else {
    boot();
  }
})();
