package com.codmd.readwiser;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import java.util.List;
import java.util.Random;

/**
 * Shared email sending logic used both by Readwiser's background AlarmManager
 * receiver and by the injected Readwiser UI inside Readest.
 */
public final class DigestRunner {

    public static final class Result {
        public final boolean ok;
        public final String message;
        public final int sentCount;

        public Result(boolean ok, String message, int sentCount) {
            this.ok = ok;
            this.message = message;
            this.sentCount = sentCount;
        }
    }

    private DigestRunner() {}

    public static Result sendDigest(
            Context context,
            ReadwiserConfig config,
            HighlightModels.LibrarySnapshot snapshot,
            HighlightSelector.DigestState state,
            List<HighlightModels.HighlightItem> explicitItems,
            String slotKey,
            boolean isTest,
            boolean postNotification
    ) {
        if (config == null || !config.isEmailConfigured()) {
            return new Result(false, "Configure recipient email and SMTP settings first.", 0);
        }

        if (isTest) {
            int books = snapshot != null ? snapshot.books.size() : 0;
            int highlights = snapshot != null ? snapshot.totalHighlights() : 0;
            try {
                EmailFormatter.FormattedEmail email = EmailFormatter.formatTestEmail(books, highlights);
                SmtpClient.send(config, email);
                String msg = "Test email sent to " + config.recipientEmail;
                if (postNotification) notifyResult(context, "Readwiser", msg);
                return new Result(true, msg, 0);
            } catch (Throwable t) {
                String msg = "Test email failed: " + safeError(t);
                Log.e(Constants.TAG, msg, t);
                if (postNotification) notifyResult(context, "Readwiser Email Failed", msg);
                return new Result(false, msg, 0);
            }
        }

        if (slotKey != null && !slotKey.isEmpty() && state != null
                && slotKey.equals(state.lastSentSlotKey)) {
            return new Result(true, "Already sent for slot " + slotKey, 0);
        }

        if (snapshot == null || snapshot.books.isEmpty()) {
            String msg = "No Readest books synced yet. Open Readest once with Readwiser enabled.";
            if (postNotification) notifyResult(context, "Readwiser", msg);
            return new Result(false, msg, 0);
        }

        List<HighlightModels.HighlightItem> chosen;
        if (explicitItems != null && !explicitItems.isEmpty()) {
            chosen = explicitItems;
        } else {
            chosen = HighlightSelector.selectForDigest(snapshot, config, state, new Random());
        }

        if (chosen.isEmpty()) {
            String msg = "No highlights match your current filter/selection.";
            if (postNotification) notifyResult(context, "Readwiser", msg);
            return new Result(false, msg, 0);
        }

        try {
            EmailFormatter.FormattedEmail email = EmailFormatter.formatDigest(config, chosen);
            SmtpClient.send(config, email);
            HighlightSelector.markSent(state, chosen, slotKey, System.currentTimeMillis());
            String msg = "Sent " + chosen.size() + " highlight(s) to " + config.recipientEmail;
            if (postNotification) notifyResult(context, "Readwiser Digest Sent", msg);
            return new Result(true, msg, chosen.size());
        } catch (Throwable t) {
            String msg = "Email send failed: " + safeError(t);
            Log.e(Constants.TAG, msg, t);
            if (postNotification) notifyResult(context, "Readwiser Email Failed", msg);
            return new Result(false, msg, 0);
        }
    }

    public static void ensureNotificationChannel(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = context.getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(Constants.NOTIFICATION_CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        Constants.NOTIFICATION_CHANNEL_ID,
                        "Readwiser Email Digests",
                        NotificationManager.IMPORTANCE_LOW
                );
                ch.setDescription("Status updates when highlight emails are sent");
                nm.createNotificationChannel(ch);
            }
        }
    }

    public static void notifyResult(Context context, String title, String body) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            ensureNotificationChannel(context);
            NotificationCompat.Builder b = new NotificationCompat.Builder(context, Constants.NOTIFICATION_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_dialog_email)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_LOW);
            NotificationManagerCompat.from(context).notify((int) (System.currentTimeMillis() & 0x7fffffff), b.build());
        } catch (Throwable ignored) {
        }
    }

    private static String safeError(Throwable t) {
        String m = t.getMessage();
        return (m == null || m.trim().isEmpty()) ? t.getClass().getSimpleName() : m;
    }
}
