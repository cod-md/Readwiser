package com.codmd.readwiser;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Local storage helper for the Readwiser companion app (config mirror,
 * synced highlights cache, digest anti-repeat state, and status).
 */
public final class LocalStore {

    private LocalStore() {}

    public static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(Constants.LOCAL_PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static ReadwiserConfig loadConfig(Context context) {
        String json = prefs(context).getString(Constants.PREF_CONFIG_JSON, "");
        return ReadwiserConfig.fromJsonString(json);
    }

    public static void saveConfig(Context context, ReadwiserConfig config) {
        config.ensureSyncToken();
        prefs(context).edit()
                .putString(Constants.PREF_CONFIG_JSON, config.toJsonString())
                .apply();
    }

    public static HighlightSelector.DigestState loadState(Context context) {
        String json = prefs(context).getString(Constants.LOCAL_STATE_JSON, "");
        return HighlightSelector.DigestState.fromJsonString(json);
    }

    public static void saveState(Context context, HighlightSelector.DigestState state) {
        prefs(context).edit()
                .putString(Constants.LOCAL_STATE_JSON, state.toJsonString())
                .apply();
    }

    public static HighlightSelector.DigestState loadReadestState(Context context) {
        File f = new File(context.getFilesDir(), Constants.READEST_STATE_FILENAME);
        if (!f.isFile()) return new HighlightSelector.DigestState();
        try {
            return HighlightSelector.DigestState.fromJsonString(ReadestLibraryReader.readFileUtf8(f));
        } catch (IOException e) {
            return new HighlightSelector.DigestState();
        }
    }

    public static void saveReadestState(Context context, HighlightSelector.DigestState state) {
        File f = new File(context.getFilesDir(), Constants.READEST_STATE_FILENAME);
        writeAtomicUtf8(f, state.toJsonString());
    }

    public static File getSnapshotFile(Context context) {
        return new File(context.getFilesDir(), Constants.SNAPSHOT_FILENAME);
    }

    public static HighlightModels.LibrarySnapshot loadSnapshot(Context context) {
        File f = getSnapshotFile(context);
        if (!f.isFile()) {
            return new HighlightModels.LibrarySnapshot(0L, "");
        }
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return HighlightModels.LibrarySnapshot.fromJsonString(
                    new String(out.toByteArray(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return new HighlightModels.LibrarySnapshot(0L, "");
        }
    }

    public static void saveSnapshotJson(Context context, String json) {
        writeAtomicUtf8(getSnapshotFile(context), json);
        prefs(context).edit()
                .putLong(Constants.LOCAL_LAST_SYNC_TIME, System.currentTimeMillis())
                .apply();
    }

    public static void saveLastStatus(Context context, String message, long timeMs) {
        prefs(context).edit()
                .putString(Constants.LOCAL_LAST_STATUS, message == null ? "" : message)
                .putLong(Constants.LOCAL_LAST_SEND_TIME, timeMs)
                .apply();
    }

    public static String getLastStatus(Context context) {
        return prefs(context).getString(Constants.LOCAL_LAST_STATUS, "Never sent");
    }

    public static long getLastSendTime(Context context) {
        return prefs(context).getLong(Constants.LOCAL_LAST_SEND_TIME, 0L);
    }

    public static long getLastSyncTime(Context context) {
        return prefs(context).getLong(Constants.LOCAL_LAST_SYNC_TIME, 0L);
    }

    /**
     * Grants com.bilingify.readest temporary read/write URI permission to our
     * SyncProvider so Android 11+ package visibility automatically allows Readest
     * to stream its highlights snapshot to Readwiser.
     */
    public static void grantReadestProviderAccess(Context context) {
        try {
            int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
            context.grantUriPermission(Constants.TARGET_PACKAGE, Constants.SNAPSHOT_URI, flags);
            context.grantUriPermission(Constants.TARGET_PACKAGE, Constants.STATUS_URI, flags);
        } catch (Throwable t) {
            Log.w(Constants.TAG, "Could not grant URI permission to Readest: " + t.getMessage());
        }
    }

    private static void writeAtomicUtf8(File target, String content) {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.getFD().sync();
        } catch (IOException e) {
            Log.w(Constants.TAG, "Failed writing " + target.getName(), e);
            return;
        }
        if (!tmp.renameTo(target)) {
            // Fallback overwrite on filesystems that disallow atomic replace
            try (FileOutputStream fos = new FileOutputStream(target)) {
                fos.write(content.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                Log.w(Constants.TAG, "Failed replacing " + target.getName(), e);
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }
}
