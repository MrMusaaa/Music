<p align="center">
  <img src="./assets/logo.svg" alt="YT Music Logo" width="96" height="96" />
</p>

<h1 align="center">YT Music</h1>

<p align="center">
  Reklam engelleme ve kesintisiz arka plan / ekran kapalı oynatma odaklı, saf siyah arayüzlü sade Android YouTube Music uygulaması.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-3DDC84?logo=android&logoColor=white" alt="Android 7.0+" />
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin & Jetpack Compose" />
  <img src="https://img.shields.io/badge/S%C3%BCr%C3%BCm-1.0-FF0000" alt="Sürüm 1.0" />
  <img src="https://img.shields.io/badge/Tema-%23030303-030303" alt="Saf Siyah Tema" />
</p>

---

## APK İndir

Derlenmiş ve kuruluma hazır Android APK dosyasını doğrudan aşağıdan indirebilirsiniz:

<p align="center">
  <a href="./releases/YT-Music.apk">
    <img src="https://img.shields.io/badge/APK%20%C4%B0ND%C4%B0R-YT--Music.apk%20(v1.0)-FF0000?style=for-the-badge&logo=android&logoColor=white" alt="YT-Music.apk İndir" />
  </a>
</p>

| Bilgi | Değer |
| :--- | :--- |
| **Dosya** | [`releases/YT-Music.apk`](./releases/YT-Music.apk) |
| **Sürüm** | `1.0` (versionCode: `1`) |
| **Paket Adı** | `com.aistudio.ytmusicplayer.vknmrz` |
| **Minimum Android** | Android 7.0 (`API 24`) |
| **Dosya Boyutu** | ~24 MB |
| **Derleme Türü** | Debug (imzalı, doğrudan kurulabilir) |
| **SHA-256** | `4beea7b1c71ee211efabcbb1fa792e3d9e6ecbad072ff8aca13691ba36ddf821` |

> **GitHub üzerinden direkt indirme:** Yukarıdaki butona tıklayıp açılan sayfada **Download raw file** (sağ üstteki indirme ikonu) düğmesine basın.

---

## Kurulum

1. [`releases/YT-Music.apk`](./releases/YT-Music.apk) dosyasını Android cihazınıza indirin.
2. İndirilen dosyaya dokunun.
3. Gerekirse tarayıcınız veya dosya yöneticiniz için **"Bilinmeyen kaynaklardan uygulama yükleme"** iznini verin.
4. **Yükle** seçeneğine dokunun ve kurulum tamamlanınca **YT Music**'i açın.
5. Android 13 ve üzeri sürümlerde kilit ekranı kontrolleri için istenen **bildirim iznine** onay verin.

---

## Özellikler

- **Sade ve Tam Ekran Deneyim:** Adres çubuğu, sekme listesi, masaüstü modu veya fingerprint değiştirme olmadan doğrudan `https://music.youtube.com` arayüzünü saf siyah (`#030303`) edge-to-edge tasarımda sunar.
- **Çok Katmanlı Reklam & Popup Engelleyici (`AdBlocker.kt`):**
  - Ağ katmanında bilinen reklam/izleyici alan adlarını ve reklam uçlarını engeller (`googlevideo.com` medya akışlarına ve normal `/youtubei/v1/player` isteklerine dokunmaz).
  - Sayfa içi `JSON.parse` ve `Response.prototype.json` sarmalayıcılarıyla `adPlacements`, `playerAds` ve `adSlots` alanlarını temizler.
  - Algılanan reklamları susturup sona sarar, atlama/kapatma butonlarına otomatik tıklar ve reklam bitince sesi eski haline döndürür.
  - YouTube Premium tanıtım/upsell banner ve açılır pencerelerini CSS ile gizler.
  - Çalma listesinin durmaması için "Hâlâ izliyor musunuz?" / "Devam etmek ister misiniz?" pencerelerini otomatik onaylar.
- **Kesintisiz Arka Plan ve Ekran Kapalı Oynatma (`BackgroundWebView.kt`, `MusicService.kt`):**
  - `onWindowVisibilityChanged` ve Page Visibility API override (`document.hidden`, `visibilityState`, `visibilitychange`, `pagehide`) ile ekran kapalıyken veya başka uygulamadayken oynatma kesilmez.
  - `PARTIAL_WAKE_LOCK` yalnızca müzik çalarken tutulur; duraklatıldığında veya kapatıldığında serbest bırakılır.
  - Android geri tuşu kök sayfadayken uygulamayı kapatmak yerine `moveTaskToBack(true)` ile arka plana alır.
- **Kilit Ekranı, Bildirim ve Bluetooth Kontrolleri (`MediaBridge.kt`, `MusicService.kt`):**
  - `MediaSessionCompat` ve `NotificationCompat.MediaStyle` ile şarkı adı, sanatçı adı, albüm kapağı ve gerçek geçen/toplam süreyi gösteren medya bildirimi.
  - Bildirim ve kilit ekranında ileri-geri sarılabilen ilerleme çubuğu (`ACTION_SEEK_TO`).
  - Çalışan **Önceki**, **Oynat / Duraklat**, **Sonraki**, **Beğen** (YouTube Music beğeni durumunu eşitler ve gerçek beğen butonuna basar) ve **Kapat** düğmeleri.
  - Kulaklık / Bluetooth / araç medya tuşları desteği, kulaklık çıkarıldığında otomatik duraklatma (`ACTION_AUDIO_BECOMING_NOISY`) ve telefon/VoIP araması algılandığında otomatik duraklatıp bitince devam ettirme (`AudioManager.mode`, ek izin gerektirmez).
- **Dış Uygulama Engelleyici (`UrlInterceptor.kt`):**
  - `music.youtube.com`, `accounts.google.com`, `youtube.com` ve `youtu.be` bağlantılarını her zaman uygulama içinde tutar.
  - `intent://`, `vnd.youtube://` ve `market://` yönlendirmelerini engeller; web karşılığı varsa uygulama içinde açar.
- **Minimal Ayarlar Paneli:** Sağ üst köşedeki küçük, yarı saydam dişli ikonuna dokunarak açılan koyu alt panelde şunlar yer alır:
  - **Reklam Engelleyici** (Açık / Kapalı — varsayılan Açık)
  - **Arka Planda Oynatma** (Açık / Kapalı — varsayılan Açık)
  - **Aramada Duraklat** (Açık / Kapalı — varsayılan Açık; arama bitince devam eder)
  - **Müziği Otomatik Geri Devral** (Açık / Kapalı — varsayılan Kapalı; başka video durdurursa müziği yeniden başlatır)
  - **Çoklu Ses Ayarları** (İki sesin aynı anda çalması için telefonun Ses Asistanı ayarını açar)
  - **Ses Seviyesi** (`-%50` ile `+%100` arası kaydırıcı — varsayılan **`+%25`** daha yüksek ses; `LoudnessEnhancer` + HTML5 ölçekleme)
  - **Google ile Giriş Yap** (Doğrudan uygulama içi oturum açma — Chrome'a yönlendirmez)
  - **Sayfayı Yenile**
  - **Önbellek ve Oturum Verilerini Temizle** (onay diyaloglu)

---

## İkon ve Favicon Dosyaları

Uygulamanın adaptive launcher ikonu ve GitHub / GitHub Pages için hazırlanan favicon varlıkları tamamen vektör ve yüksek çözünürlüklü PNG olarak depoya eklendi:

- **Android Adaptive Launcher Icon:**
  - `app/src/main/res/drawable/ic_launcher_background.xml`
  - `app/src/main/res/drawable/ic_launcher_foreground.xml`
  - `app/src/main/res/drawable/ic_launcher_monochrome.xml`
  - `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` & `ic_launcher_round.xml`
  - `app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher*.png`
- **Web / GitHub Pages Favicon Paketi:**
  - `favicon.ico` (kök dizin — çoklu çözünürlük: `16/32/48/64px`)
  - `docs/favicon.svg`, `docs/favicon.ico`, `docs/favicon-16x16.png`, `docs/favicon-32x32.png`, `docs/favicon-192x192.png`, `docs/favicon-512x512.png`, `docs/apple-touch-icon.png`, `docs/site.webmanifest`
  - `assets/logo.svg`, `assets/logo.png`
  - `docs/index.html` (GitHub Pages etkinleştirilirse faviconlu indirme sayfası)

---

## Proje Yapısı

```text
.
├── README.md
├── favicon.ico
├── assets/
│   ├── logo.svg
│   └── logo.png
├── docs/
│   ├── index.html
│   ├── favicon.svg
│   ├── favicon.ico
│   ├── favicon-16x16.png
│   ├── favicon-32x32.png
│   ├── favicon-192x192.png
│   ├── favicon-512x512.png
│   ├── apple-touch-icon.png
│   └── site.webmanifest
├── releases/
│   └── YT-Music.apk
└── app/src/main/java/com/example/
    ├── MainActivity.kt
    ├── MusicScreen.kt
    ├── BackgroundWebView.kt
    ├── MusicService.kt
    ├── MediaBridge.kt
    ├── AdBlocker.kt
    ├── UrlInterceptor.kt
    ├── AppPrefs.kt
    └── ui/theme/
        ├── Color.kt
        ├── Theme.kt
        └── Type.kt
```

---

## Kaynak Koddan Derleme

```bash
./gradlew :app:assembleDebug
```

Derlenen APK dosyası `app/build/outputs/apk/debug/app-debug.apk` konumunda oluşturulur.

---

## Sorumluluk Reddi

Bu proje bağımsız bir Android WebView oynatıcısıdır; Google LLC veya YouTube Music ile resmi bir bağlantısı yoktur. YouTube Music adı ve ilgili hizmetler kendi sahiplerine aittir.
