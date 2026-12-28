package com.codmd.readwiser;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class ScheduleHelper {

    private static final int ALARM_REQUEST_BASE = 7100;

    private ScheduleHelper() {}

    public static final class NextTrigger {
        public final long triggerAtMs;
        public final String timeLabel;
        public final String slotKey;

        public NextTrigger(long triggerAtMs, String timeLabel, String slotKey) {
            this.triggerAtMs = triggerAtMs;
            this.timeLabel = timeLabel;
            this.slotKey = slotKey;
        }
    }

    public static int[] parseTime(String hhmm) {
        if (hhmm == null) return null;
        String[] parts = hhmm.trim().split(":");
        if (parts.length != 2) return null;
        try {
            int hour = Integer.parseInt(parts[0].trim());
            int minute = Integer.parseInt(parts[1].trim());
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return null;
            return new int[]{hour, minute};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static String formatTime(int hour, int minute) {
        return String.format(Locale.ROOT, "%02d:%02d", hour, minute);
    }

    public static String buildSlotKey(long timeMs, String hhmm) {
        String date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(timeMs));
        return date + "_" + hhmm;
    }

    /**
     * Computes the earliest future trigger matching any configured HH:mm time
     * and allowed Calendar day-of-week.
     */
    public static NextTrigger computeNextTrigger(
            long nowMs,
            List<String> scheduleTimes,
            Set<Integer> daysOfWeek
    ) {
        if (scheduleTimes == null || scheduleTimes.isEmpty()
                || daysOfWeek == null || daysOfWeek.isEmpty()) {
            return null;
        }

        NextTrigger best = null;
        for (int dayOffset = 0; dayOffset <= 7; dayOffset++) {
            for (String timeStr : scheduleTimes) {
                int[] hm = parseTime(timeStr);
                if (hm == null) continue;

                Calendar cal = Calendar.getInstance();
                cal.setTimeInMillis(nowMs);
                cal.add(Calendar.DAY_OF_YEAR, dayOffset);
                cal.set(Calendar.HOUR_OF_DAY, hm[0]);
                cal.set(Calendar.MINUTE, hm[1]);
                cal.set(Calendar.SECOND, 0);
                cal.set(Calendar.MILLISECOND, 0);

                if (cal.getTimeInMillis() <= nowMs + 1000L) {
                    continue;
                }
                if (!daysOfWeek.contains(cal.get(Calendar.DAY_OF_WEEK))) {
                    continue;
                }
                long candidateMs = cal.getTimeInMillis();
                if (best == null || candidateMs < best.triggerAtMs) {
                    String normalized = formatTime(hm[0], hm[1]);
                    best = new NextTrigger(candidateMs, normalized, buildSlotKey(candidateMs, normalized));
                }
            }
        }
        return best;
    }

    public static void rescheduleAlarms(Context context, ReadwiserConfig config) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        // Cancel existing alarm slot first
        PendingIntent existing = buildAlarmPendingIntent(context, null);
        am.cancel(existing);

        if (config == null || !config.enabled || !config.isEmailConfigured()) {
            return;
        }

        NextTrigger next = computeNextTrigger(
                System.currentTimeMillis(), config.scheduleTimes, config.daysOfWeek);
        if (next == null) {
            return;
        }

        PendingIntent pi = buildAlarmPendingIntent(context, next);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.triggerAtMs, pi);
                Log.i(Constants.TAG, "Scheduled inexact alarm for " + next.slotKey);
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.triggerAtMs, pi);
                Log.i(Constants.TAG, "Scheduled exact alarm for " + next.slotKey);
            }
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.triggerAtMs, pi);
            Log.w(Constants.TAG, "Exact alarm denied; fell back to inexact for " + next.slotKey);
        }
    }

    private static PendingIntent buildAlarmPendingIntent(Context context, NextTrigger next) {
        Intent intent = new Intent(context, DigestReceiver.class);
        intent.setAction(Constants.ACTION_ALARM_FIRE);
        if (next != null) {
            intent.putExtra(Constants.EXTRA_SLOT_KEY, next.slotKey);
            intent.putExtra(Constants.EXTRA_SCHEDULE_TIME, next.timeLabel);
        }
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(context, ALARM_REQUEST_BASE, intent, flags);
    }

    public static String describeNextTrigger(ReadwiserConfig config) {
        if (config == null || !config.enabled) {
            return "Schedule disabled";
        }
        NextTrigger next = computeNextTrigger(
                System.currentTimeMillis(), config.scheduleTimes, config.daysOfWeek);
        if (next == null) {
            return "No active times selected";
        }
        SimpleDateFormat fmt = new SimpleDateFormat("EEE, MMM d 'at' HH:mm", Locale.getDefault());
        return fmt.format(new Date(next.triggerAtMs));
    }
}
