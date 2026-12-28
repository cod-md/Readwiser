package com.codmd.readwiser;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * Pure Vector/LSPosed injection into Readest (com.bilingify.readest).
 *
 * Injects Readwiser directly into Readest's Settings → Integrations section
 * and auto-syncs Readest highlights into the user's Cloudflare D1 database
 * whenever they change.
 */
public class MainModule extends XposedModule {

    private static final AtomicBoolean LIFECYCLE_HOOKED = new AtomicBoolean(false);
    private static final AtomicBoolean WEBVIEW_CREATE_HOOKED = new AtomicBoolean(false);
    private static final AtomicBoolean WEBVIEW_LOAD_HOOKED = new AtomicBoolean(false);
    private static final ExecutorService SYNC_EXEC = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<WebView, String> ATTACHED_WEBVIEWS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<WebView, Boolean> RELOADED_FOR_BRIDGE =
            Collections.synchronizedMap(new WeakHashMap<>());

    private volatile String cachedUiScript;

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        super.onModuleLoaded(param);
        log(4, Constants.TAG, "Readwiser 2.1.2 loaded in process: " + param.getProcessName());
    }

    @Override
    public void onPackageLoaded(XposedModuleInterface.PackageLoadedParam param) {
        super.onPackageLoaded(param);
        if (!Constants.TARGET_PACKAGE.equals(param.getPackageName())) return;
        installActivityLifecycleHooks();
        installWebViewLoadHooks();
    }

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        super.onPackageReady(param);
        if (!Constants.TARGET_PACKAGE.equals(param.getPackageName())) return;
        installActivityLifecycleHooks();
        installWebViewLoadHooks();
        installReadestWebViewCreateHook(param.getClassLoader());
    }

    private void installWebViewLoadHooks() {
        if (!WEBVIEW_LOAD_HOOKED.compareAndSet(false, true)) return;
        try {
            Method loadUrl1 = WebView.class.getDeclaredMethod("loadUrl", String.class);
            hook(loadUrl1)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object self = chain.getThisObject();
                        if (self instanceof WebView && !chain.getArgs().isEmpty()) {
                            Object arg0 = chain.getArgs().get(0);
                            if (arg0 instanceof String && ReadwiserBridge.isTrustedOriginUrl((String) arg0)) {
                                WebView wv = (WebView) self;
                                attachBridge(wv);
                                log(4, Constants.TAG, "Pre-attached bridge before loadUrl(" + arg0 + ")");
                            }
                        }
                        return chain.proceed();
                    });

            Method loadUrl2 = WebView.class.getDeclaredMethod("loadUrl", String.class, Map.class);
            hook(loadUrl2)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object self = chain.getThisObject();
                        if (self instanceof WebView && !chain.getArgs().isEmpty()) {
                            Object arg0 = chain.getArgs().get(0);
                            if (arg0 instanceof String && ReadwiserBridge.isTrustedOriginUrl((String) arg0)) {
                                WebView wv = (WebView) self;
                                attachBridge(wv);
                                log(4, Constants.TAG, "Pre-attached bridge before loadUrl(headers)(" + arg0 + ")");
                            }
                        }
                        return chain.proceed();
                    });

            Method loadData = WebView.class.getDeclaredMethod(
                    "loadDataWithBaseURL",
                    String.class, String.class, String.class, String.class, String.class
            );
            hook(loadData)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object self = chain.getThisObject();
                        if (self instanceof WebView && !chain.getArgs().isEmpty()) {
                            Object baseUrl = chain.getArgs().get(0);
                            if (baseUrl instanceof String && ReadwiserBridge.isTrustedOriginUrl((String) baseUrl)) {
                                WebView wv = (WebView) self;
                                attachBridge(wv);
                                log(4, Constants.TAG, "Pre-attached bridge before loadDataWithBaseURL");
                            }
                        }
                        return chain.proceed();
                    });

            log(4, Constants.TAG, "Hooked WebView.loadUrl/loadDataWithBaseURL");
        } catch (Throwable t) {
            log(6, Constants.TAG, "Failed hooking WebView load methods", t);
        }
    }

    private void installActivityLifecycleHooks() {
        if (!LIFECYCLE_HOOKED.compareAndSet(false, true)) return;
        try {
            Method onResume = Activity.class.getDeclaredMethod("onResume");
            hook(onResume)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object res = chain.proceed();
                        Object self = chain.getThisObject();
                        if (self instanceof Activity) {
                            Activity activity = (Activity) self;
                            if (Constants.READEST_MAIN_ACTIVITY.equals(activity.getClass().getName())) {
                                onReadestResumed(activity);
                            }
                        }
                        return res;
                    });

            Method onPause = Activity.class.getDeclaredMethod("onPause");
            hook(onPause)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object self = chain.getThisObject();
                        if (self instanceof Activity) {
                            Activity activity = (Activity) self;
                            if (Constants.READEST_MAIN_ACTIVITY.equals(activity.getClass().getName())) {
                                triggerAutoSyncAsync(activity.getApplicationContext());
                            }
                        }
                        return chain.proceed();
                    });

            log(4, Constants.TAG, "Hooked Readest Activity.onResume/onPause");
        } catch (Throwable t) {
            log(6, Constants.TAG, "Failed hooking Activity lifecycle", t);
        }
    }

    private void installReadestWebViewCreateHook(ClassLoader classLoader) {
        if (!WEBVIEW_CREATE_HOOKED.compareAndSet(false, true)) return;
        try {
            Class<?> mainClass = classLoader.loadClass(Constants.READEST_MAIN_ACTIVITY);
            Method onWebViewCreate = mainClass.getDeclaredMethod("onWebViewCreate", WebView.class);
            hook(onWebViewCreate)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object res = chain.proceed();
                        if (chain.getArgs().size() > 0 && chain.getArgs().get(0) instanceof WebView) {
                            WebView webView = (WebView) chain.getArgs().get(0);
                            attachAndScheduleInject(webView);
                        }
                        return res;
                    });
            log(4, Constants.TAG, "Hooked Readest MainActivity.onWebViewCreate");
        } catch (Throwable t) {
            log(5, Constants.TAG, "onWebViewCreate hook skipped (using WebView.loadUrl hook): " + t.getMessage());
        }
    }

    private void onReadestResumed(Activity activity) {
        triggerAutoSyncAsync(activity.getApplicationContext());
        scheduleInjectCheck(activity, 0);
    }

    private void scheduleInjectCheck(Activity activity, int attempt) {
        if (attempt >= 12) return;
        long delayMs = attempt == 0 ? 250L : 900L;
        MAIN.postDelayed(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            WebView wv = findMainWebView(activity.getWindow().getDecorView());
            if (wv == null) {
                scheduleInjectCheck(activity, attempt + 1);
                return;
            }
            String token = attachBridge(wv);
            if (token == null) return;
            String currentUrl = wv.getUrl();
            if (currentUrl == null || currentUrl.isEmpty() || !ReadwiserBridge.isTrustedOriginUrl(currentUrl)) {
                scheduleInjectCheck(activity, attempt + 1);
                return;
            }
            try {
                wv.evaluateJavascript(
                        "(function(){return {ui:Boolean(window.__readwiserLoaded),br:Boolean(window.ReadwiserNative && typeof window.ReadwiserNative.call==='function')};})()",
                        value -> {
                            boolean hasUi = value != null && value.contains("\"ui\":true");
                            boolean hasBridge = value != null && value.contains("\"br\":true");
                            if (!hasBridge) {
                                // Android WebView only exposes addJavascriptInterface objects after a navigation/reload.
                                Boolean alreadyReloaded = RELOADED_FOR_BRIDGE.get(wv);
                                if (!Boolean.TRUE.equals(alreadyReloaded)) {
                                    RELOADED_FOR_BRIDGE.put(wv, Boolean.TRUE);
                                    log(4, Constants.TAG, "Bridge missing on already-loaded page; reloading WebView once");
                                    wv.reload();
                                    scheduleInjectCheck(activity, attempt + 1);
                                    return;
                                }
                            }
                            injectUiScriptIfNeeded(wv, wv.getContext().getApplicationContext(), token);
                            if (!hasUi || !hasBridge) {
                                scheduleInjectCheck(activity, attempt + 1);
                            }
                        }
                );
            } catch (Throwable t) {
                scheduleInjectCheck(activity, attempt + 1);
            }
        }, delayMs);
    }

    private String getToken(WebView webView) {
        synchronized (ATTACHED_WEBVIEWS) {
            return ATTACHED_WEBVIEWS.get(webView);
        }
    }

    private String attachBridge(WebView webView) {
        Context appCtx = webView.getContext().getApplicationContext();
        synchronized (ATTACHED_WEBVIEWS) {
            String token = ATTACHED_WEBVIEWS.get(webView);
            if (token == null) {
                token = UUID.randomUUID().toString();
                try {
                    ReadwiserBridge bridge = new ReadwiserBridge(
                            appCtx, webView, token, this::performSync);
                    webView.addJavascriptInterface(bridge, Constants.JS_BRIDGE_NAME);
                    ATTACHED_WEBVIEWS.put(webView, token);
                    log(4, Constants.TAG, "Attached ReadwiserNative bridge to WebView");
                } catch (Throwable t) {
                    log(6, Constants.TAG, "Failed adding JavascriptInterface", t);
                    return null;
                }
            }
            return token;
        }
    }

    private void attachAndScheduleInject(WebView webView) {
        String token = attachBridge(webView);
        if (token == null) return;
        Context appCtx = webView.getContext().getApplicationContext();
        MAIN.post(() -> injectUiScriptIfNeeded(webView, appCtx, token));
    }

    private void injectUiScriptIfNeeded(WebView webView, Context appCtx, String token) {
        if (token == null) return;
        try {
            String url = webView.getUrl();
            // Wait until Readest's own Tauri origin is active (never inject into about:blank or external sites)
            if (url == null || url.isEmpty() || !ReadwiserBridge.isTrustedOriginUrl(url)) {
                return;
            }
            String uiScript = loadUiScript();
            if (uiScript == null || uiScript.isEmpty()) {
                log(6, Constants.TAG, "readwiser_ui.js resource not found");
                return;
            }

            boolean showFab = ReadestConfigStore.isShowFloatingButton(appCtx);
            boolean showMenu = ReadestConfigStore.isShowMenuEntry(appCtx);
            String bootstrap =
                    "window.__readwiserToken=" + JSONObject.quote(token) + ";"
                            + "window.__readwiserBootPrefs={showFloatingButton:" + showFab
                            + ",showMenuEntry:" + showMenu + "};"
                            + "if(!window.__readwiserLoaded){" + uiScript + "}"
                            + "else if(window.__readwiserRefresh){window.__readwiserRefresh();}";
            webView.evaluateJavascript(bootstrap, null);
        } catch (Throwable t) {
            log(5, Constants.TAG, "UI injection attempt failed: " + t.getMessage());
        }
    }

    private String loadUiScript() {
        if (cachedUiScript != null) return cachedUiScript;
        try (InputStream is = MainModule.class.getClassLoader()
                .getResourceAsStream(Constants.UI_RESOURCE_PATH)) {
            if (is == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            cachedUiScript = new String(out.toByteArray(), StandardCharsets.UTF_8);
            return cachedUiScript;
        } catch (Throwable t) {
            log(6, Constants.TAG, "Failed reading readwiser_ui.js", t);
            return null;
        }
    }

    private WebView findMainWebView(View root) {
        if (root instanceof WebView) {
            WebView wv = (WebView) root;
            String url = wv.getUrl();
            if (url == null || url.isEmpty() || ReadwiserBridge.isTrustedOriginUrl(url)) {
                return wv;
            }
            return null;
        }
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                WebView found = findMainWebView(vg.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private void triggerAutoSyncAsync(Context appCtx) {
        if (ReadestConfigStore.isConfigured(appCtx) && ReadestConfigStore.isAutoSync(appCtx)) {
            SYNC_EXEC.execute(() -> performSync(appCtx, false));
        }
        if (ReadestConfigStore.isGdSyncEnabled(appCtx)
                && ReadestConfigStore.isGdSyncAuto(appCtx)
                && ReadestConfigStore.isGdConfigured(appCtx)) {
            SYNC_EXEC.execute(() -> {
                JSONObject res = GoogleDriveLibrarySync.sync(appCtx, false);
                if (!res.optBoolean("skipped", false)) {
                    log(res.optBoolean("ok", false) ? 4 : 5, Constants.TAG,
                            "Google Drive sync: " + res.optString("message", res.optString("error", "")));
                }
            });
        }
    }

    private JSONObject performSync(Context appCtx, boolean force) {
        JSONObject out = new JSONObject();
        try {
            if (!ReadestConfigStore.isConfigured(appCtx)) {
                out.put("ok", false);
                out.put("error", "Configure Cloudflare Worker URL and API Key first.");
                return out;
            }

            HighlightModels.LibrarySnapshot snapshot = ReadestLibraryReader.readLibrary(appCtx);
            if (!force && snapshot.books.isEmpty()) {
                out.put("ok", true);
                out.put("skipped", true);
                out.put("message", "No local books found yet; skipped automatic sync.");
                return out;
            }
            String hash = ReadestLibraryReader.computeFingerprint(snapshot);

            if (!force && hash.equals(ReadestConfigStore.getLastSyncHash(appCtx))) {
                out.put("ok", true);
                out.put("skipped", true);
                out.put("message", "Already up to date (" + snapshot.books.size()
                        + " books, " + snapshot.totalHighlights() + " highlights)");
                return out;
            }

            CloudflareClient.ApiResponse resp = CloudflareClient.syncSnapshot(
                    ReadestConfigStore.getWorkerUrl(appCtx),
                    ReadestConfigStore.getApiKey(appCtx),
                    snapshot
            );
            JSONObject json = resp.asJsonObject();
            long now = System.currentTimeMillis();
            if (resp.isOk() && json.optBoolean("ok", true)) {
                String msg = "Synced " + snapshot.books.size() + " book(s), "
                        + snapshot.totalHighlights() + " highlight(s) to Cloudflare D1";
                ReadestConfigStore.saveSyncResult(appCtx, true, msg, hash, now);
                log(4, Constants.TAG, msg);
                json.put("ok", true);
                json.put("message", msg);
            } else {
                String err = json.optString("error", "HTTP " + resp.statusCode);
                ReadestConfigStore.saveSyncResult(appCtx, false, "Sync failed: " + err, null, now);
                log(5, Constants.TAG, "Cloudflare sync failed: " + err);
            }
            return json;
        } catch (Throwable t) {
            String err = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            ReadestConfigStore.saveSyncResult(
                    appCtx, false, "Sync error: " + err, null, System.currentTimeMillis());
            try {
                out.put("ok", false);
                out.put("error", err);
            } catch (JSONException ignored) {
            }
            return out;
        }
    }
}
