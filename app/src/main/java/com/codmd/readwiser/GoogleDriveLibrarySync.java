package com.codmd.readwiser;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Clean-room, zero-dependency two-way Google Drive sync for Readest's local
 * library directory (<dataDir>/Readest/Books/).
 *
 * Uses the user's OWN Google Cloud OAuth credentials (drive.file scope) stored
 * locally in SharedPreferences — completely independent of Readest's official
 * OAuth client, servers, and subscription checks.
 *
 * Drive layout:
 *   <folderName>/ (default: "Readwiser Sync")
 *     ├── library.json
 *     └── books/
 *         └── <bookHash>/
 *             ├── config.json
 *             ├── cover.png
 *             └── <bookFile>.epub / .pdf / ...
 */
public final class GoogleDriveLibrarySync {

    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String FILES_URL = "https://www.googleapis.com/drive/v3/files";
    private static final String UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files";
    private static final String FOLDER_MIME = "application/vnd.google-apps.folder";
    private static final String BOUNDARY = "readwiser_sync_mp_9c4e2b11";
    private static final long MULTIPART_MAX_BYTES = 5L * 1024L * 1024L;
    private static final long AUTO_SYNC_MIN_INTERVAL_MS = 120_000L;
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 60_000;
    private static final int MAX_RETRIES = 3;

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    private GoogleDriveLibrarySync() {}

    public static final class MergeResult {
        public final String mergedJson;
        public final boolean localChanged;
        public final boolean remoteChanged;

        public MergeResult(String mergedJson, boolean localChanged, boolean remoteChanged) {
            this.mergedJson = mergedJson;
            this.localChanged = localChanged;
            this.remoteChanged = remoteChanged;
        }
    }

    private static final class DriveFile {
        final String id;
        final String name;
        final String mimeType;
        final long size;
        final String md5Checksum;

        DriveFile(String id, String name, String mimeType, long size, String md5Checksum) {
            this.id = id;
            this.name = name;
            this.mimeType = mimeType;
            this.size = size;
            this.md5Checksum = md5Checksum == null ? "" : md5Checksum;
        }

        boolean isFolder() {
            return FOLDER_MIME.equals(mimeType);
        }
    }

    private static final class HttpResult {
        final int code;
        final String body;
        final String location;
        final String retryAfter;

        HttpResult(int code, String body, String location, String retryAfter) {
            this.code = code;
            this.body = body == null ? "" : body;
            this.location = location;
            this.retryAfter = retryAfter;
        }
    }

    public static String escapeDriveQuery(String val) {
        if (val == null) return "";
        return val.replace("\\", "\\\\").replace("'", "\\'");
    }

    public static boolean isSafeName(String name) {
        if (name == null || name.isEmpty()) return false;
        if (".".equals(name) || "..".equals(name)) return false;
        return name.indexOf('/') == -1 && name.indexOf('\\') == -1 && name.indexOf('\0') == -1;
    }

    private static long recordTimestamp(JSONObject obj) {
        if (obj == null) return 0L;
        long t = 0L;
        t = Math.max(t, obj.optLong("updatedAt", 0L));
        t = Math.max(t, obj.optLong("deletedAt", 0L));
        t = Math.max(t, obj.optLong("lastUpdated", 0L));
        t = Math.max(t, obj.optLong("createdAt", 0L));
        return t;
    }

    /**
     * Merges local and remote library.json arrays by book hash using last-write-wins
     * on max(updatedAt, deletedAt, lastUpdated, createdAt).
     */
    public static MergeResult mergeLibraryJson(String localRaw, String remoteRaw) throws JSONException {
        JSONArray localArr = parseJsonArraySafe(localRaw);
        JSONArray remoteArr = parseJsonArraySafe(remoteRaw);

        Map<String, JSONObject> localMap = indexByField(localArr, "hash");
        Map<String, JSONObject> remoteMap = indexByField(remoteArr, "hash");

        LinkedHashMap<String, JSONObject> merged = new LinkedHashMap<>();
        Set<String> allHashes = new HashSet<>();
        allHashes.addAll(localMap.keySet());
        allHashes.addAll(remoteMap.keySet());

        List<String> sortedHashes = new ArrayList<>(allHashes);
        sortedHashes.sort(String::compareTo);

        boolean localChanged = false;
        boolean remoteChanged = false;

        for (String hash : sortedHashes) {
            JSONObject l = localMap.get(hash);
            JSONObject r = remoteMap.get(hash);
            if (l != null && r == null) {
                merged.put(hash, l);
                remoteChanged = true;
            } else if (l == null && r != null) {
                merged.put(hash, r);
                localChanged = true;
            } else if (l != null && r != null) {
                long lt = recordTimestamp(l);
                long rt = recordTimestamp(r);
                if (rt > lt) {
                    merged.put(hash, r);
                    if (!jsonEquals(l, r)) localChanged = true;
                } else if (lt > rt) {
                    merged.put(hash, l);
                    if (!jsonEquals(l, r)) remoteChanged = true;
                } else {
                    merged.put(hash, l);
                    if (!jsonEquals(l, r)) {
                        remoteChanged = true;
                    }
                }
            }
        }

        JSONArray out = new JSONArray();
        for (JSONObject obj : merged.values()) {
            out.put(obj);
        }
        return new MergeResult(out.toString(2), localChanged, remoteChanged);
    }

    /**
     * Merges local and remote per-book config.json objects:
     *   - Uses the newer side as the base for reading progress/settings.
     *   - Union-merges the `booknotes` array by `id`, choosing the newer record
     *     per note so highlights/bookmarks/notes from either device are never lost.
     */
    public static MergeResult mergeConfigJson(String localRaw, String remoteRaw) throws JSONException {
        JSONObject localObj = parseJsonObjectSafe(localRaw);
        JSONObject remoteObj = parseJsonObjectSafe(remoteRaw);

        long lt = recordTimestamp(localObj);
        long rt = recordTimestamp(remoteObj);
        boolean remoteBaseNewer = rt > lt;

        JSONObject base = new JSONObject((remoteBaseNewer ? remoteObj : localObj).toString());

        JSONArray localNotes = localObj.optJSONArray("booknotes");
        JSONArray remoteNotes = remoteObj.optJSONArray("booknotes");
        if (localNotes == null) localNotes = new JSONArray();
        if (remoteNotes == null) remoteNotes = new JSONArray();

        Map<String, JSONObject> localNoteMap = indexByField(localNotes, "id");
        Map<String, JSONObject> remoteNoteMap = indexByField(remoteNotes, "id");

        List<String> noteIds = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String id : localNoteMap.keySet()) {
            if (seen.add(id)) noteIds.add(id);
        }
        for (String id : remoteNoteMap.keySet()) {
            if (seen.add(id)) noteIds.add(id);
        }

        boolean notesLocalChanged = false;
        boolean notesRemoteChanged = false;
        JSONArray mergedNotes = new JSONArray();

        for (String id : noteIds) {
            JSONObject ln = localNoteMap.get(id);
            JSONObject rn = remoteNoteMap.get(id);
            if (ln != null && rn == null) {
                mergedNotes.put(ln);
                notesRemoteChanged = true;
            } else if (ln == null && rn != null) {
                mergedNotes.put(rn);
                notesLocalChanged = true;
            } else if (ln != null && rn != null) {
                long lnt = recordTimestamp(ln);
                long rnt = recordTimestamp(rn);
                if (rnt > lnt) {
                    mergedNotes.put(rn);
                    if (!jsonEquals(ln, rn)) notesLocalChanged = true;
                } else if (lnt > rnt) {
                    mergedNotes.put(ln);
                    if (!jsonEquals(ln, rn)) notesRemoteChanged = true;
                } else {
                    mergedNotes.put(ln);
                    if (!jsonEquals(ln, rn)) notesRemoteChanged = true;
                }
            }
        }

        if (mergedNotes.length() > 0 || base.has("booknotes")) {
            base.put("booknotes", mergedNotes);
        }

        boolean localChanged = !jsonEquals(base, localObj);
        boolean remoteChanged = !jsonEquals(base, remoteObj);

        return new MergeResult(base.toString(2), localChanged, remoteChanged);
    }

    public static String exchangeAuthCode(
            String clientId,
            String clientSecret,
            String code,
            String redirectUri
    ) throws IOException, JSONException {
        String redir = (redirectUri == null || redirectUri.trim().isEmpty())
                ? "https://developers.google.com/oauthplayground"
                : redirectUri.trim();
        String form = "client_id=" + urlEnc(clientId.trim())
                + "&client_secret=" + urlEnc(clientSecret.trim())
                + "&code=" + urlEnc(code.trim())
                + "&redirect_uri=" + urlEnc(redir)
                + "&grant_type=authorization_code";
        HttpResult res = sendRaw("POST", TOKEN_URL, null,
                "application/x-www-form-urlencoded", form.getBytes(StandardCharsets.UTF_8));
        JSONObject obj = res.body.isEmpty() ? new JSONObject() : new JSONObject(res.body);
        if (res.code < 200 || res.code >= 300 || obj.optString("refresh_token", "").isEmpty()) {
            String detail = obj.optString("error_description",
                    obj.optString("error", "HTTP " + res.code + " (ensure access_type=offline&prompt=consent)"));
            throw new IOException("Google OAuth code exchange failed: " + detail);
        }
        return obj.getString("refresh_token");
    }

    public static JSONObject sync(Context context, boolean force) {
        JSONObject out = new JSONObject();
        try {
            if (!force && (!ReadestConfigStore.isGdSyncEnabled(context) || !ReadestConfigStore.isGdSyncAuto(context))) {
                return out.put("ok", true).put("skipped", true).put("message", "Drive auto-sync disabled.");
            }
            if (!ReadestConfigStore.isGdConfigured(context)) {
                return errorJson("Configure your Google OAuth Client ID, Client Secret, and Refresh Token first.");
            }
            long now = System.currentTimeMillis();
            if (!force && (now - ReadestConfigStore.getGdLastSyncTime(context)) < AUTO_SYNC_MIN_INTERVAL_MS) {
                return out.put("ok", true).put("skipped", true).put("message", "Recently synced.");
            }
            if (!RUNNING.compareAndSet(false, true)) {
                return out.put("ok", true).put("skipped", true).put("message", "Drive sync already running.");
            }

            try {
                File booksDir = ReadestLibraryReader.resolveBooksDir(context);
                if (booksDir == null) {
                    throw new IOException("Could not locate Readest/Books directory.");
                }
                if (!booksDir.isDirectory() && !booksDir.mkdirs()) {
                    throw new IOException("Could not create Readest/Books directory.");
                }

                String clientId = ReadestConfigStore.getGdClientId(context);
                String clientSecret = ReadestConfigStore.getGdClientSecret(context);
                String refreshToken = ReadestConfigStore.getGdRefreshToken(context);
                String folderName = ReadestConfigStore.getGdSyncFolder(context);
                boolean syncBooks = ReadestConfigStore.isGdSyncBooks(context);

                String accessToken = refreshAccessToken(clientId, clientSecret, refreshToken);
                DriveFile rootFolder = findOrCreateFolder(accessToken, "root", folderName);
                DriveFile booksFolder = findOrCreateFolder(accessToken, rootFolder.id, "books");

                int configsPushed = 0;
                int configsPulled = 0;
                int filesPushed = 0;
                int filesPulled = 0;
                boolean libraryPushed = false;
                boolean libraryPulled = false;

                // 1. Merge library.json
                File localLibraryFile = new File(booksDir, "library.json");
                DriveFile remoteLibraryFile = findChild(accessToken, rootFolder.id, "library.json", false);

                String localLibRaw = localLibraryFile.isFile() ? readUtf8(localLibraryFile) : "";
                String remoteLibRaw = remoteLibraryFile != null ? downloadUtf8(accessToken, remoteLibraryFile.id) : "";

                if (!localLibRaw.isEmpty() || !remoteLibRaw.isEmpty()) {
                    if (localLibRaw.isEmpty() && !remoteLibRaw.isEmpty()) {
                        writeAtomicUtf8(localLibraryFile, remoteLibRaw);
                        libraryPulled = true;
                    } else if (!localLibRaw.isEmpty() && remoteLibRaw.isEmpty()) {
                        uploadFile(accessToken, rootFolder.id, remoteLibraryFile, "library.json",
                                "application/json", localLibraryFile);
                        libraryPushed = true;
                    } else {
                        MergeResult mr = mergeLibraryJson(localLibRaw, remoteLibRaw);
                        if (mr.localChanged) {
                            writeAtomicUtf8(localLibraryFile, mr.mergedJson);
                            libraryPulled = true;
                        }
                        if (mr.remoteChanged) {
                            uploadString(accessToken, rootFolder.id, remoteLibraryFile, "library.json",
                                    "application/json", mr.mergedJson);
                            libraryPushed = true;
                        }
                    }
                }

                // 2. Collect all book hashes from merged library.json + local dirs + remote folders
                Set<String> hashes = new HashSet<>();
                if (localLibraryFile.isFile()) {
                    JSONArray arr = parseJsonArraySafe(readUtf8(localLibraryFile));
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject b = arr.optJSONObject(i);
                        if (b == null) continue;
                        if (b.optLong("deletedAt", 0L) > 0L) continue;
                        String h = b.optString("hash", "").trim();
                        if (isSafeName(h)) hashes.add(h);
                    }
                }
                File[] localDirs = booksDir.listFiles(File::isDirectory);
                if (localDirs != null) {
                    for (File d : localDirs) {
                        if (isSafeName(d.getName())) hashes.add(d.getName());
                    }
                }
                Map<String, DriveFile> remoteBookFolders = listChildrenMap(accessToken, booksFolder.id);
                for (DriveFile df : remoteBookFolders.values()) {
                    if (df.isFolder() && isSafeName(df.name)) hashes.add(df.name);
                }

                List<String> sortedHashes = new ArrayList<>(hashes);
                sortedHashes.sort(String::compareTo);

                for (String hash : sortedHashes) {
                    File localBookDir = new File(booksDir, hash);
                    DriveFile remoteBookFolder = remoteBookFolders.get(hash);
                    boolean hasLocalFiles = localBookDir.isDirectory() && hasSyncableLocalFile(localBookDir);
                    if (!hasLocalFiles && remoteBookFolder == null) {
                        continue;
                    }
                    if (!localBookDir.isDirectory() && !localBookDir.mkdirs()) {
                        continue;
                    }
                    if (remoteBookFolder == null) {
                        remoteBookFolder = findOrCreateFolder(accessToken, booksFolder.id, hash);
                    }
                    Map<String, DriveFile> remoteChildren = listChildrenMap(accessToken, remoteBookFolder.id);

                    // 2a. Merge config.json (progress + booknotes)
                    File localCfg = new File(localBookDir, "config.json");
                    DriveFile remoteCfg = remoteChildren.get("config.json");
                    String localCfgRaw = localCfg.isFile() ? readUtf8(localCfg) : "";
                    String remoteCfgRaw = (remoteCfg != null && !remoteCfg.isFolder())
                            ? downloadUtf8(accessToken, remoteCfg.id) : "";

                    if (!localCfgRaw.isEmpty() || !remoteCfgRaw.isEmpty()) {
                        if (localCfgRaw.isEmpty()) {
                            writeAtomicUtf8(localCfg, remoteCfgRaw);
                            configsPulled++;
                        } else if (remoteCfgRaw.isEmpty()) {
                            uploadString(accessToken, remoteBookFolder.id, remoteCfg, "config.json",
                                    "application/json", localCfgRaw);
                            configsPushed++;
                        } else {
                            MergeResult mr = mergeConfigJson(localCfgRaw, remoteCfgRaw);
                            if (mr.localChanged) {
                                writeAtomicUtf8(localCfg, mr.mergedJson);
                                configsPulled++;
                            }
                            if (mr.remoteChanged) {
                                uploadString(accessToken, remoteBookFolder.id, remoteCfg, "config.json",
                                        "application/json", mr.mergedJson);
                                configsPushed++;
                            }
                        }
                    }

                    // 2b. Sync cover.png & optionally book files
                    Set<String> localNames = new HashSet<>();
                    File[] localFiles = localBookDir.listFiles(File::isFile);
                    if (localFiles != null) {
                        for (File f : localFiles) {
                            String name = f.getName();
                            if (!shouldSyncAsset(name, syncBooks)) continue;
                            localNames.add(name);
                            DriveFile rf = remoteChildren.get(name);
                            if (rf == null || !matchesLocal(f, rf)) {
                                String mime = guessMime(name);
                                uploadFile(accessToken, remoteBookFolder.id, rf, name, mime, f);
                                filesPushed++;
                            }
                        }
                    }
                    for (DriveFile rf : remoteChildren.values()) {
                        if (rf.isFolder() || !isSafeName(rf.name)) continue;
                        if (!shouldSyncAsset(rf.name, syncBooks)) continue;
                        if (!localNames.contains(rf.name)) {
                            File target = new File(localBookDir, rf.name);
                            downloadFileAtomic(accessToken, rf.id, target);
                            filesPulled++;
                        }
                    }
                }

                boolean needsReload = libraryPulled || configsPulled > 0 || filesPulled > 0;
                String summary = String.format(
                        Locale.US,
                        "Synced %d book(s) · ↑ %d cfg / %d file(s)%s · ↓ %d cfg / %d file(s)%s",
                        sortedHashes.size(),
                        configsPushed, filesPushed, libraryPushed ? " +lib" : "",
                        configsPulled, filesPulled, libraryPulled ? " +lib" : ""
                );
                if (needsReload) {
                    summary += " (reopen Readest to refresh view)";
                }

                long doneMs = System.currentTimeMillis();
                ReadestConfigStore.saveGdSyncResult(context, true, summary, doneMs);

                out.put("ok", true);
                out.put("message", summary);
                out.put("needsReload", needsReload);
                out.put("booksChecked", sortedHashes.size());
                out.put("configsPushed", configsPushed);
                out.put("configsPulled", configsPulled);
                out.put("filesPushed", filesPushed);
                out.put("filesPulled", filesPulled);
                out.put("libraryPushed", libraryPushed);
                out.put("libraryPulled", libraryPulled);
                out.put("gdSync", ReadestConfigStore.buildGdSyncConfigJson(context));
                return out;
            } finally {
                RUNNING.set(false);
            }
        } catch (Throwable t) {
            String msg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            ReadestConfigStore.saveGdSyncResult(context, false, msg, System.currentTimeMillis());
            JSONObject err = errorJson(msg);
            try {
                err.put("gdSync", ReadestConfigStore.buildGdSyncConfigJson(context));
            } catch (JSONException ignored) {
            }
            return err;
        }
    }

    private static boolean hasSyncableLocalFile(File dir) {
        File[] files = dir.listFiles(File::isFile);
        if (files == null) return false;
        for (File f : files) {
            if (!f.getName().endsWith(".rwtmp")) return true;
        }
        return false;
    }

    private static boolean shouldSyncAsset(String name, boolean syncBooks) {
        if (!isSafeName(name)) return false;
        if ("config.json".equals(name)) return false; // merged separately
        if (name.endsWith(".rwtmp") || name.endsWith(".tmp")) return false;
        if ("cover.png".equalsIgnoreCase(name) || "cover.jpg".equalsIgnoreCase(name) || "cover.jpeg".equalsIgnoreCase(name)) {
            return true;
        }
        return syncBooks;
    }

    private static boolean matchesLocal(File local, DriveFile remote) {
        if (remote.size > 0 && local.length() != remote.size) return false;
        if (!remote.md5Checksum.isEmpty()) {
            String localMd5 = computeMd5Hex(local);
            return !localMd5.isEmpty() && localMd5.equalsIgnoreCase(remote.md5Checksum);
        }
        return remote.size == local.length();
    }

    private static String computeMd5Hex(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] buf = new byte[65536];
            int n;
            while ((n = fis.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format(Locale.US, "%02x", b));
            }
            return sb.toString();
        } catch (Throwable e) {
            return "";
        }
    }

    private static String guessMime(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".epub")) return "application/epub+zip";
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".txt")) return "text/plain";
        if (lower.endsWith(".md")) return "text/markdown";
        return "application/octet-stream";
    }

    private static String refreshAccessToken(String clientId, String clientSecret, String refreshToken)
            throws IOException, JSONException {
        String form = "client_id=" + urlEnc(clientId)
                + "&client_secret=" + urlEnc(clientSecret)
                + "&refresh_token=" + urlEnc(refreshToken)
                + "&grant_type=refresh_token";
        HttpResult res = sendRaw("POST", TOKEN_URL, null,
                "application/x-www-form-urlencoded", form.getBytes(StandardCharsets.UTF_8));
        JSONObject obj = res.body.isEmpty() ? new JSONObject() : new JSONObject(res.body);
        String token = obj.optString("access_token", "");
        if (res.code < 200 || res.code >= 300 || token.isEmpty()) {
            String detail = obj.optString("error_description", obj.optString("error", "HTTP " + res.code));
            throw new IOException("Google OAuth token refresh failed: " + detail);
        }
        return token;
    }

    private static DriveFile findOrCreateFolder(String token, String parentId, String name)
            throws IOException, JSONException {
        DriveFile existing = findChild(token, parentId, name, true);
        if (existing != null) return existing;

        JSONObject meta = new JSONObject();
        meta.put("name", name);
        meta.put("mimeType", FOLDER_MIME);
        meta.put("parents", new JSONArray().put(parentId));

        HttpResult res = sendWithRetry("POST", FILES_URL, token,
                "application/json; charset=UTF-8", meta.toString().getBytes(StandardCharsets.UTF_8));
        if (res.code < 200 || res.code >= 300) {
            throw new IOException("Failed creating Drive folder '" + name + "': " + extractDriveError(res));
        }
        JSONObject obj = new JSONObject(res.body);
        return new DriveFile(obj.getString("id"), name, FOLDER_MIME, 0L, "");
    }

    private static DriveFile findChild(String token, String parentId, String name, boolean folderOnly)
            throws IOException, JSONException {
        String q = "name = '" + escapeDriveQuery(name) + "' and '" + escapeDriveQuery(parentId)
                + "' in parents and trashed = false";
        if (folderOnly) {
            q += " and mimeType = '" + FOLDER_MIME + "'";
        }
        String url = FILES_URL + "?q=" + urlEnc(q)
                + "&fields=" + urlEnc("files(id,name,mimeType,size,md5Checksum)")
                + "&pageSize=5";
        HttpResult res = sendWithRetry("GET", url, token, null, null);
        if (res.code < 200 || res.code >= 300) {
            throw new IOException("Drive lookup failed: " + extractDriveError(res));
        }
        JSONArray files = new JSONObject(res.body).optJSONArray("files");
        if (files == null || files.length() == 0) return null;
        return parseDriveFile(files.getJSONObject(0));
    }

    private static Map<String, DriveFile> listChildrenMap(String token, String parentId)
            throws IOException, JSONException {
        Map<String, DriveFile> map = new HashMap<>();
        String pageToken = null;
        String q = "'" + escapeDriveQuery(parentId) + "' in parents and trashed = false";
        do {
            String url = FILES_URL + "?q=" + urlEnc(q)
                    + "&fields=" + urlEnc("nextPageToken,files(id,name,mimeType,size,md5Checksum)")
                    + "&pageSize=100";
            if (pageToken != null && !pageToken.isEmpty()) {
                url += "&pageToken=" + urlEnc(pageToken);
            }
            HttpResult res = sendWithRetry("GET", url, token, null, null);
            if (res.code < 200 || res.code >= 300) {
                throw new IOException("Drive list failed: " + extractDriveError(res));
            }
            JSONObject obj = new JSONObject(res.body);
            JSONArray files = obj.optJSONArray("files");
            if (files != null) {
                for (int i = 0; i < files.length(); i++) {
                    DriveFile df = parseDriveFile(files.getJSONObject(i));
                    if (!map.containsKey(df.name)) {
                        map.put(df.name, df);
                    }
                }
            }
            pageToken = obj.optString("nextPageToken", "");
        } while (!pageToken.isEmpty());
        return map;
    }

    private static DriveFile parseDriveFile(JSONObject f) throws JSONException {
        return new DriveFile(
                f.getString("id"),
                f.optString("name", ""),
                f.optString("mimeType", ""),
                f.optLong("size", 0L),
                f.optString("md5Checksum", "")
        );
    }

    private static void uploadString(
            String token,
            String parentId,
            DriveFile existing,
            String filename,
            String mimeType,
            String content
    ) throws IOException, JSONException {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        uploadMultipart(token, parentId, existing, filename, mimeType, bytes);
    }

    private static void uploadFile(
            String token,
            String parentId,
            DriveFile existing,
            String filename,
            String mimeType,
            File file
    ) throws IOException, JSONException {
        if (file.length() <= MULTIPART_MAX_BYTES) {
            uploadMultipart(token, parentId, existing, filename, mimeType, readAllBytes(file));
        } else {
            uploadResumable(token, parentId, existing, filename, mimeType, file);
        }
    }

    private static void uploadMultipart(
            String token,
            String parentId,
            DriveFile existing,
            String filename,
            String mimeType,
            byte[] data
    ) throws IOException, JSONException {
        JSONObject meta = new JSONObject();
        meta.put("name", filename);
        meta.put("mimeType", mimeType);
        if (existing == null) {
            meta.put("parents", new JSONArray().put(parentId));
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream(data.length + 512);
        baos.write(("--" + BOUNDARY + "\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        baos.write(meta.toString().getBytes(StandardCharsets.UTF_8));
        baos.write(("\r\n--" + BOUNDARY + "\r\nContent-Type: " + mimeType + "\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        baos.write(data);
        baos.write(("\r\n--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.UTF_8));

        String url = existing != null
                ? (UPLOAD_URL + "/" + urlEnc(existing.id) + "?uploadType=multipart")
                : (UPLOAD_URL + "?uploadType=multipart");
        String method = existing != null ? "PATCH" : "POST";

        HttpResult res = sendWithRetry(method, url, token,
                "multipart/related; boundary=" + BOUNDARY, baos.toByteArray());
        if (res.code < 200 || res.code >= 300) {
            throw new IOException("Upload failed for " + filename + ": " + extractDriveError(res));
        }
    }

    private static void uploadResumable(
            String token,
            String parentId,
            DriveFile existing,
            String filename,
            String mimeType,
            File file
    ) throws IOException, JSONException {
        JSONObject meta = new JSONObject();
        meta.put("name", filename);
        meta.put("mimeType", mimeType);
        if (existing == null) {
            meta.put("parents", new JSONArray().put(parentId));
        }

        String initUrl = existing != null
                ? (UPLOAD_URL + "/" + urlEnc(existing.id) + "?uploadType=resumable")
                : (UPLOAD_URL + "?uploadType=resumable");
        String initMethod = existing != null ? "PATCH" : "POST";

        byte[] metaBytes = meta.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection initConn = (HttpURLConnection) new URL(initUrl).openConnection();
        initConn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        initConn.setReadTimeout(READ_TIMEOUT_MS);
        initConn.setRequestMethod(initMethod);
        initConn.setRequestProperty("Authorization", "Bearer " + token);
        initConn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        initConn.setRequestProperty("X-Upload-Content-Type", mimeType);
        initConn.setRequestProperty("X-Upload-Content-Length", String.valueOf(file.length()));
        initConn.setDoOutput(true);
        initConn.setFixedLengthStreamingMode(metaBytes.length);
        try (OutputStream os = initConn.getOutputStream()) {
            os.write(metaBytes);
        }
        int initCode = initConn.getResponseCode();
        String sessionUrl = initConn.getHeaderField("Location");
        String initBody = readStreamUtf8(initCode >= 400 ? initConn.getErrorStream() : initConn.getInputStream());
        initConn.disconnect();
        if (initCode < 200 || initCode >= 300 || sessionUrl == null || sessionUrl.isEmpty()) {
            throw new IOException("Resumable upload init failed for " + filename + " (HTTP " + initCode + "): " + initBody);
        }

        HttpURLConnection putConn = (HttpURLConnection) new URL(sessionUrl).openConnection();
        putConn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        putConn.setReadTimeout(READ_TIMEOUT_MS * 3);
        putConn.setRequestMethod("PUT");
        putConn.setRequestProperty("Content-Type", mimeType);
        putConn.setDoOutput(true);
        putConn.setFixedLengthStreamingMode(file.length());
        try (FileInputStream fis = new FileInputStream(file); OutputStream os = putConn.getOutputStream()) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = fis.read(buf)) != -1) {
                os.write(buf, 0, n);
            }
        }
        int putCode = putConn.getResponseCode();
        String putBody = readStreamUtf8(putCode >= 400 ? putConn.getErrorStream() : putConn.getInputStream());
        putConn.disconnect();
        if (putCode < 200 || putCode >= 300) {
            throw new IOException("Resumable upload failed for " + filename + " (HTTP " + putCode + "): " + putBody);
        }
    }

    private static String downloadUtf8(String token, String fileId) throws IOException {
        String url = FILES_URL + "/" + urlEnc(fileId) + "?alt=media";
        HttpResult res = sendWithRetry("GET", url, token, null, null);
        if (res.code < 200 || res.code >= 300) {
            throw new IOException("Download failed: " + extractDriveError(res));
        }
        return res.body;
    }

    private static void downloadFileAtomic(String token, String fileId, File target) throws IOException {
        String url = FILES_URL + "/" + urlEnc(fileId) + "?alt=media";
        File tmp = new File(target.getParentFile(), target.getName() + ".rwtmp");
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS * 3);
        conn.setRequestMethod("GET");
        conn.setRequestProperty("Authorization", "Bearer " + token);
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            String err = readStreamUtf8(conn.getErrorStream());
            conn.disconnect();
            throw new IOException("Download failed for " + target.getName() + " (HTTP " + code + "): " + err);
        }
        try (InputStream is = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(tmp)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = is.read(buf)) != -1) {
                fos.write(buf, 0, n);
            }
            fos.flush();
        } finally {
            conn.disconnect();
        }
        if (target.exists() && !target.delete()) {
            // Best effort; renameTo may still overwrite on POSIX
        }
        if (!tmp.renameTo(target)) {
            tmp.delete();
            throw new IOException("Failed moving downloaded file into place: " + target.getName());
        }
    }

    private static HttpResult sendWithRetry(
            String method,
            String url,
            String token,
            String contentType,
            byte[] body
    ) throws IOException {
        IOException lastErr = null;
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            try {
                HttpResult res = sendRaw(method, url, token, contentType, body);
                boolean retryable = res.code == 429 || res.code >= 500;
                if (!retryable || attempt == MAX_RETRIES) {
                    return res;
                }
                long waitMs = 600L * (1L << attempt);
                if (res.retryAfter != null) {
                    try {
                        waitMs = Math.min(10_000L, Long.parseLong(res.retryAfter.trim()) * 1000L);
                    } catch (NumberFormatException ignored) {
                    }
                }
                sleepQuiet(waitMs);
            } catch (IOException e) {
                lastErr = e;
                if (attempt == MAX_RETRIES) throw e;
                sleepQuiet(600L * (1L << attempt));
            }
        }
        throw lastErr != null ? lastErr : new IOException("Request failed.");
    }

    private static HttpResult sendRaw(
            String method,
            String url,
            String token,
            String contentType,
            byte[] body
    ) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestMethod(method);
        if (token != null && !token.isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + token);
        }
        if (body != null) {
            conn.setDoOutput(true);
            if (contentType != null) {
                conn.setRequestProperty("Content-Type", contentType);
            }
            conn.setFixedLengthStreamingMode(body.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body);
            }
        }
        int code = conn.getResponseCode();
        InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String respBody = readStreamUtf8(stream);
        String location = conn.getHeaderField("Location");
        String retryAfter = conn.getHeaderField("Retry-After");
        conn.disconnect();
        return new HttpResult(code, respBody, location, retryAfter);
    }

    private static String extractDriveError(HttpResult res) {
        try {
            JSONObject obj = new JSONObject(res.body);
            JSONObject err = obj.optJSONObject("error");
            if (err != null && !err.optString("message", "").isEmpty()) {
                return "HTTP " + res.code + ": " + err.optString("message");
            }
        } catch (JSONException ignored) {
        }
        return "HTTP " + res.code + (res.body.isEmpty() ? "" : ": " + res.body);
    }

    private static void sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String urlEnc(String s) throws IOException {
        return URLEncoder.encode(s, StandardCharsets.UTF_8.name());
    }

    private static String readUtf8(File file) throws IOException {
        return new String(readAllBytes(file), StandardCharsets.UTF_8);
    }

    private static byte[] readAllBytes(File file) throws IOException {
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream baos = new ByteArrayOutputStream((int) Math.min(file.length(), 1024 * 1024))) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = fis.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        }
    }

    private static String readStreamUtf8(InputStream stream) throws IOException {
        if (stream == null) return "";
        try (BufferedReader br = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            int n;
            while ((n = br.read(buf)) != -1) {
                sb.append(buf, 0, n);
            }
            return sb.toString();
        }
    }

    private static void writeAtomicUtf8(File target, String content) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            parent.mkdirs();
        }
        File tmp = new File(parent, target.getName() + ".rwtmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.flush();
        }
        if (target.exists()) {
            target.delete();
        }
        if (!tmp.renameTo(target)) {
            tmp.delete();
            throw new IOException("Atomic write failed for " + target.getName());
        }
    }

    private static JSONArray parseJsonArraySafe(String raw) {
        if (raw == null || raw.trim().isEmpty()) return new JSONArray();
        try {
            return new JSONArray(raw);
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    private static JSONObject parseJsonObjectSafe(String raw) {
        if (raw == null || raw.trim().isEmpty()) return new JSONObject();
        try {
            return new JSONObject(raw);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static Map<String, JSONObject> indexByField(JSONArray arr, String field) {
        Map<String, JSONObject> map = new LinkedHashMap<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) continue;
            String key = obj.optString(field, "").trim();
            if (!key.isEmpty()) {
                map.put(key, obj);
            }
        }
        return map;
    }

    private static boolean jsonEquals(Object a, Object b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (a instanceof JSONObject && b instanceof JSONObject) {
            JSONObject oa = (JSONObject) a;
            JSONObject ob = (JSONObject) b;
            if (oa.length() != ob.length()) return false;
            Iterator<String> it = oa.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (!ob.has(k)) return false;
                if (!jsonEquals(oa.opt(k), ob.opt(k))) return false;
            }
            return true;
        }
        if (a instanceof JSONArray && b instanceof JSONArray) {
            JSONArray aa = (JSONArray) a;
            JSONArray ab = (JSONArray) b;
            if (aa.length() != ab.length()) return false;
            for (int i = 0; i < aa.length(); i++) {
                if (!jsonEquals(aa.opt(i), ab.opt(i))) return false;
            }
            return true;
        }
        return a.toString().equals(b.toString());
    }

    private static JSONObject errorJson(String message) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("error", message == null ? "Unknown error" : message);
        } catch (JSONException ignored) {
        }
        return o;
    }
}
