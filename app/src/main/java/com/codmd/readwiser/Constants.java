package com.codmd.readwiser;

import android.net.Uri;

public final class Constants {
    public static final String TAG = "Readwiser";

    public static final String MODULE_PACKAGE = "com.codmd.readwiser";
    public static final String TARGET_PACKAGE = "com.bilingify.readest";

    // libxposed remote preferences
    public static final String PREFS_NAME = "mod_prefs";
    public static final String PREF_CONFIG_JSON = "readwiser_config_json";

    // Local companion app preferences (mirror + state)
    public static final String LOCAL_PREFS_NAME = "readwiser_local";
    public static final String LOCAL_STATE_JSON = "digest_state_json";
    public static final String LOCAL_LAST_STATUS = "last_send_status";
    public static final String LOCAL_LAST_SEND_TIME = "last_send_time";
    public static final String LOCAL_LAST_SYNC_TIME = "last_sync_time";

    // Cache file inside Readwiser's filesDir
    public static final String SNAPSHOT_FILENAME = "highlights_cache.json";
    public static final String READEST_STATE_FILENAME = "readwiser_state.json";

    // ContentProvider for Readest -> Readwiser streaming sync (avoids 1MB Intent limit)
    public static final String SYNC_AUTHORITY = "com.codmd.readwiser.sync";
    public static final Uri SNAPSHOT_URI = Uri.parse("content://" + SYNC_AUTHORITY + "/snapshot");
    public static final Uri STATUS_URI = Uri.parse("content://" + SYNC_AUTHORITY + "/status");
    public static final String QUERY_TOKEN = "token";

    // Broadcast actions
    public static final String ACTION_ALARM_FIRE = "com.codmd.readwiser.ACTION_ALARM_FIRE";
    public static final String ACTION_SEND_NOW = "com.codmd.readwiser.ACTION_SEND_NOW";
    public static final String ACTION_SEND_TEST = "com.codmd.readwiser.ACTION_SEND_TEST";
    public static final String ACTION_REQUEST_SYNC = "com.codmd.readwiser.ACTION_REQUEST_SYNC";
    public static final String ACTION_SYNC_COMPLETE = "com.codmd.readwiser.ACTION_SYNC_COMPLETE";

    // Intent extras
    public static final String EXTRA_SLOT_KEY = "slot_key";
    public static final String EXTRA_SCHEDULE_TIME = "schedule_time";
    public static final String EXTRA_TOKEN = "token";
    public static final String EXTRA_STATUS_MESSAGE = "status_message";
    public static final String EXTRA_STATUS_OK = "status_ok";
    public static final String EXTRA_BOOK_COUNT = "book_count";
    public static final String EXTRA_HIGHLIGHT_COUNT = "highlight_count";

    // Notification channel
    public static final String NOTIFICATION_CHANNEL_ID = "readwiser_digest";

    private Constants() {}
}
