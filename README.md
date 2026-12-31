# Makro Köprü

YouTube Music'te ne dinlersen makromusic'te de arka planda o çalar. Sen müziği YT Music'ten dinlemeye devam edersin, makromusic aynı şarkıyla eşleşme arar.

- **Site:** https://makro-kopru.vercel.app
- **İndir:** [MakroKopru-Kurulum.zip](https://github.com/cayankuzu/makro-kopru/releases/latest/download/MakroKopru-Kurulum.zip) (uygulama + başlatıcı) · [yalnızca APK](https://github.com/cayankuzu/makro-kopru/releases/latest/download/MakroKopru.apk)
- **Gereken:** Android 13 ve üstü bir Samsung telefon, YouTube Music, makromusic ve ilk kurulum için bir Windows bilgisayar. Yalnızca Galaxy Z Flip7 FE'de (Android 17) denendi.

> Bağımsız bir projedir; makromusic, YouTube ve Samsung ile bağlantısı yoktur. Uygulamaları değiştirmez, makromusic'i senin yerine kullanır. Kullanım koşullarına uygunluğu ve hesabınla ilgili sonuçlar senin sorumluluğundadır.

## Ne yapar

- Şarkı değişince, durunca, devam edince ya da başa alınınca makromusic de aynısını yapar.
- makromusic görünmez bir ekranda çalışır; kullandığın uygulamayı bölmez, telefonun ekranı kapalıyken de sürer.
- makromusic'in sesi ayrı ayarlanır (sessiz dahil), YT Music'in sesi etkilenmez.
- Bildirim panelindeki kartta makromusic'te çalan şarkı ve eşleşme durumu görünür.
- Hızlı ayarlar kutusuyla köprü bildirim panelinden açılıp kapanır.
- **Yeniden eşitle** düğmesi, makro geride kaldıysa ya da yanlış şarkı çalıyorsa o şarkıyı baştan açar.
- Telefon yeniden başlayınca köprünün kapandığını bildirimle haber verir.

## Kurulum

1. Telefonda **Geliştirici seçenekleri > USB hata ayıklama**'yı aç.
2. Zip dosyasını çıkar, telefonu kabloyla bağla, `Baslat.bat` dosyasına çift tıkla.
3. "Tamam" yazınca kabloyu çıkar ve YT Music'te bir şarkı aç.

Telefon her yeniden başladığında 2. adım bir kez gerekir: motor, Android'in yalnızca `adb` ile verdiği yetkiyle çalışır.

## Güncelleme

| | Örnek | Nasıl gelir |
| --- | --- | --- |
| Küçük (OTA) | 2.1.0 → 2.1.1 | Motor üç saatte bir bakar, arka planda indirir, müzik durunca sormadan kurar. Uygulamadan kapatılabilir. |
| Büyük | 2.1.3 → 2.2.0 | Bildirim gelir; uygulamadaki düğmeyle kurulur. |

En alttaki **güncellemeleri kontrol et** yazısı ikisini de hemen kurar. İndirilen dosyanın SHA-256 özeti denetlenir, farklı anahtarla imzalanmış bir dosyayı Android kurmaz. Yeni motor çökerse ya da 25 saniyede hazır olmazsa önceki motor geri açılır.

## Sınırlar

- makromusic'te ileri/geri sarma yok; yalnızca başa alma yansır.
- makromusic'in çalamadığı şarkılar çalmaz; kartta yazar.
- makromusic'i sen açtıysan eşitleme yalnızca ana sayfasındayken yapılır ve 6–8 saniye sürer, çünkü şarkı önceden hazırlanamaz; sohbette ya da bir profildeyken bekler, ana sayfaya dönünce sürer.
- makromusic'in durdur düğmesi şarkıyı kapatıyor. 20 saniyeden uzun duraklamadan sonra şarkı makromusic'te baştan başlar.
- Android 13'te makromusic arama yaparken açık klavyen kapanabilir; bunu önleyen ekran ayarı Android 14 ile geldi.
- Pil tüketimi artar, çünkü makromusic şarkıyı gerçekten çalar. Köprünün kendi payı küçüktür (şarkı çalarken bir işlemci çekirdeğinin %1'i kadar).

## Pil

- Gizli ekran yalnızca şarkı açılırken ve eşleşme okunurken birkaç saniye uyanır, kalan sürede uyur.
- Pil %15'e inince ya da telefon çok ısınınca makromusic'te şarkı kapatılır; telefon şarja takılınca ya da soğuyunca kendiliğinden sürer. YT Music etkilenmez.
- **Ekran kapalıyken dinlen** açılırsa ekran kapalıyken makromusic hiç çalmaz. Kapalı gelir, çünkü o sırada eşleşme de aranmaz.
- makromusic uzun kullanımda eski şarkı plaklarını içeride açık bırakabiliyor. Köprü bunu görürse müzik durduğunda makromusic'i yeniden başlatır.

## Gizlilik

Sunucu, hesap, reklam ya da takip yok. İnternet yalnızca GitHub'dan yeni sürüm denetlemek ve indirmek için kullanılır. Köprü, çalan şarkının bilgisini makromusic dışında hiçbir yere göndermez.

## Nasıl çalışır

- `Motor.java`: `adb` kabuğu yetkisiyle çalışan arka plan motoru. İki uygulamayı sürekli karşılaştırır, farkı kapatır; sıradaki şarkıyı önceden hazırlayıp geçişte yalnızca dokunur. makromusic sanal bir ekranda durur, iş yokken o ekran uyutulur.
- `Yt.java`: YT Music'te çalan ve sıradaki şarkıyı izler; ona komut göndermez.
- `Makro.java`: makromusic'in ekranını okur ve kullanır (ara, çal, durdur).
- `Hafiza.java`: hangi şarkının hangi aramayla bulunduğunu, hangisinin makromusic'te olmadığını hatırlar. Yalnızca telefonda durur.
- `Track.java`: iki uygulamadaki şarkı adlarını eşleştirir.
- `MainActivity.java`, `Kart.java`, `Kutu.java`: uygulama ekranı, bildirim kartı ve hızlı ayarlar kutusu.
- `Acilis.java`: telefon yeniden başlayınca haber verir. `Ayar.java`: ayarları okur, yazar.
- `Guncelle.java`, `Ota.java`: sürüm denetimi, indirme, sessiz kurulum ve geri dönüş.
- `web/`: tanıtım sitesi.

## Geliştirme

Git Bash, JDK 17, Python ve Android SDK (platform 36, build-tools 36.1.0) yeterli; Gradle yok.

```bash
bash build.sh                              # MakroKopru.apk
bash test.sh                               # şarkı eşleştirme denemeleri
bash yayinla.sh kucuk "Ne değişti"         # 2.1.0 -> 2.1.1, telefonlara kendiliğinden gider
bash yayinla.sh buyuk "Ne değişti"         # 2.1.3 -> 2.2.0, düğmeyle kurulur
```

Lisans: [MIT](LICENSE)
