package com.ccg.doujima;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.MediaRecorder;
import android.media.VolumeProvider;
import android.media.audiofx.Visualizer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Persistent ForegroundService for Galaxy S23:
 * 1) Background Audio & Haptic Mirror (works even when screen is LOCKED / OFF!)
 * 2) Spotify / YT Music (Visualizer output mix 0) + Microphone Beat Sync -> ESP32 UDP 4210
 */
public class DoujimaMirrorService extends Service {

    public static final String ACTION_CONFIGURE = "com.ccg.doujima.ACTION_CONFIGURE";
    public static final String ACTION_STOP_ALL  = "com.ccg.doujima.ACTION_STOP_ALL";

    public static final String EXTRA_ESP_IP     = "esp_ip";
    public static final String EXTRA_AUDIO_ON   = "audio_on";
    public static final String EXTRA_HAPTIC_ON  = "haptic_on";
    public static final String EXTRA_MUSIC_ON   = "music_on";
    public static final String EXTRA_MUSIC_SRC  = "music_src"; // 0=AUTO(Media+Mic), 1=MEDIA, 2=MIC
    public static final String EXTRA_POCKET_ON  = "pocket_on"; // Screen-OFF hardware Volume Key control
    public static final String EXTRA_PROX_ON    = "prox_on";   // Background Auto-BLE Proximity Keep-Alive

    public static final int MUSIC_SRC_AUTO  = 0;
    public static final int MUSIC_SRC_MEDIA = 1;
    public static final int MUSIC_SRC_MIC   = 2;

    private static final String CHANNEL_ID = "doujima_mirror_ch";
    private static final int NOTIF_ID = 2012;
    private static final int ESP_MUSIC_UDP_PORT = 4210;

    // Live state readable by MainActivity & Quick Settings Tiles
    public static volatile boolean sAudioEnabled  = false;
    public static volatile boolean sHapticEnabled = false;
    public static volatile boolean sMusicEnabled  = false;
    public static volatile boolean sPocketEnabled = false;
    public static volatile boolean sProxEnabled   = false;
    public static volatile int     sMusicSource   = MUSIC_SRC_AUTO;
    public static volatile String  sActiveMusicModeLabel = "HAZIR";
    public static volatile String  sTargetIp      = "";

    // Pocket Mode Double-Press State Machine (shared between VolumeProvider & foreground Activity)
    private static final Handler sPocketHandler = new Handler(Looper.getMainLooper());
    private static int sPendingVolDir = 0;
    private static Runnable sPendingSingleRunnable = null;

    private SoundSynth synth;
    private PowerManager.WakeLock wakeLock;
    private MediaSession pocketSession;

    private final AtomicBoolean wsRun = new AtomicBoolean(false);
    private Thread wsThread;

    private final AtomicBoolean musicRun = new AtomicBoolean(false);
    private Thread musicThread;

    private final AtomicBoolean proxRun = new AtomicBoolean(false);
    private Thread proxThread;

    @Override
    public void onCreate() {
        super.onCreate();
        synth = new SoundSynth(this);
        createNotificationChannel();
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Doujima12::MirrorWakeLock");
            wakeLock.setReferenceCounted(false);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP_ALL.equals(intent.getAction())) {
            sAudioEnabled  = false;
            sHapticEnabled = false;
            sMusicEnabled  = false;
            sPocketEnabled = false;
            sProxEnabled   = false;
            getSharedPreferences(DoujimaQuickApi.PREFS, MODE_PRIVATE).edit()
                    .putBoolean(DoujimaQuickApi.KEY_AUDIO, false)
                    .putBoolean(DoujimaQuickApi.KEY_HAPTIC, false)
                    .putBoolean(DoujimaQuickApi.KEY_MUSIC, false)
                    .putBoolean(DoujimaActions.KEY_POCKET_ENABLED, false)
                    .putBoolean(DoujimaQuickApi.KEY_PROX, false)
                    .apply();
            stopAllWorkers();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        String ip = intent.getStringExtra(EXTRA_ESP_IP);
        if (ip != null && !ip.isEmpty()) sTargetIp = ip;
        sAudioEnabled  = intent.getBooleanExtra(EXTRA_AUDIO_ON, sAudioEnabled);
        sHapticEnabled = intent.getBooleanExtra(EXTRA_HAPTIC_ON, sHapticEnabled);
        sMusicEnabled  = intent.getBooleanExtra(EXTRA_MUSIC_ON, sMusicEnabled);
        sMusicSource   = intent.getIntExtra(EXTRA_MUSIC_SRC, sMusicSource);
        sPocketEnabled = intent.getBooleanExtra(EXTRA_POCKET_ON, sPocketEnabled);
        sProxEnabled   = intent.getBooleanExtra(EXTRA_PROX_ON, sProxEnabled);

        boolean anyActive = sPocketEnabled || sAudioEnabled || sHapticEnabled || sMusicEnabled || sProxEnabled;
        if (!anyActive) {
            stopAllWorkers();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        // Promote to ForegroundService cleanly respecting Android 14-17 FGS type rules
        boolean hasMicPerm = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (sMusicEnabled && !hasMicPerm) {
            sMusicEnabled = false;
        }

        Notification notif = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            int fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
            if (sMusicEnabled && hasMicPerm) {
                fgsType |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            }
            startForeground(NOTIF_ID, notif, fgsType);
        } else {
            startForeground(NOTIF_ID, notif);
        }

        if (wakeLock != null && !wakeLock.isHeld()) {
            wakeLock.acquire(6 * 60 * 60 * 1000L); // Up to 6h convention session safety timeout
        }

        // Start or stop Hybrid WebSocket + BLE Notify Audio/Haptic Mirror
        if (sAudioEnabled || sHapticEnabled) {
            startWsMirrorLoop();
        } else {
            stopWsMirrorLoop();
        }

        // Start or stop Hybrid UDP + BLE Binary Music Sync streamer
        if (sMusicEnabled) {
            startMusicSyncLoop();
        } else {
            stopMusicSyncLoop(true);
        }

        // Start or stop Screen-OFF Pocket Mode Hardware Volume Key interceptor
        if (sPocketEnabled) {
            startPocketMediaSession();
        } else {
            stopPocketMediaSession();
        }

        // Start or stop Background Auto-BLE Proximity Keep-Alive (auto-reconnects when walking back in range!)
        if (sProxEnabled) {
            startProxKeepAliveLoop();
        } else {
            stopProxKeepAliveLoop();
        }

        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopAllWorkers();
        if (synth != null) synth.shutdown();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void stopAllWorkers() {
        stopWsMirrorLoop();
        stopMusicSyncLoop(true);
        stopPocketMediaSession();
        stopProxKeepAliveLoop();
        if (wakeLock != null && wakeLock.isHeld()) {
            try { wakeLock.release(); } catch (Exception ignored) {}
        }
    }

    private void startProxKeepAliveLoop() {
        if (proxRun.getAndSet(true)) return;
        proxThread = new Thread(() -> {
            while (proxRun.get()) {
                if (!DoujimaBleClient.isConnected() && DoujimaBleClient.hasBlePermissions(this)) {
                    DoujimaBleClient.ensureConnected(this, 3500);
                }
                sleepQuiet(2500);
            }
        }, "doujima-ble-prox");
        proxThread.start();
    }

    private void stopProxKeepAliveLoop() {
        proxRun.set(false);
        if (proxThread != null) {
            proxThread.interrupt();
            proxThread = null;
        }
    }

    // =========================================================================
    // POCKET MODE: HARDWARE VOLUME UP / DOWN INTERCEPTOR (SCREEN LOCKED / OFF!)
    // =========================================================================
    private void startPocketMediaSession() {
        if (pocketSession != null) return;
        try {
            pocketSession = new MediaSession(this, "DoujimaPocketControl");
            pocketSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                    | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);

            MediaMetadata meta = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, "Doujima1/2 Cep Kontrolü")
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, "Ses+ / Ses- Gözü Kapalı Sahne Modu")
                    .build();
            pocketSession.setMetadata(meta);

            PlaybackState state = new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE)
                    .setState(PlaybackState.STATE_PLAYING, 0L, 1.0f)
                    .build();
            pocketSession.setPlaybackState(state);

            VolumeProvider vp = new VolumeProvider(VolumeProvider.VOLUME_CONTROL_RELATIVE, 100, 50) {
                @Override
                public void onAdjustVolume(int direction) {
                    if (direction == 0) return;
                    handlePocketVolumePress(DoujimaMirrorService.this, direction > 0 ? 1 : -1);
                }
            };
            pocketSession.setPlaybackToRemote(vp);
            pocketSession.setActive(true);

            // Claim Android 12-17 screen-off media-button focus with a tiny 50 ms silent PCM pulse
            new Thread(this::playSilentFocusPulse, "doujima_pocket_focus").start();
        } catch (Exception ignored) {
        }
    }

    private void stopPocketMediaSession() {
        if (sPendingSingleRunnable != null) {
            sPocketHandler.removeCallbacks(sPendingSingleRunnable);
            sPendingSingleRunnable = null;
        }
        sPendingVolDir = 0;
        if (pocketSession != null) {
            try {
                pocketSession.setActive(false);
                pocketSession.release();
            } catch (Exception ignored) {
            }
            pocketSession = null;
        }
    }

    private void playSilentFocusPulse() {
        AudioTrack track = null;
        try {
            int sr = 8000;
            int samples = 400; // 50 ms pure silence
            short[] silence = new short[samples];
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(sr)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setBufferSizeInBytes(samples * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build();
            track.write(silence, 0, silence.length);
            track.play();
            Thread.sleep(70);
        } catch (Exception ignored) {
        } finally {
            if (track != null) {
                try { track.stop(); } catch (Exception ignored) {}
                try { track.release(); } catch (Exception ignored) {}
            }
        }
    }

    /**
     * Configurable double-press / single-press hardware volume key state machine.
     * Works identically when screen is OFF/locked (via MediaSession VolumeProvider)
     * or ON inside MainActivity (via dispatchKeyEvent).
     */
    public static void handlePocketVolumePress(Context ctx, int dir) {
        final Context appCtx = ctx.getApplicationContext();
        final int windowMs = DoujimaActions.getPocketWindowMs(appCtx);
        final boolean haptic = DoujimaActions.isPocketHapticEnabled(appCtx);

        final String action2x = (dir > 0)
                ? DoujimaActions.getPocketAction(appCtx, DoujimaActions.KEY_POCKET_VOL_UP_2X, DoujimaActions.ACTION_OVERDRIVE)
                : DoujimaActions.getPocketAction(appCtx, DoujimaActions.KEY_POCKET_VOL_DN_2X, DoujimaActions.ACTION_CLASH);
        final String action1x = (dir > 0)
                ? DoujimaActions.getPocketAction(appCtx, DoujimaActions.KEY_POCKET_VOL_UP_1X, DoujimaActions.ACTION_NONE)
                : DoujimaActions.getPocketAction(appCtx, DoujimaActions.KEY_POCKET_VOL_DN_1X, DoujimaActions.ACTION_NONE);

        sPocketHandler.post(() -> {
            boolean has2x = action2x != null && !DoujimaActions.ACTION_NONE.equals(action2x);

            // Second press in the same direction within windowMs -> FIRE DOUBLE-PRESS ACTION!
            if (has2x && sPendingVolDir == dir && sPendingSingleRunnable != null) {
                sPocketHandler.removeCallbacks(sPendingSingleRunnable);
                sPendingSingleRunnable = null;
                sPendingVolDir = 0;
                DoujimaActions.executeActionAsync(appCtx, action2x, true, haptic);
                return;
            }

            // Flush any previous pending opposite-direction press
            if (sPendingSingleRunnable != null) {
                sPocketHandler.removeCallbacks(sPendingSingleRunnable);
                sPendingSingleRunnable = null;
                sPendingVolDir = 0;
            }

            if (!has2x) {
                executeSingleVolumeStep(appCtx, dir, action1x, haptic);
                return;
            }

            // Arm double-press timer; if no 2nd press arrives, execute 1x action or normal media volume!
            sPendingVolDir = dir;
            sPendingSingleRunnable = () -> {
                sPendingVolDir = 0;
                sPendingSingleRunnable = null;
                executeSingleVolumeStep(appCtx, dir, action1x, haptic);
            };
            sPocketHandler.postDelayed(sPendingSingleRunnable, windowMs);
        });
    }

    private static void executeSingleVolumeStep(Context appCtx, int dir, String action1x, boolean haptic) {
        if (action1x != null && !DoujimaActions.ACTION_NONE.equals(action1x)) {
            DoujimaActions.executeActionAsync(appCtx, action1x, true, haptic);
        } else {
            // Normal single-press passes through cleanly to Spotify/System media volume!
            try {
                AudioManager am = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                            dir > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER,
                            0);
                }
            } catch (Exception ignored) {
            }
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Doujima1/2 Canlı Senkron", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Ekran kapalıyken Ses, Titreşim, Müzik ve Cep Modu");
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification() {
        StringBuilder sb = new StringBuilder();
        if (sProxEnabled) sb.append("BLE Yakınlık ");
        if (sPocketEnabled) sb.append("Cep(Ses±) ");
        if (sMusicEnabled) sb.append("Müzik(").append(sActiveMusicModeLabel).append(") ");
        if (sAudioEnabled) sb.append("Ses ");
        if (sHapticEnabled) sb.append("Titr ");
        if (!sTargetIp.isEmpty()) sb.append("• ").append(sTargetIp);

        PendingIntent openPi = PendingIntent.getActivity(
                this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Intent stopIntent = new Intent(this, DoujimaMirrorService.class);
        stopIntent.setAction(ACTION_STOP_ALL);
        PendingIntent stopPi = PendingIntent.getService(
                this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Doujima1/2 Arka Plan Aktif")
                .setContentText(sb.toString().trim())
                .setOngoing(true)
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(null, "Durdur", stopPi).build())
                .build();
    }

    private void refreshNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID, buildNotification());
        }
    }

    // =========================================================================
    // =========================================================================
    // 1. HYBRID WEBSOCKET + BLE NOTIFY -> AUDIO & HAPTIC MIRROR
    // =========================================================================
    private volatile boolean wsConnectedNow = false;
    private boolean mPrevClash = false;
    private boolean mPrevOd    = false;
    private Boolean mPrevPwr   = null;
    private float   mPrevBri   = 0f;
    private boolean mArmedLub  = true;
    private boolean mArmedDub  = false;
    private long    mLastLubMs = 0L;
    private long    mLastBeatMs = 0L;

    private synchronized void processMirrorTelemetryJson(String text) {
        if (text == null || synth == null) return;
        boolean clsh = extractBool(text, "\"clsh\":");
        boolean od   = extractBool(text, "\"od\":");
        boolean pwr  = extractBool(text, "\"pwr\":");
        boolean bcn  = extractBool(text, "\"bcn\":");
        boolean mus  = extractBool(text, "\"mus\":");
        int     mode = (int) extractFloat(text, "\"mode\":");
        float   bri  = extractFloat(text, "\"bri\":");
        long    now  = System.currentTimeMillis();

        if (mPrevPwr != null && mPrevPwr != pwr) {
            synth.triggerPower(pwr, sAudioEnabled, sHapticEnabled);
        }
        mPrevPwr = pwr;

        if (clsh && !mPrevClash) {
            synth.triggerClash(sAudioEnabled, sHapticEnabled);
        }
        mPrevClash = clsh;

        if (od && !mPrevOd) {
            synth.triggerOverdrive(sAudioEnabled, sHapticEnabled);
        }
        mPrevOd = od;

        // Lub-Dub Heartbeat peak mirror (when in Heartbeat mode & awake, suppressed during Music Sync)
        if (pwr && !bcn && !mus && !sMusicEnabled && mode == 0) {
            if (bri < 0.16f) {
                mArmedLub = true;
                mArmedDub = false;
            } else if (mArmedLub && bri >= 0.34f && bri > mPrevBri && (now - mLastBeatMs) > 260L) {
                mArmedLub = false;
                mArmedDub = true;
                mLastLubMs = now;
                mLastBeatMs = now;
                synth.triggerLub(sAudioEnabled, sHapticEnabled);
            } else if (mArmedDub && bri >= 0.66f && (now - mLastLubMs) >= 110L && (now - mLastLubMs) <= 480L) {
                mArmedDub = false;
                mLastBeatMs = now;
                synth.triggerDub(sAudioEnabled, sHapticEnabled);
            }
        }
        mPrevBri = bri;
    }

    private void startWsMirrorLoop() {
        if (wsRun.getAndSet(true)) return;
        DoujimaBleClient.setTelemetryListener(json -> {
            if (!wsConnectedNow && (sAudioEnabled || sHapticEnabled)) {
                processMirrorTelemetryJson(json);
            }
        });
        wsThread = new Thread(this::wsMirrorWorker, "doujima-hybrid-mirror");
        wsThread.start();
    }

    private void stopWsMirrorLoop() {
        wsRun.set(false);
        wsConnectedNow = false;
        DoujimaBleClient.setTelemetryListener(null);
        if (wsThread != null) {
            wsThread.interrupt();
            wsThread = null;
        }
    }

    private void wsMirrorWorker() {
        int bleBackoffTicks = 0;
        while (wsRun.get()) {
            boolean bleLive = DoujimaBleClient.isConnected();
            String ip = sTargetIp;
            boolean shouldTryWs = (ip != null && !ip.isEmpty()) && (!bleLive || bleBackoffTicks <= 0);

            if (shouldTryWs) {
                Socket sock = null;
                try {
                    sock = new Socket();
                    sock.connect(new InetSocketAddress(ip, 80), 1800);
                    sock.setSoTimeout(4000);

                    byte[] keyBytes = new byte[16];
                    new SecureRandom().nextBytes(keyBytes);
                    String wsKey = Base64.getEncoder().encodeToString(keyBytes);

                    String req = "GET /ws HTTP/1.1\r\n"
                            + "Host: " + ip + "\r\n"
                            + "Upgrade: websocket\r\n"
                            + "Connection: Upgrade\r\n"
                            + "Sec-WebSocket-Key: " + wsKey + "\r\n"
                            + "Sec-WebSocket-Version: 13\r\n\r\n";
                    OutputStream out = sock.getOutputStream();
                    out.write(req.getBytes(StandardCharsets.US_ASCII));
                    out.flush();

                    InputStream in = sock.getInputStream();
                    if (!readHttpUpgradeHeaders(in)) {
                        throw new Exception("WS handshake rejected");
                    }

                    wsConnectedNow = true;
                    bleBackoffTicks = 0;
                    while (wsRun.get() && !sock.isClosed()) {
                        String text = readWsTextFrame(in, out);
                        if (text == null) break;
                        if (!text.contains("\"telemetry\"")) continue;
                        processMirrorTelemetryJson(text);
                    }
                } catch (Exception ignored) {
                    // Back off Wi-Fi TCP probing (~16s) when Pure-BLE Notify is already streaming!
                    bleBackoffTicks = 6;
                } finally {
                    wsConnectedNow = false;
                    if (sock != null) {
                        try { sock.close(); } catch (Exception ignored) {}
                    }
                }
            } else if (bleBackoffTicks > 0) {
                bleBackoffTicks--;
            }

            // Wi-Fi WebSocket unavailable -> keep BLE GATT Notify live for pure-BLE Mirror!
            if (wsRun.get() && !DoujimaBleClient.isConnected() && DoujimaBleClient.hasBlePermissions(this)) {
                DoujimaBleClient.ensureConnected(this, 3000);
            }
            sleepQuiet(2500);
        }
    }

    private static boolean readHttpUpgradeHeaders(InputStream in) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int prev = 0, b;
        int crlfCount = 0;
        while ((b = in.read()) != -1) {
            baos.write(b);
            if (b == '\n' && prev == '\r') {
                crlfCount++;
                if (crlfCount == 2) break;
            } else if (b != '\r') {
                crlfCount = 0;
            }
            prev = b;
            if (baos.size() > 4096) return false;
        }
        String hdr = baos.toString("ISO-8859-1");
        return hdr.startsWith("HTTP/1.1 101");
    }

    private static String readWsTextFrame(InputStream in, OutputStream out) throws Exception {
        int b1 = in.read();
        if (b1 == -1) return null;
        int b2 = in.read();
        if (b2 == -1) return null;

        int opcode = b1 & 0x0F;
        boolean masked = (b2 & 0x80) != 0;
        long len = b2 & 0x7F;
        if (len == 126) {
            int hi = in.read(), lo = in.read();
            if (hi == -1 || lo == -1) return null;
            len = ((hi & 0xFF) << 8) | (lo & 0xFF);
        } else if (len == 127) {
            len = 0;
            for (int i = 0; i < 8; i++) {
                int x = in.read();
                if (x == -1) return null;
                len = (len << 8) | (x & 0xFF);
            }
        }
        if (len > 16384) return null;

        byte[] mask = new byte[4];
        if (masked) readFully(in, mask, 4);
        byte[] payload = new byte[(int) len];
        if (len > 0) readFully(in, payload, (int) len);
        if (masked) {
            for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
        }

        if (opcode == 0x8) return null; // Close
        if (opcode == 0x9) {            // Ping -> send masked Pong
            byte[] pong = new byte[6];
            pong[0] = (byte) 0x8A;
            pong[1] = (byte) 0x80;
            out.write(pong);
            out.flush();
            return "";
        }
        if (opcode == 0x1) {
            return new String(payload, StandardCharsets.UTF_8);
        }
        return "";
    }

    private static void readFully(InputStream in, byte[] dst, int count) throws Exception {
        int off = 0;
        while (off < count) {
            int r = in.read(dst, off, count - off);
            if (r < 0) throw new Exception("EOF");
            off += r;
        }
    }

    private static boolean extractBool(String json, String key) {
        int idx = json.indexOf(key);
        if (idx < 0) return false;
        int start = idx + key.length();
        return json.startsWith("true", start);
    }

    private static float extractFloat(String json, String key) {
        int idx = json.indexOf(key);
        if (idx < 0) return 0f;
        int start = idx + key.length();
        int end = start;
        while (end < json.length()) {
            char c = json.charAt(end);
            if ((c >= '0' && c <= '9') || c == '.' || c == '-') end++;
            else break;
        }
        try {
            return Float.parseFloat(json.substring(start, end));
        } catch (Exception e) {
            return 0f;
        }
    }

    // =========================================================================
    // 2. SPOTIFY / YT MUSIC (VISUALIZER 0) + MICROPHONE BEAT SYNC -> UDP 4210
    // =========================================================================
    private void startMusicSyncLoop() {
        if (musicRun.getAndSet(true)) return;
        musicThread = new Thread(this::musicSyncWorker, "doujima-music-sync");
        musicThread.start();
    }

    private void stopMusicSyncLoop(boolean sendStopPacket) {
        musicRun.set(false);
        if (musicThread != null) {
            musicThread.interrupt();
            musicThread = null;
        }
        if (sendStopPacket) {
            if (DoujimaBleClient.isConnected()) {
                DoujimaBleClient.sendBinaryMusicFrame((byte) 0xD0, (byte) 0x00);
            }
            if (sTargetIp != null && !sTargetIp.isEmpty()) {
                final String ip = sTargetIp;
                new Thread(() -> {
                    try (DatagramSocket ds = new DatagramSocket()) {
                        InetAddress addr = InetAddress.getByName(ip);
                        byte[] stopBuf = new byte[]{(byte) 0xD0, 0x00};
                        for (int i = 0; i < 3; i++) {
                            ds.send(new DatagramPacket(stopBuf, stopBuf.length, addr, ESP_MUSIC_UDP_PORT));
                            Thread.sleep(20);
                        }
                    } catch (Exception ignored) {
                    }
                }).start();
            }
        }
    }

    private void musicSyncWorker() {
        Visualizer vis = null;
        AudioRecord mic = null;
        DatagramSocket udp = null;

        try {
            udp = new DatagramSocket();
            InetAddress espAddr = null;
            boolean preferBleMusic = false;

            // Verify whether ESP32 Wi-Fi is actually reachable vs Pure-BLE mode!
            // (UDP send() never throws for an offline LAN IP, so probing prevents black-hole frames.)
            DoujimaQuickApi.QuickState initSt = DoujimaQuickApi.execute(this, "cmd=status");
            if (initSt.ok && initSt.wifi && !initSt.viaBle && initSt.ip != null && !initSt.ip.isEmpty()) {
                try { espAddr = InetAddress.getByName(initSt.ip); } catch (Exception ignored) {}
                sTargetIp = initSt.ip;
            } else if (initSt.ok && (!initSt.wifi || initSt.viaBle)) {
                preferBleMusic = true;
            } else if (sTargetIp != null && !sTargetIp.isEmpty()) {
                try { espAddr = InetAddress.getByName(sTargetIp); } catch (Exception ignored) {}
            }

            if ((preferBleMusic || espAddr == null) && DoujimaBleClient.hasBlePermissions(this)) {
                DoujimaBleClient.ensureConnected(this, 3000);
            }

            // Try Visualizer(0) for internal Spotify / YT Music / System Media capture
            byte[] fftBuf = null;
            byte[] waveBuf = null;
            if (sMusicSource != MUSIC_SRC_MIC) {
                try {
                    vis = new Visualizer(0);
                    int capSize = Visualizer.getCaptureSizeRange()[1];
                    capSize = Math.min(256, Math.max(128, capSize));
                    vis.setCaptureSize(capSize);
                    vis.setEnabled(true);
                    fftBuf  = new byte[capSize];
                    waveBuf = new byte[capSize];
                } catch (Exception e) {
                    if (vis != null) {
                        try { vis.release(); } catch (Exception ignored) {}
                        vis = null;
                    }
                }
            }

            // Prepare Microphone AudioRecord for MIC mode or AUTO fallback
            int micRate = 16000;
            short[] micBuf = new short[512];
            if (sMusicSource == MUSIC_SRC_MIC || sMusicSource == MUSIC_SRC_AUTO || vis == null) {
                try {
                    int minBuf = AudioRecord.getMinBufferSize(
                            micRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                    mic = new AudioRecord(
                            MediaRecorder.AudioSource.MIC,
                            micRate,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            Math.max(minBuf, micBuf.length * 4));
                    if (mic.getState() == AudioRecord.STATE_INITIALIZED) {
                        mic.startRecording();
                    } else {
                        mic.release();
                        mic = null;
                    }
                } catch (Exception e) {
                    if (mic != null) {
                        try { mic.release(); } catch (Exception ignored) {}
                        mic = null;
                    }
                }
            }

            float agcPeak = 0.15f;
            float smoothOut = 0.0f;
            int silentMediaFrames = 0;
            String lastLabel = "";
            byte[] pkt = new byte[2];
            pkt[0] = (byte) 0xD2;

            while (musicRun.get()) {
                float mediaEnergy = 0f;
                boolean gotMedia = false;

                if (vis != null && sMusicSource != MUSIC_SRC_MIC) {
                    try {
                        int stFft = vis.getFft(fftBuf);
                        int stWav = vis.getWaveForm(waveBuf);
                        if (stFft == Visualizer.SUCCESS && stWav == Visualizer.SUCCESS) {
                            // Bass & low-mid FFT bins (bins 1..14 emphasize kick/bass beat!)
                            double bassSum = 0.0;
                            int bins = Math.min(16, fftBuf.length / 2);
                            for (int i = 1; i < bins; i++) {
                                double re = fftBuf[2 * i];
                                double im = fftBuf[2 * i + 1];
                                bassSum += Math.hypot(re, im);
                            }
                            double bassNorm = (bassSum / Math.max(1, bins - 1)) / 90.0;

                            // Waveform RMS check
                            double wavSum = 0.0;
                            for (byte b : waveBuf) {
                                int centered = (b & 0xFF) - 128;
                                wavSum += centered * centered;
                            }
                            double wavRms = Math.sqrt(wavSum / waveBuf.length) / 96.0;
                            mediaEnergy = (float) Math.max(bassNorm, wavRms);
                            gotMedia = (mediaEnergy > 0.012f);
                        }
                    } catch (Exception ignored) {
                    }
                }

                float micEnergy = 0f;
                if (mic != null && (sMusicSource == MUSIC_SRC_MIC || (sMusicSource == MUSIC_SRC_AUTO && !gotMedia))) {
                    int n = mic.read(micBuf, 0, micBuf.length);
                    if (n > 0) {
                        double sumSq = 0.0;
                        for (int i = 0; i < n; i++) {
                            double v = micBuf[i] / 32768.0;
                            sumSq += v * v;
                        }
                        micEnergy = (float) Math.sqrt(sumSq / n) * 4.2f;
                    }
                }

                float chosenEnergy;
                String modeLabel;
                if (sMusicSource == MUSIC_SRC_MIC) {
                    chosenEnergy = micEnergy;
                    modeLabel = "MİK";
                } else if (sMusicSource == MUSIC_SRC_MEDIA) {
                    chosenEnergy = mediaEnergy;
                    modeLabel = "MEDYA";
                } else {
                    if (gotMedia) {
                        silentMediaFrames = 0;
                        chosenEnergy = mediaEnergy;
                        modeLabel = "MEDYA";
                    } else {
                        silentMediaFrames++;
                        if (silentMediaFrames > 25 && mic != null) {
                            chosenEnergy = micEnergy;
                            modeLabel = "MİK";
                        } else {
                            chosenEnergy = mediaEnergy;
                            modeLabel = "MEDYA";
                        }
                    }
                }

                if (!modeLabel.equals(lastLabel)) {
                    lastLabel = modeLabel;
                    sActiveMusicModeLabel = modeLabel;
                    refreshNotification();
                }

                // Adaptive Automatic Gain Control (tracks rolling loudness cleanly)
                if (chosenEnergy > agcPeak) {
                    agcPeak = agcPeak * 0.65f + chosenEnergy * 0.35f;
                } else {
                    agcPeak = Math.max(0.06f, agcPeak * 0.985f);
                }

                float norm = Math.max(0f, Math.min(1f, chosenEnergy / agcPeak));
                // Emphasize beat punch (gamma curve on beat contrast)
                float punched = (float) Math.pow(norm, 1.35);
                if (chosenEnergy < 0.010f) punched = 0f;

                float alpha = (punched > smoothOut) ? 0.55f : 0.25f;
                smoothOut += (punched - smoothOut) * alpha;

                int byteVal = Math.max(0, Math.min(255, Math.round(smoothOut * 255f)));
                pkt[1] = (byte) byteVal;

                boolean sentFrame = false;
                if (preferBleMusic || espAddr == null) {
                    if (DoujimaBleClient.isConnected()) {
                        sentFrame = DoujimaBleClient.sendBinaryMusicFrame((byte) 0xD2, (byte) byteVal);
                    } else if (DoujimaBleClient.hasBlePermissions(this)) {
                        DoujimaBleClient.ensureConnected(this, 1800);
                        if (DoujimaBleClient.isConnected()) {
                            sentFrame = DoujimaBleClient.sendBinaryMusicFrame((byte) 0xD2, (byte) byteVal);
                        }
                    }
                } else {
                    try {
                        udp.send(new DatagramPacket(pkt, pkt.length, espAddr, ESP_MUSIC_UDP_PORT));
                        sentFrame = true;
                    } catch (Exception ignored) {
                        if (DoujimaBleClient.isConnected()) {
                            sentFrame = DoujimaBleClient.sendBinaryMusicFrame((byte) 0xD2, (byte) byteVal);
                        }
                    }
                }

                sleepQuiet((!preferBleMusic && espAddr != null && sentFrame) ? 34 : 48); // ~29 Hz UDP, ~21 Hz BLE WRITE_NR
            }
        } catch (Exception ignored) {
        } finally {
            if (vis != null) {
                try { vis.setEnabled(false); vis.release(); } catch (Exception ignored) {}
            }
            if (mic != null) {
                try { mic.stop(); mic.release(); } catch (Exception ignored) {}
            }
            if (udp != null) {
                try { udp.close(); } catch (Exception ignored) {}
            }
            sActiveMusicModeLabel = "HAZIR";
        }
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }
}
