package com.codmd.readwiser;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Handles scheduled AlarmManager wakeups, device boot rescheduling,
 * and manual send triggers inside the Readwiser companion app.
 */
public class DigestReceiver extends BroadcastReceiver {

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        Context appCtx = context.getApplicationContext();

        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
            LocalStore.grantReadestProviderAccess(appCtx);
            ReadwiserConfig cfg = LocalStore.loadConfig(appCtx);
            ScheduleHelper.rescheduleAlarms(appCtx, cfg);
            Log.i(Constants.TAG, "Rescheduled Readwiser alarms after " + action);
            return;
        }

        boolean isAlarm = Constants.ACTION_ALARM_FIRE.equals(action);
        boolean isSendNow = Constants.ACTION_SEND_NOW.equals(action);
        boolean isTest = Constants.ACTION_SEND_TEST.equals(action);
        if (!isAlarm && !isSendNow && !isTest) return;

        String slotKey = intent.getStringExtra(Constants.EXTRA_SLOT_KEY);
        PendingResult pendingResult = goAsync();
        EXEC.execute(() -> {
            PowerManager.WakeLock wl = null;
            try {
                PowerManager pm = (PowerManager) appCtx.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Readwiser:DigestSend");
                    wl.acquire(45_000L);
                }

                LocalStore.grantReadestProviderAccess(appCtx);
                ReadwiserConfig cfg = LocalStore.loadConfig(appCtx);

                // Opportunistically ask a running Readest process to push fresh highlights
                if (!isTest) {
                    try {
                        Intent syncReq = new Intent(Constants.ACTION_REQUEST_SYNC);
                        syncReq.setPackage(Constants.TARGET_PACKAGE);
                        syncReq.putExtra(Constants.EXTRA_TOKEN, cfg.syncToken);
                        appCtx.sendBroadcast(syncReq);
                    } catch (Throwable ignored) {
                    }
                    // Give Readest a brief window to stream fresh highlights if alive
                    try {
                        Thread.sleep(1200L);
                    } catch (InterruptedException ignored) {
                    }
                }

                HighlightModels.LibrarySnapshot snap = LocalStore.loadSnapshot(appCtx);
                HighlightSelector.DigestState state = LocalStore.loadState(appCtx);

                DigestRunner.Result result = DigestRunner.sendDigest(
                        appCtx, cfg, snap, state, null, slotKey, isTest, true);

                if (result.ok && !isTest) {
                    LocalStore.saveState(appCtx, state);
                }
                LocalStore.saveLastStatus(appCtx, result.message, System.currentTimeMillis());

                // Always schedule the next alarm after a scheduled fire
                if (isAlarm) {
                    ScheduleHelper.rescheduleAlarms(appCtx, cfg);
                }
            } catch (Throwable t) {
                Log.e(Constants.TAG, "Error in DigestReceiver", t);
                LocalStore.saveLastStatus(appCtx, "Error: " + t.getMessage(), System.currentTimeMillis());
            } finally {
                if (wl != null && wl.isHeld()) {
                    try {
                        wl.release();
                    } catch (Throwable ignored) {
                    }
                }
                pendingResult.finish();
            }
        });
    }
}
