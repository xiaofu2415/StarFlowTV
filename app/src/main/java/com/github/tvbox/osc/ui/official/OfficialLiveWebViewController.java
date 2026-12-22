package com.github.tvbox.osc.ui.official;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.os.SystemClock;
import android.util.Log;
import com.github.tvbox.osc.official.Yangshipin;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.http.SslError;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.webkit.WebChromeClient;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.official.OfficialLiveQualityPreference;
import com.github.tvbox.osc.official.OfficialLiveRequestTracker;
import com.github.tvbox.osc.official.LiveForegroundGate;
import com.github.tvbox.osc.official.OfficialLiveUrlPolicy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public final class OfficialLiveWebViewController {
    private static final String INTERNAL_BLANK_URL = "about:blank";
    private static final String FULLSCREEN_ASSET = "official_live_fullscreen.js";
    private static final String EXIT_WEB_FULLSCREEN_SCRIPT =
            "window.__starflowOfficialFullscreen&&window.__starflowOfficialFullscreen.exit();";
    private static final String TIMING = "StarFlowSwitch";
    private final String yspScript;
    private volatile Yangshipin route;
    private int generation;
    private long startedAt;
    private long pageMs;
    private boolean paused;
    private boolean bootstrapped;
    private boolean inPage;
    private boolean terminal;
    private String reported = "";
    private String original;
    private Runnable watchdog;
    private boolean originalSite;

    public interface Listener {
        void onLoading(String url);

        void onReady();

        void onResolution(String resolution);

        void onError(String message);
    }

    private final Context context;
    private final ViewGroup container;
    private final View loadingView;
    private final Listener listener;
    private final String enterWebFullscreenScript;
    private final OfficialLiveRequestTracker requestTracker = new OfficialLiveRequestTracker();
    private final LiveForegroundGate foregroundGate = new LiveForegroundGate();
    // Interception callbacks run off the UI thread and must see instance replacement.
    private volatile WebView webView;
    // Keep one blank WebView warm while an official channel is playing. This
    // avoids paying WebView construction cost on every D-pad channel switch.
    private WebView standbyWebView;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private int normalSystemUiVisibility;
    private boolean webFullscreenActive;
    private boolean readyNotified;
    private boolean released;
    private String qualityPreference = "highest";

    public OfficialLiveWebViewController(@NonNull Context context,
                                         @NonNull ViewGroup container,
                                         @NonNull Listener listener) {
        this.context = context;
        this.yspScript = readAsset(context, "official_ysp.js");
        this.container = container;
        this.listener = listener;
        this.loadingView = container.findViewById(R.id.officialLiveWebLoading);
        this.enterWebFullscreenScript = readAsset(context, FULLSCREEN_ASSET);
        hideSurface();
    }

    public void setQualityPreference(String preference) {
        qualityPreference = normalizeQualityPreference(preference);
        WebView view = webView;
        if (view != null && requestTracker.isActive()) {
            if (route == null) applyQualityPreference(view);
        }
    }

    public void load(String pageUrl) {
        foregroundGate.runWhenForeground(() -> loadNow(pageUrl));
    }

    private void loadNow(String pageUrl) {
        if (released) {
            listener.onError("央视直播页面已释放");
            return;
        }
        if (!OfficialLiveUrlPolicy.isAllowedNavigationUrl(pageUrl)) {
            stop();
            listener.onError("已拦截非央视官方直播页面");
            return;
        }

        original = pageUrl.trim();
        startedAt = SystemClock.elapsedRealtime();
        originalSite = false;
        Yangshipin next = Yangshipin.find(original);
        boolean reuse = route != null && next != null && route != next && readyNotified
                && !terminal && webFullscreenActive && webView != null && requestTracker.isActive();
        route = next;
        if (reuse) {
            WebView view = webView;
            int ticket = beginAttempt(true);
            requestTracker.begin(next.url);
            listener.onLoading(original);
            if (!current(view, ticket)) return;
            setLoadingVisible(true);
            view.evaluateJavascript("!!(window.__starflowYsp && window.__starflowYsp.start("
                    + next.arguments() + ",true))", result -> {
                if (!current(view, ticket)) return;
                if (!"true".equals(result)) {
                    openDocument(next.url);
                    return;
                }
                poll(view, ticket);
            });
            return;
        }
        openDocument(next == null ? original : next.url);
    }

    private void openDocument(String pageUrl) {
        int ticket = beginAttempt(false);
        // Official-to-official switching rotates between two WebView instances.
        // Callbacks from the parked instance are rejected by the existing
        // "view != webView" guard, while the next channel avoids cold WebView setup.
        boolean replacingActivePage = requestTracker.stop();
        hideCustomView();
        webFullscreenActive = false;
        readyNotified = false;

        if (replacingActivePage && webView != null) {
            WebView oldView = webView;
            WebView nextView = standbyWebView;
            standbyWebView = null;
            if (nextView == null) nextView = createAttachedWebView();
            webView = nextView;
            parkAsStandby(oldView);
        } else {
            ensureWebView();
        }

        WebView view = webView;
        String requestedUrl = pageUrl.trim();
        requestTracker.begin(requestedUrl);
        container.setVisibility(View.VISIBLE);
        view.setVisibility(View.VISIBLE);
        view.onResume();
        setLoadingVisible(true);
        // Preserve the catalog address for retries, even after switching providers.
        listener.onLoading(original);
        // Listener code may synchronously stop, release, or start another load.
        if (!current(view, ticket)) return;
        WebSettings settings = view.getSettings();
        String ua = WebSettings.getDefaultUserAgent(context);
        if (route != null) {
            // Request the desktop TV layout while preserving the WebView's Chromium version.
            ua = ua.replaceFirst("\\([^)]*\\)", "(X11; Linux x86_64)")
                    .replace(" Mobile ", " ").replace("Version/4.0 ", "");
        }
        settings.setUserAgentString(ua);
        settings.setMixedContentMode(route == null ? WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                : WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        view.loadUrl(requestedUrl);
    }

    public void onPause() {
        paused = true;
        generation++;
        cancelTimeout();
        foregroundGate.onPause();
        if (webView != null) webView.onPause();
    }

    public void onResume() {
        paused = false;
        if (requestTracker.isActive() && !terminal) {
            if (!readyNotified) {
                startedAt = SystemClock.elapsedRealtime();
                pageMs = -1;
                armTimeout(generation);
            }
            if (bootstrapped) poll(webView, generation);
        }
        foregroundGate.onResume();
        if (webView != null && requestTracker.isActive()) webView.onResume();
    }

    public void stop() {
        invalidate();
        foregroundGate.clearPending();
        boolean hadActiveRequest = requestTracker.stop();
        hideCustomView();
        webFullscreenActive = false;
        if (webView != null) {
            webView.stopLoading();
            if (hadActiveRequest) webView.loadUrl(INTERNAL_BLANK_URL);
            webView.onPause();
            webView.setVisibility(View.GONE);
        }
        // Leaving the official group should not keep an extra renderer alive.
        WebView standby = standbyWebView;
        standbyWebView = null;
        destroyWebView(standby);
        readyNotified = false;
        hideSurface();
    }

    public void release() {
        if (released) return;
        released = true;
        invalidate();
        foregroundGate.onDestroy();
        requestTracker.stop();
        hideCustomView();
        webFullscreenActive = false;
        hideSurface();

        WebView view = webView;
        WebView standby = standbyWebView;
        webView = null;
        standbyWebView = null;
        destroyWebView(view);
        destroyWebView(standby);
    }

    public boolean isShowing() {
        return requestTracker.isActive() && !released && webView != null
                && container.getVisibility() == View.VISIBLE;
    }

    private void ensureWebView() {
        if (webView != null || released) return;
        webView = createAttachedWebView();
    }

    private WebView createAttachedWebView() {
        WebView view = createWebView(context);
        container.addView(view, 0, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        view.setVisibility(View.GONE);
        view.onPause();
        return view;
    }

    private void ensureStandbyWebView() {
        if (released || standbyWebView != null) return;
        standbyWebView = createAttachedWebView();
    }

    private void parkAsStandby(@Nullable WebView view) {
        if (view == null || view == webView) return;
        view.stopLoading();
        view.loadUrl(INTERNAL_BLANK_URL);
        view.onPause();
        view.setVisibility(View.GONE);
        WebView previousStandby = standbyWebView;
        standbyWebView = view;
        if (previousStandby != null && previousStandby != view) {
            destroyWebView(previousStandby);
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView createWebView(Context context) {
        WebView view = new WebView(context);
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        // Preserve the Chromium HTTP cache between official channel switches.
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setSupportMultipleWindows(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        // CCTV's official player still emits legacy http:// media/API URLs.
        // shouldInterceptRequest below constrains those mixed resources to the
        // explicit official/CDN host allowlist; the page itself is HTTPS-only.
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        view.setBackgroundColor(Color.BLACK);
        view.setWebChromeClient(new OfficialWebChromeClient());
        // Keep D-pad/confirm events on the Activity's existing live-control path.
        view.setFocusable(false);
        view.setFocusableInTouchMode(false);
        view.setWebViewClient(new OfficialWebViewClient());
        return view;
    }

    /** Returns true when the Back key only needs to leave official video fullscreen. */
    public boolean handleBackPressed() {
        if (customView != null) {
            hideCustomView();
            exitWebFullscreen();
            return true;
        }
        return exitWebFullscreen();
    }

    private void enterWebFullscreen(WebView view) {
        if (enterWebFullscreenScript.isEmpty() || view != webView) return;
        webFullscreenActive = true;
        view.evaluateJavascript(enterWebFullscreenScript, null);
    }

    private void applyQualityPreference(WebView view) {
        if (view == null || view != webView) return;
        view.evaluateJavascript(
                "window.__starflowOfficialFullscreen&&window.__starflowOfficialFullscreen.setQuality('"
                        + qualityPreference + "');", null);
    }

    private void cancelTimeout() {
        if (watchdog != null) container.removeCallbacks(watchdog);
        watchdog = null;
    }

    private void invalidate() {
        generation++;
        cancelTimeout();
        route = null;
        terminal = true;
        bootstrapped = false;
    }

    private int beginAttempt(boolean reuse) {
        generation++;
        inPage = reuse;
        terminal = false;
        bootstrapped = reuse;
        readyNotified = false;
        reported = "";
        pageMs = reuse ? 0 : -1;
        armTimeout(generation);
        return generation;
    }

    private boolean current(WebView view, int ticket) {
        return !released && !terminal && ticket == generation && view != null
                && view == webView && requestTracker.isActive();
    }

    private void armTimeout(int ticket) {
        cancelTimeout();
        watchdog = () -> {
            if (!current(webView, ticket) || readyNotified || paused) return;
            Log.i(TIMING, "timeout ms=" + (SystemClock.elapsedRealtime() - startedAt)
                    + " inPage=" + inPage + " pageMs=" + pageMs);
            if (route != null && route.fallback == null && inPage) {
                openDocument(route.url);
            } else {
                fail("央视直播未收到视频首帧");
            }
        };
        container.postDelayed(watchdog, route == null ? 12000L : (inPage ? 4500L : 6500L));
    }

    private void bootstrapVisiblePage(WebView view) {
        int ticket = generation;
        if (!current(view, ticket) || bootstrapped) return;
        bootstrapped = true;
        pageMs = SystemClock.elapsedRealtime() - startedAt;
        setLoadingVisible(false);
        if (route == null) {
            enterWebFullscreen(view);
            applyQualityPreference(view);
        } else {
            webFullscreenActive = true;
            view.evaluateJavascript(yspScript + "\nwindow.__starflowYsp.start("
                    + route.arguments() + ",false);", null);
        }
        poll(view, ticket);
        view.post(() -> {
            if (current(view, ticket) && !paused) ensureStandbyWebView();
        });
    }

    private void poll(WebView view, int ticket) {
        if (!current(view, ticket) || paused || !webFullscreenActive) return;
        String script = route == null
                ? "window.__starflowOfficialFullscreen && window.__starflowOfficialFullscreen.frameSize()"
                : "window.__starflowYsp && window.__starflowYsp.status('" + route.url
                    + "'," + "highest".equals(qualityPreference) + ")";
        view.evaluateJavascript(script, result -> {
            if (!current(view, ticket) || paused || !webFullscreenActive) return;
            String size = decodeJavascriptString(result);
            if ("restricted".equals(size) || "low".equals(size)) {
                terminal = true;
                cancelTimeout();
                setLoadingVisible(false);
                Log.i(TIMING, "stopped reason=" + size + " channel=" + (route == null ? "CCTV" : route.label));
                return;
            }
            if (size.matches("[1-9][0-9]{1,4}×[1-9][0-9]{1,4}")) {
                if (!readyNotified) {
                    readyNotified = true;
                    cancelTimeout();
                    setLoadingVisible(false);
                    long elapsed = SystemClock.elapsedRealtime() - startedAt;
                    Log.i(TIMING, "frame ms=" + elapsed + " pageMs=" + pageMs
                            + " inPage=" + inPage + " fallback=" + originalSite
                            + " channel=" + (route == null ? original : route.label) + " size=" + size);
                    listener.onReady();
                }
                if (!current(view, ticket)) return;
                if (!size.equals(reported)) {
                    reported = size;
                    listener.onResolution(route != null && route.fallback == null
                            && !size.equals("3840×2160") ? size + "（实际画质）" : size);
                }
            }
            if (current(view, ticket)) {
                container.postDelayed(() -> poll(view, ticket), readyNotified ? 1000L : 120L);
            }
        });
    }

    private static String normalizeQualityPreference(String preference) {
        return OfficialLiveQualityPreference.normalize(preference);
    }

    private static String decodeJavascriptString(String value) {
        if (value == null || "null".equals(value)) return "";
        String result = value.trim();
        if (result.length() >= 2 && result.startsWith("\"") && result.endsWith("\"")) {
            result = result.substring(1, result.length() - 1);
        }
        return result.replace("\\u00d7", "×").replace("\\u00D7", "×");
    }

    private boolean exitWebFullscreen() {
        if (!webFullscreenActive) return false;
        webFullscreenActive = false;
        WebView view = webView;
        cancelTimeout();
        setLoadingVisible(false);
        if (view != null) view.evaluateJavascript(route == null ? EXIT_WEB_FULLSCREEN_SCRIPT
                : "window.__starflowYsp&&window.__starflowYsp.exit()", null);
        return true;
    }

    private void showCustomView(View view, WebChromeClient.CustomViewCallback callback) {
        if (view == null || customView != null) {
            if (callback != null) callback.onCustomViewHidden();
            return;
        }
        if (!(context instanceof Activity)) {
            if (callback != null) callback.onCustomViewHidden();
            return;
        }
        View decorView = ((Activity) context).getWindow().getDecorView();
        if (!(decorView instanceof ViewGroup)) {
            if (callback != null) callback.onCustomViewHidden();
            return;
        }

        customView = view;
        customViewCallback = callback;
        normalSystemUiVisibility = decorView.getSystemUiVisibility();
        ViewParent parent = view.getParent();
        if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(view);
        view.setBackgroundColor(Color.BLACK);
        ViewGroup decorGroup = (ViewGroup) decorView;
        decorGroup.addView(view, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        decorView.setSystemUiVisibility(fullscreenSystemUiVisibility());
    }

    private void hideCustomView() {
        if (customView == null) return;
        View view = customView;
        WebChromeClient.CustomViewCallback callback = customViewCallback;
        customView = null;
        customViewCallback = null;
        ViewParent parent = view.getParent();
        if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(view);
        if (context instanceof Activity) {
            View decorView = ((Activity) context).getWindow().getDecorView();
            decorView.setSystemUiVisibility(normalSystemUiVisibility);
        }
        if (callback != null) callback.onCustomViewHidden();
    }

    private int fullscreenSystemUiVisibility() {
        return View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
    }

    private void hideSurface() {
        setLoadingVisible(false);
        container.setVisibility(View.GONE);
    }

    private void setLoadingVisible(boolean visible) {
        if (loadingView != null) {
            loadingView.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private void fail(String message) {
        if (released || terminal || !requestTracker.isActive()) return;
        if (!readyNotified && route != null && route.fallback != null) {
            String fallback = route.fallback;
            route = null;
            originalSite = true;
            openDocument(fallback);
            return;
        }
        stop();
        listener.onError(message);
    }

    private boolean shouldBlockMainFrameNavigation(String url) {
        if (!requestTracker.isActive()) return !INTERNAL_BLANK_URL.equals(url);
        boolean blocked = !allowedDocument(url);
        if (blocked) fail("已拦截非央视官方直播页面");
        return blocked;
    }

    private boolean allowedDocument(String url) {
        Yangshipin active = route;
        return active != null ? active.url.equals(url)
                : !Yangshipin.isPlayer(url) && OfficialLiveUrlPolicy.isAllowedNavigationUrl(url);
    }

    private boolean isAllowedInterceptedRequest(String url, boolean mainFrame) {
        if (!requestTracker.isActive()) return INTERNAL_BLANK_URL.equals(url);
        if (mainFrame) {
            return allowedDocument(url);
        }
        return route == null ? OfficialLiveUrlPolicy.isAllowedResourceUrl(url)
                : Yangshipin.allowedResource(url);
    }

    private static WebResourceResponse emptyResponse() {
        return new WebResourceResponse(
                "text/plain",
                StandardCharsets.UTF_8.name(),
                new ByteArrayInputStream(new byte[0]));
    }

    private static String readAsset(Context context, String name) {
        try (InputStream input = context.getAssets().open(name);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            return "";
        }
    }

    private void destroyWebView(@Nullable WebView view) {
        if (view == null) return;
        view.stopLoading();
        view.onPause();
        view.clearHistory();
        view.removeAllViews();
        container.removeView(view);
        view.destroy();
    }

    private void destroyCrashedWebView(WebView view) {
        container.removeView(view);
        view.destroy();
    }

    private final class OfficialWebViewClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            if (view != webView) return true;
            String url = request.getUrl().toString();
            return request.isForMainFrame()
                    ? shouldBlockMainFrameNavigation(url)
                    : !isAllowedInterceptedRequest(url, false);
        }

        @SuppressWarnings("deprecation")
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            if (view != webView) return true;
            if (!requestTracker.isActive()) return !INTERNAL_BLANK_URL.equals(url);
            // API 23 cannot identify iframe navigation: only block/allow, never fail.
            return !allowedDocument(url);
        }

        @Nullable
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            if (view != webView) return emptyResponse();
            return isAllowedInterceptedRequest(
                    request.getUrl().toString(), request.isForMainFrame()) ? null : emptyResponse();
        }

        @Nullable
        @SuppressWarnings("deprecation")
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
            if (view != webView) return emptyResponse();
            return isAllowedInterceptedRequest(url, false) ? null : emptyResponse();
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            if (view != webView || !allowedDocument(url)) return;
            boolean transitioned = !requestTracker.matches(url);
            if (!requestTracker.transition(url)) return;
            setLoadingVisible(true);
            if (transitioned) listener.onLoading(url);
        }

        @Override
        public void onPageCommitVisible(WebView view, String url) {
            if (view != webView) return;
            if (!requestTracker.matches(url)) return;
            // Do not wait for recommendation images/analytics/subresources to finish.
            // The injected script already retries until the actual player/video exists.
            bootstrapVisiblePage(view);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (view != webView) return;
            if (!requestTracker.matches(url)) return;
            // Fallback for WebView implementations where commit-visible is delayed.
            bootstrapVisiblePage(view);
        }

        @Override
        public void onReceivedError(WebView view,
                                    WebResourceRequest request,
                                    WebResourceError error) {
            if (view != webView) return;
            if (request.isForMainFrame()
                    && requestTracker.matches(request.getUrl().toString())) {
                fail("央视直播页面加载失败：" + error.getDescription());
            }
        }

        @Override
        public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
            if (view != webView) {
                handler.cancel();
                return;
            }
            handler.cancel();
            if (requestTracker.matches(error.getUrl())) {
                fail("央视直播页面 SSL 校验失败");
            }
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            if (view != webView) {
                if (view == standbyWebView) {
                    standbyWebView = null;
                    destroyCrashedWebView(view);
                }
                return true;
            }
            boolean notifyListener = !released && requestTracker.isActive();
            invalidate();
            requestTracker.stop();
            hideCustomView();
            webFullscreenActive = false;
            webView = null;
            hideSurface();
            destroyCrashedWebView(view);
            if (notifyListener) {
                listener.onError("央视直播页面渲染进程已退出");
            }
            return true;
        }
    }

    private final class OfficialWebChromeClient extends WebChromeClient {
        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            showCustomView(view, callback);
        }

        @SuppressWarnings("deprecation")
        @Override
        public void onShowCustomView(View view, int requestedOrientation, CustomViewCallback callback) {
            showCustomView(view, callback);
        }

        @Override
        public void onHideCustomView() {
            hideCustomView();
        }
    }
}
