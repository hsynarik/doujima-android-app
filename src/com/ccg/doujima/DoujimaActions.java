package com.ccg.doujima;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Central Configurable Action Registry for:
 *  - 4×2 Tactical Home/Lock Screen Widget (4 customizable button slots)
 *  - 1×1 Pinned Home Screen Shortcuts & App-Icon Long-Press Shortcuts
 *  - Screen-OFF Pocket Mode Hardware Volume Keys (Vol+ 2x, Vol- 2x, Vol+ 1x, Vol- 1x)
 */
public final class DoujimaActions {

    public static final String ACTION_NONE          = "none";
    public static final String ACTION_TOGGLE_POWER  = "toggle_power";
    public static final String ACTION_CLASH         = "clash";
    public static final String ACTION_OVERDRIVE     = "overdrive";
    public static final String ACTION_TOGGLE_BEACON = "toggle_beacon";
    public static final String ACTION_NEXT_MODE     = "next_mode";
    public static final String ACTION_TOGGLE_LOCK   = "toggle_lock";
    public static final String ACTION_TOGGLE_MUSIC  = "toggle_music";
    public static final String ACTION_TOGGLE_MIRROR = "toggle_mirror";
    public static final String ACTION_CHOREO_TOGGLE = "choreo_toggle";
    public static final String ACTION_PRESET_STAGE  = "preset_stage";
    public static final String ACTION_PRESET_PHOTO  = "preset_photo";
    public static final String ACTION_PRESET_DUEL   = "preset_duel";
    public static final String ACTION_PRESET_ECO    = "preset_eco";
    public static final String ACTION_SLOT_0        = "slot_0";
    public static final String ACTION_SLOT_1        = "slot_1";
    public static final String ACTION_SLOT_2        = "slot_2";
    public static final String ACTION_TOGGLE_WIFI   = "toggle_wifi";

    // Configurable Widget Slot Pref Keys
    public static final String KEY_WIDGET_SLOT_PREFIX = "widget_slot_";
    public static final String[] DEFAULT_WIDGET_SLOTS = {
            ACTION_TOGGLE_POWER,
            ACTION_CLASH,
            ACTION_OVERDRIVE,
            ACTION_TOGGLE_BEACON
    };

    // Configurable Pocket Mode (Volume Keys) Pref Keys
    public static final String KEY_POCKET_ENABLED   = "pocket_enabled";
    public static final String KEY_POCKET_VOL_UP_2X = "pocket_vol_up_2x";
    public static final String KEY_POCKET_VOL_DN_2X = "pocket_vol_dn_2x";
    public static final String KEY_POCKET_VOL_UP_1X = "pocket_vol_up_1x";
    public static final String KEY_POCKET_VOL_DN_1X = "pocket_vol_dn_1x";
    public static final String KEY_POCKET_WINDOW_MS = "pocket_window_ms";
    public static final String KEY_POCKET_HAPTIC    = "pocket_haptic";

    public static final class ActionSpec {
        public final String id;
        public final String label;
        public final String widgetLabel;
        public final String quickQuery;
        public final int    iconRes;
        public final boolean strongHaptic;
        public final int    accentStyle; // 0=crimson, 1=pine, 2=dark

        public ActionSpec(String id, String label, String widgetLabel, String quickQuery,
                          int iconRes, boolean strongHaptic, int accentStyle) {
            this.id = id;
            this.label = label;
            this.widgetLabel = widgetLabel;
            this.quickQuery = quickQuery;
            this.iconRes = iconRes;
            this.strongHaptic = strongHaptic;
            this.accentStyle = accentStyle;
        }
    }

    public static final ActionSpec[] ALL_ACTIONS = {
            new ActionSpec(ACTION_TOGGLE_POWER,  "⚡ Işık Aç / Kapa (Uyandır)",   "⚡ IŞIK",       "cmd=toggle_power",       R.drawable.ic_qs_power,     false, 0),
            new ActionSpec(ACTION_CLASH,         "💥 Darbe Flaş (%100 Çarpışma)", "💥 DARBE",      "cmd=clash",              R.drawable.ic_qs_clash,     true,  0),
            new ActionSpec(ACTION_OVERDRIVE,     "🔥 Aşırı Güç (4 sn Overdrive)", "🔥 AŞIRI GÜÇ",  "cmd=overdrive",          R.drawable.ic_qs_overdrive, true,  1),
            new ActionSpec(ACTION_TOGGLE_BEACON, "🚨 Kulis Feneri (Acil Bulucu)", "🚨 FENER",      "cmd=toggle_beacon",      R.drawable.ic_qs_beacon,    false, 2),
            new ActionSpec(ACTION_NEXT_MODE,     "💓 Sonraki Işık Modu",          "💓 MOD GEÇ",    "cmd=next_mode",          R.drawable.ic_qs_mode,      false, 2),
            new ActionSpec(ACTION_TOGGLE_LOCK,   "🔒 Sap Kilidi (TTP223)",        "🔒 SAP KİLİT",  "cmd=toggle_lock",        R.drawable.ic_qs_lock,      false, 2),
            new ActionSpec(ACTION_TOGGLE_MUSIC,  "🎵 Müzik Eşlik (S23 Medya/Mik)","🎵 MÜZİK",      null,                     R.drawable.ic_qs_music,     false, 1),
            new ActionSpec(ACTION_TOGGLE_MIRROR, "🔊 Ses & Titreşim Aynası",      "🔊 SES/TİTR",   null,                     R.drawable.ic_qs_mirror,    false, 2),
            new ActionSpec(ACTION_CHOREO_TOGGLE, "🎬 Sahne Koreografisi Başlat",  "🎬 SAHNE",      "cmd=choreo_toggle",      R.drawable.ic_qs_overdrive, true,  0),
            new ActionSpec(ACTION_PRESET_STAGE,  "🎭 Sahne Gösteri Profili",      "🎭 SAHNE PRO",  "cmd=preset&name=stage",  R.drawable.ic_qs_mode,      false, 0),
            new ActionSpec(ACTION_PRESET_PHOTO,  "📸 Fotoğraf / Video Profili",   "📸 FOTO PRO",   "cmd=preset&name=photo",  R.drawable.ic_qs_power,     false, 1),
            new ActionSpec(ACTION_PRESET_DUEL,   "⚔️ Düello Gizlilik Profili",    "⚔️ DÜELLO",     "cmd=preset&name=duel",   R.drawable.ic_qs_clash,     false, 0),
            new ActionSpec(ACTION_PRESET_ECO,    "🔋 Fuar Eko Pil Profili",       "🔋 EKO PRO",    "cmd=preset&name=eco",    R.drawable.ic_qs_beacon,    false, 1),
            new ActionSpec(ACTION_SLOT_0,        "💾 Kişisel Slot 1 Yükle",       "💾 SLOT 1",     "cmd=slot_load&index=0",  R.drawable.ic_qs_mode,      false, 2),
            new ActionSpec(ACTION_SLOT_1,        "💾 Kişisel Slot 2 Yükle",       "💾 SLOT 2",     "cmd=slot_load&index=1",  R.drawable.ic_qs_mode,      false, 2),
            new ActionSpec(ACTION_SLOT_2,        "💾 Kişisel Slot 3 Yükle",       "💾 SLOT 3",     "cmd=slot_load&index=2",  R.drawable.ic_qs_mode,      false, 2),
            new ActionSpec(ACTION_TOGGLE_WIFI,   "📡 ESP32 Wi-Fi Aç/Kapa (BLE↔Wi-Fi)", "📡 WI-FI",   "cmd=toggle_wifi",        R.drawable.ic_qs_wifi,      false, 1)
    };

    private static final ExecutorService EXEC = Executors.newCachedThreadPool();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static ActionSpec findSpec(String id) {
        if (id == null || ACTION_NONE.equals(id)) return null;
        for (ActionSpec s : ALL_ACTIONS) {
            if (s.id.equals(id)) return s;
        }
        return ALL_ACTIONS[0];
    }

    public static String getActionDisplayLabel(String id) {
        if (id == null || ACTION_NONE.equals(id)) return "🔇 Kapalı (Normal Ses Tuşu)";
        ActionSpec s = findSpec(id);
        return s != null ? s.label : id;
    }

    public static String getWidgetSlotAction(Context ctx, int slotIdx) {
        SharedPreferences sp = ctx.getSharedPreferences(DoujimaQuickApi.PREFS, Context.MODE_PRIVATE);
        String def = (slotIdx >= 0 && slotIdx < DEFAULT_WIDGET_SLOTS.length)
                ? DEFAULT_WIDGET_SLOTS[slotIdx] : ACTION_CLASH;
        return sp.getString(KEY_WIDGET_SLOT_PREFIX + slotIdx, def);
    }

    public static void setWidgetSlotAction(Context ctx, int slotIdx, String actionId) {
        ctx.getSharedPreferences(DoujimaQuickApi.PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_WIDGET_SLOT_PREFIX + slotIdx, actionId).apply();
        DoujimaTacticalWidget.refreshAllWidgets(ctx, null);
    }

    // Pocket Mode Prefs Helpers
    public static boolean isPocketEnabled(Context ctx) {
        return ctx.getSharedPreferences(DoujimaQuickApi.PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_POCKET_ENABLED, false);
    }

    public static String getPocketAction(Context ctx, String prefKey, String defVal) {
        return ctx.getSharedPreferences(DoujimaQuickApi.PREFS, Context.MODE_PRIVATE)
                .getString(prefKey, defVal);
    }

    public static int getPocketWindowMs(Context ctx) {
        return ctx.getSharedPreferences(DoujimaQuickApi.PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_POCKET_WINDOW_MS, 450);
    }

    public static boolean isPocketHapticEnabled(Context ctx) {
        return ctx.getSharedPreferences(DoujimaQuickApi.PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_POCKET_HAPTIC, true);
    }

    public static void executeActionAsync(Context ctx, String actionId, boolean showToast, boolean haptic) {
        final Context appCtx = ctx.getApplicationContext();
        final ActionSpec spec = findSpec(actionId);
        if (spec == null) return;

        if (haptic) {
            DoujimaQuickApi.vibrateTick(appCtx, spec.strongHaptic);
        }

        EXEC.execute(() -> {
            SharedPreferences sp = appCtx.getSharedPreferences(DoujimaQuickApi.PREFS, Context.MODE_PRIVATE);

            if (ACTION_TOGGLE_MUSIC.equals(spec.id)) {
                boolean next = !DoujimaMirrorService.sMusicEnabled;
                sp.edit().putBoolean(DoujimaQuickApi.KEY_MUSIC, next).apply();
                if (next) {
                    DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(appCtx, "cmd=status");
                    String ip = st.ok ? st.ip : DoujimaQuickApi.getSavedIp(appCtx);
                    if (!st.ok && !DoujimaBleClient.isConnected() && (ip == null || ip.isEmpty())) {
                        sp.edit().putBoolean(DoujimaQuickApi.KEY_MUSIC, false).apply();
                        if (showToast) toast(appCtx, "Doujima1/2 bulunamadı (Bluetooth veya Hotspot açık mı?)");
                        return;
                    }
                    DoujimaQuickApi.syncMirrorServiceFromPrefs(appCtx, ip);
                    if (showToast) toast(appCtx, st.viaBle ? "🎵 Müzik Eşlik AÇIK (BLE)" : "🎵 Müzik Eşlik AÇIK");
                    DoujimaTacticalWidget.refreshAllWidgets(appCtx, st.ok ? st : null);
                } else {
                    DoujimaQuickApi.syncMirrorServiceFromPrefs(appCtx, null);
                    DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(appCtx, "cmd=music_stop");
                    if (showToast) toast(appCtx, "🎵 Müzik Eşlik KAPALI");
                    DoujimaTacticalWidget.refreshAllWidgets(appCtx, st.ok ? st : null);
                }
                return;
            }

            if (ACTION_TOGGLE_MIRROR.equals(spec.id)) {
                boolean next = !(DoujimaMirrorService.sAudioEnabled || DoujimaMirrorService.sHapticEnabled);
                sp.edit()
                        .putBoolean(DoujimaQuickApi.KEY_AUDIO, next)
                        .putBoolean(DoujimaQuickApi.KEY_HAPTIC, next)
                        .apply();
                if (next) {
                    DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(appCtx, "cmd=status");
                    String ip = st.ok ? st.ip : DoujimaQuickApi.getSavedIp(appCtx);
                    if (!st.ok && !DoujimaBleClient.isConnected() && (ip == null || ip.isEmpty())) {
                        sp.edit().putBoolean(DoujimaQuickApi.KEY_AUDIO, false)
                                .putBoolean(DoujimaQuickApi.KEY_HAPTIC, false).apply();
                        if (showToast) toast(appCtx, "Doujima1/2 bulunamadı");
                        return;
                    }
                    DoujimaQuickApi.syncMirrorServiceFromPrefs(appCtx, ip);
                    if (showToast) toast(appCtx, st.viaBle ? "🔊 Ses & Titreşim Aynası AÇIK (BLE)" : "🔊 Ses & Titreşim Aynası AÇIK");
                } else {
                    DoujimaQuickApi.syncMirrorServiceFromPrefs(appCtx, null);
                    if (showToast) toast(appCtx, "🔊 Ses & Titreşim Aynası KAPALI");
                }
                return;
            }

            if (spec.quickQuery != null) {
                DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(appCtx, spec.quickQuery);
                if (!st.ok) {
                    if (showToast) toast(appCtx, "Doujima1/2 bulunamadı (Bluetooth veya Hotspot açık mı?)");
                    return;
                }
                DoujimaTacticalWidget.refreshAllWidgets(appCtx, st);
                if (showToast) {
                    String via = st.viaBle ? " [BLE]" : "";
                    String msg = spec.label + via;
                    if (ACTION_TOGGLE_POWER.equals(spec.id)) {
                        msg = (st.pwr ? "⚡ Doujima1/2 UYANDIRILDI" : "⚡ Doujima1/2 UYKU MODUNDA") + via;
                    } else if (ACTION_NEXT_MODE.equals(spec.id)) {
                        msg = "💓 Mod: " + DoujimaQuickApi.modeLabel(st.mode) + via;
                    } else if (ACTION_TOGGLE_BEACON.equals(spec.id)) {
                        msg = (st.bcn ? "🚨 Kulis Feneri AKTİF!" : "🚨 Kulis Feneri KAPALI") + via;
                    } else if (ACTION_TOGGLE_LOCK.equals(spec.id)) {
                        msg = (st.tLck ? "🔒 Dokunmatik Sap KİLİTLİ" : "🔓 Dokunmatik Sap SERBEST") + via;
                    } else if (ACTION_TOGGLE_WIFI.equals(spec.id)) {
                        msg = st.wifi
                                ? "📡 ESP32 Wi-Fi AÇILDI (Hotspot / Web HUD / OTA Hazır)"
                                : "🔵 Saf BLE Fuar Modu (ESP32 Wi-Fi Kapalı — Pil Tasarrufu)";
                    }
                    toast(appCtx, msg);
                }
            }
        });
    }

    /**
     * Pins a custom 1×1 Neon Crimson shortcut icon directly onto the S23 Home Screen.
     */
    public static void requestPinHomeShortcut(Context ctx, ActionSpec spec) {
        if (Build.VERSION.SDK_INT < 26) {
            toast(ctx, "Android 8+ gerekli.");
            return;
        }
        ShortcutManager sm = ctx.getSystemService(ShortcutManager.class);
        if (sm == null || !sm.isRequestPinShortcutSupported()) {
            toast(ctx, "Başlatıcı 1×1 kısayol sabitlemeyi desteklemiyor.");
            return;
        }

        Intent launch = new Intent(ctx, QuickActionActivity.class);
        launch.setAction("com.ccg.doujima.ACTION_QUICK_SHORTCUT");
        launch.putExtra(QuickActionActivity.EXTRA_ACTION_ID, spec.id);

        String cleanShort = spec.widgetLabel.replaceAll("^[^\\p{L}\\p{N}]+\\s*", "").trim();
        if (cleanShort.isEmpty()) cleanShort = spec.label;

        Icon badgeIcon = Icon.createWithBitmap(renderNeonShortcutBitmap(ctx, spec));
        ShortcutInfo info = new ShortcutInfo.Builder(ctx, "pin_" + spec.id + "_" + (System.currentTimeMillis() % 10000))
                .setShortLabel(cleanShort)
                .setLongLabel("Doujima1/2 • " + cleanShort)
                .setIcon(badgeIcon)
                .setIntent(launch)
                .build();

        sm.requestPinShortcut(info, null);
    }

    private static Bitmap renderNeonShortcutBitmap(Context ctx, ActionSpec spec) {
        int size = 192;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);

        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        int cStart = (spec.accentStyle == 1) ? Color.parseColor("#184E3B") : Color.parseColor("#4D0919");
        int cEnd   = Color.parseColor("#0B050E");
        bg.setShader(new LinearGradient(0, 0, size, size, cStart, cEnd, Shader.TileMode.CLAMP));
        c.drawCircle(size / 2f, size / 2f, size * 0.46f, bg);

        Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(7f);
        rim.setColor((spec.accentStyle == 1) ? Color.parseColor("#5CE0A4") : Color.parseColor("#FF2A50"));
        c.drawCircle(size / 2f, size / 2f, size * 0.44f, rim);

        Drawable d = ctx.getDrawable(spec.iconRes);
        if (d != null) {
            int pad = 48;
            d.setBounds(pad, pad, size - pad, size - pad);
            d.draw(c);
        }
        return bmp;
    }

    private static void toast(Context ctx, String msg) {
        MAIN.post(() -> Toast.makeText(ctx.getApplicationContext(), msg, Toast.LENGTH_SHORT).show());
    }
}
