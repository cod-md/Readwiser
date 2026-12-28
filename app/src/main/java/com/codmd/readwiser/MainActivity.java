package com.codmd.readwiser;

import android.Manifest;
import android.app.AlarmManager;
import android.app.TimePickerDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

public class MainActivity extends AppCompatActivity {

    private static final String[] DIGEST_MODE_KEYS = {
            ReadwiserConfig.MODE_RANDOM,
            ReadwiserConfig.MODE_SELECTED_ONLY,
            ReadwiserConfig.MODE_NEW_ONLY,
            ReadwiserConfig.MODE_ALL_MATCHING
    };
    private static final String[] DIGEST_MODE_LABELS = {
            "Random selection",
            "Specific highlights only",
            "New highlights since last email",
            "All matching highlights"
    };
    private static final String[] SEC_OPTIONS = {
            ReadwiserConfig.SEC_SSL,
            ReadwiserConfig.SEC_STARTTLS,
            ReadwiserConfig.SEC_NONE
    };
    private static final String[] NOTE_TYPES = {"annotation", "excerpt", "bookmark", "notebook"};
    private static final String[] NOTE_TYPE_LABELS = {"Highlights", "Excerpts", "Bookmarks", "Notebooks"};
    private static final String[] COLOR_KEYS = {"yellow", "red", "green", "blue", "violet"};
    private static final String[] COLOR_LABELS = {"Yellow", "Red", "Green", "Blue", "Violet"};
    private static final int[] DAY_KEYS = {
            Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
            Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY
    };
    private static final String[] DAY_LABELS = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};

    private SharedPreferences remotePrefs;
    private ReadwiserConfig config = new ReadwiserConfig();
    private HighlightModels.LibrarySnapshot snapshot = new HighlightModels.LibrarySnapshot(0L, "");

    private TextView serviceStatusText;
    private TextView librarySummaryText;
    private TextView nextRunText;
    private TextView lastStatusText;
    private Switch enabledSwitch;
    private Switch showInAppButtonSwitch;
    private LinearLayout timesContainer;
    private Button pickDaysButton;
    private Button exactAlarmButton;
    private Spinner digestModeSpinner;
    private EditText maxPerEmailInput;
    private Switch avoidRepeatsSwitch;
    private Switch withNotesOnlySwitch;
    private Button filterTypesButton;
    private Button filterColorsButton;
    private Button pickBooksButton;
    private Button pickHighlightsButton;
    private EditText recipientEmailInput;
    private EditText subjectTemplateInput;
    private EditText smtpHostInput;
    private EditText smtpPortInput;
    private Spinner smtpSecuritySpinner;
    private EditText smtpUsernameInput;
    private EditText smtpPasswordInput;
    private EditText senderEmailInput;
    private EditText senderNameInput;

    private final BroadcastReceiver syncReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            snapshot = LocalStore.loadSnapshot(MainActivity.this);
            updateStatusTexts();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        bindViews();
        requestNotificationPermissionIfNeeded();

        config = LocalStore.loadConfig(this);
        config.ensureSyncToken();
        LocalStore.saveConfig(this, config);
        LocalStore.grantReadestProviderAccess(this);

        snapshot = LocalStore.loadSnapshot(this);
        applyConfigToUi();
        updateStatusTexts();

        XposedServiceHelper.registerListener(new XposedServiceHelper.OnServiceListener() {
            @Override
            public void onServiceBind(XposedService service) {
                runOnUiThread(() -> {
                    try {
                        remotePrefs = service.getRemotePreferences(Constants.PREFS_NAME);
                        String remoteJson = remotePrefs.getString(Constants.PREF_CONFIG_JSON, "");
                        if (!ReadwiserConfig.isBlank(remoteJson)) {
                            config = ReadwiserConfig.fromJsonString(remoteJson);
                            config.ensureSyncToken();
                            LocalStore.saveConfig(MainActivity.this, config);
                            applyConfigToUi();
                        } else {
                            // Seed remote prefs from local config on first bind
                            pushConfigToRemotePrefs();
                        }
                        serviceStatusText.setText("LSPosed/Vector connected");
                        serviceStatusText.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.rw_ok));
                        LocalStore.grantReadestProviderAccess(MainActivity.this);
                        updateStatusTexts();
                    } catch (Throwable t) {
                        serviceStatusText.setText("LSPosed bind error: " + t.getMessage());
                        serviceStatusText.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.rw_warn));
                    }
                });
            }

            @Override
            public void onServiceDied(XposedService service) {
                runOnUiThread(() -> {
                    remotePrefs = null;
                    serviceStatusText.setText("LSPosed/Vector service disconnected");
                    serviceStatusText.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.rw_warn));
                });
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        LocalStore.grantReadestProviderAccess(this);
        snapshot = LocalStore.loadSnapshot(this);
        updateStatusTexts();
        updateExactAlarmButton();

        IntentFilter filter = new IntentFilter(Constants.ACTION_SYNC_COMPLETE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(syncReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(syncReceiver, filter);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            unregisterReceiver(syncReceiver);
        } catch (IllegalArgumentException ignored) {
        }
    }

    private void bindViews() {
        serviceStatusText = findViewById(R.id.serviceStatusText);
        librarySummaryText = findViewById(R.id.librarySummaryText);
        nextRunText = findViewById(R.id.nextRunText);
        lastStatusText = findViewById(R.id.lastStatusText);
        enabledSwitch = findViewById(R.id.enabledSwitch);
        showInAppButtonSwitch = findViewById(R.id.showInAppButtonSwitch);
        timesContainer = findViewById(R.id.timesContainer);
        pickDaysButton = findViewById(R.id.pickDaysButton);
        exactAlarmButton = findViewById(R.id.exactAlarmButton);
        digestModeSpinner = findViewById(R.id.digestModeSpinner);
        maxPerEmailInput = findViewById(R.id.maxPerEmailInput);
        avoidRepeatsSwitch = findViewById(R.id.avoidRepeatsSwitch);
        withNotesOnlySwitch = findViewById(R.id.withNotesOnlySwitch);
        filterTypesButton = findViewById(R.id.filterTypesButton);
        filterColorsButton = findViewById(R.id.filterColorsButton);
        pickBooksButton = findViewById(R.id.pickBooksButton);
        pickHighlightsButton = findViewById(R.id.pickHighlightsButton);
        recipientEmailInput = findViewById(R.id.recipientEmailInput);
        subjectTemplateInput = findViewById(R.id.subjectTemplateInput);
        smtpHostInput = findViewById(R.id.smtpHostInput);
        smtpPortInput = findViewById(R.id.smtpPortInput);
        smtpSecuritySpinner = findViewById(R.id.smtpSecuritySpinner);
        smtpUsernameInput = findViewById(R.id.smtpUsernameInput);
        smtpPasswordInput = findViewById(R.id.smtpPasswordInput);
        senderEmailInput = findViewById(R.id.senderEmailInput);
        senderNameInput = findViewById(R.id.senderNameInput);

        ArrayAdapter<String> modeAdapter = new ArrayAdapter<>(
                this, R.layout.spinner_item, DIGEST_MODE_LABELS);
        modeAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item);
        digestModeSpinner.setAdapter(modeAdapter);

        ArrayAdapter<String> secAdapter = new ArrayAdapter<>(
                this, R.layout.spinner_item, SEC_OPTIONS);
        secAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item);
        smtpSecuritySpinner.setAdapter(secAdapter);

        findViewById(R.id.presetGmailButton).setOnClickListener(
                v -> applySmtpPreset("smtp.gmail.com", 465, 0, "Gmail"));
        findViewById(R.id.presetOutlookButton).setOnClickListener(
                v -> applySmtpPreset("smtp-mail.outlook.com", 587, 1, "Outlook"));
        findViewById(R.id.presetYahooButton).setOnClickListener(
                v -> applySmtpPreset("smtp.mail.yahoo.com", 465, 0, "Yahoo"));
        findViewById(R.id.presetIcloudButton).setOnClickListener(
                v -> applySmtpPreset("smtp.mail.me.com", 587, 1, "iCloud"));

        findViewById(R.id.syncNowButton).setOnClickListener(v -> requestLibrarySync());
        findViewById(R.id.openReadestButton).setOnClickListener(v -> openReadestApp());
        findViewById(R.id.addTimeButton).setOnClickListener(v -> showAddTimeDialog());
        pickDaysButton.setOnClickListener(v -> showDaysDialog());
        exactAlarmButton.setOnClickListener(v -> openExactAlarmSettings());
        filterTypesButton.setOnClickListener(v -> showTypesDialog());
        filterColorsButton.setOnClickListener(v -> showColorsDialog());
        pickBooksButton.setOnClickListener(v -> showBooksDialog());
        pickHighlightsButton.setOnClickListener(v -> showHighlightBookPickerDialog());
        findViewById(R.id.resetCycleButton).setOnClickListener(v -> resetSentCycle());
        findViewById(R.id.saveButton).setOnClickListener(v -> saveAllSettings(true));
        findViewById(R.id.sendTestButton).setOnClickListener(v -> triggerSend(Constants.ACTION_SEND_TEST));
        findViewById(R.id.sendNowButton).setOnClickListener(v -> triggerSend(Constants.ACTION_SEND_NOW));
    }

    private void applySmtpPreset(String host, int port, int securityIndex, String name) {
        smtpHostInput.setText(host);
        smtpPortInput.setText(String.valueOf(port));
        smtpSecuritySpinner.setSelection(securityIndex);
        Toast.makeText(this, name + " SMTP filled in. Enter your email & App Password.",
                Toast.LENGTH_LONG).show();
    }

    private void applyConfigToUi() {
        enabledSwitch.setChecked(config.enabled);
        showInAppButtonSwitch.setChecked(config.showInAppButton);
        renderTimesList();
        updateFilterButtonLabels();

        int modeIdx = 0;
        for (int i = 0; i < DIGEST_MODE_KEYS.length; i++) {
            if (DIGEST_MODE_KEYS[i].equals(config.digestMode)) {
                modeIdx = i;
                break;
            }
        }
        digestModeSpinner.setSelection(modeIdx);

        maxPerEmailInput.setText(String.valueOf(Math.max(1, config.maxPerEmail)));
        avoidRepeatsSwitch.setChecked(config.avoidRepeats);
        withNotesOnlySwitch.setChecked(config.withNotesOnly);

        recipientEmailInput.setText(config.recipientEmail);
        subjectTemplateInput.setText(config.subjectTemplate);
        smtpHostInput.setText(config.smtpHost);
        smtpPortInput.setText(String.valueOf(config.smtpPort));

        int secIdx = 0;
        for (int i = 0; i < SEC_OPTIONS.length; i++) {
            if (SEC_OPTIONS[i].equalsIgnoreCase(config.smtpSecurity)) {
                secIdx = i;
                break;
            }
        }
        smtpSecuritySpinner.setSelection(secIdx);

        smtpUsernameInput.setText(config.smtpUsername);
        smtpPasswordInput.setText(config.smtpPassword);
        senderEmailInput.setText(config.senderEmail);
        senderNameInput.setText(config.senderName);
    }

    private void readUiIntoConfig() {
        config.enabled = enabledSwitch.isChecked();
        config.showInAppButton = showInAppButtonSwitch.isChecked();

        int modeIdx = digestModeSpinner.getSelectedItemPosition();
        config.digestMode = (modeIdx >= 0 && modeIdx < DIGEST_MODE_KEYS.length)
                ? DIGEST_MODE_KEYS[modeIdx] : ReadwiserConfig.MODE_RANDOM;

        try {
            config.maxPerEmail = Math.max(1, Integer.parseInt(maxPerEmailInput.getText().toString().trim()));
        } catch (NumberFormatException e) {
            config.maxPerEmail = 5;
        }
        config.avoidRepeats = avoidRepeatsSwitch.isChecked();
        config.withNotesOnly = withNotesOnlySwitch.isChecked();

        config.recipientEmail = textOf(recipientEmailInput);
        config.subjectTemplate = textOf(subjectTemplateInput);
        config.smtpHost = textOf(smtpHostInput);
        try {
            config.smtpPort = Integer.parseInt(textOf(smtpPortInput));
        } catch (NumberFormatException e) {
            config.smtpPort = 465;
        }
        int secIdx = smtpSecuritySpinner.getSelectedItemPosition();
        config.smtpSecurity = (secIdx >= 0 && secIdx < SEC_OPTIONS.length)
                ? SEC_OPTIONS[secIdx] : ReadwiserConfig.SEC_SSL;
        config.smtpUsername = textOf(smtpUsernameInput);
        config.smtpPassword = smtpPasswordInput.getText() != null
                ? smtpPasswordInput.getText().toString() : "";
        config.senderEmail = textOf(senderEmailInput);
        config.senderName = textOf(senderNameInput);
        if (ReadwiserConfig.isBlank(config.senderName)) {
            config.senderName = "Readwiser";
        }
        config.ensureSyncToken();
    }

    private void saveAllSettings(boolean showToast) {
        readUiIntoConfig();
        LocalStore.saveConfig(this, config);
        pushConfigToRemotePrefs();
        LocalStore.grantReadestProviderAccess(this);
        ScheduleHelper.rescheduleAlarms(this, config);
        updateStatusTexts();
        if (showToast) {
            String note = remotePrefs == null
                    ? "Saved locally (enable Readwiser in Vector/LSPosed to push to Readest)"
                    : "Saved & schedule updated";
            Toast.makeText(this, note, Toast.LENGTH_LONG).show();
        }
    }

    private void pushConfigToRemotePrefs() {
        if (remotePrefs == null) return;
        try {
            remotePrefs.edit()
                    .putString(Constants.PREF_CONFIG_JSON, config.toJsonString())
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    private void triggerSend(String action) {
        saveAllSettings(false);
        if (!config.isEmailConfigured()) {
            Toast.makeText(this, "Enter recipient email and SMTP settings first.", Toast.LENGTH_LONG).show();
            return;
        }
        Intent intent = new Intent(this, DigestReceiver.class);
        intent.setAction(action);
        sendBroadcast(intent);
        Toast.makeText(this,
                Constants.ACTION_SEND_TEST.equals(action) ? "Sending test email…" : "Sending digest email…",
                Toast.LENGTH_SHORT).show();
        lastStatusText.postDelayed(this::updateStatusTexts, 3500L);
    }

    private void requestLibrarySync() {
        saveAllSettings(false);
        LocalStore.grantReadestProviderAccess(this);
        try {
            Intent req = new Intent(Constants.ACTION_REQUEST_SYNC);
            req.setPackage(Constants.TARGET_PACKAGE);
            req.putExtra(Constants.EXTRA_TOKEN, config.syncToken);
            sendBroadcast(req);
            Toast.makeText(this, "Requested sync from Readest. If Readest is closed, open it once.",
                    Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, "Open Readest once with Readwiser enabled to sync.", Toast.LENGTH_LONG).show();
        }
    }

    private void openReadestApp() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(Constants.TARGET_PACKAGE);
        if (launch != null) {
            startActivity(launch);
        } else {
            Toast.makeText(this, "Readest (" + Constants.TARGET_PACKAGE + ") not installed.", Toast.LENGTH_LONG).show();
        }
    }

    private void renderTimesList() {
        timesContainer.removeAllViews();
        Collections.sort(config.scheduleTimes);
        if (config.scheduleTimes.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText("No times configured yet.");
            tv.setTextColor(ContextCompat.getColor(this, R.color.rw_muted));
            timesContainer.addView(tv);
            return;
        }
        for (String time : new ArrayList<>(config.scheduleTimes)) {
            Button chip = new Button(this);
            chip.setAllCaps(false);
            chip.setText("⏰  " + time + "   (tap to remove)");
            chip.setOnClickListener(v -> {
                config.scheduleTimes.remove(time);
                renderTimesList();
            });
            timesContainer.addView(chip);
        }
    }

    private void showAddTimeDialog() {
        Calendar now = Calendar.getInstance();
        new TimePickerDialog(this, (view, hourOfDay, minute) -> {
            String formatted = ScheduleHelper.formatTime(hourOfDay, minute);
            if (!config.scheduleTimes.contains(formatted)) {
                config.scheduleTimes.add(formatted);
                Collections.sort(config.scheduleTimes);
                renderTimesList();
            }
        }, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), true).show();
    }

    private void showDaysDialog() {
        boolean[] checked = new boolean[DAY_KEYS.length];
        for (int i = 0; i < DAY_KEYS.length; i++) {
            checked[i] = config.daysOfWeek.contains(DAY_KEYS[i]);
        }
        new AlertDialog.Builder(this)
                .setTitle("Active Days")
                .setMultiChoiceItems(DAY_LABELS, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Apply", (d, w) -> {
                    config.daysOfWeek.clear();
                    for (int i = 0; i < DAY_KEYS.length; i++) {
                        if (checked[i]) config.daysOfWeek.add(DAY_KEYS[i]);
                    }
                    updateFilterButtonLabels();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showTypesDialog() {
        boolean[] checked = new boolean[NOTE_TYPES.length];
        for (int i = 0; i < NOTE_TYPES.length; i++) {
            checked[i] = config.allowedTypes.contains(NOTE_TYPES[i]);
        }
        new AlertDialog.Builder(this)
                .setTitle("Highlight Types")
                .setMultiChoiceItems(NOTE_TYPE_LABELS, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Apply", (d, w) -> {
                    config.allowedTypes.clear();
                    for (int i = 0; i < NOTE_TYPES.length; i++) {
                        if (checked[i]) config.allowedTypes.add(NOTE_TYPES[i]);
                    }
                    updateFilterButtonLabels();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showColorsDialog() {
        boolean[] checked = new boolean[COLOR_KEYS.length];
        for (int i = 0; i < COLOR_KEYS.length; i++) {
            checked[i] = config.allowedColors.contains(COLOR_KEYS[i]);
        }
        new AlertDialog.Builder(this)
                .setTitle("Highlight Colors (none checked = all)")
                .setMultiChoiceItems(COLOR_LABELS, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Apply", (d, w) -> {
                    config.allowedColors.clear();
                    for (int i = 0; i < COLOR_KEYS.length; i++) {
                        if (checked[i]) config.allowedColors.add(COLOR_KEYS[i]);
                    }
                    updateFilterButtonLabels();
                })
                .setNeutralButton("Clear (All)", (d, w) -> {
                    config.allowedColors.clear();
                    updateFilterButtonLabels();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showBooksDialog() {
        snapshot = LocalStore.loadSnapshot(this);
        if (snapshot.books.isEmpty()) {
            Toast.makeText(this, "No books synced yet. Open Readest once first.", Toast.LENGTH_LONG).show();
            return;
        }
        String[] labels = new String[snapshot.books.size()];
        boolean[] checked = new boolean[snapshot.books.size()];
        for (int i = 0; i < snapshot.books.size(); i++) {
            HighlightModels.BookInfo b = snapshot.books.get(i);
            labels[i] = b.title + " (" + b.highlights.size() + " highlights)";
            checked[i] = config.selectedBookHashes.contains(b.hash);
        }
        new AlertDialog.Builder(this)
                .setTitle("Select Books (none checked = all)")
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Apply", (d, w) -> {
                    config.selectedBookHashes.clear();
                    for (int i = 0; i < snapshot.books.size(); i++) {
                        if (checked[i]) config.selectedBookHashes.add(snapshot.books.get(i).hash);
                    }
                    updateFilterButtonLabels();
                })
                .setNeutralButton("All Books", (d, w) -> {
                    config.selectedBookHashes.clear();
                    updateFilterButtonLabels();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showHighlightBookPickerDialog() {
        snapshot = LocalStore.loadSnapshot(this);
        List<HighlightModels.BookInfo> withHighlights = new ArrayList<>();
        for (HighlightModels.BookInfo b : snapshot.books) {
            if (!b.highlights.isEmpty()) withHighlights.add(b);
        }
        if (withHighlights.isEmpty()) {
            Toast.makeText(this, "No highlights synced yet. Open Readest once first.", Toast.LENGTH_LONG).show();
            return;
        }
        String[] labels = new String[withHighlights.size()];
        for (int i = 0; i < withHighlights.size(); i++) {
            HighlightModels.BookInfo b = withHighlights.get(i);
            int selCount = 0;
            for (HighlightModels.HighlightItem h : b.highlights) {
                if (config.selectedHighlightIds.contains(h.getCompositeId())) selCount++;
            }
            labels[i] = b.title + " (" + selCount + "/" + b.highlights.size() + " selected)";
        }
        new AlertDialog.Builder(this)
                .setTitle("Pick Book to Select Highlights")
                .setItems(labels, (d, idx) -> showBookHighlightsDialog(withHighlights.get(idx)))
                .setNeutralButton("Clear All", (d, w) -> {
                    config.selectedHighlightIds.clear();
                    updateFilterButtonLabels();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void showBookHighlightsDialog(HighlightModels.BookInfo book) {
        String[] labels = new String[book.highlights.size()];
        boolean[] checked = new boolean[book.highlights.size()];
        for (int i = 0; i < book.highlights.size(); i++) {
            HighlightModels.HighlightItem h = book.highlights.get(i);
            String snippet = h.getDisplayText().replace('\n', ' ').trim();
            if (snippet.length() > 110) snippet = snippet.substring(0, 107) + "…";
            String prefix = h.page >= 0 ? "[p." + h.page + "] " : "";
            labels[i] = prefix + snippet;
            checked[i] = config.selectedHighlightIds.contains(h.getCompositeId());
        }
        new AlertDialog.Builder(this)
                .setTitle(book.title)
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Save Selection", (d, w) -> {
                    for (int i = 0; i < book.highlights.size(); i++) {
                        String cid = book.highlights.get(i).getCompositeId();
                        if (checked[i]) {
                            config.selectedHighlightIds.add(cid);
                        } else {
                            config.selectedHighlightIds.remove(cid);
                        }
                    }
                    updateFilterButtonLabels();
                })
                .setNeutralButton("Select All", (d, w) -> {
                    for (HighlightModels.HighlightItem h : book.highlights) {
                        config.selectedHighlightIds.add(h.getCompositeId());
                    }
                    updateFilterButtonLabels();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void resetSentCycle() {
        HighlightSelector.DigestState state = LocalStore.loadState(this);
        state.sentIds.clear();
        state.lastSentAt = 0L;
        state.lastSentSlotKey = "";
        LocalStore.saveState(this, state);
        Toast.makeText(this, "Sent-history cycle reset.", Toast.LENGTH_SHORT).show();
    }

    private void updateFilterButtonLabels() {
        if (config.daysOfWeek.size() == 7) {
            pickDaysButton.setText("Days: All");
        } else {
            List<String> names = new ArrayList<>();
            for (int i = 0; i < DAY_KEYS.length; i++) {
                if (config.daysOfWeek.contains(DAY_KEYS[i])) names.add(DAY_LABELS[i]);
            }
            pickDaysButton.setText(names.isEmpty() ? "Days: None" : "Days: " + String.join(",", names));
        }

        filterTypesButton.setText(config.allowedTypes.isEmpty()
                ? "Types: All" : "Types: " + config.allowedTypes.size());
        filterColorsButton.setText(config.allowedColors.isEmpty()
                ? "Colors: All" : "Colors: " + config.allowedColors.size());
        pickBooksButton.setText(config.selectedBookHashes.isEmpty()
                ? "Choose Specific Books (All)"
                : "Choose Specific Books (" + config.selectedBookHashes.size() + " selected)");
        pickHighlightsButton.setText("Choose Specific Highlights ("
                + config.selectedHighlightIds.size() + " selected)");
    }

    private void updateStatusTexts() {
        int books = snapshot.books.size();
        int highlights = snapshot.totalHighlights();
        long syncTime = LocalStore.getLastSyncTime(this);
        String syncStr = syncTime > 0
                ? " · synced " + formatShortTime(syncTime)
                : " (open Readest once to sync)";
        librarySummaryText.setText("Library: " + books + " book(s), " + highlights + " highlight(s)" + syncStr);
        nextRunText.setText("Next email: " + ScheduleHelper.describeNextTrigger(config));

        String lastMsg = LocalStore.getLastStatus(this);
        long lastTime = LocalStore.getLastSendTime(this);
        if (lastTime > 0) {
            lastStatusText.setText("Last send (" + formatShortTime(lastTime) + "): " + lastMsg);
        } else {
            lastStatusText.setText("Last send: " + lastMsg);
        }
    }

    private void updateExactAlarmButton() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            exactAlarmButton.setVisibility(
                    (am != null && !am.canScheduleExactAlarms()) ? View.VISIBLE : View.GONE);
        } else {
            exactAlarmButton.setVisibility(View.GONE);
        }
    }

    private void openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent intent = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        }
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
        }
    }

    private static String textOf(EditText et) {
        return et.getText() == null ? "" : et.getText().toString().trim();
    }

    private static String formatShortTime(long ms) {
        return new SimpleDateFormat("MMM d HH:mm", Locale.getDefault()).format(new Date(ms));
    }
}
