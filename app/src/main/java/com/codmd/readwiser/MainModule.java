package com.codmd.readwiser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * Vector/LSPosed module injected into Readest (com.bilingify.readest).
 *
 * Responsibilities inside Readest:
 * 1. Reads Readest's local library.json & per-book config.json booknotes directly.
 * 2. Streams compact highlights snapshots to Readwiser's authenticated SyncProvider
 *    so Readwiser's exact AlarmManager scheduler works even when Readest is closed.
 * 3. Injects a subtle, draggable "Readwiser" button into Readest's MainActivity
 *    providing an in-app dialog to inspect books, pick specific highlights, and
 *    send digest/test emails right from Readest.
 */
public class MainModule extends XposedModule {

    private static final String READEST_MAIN_ACTIVITY = "com.bilingify.readest.MainActivity";
    private static final String FAB_TAG = "readwiser_injected_fab";

    private static final AtomicBoolean HOOKS_INSTALLED = new AtomicBoolean(false);
    private static final AtomicBoolean RECEIVER_REGISTERED = new AtomicBoolean(false);
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private volatile SharedPreferences remotePrefs;
    private volatile ReadwiserConfig cachedConfig = new ReadwiserConfig();
    private volatile long lastSyncAtMs = 0L;

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        super.onModuleLoaded(param);
        log(4, Constants.TAG, "Module loaded in process: " + param.getProcessName());
        reloadConfig();
    }

    @Override
    public void onPackageLoaded(XposedModuleInterface.PackageLoadedParam param) {
        super.onPackageLoaded(param);
        handleTargetPackage(param.getPackageName());
    }

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        super.onPackageReady(param);
        handleTargetPackage(param.getPackageName());
    }

    private void handleTargetPackage(String packageName) {
        if (!Constants.TARGET_PACKAGE.equals(packageName)) {
            return;
        }
        if (!HOOKS_INSTALLED.compareAndSet(false, true)) {
            return;
        }

        log(4, Constants.TAG, "Attaching Readwiser hooks to " + packageName);
        reloadConfig();
        installActivityLifecycleHooks();
    }

    private void reloadConfig() {
        try {
            if (remotePrefs == null) {
                remotePrefs = getRemotePreferences(Constants.PREFS_NAME);
            }
            if (remotePrefs != null) {
                String json = remotePrefs.getString(Constants.PREF_CONFIG_JSON, "");
                cachedConfig = ReadwiserConfig.fromJsonString(json);
            }
        } catch (Throwable t) {
            log(6, Constants.TAG, "Failed loading remote preferences", t);
        }
    }

    private void installActivityLifecycleHooks() {
        try {
            Method onResume = Activity.class.getDeclaredMethod("onResume");
            hook(onResume)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object res = chain.proceed();
                        Object self = chain.getThisObject();
                        if (self instanceof Activity) {
                            Activity activity = (Activity) self;
                            if (READEST_MAIN_ACTIVITY.equals(activity.getClass().getName())) {
                                onReadestResumed(activity);
                            }
                        }
                        return res;
                    });

            Method onPause = Activity.class.getDeclaredMethod("onPause");
            hook(onPause)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object self = chain.getThisObject();
                        if (self instanceof Activity) {
                            Activity activity = (Activity) self;
                            if (READEST_MAIN_ACTIVITY.equals(activity.getClass().getName())) {
                                syncLibraryAsync(activity.getApplicationContext(), false);
                            }
                        }
                        return chain.proceed();
                    });

            log(4, Constants.TAG, "Installed Activity.onResume/onPause hooks for Readest");
        } catch (Throwable t) {
            log(6, Constants.TAG, "Failed installing Activity hooks", t);
        }
    }

    private void onReadestResumed(Activity activity) {
        reloadConfig();
        ensureSyncReceiver(activity.getApplicationContext());
        syncLibraryAsync(activity.getApplicationContext(), false);

        MAIN.postDelayed(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            updateFloatingButton(activity, cachedConfig.showInAppButton);
        }, 600L);
    }

    private void ensureSyncReceiver(Context appCtx) {
        if (!RECEIVER_REGISTERED.compareAndSet(false, true)) {
            return;
        }
        try {
            IntentFilter filter = new IntentFilter(Constants.ACTION_REQUEST_SYNC);
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    reloadConfig();
                    String provided = intent.getStringExtra(Constants.EXTRA_TOKEN);
                    if (cachedConfig.syncToken == null || cachedConfig.syncToken.isEmpty()
                            || !cachedConfig.syncToken.equals(provided)) {
                        return;
                    }
                    syncLibraryAsync(appCtx, true);
                }
            };
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appCtx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                appCtx.registerReceiver(receiver, filter);
            }
            log(4, Constants.TAG, "Registered Readwiser sync receiver inside Readest");
        } catch (Throwable t) {
            RECEIVER_REGISTERED.set(false);
            log(6, Constants.TAG, "Failed registering sync receiver", t);
        }
    }

    private void syncLibraryAsync(Context appCtx, boolean force) {
        long now = System.currentTimeMillis();
        if (!force && (now - lastSyncAtMs) < 3_000L) {
            return;
        }
        lastSyncAtMs = now;
        EXEC.execute(() -> pushSnapshotToCompanion(appCtx));
    }

    private boolean pushSnapshotToCompanion(Context appCtx) {
        reloadConfig();
        ReadwiserConfig cfg = cachedConfig;
        if (cfg.syncToken == null || cfg.syncToken.isEmpty()) {
            return false;
        }
        HighlightModels.LibrarySnapshot snapshot = ReadestLibraryReader.readLibrary(appCtx);
        String json = snapshot.toJsonString();

        Uri uri = Constants.SNAPSHOT_URI.buildUpon()
                .appendQueryParameter(Constants.QUERY_TOKEN, cfg.syncToken)
                .build();
        try (OutputStream os = appCtx.getContentResolver().openOutputStream(uri, "w")) {
            if (os == null) return false;
            os.write(json.getBytes(StandardCharsets.UTF_8));
            os.flush();
            log(4, Constants.TAG, "Synced snapshot to Readwiser: "
                    + snapshot.books.size() + " books, "
                    + snapshot.totalHighlights() + " highlights");
            return true;
        } catch (Throwable t) {
            log(5, Constants.TAG, "Could not push snapshot to Readwiser: " + t.getMessage());
            return false;
        }
    }

    private void updateFloatingButton(Activity activity, boolean visible) {
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null) return;

        View existing = content.findViewWithTag(FAB_TAG);
        if (!visible) {
            if (existing != null) content.removeView(existing);
            return;
        }
        if (existing != null) return;

        int sizePx = dp(activity, 44);
        TextView btn = new TextView(activity);
        btn.setTag(FAB_TAG);
        btn.setText("RW");
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        btn.setGravity(Gravity.CENTER);
        btn.setElevation(dp(activity, 6));
        btn.setAlpha(0.86f);
        btn.setContentDescription("Readwiser Email Highlights");

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.parseColor("#4F46E5"));
        bg.setStroke(dp(activity, 1), Color.parseColor("#C7D2FE"));
        btn.setBackground(bg);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(sizePx, sizePx);
        lp.gravity = Gravity.END | Gravity.BOTTOM;
        lp.rightMargin = dp(activity, 16);
        lp.bottomMargin = dp(activity, 96);

        // Allow dragging vertically/horizontally while keeping tap responsive
        btn.setOnTouchListener(new View.OnTouchListener() {
            float downRawX, downRawY, startX, startY;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startX = v.getX();
                        startY = v.getY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downRawX;
                        float dy = e.getRawY() - downRawY;
                        if (Math.hypot(dx, dy) > dp(activity, 6)) {
                            moved = true;
                        }
                        if (moved) {
                            int maxX = Math.max(0, content.getWidth() - v.getWidth());
                            int maxY = Math.max(0, content.getHeight() - v.getHeight());
                            v.setX(Math.max(0, Math.min(maxX, startX + dx)));
                            v.setY(Math.max(0, Math.min(maxY, startY + dy)));
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) {
                            v.performClick();
                            showInAppDialog(activity);
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        content.addView(btn, lp);
    }

    private void showInAppDialog(Activity activity) {
        reloadConfig();
        ReadwiserConfig cfg = cachedConfig;
        HighlightModels.LibrarySnapshot snap = ReadestLibraryReader.readLibrary(activity);

        String recipient = ReadwiserConfig.isBlank(cfg.recipientEmail)
                ? "(not configured)"
                : cfg.recipientEmail;
        String schedule = ScheduleHelper.describeNextTrigger(cfg);

        String[] items = new String[]{
                "Send Digest Email Now (" + snap.totalHighlights() + " highlights)",
                "Pick Specific Highlights & Email",
                "Send Test Email to " + recipient,
                "Sync Library to Readwiser",
                "Open Readwiser Settings"
        };

        new AlertDialog.Builder(activity)
                .setTitle("Readwiser · " + snap.books.size() + " book(s)")
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0:
                            runInAppSend(activity, snap, null, false);
                            break;
                        case 1:
                            showBookPickerDialog(activity, snap);
                            break;
                        case 2:
                            runInAppSend(activity, snap, null, true);
                            break;
                        case 3:
                            EXEC.execute(() -> {
                                boolean ok = pushSnapshotToCompanion(activity.getApplicationContext());
                                MAIN.post(() -> Toast.makeText(
                                        activity,
                                        ok ? "Synced " + snap.books.size() + " book(s) to Readwiser"
                                                : "Open Readwiser once to finish pairing",
                                        Toast.LENGTH_LONG
                                ).show());
                            });
                            break;
                        case 4:
                            openCompanionApp(activity);
                            break;
                        default:
                            break;
                    }
                })
                .setNegativeButton("Close", null)
                .setMessage("To: " + recipient + "\nNext: " + schedule)
                .show();
    }

    private void showBookPickerDialog(Activity activity, HighlightModels.LibrarySnapshot snap) {
        List<HighlightModels.BookInfo> withHighlights = new ArrayList<>();
        for (HighlightModels.BookInfo b : snap.books) {
            if (!b.highlights.isEmpty()) withHighlights.add(b);
        }
        if (withHighlights.isEmpty()) {
            Toast.makeText(activity, "No highlights found in Readest yet.", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[withHighlights.size()];
        for (int i = 0; i < withHighlights.size(); i++) {
            HighlightModels.BookInfo b = withHighlights.get(i);
            labels[i] = b.title + " (" + b.highlights.size() + ")";
        }

        new AlertDialog.Builder(activity)
                .setTitle("Choose a Book")
                .setItems(labels, (d, idx) -> showHighlightPickerDialog(activity, snap, withHighlights.get(idx)))
                .setNegativeButton("Back", (d, w) -> showInAppDialog(activity))
                .show();
    }

    private void showHighlightPickerDialog(
            Activity activity,
            HighlightModels.LibrarySnapshot snap,
            HighlightModels.BookInfo book
    ) {
        String[] labels = new String[book.highlights.size()];
        boolean[] checked = new boolean[book.highlights.size()];
        for (int i = 0; i < book.highlights.size(); i++) {
            HighlightModels.HighlightItem h = book.highlights.get(i);
            String snippet = h.getDisplayText().replace('\n', ' ').trim();
            if (snippet.length() > 110) snippet = snippet.substring(0, 107) + "…";
            String prefix = h.page >= 0 ? "[p." + h.page + "] " : "";
            labels[i] = prefix + snippet;
            checked[i] = cachedConfig.selectedHighlightIds.contains(h.getCompositeId());
        }

        new AlertDialog.Builder(activity)
                .setTitle(book.title)
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Email Selected", (d, w) -> {
                    List<HighlightModels.HighlightItem> chosen = new ArrayList<>();
                    for (int i = 0; i < checked.length; i++) {
                        if (checked[i]) chosen.add(book.highlights.get(i));
                    }
                    if (chosen.isEmpty()) {
                        Toast.makeText(activity, "Select at least one highlight.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    runInAppSend(activity, snap, chosen, false);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void runInAppSend(
            Activity activity,
            HighlightModels.LibrarySnapshot snap,
            List<HighlightModels.HighlightItem> explicitItems,
            boolean isTest
    ) {
        reloadConfig();
        ReadwiserConfig cfg = cachedConfig;
        Toast.makeText(activity, isTest ? "Sending test email…" : "Sending highlights email…",
                Toast.LENGTH_SHORT).show();

        EXEC.execute(() -> {
            HighlightSelector.DigestState state = LocalStore.loadReadestState(activity.getApplicationContext());
            DigestRunner.Result result = DigestRunner.sendDigest(
                    activity.getApplicationContext(), cfg, snap, state, explicitItems, null, isTest, false);
            if (result.ok && !isTest) {
                LocalStore.saveReadestState(activity.getApplicationContext(), state);
            }
            reportStatusToCompanion(activity.getApplicationContext(), cfg, result.message);
            MAIN.post(() -> Toast.makeText(activity, result.message, Toast.LENGTH_LONG).show());
        });
    }

    private void reportStatusToCompanion(Context appCtx, ReadwiserConfig cfg, String message) {
        if (cfg.syncToken == null || cfg.syncToken.isEmpty()) return;
        try {
            Bundle extras = new Bundle();
            extras.putString(Constants.EXTRA_TOKEN, cfg.syncToken);
            extras.putString(Constants.EXTRA_STATUS_MESSAGE, message);
            appCtx.getContentResolver().call(Constants.STATUS_URI, "report_send_status", null, extras);
        } catch (Throwable ignored) {
        }
    }

    private void openCompanionApp(Activity activity) {
        try {
            Intent intent = new Intent();
            intent.setClassName(Constants.MODULE_PACKAGE, Constants.MODULE_PACKAGE + ".MainActivity");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Throwable t) {
            Toast.makeText(activity, "Install/open Readwiser app first.", Toast.LENGTH_SHORT).show();
        }
    }

    private int dp(Context ctx, int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics()));
    }
}
