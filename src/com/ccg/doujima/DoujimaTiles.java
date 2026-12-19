package com.ccg.doujima;

import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Samsung Galaxy S23 Quick Settings (Hızlı Ayarlar) Tile Suite for Doujima1/2.
 * Provides 8 instant notification-shade & lock-screen controls without opening the app.
 */
public final class DoujimaTiles {

    private static final ExecutorService EXEC = Executors.newCachedThreadPool();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static abstract class BaseDoujimaTile extends TileService {

        protected void applyTile(int state, String subtitle) {
            MAIN.post(() -> {
                Tile t = getQsTile();
                if (t == null) return;
                t.setState(state);
                if (Build.VERSION.SDK_INT >= 29 && subtitle != null) {
                    t.setSubtitle(subtitle);
                }
                t.updateTile();
            });
        }

        protected void toast(String msg) {
            MAIN.post(() -> Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_SHORT).show());
        }

        protected void runAsync(Runnable task) {
            EXEC.execute(task);
        }
    }

    // -------------------------------------------------------------------------
    // 1. DOUJIMA IŞIK (Uyandır / Uyku Modu Aç-Kapa)
    // -------------------------------------------------------------------------
    public static class PowerTile extends BaseDoujimaTile {
        @Override
        public void onStartListening() {
            runAsync(() -> {
                DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(this, "cmd=status");
                if (!st.ok) {
                    applyTile(Tile.STATE_INACTIVE, "Çevrimdışı");
                    return;
                }
                String sub = st.pwr
                        ? (st.batD ? ("Açık • %" + st.batP) : "Açık")
                        : "Uykuda";
                applyTile(st.pwr ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE, sub);
            });
        }

        @Override
        public void onClick() {
            DoujimaQuickApi.vibrateTick(this, false);
            runAsync(() -> {
                DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(this, "cmd=toggle_power");
                if (!st.ok) {
                    applyTile(Tile.STATE_INACTIVE, "Bağlantı yok");
                    toast("Doujima1/2 bulunamadı (Hotspot açık mı?)");
                    return;
                }
                applyTile(st.pwr ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE, st.pwr ? "Uyandırıldı" : "Uykuda");
            });
        }
    }

    // -------------------------------------------------------------------------
    // 2. DARBE FLAŞ (Anlık %100 Koukaku Çarpışma Patlaması)
    // -------------------------------------------------------------------------
    public static class ClashTile extends BaseDoujimaTile {
        @Override
        public void onStartListening() {
            applyTile(Tile.STATE_INACTIVE, "Anlık çarpışma");
        }

        @Override
        public void onClick() {
            DoujimaQuickApi.vibrateTick(this, true);
            applyTile(Tile.STATE_ACTIVE, "ÇARPIŞMA!");
            runAsync(() -> {
                DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(this, "cmd=clash");
                if (!st.ok) {
                    toast("Doujima1/2 bulunamadı");
                }
                MAIN.postDelayed(() -> applyTile(Tile.STATE_INACTIVE, "Anlık çarpışma"), 650);
            });
        }
    }

    // -------------------------------------------------------------------------
    // 3. AŞIRI GÜÇ (4 Saniye Overdrive Patlaması)
    // -------------------------------------------------------------------------
    public static class OverdriveTile extends BaseDoujimaTile {
        @Override
        public void onStartListening() {
            applyTile(Tile.STATE_INACTIVE, "4 sn tam güç");
        }

        @Override
        public void onClick() {
            DoujimaQuickApi.vibrateTick(this, true);
            applyTile(Tile.STATE_ACTIVE, "AŞIRI GÜÇ!");
            runAsync(() -> {
                DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(this, "cmd=overdrive");
                if (!st.ok) {
                    toast("Doujima1/2 bulunamadı");
                    applyTile(Tile.STATE_INACTIVE, "Bağlantı yok");
                    return;
                }
                MAIN.postDelayed(() -> applyTile(Tile.STATE_INACTIVE, "4 sn tam güç"), 4000);
            });
        }
    }

    // -------------------------------------------------------------------------
    // 4. KULİS FENERİ (Fuar Karanlık Kulis Bulucu Acil Strobe)
    // -------------------------------------------------------------------------
    public static class BeaconTile extends BaseDoujimaTile {
        @Override
        public void onStartListening() {
            runAsync(() -> {
                DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(this, "cmd=status");
                if (!st.ok) {
                    applyTile(Tile.STATE_INACTIVE, "Çevrimdışı");
                    return;
                }
                applyTile(st.bcn ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE, st.bcn ? "Flaş AKTİF" : "Kapalı");
            });
        }

        @Override
        public void onClick() {
            DoujimaQuickApi.vibrateTick(this, false);
            runAsync(() -> {
                DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(this, "cmd=toggle_beacon");
                if (!st.ok) {
                    toast("Doujima1/2 bulunamadı");
                    applyTile(Tile.STATE_INACTIVE, "Bağlantı yok");
                    return;
                }
                applyTile(st.bcn ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE, st.bcn ? "Flaş AKTİF" : "Kapalı");
            });
        }
    }

    // -------------------------------------------------------------------------
    // 5. IŞIK MODU (5 Mod Arasında Tek Tıkla Geçiş)
    // -------------------------------------------------------------------------
    public static class ModeTile extends BaseDoujimaTile {
        @Override
        public void onStartListening() {
            runAsync(() -> {
                DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(this, "cmd=status");
                if (!st.ok) {
                    applyTile(Tile.STATE_INACTIVE, "Çevrimdışı");
                    return;
                }
                applyTile(Tile.STATE_ACTIVE, DoujimaQuickApi.modeLabel(st.mode));
            });
        }

        @Override
        public void onClick() {
            DoujimaQuickApi.vibrateTick(this, false);
            runAsync(() -> {
                DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(this, "cmd=next_mode");
                if (!st.ok) {
                    toast("Doujima1/2 bulunamadı");
                    applyTile(Tile.STATE_INACTIVE, "Bağlantı yok");
                    return;
                }
                String name = DoujimaQuickApi.modeLabel(st.mode);
                applyTile(Tile.STATE_ACTIVE, name);
                toast("Mod: " + name);
            });
        }
    }

    // -------------------------------------------------------------------------
    // 6. MÜZİK EŞLİK (Spotify / YT Music / Mikrofon Senkronu Aç-Kapa)
    // -------------------------------------------------------------------------
    public static class MusicTile extends BaseDoujimaTile {
        @Override
        public void onStartListening() {
            boolean on = DoujimaMirrorService.sMusicEnabled;
            applyTile(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE, on ? "Şarkı Senkron" : "Kapalı");
        }

        @Override
        public void onClick() {
            DoujimaQuickApi.vibrateTick(this, false);
            SharedPreferences sp = getSharedPreferences(DoujimaQuickApi.PREFS, MODE_PRIVATE);
            boolean next = !DoujimaMirrorService.sMusicEnabled;
            sp.edit().putBoolean(DoujimaQuickApi.KEY_MUSIC, next).apply();
            applyTile(next ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE, next ? "Bağlanıyor..." : "Kapalı");

            runAsync(() -> {
                if (next) {
                    DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(this, "cmd=status");
                    String ip = st.ok ? st.ip : DoujimaQuickApi.getSavedIp(this);
                    if (!st.ok && !DoujimaBleClient.isConnected() && (ip == null || ip.isEmpty())) {
                        sp.edit().putBoolean(DoujimaQuickApi.KEY_MUSIC, false).apply();
                        applyTile(Tile.STATE_INACTIVE, "Bağlantı yok");
                        toast("Doujima1/2 bulunamadı (Bluetooth veya Hotspot açık mı?)");
                        return;
                    }
                    DoujimaQuickApi.syncMirrorServiceFromPrefs(this, (st.ok && !st.wifi) ? "" : ip);
                    applyTile(Tile.STATE_ACTIVE, st.viaBle ? "Şarkı (BLE)" : "Şarkı Senkron");
                } else {
                    DoujimaQuickApi.syncMirrorServiceFromPrefs(this, null);
                    DoujimaQuickApi.execute(this, "cmd=music_stop");
                    applyTile(Tile.STATE_INACTIVE, "Kapalı");
                }
            });
        }
    }

    // -------------------------------------------------------------------------
    // 7. SES & TİTREŞİM AYNASI (Ekran Kapalı Arka Plan Haptik + Ses)
    // -------------------------------------------------------------------------
    public static class MirrorTile extends BaseDoujimaTile {
        @Override
        public void onStartListening() {
            boolean on = DoujimaMirrorService.sAudioEnabled || DoujimaMirrorService.sHapticEnabled;
            applyTile(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE, on ? "Arka Plan AÇIK" : "Kapalı");
        }

        @Override
        public void onClick() {
            DoujimaQuickApi.vibrateTick(this, false);
            SharedPreferences sp = getSharedPreferences(DoujimaQuickApi.PREFS, MODE_PRIVATE);
            boolean next = !(DoujimaMirrorService.sAudioEnabled || DoujimaMirrorService.sHapticEnabled);
            sp.edit()
                    .putBoolean(DoujimaQuickApi.KEY_AUDIO, next)
                    .putBoolean(DoujimaQuickApi.KEY_HAPTIC, next)
                    .apply();
            applyTile(next ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE, next ? "Arka Plan AÇIK" : "Kapalı");

            runAsync(() -> {
                if (next) {
                    DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(this, "cmd=status");
                    String ip = st.ok ? st.ip : DoujimaQuickApi.getSavedIp(this);
                    if (!st.ok && !DoujimaBleClient.isConnected() && (ip == null || ip.isEmpty())) {
                        sp.edit().putBoolean(DoujimaQuickApi.KEY_AUDIO, false)
                                .putBoolean(DoujimaQuickApi.KEY_HAPTIC, false).apply();
                        applyTile(Tile.STATE_INACTIVE, "Bağlantı yok");
                        toast("Doujima1/2 bulunamadı (Bluetooth veya Hotspot açık mı?)");
                        return;
                    }
                    DoujimaQuickApi.syncMirrorServiceFromPrefs(this, (st.ok && !st.wifi) ? "" : ip);
                    applyTile(Tile.STATE_ACTIVE, st.viaBle ? "Ayna (BLE)" : "Arka Plan AÇIK");
                } else {
                    DoujimaQuickApi.syncMirrorServiceFromPrefs(this, null);
                }
            });
        }
    }

    // -------------------------------------------------------------------------
    // 8. SAP KİLİDİ (TTP223 Dokunmatik Kilidi Aç-Kapa)
    // -------------------------------------------------------------------------
    public static class TouchLockTile extends BaseDoujimaTile {
        @Override
        public void onStartListening() {
            runAsync(() -> {
                DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(this, "cmd=status");
                if (!st.ok) {
                    applyTile(Tile.STATE_INACTIVE, "Çevrimdışı");
                    return;
                }
                applyTile(st.tLck ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE, st.tLck ? "Kilitli" : "Serbest");
            });
        }

        @Override
        public void onClick() {
            DoujimaQuickApi.vibrateTick(this, false);
            runAsync(() -> {
                DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(this, "cmd=toggle_lock");
                if (!st.ok) {
                    toast("Doujima1/2 bulunamadı");
                    applyTile(Tile.STATE_INACTIVE, "Bağlantı yok");
                    return;
                }
                applyTile(st.tLck ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE, st.tLck ? "Kilitli" : "Serbest");
                toast(st.tLck ? "Dokunmatik sap kilitlendi" : "Dokunmatik sap açıldı");
            });
        }
    }

    // -------------------------------------------------------------------------
    // 9. CEP MODU (Ekran Kapalı Ses+ / Ses- Gözü Kapalı Sahne Kontrolü)
    // -------------------------------------------------------------------------
    public static class PocketTile extends BaseDoujimaTile {
        @Override
        public void onStartListening() {
            boolean on = DoujimaMirrorService.sPocketEnabled || DoujimaActions.isPocketEnabled(this);
            applyTile(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE, on ? "Ses± Aktif" : "Kapalı");
        }

        @Override
        public void onClick() {
            DoujimaQuickApi.vibrateTick(this, false);
            boolean next = !DoujimaMirrorService.sPocketEnabled;
            getSharedPreferences(DoujimaQuickApi.PREFS, MODE_PRIVATE)
                    .edit().putBoolean(DoujimaActions.KEY_POCKET_ENABLED, next).apply();
            DoujimaQuickApi.syncMirrorServiceFromPrefs(this, null);
            applyTile(next ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE, next ? "Ses± Aktif" : "Kapalı");
            toast(next ? "Cep Modu AÇIK (Ses+/Ses- çift basış aktif)" : "Cep Modu KAPALI");
        }
    }

    // -------------------------------------------------------------------------
    // 10. ESP32 WI-FI (BLE ↔ Wi-Fi Hibrit Anahtarı — Kod/OTA/Web HUD için Aç!)
    // -------------------------------------------------------------------------
    public static class WifiTile extends BaseDoujimaTile {
        @Override
        public void onStartListening() {
            runAsync(() -> {
                DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(this, "cmd=status");
                if (!st.ok) {
                    applyTile(Tile.STATE_INACTIVE, "Çevrimdışı");
                    return;
                }
                applyTile(st.wifi ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE,
                        st.wifi ? (st.sta ? "Hotspot Bağlı" : "Wi-Fi AÇIK") : "Saf BLE (Tasarruf)");
            });
        }

        @Override
        public void onClick() {
            DoujimaQuickApi.vibrateTick(this, false);
            runAsync(() -> {
                DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(this, "cmd=toggle_wifi");
                if (!st.ok) {
                    toast("Doujima1/2 bulunamadı (Bluetooth açık mı?)");
                    applyTile(Tile.STATE_INACTIVE, "Bağlantı yok");
                    return;
                }
                applyTile(st.wifi ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE,
                        st.wifi ? "Wi-Fi Açılıyor..." : "Saf BLE (Tasarruf)");
                toast(st.wifi ? "ESP32 Wi-Fi AÇILDI (Web HUD / OTA Hazır)"
                              : "ESP32 Wi-Fi KAPATILDI (Saf BLE Pil Tasarrufu)");
            });
        }
    }
}
