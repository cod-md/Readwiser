package com.codmd.readwiser;

public final class Constants {
    public static final String TAG = "Readwiser";
    public static final String TARGET_PACKAGE = "com.bilingify.readest";
    public static final String READEST_MAIN_ACTIVITY = "com.bilingify.readest.MainActivity";

    // Stored inside Readest's own private SharedPreferences
    public static final String PREFS_NAME = "readwiser_injected_prefs";
    public static final String KEY_WORKER_URL = "worker_url";
    public static final String KEY_API_KEY = "api_key";
    public static final String KEY_AUTO_SYNC = "auto_sync";
    public static final String KEY_SHOW_FLOATING_BUTTON = "show_floating_button";
    public static final String KEY_SHOW_MENU_ENTRY = "show_menu_entry";
    public static final String KEY_LAST_SYNC_HASH = "last_sync_hash";
    public static final String KEY_LAST_SYNC_TIME = "last_sync_time";
    public static final String KEY_LAST_SYNC_STATUS = "last_sync_status";
    public static final String KEY_LAST_SYNC_OK = "last_sync_ok";
    public static final String KEY_CACHED_CLOUD_SETTINGS = "cached_cloud_settings";

    // Local Android two-way Google Drive library sync (user's own OAuth credentials)
    public static final String KEY_GD_SYNC_ENABLED = "gd_sync_enabled";
    public static final String KEY_GD_SYNC_AUTO = "gd_sync_auto";
    public static final String KEY_GD_SYNC_BOOKS = "gd_sync_books";
    public static final String KEY_GD_SYNC_FOLDER = "gd_sync_folder";
    public static final String KEY_GD_CLIENT_ID = "gd_client_id";
    public static final String KEY_GD_CLIENT_SECRET = "gd_client_secret";
    public static final String KEY_GD_REFRESH_TOKEN = "gd_refresh_token";
    public static final String KEY_GD_LAST_SYNC_TIME = "gd_last_sync_time";
    public static final String KEY_GD_LAST_SYNC_STATUS = "gd_last_sync_status";
    public static final String KEY_GD_LAST_SYNC_OK = "gd_last_sync_ok";

    public static final String JS_BRIDGE_NAME = "ReadwiserNative";
    public static final String UI_RESOURCE_PATH = "readwiser_ui.js";

    private Constants() {}
}
