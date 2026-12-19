<div align="center">

# 📱 CCG // QUINQUE: DOUJIMA 1/2 — Android Companion App

**ESP32 Tabanlı Koutarou Amon "Doujima 1/2" Cosplay Quinque'i için Sıfır Bağımlılıklı, Saf BLE Destekli Yerel Android Kontrol Uygulaması (Samsung Galaxy S23 Optimize)**

*Zero-dependency native Android companion app for the ESP32 Doujima 1/2 Quinque cosplay prop — Pure-BLE WebSocket HUD bridge, 10 Quick Settings Tiles, 4×2 Tactical Widget, Pocket Mode, Music Sync & Screen-Off Haptic Mirror.*

<br/>

[![Platform](https://img.shields.io/badge/Android-8.0%2B%20(API%2026--35)-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com/)
[![Version](https://img.shields.io/badge/App-v2.6.0-E50914?style=for-the-badge)](#)
[![Language](https://img.shields.io/badge/Java-Pure%20SDK%20(Zero%20Deps)-f97316?style=for-the-badge&logo=openjdk&logoColor=white)](#bağımsız-derleme-ve-yükleme)
[![Size](https://img.shields.io/badge/APK%20Boyutu-~311%20KB-0ea5e9?style=for-the-badge)](#)
[![Protocol](https://img.shields.io/badge/Bağlantı-Saf%20BLE%20GATT%20%2B%20Wi--Fi%20OTA-6366f1?style=for-the-badge&logo=bluetooth&logoColor=white)](#sistem-mimarisi)
[![License](https://img.shields.io/badge/License-MIT-a855f7?style=for-the-badge)](LICENSE)

</div>

> **⚡ ESP32 Firmware & Donanım Rehberi (Ayrı Repo):** Bu uygulama, ESP32 üzerinde çalışan **Doujima 1/2 v2.6.1+** firmware'i ile eşleşir.
> 👉 ESP32 C++ kaynak kodları, 6 adet görsel bağlantı şeması ve kurulum rehberi için: **[hsynarik/doujima-esp32-firmware](https://github.com/hsynarik/doujima-esp32-firmware)**

---

## 📸 Uygulama Ekran Görüntüleri (Samsung Galaxy S23)

<table>
  <tr>
    <td align="center" width="20%">
      <img src="docs/screenshots/app_hud_pure_ble.png" alt="Saf BLE Ana HUD" width="100%"/><br/>
      <sub><b>Saf BLE Canlı HUD</b></sub>
    </td>
    <td align="center" width="20%">
      <img src="docs/screenshots/app_control_center.png" alt="S23 Akıllı Kontrol Merkezi" width="100%"/><br/>
      <sub><b>S23 Kontrol Merkezi</b></sub>
    </td>
    <td align="center" width="20%">
      <img src="docs/screenshots/app_widget_studio.png" alt="4x2 Taktik Widget Ayarları" width="100%"/><br/>
      <sub><b>4×2 Widget Stüdyosu</b></sub>
    </td>
    <td align="center" width="20%">
      <img src="docs/screenshots/app_quick_tiles.png" alt="Hızlı Ayarlar Paneli" width="100%"/><br/>
      <sub><b>10× Hızlı Ayarlar</b></sub>
    </td>
    <td align="center" width="20%">
      <img src="docs/screenshots/app_ccg_report.png" alt="CCG Görev Raporu Kartı" width="100%"/><br/>
      <sub><b>CCG Rapor Kartı</b></sub>
    </td>
  </tr>
</table>

---

## ✨ Öne Çıkan Özellikler

### 🔵 %100 Saf BLE HUD Köprüsü (Hotspot veya İnternet Gerekmez)
- **Anında Çevrimdışı Açılış:** Tüm CCG neon HUD arayüzü (`hud/`) ve 6 adet optimize edilmiş WebP görsel APK içine gömülüdür. Uygulama açıldığında doğrudan yerel HUD yüklenir ve `DOUJIMA1/2` BLE GATT sunucusuna (`MTU 247`) otomatik bağlanır.
- **Görünmez WebSocket ↔ BLE Köprüsü:** HUD arayüzündeki tüm canlı dalga grafikleri, PWM kalibrasyonları, 3 kayıt slotu, sahne koreografisi ve pil/RSSI telemetrisi hiçbir özellik eksilmeden saf Bluetooth LE üzerinden akar.
- **Tek Dokunuşla Wi-Fi OTA Geçişi:** ESP32'ye kablosuz yazılım atacağınız zaman üst bardan veya Hızlı Ayarlar'dan **`ESP32 Wi-Fi`** kutucuğuyla Wi-Fi'yi uyandırıp Web OTA ekranını açabilirsiniz.

### ⚡ 10 Adet Hızlı Ayarlar (Quick Settings) Kutucuğu
Uygulamayı hiç açmadan bildirim panelini indirip tek dokunuşla (Saf BLE veya Wi-Fi üzerinden) tüm taktik işlevleri yönetin:

| # | Kutucuk Adı | İşlev |
| :-: | --- | --- |
| 1 | **Doujima Işık** | Yumuşak Kagune uyanış açma / kapama |
| 2 | **Darbe Flaş** | Anlık %100 Koukaku çarpışma flaşı |
| 3 | **Aşırı Güç** | 4 saniyelik tam parlaklık Overdrive patlaması |
| 4 | **Kulis Feneri** | Karanlık fuar/kulis ortamında 3'lü acil bulucu flaşı |
| 5 | **Işık Modu** | 5 Kagune ışık modu arasında hızlı geçiş |
| 6 | **Müzik Eşlik** | Spotify / YouTube Music / Mikrofon ritim eşliği |
| 7 | **Ses & Titreşim** | Ekran kapalı arka plan ses + haptik aynası |
| 8 | **Sap Kilidi** | TTP223 dokunmatik sensörü kilitle / aç |
| 9 | **Cep Modu** | Ekran kapalıyken ses tuşlarıyla kontrol |
| 10 | **ESP32 Wi-Fi** | Kablosuz OTA için ESP32 Wi-Fi radyosunu uzaktan aç/kapa |

### 🎛️ Konfigüre Edilebilir 4×2 Widget, 1×1 Kısayollar & Cep Modu
- **4×2 Ana/Kilit Ekranı Widget'ı (`DoujimaTacticalWidget`):** Her biri özelleştirilebilir 4 taktik butonla kilit/ana ekrandan anında kontrol.
- **1×1 Sabitlenebilir Kısayollar (`QuickActionActivity`):** Ekranda pencere açmadan (sıfır flaş) tek tıkla efekt tetikler.
- **Cep Modu (Ekran Kapalı Ses Tuşu Kontrolü):** Fuar veya çekim sırasında telefon cebinizdeyken Ses Aç / Ses Kıs / Çift Basma kombinasyonlarıyla dilediğiniz efekti tetikleyin.

### 🎵 Müzik Eşlik, Ekran Kapalı Ses/Titreşim Aynası & Otomatik BLE Yakınlık
- **Müzik & Mikrofon Senkronu:** Spotify, YouTube Music veya ortam mikrofonu (`Visualizer` / `AudioRecord`) ses enerjisini gerçek zamanlı analiz edip Doujima 1/2 LED'lerini müziğin ritmiyle senkronize eder.
- **Ekran Kapalı Haptik & Ses Aynası (`DoujimaMirrorService`):** Ön plan servisi (`WakeLock` destekli) ekran kapalıyken bile ESP32'den gelen kalp atışı, savurma ve çarpışma sinyallerini telefonun hoparlöründe (`SoundSynth` gerçek zamanlı PCM sentezleyici) ve titreşim motorunda oynatır.
- **Arka Plan BLE Yakınlık Keep-Alive:** Uygulama arka plandayken bile ESP32 ile BLE bağlantısını koruyarak **otomatik RSSI yakınlık aydınlatmasının** kesintisiz çalışmasını sağlar.
- **Sıfır Harici Kütüphane (~311 KB APK):** Gradle, Kotlin veya dev üçüncü parti SDK bağımlılıkları olmadan saf Android Framework Java ile `aapt2` + `d8` + `apksigner` üzerinden birkaç saniyede derlenir!

---

## 🏗️ Sistem Mimarisi

```mermaid
flowchart TD
  UI["MainActivity\nWebView + Çevrimdışı HUD (hud/)\nSaf BLE WebSocket Bridge"]
  BLE["DoujimaBleClient\nNimBLE GATT İstemcisi\nMTU 247 • Serialized CMD_LOCK"]
  WIFI["EspFinder & DoujimaQuickApi\nOtomatik mDNS / AP / Subnet Keşfi\nWi-Fi OTA Köprüsü"]
  SVC["DoujimaMirrorService\nForeground Service + WakeLock\nMüzik/Mik • Ses/Haptik Ayna • Cep Modu • RSSI Keep-Alive"]
  QS["DoujimaTiles (10×)\nQuick Settings Paneli"]
  WDG["DoujimaTacticalWidget (4×2)\n& QuickActionActivity (1×1)"]
  SYNTH["SoundSynth\nGerçek Zamanlı PCM\nLub-Dub & Koukaku Darbe Sesi"]

  UI <--> BLE
  UI <--> WIFI
  UI <--> SVC
  SVC --> SYNTH
  SVC <--> BLE
  SVC <--> WIFI
  QS --> BLE
  QS --> WIFI
  WDG --> BLE
  WDG --> WIFI
```

---

## 🛠️ Bağımsız Derleme ve Yükleme (Gradle Gerekmez)

Bu depo tamamen bağımsızdır; gömülü `hud/` dosyalarını içerir ve tek komutla imzalı `Doujima-S23.apk` üretir.

### Gereksinimler
- **JDK 11+** (`javac` ve `keytool`)
- **Android SDK** (`build-tools` 35.x ve `platforms/android-35/android.jar` — `ANDROID_HOME` ortam değişkeni veya `~/.local/android-dev/sdk` / `~/Android/Sdk`)
- **Python 3 + Pillow** (`pip install Pillow` — launcher ikonu ve WebP paketleme için)
- **zip** aracı (`zip` komutu)

### 1. APK Derleme
```bash
./build_apk.sh
```
Derleme tamamlandığında doğrulamadan geçmiş imzalı APK **`build/Doujima-S23.apk`** yolunda oluşturulur. *(İlk çalıştırmada yerel bir debug keystore `doujima_debug.jks` otomatik üretilir; `.gitignore` sayesinde git'e eklenmez.)*

### 2. ADB ile Telefona Kurulum
```bash
adb install -r build/Doujima-S23.apk
```

### 3. Arka Planda Kesintisiz Çalışma İçin Pil Ayarı (Önerilen)
Ekran kapalıyken Müzik Eşlik, Ses/Titreşim Aynası, Cep Modu ve Otomatik BLE Yakınlık özelliklerinin Android tarafından uyutulmaması için:
- Uygulama üst barındaki **`PİL`** butonuna dokunun **veya**
- *Ayarlar → Uygulamalar → Doujima1/2 → Pil → **Kısıtlanmamış*** seçeneğini etkinleştirin.

---

## 🔐 İzinler Özeti

| İzin | Kullanım Amacı |
| --- | --- |
| `BLUETOOTH_SCAN` (`neverForLocation`) & `BLUETOOTH_CONNECT` | `DOUJIMA1/2` ESP32'ye doğrudan BLE GATT bağlantısı (konum izni gerekmez) |
| `INTERNET`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE` | İsteğe bağlı Wi-Fi OTA, mDNS (`doujima.local`) ve yerel ağ keşfi |
| `RECORD_AUDIO` & `MODIFY_AUDIO_SETTINGS` | İsteğe bağlı Müzik Eşlik (Spotify/YT Audio Visualizer) ve ortam mikrofonu ritim analizi |
| `VIBRATE` & `WAKE_LOCK` | Ekran kapalıyken haptik kalp atışı/darbe aynası ve kesintisiz BLE bağlantısı |
| `FOREGROUND_SERVICE_*` & `POST_NOTIFICATIONS` | Arka plan medya/mikrofon servisi bildirimi |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Kullanıcı onayıyla tek dokunuşta "Pil Kısıtlanmamış" moduna geçiş |

---

## 📁 Proje Yapısı

```text
doujima-android-app/
├── AndroidManifest.xml                  # İzinler, 10× Quick Settings Tile, 4×2 Widget & Servis tanımları
├── build_apk.sh                         # Sıfır Gradle, bağımsız aapt2/javac/d8/apksigner APK derleyicisi
├── hud/                                 # APK içine gömülen tam çevrimdışı Web HUD + WebP görsel kaynakları
├── res/                                 # Vektör ikonlar, 4×2 widget düzeni, tema ve kısayol XML'leri
├── docs/screenshots/                    # Samsung Galaxy S23 canlı uygulama ekran görüntüleri
└── src/com/ccg/doujima/
    ├── MainActivity.java                # WebView HUD, Saf BLE WebSocket köprüsü, S23 Kontrol Merkezi
    ├── DoujimaBleClient.java            # MTU 247 NimBLE GATT istemcisi ve sıralı komut kuyruğu
    ├── DoujimaMirrorService.java        # Ekran kapalı ses/titreşim aynası, müzik eşlik, cep modu & RSSI keep-alive
    ├── DoujimaTiles.java                # 10 adet Android Quick Settings kutucuğu
    ├── DoujimaTacticalWidget.java       # Konfigüre edilebilir 4×2 ana/kilit ekranı widget'ı
    ├── DoujimaActions.java              # Ortak taktik eylem tanımları ve kullanıcı tercihleri
    ├── DoujimaQuickApi.java             # BLE-öncelikli + Wi-Fi yedekli hızlı API istemcisi
    ├── EspFinder.java                   # Otomatik mDNS / AP / hotspot alt ağ tarayıcısı
    ├── QuickActionActivity.java         # Sıfır-flaş 1×1 kısayol çalıştırıcısı
    └── SoundSynth.java                  # Gerçek zamanlı PCM kalp atışı & çarpışma ses sentezleyici
```

---

## 📄 Lisans

Bu proje [MIT Lisansı](LICENSE) altında açık kaynak olarak sunulmaktadır. *Tokyo Ghoul* ve ilgili karakter/evren isimleri Sui Ishida'ya aittir; bu proje ticari olmayan hayran yapımı (cosplay) bir yazılım çalışmasıdır.
