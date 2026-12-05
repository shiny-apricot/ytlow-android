# YtLow Android (Minimal En Düşük Kalite YouTube İndirici)

Tek ekranlı, reklamsız, arka planda `youtubedl-android` (`yt-dlp` + `ffmpeg`) kullanan sade Android uygulaması.

## Özellikler
- Otomatik **en düşük kalite** video (`worstvideo+worstaudio/worst`) veya **sadece ses** (`worstaudio/worst`)
- **Playlist** desteği + `.ytlow_archive.txt` ile aynı videoyu tekrar indirmeme
- Karışık `watch?v=...&list=...` linklerinde mobil kotayı korumak için varsayılan olarak sadece tek videoyu indirme ("Playlist İndir" kutucuğu ile tüm liste indirilebilir)
- Hafif YouTube **arama** (`ytsearch5`)
- YouTube uygulamasından **Paylaş → YtLow** ile tek dokunuşta link alma
- `arm64-v8a` ve `armeabi-v7a` ABI ayrımı sayesinde daha küçük APK boyutu

## Bilgisayardan Kota Harcamadan APK Üretme (GitHub Actions)
Bu proje özellikle yerel bilgisayarda 1.5 GB Android SDK indirmemek için `.github/workflows/build-apk.yml` ile hazırlanmıştır:

1. `tools/ytlow-android` klasörünü yeni (veya özel) bir GitHub reposunun kök dizinine yükleyin (~20 KB).
2. GitHub'da **Actions → Build YtLow APK** iş akışının bitmesini bekleyin.
3. **Artifacts → `ytlow-debug-apk`** altından telefonunuza uygun `.apk` dosyasını (`arm64-v8a` modern Android telefonların neredeyse tamamı içindir) doğrudan telefonunuza indirip kurun.

## Yerel Derleme (Android SDK zaten kuruluysa)
```bash
gradle assembleDebug
```
Çıktı: `app/build/outputs/apk/debug/app-arm64-v8a-debug.apk`
