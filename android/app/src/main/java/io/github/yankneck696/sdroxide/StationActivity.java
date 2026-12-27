package io.github.yankneck696.sdroxide;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioManager;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.security.SecureRandom;

/** One station, full screen: its own web client in a WebView. */
public final class StationActivity extends Activity {
    static final String SLOT = "slot";
    private static final int LOCAL_PORT = 4950;
    private static final int PICK_FILE = 1;
    private static final int ASK_MIC = 2;
    /** How long a file picker may cover the page before the station is let go. */
    private static final long PICK_MS = 120_000;

    /**
     * Two things the page needs from an app that a browser would do itself.
     *
     * <p>A WebView can't save a blob download, so a click on one is handed to the app; the blob is
     * noted when its address is made because the client revokes that address straight after the
     * click. And the page's sound starts at the first tap, so it is given one: the audio bridge is
     * what listens for a click on the window itself.
     */
    private static final String PAGE_HELP = "(function(){if(window.__sdroxideApp)return;"
            + "window.__sdroxideApp=1;var blobs=new Map(),make=URL.createObjectURL,"
            + "click=HTMLAnchorElement.prototype.click;"
            + "URL.createObjectURL=function(b){var u=make.call(URL,b);if(b instanceof Blob){"
            + "blobs.set(u,b);if(blobs.size>4)blobs.delete(blobs.keys().next().value);}return u;};"
            + "HTMLAnchorElement.prototype.click=function(){var b=blobs.get(this.href),n=this.download;"
            + "if(!b||!n)return click.call(this);blobs.delete(this.href);var r=new FileReader();"
            + "r.onload=function(){SdroxideApp.save(n,b.type,r.result.slice(r.result.indexOf(',')+1));};"
            + "r.readAsDataURL(b);};window.dispatchEvent(new Event('click'));})()";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable letGo = this::disconnect;
    private Station station;
    private Address address;
    private FrameLayout root;
    private WebView page;
    /** The solar view, over the radio. */
    private WebView popup;
    private Relay relay;
    private String home;
    private boolean connected;
    private boolean picking;
    private ValueCallback<Uri[]> picked;
    private PermissionRequest wantsMic;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        station = Station.find(this, getIntent().getIntExtra(SLOT, -1));
        try {
            if (station != null) address = Address.parse(station.address);
        } catch (IllegalArgumentException e) {
            station = null;
        }
        if (station == null) {
            finish();
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getAttributes().layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(0x0a, 0x0a, 0x0a));
        // Keeps the page clear of the camera cutout and above the keyboard.
        root.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets b = in.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(b.left, b.top, b.right, b.bottom);
                return WindowInsets.CONSUMED;
            }
            v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                    in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            return in.consumeSystemWindowInsets();
        });
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        page = newWebView();
        root.addView(page);
    }

    @Override
    protected void onStart() {
        super.onStart();
        main.removeCallbacks(letGo);
        if (station != null && !connected) connect();
    }

    /**
     * Leaving lets the station go. The page stops running once it is out of sight, so a transmitter
     * left keyed would have nobody at the key; and a station takes one client at a time.
     */
    @Override
    protected void onStop() {
        super.onStop();
        if (picking) main.postDelayed(letGo, PICK_MS);
        else disconnect();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(letGo);
        disconnect();
        if (page != null) page.destroy();
        super.onDestroy();
    }

    private void connect() {
        connected = true;
        String query = station.webgl ? "?gfx=webgl" : "";
        if (address.https) {
            home = address.url() + query;
        } else {
            byte[] random = new byte[24];
            new SecureRandom().nextBytes(random);
            String token = Base64.encodeToString(random,
                    Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            String origin = "http://127.0.0." + station.slot + ":" + LOCAL_PORT;
            home = origin + address.path + query;
            try {
                InetAddress local = InetAddress.getByAddress(
                        new byte[] {127, 0, 0, (byte) station.slot});
                relay = new Relay(local, LOCAL_PORT, address.dialHost(), address.port, token);
            } catch (IOException e) {
                showMessage("Another app is using port " + LOCAL_PORT
                        + " on this phone, which SDRoxide needs. Close it and try again.");
                return;
            }
            CookieManager.getInstance().setCookie(origin,
                    Relay.COOKIE + "=" + token + "; Path=/; HttpOnly; SameSite=Strict");
        }
        page.onResume();
        page.loadUrl(home);
    }

    private void disconnect() {
        connected = false;
        closePopup();
        if (relay != null) {
            relay.close();
            relay = null;
        }
        // Over HTTPS there is no relay to cut, and leaving the page is what closes its socket.
        if (page != null) page.loadUrl("about:blank");
        CookieManager.getInstance().flush();
    }

    private void showMessage(String html) {
        page.loadDataWithBaseURL(null, Relay.page(html), "text/html", "utf-8", null);
    }

    private boolean ours(Uri u) {
        Uri h = Uri.parse(home);
        return h.getScheme().equals(u.getScheme()) && h.getAuthority().equals(u.getAuthority());
    }

    private void openOutside(Uri u) {
        if (!"http".equals(u.getScheme()) && !"https".equals(u.getScheme())) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, u).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException e) {
            toast("No browser to open that link");
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView newWebView() {
        WebView w = new WebView(this);
        w.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        w.setBackgroundColor(Color.rgb(0x0a, 0x0a, 0x0a));
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(100);
        w.addJavascriptInterface(new Saver(), "SdroxideApp");
        w.setWebViewClient(new Client());
        w.setWebChromeClient(new Chrome());
        return w;
    }

    private void closePopup() {
        if (popup == null) return;
        root.removeView(popup);
        popup.destroy();
        popup = null;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private final class Client extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            if (ours(r.getUrl())) return false;
            openOutside(r.getUrl());
            if (v == popup) main.post(StationActivity.this::closePopup);
            return true;
        }

        @Override
        public void onPageFinished(WebView v, String url) {
            if (home != null && ours(Uri.parse(url))) v.evaluateJavascript(PAGE_HELP, null);
            // Shown only now, so a link that goes to the browser never flashes up here.
            if (v == popup && ours(Uri.parse(url))) v.setVisibility(View.VISIBLE);
        }

        @Override
        public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
            if (!r.isForMainFrame() || v != page || !connected) return;
            showMessage("Can't open " + android.text.TextUtils.htmlEncode(address.toString()) + ".<br><br>"
                    + android.text.TextUtils.htmlEncode(e.getDescription().toString())
                    + "<br><br>Go back and open the station to try again.");
        }

        @Override
        public void onReceivedSslError(WebView v, SslErrorHandler h, SslError e) {
            h.cancel();
            if (v == page && connected)
                showMessage("The certificate at " + android.text.TextUtils.htmlEncode(address.toString())
                        + " isn't one this phone trusts, so nothing was sent to it.<br><br>Give the "
                        + "station a trusted certificate, or use its plain address over a VPN.");
        }

        @Override
        public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            // The WebView is finished with once its process is; a new one starts clean.
            toast("The display stopped and was restarted");
            root.removeAllViews();
            if (popup != null) popup.destroy();
            popup = null;
            page.destroy();
            page = newWebView();
            root.addView(page);
            if (connected) {
                disconnect();
                connect();
            }
            return true;
        }
    }

    private final class Chrome extends WebChromeClient {
        /** SOLAR opens over the radio; any other link goes to the browser. */
        @Override
        public boolean onCreateWindow(WebView v, boolean dialog, boolean gesture, Message result) {
            closePopup();
            popup = newWebView();
            popup.setVisibility(View.INVISIBLE);
            root.addView(popup);
            ((WebView.WebViewTransport) result.obj).setWebView(popup);
            result.sendToTarget();
            return true;
        }

        @Override
        public void onCloseWindow(WebView v) {
            if (v == popup) closePopup();
        }

        @Override
        public void onPermissionRequest(PermissionRequest r) {
            boolean mic = false;
            for (String what : r.getResources())
                mic |= PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(what);
            if (!mic || !ours(r.getOrigin())) {
                r.deny();
            } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED) {
                r.grant(new String[] {PermissionRequest.RESOURCE_AUDIO_CAPTURE});
            } else {
                if (wantsMic != null) wantsMic.deny();
                wantsMic = r;
                requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, ASK_MIC);
            }
        }

        @Override
        public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> done, FileChooserParams p) {
            if (picked != null) picked.onReceiveValue(null);
            picked = done;
            // Any type: Android has none for .adi, and would grey the file out.
            Intent i = new Intent(Intent.ACTION_GET_CONTENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            try {
                startActivityForResult(i, PICK_FILE);
                picking = true;
            } catch (ActivityNotFoundException e) {
                picked = null;
                return false;
            }
            return true;
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request != PICK_FILE) return;
        picking = false;
        if (picked != null)
            picked.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
        picked = null;
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        if (request != ASK_MIC || wantsMic == null) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            wantsMic.grant(new String[] {PermissionRequest.RESOURCE_AUDIO_CAPTURE});
        } else {
            wantsMic.deny();
            toast("Without the microphone you can listen, but not talk");
        }
        wantsMic = null;
    }

    /** Puts an exported file in Downloads. */
    private final class Saver {
        @JavascriptInterface
        public void save(String name, String type, String base64) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name.replaceAll("[/\\\\:*?\"<>|]", "_"));
            // Android adds the extension it thinks a known type should have; this keeps the name.
            v.put(MediaStore.MediaColumns.MIME_TYPE,
                    type.startsWith("image/") ? type : "application/octet-stream");
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri file = null;
            String said;
            try {
                file = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (file == null) throw new IOException("no file");
                try (OutputStream out = getContentResolver().openOutputStream(file)) {
                    out.write(Base64.decode(base64, Base64.DEFAULT));
                }
                v.clear();
                v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                getContentResolver().update(file, v, null, null);
                said = "Saved " + name + " to Downloads";
            } catch (IOException | RuntimeException e) {
                if (file != null) getContentResolver().delete(file, null, null);
                said = "Couldn't save " + name;
            }
            String s = said;
            main.post(() -> toast(s));
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (popup != null) {
            closePopup();
            return;
        }
        new AlertDialog.Builder(this)
                .setMessage("Disconnect from " + station.name + "?")
                .setPositiveButton("Disconnect", (d, w) -> finish())
                .setNegativeButton("Stay", null)
                .show();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus) return;
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            c.setSystemBarsBehavior(
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            c.hide(WindowInsets.Type.systemBars());
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }
}
