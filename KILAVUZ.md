# Jarvis AI – Kullanım Kılavuzu

## APK nasıl alınır
1. Bu klasörü GitHub'da yeni bir depoya yükleyin (`main` dalı).
2. **Actions** sekmesinde "Build APK" çalışır (veya "Run workflow").
3. Bitince **Artifacts → jarvis-apk** içinden APK'yı indirin, telefona kurun (bilinmeyen kaynaklara izin verin).

Workflow, llama.cpp'yi `b5000` etiketiyle indirir. Bu etiket bulunamazsa veya derleme API hatası verirse
`.github/workflows/build.yml` içindeki etiketi değiştirmeniz gerekebilir (`jni.cpp` bu sürümün API'sine göre yazıldı).

## İlk kullanım
1. **Modeller** sekmesi → "İndir" (varsayılan: Qwen2.5-Coder-1.5B Q4_K_M, ~1.1 GB) veya "GGUF dosyası ekle".
2. Modelde "Yükle". Uygulama tahmini RAM'i boş RAM ile karşılaştırır; yetmiyorsa yüklemez.
3. **Sohbet** sekmesinde yazın. "Ek" ile metin/kod dosyası veya ZIP ekleyebilirsiniz (dosya değiştirilmez, yalnızca okunur).

## Bu güçlendirilmiş paketteki değişiklikler
- Düşük donanım için varsayılan bağlam 1024, yanıt 256 token ve en fazla 2 CPU iş parçacığıdır.
- Model yüklemeden önce GGUF başlığı doğrulanır ve daha ihtiyatlı RAM tahmini kullanılır.
- ZIP analizi dosyaları diske çıkartmaz; giriş sayısı ve okunacak toplam veri sınırlandırılmıştır.
- Ayarlardaki bağlam, iş parçacığı ve yanıt uzunluğu değerleri güvenli aralığa sıkıştırılır.
- GitHub Actions artık Android NDK/CMake araçlarını açıkça kurar ve debug + release APK üretir.

## Güvenlik davranışları
- Boş RAM düşerse veya cihaz ciddi şekilde ısınırsa üretim durur, durum çubuğunda yazar.
- Uygulama arka plana geçince üretim durdurulur.
- Çökme kayıtları: Ayarlar sekmesinde (yerel `logs/crash.txt`). Yerel (native) çökmeler bu kayda düşmeyebilir; `adb logcat` kullanın.

## Dürüst beklentiler
- 0.5B–1.5B modeller basit kod, kısa fonksiyon ve hata açıklamada işe yarar; karmaşık mimari ve uzun akıl yürütmede sık hata yapar. Çıktıyı mutlaka kontrol edin.
- Helio P35'te hız yaklaşık birkaç token/saniye beklenmelidir.
- INTERNET izni yalnızca model indirmek içindir; çıkarım tamamen cihazdadır.

## Lisans
Model lisansını indirmeden önce model sayfasından kontrol edin. Qwen2.5-Coder-1.5B ve 0.5B: Apache-2.0. (3B modeller farklı lisanslıdır.)
