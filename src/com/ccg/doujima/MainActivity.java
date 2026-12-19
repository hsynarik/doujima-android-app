package com.ccg.doujima;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.StatusBarManager;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    public static final String EXTRA_OPEN_SECTION = "open_section";

    private static final String PREFS        = "doujima_app_prefs";
    private static final String KEY_LAST_IP  = "last_ip";
    private static final String KEY_AUDIO    = "audio_on";
    private static final String KEY_HAPTIC   = "haptic_on";
    private static final String KEY_MUSIC    = "music_on";
    private static final String KEY_MSRC     = "music_src";

    private static final int FILE_CHOOSER_REQ = 1042;
    private static final int PERM_REQ_CODE    = 2042;
    private static final int MAX_AUTO_RETRIES = 4;
    private static final String BLE_HUD_HOST  = "doujima-ble.local";
    private static final String BLE_HUD_URL   = "http://doujima-ble.local/";

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService bleWsExec = Executors.newSingleThreadExecutor();
    private volatile boolean bleHudMode     = false;
    private volatile boolean espWifiLiveNow = false;
    private volatile String  espLiveWifiIp  = "";

    private WebView webView;
    private LinearLayout connectOverlay;
    private TextView topStatusText;
    private TextView overlayStatusText;
    private TextView overlayDetailText;
    private TextView hotspotIndicator;
    private ProgressBar overlaySpinner;
    private EditText manualIpInput;
    private View statusDot;

    // Companion Action Bar Buttons (Music, Audio, Haptic, Pocket, Battery)
    private Button btnMusicToggle;
    private Button btnMusicSrc;
    private Button btnAudioToggle;
    private Button btnHapticToggle;
    private Button btnPocketToggle;
    private Button btnBatteryExempt;

    private ValueCallback<Uri[]> filePathCallback;
    private String currentUrl = null;
    private String currentIp  = null;
    private boolean scanning  = false;
    private int autoRetryCount = 0;

    private boolean audioOn  = false;
    private boolean hapticOn = false;
    private boolean musicOn  = false;
    private boolean pocketOn = false;
    private boolean proxOn   = false;
    private int musicSrc     = DoujimaMirrorService.MUSIC_SRC_AUTO;

    private final Runnable bleReconnectRunnable = () -> {
        if (bleHudMode && !DoujimaBleClient.isConnected()) {
            attachBleHudStreamAsync();
        }
    };

    private final Runnable retryRunnable = () -> {
        if (currentUrl == null && !scanning) {
            runDiscoveryAttempt(autoRetryCount + 1);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().setStatusBarColor(Color.parseColor("#0A040C"));
        getWindow().setNavigationBarColor(Color.parseColor("#08030A"));

        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        audioOn  = sp.getBoolean(KEY_AUDIO, false)  || DoujimaMirrorService.sAudioEnabled;
        hapticOn = sp.getBoolean(KEY_HAPTIC, false) || DoujimaMirrorService.sHapticEnabled;
        musicOn  = sp.getBoolean(KEY_MUSIC, false)  || DoujimaMirrorService.sMusicEnabled;
        pocketOn = sp.getBoolean(DoujimaActions.KEY_POCKET_ENABLED, false) || DoujimaMirrorService.sPocketEnabled;
        proxOn   = sp.getBoolean(DoujimaQuickApi.KEY_PROX, false) || DoujimaMirrorService.sProxEnabled;
        musicSrc = sp.getInt(KEY_MSRC, DoujimaMirrorService.MUSIC_SRC_AUTO);

        buildUi();
        updateCompanionButtons();
        maybeAskBlePermissions();
        if (pocketOn || proxOn) syncMirrorService();
        startAutoRetryDiscovery();
        handleOpenSectionIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleOpenSectionIntent(intent);
    }

    private void handleOpenSectionIntent(Intent intent) {
        if (intent == null) return;
        String sec = intent.getStringExtra(EXTRA_OPEN_SECTION);
        if ("widget_config".equals(sec)) {
            uiHandler.postDelayed(this::showWidgetConfigDialog, 250);
        } else if ("pocket_config".equals(sec)) {
            uiHandler.postDelayed(this::showPocketConfigDialog, 250);
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (pocketOn || DoujimaMirrorService.sPocketEnabled) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    DoujimaMirrorService.handlePocketVolumePress(
                            this, code == KeyEvent.KEYCODE_VOLUME_UP ? 1 : -1);
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onResume() {
        super.onResume();
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        audioOn  = sp.getBoolean(KEY_AUDIO, false)  || DoujimaMirrorService.sAudioEnabled;
        hapticOn = sp.getBoolean(KEY_HAPTIC, false) || DoujimaMirrorService.sHapticEnabled;
        musicOn  = sp.getBoolean(KEY_MUSIC, false)  || DoujimaMirrorService.sMusicEnabled;
        pocketOn = sp.getBoolean(DoujimaActions.KEY_POCKET_ENABLED, false) || DoujimaMirrorService.sPocketEnabled;
        proxOn   = sp.getBoolean(DoujimaQuickApi.KEY_PROX, false) || DoujimaMirrorService.sProxEnabled;
        updateHotspotBadge();
        updateCompanionButtons();
        if (bleHudMode) {
            attachBleHudStreamAsync();
        } else if (currentUrl == null && !scanning) {
            startAutoRetryDiscovery();
        }
    }

    @Override
    protected void onPause() {
        uiHandler.removeCallbacks(bleReconnectRunnable);
        if (bleHudMode) {
            bleWsExec.execute(() -> DoujimaBleClient.setJsonStreamEnabled(MainActivity.this, false, null));
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacks(retryRunnable);
        uiHandler.removeCallbacks(bleReconnectRunnable);
        if (bleHudMode) {
            bleWsExec.execute(() -> DoujimaBleClient.setJsonStreamEnabled(MainActivity.this, false, null));
        }
        bleWsExec.shutdown();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.getVisibility() == View.VISIBLE && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private GradientDrawable pillBg(int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setStroke(dp(1), strokeColor);
        gd.setCornerRadius(dp(radiusDp));
        return gd;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#050307"));
        root.setFitsSystemWindows(true);

        // --- Satır 1: Üst Neon Glassy Bağlantı Barı ---
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable topGrad = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#1D0A14"), Color.parseColor("#120711"), Color.parseColor("#1B0912")});
        topBar.setBackground(topGrad);
        topBar.setPadding(dp(10), dp(7), dp(8), dp(6));

        statusDot = new View(this);
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(Color.parseColor("#F59E0B"));
        statusDot.setBackground(dot);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(9), dp(9));
        dotLp.setMargins(0, 0, dp(7), 0);
        topBar.addView(statusDot, dotLp);

        topStatusText = new TextView(this);
        topStatusText.setText("DOUJIMA1/2 ARANIYOR...");
        topStatusText.setTextColor(Color.parseColor("#FAF2F6"));
        topStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        topStatusText.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        topStatusText.setSingleLine(true);
        topStatusText.setEllipsize(TextUtils.TruncateAt.END);
        topBar.addView(topStatusText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnHotspot = makeBarButton("HOTSPOT", "#15382B", "#5CE0A4");
        btnHotspot.setOnClickListener(v -> openSamsungHotspotSettings());
        topBar.addView(btnHotspot);

        Button btnScan = makeBarButton("TARA", "#231222", "#B69BB8");
        btnScan.setOnClickListener(v -> {
            currentUrl = null;
            startAutoRetryDiscovery();
        });
        topBar.addView(btnScan);

        Button btnQuickTiles = makeBarButton("S23+", "#420B18", "#FF385C");
        btnQuickTiles.setOnClickListener(v -> showS23ControlCenterDialog());
        topBar.addView(btnQuickTiles);

        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // --- Satır 2: S23 Canlı Müzik + Ses/Haptik + Cep Modu + Pil Şeridi ---
        LinearLayout companionBar = new LinearLayout(this);
        companionBar.setOrientation(LinearLayout.HORIZONTAL);
        companionBar.setGravity(Gravity.CENTER_VERTICAL);
        companionBar.setBackgroundColor(Color.parseColor("#0E0610"));
        companionBar.setPadding(dp(6), dp(4), dp(6), dp(6));

        btnMusicToggle = makeChipButton("MÜZİK");
        btnMusicToggle.setOnClickListener(v -> toggleMusicSync());
        companionBar.addView(btnMusicToggle, weightedChipLp(1.05f));

        btnMusicSrc = makeChipButton("OTO");
        btnMusicSrc.setOnClickListener(v -> cycleMusicSource());
        companionBar.addView(btnMusicSrc, weightedChipLp(0.60f));

        btnAudioToggle = makeChipButton("SES");
        btnAudioToggle.setOnClickListener(v -> toggleAudioMirror());
        companionBar.addView(btnAudioToggle, weightedChipLp(0.85f));

        btnHapticToggle = makeChipButton("TİTR");
        btnHapticToggle.setOnClickListener(v -> toggleHapticMirror());
        companionBar.addView(btnHapticToggle, weightedChipLp(0.85f));

        btnPocketToggle = makeChipButton("CEP");
        btnPocketToggle.setOnClickListener(v -> togglePocketMode());
        btnPocketToggle.setOnLongClickListener(v -> {
            showPocketConfigDialog();
            return true;
        });
        companionBar.addView(btnPocketToggle, weightedChipLp(0.85f));

        btnBatteryExempt = makeChipButton("PİL");
        btnBatteryExempt.setOnClickListener(v -> requestBatteryExemption());
        companionBar.addView(btnBatteryExempt, weightedChipLp(0.60f));

        root.addView(companionBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View divider = new View(this);
        divider.setBackgroundColor(Color.parseColor("#99FF2A50"));
        root.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        // --- Ana Alan: WebView + Bağlantı Ekranı ---
        FrameLayout content = new FrameLayout(this);
        content.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#050307"));
        webView.setVisibility(View.GONE);
        configureWebView(webView);
        content.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        connectOverlay = buildConnectOverlay();
        content.addView(connectOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        root.addView(content);
        setContentView(root);
        updateHotspotBadge();
    }

    private LinearLayout.LayoutParams weightedChipLp(float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.setMargins(dp(2), 0, dp(2), 0);
        return lp;
    }

    private Button makeBarButton(String label, String bgHex, String strokeHex) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        b.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        b.setBackground(pillBg(Color.parseColor(bgHex), Color.parseColor(strokeHex), 5));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(8), dp(5), dp(8), dp(5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), 0, 0, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private Button makeChipButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.parseColor("#CFD6E1"));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        b.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(4), dp(6), dp(4), dp(6));
        b.setBackground(pillBg(Color.parseColor("#171C26"), Color.parseColor("#3B4559"), 5));
        return b;
    }

    private LinearLayout buildConnectOverlay() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(22), dp(20), dp(22), dp(20));
        box.setBackgroundColor(Color.parseColor("#090A0D"));

        TextView header = new TextView(this);
        header.setText("CCG // QUINQUE: DOUJIMA1/2");
        header.setTextColor(Color.parseColor("#EEF1F6"));
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        header.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        header.setGravity(Gravity.CENTER);
        box.addView(header);

        TextView sub = new TextView(this);
        sub.setText("GALAXY S23 TAKTİKSEL KONTROL & SES/MÜZİK AYNASI");
        sub.setTextColor(Color.parseColor("#52B788"));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        sub.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(4), 0, dp(14));
        box.addView(sub);

        hotspotIndicator = new TextView(this);
        hotspotIndicator.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        hotspotIndicator.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        hotspotIndicator.setPadding(dp(12), dp(6), dp(12), dp(6));
        hotspotIndicator.setGravity(Gravity.CENTER);
        box.addView(hotspotIndicator);

        overlaySpinner = new ProgressBar(this);
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        spLp.setMargins(0, dp(16), 0, dp(10));
        box.addView(overlaySpinner, spLp);

        overlayStatusText = new TextView(this);
        overlayStatusText.setText("Doujima1/2 aranıyor (1/4)...");
        overlayStatusText.setTextColor(Color.WHITE);
        overlayStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        overlayStatusText.setTypeface(null, Typeface.BOLD);
        overlayStatusText.setGravity(Gravity.CENTER);
        box.addView(overlayStatusText);

        overlayDetailText = new TextView(this);
        overlayDetailText.setText("Telefon Hotspot ve doujima1/2 AP ağı otomatik tekrar taranıyor.");
        overlayDetailText.setTextColor(Color.parseColor("#9AA3B2"));
        overlayDetailText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        overlayDetailText.setGravity(Gravity.CENTER);
        overlayDetailText.setPadding(0, dp(6), 0, dp(18));
        box.addView(overlayDetailText);

        Button btnOpenHotspot = new Button(this);
        btnOpenHotspot.setText("S23 MOBİL ERİŞİM NOKTASINI AÇ (HOTSPOT)");
        btnOpenHotspot.setTextColor(Color.WHITE);
        btnOpenHotspot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btnOpenHotspot.setTypeface(null, Typeface.BOLD);
        btnOpenHotspot.setBackground(pillBg(Color.parseColor("#B50811"), Color.parseColor("#FF1E38"), 7));
        btnOpenHotspot.setPadding(dp(14), dp(12), dp(14), dp(12));
        btnOpenHotspot.setOnClickListener(v -> openSamsungHotspotSettings());
        LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        b1Lp.setMargins(0, 0, 0, dp(9));
        box.addView(btnOpenHotspot, b1Lp);

        Button btnRetry = new Button(this);
        btnRetry.setText("DOUJIMA1/2'Yİ TEKRAR TARA (4× DENEME)");
        btnRetry.setTextColor(Color.WHITE);
        btnRetry.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btnRetry.setTypeface(null, Typeface.BOLD);
        btnRetry.setBackground(pillBg(Color.parseColor("#1B4332"), Color.parseColor("#52B788"), 7));
        btnRetry.setPadding(dp(14), dp(11), dp(14), dp(11));
        btnRetry.setOnClickListener(v -> startAutoRetryDiscovery());
        LinearLayout.LayoutParams b2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        b2Lp.setMargins(0, 0, 0, dp(12));
        box.addView(btnRetry, b2Lp);

        LinearLayout manualRow = new LinearLayout(this);
        manualRow.setOrientation(LinearLayout.HORIZONTAL);
        manualRow.setGravity(Gravity.CENTER_VERTICAL);

        manualIpInput = new EditText(this);
        manualIpInput.setHint("Manuel IP (örn. 192.168.4.1)");
        manualIpInput.setHintTextColor(Color.parseColor("#6B7280"));
        manualIpInput.setTextColor(Color.WHITE);
        manualIpInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        manualIpInput.setSingleLine(true);
        manualIpInput.setBackground(pillBg(Color.parseColor("#13161C"), Color.parseColor("#475569"), 6));
        manualIpInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        String savedIp = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_LAST_IP, "");
        if (!savedIp.isEmpty()) manualIpInput.setText(savedIp);
        manualRow.addView(manualIpInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnManualGo = new Button(this);
        btnManualGo.setText("BAĞLAN");
        btnManualGo.setTextColor(Color.WHITE);
        btnManualGo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        btnManualGo.setTypeface(null, Typeface.BOLD);
        btnManualGo.setBackground(pillBg(Color.parseColor("#212734"), Color.parseColor("#8D96A5"), 6));
        btnManualGo.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        goLp.setMargins(dp(8), 0, 0, 0);
        btnManualGo.setOnClickListener(v -> {
            String ip = manualIpInput.getText().toString().trim();
            if (ip.isEmpty()) return;
            uiHandler.removeCallbacks(retryRunnable);
            if (!ip.startsWith("http://") && !ip.startsWith("https://")) {
                loadEspUrl("http://" + ip + "/", ip, "Manuel");
            } else {
                loadEspUrl(ip, ip, "Manuel");
            }
        });
        manualRow.addView(btnManualGo, goLp);
        box.addView(manualRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView tip = new TextView(this);
        tip.setText("İPUCU: Samsung Modlar ve Rutinler ile 'Doujima1/2 açılınca Hotspot: Açık' kuralı eklersen, uygulama açılır açılmaz 4 kez otomatik tarayıp ESP32'ye tek dokunuşsuz bağlanır!");
        tip.setTextColor(Color.parseColor("#95D5B2"));
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tip.setBackground(pillBg(Color.parseColor("#11211B"), Color.parseColor("#2D6A4F"), 6));
        tip.setPadding(dp(12), dp(9), dp(12), dp(9));
        LinearLayout.LayoutParams tipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tipLp.setMargins(0, dp(14), 0, 0);
        box.addView(tip, tipLp);

        return box;
    }

    private void configureWebView(WebView wv) {
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setBuiltInZoomControls(false);
        ws.setDisplayZoomControls(false);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        wv.addJavascriptInterface(new DoujimaJsBridge(), "DoujimaAndroid");

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                if (req != null && req.getUrl() != null && BLE_HUD_HOST.equalsIgnoreCase(req.getUrl().getHost())) {
                    return serveBundledBleHudAsset(req.getUrl().getPath());
                }
                return super.shouldInterceptRequest(view, req);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                connectOverlay.setVisibility(View.GONE);
                webView.setVisibility(View.VISIBLE);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                if (req != null && req.isForMainFrame()) {
                    runOnUiThread(() -> {
                        bleHudMode = false;
                        currentUrl = null;
                        webView.setVisibility(View.GONE);
                        connectOverlay.setVisibility(View.VISIBLE);
                        setDotColor("#E50914");
                        topStatusText.setText("BAĞLANTI KOPTU");
                        startAutoRetryDiscovery();
                    });
                }
            }
        });

        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = callback;
                try {
                    Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                    startActivityForResult(Intent.createChooser(intent, "firmware.bin Seç"), FILE_CHOOSER_REQ);
                    return true;
                } catch (Exception e) {
                    filePathCallback = null;
                    return false;
                }
            }
        });
    }

    // =========================================================================
    // COMPANION TOGGLES: MUSIC SYNC, BACKGROUND AUDIO, HAPTIC & BATTERY EXEMPT
    // =========================================================================
    private void toggleMusicSync() {
        if (!musicOn) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestNeededPermissions();
                Toast.makeText(this, "Spotify/Medya ve Mikrofon dinleme izni verip tekrar dokun.", Toast.LENGTH_LONG).show();
                return;
            }
        }
        musicOn = !musicOn;
        saveCompanionPrefs();
        updateCompanionButtons();
        syncMirrorService();
        Toast.makeText(this,
                musicOn ? "Müzik Eşlik AÇIK (Spotify/YT Music + Mikrofon → Doujima1/2)" : "Müzik Eşlik KAPALI",
                Toast.LENGTH_SHORT).show();
    }

    private void cycleMusicSource() {
        musicSrc = (musicSrc + 1) % 3;
        saveCompanionPrefs();
        updateCompanionButtons();
        if (musicOn) {
            // Restart music loop with newly chosen source
            Intent off = new Intent(this, DoujimaMirrorService.class);
            off.setAction(DoujimaMirrorService.ACTION_CONFIGURE);
            off.putExtra(DoujimaMirrorService.EXTRA_ESP_IP, currentIp != null ? currentIp : "");
            off.putExtra(DoujimaMirrorService.EXTRA_AUDIO_ON, audioOn);
            off.putExtra(DoujimaMirrorService.EXTRA_HAPTIC_ON, hapticOn);
            off.putExtra(DoujimaMirrorService.EXTRA_MUSIC_ON, false);
            off.putExtra(DoujimaMirrorService.EXTRA_MUSIC_SRC, musicSrc);
            startForegroundOrService(off);
            uiHandler.postDelayed(this::syncMirrorService, 250);
        }
        String[] labels = {"Otomatik (Spotify/Medya + Mikrofon)", "Yalnızca Telefon Medyası (Spotify/YT)", "Yalnızca Mikrofon (Ortam Sesi)"};
        Toast.makeText(this, "Müzik Kaynağı: " + labels[musicSrc], Toast.LENGTH_SHORT).show();
    }

    private void toggleAudioMirror() {
        audioOn = !audioOn;
        if (audioOn) maybeAskNotificationPermission();
        saveCompanionPrefs();
        updateCompanionButtons();
        syncMirrorService();
        Toast.makeText(this,
                audioOn ? "Arka Plan Ses Aynası AÇIK (Ekran kapalıyken de çalar)" : "Arka Plan Ses Aynası KAPALI",
                Toast.LENGTH_SHORT).show();
    }

    private void toggleHapticMirror() {
        hapticOn = !hapticOn;
        if (hapticOn) maybeAskNotificationPermission();
        saveCompanionPrefs();
        updateCompanionButtons();
        syncMirrorService();
        Toast.makeText(this,
                hapticOn ? "Arka Plan Titreşim Aynası AÇIK (Ekran kapalıyken de titrer)" : "Arka Plan Titreşim Aynası KAPALI",
                Toast.LENGTH_SHORT).show();
    }

    private void togglePocketMode() {
        pocketOn = !pocketOn;
        if (pocketOn) maybeAskNotificationPermission();
        saveCompanionPrefs();
        updateCompanionButtons();
        syncMirrorService();
        Toast.makeText(this,
                pocketOn ? "Cep Modu AÇIK! Ses+/Ses- çift basış ekran kapalıyken aktif (Uzun bas = Ayarla)"
                         : "Cep Modu KAPALI",
                Toast.LENGTH_LONG).show();
    }

    private void saveCompanionPrefs() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_AUDIO, audioOn)
                .putBoolean(KEY_HAPTIC, hapticOn)
                .putBoolean(KEY_MUSIC, musicOn)
                .putBoolean(DoujimaActions.KEY_POCKET_ENABLED, pocketOn)
                .putBoolean(DoujimaQuickApi.KEY_PROX, proxOn)
                .putInt(KEY_MSRC, musicSrc)
                .apply();
    }

    private void updateCompanionButtons() {
        if (btnMusicToggle == null) return;
        btnMusicToggle.setText(musicOn ? "MÜZİK✓" : "MÜZİK");
        btnMusicToggle.setBackground(pillBg(
                Color.parseColor(musicOn ? "#153D2E" : "#1A0D18"),
                Color.parseColor(musicOn ? "#5CE0A4" : "#4A2A3D"), 6));

        String[] srcShort = {"OTO", "MED", "MİK"};
        btnMusicSrc.setText(srcShort[musicSrc % 3]);
        btnMusicSrc.setBackground(pillBg(
                Color.parseColor("#1A0D18"), Color.parseColor("#5B3448"), 6));

        btnAudioToggle.setText(audioOn ? "SES✓" : "SES");
        btnAudioToggle.setBackground(pillBg(
                Color.parseColor(audioOn ? "#5E0A18" : "#1A0D18"),
                Color.parseColor(audioOn ? "#FF2A50" : "#4A2A3D"), 6));

        btnHapticToggle.setText(hapticOn ? "TİTR✓" : "TİTR");
        btnHapticToggle.setBackground(pillBg(
                Color.parseColor(hapticOn ? "#5E0A18" : "#1A0D18"),
                Color.parseColor(hapticOn ? "#FF2A50" : "#4A2A3D"), 6));

        if (btnPocketToggle != null) {
            btnPocketToggle.setText(pocketOn ? "CEP✓" : "CEP");
            btnPocketToggle.setBackground(pillBg(
                    Color.parseColor(pocketOn ? "#5E0A18" : "#1A0D18"),
                    Color.parseColor(pocketOn ? "#FF385C" : "#4A2A3D"), 6));
        }

        boolean ignoringBattery = isIgnoringBatteryOptimizations();
        btnBatteryExempt.setText(ignoringBattery ? "PİL✓" : "PİL!");
        btnBatteryExempt.setBackground(pillBg(
                Color.parseColor(ignoringBattery ? "#153326" : "#3A2208"),
                Color.parseColor(ignoringBattery ? "#5CE0A4" : "#FFB020"), 6));
    }

    private void syncMirrorService() {
        String ip = (currentIp != null && !currentIp.isEmpty())
                ? currentIp
                : getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_LAST_IP, "");

        Intent svc = new Intent(this, DoujimaMirrorService.class);
        if (!audioOn && !hapticOn && !musicOn && !pocketOn && !proxOn) {
            svc.setAction(DoujimaMirrorService.ACTION_STOP_ALL);
            startService(svc);
            return;
        }
        svc.setAction(DoujimaMirrorService.ACTION_CONFIGURE);
        if (ip != null) svc.putExtra(DoujimaMirrorService.EXTRA_ESP_IP, ip);
        svc.putExtra(DoujimaMirrorService.EXTRA_AUDIO_ON, audioOn);
        svc.putExtra(DoujimaMirrorService.EXTRA_HAPTIC_ON, hapticOn);
        svc.putExtra(DoujimaMirrorService.EXTRA_MUSIC_ON, musicOn);
        svc.putExtra(DoujimaMirrorService.EXTRA_MUSIC_SRC, musicSrc);
        svc.putExtra(DoujimaMirrorService.EXTRA_POCKET_ON, pocketOn);
        svc.putExtra(DoujimaMirrorService.EXTRA_PROX_ON, proxOn);
        startForegroundOrService(svc);
    }

    private void startForegroundOrService(Intent svc) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(svc);
            } else {
                startService(svc);
            }
        } catch (Exception e) {
            Toast.makeText(this, "Servis başlatılamadı: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private boolean isIgnoringBatteryOptimizations() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void requestBatteryExemption() {
        if (isIgnoringBatteryOptimizations()) {
            Toast.makeText(this, "Pil kısıtlaması zaten KALDIRILDI — ekran kapalıyken kesintisiz çalışır!", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception ignored) {
            }
        }
    }

    private void maybeAskNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, PERM_REQ_CODE);
        }
    }

    private void maybeAskBlePermissions() {
        if (Build.VERSION.SDK_INT >= 31 && !DoujimaBleClient.hasBlePermissions(this)) {
            requestPermissions(new String[]{
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT
            }, PERM_REQ_CODE);
        }
    }

    private void requestNeededPermissions() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.POST_NOTIFICATIONS,
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT
            }, PERM_REQ_CODE);
        } else if (Build.VERSION.SDK_INT >= 31) {
            requestPermissions(new String[]{
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT
            }, PERM_REQ_CODE);
        } else {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, PERM_REQ_CODE);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERM_REQ_CODE) {
            updateCompanionButtons();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == FILE_CHOOSER_REQ) {
            if (filePathCallback != null) {
                Uri[] results = null;
                if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    private void setDotColor(String hex) {
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(Color.parseColor(hex));
        statusDot.setBackground(dot);
    }

    private void updateHotspotBadge() {
        boolean up = EspFinder.isHotspotInterfaceActive();
        if (up) {
            hotspotIndicator.setText("S23 MOBİL ERİŞİM NOKTASI: AÇIK");
            hotspotIndicator.setTextColor(Color.parseColor("#95D5B2"));
            hotspotIndicator.setBackground(pillBg(Color.parseColor("#163327"), Color.parseColor("#52B788"), 5));
        } else {
            hotspotIndicator.setText("S23 MOBİL ERİŞİM NOKTASI: KAPALI");
            hotspotIndicator.setTextColor(Color.parseColor("#FCD34D"));
            hotspotIndicator.setBackground(pillBg(Color.parseColor("#2B210B"), Color.parseColor("#F59E0B"), 5));
        }
    }

    // =========================================================================
    // PURE-BLE LOCAL BUNDLED WEB HUD + INVISIBLE WEBSOCKET BRIDGE
    // =========================================================================
    private static final String BLE_WS_BRIDGE_SHIM =
            "<script>(function(){"
            + "var activeBleWs=null;"
            + "window.__doujimaBleWsMsg=function(s){if(activeBleWs&&activeBleWs.readyState===1&&typeof activeBleWs.onmessage==='function'){activeBleWs.onmessage({data:s});}};"
            + "window.__doujimaBleWsState=function(ok){if(!activeBleWs)return;if(ok&&activeBleWs.readyState!==1){activeBleWs.readyState=1;if(typeof activeBleWs.onopen==='function')activeBleWs.onopen({});}else if(!ok&&activeBleWs.readyState===1){activeBleWs.readyState=3;if(typeof activeBleWs.onclose==='function')activeBleWs.onclose({});}};"
            + "function BleWS(u){this.url=u;this.readyState=0;this.onopen=null;this.onmessage=null;this.onclose=null;this.onerror=null;activeBleWs=this;var s=this;setTimeout(function(){if(window.DoujimaAndroid&&window.DoujimaAndroid.isBleHudReady()){s.readyState=1;if(typeof s.onopen==='function')s.onopen({});window.DoujimaAndroid.requestBleHudSync();}else{s.readyState=3;if(typeof s.onclose==='function')s.onclose({});}},60);}"
            + "BleWS.CONNECTING=0;BleWS.OPEN=1;BleWS.CLOSING=2;BleWS.CLOSED=3;"
            + "BleWS.prototype.send=function(d){if(this.readyState===1&&window.DoujimaAndroid){window.DoujimaAndroid.sendBleWs(String(d));}};"
            + "BleWS.prototype.close=function(){this.readyState=3;if(typeof this.onclose==='function')this.onclose({});};"
            + "window.WebSocket=BleWS;"
            + "var origOpen=XMLHttpRequest.prototype.open;"
            + "XMLHttpRequest.prototype.open=function(m,u,a){if(typeof u==='string'&&u==='/update'&&window.DoujimaAndroid){var ota=window.DoujimaAndroid.getWifiOtaUrl();if(ota&&ota.length>0){return origOpen.call(this,m,ota,a!==false);}else{window.DoujimaAndroid.requestWifiWakeForOta();}}return origOpen.call(this,m,u,a!==false);};"
            + "})();</script>";

    private WebResourceResponse serveBundledBleHudAsset(String rawPath) {
        try {
            String path = (rawPath == null || rawPath.isEmpty() || "/".equals(rawPath)) ? "/index.html" : rawPath;
            if (path.contains("..")) return null;
            String assetPath = "web" + path;

            if ("/index.html".equals(path)) {
                try (InputStream is = getAssets().open(assetPath)) {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream(65536);
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = is.read(buf)) > 0) baos.write(buf, 0, n);
                    String html = new String(baos.toByteArray(), StandardCharsets.UTF_8);
                    int headIdx = html.indexOf("<head>");
                    if (headIdx >= 0) {
                        html = html.substring(0, headIdx + 6) + BLE_WS_BRIDGE_SHIM + html.substring(headIdx + 6);
                    } else {
                        html = BLE_WS_BRIDGE_SHIM + html;
                    }
                    return new WebResourceResponse("text/html", "utf-8",
                            new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
                }
            }

            String mime = "application/octet-stream";
            String enc  = null;
            if (path.endsWith(".css")) { mime = "text/css"; enc = "utf-8"; }
            else if (path.endsWith(".js")) { mime = "application/javascript"; enc = "utf-8"; }
            else if (path.endsWith(".webp")) { mime = "image/webp"; }
            else if (path.endsWith(".png")) { mime = "image/png"; }
            else if (path.endsWith(".jpg")) { mime = "image/jpeg"; }
            else if (path.endsWith(".svg")) { mime = "image/svg+xml"; enc = "utf-8"; }

            InputStream is = getAssets().open(assetPath);
            return new WebResourceResponse(mime, enc, is);
        } catch (Exception e) {
            return null;
        }
    }

    private final DoujimaBleClient.JsonStreamListener bleHudStreamListener = new DoujimaBleClient.JsonStreamListener() {
        @Override
        public void onJsonMessage(String json) {
            if (!bleHudMode || webView == null || json == null) return;
            // Sync background BLE Proximity Keep-Alive automatically when user toggles BLE Proximity!
            if (json.contains("\"bleEnabled\":true")) {
                syncProxKeepAliveState(true);
            } else if (json.contains("\"bleEnabled\":false")) {
                syncProxKeepAliveState(false);
            }
            // Track live ESP32 Wi-Fi status & IP from telemetry so Web OTA /update works automatically!
            if (json.contains("\"type\":\"telemetry\"")) {
                boolean wOn = json.contains("\"wifiOn\":true");
                if (json.contains("\"bleAct\":true") && !proxOn) {
                    syncProxKeepAliveState(true);
                }
                String sIp = extractJsonField(json, "\"staIp\":\"");
                String aIp = extractJsonField(json, "\"apIp\":\"");
                String bestIp = (sIp != null && !sIp.isEmpty()) ? sIp : (wOn ? aIp : "");
                boolean changed = (wOn != espWifiLiveNow) || !bestIp.equals(espLiveWifiIp);
                espWifiLiveNow = wOn;
                espLiveWifiIp = bestIp;
                if (wOn && !bestIp.isEmpty()) {
                    currentIp = bestIp;
                    DoujimaQuickApi.saveIp(MainActivity.this, bestIp);
                }
                if (changed) {
                    runOnUiThread(() -> {
                        if (!bleHudMode) return;
                        setDotColor("#52B788");
                        topStatusText.setText(wOn && !bestIp.isEmpty()
                                ? (bestIp + " • BLE + Wi-Fi")
                                : "DOUJIMA1/2 • Saf BLE");
                    });
                }
            }
            final String jsCall = "window.__doujimaBleWsMsg && window.__doujimaBleWsMsg(" + JSONObject.quote(json) + ");";
            runOnUiThread(() -> {
                if (webView != null && bleHudMode) {
                    webView.evaluateJavascript(jsCall, null);
                }
            });
        }

        @Override
        public void onBleConnectionChanged(boolean connected) {
            runOnUiThread(() -> {
                if (!bleHudMode) return;
                setDotColor(connected ? "#52B788" : "#F59E0B");
                if (!connected) {
                    topStatusText.setText("BLE YENİDEN BAĞLANIYOR...");
                    uiHandler.removeCallbacks(bleReconnectRunnable);
                    uiHandler.postDelayed(bleReconnectRunnable, 2200);
                } else {
                    uiHandler.removeCallbacks(bleReconnectRunnable);
                    topStatusText.setText(espWifiLiveNow && !espLiveWifiIp.isEmpty()
                            ? (espLiveWifiIp + " • BLE + Wi-Fi")
                            : "DOUJIMA1/2 • Saf BLE");
                }
                if (webView != null) {
                    webView.evaluateJavascript(
                            "window.__doujimaBleWsState && window.__doujimaBleWsState(" + connected + ");", null);
                }
            });
        }
    };

    private void syncProxKeepAliveState(boolean enabled) {
        if (proxOn == enabled) return;
        proxOn = enabled;
        runOnUiThread(() -> {
            saveCompanionPrefs();
            syncMirrorService();
        });
    }

    private static String extractJsonField(String json, String prefix) {
        int idx = json.indexOf(prefix);
        if (idx < 0) return "";
        int start = idx + prefix.length();
        int end = json.indexOf('"', start);
        return (end > start) ? json.substring(start, end) : "";
    }

    private void attachBleHudStreamAsync() {
        bleWsExec.execute(() -> {
            boolean ok = DoujimaBleClient.setJsonStreamEnabled(MainActivity.this, true, bleHudStreamListener);
            if (ok) {
                runOnUiThread(() -> {
                    if (bleHudMode && webView != null) {
                        webView.evaluateJavascript(
                                "window.__doujimaBleWsState && window.__doujimaBleWsState(true);", null);
                    }
                });
            }
        });
    }

    private void loadPureBleHud() {
        bleHudMode = true;
        currentUrl = BLE_HUD_URL;
        setDotColor("#52B788");
        topStatusText.setText("DOUJIMA1/2 • Saf BLE");
        webView.loadUrl(BLE_HUD_URL);
        attachBleHudStreamAsync();
        if (audioOn || hapticOn || musicOn || pocketOn) {
            syncMirrorService();
        }
        DoujimaTacticalWidget.refreshAllWidgets(this, null);
    }

    // =========================================================================
    // AUTO-RETRY DISCOVERY (Default Pure-BLE First -> Wi-Fi Fallback!)
    // =========================================================================
    private void startAutoRetryDiscovery() {
        uiHandler.removeCallbacks(retryRunnable);
        bleHudMode = false;
        autoRetryCount = 0;
        runDiscoveryAttempt(1);
    }

    private void runDiscoveryAttempt(int attempt) {
        if (scanning) return;
        scanning = true;
        autoRetryCount = attempt;
        updateHotspotBadge();
        webView.setVisibility(View.GONE);
        connectOverlay.setVisibility(View.VISIBLE);
        overlaySpinner.setVisibility(View.VISIBLE);
        overlayStatusText.setText("Doujima1/2 aranıyor (" + attempt + "/" + MAX_AUTO_RETRIES + ")...");
        setDotColor("#F59E0B");
        topStatusText.setText("TARANIYOR (" + attempt + "/" + MAX_AUTO_RETRIES + ")...");

        // 1) Default Pure-BLE First (zero hotspot, zero Wi-Fi wake, cool ESP32, 100% full Web HUD!)
        if (DoujimaBleClient.hasBlePermissions(this)) {
            overlayDetailText.setText("Öncelikli Saf BLE (DOUJIMA1/2) bağlantısı aranıyor...");
            new Thread(() -> {
                boolean bleOk = DoujimaBleClient.ensureConnected(MainActivity.this, 3200);
                if (bleOk && DoujimaBleClient.hasJsonTunnel()) {
                    runOnUiThread(() -> {
                        scanning = false;
                        uiHandler.removeCallbacks(retryRunnable);
                        loadPureBleHud();
                    });
                    return;
                }
                // BLE not available or legacy firmware -> fall back to Wi-Fi discovery cleanly
                runOnUiThread(() -> runWifiDiscoveryFallback(attempt));
            }, "doujima-ble-discover").start();
            return;
        }

        runWifiDiscoveryFallback(attempt);
    }

    private void runWifiDiscoveryFallback(int attempt) {
        String lastIp = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_LAST_IP, "");
        EspFinder.findAsync(this, lastIp, new EspFinder.Callback() {
            @Override
            public void onProgress(String status) {
                runOnUiThread(() -> overlayDetailText.setText(status));
            }

            @Override
            public void onFound(String baseUrl, String ip, String source) {
                runOnUiThread(() -> {
                    scanning = false;
                    uiHandler.removeCallbacks(retryRunnable);
                    loadEspUrl(baseUrl, ip, source);
                });
            }

            @Override
            public void onNotFound(boolean hotspotActive, String detail) {
                runOnUiThread(() -> {
                    scanning = false;
                    updateHotspotBadge();
                    if (autoRetryCount < MAX_AUTO_RETRIES) {
                        overlayStatusText.setText("Bekleniyor... Tekrar taranacak (" + (autoRetryCount + 1) + "/" + MAX_AUTO_RETRIES + ")");
                        overlayDetailText.setText("BLE (Bluetooth) ve Wi-Fi üzerinden Doujima1/2 aranıyor (2.5 sn)...");
                        uiHandler.postDelayed(retryRunnable, 2500);
                    } else {
                        overlaySpinner.setVisibility(View.GONE);
                        overlayStatusText.setText("Doujima1/2 Bulunamadı");
                        overlayDetailText.setText(detail);
                        setDotColor("#E50914");
                        topStatusText.setText("CİHAZ BULUNAMADI");
                    }
                });
            }
        });
    }

    private void loadEspUrl(String url, String ip, String source) {
        bleHudMode = false;
        currentUrl = url;
        currentIp  = ip;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_LAST_IP, ip).apply();
        manualIpInput.setText(ip);
        setDotColor("#52B788");
        topStatusText.setText(ip + " • " + source);
        webView.loadUrl(url);

        // Eğer kullanıcı önceden Ses/Titreşim/Müzik/Cep Modu açık bıraktıysa yeni IP ile devam et
        if (audioOn || hapticOn || musicOn || pocketOn) {
            syncMirrorService();
        }
        DoujimaTacticalWidget.refreshAllWidgets(this, null);
    }

    private void openSamsungHotspotSettings() {
        Intent[] candidates = new Intent[]{
                new Intent().setComponent(new ComponentName(
                        "com.android.settings",
                        "com.samsung.android.settings.wifi.mobileap.WifiApSettings")),
                new Intent().setComponent(new ComponentName(
                        "com.android.settings",
                        "com.android.settings.TetherSettings")),
                new Intent(Settings.ACTION_WIRELESS_SETTINGS)
        };
        for (Intent intent : candidates) {
            try {
                startActivity(intent);
                return;
            } catch (Exception ignored) {
            }
        }
        Toast.makeText(this, "Ayarlar → Bağlantılar → Mobil Erişim Noktası'nı açın", Toast.LENGTH_LONG).show();
    }

    // =========================================================================
    // S23 AKILLI KONTROL MERKEZİ (Cep Modu + 4×2 Widget + 1×1 Kısayol + 9× QS)
    // =========================================================================
    private void showS23ControlCenterDialog() {
        String pocketTag = pocketOn ? "AÇIK ✓" : "KAPALI";
        String bleTag = DoujimaBleClient.isConnected() ? "BLE BAĞLI ✓" : "BLE HAZIR";
        final String[] menu = {
                "📡 ESP32 Wi-Fi / BLE Hibrit Kontrolü [" + bleTag + "]",
                "🎧 Cep Modu (Ses Tuşları — Ekran Kapalı) [" + pocketTag + "]",
                "🎛️ 4×2 Ana/Kilit Ekran Widget Ayarla & Ekle",
                "📌 1×1 Ana Ekran Kısayolu Sabitle (Tek Tık)",
                "⚡ S23 Hızlı Ayarlar Paneli (10 Kısayol Ekle)",
                "⚙️ Otomatik Hotspot Rutini & Pil Rehberi"
        };
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("S23 Akıllı Kontrol Merkezi")
                .setItems(menu, (d, which) -> {
                    switch (which) {
                        case 0: showBleWifiHybridDialog(); break;
                        case 1: showPocketConfigDialog(); break;
                        case 2: showWidgetConfigDialog(); break;
                        case 3: showPinShortcutDialog(); break;
                        case 4: showQuickSettingsTilesDialog(); break;
                        case 5: showAutoHotspotRoutineDialog(); break;
                    }
                })
                .setPositiveButton("Kapat", null)
                .show();
    }

    private void showBleWifiHybridDialog() {
        final String[] opts = {
                "📶 ESP32 Wi-Fi AÇ (Web HUD / Hotspot / Kod OTA İçin)",
                "🔵 ESP32 Wi-Fi KAPAT (Saf BLE Fuar Modu — Pil Tasarrufu)",
                "🔍 BLE Bağlantısını Şimdi Kur / Test Et"
        };
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("BLE + Wi-Fi Hibrit Kontrol")
                .setItems(opts, (d, which) -> {
                    if (!DoujimaBleClient.hasBlePermissions(this)) {
                        maybeAskBlePermissions();
                        Toast.makeText(this, "Lütfen Bluetooth (Yakındaki Cihazlar) iznini verin.", Toast.LENGTH_LONG).show();
                        return;
                    }
                    new Thread(() -> {
                        if (which == 0) {
                            DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(this, "cmd=wifi_on");
                            runOnUiThread(() -> {
                                Toast.makeText(this,
                                        st.ok ? "ESP32 Wi-Fi AÇILDI! Hotspot'a bağlanıyor (Web HUD & OTA hazır)..."
                                              : "ESP32 BLE/Wi-Fi üzerinden bulunamadı.",
                                        Toast.LENGTH_LONG).show();
                                if (st.ok && currentUrl == null) {
                                    uiHandler.postDelayed(this::startAutoRetryDiscovery, 1800);
                                }
                            });
                        } else if (which == 1) {
                            DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(this, "cmd=wifi_off");
                            runOnUiThread(() -> Toast.makeText(this,
                                    st.ok ? "Saf BLE Modu AKTİF! ESP32 Wi-Fi kapatıldı (~100 mA pil tasarrufu). Widget, Hızlı Ayarlar ve Cep Modu BLE ile çalışır!"
                                          : "ESP32 bulunamadı.",
                                    Toast.LENGTH_LONG).show());
                        } else {
                            DoujimaQuickApi.QuickState st = DoujimaQuickApi.executeViaBleOnly(this, "cmd=status");
                            runOnUiThread(() -> Toast.makeText(this,
                                    st.ok ? ("BLE BAĞLANDI ✓ | Işık: " + (st.pwr ? "AÇIK" : "UYKU") + " | Wi-Fi: " + (st.wifi ? "AÇIK" : "KAPALI"))
                                          : "BLE üzerinden DOUJIMA1/2 bulunamadı (Bluetooth açık mı?)",
                                    Toast.LENGTH_LONG).show());
                        }
                    }).start();
                })
                .setNeutralButton("← Menü", (d, w) -> showS23ControlCenterDialog())
                .setPositiveButton("Kapat", null)
                .show();
    }

    // --- 1. KONFİGÜRE EDİLEBİLİR CEP MODU (EKRAN KAPALI SES TUŞLARI) ---
    private void showPocketConfigDialog() {
        String up2 = DoujimaActions.getPocketAction(this, DoujimaActions.KEY_POCKET_VOL_UP_2X, DoujimaActions.ACTION_OVERDRIVE);
        String dn2 = DoujimaActions.getPocketAction(this, DoujimaActions.KEY_POCKET_VOL_DN_2X, DoujimaActions.ACTION_CLASH);
        String up1 = DoujimaActions.getPocketAction(this, DoujimaActions.KEY_POCKET_VOL_UP_1X, DoujimaActions.ACTION_NONE);
        String dn1 = DoujimaActions.getPocketAction(this, DoujimaActions.KEY_POCKET_VOL_DN_1X, DoujimaActions.ACTION_NONE);
        int winMs  = DoujimaActions.getPocketWindowMs(this);
        boolean hap = DoujimaActions.isPocketHapticEnabled(this);

        final String[] items = {
                (pocketOn ? "🟢 CEP MODU: AÇIK (Kapatmak için dokun)" : "⚪ CEP MODU: KAPALI (Açmak için dokun)"),
                "➕ Ses Açma ÇİFT Basış:\n    → " + DoujimaActions.getActionDisplayLabel(up2),
                "➖ Ses Kısma ÇİFT Basış:\n    → " + DoujimaActions.getActionDisplayLabel(dn2),
                "🔼 Ses Açma TEK Basış:\n    → " + DoujimaActions.getActionDisplayLabel(up1),
                "🔽 Ses Kısma TEK Basış:\n    → " + DoujimaActions.getActionDisplayLabel(dn1),
                "⏱️ Çift Basış Hız Penceresi: " + winMs + " ms (Değiştir)",
                "📳 Cep Titreşim Onayı: " + (hap ? "AÇIK ✓" : "KAPALI")
        };

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Cep Modu (Gözü Kapalı Ses Tuşları)")
                .setItems(items, (d, which) -> {
                    SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
                    switch (which) {
                        case 0:
                            togglePocketMode();
                            showPocketConfigDialog();
                            break;
                        case 1:
                            pickActionDialog("Ses Açma (+) ÇİFT Basış", true, id -> {
                                sp.edit().putString(DoujimaActions.KEY_POCKET_VOL_UP_2X, id).apply();
                                showPocketConfigDialog();
                            });
                            break;
                        case 2:
                            pickActionDialog("Ses Kısma (-) ÇİFT Basış", true, id -> {
                                sp.edit().putString(DoujimaActions.KEY_POCKET_VOL_DN_2X, id).apply();
                                showPocketConfigDialog();
                            });
                            break;
                        case 3:
                            pickActionDialog("Ses Açma (+) TEK Basış", true, id -> {
                                sp.edit().putString(DoujimaActions.KEY_POCKET_VOL_UP_1X, id).apply();
                                showPocketConfigDialog();
                            });
                            break;
                        case 4:
                            pickActionDialog("Ses Kısma (-) TEK Basış", true, id -> {
                                sp.edit().putString(DoujimaActions.KEY_POCKET_VOL_DN_1X, id).apply();
                                showPocketConfigDialog();
                            });
                            break;
                        case 5:
                            int nextWin = (winMs <= 320) ? 450 : (winMs <= 500 ? 650 : 300);
                            sp.edit().putInt(DoujimaActions.KEY_POCKET_WINDOW_MS, nextWin).apply();
                            Toast.makeText(this, "Çift basış penceresi: " + nextWin + " ms", Toast.LENGTH_SHORT).show();
                            showPocketConfigDialog();
                            break;
                        case 6:
                            sp.edit().putBoolean(DoujimaActions.KEY_POCKET_HAPTIC, !hap).apply();
                            showPocketConfigDialog();
                            break;
                    }
                })
                .setNeutralButton("← Menü", (d, w) -> showS23ControlCenterDialog())
                .setPositiveButton("Tamam", null)
                .show();
    }

    // --- 2. KONFİGÜRE EDİLEBİLİR 4×2 ANA/KİLİT EKRAN WİDGET STÜDYOSU ---
    private void showWidgetConfigDialog() {
        final String[] items = new String[5];
        for (int i = 0; i < 4; i++) {
            String actId = DoujimaActions.getWidgetSlotAction(this, i);
            items[i] = "Buton " + (i + 1) + ":\n    → " + DoujimaActions.getActionDisplayLabel(actId);
        }
        items[4] = "➕ 4×2 Widget'ı S23 Ana Ekranına Ekle";

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("4×2 Taktik Widget Ayarları")
                .setItems(items, (d, which) -> {
                    if (which >= 0 && which < 4) {
                        final int slotIdx = which;
                        pickActionDialog("Widget Buton " + (slotIdx + 1) + " Aksiyonu", false, id -> {
                            DoujimaActions.setWidgetSlotAction(this, slotIdx, id);
                            Toast.makeText(this, "Widget Buton " + (slotIdx + 1) + " güncellendi!", Toast.LENGTH_SHORT).show();
                            showWidgetConfigDialog();
                        });
                    } else if (which == 4) {
                        requestPinTacticalWidget();
                    }
                })
                .setNeutralButton("← Menü", (d, w) -> showS23ControlCenterDialog())
                .setPositiveButton("Tamam", null)
                .show();
    }

    private void requestPinTacticalWidget() {
        if (Build.VERSION.SDK_INT >= 26) {
            AppWidgetManager awm = getSystemService(AppWidgetManager.class);
            if (awm != null && awm.isRequestPinAppWidgetSupported()) {
                awm.requestPinAppWidget(new ComponentName(this, DoujimaTacticalWidget.class), null, null);
                return;
            }
        }
        Toast.makeText(this, "Ana ekrana uzun bas → Widget'lar → Doujima1/2 Taktik Panel (4×2) ekle.", Toast.LENGTH_LONG).show();
    }

    // --- 3. TEK TIK 1×1 ANA EKRAN KISAYOLU SABİTLEYİCİ ---
    private void showPinShortcutDialog() {
        String[] labels = new String[DoujimaActions.ALL_ACTIONS.length];
        for (int i = 0; i < DoujimaActions.ALL_ACTIONS.length; i++) {
            labels[i] = DoujimaActions.ALL_ACTIONS[i].label;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Ana Ekrana 1×1 Kısayol Sabitle")
                .setItems(labels, (d, which) -> {
                    DoujimaActions.ActionSpec spec = DoujimaActions.ALL_ACTIONS[which];
                    DoujimaActions.requestPinHomeShortcut(this, spec);
                })
                .setNeutralButton("← Menü", (d, w) -> showS23ControlCenterDialog())
                .setPositiveButton("Kapat", null)
                .show();
    }

    private interface ActionPickedCallback {
        void onPicked(String actionId);
    }

    private void pickActionDialog(String title, boolean allowNone, ActionPickedCallback cb) {
        int extra = allowNone ? 1 : 0;
        String[] labels = new String[DoujimaActions.ALL_ACTIONS.length + extra];
        String[] ids    = new String[DoujimaActions.ALL_ACTIONS.length + extra];
        if (allowNone) {
            labels[0] = "🔇 Kapalı (Normal Ses Tuşu)";
            ids[0]    = DoujimaActions.ACTION_NONE;
        }
        for (int i = 0; i < DoujimaActions.ALL_ACTIONS.length; i++) {
            labels[i + extra] = DoujimaActions.ALL_ACTIONS[i].label;
            ids[i + extra]    = DoujimaActions.ALL_ACTIONS[i].id;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title)
                .setItems(labels, (d, which) -> cb.onPicked(ids[which]))
                .setNegativeButton("İptal", null)
                .show();
    }

    private void showQuickSettingsTilesDialog() {
        final String[] labels = {
                "⚡ Doujima Işık (Uyandır / Kapat)",
                "💥 Darbe Flaş (Anlık Koukaku Çarpışma)",
                "🔥 Aşırı Güç (4 sn Overdrive Patlama)",
                "🚨 Kulis Feneri (Karanlık Alan Bulucu)",
                "💓 Işık Modu (5 Mod Arası Geçiş)",
                "🎵 Müzik Eşlik (Spotify/YT + Mikrofon)",
                "🔊 Ses & Titreşim (Ekran Kapalı Ayna)",
                "🔒 Sap Kilidi (TTP223 Dokunmatik Kilit)",
                "🎧 Cep Modu (Ses Tuşları Ekran Kapalı)",
                "📡 ESP32 Wi-Fi (BLE ↔ Wi-Fi Hibrit)"
        };
        final Class<?>[] services = {
                DoujimaTiles.PowerTile.class,
                DoujimaTiles.ClashTile.class,
                DoujimaTiles.OverdriveTile.class,
                DoujimaTiles.BeaconTile.class,
                DoujimaTiles.ModeTile.class,
                DoujimaTiles.MusicTile.class,
                DoujimaTiles.MirrorTile.class,
                DoujimaTiles.TouchLockTile.class,
                DoujimaTiles.PocketTile.class,
                DoujimaTiles.WifiTile.class
        };
        final String[] tileTitles = {
                "Doujima Işık", "Darbe Flaş", "Aşırı Güç", "Kulis Feneri",
                "Işık Modu", "Müzik Eşlik", "Ses & Titreşim", "Sap Kilidi", "Cep Modu", "ESP32 Wi-Fi"
        };
        final int[] icons = {
                R.drawable.ic_qs_power, R.drawable.ic_qs_clash, R.drawable.ic_qs_overdrive,
                R.drawable.ic_qs_beacon, R.drawable.ic_qs_mode, R.drawable.ic_qs_music,
                R.drawable.ic_qs_mirror, R.drawable.ic_qs_lock, R.drawable.ic_qs_pocket, R.drawable.ic_qs_wifi
        };

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("S23 Hızlı Ayarlar Paneli (Tek Tıkla Ekle)")
                .setItems(labels, (d, which) -> requestAddQsTile(services[which], tileTitles[which], icons[which]))
                .setNeutralButton("← Menü", (d, w) -> showS23ControlCenterDialog())
                .setPositiveButton("Kapat", null)
                .show();
    }

    private void requestAddQsTile(Class<?> tileCls, String label, int iconRes) {
        if (Build.VERSION.SDK_INT >= 33) {
            StatusBarManager sbm = getSystemService(StatusBarManager.class);
            if (sbm != null) {
                sbm.requestAddTileService(
                        new ComponentName(this, tileCls),
                        label,
                        Icon.createWithResource(this, iconRes),
                        getMainExecutor(),
                        resultCode -> {
                            if (resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) {
                                Toast.makeText(this, label + " Hızlı Ayarlara eklendi!", Toast.LENGTH_SHORT).show();
                            } else if (resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                                Toast.makeText(this, label + " zaten Hızlı Ayarlarda mevcut.", Toast.LENGTH_SHORT).show();
                            }
                        }
                );
                return;
            }
        }
        Toast.makeText(this, "Bildirim panelini aşağı çek → Düzenle → '" + label + "' sürükle.", Toast.LENGTH_LONG).show();
    }

    private Uri savePngToGallery(String dataUrl, String filename) throws Exception {
        String base64 = dataUrl;
        int comma = base64.indexOf(',');
        if (comma >= 0) base64 = base64.substring(comma + 1);
        byte[] bytes = Base64.decode(base64, Base64.DEFAULT);

        String safeName = (filename != null && !filename.isEmpty())
                ? filename.replaceAll("[^a-zA-Z0-9._-]", "_")
                : ("CCG_Doujima1_2_" + System.currentTimeMillis() + ".png");
        if (!safeName.endsWith(".png")) safeName += ".png";

        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, safeName);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        if (Build.VERSION.SDK_INT >= 29) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Doujima1_2");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
        }

        ContentResolver cr = getContentResolver();
        Uri uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new Exception("MediaStore insert failed");

        try (OutputStream os = cr.openOutputStream(uri)) {
            if (os == null) throw new Exception("Cannot open output stream");
            os.write(bytes);
            os.flush();
        }
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues done = new ContentValues();
            done.put(MediaStore.Images.Media.IS_PENDING, 0);
            cr.update(uri, done, null, null);
        }
        return uri;
    }

    private final class DoujimaJsBridge {
        @JavascriptInterface
        public void saveReportPng(String dataUrl, String filename) {
            new Thread(() -> {
                try {
                    savePngToGallery(dataUrl, filename);
                    runOnUiThread(() -> Toast.makeText(
                            MainActivity.this,
                            "CCG Görev Raporu Galeriye kaydedildi! (Pictures/Doujima1_2)",
                            Toast.LENGTH_LONG).show());
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(
                            MainActivity.this,
                            "Galeriye kaydetme hatası: " + e.getMessage(),
                            Toast.LENGTH_LONG).show());
                }
            }).start();
        }

        @JavascriptInterface
        public void shareReportPng(String dataUrl, String filename) {
            new Thread(() -> {
                try {
                    Uri uri = savePngToGallery(dataUrl, filename);
                    runOnUiThread(() -> {
                        Intent share = new Intent(Intent.ACTION_SEND);
                        share.setType("image/png");
                        share.putExtra(Intent.EXTRA_STREAM, uri);
                        share.putExtra(Intent.EXTRA_TEXT, "CCG // DOUJIMA1/2 Görev Raporu");
                        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(share, "CCG Görev Raporunu Paylaş"));
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(
                            MainActivity.this,
                            "Paylaşım hatası: " + e.getMessage(),
                            Toast.LENGTH_LONG).show());
                }
            }).start();
        }

        @JavascriptInterface
        public void openQuickTiles() {
            runOnUiThread(MainActivity.this::showQuickSettingsTilesDialog);
        }

        @JavascriptInterface
        public boolean isBleHudReady() {
            return bleHudMode && DoujimaBleClient.hasJsonTunnel();
        }

        @JavascriptInterface
        public void sendBleWs(String json) {
            if (!bleHudMode || json == null) return;
            if (json.contains("\"bleEnabled\":true")) syncProxKeepAliveState(true);
            else if (json.contains("\"bleEnabled\":false")) syncProxKeepAliveState(false);
            bleWsExec.execute(() -> DoujimaBleClient.sendJsonMessage(MainActivity.this, json));
        }

        @JavascriptInterface
        public void requestBleHudSync() {
            if (!bleHudMode) return;
            bleWsExec.execute(() -> {
                if (!DoujimaBleClient.hasJsonTunnel()) {
                    DoujimaBleClient.setJsonStreamEnabled(MainActivity.this, true, bleHudStreamListener);
                }
                DoujimaBleClient.sendJsonMessage(MainActivity.this, "{\"cmd\":\"get_config\"}");
            });
        }

        @JavascriptInterface
        public String getWifiOtaUrl() {
            if (espWifiLiveNow && espLiveWifiIp != null && !espLiveWifiIp.isEmpty()) {
                return "http://" + espLiveWifiIp + "/update";
            }
            return "";
        }

        @JavascriptInterface
        public void requestWifiWakeForOta() {
            bleWsExec.execute(() -> DoujimaQuickApi.executeViaBleOnly(MainActivity.this, "cmd=wifi_on"));
            runOnUiThread(() -> Toast.makeText(
                    MainActivity.this,
                    "OTA için ESP32 Wi-Fi açılıyor! Hotspot'un açıksa ~5 sn sonra tekrar Yükle'ye dokun.",
                    Toast.LENGTH_LONG).show());
        }
    }

    private void showAutoHotspotRoutineDialog() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("S23 Tam Otomatik Hotspot & Arka Plan")
                .setMessage("1) OTOMATİK HOTSPOT (Samsung Rutinleri):\n"
                        + "• Ayarlar → Modlar ve Rutinler → Rutinler → (+)\n"
                        + "• Eğer: Uygulama açıldı → 'Doujima1/2'\n"
                        + "• O zaman: Mobil Erişim Noktası → Açık\n"
                        + "Uygulama açılışta 4 kez otomatik taradığı için ESP32 bağlanana kadar kendi bekleyip girer!\n\n"
                        + "2) EKRAN KAPALI SES & TİTREŞİM:\n"
                        + "Üstteki 'PİL!' butonuna basıp pil kısıtlamasını 'Kısıtlanmamış' yap; ardından SES / TİTR / MÜZİK açtığında ekran kapalıyken de kesintisiz çalışır.")
                .setPositiveButton("Hotspot Ayarı", (d, w) -> openSamsungHotspotSettings())
                .setNeutralButton("Pil İzni", (d, w) -> requestBatteryExemption())
                .setNegativeButton("Tamam", null)
                .show();
    }
}
