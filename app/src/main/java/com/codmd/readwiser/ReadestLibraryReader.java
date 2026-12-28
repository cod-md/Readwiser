package com.codmd.readwiser;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;

/**
 * Reads Readest's local library.json and per-book config.json files directly
 * from inside the hooked com.bilingify.readest process.
 *
 * Matches Readest's Android Tauri AppData layout:
 *   <dataDir>/Readest/Books/library.json
 *   <dataDir>/Readest/Books/<bookHash>/config.json
 */
public final class ReadestLibraryReader {

    private static final Set<String> SUPPORTED_NOTE_TYPES = new HashSet<>(
            Arrays.asList("annotation", "excerpt", "bookmark", "notebook")
    );

    private ReadestLibraryReader() {}

    public static File resolveBooksDir(Context context) {
        if (context == null) return null;

        // 1. Check customRootDir in Readest's settings.json if present
        File[] settingsCandidates = new File[]{
                new File(context.getApplicationInfo().dataDir, "settings.json"),
                new File(context.getFilesDir(), "settings.json"),
                new File(context.getApplicationInfo().dataDir, "config/settings.json")
        };
        for (File sf : settingsCandidates) {
            if (sf.isFile()) {
                try {
                    JSONObject s = new JSONObject(readFileUtf8(sf));
                    String customRoot = s.optString("customRootDir", "").trim();
                    if (!customRoot.isEmpty() && !customRoot.startsWith("content://")) {
                        File dir = new File(customRoot, "Readest/Books");
                        if (dir.isDirectory() && new File(dir, "library.json").isFile()) {
                            return dir;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        // 2. Default Android Tauri BaseDirectory.AppData path (see Readest MediaPlaybackService)
        File[] candidates = new File[]{
                new File(context.getApplicationInfo().dataDir, "Readest/Books"),
                new File(context.getFilesDir(), "Readest/Books"),
                new File(context.getApplicationInfo().dataDir, "files/Readest/Books")
        };
        for (File dir : candidates) {
            if (dir.isDirectory() && new File(dir, "library.json").isFile()) {
                return dir;
            }
        }
        return candidates[0];
    }

    public static HighlightModels.LibrarySnapshot readLibrary(Context context) {
        File booksDir = resolveBooksDir(context);
        return readLibraryFromDir(booksDir);
    }

    public static HighlightModels.LibrarySnapshot readLibraryFromDir(File booksDir) {
        String source = booksDir != null ? booksDir.getAbsolutePath() : "";
        HighlightModels.LibrarySnapshot snapshot =
                new HighlightModels.LibrarySnapshot(System.currentTimeMillis(), source);

        if (booksDir == null || !booksDir.isDirectory()) {
            return snapshot;
        }

        File libraryFile = new File(booksDir, "library.json");
        if (!libraryFile.isFile()) {
            return snapshot;
        }

        JSONArray booksArr;
        try {
            String raw = readFileUtf8(libraryFile);
            booksArr = new JSONArray(raw);
        } catch (IOException | JSONException e) {
            return snapshot;
        }

        for (int i = 0; i < booksArr.length(); i++) {
            JSONObject bookObj = booksArr.optJSONObject(i);
            if (bookObj == null) continue;

            // Skip soft-deleted books (tombstones)
            if (isDeleted(bookObj)) continue;

            String hash = bookObj.optString("hash", "").trim();
            if (hash.isEmpty()) continue;

            String title = bookObj.optString("title", "").trim();
            if (title.isEmpty()) {
                title = bookObj.optString("sourceTitle", "Untitled Book").trim();
            }
            String author = bookObj.optString("author", "").trim();

            HighlightModels.BookInfo bookInfo = new HighlightModels.BookInfo(hash, title, author);

            File configFile = new File(new File(booksDir, hash), "config.json");
            if (configFile.isFile()) {
                readBookNotes(configFile, bookInfo);
            }

            snapshot.books.add(bookInfo);
        }

        snapshot.books.sort(Comparator.comparing(
                b -> b.title.toLowerCase(java.util.Locale.ROOT)
        ));
        return snapshot;
    }

    private static void readBookNotes(File configFile, HighlightModels.BookInfo bookInfo) {
        try {
            String raw = readFileUtf8(configFile);
            JSONObject cfg = new JSONObject(raw);
            JSONArray notes = cfg.optJSONArray("booknotes");
            if (notes == null) return;

            for (int i = 0; i < notes.length(); i++) {
                JSONObject n = notes.optJSONObject(i);
                if (n == null) continue;
                if (isDeleted(n)) continue;

                String type = n.optString("type", "").trim();
                if (!SUPPORTED_NOTE_TYPES.contains(type)) {
                    // Skip "ink" stroke blobs and internal "form" entries
                    continue;
                }

                String id = n.optString("id", "").trim();
                if (id.isEmpty()) continue;

                String text = n.optString("text", "");
                String note = n.optString("note", "");
                if (text.trim().isEmpty() && note.trim().isEmpty() && !"bookmark".equals(type)) {
                    continue;
                }

                int page = n.has("page") && !n.isNull("page") ? n.optInt("page", -1) : -1;
                bookInfo.highlights.add(new HighlightModels.HighlightItem(
                        bookInfo.hash,
                        bookInfo.title,
                        bookInfo.author,
                        id,
                        type,
                        text,
                        note,
                        n.optString("color", ""),
                        n.optString("style", ""),
                        page,
                        n.optString("cfi", ""),
                        n.optLong("createdAt", 0L),
                        n.optLong("updatedAt", 0L)
                ));
            }
        } catch (IOException | JSONException ignored) {
        }
    }

    private static boolean isDeleted(JSONObject obj) {
        if (!obj.has("deletedAt") || obj.isNull("deletedAt")) {
            return false;
        }
        return obj.optLong("deletedAt", 0L) > 0L;
    }

    public static String computeFingerprint(HighlightModels.LibrarySnapshot snapshot) {
        if (snapshot == null) return "";
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            for (HighlightModels.BookInfo b : snapshot.books) {
                md.update(b.hash.getBytes(StandardCharsets.UTF_8));
                md.update((byte) '|');
                md.update(b.title.getBytes(StandardCharsets.UTF_8));
                md.update((byte) '|');
                md.update(b.author.getBytes(StandardCharsets.UTF_8));
                md.update((byte) '\n');
                for (HighlightModels.HighlightItem h : b.highlights) {
                    md.update(h.id.getBytes(StandardCharsets.UTF_8));
                    md.update((byte) ':');
                    md.update(h.type.getBytes(StandardCharsets.UTF_8));
                    md.update((byte) ':');
                    md.update(h.text.getBytes(StandardCharsets.UTF_8));
                    md.update((byte) ':');
                    md.update(h.note.getBytes(StandardCharsets.UTF_8));
                    md.update((byte) ':');
                    md.update(h.color.getBytes(StandardCharsets.UTF_8));
                    md.update((byte) ':');
                    md.update(String.valueOf(h.page).getBytes(StandardCharsets.UTF_8));
                    md.update((byte) ':');
                    md.update(String.valueOf(h.updatedAt).getBytes(StandardCharsets.UTF_8));
                    md.update((byte) '\n');
                }
            }
            byte[] digest = md.digest();
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte x : digest) {
                hex.append(String.format(java.util.Locale.ROOT, "%02x", x & 0xff));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            return String.valueOf(snapshot.toJsonString().hashCode());
        }
    }

    public static String readFileUtf8(File file) throws IOException {
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
