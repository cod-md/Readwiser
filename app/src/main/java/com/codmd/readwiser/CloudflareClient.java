package com.codmd.readwiser;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Zero-dependency HTTPS client talking to the Readwiser Cloudflare Worker + D1 API.
 * Runs inside Readest's Java process so WebView CORS / CSP rules never block sync or settings.
 */
public final class CloudflareClient {

    private static final int CONNECT_TIMEOUT_MS = 12_000;
    private static final int READ_TIMEOUT_MS = 25_000;

    private CloudflareClient() {}

    public static final class ApiResponse {
        public final int statusCode;
        public final String body;

        public ApiResponse(int statusCode, String body) {
            this.statusCode = statusCode;
            this.body = body == null ? "" : body;
        }

        public boolean isOk() {
            return statusCode >= 200 && statusCode < 300;
        }

        public JSONObject asJsonObject() {
            try {
                return new JSONObject(body);
            } catch (JSONException e) {
                JSONObject fallback = new JSONObject();
                try {
                    fallback.put("ok", isOk());
                    fallback.put(isOk() ? "message" : "error",
                            body.isEmpty() ? ("HTTP " + statusCode) : body);
                } catch (JSONException ignored) {
                }
                return fallback;
            }
        }
    }

    public static ApiResponse request(
            String baseUrl,
            String apiKey,
            String method,
            String path,
            String jsonBody
    ) throws IOException {
        String cleanBase = ReadestConfigStore.normalizeBaseUrl(baseUrl);
        if (cleanBase.isEmpty()) {
            throw new IOException("Cloudflare Worker URL is empty.");
        }
        if (!cleanBase.startsWith("https://") && !cleanBase.startsWith("http://")) {
            throw new IOException("Worker URL must start with https:// or http://");
        }
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IOException("Cloudflare API key is empty.");
        }

        String fullUrl = cleanBase + (path.startsWith("/") ? path : "/" + path);
        HttpURLConnection conn = (HttpURLConnection) new URL(fullUrl).openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestMethod(method);
        conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("User-Agent", "Readwiser-Android/2.0");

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
        InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String body = readAll(stream);
        conn.disconnect();
        return new ApiResponse(code, body);
    }

    public static ApiResponse syncSnapshot(
            String baseUrl,
            String apiKey,
            HighlightModels.LibrarySnapshot snapshot
    ) throws IOException {
        try {
            JSONObject payload = new JSONObject();
            payload.put("version", 2);
            payload.put("syncedAt", snapshot.syncedAt);
            payload.put("replaceMissing", true);

            JSONArray booksArr = new JSONArray();
            for (HighlightModels.BookInfo b : snapshot.books) {
                JSONObject bo = new JSONObject();
                bo.put("hash", b.hash);
                bo.put("title", b.title);
                bo.put("author", b.author);
                JSONArray hArr = new JSONArray();
                for (HighlightModels.HighlightItem h : b.highlights) {
                    hArr.put(h.toJson());
                }
                bo.put("highlights", hArr);
                booksArr.put(bo);
            }
            payload.put("books", booksArr);

            return request(baseUrl, apiKey, "POST", "/api/sync", payload.toString());
        } catch (JSONException e) {
            throw new IOException("Failed to build sync payload: " + e.getMessage(), e);
        }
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
}
