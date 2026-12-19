package com.ccg.doujima;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.util.List;

/**
 * Shared Hybrid BLE GATT + Wi-Fi HTTP Transport for Galaxy S23 Quick Settings,
 * 4×2 Tactical Widget, 1×1 Shortcuts, and Pocket Mode.
 * Automatically routes via Wi-Fi HTTP OR BLE GATT (even when ESP32 Wi-Fi & S23 Hotspot are OFF!).
 */
public final class DoujimaQuickApi {

    public static final String PREFS       = "doujima_app_prefs";
    public static final String KEY_LAST_IP = "last_ip";
    public static final String KEY_AUDIO   = "audio_on";
    public static final String KEY_HAPTIC  = "haptic_on";
    public static final String KEY_MUSIC   = "music_on";
    public static final String KEY_MSRC    = "music_src";
    public static final String KEY_PROX    = "prox_on";

    public static final String[] MODE_SHORT_NAMES = {
            "Kalp Atışı",
            "Kagune Nefes",
            "Kararsız RC",
            "Sabit Işık",
            "Gizlilik"
    };

    public static final class QuickState {
        public boolean ok;
        public boolean viaBle;
        public String  ip;
        public boolean pwr;
        public int     mode;
        public boolean bcn;
        public boolean tLck;
        public boolean mus;
        public boolean wifi;
        public boolean sta;
        public int     batP;
        public boolean batD;
        public int     remM;
    }

    public static String getSavedIp(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String ip = sp.getString(KEY_LAST_IP, null);
        if (ip != null && !ip.isEmpty()) return ip;
        if (DoujimaMirrorService.sTargetIp != null && !DoujimaMirrorService.sTargetIp.isEmpty()) {
            return DoujimaMirrorService.sTargetIp;
        }
        return null;
    }

    public static void saveIp(Context ctx, String ip) {
        if (ip == null || ip.isEmpty()) return;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_LAST_IP, ip).apply();
        DoujimaMirrorService.sTargetIp = ip;
    }

    /**
     * Default Pure-BLE First Hybrid execution order:
     *  1) BLE GATT direct (already connected ~15 ms, cached MAC ~300 ms — zero hotspot/Wi-Fi needed!)
     *  2) Fast HTTP to last known Wi-Fi IP (if BLE is off or out of range)
     *  3) AP 192.168.4.1 / mDNS doujima.local / local hotspot subnet fallback
     */
    public static QuickState execute(Context ctx, String query) {
        // 1) Default Pure-BLE First (instant & works even with ESP32 Wi-Fi + S23 Hotspot OFF!)
        if (DoujimaBleClient.hasBlePermissions(ctx)) {
            String bleJson = DoujimaBleClient.sendCommandAndWaitState(ctx, query, 1600);
            QuickState bleSt = parseStateJson(bleJson, null, true);
            if (bleSt.ok) {
                if (bleSt.ip != null && !bleSt.ip.isEmpty()) saveIp(ctx, bleSt.ip);
                return bleSt;
            }
        }

        // 2) Fast HTTP fallback to last known Wi-Fi IP
        String ip = getSavedIp(ctx);
        if (ip != null) {
            QuickState st = callRaw(ip, query, 900);
            if (st.ok) return st;
        }

        // 4) Direct AP fallback (192.168.4.1)
        QuickState ap = callRaw("192.168.4.1", query, 800);
        if (ap.ok) {
            saveIp(ctx, "192.168.4.1");
            return ap;
        }

        // 5) mDNS hostname resolution
        try {
            InetAddress addr = InetAddress.getByName("doujima.local");
            String resolved = addr.getHostAddress();
            if (resolved != null && !resolved.equals(ip)) {
                QuickState mdns = callRaw(resolved, query, 1100);
                if (mdns.ok) {
                    saveIp(ctx, resolved);
                    return mdns;
                }
            }
        } catch (Exception ignored) {
        }

        // 6) Quick scan of known hotspot subnets
        List<String> subnets = EspFinder.getLocalIpv4Subnets();
        for (String prefix : subnets) {
            for (int host : new int[]{246, 2, 100, 101, 50, 150, 200}) {
                String cand = prefix + host;
                if (cand.equals(ip)) continue;
                QuickState st = callRaw(cand, query, 380);
                if (st.ok) {
                    saveIp(ctx, cand);
                    return st;
                }
            }
        }

        return new QuickState();
    }

    /**
     * Explicitly executes a command over BLE GATT (ideal for waking Wi-Fi ON when Wi-Fi is OFF!).
     */
    public static QuickState executeViaBleOnly(Context ctx, String query) {
        if (!DoujimaBleClient.hasBlePermissions(ctx)) return new QuickState();
        String bleJson = DoujimaBleClient.sendCommandAndWaitState(ctx, query, 1800);
        QuickState st = parseStateJson(bleJson, null, true);
        if (st.ok && st.ip != null && !st.ip.isEmpty()) {
            saveIp(ctx, st.ip);
        }
        return st;
    }

    private static QuickState callRaw(String ip, String query, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://" + ip + "/api/quick?" + query);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestMethod("GET");
            if (conn.getResponseCode() == 200) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    return parseStateJson(sb.toString(), ip, false);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return new QuickState();
    }

    public static QuickState parseStateJson(String json, String fallbackIp, boolean viaBle) {
        QuickState st = new QuickState();
        if (json == null || !json.contains("\"ok\":true")) return st;
        st.ok     = true;
        st.viaBle = viaBle;
        String parsedIp = extractString(json, "\"ip\":\"");
        st.ip     = (parsedIp != null && !parsedIp.isEmpty()) ? parsedIp : fallbackIp;
        st.pwr    = extractBool(json, "\"pwr\":");
        st.mode   = extractInt(json, "\"mode\":");
        st.bcn    = extractBool(json, "\"bcn\":");
        st.tLck   = extractBool(json, "\"tLck\":");
        st.mus    = extractBool(json, "\"mus\":");
        st.wifi   = !json.contains("\"wifi\":") || extractBool(json, "\"wifi\":");
        st.sta    = extractBool(json, "\"sta\":");
        st.batP   = extractInt(json, "\"batP\":");
        st.batD   = extractBool(json, "\"batD\":");
        st.remM   = extractInt(json, "\"remM\":");
        return st;
    }

    public static void syncMirrorServiceFromPrefs(Context ctx, String resolvedIp) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean audio  = sp.getBoolean(KEY_AUDIO, false);
        boolean haptic = sp.getBoolean(KEY_HAPTIC, false);
        boolean music  = sp.getBoolean(KEY_MUSIC, false);
        boolean pocket = sp.getBoolean(DoujimaActions.KEY_POCKET_ENABLED, false);
        boolean prox   = sp.getBoolean(KEY_PROX, false);
        int src        = sp.getInt(KEY_MSRC, DoujimaMirrorService.MUSIC_SRC_AUTO);
        String ip      = (resolvedIp != null && !resolvedIp.isEmpty()) ? resolvedIp : getSavedIp(ctx);

        if (!audio && !haptic && !music && !pocket && !prox) {
            Intent stop = new Intent(ctx, DoujimaMirrorService.class);
            stop.setAction(DoujimaMirrorService.ACTION_STOP_ALL);
            try {
                ctx.startService(stop);
            } catch (Exception ignored) {
            }
            return;
        }

        Intent it = new Intent(ctx, DoujimaMirrorService.class);
        it.setAction(DoujimaMirrorService.ACTION_CONFIGURE);
        if (ip != null) it.putExtra(DoujimaMirrorService.EXTRA_ESP_IP, ip);
        it.putExtra(DoujimaMirrorService.EXTRA_AUDIO_ON, audio);
        it.putExtra(DoujimaMirrorService.EXTRA_HAPTIC_ON, haptic);
        it.putExtra(DoujimaMirrorService.EXTRA_MUSIC_ON, music);
        it.putExtra(DoujimaMirrorService.EXTRA_MUSIC_SRC, src);
        it.putExtra(DoujimaMirrorService.EXTRA_POCKET_ON, pocket);
        it.putExtra(DoujimaMirrorService.EXTRA_PROX_ON, prox);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(it);
            } else {
                ctx.startService(it);
            }
        } catch (Exception ignored) {
        }
    }

    public static void vibrateTick(Context ctx, boolean strong) {
        try {
            Vibrator vib;
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager vm = (VibratorManager) ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                vib = (vm != null) ? vm.getDefaultVibrator() : null;
            } else {
                vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vib != null && vib.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= 26) {
                    vib.vibrate(VibrationEffect.createOneShot(strong ? 55 : 22, strong ? 245 : 140));
                }
            }
        } catch (Exception ignored) {
        }
    }

    public static String modeLabel(int mode) {
        if (mode >= 0 && mode < MODE_SHORT_NAMES.length) return MODE_SHORT_NAMES[mode];
        return "Kalp Atışı";
    }

    private static boolean extractBool(String json, String key) {
        int idx = json.indexOf(key);
        if (idx < 0) return false;
        int start = idx + key.length();
        return start + 4 <= json.length() && json.startsWith("true", start);
    }

    private static int extractInt(String json, String key) {
        int idx = json.indexOf(key);
        if (idx < 0) return 0;
        int start = idx + key.length();
        int end = start;
        while (end < json.length()) {
            char c = json.charAt(end);
            if ((c >= '0' && c <= '9') || c == '-') end++;
            else break;
        }
        try {
            return Integer.parseInt(json.substring(start, end));
        } catch (Exception e) {
            return 0;
        }
    }

    private static String extractString(String json, String key) {
        int idx = json.indexOf(key);
        if (idx < 0) return "";
        int start = idx + key.length();
        int end = json.indexOf('"', start);
        if (end < start) return "";
        return json.substring(start, end);
    }
}
