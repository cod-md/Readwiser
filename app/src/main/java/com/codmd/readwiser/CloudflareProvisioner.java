package com.codmd.readwiser;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Fully automated one-tap Cloudflare provisioner running inside Readest.
 *
 * Given only a Cloudflare API Token (with Workers Scripts: Edit & D1: Edit, plus
 * optional Account Settings: Read or an explicit Account ID), this class:
 *   1. Detects the Cloudflare Account ID
 *   2. Finds (or creates) the account's *.workers.dev subdomain
 *   3. Creates (or reuses) the D1 database "readwiser-db"
 *   4. Executes cloudflare_schema.sql statement-by-statement via D1 REST API
 *   5. Uploads the bundled cloudflare_worker.js ES module with DB & API_KEY bindings
 *   6. Enables the Worker's *.workers.dev route
 *   7. Registers the minute Cron Trigger (* * * * *)
 *   8. Saves the resulting workerUrl + random API_KEY into Readest's local store
 *   9. Optionally configures initial recipient & email provider settings in D1
 *  10. Performs the initial highlight sync to D1
 *
 * The high-privilege Cloudflare provisioning API Token is never persisted to disk.
 */
public final class CloudflareProvisioner {

    private static final String CF_API_BASE = "https://api.cloudflare.com/client/v4";
    private static final String WORKER_NAME = "readwiser-backend";
    private static final String D1_NAME = "readwiser-db";
    private static final String COMPAT_DATE = "2026-05-01";
    private static final String WORKER_RESOURCE = "cloudflare_worker.js";
    private static final String SCHEMA_RESOURCE = "cloudflare_schema.sql";

    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 40_000;

    private CloudflareProvisioner() {}

    public static final class SetupRequest {
        public final String cfApiToken;
        public final String accountId; // optional
        public final String recipientEmail; // optional
        public final String timezone; // optional
        public final String provider; // optional: resend | brevo | cloudflare | webhook
        public final String providerApiKey; // optional
        public final String fromEmail; // optional
        public final String fromName; // optional
        public final boolean enableCfEmailBinding;
        public final boolean enableScheduleNow;

        public SetupRequest(JSONObject args) {
            this.cfApiToken = args.optString("cfApiToken", "").trim();
            this.accountId = args.optString("accountId", "").trim();
            this.recipientEmail = args.optString("recipientEmail", "").trim();
            String deviceTz = java.util.TimeZone.getDefault().getID();
            String rawTz = args.optString("timezone", "").trim();
            this.timezone = rawTz.isEmpty() ? (deviceTz != null && !deviceTz.isEmpty() ? deviceTz : "UTC") : rawTz;
            this.provider = args.optString("provider", "").trim();
            this.providerApiKey = args.optString("providerApiKey", "").trim();
            this.fromEmail = args.optString("fromEmail", "").trim();
            this.fromName = args.optString("fromName", "Readwiser").trim();
            this.enableCfEmailBinding = args.optBoolean("enableCfEmailBinding", false)
                    || "cloudflare".equalsIgnoreCase(this.provider);
            this.enableScheduleNow = args.optBoolean("enableScheduleNow", false);
        }
    }

    public static JSONObject provision(
            Context appCtx,
            SetupRequest req,
            ReadwiserBridge.SyncTrigger syncTrigger
    ) {
        JSONArray steps = new JSONArray();
        JSONObject out = new JSONObject();

        try {
            if (req.cfApiToken.isEmpty()) {
                return fail(out, steps, "Paste your Cloudflare API Token first.");
            }

            String workerCode = loadClasspathResource(WORKER_RESOURCE);
            if (workerCode == null || workerCode.trim().isEmpty()) {
                return fail(out, steps, "Bundled cloudflare_worker.js missing from APK.");
            }
            String schemaSql = loadClasspathResource(SCHEMA_RESOURCE);
            if (schemaSql == null || schemaSql.trim().isEmpty()) {
                return fail(out, steps, "Bundled cloudflare_schema.sql missing from APK.");
            }

            // 1. Account ID
            String accountId = req.accountId;
            if (accountId.isEmpty()) {
                accountId = detectAccountId(req.cfApiToken);
                steps.put("✓ Auto-detected Account ID: " + accountId);
            } else {
                steps.put("✓ Using Account ID: " + accountId);
            }

            // 2. workers.dev subdomain
            String subdomain = ensureWorkersSubdomain(req.cfApiToken, accountId);
            String workerUrl = "https://" + WORKER_NAME + "." + subdomain + ".workers.dev";
            steps.put("✓ Workers subdomain: " + subdomain + ".workers.dev");

            // 3. D1 database create or reuse
            String dbId = ensureD1Database(req.cfApiToken, accountId, D1_NAME);
            steps.put("✓ D1 database ready: " + D1_NAME);

            // 4. Schema init
            List<String> statements = splitSqlStatements(schemaSql);
            for (String stmt : statements) {
                executeD1Query(req.cfApiToken, accountId, dbId, stmt);
            }
            steps.put("✓ Initialized D1 schema (" + statements.size() + " statements)");

            // 5. Reuse existing API_KEY when re-deploying, else generate a strong 256-bit key
            String apiKey = ReadestConfigStore.getApiKey(appCtx);
            if (apiKey.isEmpty()) {
                apiKey = generateApiKey();
            }

            // 6. Upload Worker ES module with DB + API_KEY (+ optional EMAIL) bindings
            uploadWorkerScript(req.cfApiToken, accountId, WORKER_NAME, workerCode, dbId, apiKey, req.enableCfEmailBinding);
            steps.put("✓ Deployed Worker script: " + WORKER_NAME);

            // 7. Enable workers.dev route
            enableWorkerSubdomain(req.cfApiToken, accountId, WORKER_NAME);
            steps.put("✓ Enabled route: " + workerUrl);

            // 8. Register minute Cron Trigger
            registerCronSchedule(req.cfApiToken, accountId, WORKER_NAME, "* * * * *");
            steps.put("✓ Enabled Cron Trigger (* * * * *)");

            // 9. Save workerUrl + generated API_KEY locally (provisioning token is discarded!)
            ReadestConfigStore.saveLocalConfig(
                    appCtx,
                    workerUrl,
                    apiKey,
                    ReadestConfigStore.isAutoSync(appCtx),
                    ReadestConfigStore.isShowFloatingButton(appCtx),
                    ReadestConfigStore.isShowMenuEntry(appCtx)
            );

            // 10. Optional: wait briefly for edge propagation, push initial settings & sync
            CloudflareClient.ApiResponse settingsResp = fetchWithRetry(workerUrl, apiKey, "GET", "/api/settings", null);
            JSONObject initialSettings = settingsResp.asJsonObject().optJSONObject("settings");

            if (initialSettings != null && shouldApplyInitialSettings(req)) {
                if (req.enableScheduleNow && !req.recipientEmail.isEmpty()) {
                    initialSettings.put("enabled", true);
                }
                if (!req.timezone.isEmpty()) {
                    initialSettings.put("timezone", req.timezone);
                }
                if (!req.provider.isEmpty() || !req.fromEmail.isEmpty() || !req.providerApiKey.isEmpty()) {
                    JSONObject emailObj = initialSettings.optJSONObject("email");
                    if (emailObj == null) emailObj = new JSONObject();
                    if (!req.provider.isEmpty()) emailObj.put("provider", req.provider);
                    if (!req.fromEmail.isEmpty()) emailObj.put("fromEmail", req.fromEmail);
                    if (!req.fromName.isEmpty()) emailObj.put("fromName", req.fromName);
                    if (!req.providerApiKey.isEmpty()) emailObj.put("providerApiKey", req.providerApiKey);
                    initialSettings.put("email", emailObj);
                }
                if (!req.recipientEmail.isEmpty()) {
                    JSONArray rules = initialSettings.optJSONArray("rules");
                    if (rules != null && rules.length() > 0) {
                        JSONObject r0 = rules.getJSONObject(0);
                        r0.put("recipientEmail", req.recipientEmail);
                        if (!req.timezone.isEmpty()) r0.put("timezone", req.timezone);
                        r0.put("enabled", true);
                    }
                }
                CloudflareClient.ApiResponse putResp = CloudflareClient.request(
                        workerUrl, apiKey, "PUT", "/api/settings", initialSettings.toString());
                if (putResp.isOk()) {
                    JSONObject saved = putResp.asJsonObject().optJSONObject("settings");
                    if (saved != null) {
                        initialSettings = saved;
                        ReadestConfigStore.saveCachedCloudSettings(appCtx, saved.toString());
                    }
                    steps.put("✓ Saved initial email settings to D1");
                }
            } else if (initialSettings != null) {
                ReadestConfigStore.saveCachedCloudSettings(appCtx, initialSettings.toString());
            }

            // Initial highlight sync (with retry)
            JSONObject syncResult = syncWithRetry(appCtx, syncTrigger);
            if (syncResult.optBoolean("ok", false)) {
                steps.put("✓ " + syncResult.optString("message", "Synced highlights to D1"));
            } else {
                steps.put("⚠ Worker ready, initial sync retry needed: " + syncResult.optString("error", ""));
            }

            out.put("ok", true);
            out.put("workerUrl", workerUrl);
            out.put("accountId", accountId);
            out.put("databaseId", dbId);
            out.put("steps", steps);
            out.put("message", "Cloudflare setup complete! Deployed " + workerUrl);
            out.put("local", ReadestConfigStore.buildLocalConfigJson(appCtx));
            if (initialSettings != null) {
                out.put("settings", initialSettings);
            }
            return out;
        } catch (Throwable t) {
            String msg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            return fail(out, steps, msg);
        }
    }

    private static boolean shouldApplyInitialSettings(SetupRequest req) {
        return !req.recipientEmail.isEmpty()
                || !req.provider.isEmpty()
                || !req.providerApiKey.isEmpty()
                || !req.fromEmail.isEmpty()
                || (!req.timezone.isEmpty() && !"UTC".equalsIgnoreCase(req.timezone));
    }

    private static String detectAccountId(String token) throws IOException, JSONException {
        CfResponse resp = cfJsonRequest(token, "GET", "/accounts?per_page=10", null);
        if (!resp.ok) {
            throw new IOException("Could not list Cloudflare accounts (" + resp.error + "). "
                    + "Add 'Account Settings: Read' to your token or paste your Account ID manually.");
        }
        JSONArray results = resp.json.optJSONArray("result");
        if (results == null || results.length() == 0) {
            throw new IOException("No Cloudflare accounts found for this token.");
        }
        if (results.length() > 1) {
            StringBuilder list = new StringBuilder();
            for (int i = 0; i < results.length(); i++) {
                JSONObject a = results.getJSONObject(i);
                if (i > 0) list.append(", ");
                list.append(a.optString("name", "Account")).append(" (").append(a.optString("id")).append(")");
            }
            throw new IOException("Multiple accounts found — paste your target Account ID: " + list);
        }
        return results.getJSONObject(0).getString("id");
    }

    private static String ensureWorkersSubdomain(String token, String accountId)
            throws IOException, JSONException {
        CfResponse get = cfJsonRequest(token, "GET", "/accounts/" + accountId + "/workers/subdomain", null);
        if (get.ok) {
            JSONObject r = get.json.optJSONObject("result");
            String sub = r != null ? r.optString("subdomain", "").trim() : "";
            if (!sub.isEmpty()) return sub;
        }

        // Try claiming a free *.workers.dev subdomain automatically
        String candidate = "readwiser-" + randomHex(4);
        JSONObject body = new JSONObject().put("subdomain", candidate);
        CfResponse put = cfJsonRequest(token, "PUT", "/accounts/" + accountId + "/workers/subdomain", body.toString());
        if (put.ok) {
            JSONObject r = put.json.optJSONObject("result");
            String sub = r != null ? r.optString("subdomain", candidate).trim() : candidate;
            if (!sub.isEmpty()) return sub;
        }
        throw new IOException("No workers.dev subdomain found for this account yet. "
                + "Open dash.cloudflare.com → Workers & Pages once to claim your free *.workers.dev subdomain, then tap Setup again. ("
                + put.error + ")");
    }

    private static String ensureD1Database(String token, String accountId, String dbName)
            throws IOException, JSONException {
        CfResponse list = cfJsonRequest(token, "GET", "/accounts/" + accountId + "/d1/database?name=" + dbName, null);
        if (!list.ok) {
            throw new IOException("Failed listing D1 databases (" + list.error + "). Make sure token has 'D1: Edit'.");
        }
        JSONArray results = list.json.optJSONArray("result");
        if (results != null) {
            for (int i = 0; i < results.length(); i++) {
                JSONObject db = results.getJSONObject(i);
                if (dbName.equals(db.optString("name", ""))) {
                    String uuid = db.optString("uuid", "").trim();
                    if (!uuid.isEmpty()) return uuid;
                }
            }
        }

        JSONObject body = new JSONObject().put("name", dbName);
        CfResponse create = cfJsonRequest(token, "POST", "/accounts/" + accountId + "/d1/database", body.toString());
        if (!create.ok) {
            throw new IOException("Failed creating D1 database '" + dbName + "' (" + create.error + ").");
        }
        JSONObject created = create.json.optJSONObject("result");
        String uuid = created != null ? created.optString("uuid", "").trim() : "";
        if (uuid.isEmpty()) {
            throw new IOException("Cloudflare returned empty D1 database UUID.");
        }
        return uuid;
    }

    private static void executeD1Query(String token, String accountId, String dbId, String sql)
            throws IOException, JSONException {
        JSONObject body = new JSONObject().put("sql", sql);
        CfResponse resp = cfJsonRequest(
                token,
                "POST",
                "/accounts/" + accountId + "/d1/database/" + dbId + "/query",
                body.toString()
        );
        if (!resp.ok) {
            throw new IOException("D1 schema error (" + resp.error + ") on: "
                    + sql.substring(0, Math.min(60, sql.length())));
        }
    }

    private static void uploadWorkerScript(
            String token,
            String accountId,
            String scriptName,
            String workerCode,
            String dbId,
            String apiKey,
            boolean enableCfEmailBinding
    ) throws IOException, JSONException {
        String boundary = "----ReadwiserBoundary" + UUID.randomUUID().toString().replace("-", "");
        byte[] multipartBody = buildWorkerUploadMultipart(
                boundary, workerCode, dbId, apiKey, enableCfEmailBinding);

        URL url = new URL(CF_API_BASE + "/accounts/" + accountId + "/workers/scripts/" + scriptName);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestMethod("PUT");
        conn.setRequestProperty("Authorization", "Bearer " + token);
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        conn.setDoOutput(true);
        conn.setFixedLengthStreamingMode(multipartBody.length);

        try (OutputStream os = conn.getOutputStream()) {
            os.write(multipartBody);
        }

        int code = conn.getResponseCode();
        String body = readAll(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
        conn.disconnect();

        CfResponse parsed = parseCfResponse(code, body);
        if (!parsed.ok) {
            throw new IOException("Worker upload failed (" + parsed.error
                    + "). Make sure token has 'Workers Scripts: Edit'.");
        }
    }

    static byte[] buildWorkerUploadMultipart(
            String boundary,
            String workerCode,
            String dbId,
            String apiKey,
            boolean enableCfEmailBinding
    ) throws JSONException, IOException {
        JSONArray bindings = new JSONArray();
        bindings.put(new JSONObject()
                .put("type", "d1")
                .put("name", "DB")
                .put("id", dbId));
        bindings.put(new JSONObject()
                .put("type", "secret_text")
                .put("name", "API_KEY")
                .put("text", apiKey));
        if (enableCfEmailBinding) {
            bindings.put(new JSONObject()
                    .put("type", "send_email")
                    .put("name", "EMAIL"));
        }

        JSONObject metadata = new JSONObject();
        metadata.put("main_module", "index.js");
        metadata.put("compatibility_date", COMPAT_DATE);
        metadata.put("bindings", bindings);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeAscii(out, "--" + boundary + "\r\n");
        writeAscii(out, "Content-Disposition: form-data; name=\"metadata\"\r\n");
        writeAscii(out, "Content-Type: application/json\r\n\r\n");
        out.write(metadata.toString().getBytes(StandardCharsets.UTF_8));
        writeAscii(out, "\r\n");

        writeAscii(out, "--" + boundary + "\r\n");
        writeAscii(out, "Content-Disposition: form-data; name=\"index.js\"; filename=\"index.js\"\r\n");
        writeAscii(out, "Content-Type: application/javascript+module\r\n\r\n");
        out.write(workerCode.getBytes(StandardCharsets.UTF_8));
        writeAscii(out, "\r\n");

        writeAscii(out, "--" + boundary + "--\r\n");
        return out.toByteArray();
    }

    private static void enableWorkerSubdomain(String token, String accountId, String scriptName)
            throws IOException, JSONException {
        JSONObject body = new JSONObject().put("enabled", true);
        CfResponse resp = cfJsonRequest(
                token,
                "POST",
                "/accounts/" + accountId + "/workers/scripts/" + scriptName + "/subdomain",
                body.toString()
        );
        if (!resp.ok) {
            throw new IOException("Could not enable workers.dev route (" + resp.error + ").");
        }
    }

    private static void registerCronSchedule(String token, String accountId, String scriptName, String cron)
            throws IOException, JSONException {
        JSONArray schedules = new JSONArray().put(new JSONObject().put("cron", cron));
        CfResponse resp = cfJsonRequest(
                token,
                "PUT",
                "/accounts/" + accountId + "/workers/scripts/" + scriptName + "/schedules",
                schedules.toString()
        );
        if (!resp.ok) {
            throw new IOException("Could not register Cron Trigger (" + resp.error + ").");
        }
    }

    private static CloudflareClient.ApiResponse fetchWithRetry(
            String baseUrl, String apiKey, String method, String path, String body
    ) throws IOException {
        long[] waits = {1200L, 2000L, 3500L};
        IOException last = null;
        for (int i = 0; i <= waits.length; i++) {
            try {
                CloudflareClient.ApiResponse r = CloudflareClient.request(baseUrl, apiKey, method, path, body);
                if (r.isOk()) return r;
            } catch (IOException e) {
                last = e;
            }
            if (i < waits.length) {
                try {
                    Thread.sleep(waits[i]);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        if (last != null) throw last;
        return CloudflareClient.request(baseUrl, apiKey, method, path, body);
    }

    private static JSONObject syncWithRetry(Context appCtx, ReadwiserBridge.SyncTrigger syncTrigger) {
        long[] waits = {1000L, 2000L};
        JSONObject last = new JSONObject();
        for (int i = 0; i <= waits.length; i++) {
            last = syncTrigger.runSync(appCtx, true);
            if (last.optBoolean("ok", false)) return last;
            if (i < waits.length) {
                try {
                    Thread.sleep(waits[i]);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return last;
    }

    /**
     * Strips SQL comments (`-- ...` and `/* ... *&#47;`) and splits into single
     * executable statements for Cloudflare D1's REST `/query` endpoint.
     */
    static List<String> splitSqlStatements(String sql) {
        String withoutBlocks = sql.replaceAll("/\\*[\\s\\S]*?\\*/", "");
        StringBuilder cleaned = new StringBuilder();
        for (String line : withoutBlocks.split("\\r?\\n")) {
            int commentIdx = findInlineCommentStart(line);
            String kept = commentIdx >= 0 ? line.substring(0, commentIdx) : line;
            if (!kept.trim().isEmpty()) {
                cleaned.append(kept).append('\n');
            }
        }
        List<String> out = new ArrayList<>();
        for (String stmt : cleaned.toString().split(";")) {
            String trimmed = stmt.trim();
            if (!trimmed.isEmpty()) {
                out.add(trimmed + ";");
            }
        }
        return out;
    }

    private static int findInlineCommentStart(String line) {
        boolean inSingle = false;
        for (int i = 0; i < line.length() - 1; i++) {
            char c = line.charAt(i);
            if (c == '\'') {
                inSingle = !inSingle;
            } else if (!inSingle && c == '-' && line.charAt(i + 1) == '-') {
                return i;
            }
        }
        return -1;
    }

    private static String generateApiKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return bytesToHex(bytes);
    }

    private static String randomHex(int byteCount) {
        byte[] bytes = new byte[byteCount];
        new SecureRandom().nextBytes(bytes);
        return bytesToHex(bytes);
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(java.util.Locale.ROOT, "%02x", b & 0xff));
        }
        return sb.toString();
    }

    private static String loadClasspathResource(String name) {
        try (InputStream is = CloudflareProvisioner.class.getClassLoader().getResourceAsStream(name)) {
            if (is == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private static final class CfResponse {
        final boolean ok;
        final JSONObject json;
        final String error;

        CfResponse(boolean ok, JSONObject json, String error) {
            this.ok = ok;
            this.json = json;
            this.error = error;
        }
    }

    private static CfResponse cfJsonRequest(String token, String method, String path, String jsonBody)
            throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(CF_API_BASE + path).openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestMethod(method);
        conn.setRequestProperty("Authorization", "Bearer " + token);
        conn.setRequestProperty("Accept", "application/json");

        if (jsonBody != null) {
            byte[] payload = jsonBody.getBytes(StandardCharsets.UTF_8);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }
        }

        int code = conn.getResponseCode();
        String body = readAll(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
        conn.disconnect();
        return parseCfResponse(code, body);
    }

    private static CfResponse parseCfResponse(int httpCode, String body) {
        try {
            JSONObject obj = new JSONObject(body);
            boolean success = httpCode >= 200 && httpCode < 300 && obj.optBoolean("success", true);
            String err = "";
            if (!success) {
                JSONArray errs = obj.optJSONArray("errors");
                if (errs != null && errs.length() > 0) {
                    JSONObject e0 = errs.optJSONObject(0);
                    err = e0 != null
                            ? ("HTTP " + httpCode + " [" + e0.optInt("code") + "]: " + e0.optString("message"))
                            : errs.toString();
                } else {
                    err = "HTTP " + httpCode + ": " + body;
                }
            }
            return new CfResponse(success, obj, err);
        } catch (JSONException e) {
            boolean ok = httpCode >= 200 && httpCode < 300;
            return new CfResponse(ok, new JSONObject(), ok ? "" : ("HTTP " + httpCode + ": " + body));
        }
    }

    private static void writeAscii(ByteArrayOutputStream out, String s) throws IOException {
        out.write(s.getBytes(StandardCharsets.US_ASCII));
    }

    private static String readAll(InputStream stream) throws IOException {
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

    private static JSONObject fail(JSONObject out, JSONArray steps, String error) {
        try {
            steps.put("✗ " + error);
            out.put("ok", false);
            out.put("error", error);
            out.put("steps", steps);
        } catch (JSONException ignored) {
        }
        return out;
    }
}
