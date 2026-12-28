package com.codmd.readwiser;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Authenticated streaming ContentProvider allowing the hooked Readest process
 * to push highlights snapshots of any size directly into Readwiser without
 * hitting Binder's 1 MB Intent limit.
 *
 * Protected by the per-install syncToken stored in libxposed remotePrefs
 * (readable only by Readwiser and the scoped Readest process).
 */
public class SyncProvider extends ContentProvider {

    private static final ExecutorService IO_EXEC = Executors.newSingleThreadExecutor();

    @Override
    public boolean onCreate() {
        return true;
    }

    private boolean isAuthorized(@Nullable String providedToken) {
        Context ctx = getContext();
        if (ctx == null || providedToken == null || providedToken.isEmpty()) {
            return false;
        }
        ReadwiserConfig cfg = LocalStore.loadConfig(ctx);
        if (cfg.syncToken == null || cfg.syncToken.isEmpty()) {
            return false;
        }
        return cfg.syncToken.equals(providedToken);
    }

    @Nullable
    @Override
    public ParcelFileDescriptor openFile(@NonNull Uri uri, @NonNull String mode)
            throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null) {
            throw new FileNotFoundException("Provider context unavailable");
        }
        String token = uri.getQueryParameter(Constants.QUERY_TOKEN);
        if (!isAuthorized(token)) {
            throw new SecurityException("Unauthorized Readwiser sync token");
        }

        if (!"/snapshot".equals(uri.getPath())) {
            throw new FileNotFoundException("Unknown URI: " + uri);
        }

        try {
            if (mode.contains("w")) {
                ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                ParcelFileDescriptor readEnd = pipe[0];
                ParcelFileDescriptor writeEnd = pipe[1];
                IO_EXEC.execute(() -> consumeSnapshotStream(ctx, readEnd));
                return writeEnd;
            }
            return ParcelFileDescriptor.open(
                    LocalStore.getSnapshotFile(ctx),
                    ParcelFileDescriptor.MODE_READ_ONLY
            );
        } catch (IOException e) {
            throw new FileNotFoundException("Pipe error: " + e.getMessage());
        }
    }

    @Nullable
    @Override
    public Bundle call(@NonNull String method, @Nullable String arg, @Nullable Bundle extras) {
        Context ctx = getContext();
        if (ctx == null) return null;
        String token = extras != null ? extras.getString(Constants.EXTRA_TOKEN) : null;
        if (!isAuthorized(token)) {
            throw new SecurityException("Unauthorized Readwiser call token");
        }

        Bundle out = new Bundle();
        if ("get_status".equals(method)) {
            ReadwiserConfig cfg = LocalStore.loadConfig(ctx);
            out.putString("next_trigger", ScheduleHelper.describeNextTrigger(cfg));
            out.putString("last_status", LocalStore.getLastStatus(ctx));
            out.putLong("last_send_time", LocalStore.getLastSendTime(ctx));
            out.putLong("last_sync_time", LocalStore.getLastSyncTime(ctx));
            return out;
        } else if ("report_send_status".equals(method) && extras != null) {
            String msg = extras.getString(Constants.EXTRA_STATUS_MESSAGE, "");
            LocalStore.saveLastStatus(ctx, msg, System.currentTimeMillis());
            out.putBoolean("ok", true);
            return out;
        }
        return out;
    }

    private void consumeSnapshotStream(Context ctx, ParcelFileDescriptor readEnd) {
        try (InputStream is = new ParcelFileDescriptor.AutoCloseInputStream(readEnd);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            int maxBytes = 25 * 1024 * 1024; // 25 MB safety limit
            while ((n = is.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) {
                    Log.w(Constants.TAG, "Snapshot exceeded size limit; aborting.");
                    return;
                }
                bos.write(buf, 0, n);
            }
            String json = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            HighlightModels.LibrarySnapshot snap = HighlightModels.LibrarySnapshot.fromJsonString(json);
            LocalStore.saveSnapshotJson(ctx, json);
            Log.i(Constants.TAG, "Synced " + snap.books.size() + " books, "
                    + snap.totalHighlights() + " highlights");

            // Notify companion UI if open
            Intent update = new Intent(Constants.ACTION_SYNC_COMPLETE);
            update.setPackage(Constants.MODULE_PACKAGE);
            update.putExtra(Constants.EXTRA_BOOK_COUNT, snap.books.size());
            update.putExtra(Constants.EXTRA_HIGHLIGHT_COUNT, snap.totalHighlights());
            ctx.sendBroadcast(update);
        } catch (Throwable t) {
            Log.e(Constants.TAG, "Failed to receive highlights snapshot", t);
        }
    }

    @Nullable
    @Override
    public Cursor query(@NonNull Uri uri, @Nullable String[] p, @Nullable String s,
                        @Nullable String[] sa, @Nullable String so) {
        return null;
    }

    @Nullable
    @Override
    public String getType(@NonNull Uri uri) {
        return "application/json";
    }

    @Nullable
    @Override
    public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) {
        return null;
    }

    @Override
    public int delete(@NonNull Uri uri, @Nullable String s, @Nullable String[] sa) {
        return 0;
    }

    @Override
    public int update(@NonNull Uri uri, @Nullable ContentValues values, @Nullable String s,
                      @Nullable String[] sa) {
        return 0;
    }
}
