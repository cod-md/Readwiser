package com.codmd.readwiser;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.TimeZone;

/**
 * Persists Readwiser connection and UI settings inside Readest's own private
 * SharedPreferences — zero standalone app or cross-process IPC required.
 */
public final class ReadestConfigStore {

    private ReadestConfigStore() {}

    public static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static String getWorkerUrl(Context context) {
        return normalizeBaseUrl(prefs(context).getString(Constants.KEY_WORKER_URL, ""));
    }

    public static String getApiKey(Context context) {
        String k = prefs(context).getString(Constants.KEY_API_KEY, "");
        return k == null ? "" : k.trim();
    }

    public static boolean isConfigured(Context context) {
        return !getWorkerUrl(context).isEmpty() && !getApiKey(context).isEmpty();
    }

    public static boolean isAutoSync(Context context) {
        return prefs(context).getBoolean(Constants.KEY_AUTO_SYNC, true);
    }

    public static boolean isShowFloatingButton(Context context) {
        return false;
    }

    public static boolean isShowMenuEntry(Context context) {
        return false;
    }

    public static String getLastSyncHash(Context context) {
        return prefs(context).getString(Constants.KEY_LAST_SYNC_HASH, "");
    }

    public static long getLastSyncTime(Context context) {
        return prefs(context).getLong(Constants.KEY_LAST_SYNC_TIME, 0L);
    }

    public static String getLastSyncStatus(Context context) {
        return prefs(context).getString(Constants.KEY_LAST_SYNC_STATUS, "Not synced yet");
    }

    public static boolean isLastSyncOk(Context context) {
        return prefs(context).getBoolean(Constants.KEY_LAST_SYNC_OK, false);
    }

    public static String getCachedCloudSettings(Context context) {
        return prefs(context).getString(Constants.KEY_CACHED_CLOUD_SETTINGS, "");
    }

    public static void saveLocalConfig(
            Context context,
            String workerUrl,
            String apiKey,
            boolean autoSync,
            boolean showFloatingButton,
            boolean showMenuEntry
    ) {
        SharedPreferences.Editor ed = prefs(context).edit();
        ed.putString(Constants.KEY_WORKER_URL, normalizeBaseUrl(workerUrl));
        if (apiKey != null) {
            String trimmed = apiKey.trim();
            if ("__CLEAR__".equals(trimmed)) {
                ed.putString(Constants.KEY_API_KEY, "");
            } else if (!trimmed.isEmpty() && !trimmed.startsWith("••••")) {
                ed.putString(Constants.KEY_API_KEY, trimmed);
            }
        }
        ed.putBoolean(Constants.KEY_AUTO_SYNC, autoSync);
        ed.putBoolean(Constants.KEY_SHOW_FLOATING_BUTTON, showFloatingButton);
        ed.putBoolean(Constants.KEY_SHOW_MENU_ENTRY, showMenuEntry);
        ed.apply();
    }

    public static void saveSyncResult(Context context, boolean ok, String status, String hash, long timeMs) {
        SharedPreferences.Editor ed = prefs(context).edit();
        ed.putBoolean(Constants.KEY_LAST_SYNC_OK, ok);
        ed.putString(Constants.KEY_LAST_SYNC_STATUS, status == null ? "" : status);
        ed.putLong(Constants.KEY_LAST_SYNC_TIME, timeMs);
        if (ok && hash != null) {
            ed.putString(Constants.KEY_LAST_SYNC_HASH, hash);
        }
        ed.apply();
    }

    public static void saveCachedCloudSettings(Context context, String json) {
        prefs(context).edit()
                .putString(Constants.KEY_CACHED_CLOUD_SETTINGS, json == null ? "" : json)
                .apply();
    }

    public static JSONObject buildLocalConfigJson(Context context) throws JSONException {
        JSONObject obj = new JSONObject();
        String apiKey = getApiKey(context);
        obj.put("workerUrl", getWorkerUrl(context));
        obj.put("hasApiKey", !apiKey.isEmpty());
        obj.put("apiKeyMasked", apiKey.isEmpty() ? "" : ("••••" + apiKey.substring(Math.max(0, apiKey.length() - 4))));
        obj.put("autoSync", isAutoSync(context));
        obj.put("showFloatingButton", isShowFloatingButton(context));
        obj.put("showMenuEntry", isShowMenuEntry(context));
        obj.put("lastSyncTime", getLastSyncTime(context));
        obj.put("lastSyncStatus", getLastSyncStatus(context));
        obj.put("lastSyncOk", isLastSyncOk(context));
        obj.put("configured", isConfigured(context));
        obj.put("deviceTimezone", TimeZone.getDefault().getID());
        return obj;
    }

    // ---- Local Two-Way Google Drive Library Sync ----

    public static boolean isGdSyncEnabled(Context context) {
        return prefs(context).getBoolean(Constants.KEY_GD_SYNC_ENABLED, false);
    }

    public static boolean isGdSyncAuto(Context context) {
        return prefs(context).getBoolean(Constants.KEY_GD_SYNC_AUTO, true);
    }

    public static boolean isGdSyncBooks(Context context) {
        return prefs(context).getBoolean(Constants.KEY_GD_SYNC_BOOKS, true);
    }

    public static String getGdSyncFolder(Context context) {
        String f = prefs(context).getString(Constants.KEY_GD_SYNC_FOLDER, "Readwiser Sync");
        f = f == null ? "" : f.trim();
        return f.isEmpty() ? "Readwiser Sync" : f;
    }

    public static String getGdClientId(Context context) {
        String v = prefs(context).getString(Constants.KEY_GD_CLIENT_ID, "");
        return v == null ? "" : v.trim();
    }

    public static String getGdClientSecret(Context context) {
        String v = prefs(context).getString(Constants.KEY_GD_CLIENT_SECRET, "");
        return v == null ? "" : v.trim();
    }

    public static String getGdRefreshToken(Context context) {
        String v = prefs(context).getString(Constants.KEY_GD_REFRESH_TOKEN, "");
        return v == null ? "" : v.trim();
    }

    public static boolean isGdConfigured(Context context) {
        return !getGdClientId(context).isEmpty()
                && !getGdClientSecret(context).isEmpty()
                && !getGdRefreshToken(context).isEmpty();
    }

    public static long getGdLastSyncTime(Context context) {
        return prefs(context).getLong(Constants.KEY_GD_LAST_SYNC_TIME, 0L);
    }

    public static String getGdLastSyncStatus(Context context) {
        return prefs(context).getString(Constants.KEY_GD_LAST_SYNC_STATUS, "Not synced yet");
    }

    public static boolean isGdLastSyncOk(Context context) {
        return prefs(context).getBoolean(Constants.KEY_GD_LAST_SYNC_OK, false);
    }

    public static void saveGdSyncConfig(
            Context context,
            boolean enabled,
            boolean autoSync,
            boolean syncBooks,
            String folderName,
            String clientId,
            String clientSecret,
            String refreshToken
    ) {
        SharedPreferences.Editor ed = prefs(context).edit();
        ed.putBoolean(Constants.KEY_GD_SYNC_ENABLED, enabled);
        ed.putBoolean(Constants.KEY_GD_SYNC_AUTO, autoSync);
        ed.putBoolean(Constants.KEY_GD_SYNC_BOOKS, syncBooks);
        String cleanFolder = folderName == null ? "" : folderName.trim();
        ed.putString(Constants.KEY_GD_SYNC_FOLDER, cleanFolder.isEmpty() ? "Readwiser Sync" : cleanFolder);
        if (clientId != null) {
            ed.putString(Constants.KEY_GD_CLIENT_ID, clientId.trim());
        }
        applySecret(ed, Constants.KEY_GD_CLIENT_SECRET, clientSecret);
        applySecret(ed, Constants.KEY_GD_REFRESH_TOKEN, refreshToken);
        ed.apply();
    }

    public static void saveGdRefreshToken(Context context, String refreshToken) {
        if (refreshToken == null || refreshToken.trim().isEmpty()) return;
        prefs(context).edit()
                .putString(Constants.KEY_GD_REFRESH_TOKEN, refreshToken.trim())
                .apply();
    }

    public static void saveGdSyncResult(Context context, boolean ok, String status, long timeMs) {
        prefs(context).edit()
                .putBoolean(Constants.KEY_GD_LAST_SYNC_OK, ok)
                .putString(Constants.KEY_GD_LAST_SYNC_STATUS, status == null ? "" : status)
                .putLong(Constants.KEY_GD_LAST_SYNC_TIME, timeMs)
                .apply();
    }

    private static void applySecret(SharedPreferences.Editor ed, String key, String raw) {
        if (raw == null) return;
        String trimmed = raw.trim();
        if ("__CLEAR__".equals(trimmed)) {
            ed.putString(key, "");
        } else if (!trimmed.isEmpty() && !trimmed.startsWith("••••")) {
            ed.putString(key, trimmed);
        }
    }

    private static String mask(String val) {
        if (val == null || val.isEmpty()) return "";
        return "••••" + val.substring(Math.max(0, val.length() - 4));
    }

    public static JSONObject buildGdSyncConfigJson(Context context) throws JSONException {
        JSONObject obj = new JSONObject();
        String secret = getGdClientSecret(context);
        String refresh = getGdRefreshToken(context);
        obj.put("enabled", isGdSyncEnabled(context));
        obj.put("autoSync", isGdSyncAuto(context));
        obj.put("syncBooks", isGdSyncBooks(context));
        obj.put("folderName", getGdSyncFolder(context));
        obj.put("clientId", getGdClientId(context));
        obj.put("hasClientSecret", !secret.isEmpty());
        obj.put("clientSecretMasked", mask(secret));
        obj.put("hasRefreshToken", !refresh.isEmpty());
        obj.put("refreshTokenMasked", mask(refresh));
        obj.put("configured", isGdConfigured(context));
        obj.put("lastSyncTime", getGdLastSyncTime(context));
        obj.put("lastSyncStatus", getGdLastSyncStatus(context));
        obj.put("lastSyncOk", isGdLastSyncOk(context));
        return obj;
    }

    public static String normalizeBaseUrl(String raw) {
        if (raw == null) return "";
        String url = raw.trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }
}
