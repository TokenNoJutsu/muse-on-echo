package desk.voice;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

/** Full-screen Voice Desk. Shows one origin only: the Mac, reached over USB by adb reverse. */
public class Screen extends Activity {
    private static final String ORIGIN = "http://127.0.0.1:8765";
    private static final String MUSE = "com.musenative.app";
    private static final int RETRY_MS = 3000;
    private static final int ASK_MIC = 1;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable load = this::load;
    private final Runnable hideBars = this::hideBars;
    private WebView web;
    private TextView waiting;
    private boolean failed;
    private String stockAgent;
    private PermissionRequest pending;
    private final BroadcastReceiver micSwitch = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { tellMic(); }
    };

    private static boolean ours(Uri uri) {
        return uri != null && "http".equals(uri.getScheme())
                && "127.0.0.1".equals(uri.getHost()) && uri.getPort() == 8765;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        build();
        registerReceiver(micSwitch, new IntentFilter(AudioManager.ACTION_MICROPHONE_MUTE_CHANGED));
    }

    /** The button on top cuts the microphone in hardware. Recording then yields silence, so the page must know. */
    private void tellMic() {
        boolean off = getSystemService(AudioManager.class).isMicrophoneMute();
        web.evaluateJavascript("window.deskMic && deskMic(" + off + ")", null);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void build() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        stockAgent = settings.getUserAgentString();
        settings.setUserAgentString(agent());
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        root.addView(web);
        waiting = new TextView(this);
        waiting.setText("Voice Desk is waiting for the Mac.\nCheck the USB cable, or start Voice Desk on the Mac.");
        waiting.setTextColor(0xFFE8E4DA);
        waiting.setTextSize(22);
        waiting.setGravity(Gravity.CENTER);
        waiting.setBackgroundColor(Color.BLACK);
        root.addView(waiting);
        setContentView(root);
        // Android can leave the navigation bar up when the Home button brings this screen back.
        getWindow().getDecorView().setOnSystemUiVisibilityChangeListener(shown -> {
            handler.removeCallbacks(hideBars);
            if ((shown & View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) == 0) handler.postDelayed(hideBars, 1500);
        });
        load();
    }

    private void load() {
        failed = false;
        web.loadUrl(ORIGIN + "/");
    }

    /** Tells the page it runs on the Echo, and whether the Muse app is installed beside it. */
    private String agent() {
        boolean muse = getPackageManager().getLaunchIntentForPackage(MUSE) != null;
        return stockAgent + " VoiceDeskEcho/1" + (muse ? " Muse" : "");
    }

    @Override protected void onResume() {
        super.onResume();
        String now = agent();
        if (!now.equals(web.getSettings().getUserAgentString())) {
            web.getSettings().setUserAgentString(now);
            load();
        }
        tellMic();
        handler.postDelayed(hideBars, 1000);
    }

    private void retry() {
        failed = true;
        waiting.setVisibility(View.VISIBLE);
        handler.removeCallbacks(load);
        handler.postDelayed(load, RETRY_MS);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) hideBars();
    }

    private void hideBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
    }

    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (code != ASK_MIC || pending == null) return;
        PermissionRequest request = pending;
        pending = null;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) grant(request);
        else request.deny();
    }

    private static void grant(PermissionRequest request) {
        request.grant(new String[] {PermissionRequest.RESOURCE_AUDIO_CAPTURE});
    }

    @Override protected void onDestroy() {
        unregisterReceiver(micSwitch);
        handler.removeCallbacksAndMessages(null);
        web.destroy();
        super.onDestroy();
    }

    private class Client extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (ours(uri)) return false;
            if ("desk://muse".equals(uri.toString()) && request.hasGesture()) {
                Intent open = getPackageManager().getLaunchIntentForPackage(MUSE);
                if (open != null) startActivity(open);
            }
            return true;   // never leave the Mac's own page
        }

        @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request.isForMainFrame()) retry();
        }

        @Override public void onPageFinished(WebView view, String url) {
            if (failed) return;
            waiting.setVisibility(View.GONE);
            tellMic();
        }

        @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            handler.removeCallbacksAndMessages(null);
            recreate();
            return true;
        }
    }

    private class Chrome extends WebChromeClient {
        @Override public void onPermissionRequest(PermissionRequest request) {
            boolean audioOnly = request.getResources().length == 1
                    && PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(request.getResources()[0]);
            if (!ours(request.getOrigin()) || !audioOnly) { request.deny(); return; }
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                grant(request);
            } else {
                if (pending != null) pending.deny();
                pending = request;
                requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, ASK_MIC);
            }
        }

        @Override public void onPermissionRequestCanceled(PermissionRequest request) {
            if (request.equals(pending)) pending = null;
        }
    }
}
