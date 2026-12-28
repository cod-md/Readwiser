package com.codmd.readwiser;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Origin- and token-verified JavaScript bridge injected into Readest's main WebView.
 * All file reads and Cloudflare HTTPS requests execute off the UI thread.
 */
public final class ReadwiserBridge {

    private static final ExecutorService EXEC = Executors.newCachedThreadPool();
    private static volatile Handler mainHandler;

    private static Handler getMainHandler() {
        Handler h = mainHandler;
        if (h == null) {
            synchronized (ReadwiserBridge.class) {
                h = mainHandler;
                if (h == null) {
                    h = new Handler(Looper.getMainLooper());
                    mainHandler = h;
                }
            }
        }
        return h;
    }

    private final Context appContext;
    private final WeakReference<WebView> webViewRef;
    private final String bridgeToken;
    private final SyncTrigger syncTrigger;

    public interface SyncTrigger {
        JSONObject runSync(Context appContext, boolean force);
    }

    public ReadwiserBridge(Context appContext, WebView webView, String bridgeToken, SyncTrigger syncTrigger) {
        this.appContext = appContext.getApplicationContext();
        this.webViewRef = new WeakReference<>(webView);
        this.bridgeToken = bridgeToken;
        this.syncTrigger = syncTrigger;
    }

    public static boolean isTrustedOriginUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        try {
            java.net.URI uri = java.net.URI.create(url);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) return false;
            scheme = scheme.toLowerCase(java.util.Locale.ROOT);
            host = host.toLowerCase(java.util.Locale.ROOT);
            if (("http".equals(scheme) || "https".equals(scheme)) && "tauri.localhost".equals(host)) {
                return true;
            }
            if ("tauri".equals(scheme) && "localhost".equals(host)) {
                return true;
            }
            if (("http".equals(scheme) || "https".equals(scheme))
                    && "localhost".equals(host) && uri.getPort() == 3000) {
                return true;
            }
            return false;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private boolean isCallerTrusted(String token) {
        if (token == null || !bridgeToken.equals(token)) {
            return false;
        }
        WebView wv = webViewRef.get();
        if (wv == null) return false;

        AtomicReference<String> urlRef = new AtomicReference<>("");
        CountDownLatch latch = new CountDownLatch(1);
        getMainHandler().post(() -> {
            try {
                urlRef.set(wv.getUrl());
            } finally {
                latch.countDown();
            }
        });
        try {
            if (!latch.await(2, TimeUnit.SECONDS)) {
                return false;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return isTrustedOriginUrl(urlRef.get());
    }

    @JavascriptInterface
    public void call(String token, int reqId, String method, String argsJson) {
        EXEC.execute(() -> {
            JSONObject resp;
            if (!isCallerTrusted(token)) {
                resp = errorJson("Unauthorized Readwiser bridge caller");
                resolve(reqId, resp);
                return;
            }
            try {
                JSONObject args = (argsJson == null || argsJson.trim().isEmpty())
                        ? new JSONObject()
                        : new JSONObject(argsJson);
                resp = dispatch(method, args);
            } catch (Throwable t) {
                resp = errorJson(t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            }
            resolve(reqId, resp);
        });
    }

    private JSONObject dispatch(String method, JSONObject args) throws Exception {
        if ("get_state".equals(method)) {
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("local", ReadestConfigStore.buildLocalConfigJson(appContext));
            out.put("gdSync", ReadestConfigStore.buildGdSyncConfigJson(appContext));

            HighlightModels.LibrarySnapshot snap = ReadestLibraryReader.readLibrary(appContext);
            JSONObject lib = new JSONObject();
            lib.put("bookCount", snap.books.size());
            lib.put("highlightCount", snap.totalHighlights());
            lib.put("sourceDir", snap.sourceDir);
            out.put("library", lib);

            String cached = ReadestConfigStore.getCachedCloudSettings(appContext);
            if (!cached.isEmpty()) {
                try {
                    out.put("cachedCloudSettings", new JSONObject(cached));
                } catch (JSONException ignored) {
                }
            }
            return out;
        }

        if ("save_local_config".equals(method)) {
            String workerUrl = args.optString("workerUrl", ReadestConfigStore.getWorkerUrl(appContext));
            String apiKey = args.has("apiKey") ? args.optString("apiKey", "") : null;
            boolean autoSync = args.optBoolean("autoSync", ReadestConfigStore.isAutoSync(appContext));
            boolean showFab = args.optBoolean(
                    "showFloatingButton", ReadestConfigStore.isShowFloatingButton(appContext));
            boolean showMenu = args.optBoolean(
                    "showMenuEntry", ReadestConfigStore.isShowMenuEntry(appContext));

            ReadestConfigStore.saveLocalConfig(appContext, workerUrl, apiKey, autoSync, showFab, showMenu);
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("local", ReadestConfigStore.buildLocalConfigJson(appContext));
            return out;
        }

        if ("get_library".equals(method)) {
            HighlightModels.LibrarySnapshot snap = ReadestLibraryReader.readLibrary(appContext);
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("syncedAt", snap.syncedAt);
            out.put("sourceDir", snap.sourceDir);
            out.put("bookCount", snap.books.size());
            out.put("highlightCount", snap.totalHighlights());
            JSONArray books = new JSONArray();
            for (HighlightModels.BookInfo b : snap.books) {
                books.put(b.toJson());
            }
            out.put("books", books);
            return out;
        }

        if ("sync_now".equals(method)) {
            boolean force = args.optBoolean("force", true);
            JSONObject result = syncTrigger.runSync(appContext, force);
            result.put("local", ReadestConfigStore.buildLocalConfigJson(appContext));
            return result;
        }

        if ("toast".equals(method)) {
            String msg = args.optString("message", "");
            if (!msg.isEmpty()) {
                getMainHandler().post(() -> Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show());
            }
            return new JSONObject().put("ok", true);
        }

        if ("cf_auto_setup".equals(method)) {
            CloudflareProvisioner.SetupRequest req = new CloudflareProvisioner.SetupRequest(args);
            return CloudflareProvisioner.provision(appContext, req, syncTrigger);
        }

        // Local Android two-way Google Drive library sync (works with or without Cloudflare)
        if ("gd_save_config".equals(method)) {
            ReadestConfigStore.saveGdSyncConfig(
                    appContext,
                    args.optBoolean("enabled", ReadestConfigStore.isGdSyncEnabled(appContext)),
                    args.optBoolean("autoSync", ReadestConfigStore.isGdSyncAuto(appContext)),
                    args.optBoolean("syncBooks", ReadestConfigStore.isGdSyncBooks(appContext)),
                    args.optString("folderName", ReadestConfigStore.getGdSyncFolder(appContext)),
                    args.has("clientId") ? args.optString("clientId", "") : null,
                    args.has("clientSecret") ? args.optString("clientSecret", "") : null,
                    args.has("refreshToken") ? args.optString("refreshToken", "") : null
            );
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("gdSync", ReadestConfigStore.buildGdSyncConfigJson(appContext));
            return out;
        }

        if ("gd_exchange_code".equals(method)) {
            String clientId = args.optString("clientId", ReadestConfigStore.getGdClientId(appContext)).trim();
            String rawSecret = args.optString("clientSecret", "").trim();
            String clientSecret = (!rawSecret.isEmpty() && !rawSecret.startsWith("••••"))
                    ? rawSecret : ReadestConfigStore.getGdClientSecret(appContext);
            String code = args.optString("code", "").trim();
            String redirectUri = args.optString("redirectUri", "https://developers.google.com/oauthplayground").trim();
            if (clientId.isEmpty() || clientSecret.isEmpty() || code.isEmpty()) {
                return errorJson("Client ID, Client Secret, and Authorization Code are required.");
            }
            String refreshToken = GoogleDriveLibrarySync.exchangeAuthCode(clientId, clientSecret, code, redirectUri);
            ReadestConfigStore.saveGdSyncConfig(
                    appContext,
                    ReadestConfigStore.isGdSyncEnabled(appContext),
                    ReadestConfigStore.isGdSyncAuto(appContext),
                    ReadestConfigStore.isGdSyncBooks(appContext),
                    ReadestConfigStore.getGdSyncFolder(appContext),
                    clientId,
                    clientSecret,
                    refreshToken
            );
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("message", "Google OAuth refresh token saved on Android.");
            out.put("gdSync", ReadestConfigStore.buildGdSyncConfigJson(appContext));
            return out;
        }

        if ("gd_sync_now".equals(method)) {
            return GoogleDriveLibrarySync.sync(appContext, true);
        }

        if ("reload_readest".equals(method)) {
            WebView wv = webViewRef.get();
            if (wv != null) {
                getMainHandler().post(() -> {
                    try {
                        wv.reload();
                    } catch (Throwable ignored) {
                    }
                });
            }
            return new JSONObject().put("ok", true);
        }

        // All Cloudflare proxy calls below require workerUrl + apiKey
        String url = ReadestConfigStore.getWorkerUrl(appContext);
        String key = ReadestConfigStore.getApiKey(appContext);
        if (url.isEmpty() || key.isEmpty()) {
            return errorJson("Configure Cloudflare Worker URL and API Key first.");
        }

        if ("cf_get_settings".equals(method)) {
            CloudflareClient.ApiResponse r = CloudflareClient.request(url, key, "GET", "/api/settings", null);
            JSONObject obj = r.asJsonObject();
            if (r.isOk() && obj.has("settings")) {
                ReadestConfigStore.saveCachedCloudSettings(appContext, obj.optJSONObject("settings").toString());
            }
            return obj;
        }

        if ("cf_save_settings".equals(method)) {
            String payload = args.has("settings") ? args.getJSONObject("settings").toString() : args.toString();
            CloudflareClient.ApiResponse r = CloudflareClient.request(url, key, "PUT", "/api/settings", payload);
            JSONObject obj = r.asJsonObject();
            if (r.isOk() && obj.has("settings")) {
                ReadestConfigStore.saveCachedCloudSettings(appContext, obj.optJSONObject("settings").toString());
            }
            return obj;
        }

        if ("cf_get_status".equals(method)) {
            return CloudflareClient.request(url, key, "GET", "/api/status", null).asJsonObject();
        }

        if ("cf_test_email".equals(method)) {
            return CloudflareClient.request(url, key, "POST", "/api/test-email", args.toString()).asJsonObject();
        }

        if ("cf_send_now".equals(method)) {
            return CloudflareClient.request(url, key, "POST", "/api/send-now", args.toString()).asJsonObject();
        }

        if ("cf_reset_cycle".equals(method)) {
            return CloudflareClient.request(url, key, "POST", "/api/reset-cycle", args.toString()).asJsonObject();
        }

        if ("cf_gdrive_backup".equals(method)) {
            return CloudflareClient.request(url, key, "POST", "/api/gdrive-backup", "{}").asJsonObject();
        }

        if ("cf_gdrive_exchange".equals(method)) {
            return CloudflareClient.request(url, key, "POST", "/api/gdrive-exchange", args.toString()).asJsonObject();
        }

        return errorJson("Unknown bridge method: " + method);
    }

    private void resolve(int reqId, JSONObject payload) {
        WebView wv = webViewRef.get();
        if (wv == null) return;
        String js = "window.__readwiserResolve && window.__readwiserResolve("
                + reqId + "," + payload.toString() + ");";
        getMainHandler().post(() -> {
            try {
                wv.evaluateJavascript(js, null);
            } catch (Throwable ignored) {
            }
        });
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
