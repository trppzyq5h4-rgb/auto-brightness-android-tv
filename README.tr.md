# Android TV için otomatik parlaklık

[Русский](README.md) · [English](README.en.md) · [Українська](README.uk.md) · **Türkçe**

**Işık sensörü olmayan** Android TV panelleri için otomatik parlaklık: sıradan bir USB kamera (UVC) ışık sensörü olarak çalışır ve panel arka ışığını yönetir.

Ekran geceleri göz kamaştırmayı bırakır, gündüz ise sürekli tam parlaklıkta çalışmaz — odadaki ışığa uyum sağlar.

![Ana ekran](docs/screen-main-tr.png)

## Neden gerekli

Ucuz TV panellerinde ortam ışığı sensörü yoktur: arka ışık ya her zaman maksimumdadır (gece göz kamaştırır, panel ısınır) ya da her zaman soluktur. Bu uygulama ucuz bir USB kamerayı sensöre çevirir: kare parlaklığını okur ve arka ışığı `picture_backlight` sistem anahtarı üzerinden ayarlar.

## Nasıl çalışır

```
USB kamera (UVC, 320×240, YUYV)
        │  yalnızca Y baytları (parlaklık) okunur, görüntü çözülmez
        ▼
karenin orta bölgesinin medyan parlaklığı
        ▼
yumuşatma (EMA) + ölü bölge
        ▼
"koyu kare → açık kare" aralığının "min parlaklık → maks parlaklık" eşlemesi
        ▼
Settings.Global "picture_backlight" (0…100)
```

Kamera **fotoğraf çekmez**: görüntü oluşturulmaz, çözülmez ve hiçbir yere kaydedilmez. Ham kareden yalnızca parlaklık baytları okunur — zayıf bir SoC'de tek çekirdeğin %5'iyle çalışmasının nedeni budur.

## Gereksinimler

* Android TV 7.0+ (API 24), USB host desteği
* UVC kamera (MJPEG veya YUYV), sürekli bağlı
* satıcıya özel arka ışık anahtarı olan yazılım — televizyonda kontrol edin:
  ```bash
  adb shell settings get global picture_backlight
  ```
  Sayı dönerse anahtar vardır ve uygulama çalışır. `null` dönerse paneliniz başka bir anahtar kullanıyor, `GlobalBacklight.KEY` içinde değiştirin.
* tek seferlik izinler için adb

## Kurulum

1. [Sürümler sayfasından](../../releases) `auto-brightness-tv-*.apk` dosyasını indirin.
2. Kurun ve izinleri verin (bunlar olmadan arka ışık yazılamaz):
   ```bash
   adb install -r auto-brightness-tv-1.2.apk
   adb shell pm grant com.user.autobrightness android.permission.WRITE_SECURE_SETTINGS
   adb shell appops set com.user.autobrightness android:write_settings allow
   adb shell pm grant com.user.autobrightness android.permission.CAMERA
   ```
3. Uygulamayı açın, **Başlat** düğmesine basın ve kamera erişimini bir kez onaylayın.

`Otomatik başlatma: açık` seçilirse servis televizyon açıldığında kendisi başlar.

### Dosyayı doğrulama

APK hata ayıklama anahtarıyla imzalanmıştır, sağlama toplamı sürümde yayınlanır. `auto-brightness-tv-1.2.apk` için SHA-256:

```
c8ae9b081edad2586571999965ef54e7832c2b84d325c6aa4c16970d1d06f4e0
```

```bash
shasum -a 256 auto-brightness-tv-1.2.apk        # macOS / Linux
certutil -hashfile auto-brightness-tv-1.2.apk SHA256   # Windows
```

Özet ayrıca APK'nın yanında `SHA256SUMS.txt` dosyasında bulunur. Kaynaktan derleme farklı bir özet verir (tekrarlanabilir derleme değil: kendi imza anahtarı ve JDK sürümü) — özet yalnızca sürümdeki dosya için geçerlidir.

## Dil

Uygulama Rusça, İngilizce, Ukraynaca ve Türkçe'ye çevrildi. Dil, ekranın altındaki **Dil** düğmesiyle değiştirilir; "Sistem varsayılanı" televizyonun dilini kullanır.

## Ayarlar

Bir ayar üzerinde 3 saniye beklerseniz ipucu kendiliğinden görünür.

![İpucu](docs/screen-hint-tr.png)

| Ayar | Ne yapar |
|---|---|
| **Minimum parlaklık, %** | Arka ışığın alt sınırı. Daha yüksek — ekran tam karanlıkta bile bu seviyenin altına inmez |
| **Maksimum parlaklık, %** | Üst sınır. Daha yüksek — aydınlıkta daha parlak. Daha düşük — göz kamaştırmaz, az ısınır |
| **Koyu kare (eşik), %** | Arka ışığın minimuma indiği kare parlaklığı. Daha yüksek — odayı daha erken karanlık sayar |
| **Açık kare (eşik), %** | Arka ışığın maksimuma çıktığı kare parlaklığı. Daha düşük — parlaklığı daha erken açar |
| **Tepki hızı, %** | Arka ışığın değişimi ne kadar hızlı yakaladığı. Daha yüksek — keskin, daha düşük — yumuşak ama gecikmeli |
| **Yumuşatma (ölü bölge), %** | Arka ışığın hareket etmesi için ışığın ne kadar değişmesi gerektiği. Daha yüksek — daha az zıplama |
| **Kameranın uyanma sıklığı** | Kamera ne sıklıkla uyanır: `sürekli`, 5–45 sn, 1–30 dk |

![Ayarlar](docs/screen-bottom-tr.png)
Kaydırıcıların altında **Kamera erişimi iste** düğmesi var: yanlışlıkla "izin verme"ye bastıysanız veya sistem televizyon açıldıktan sonra izni unuttuysa, USB izin penceresini elle açar.

## Kaynak tüketimi

Gerçek bir televizyonda ölçüldü (4 çekirdekli MediaTek, 2 GB RAM, Android 14):

| Mod | CPU | Bellek (PSS) |
|---|---|---|
| Sürekli akış, 320×240 YUYV | tek çekirdeğin %20'si | 43 MB |
| 10 saniyede bir yoklama | **%5** | 42 MB |
| Ekran kapalı | %0 | artış yok |

Bellek üç dakika boyunca yedi kez ölçüldü — plato, sızıntı yok. Işık değişimine tepki: 10 sn'de bir yoklamada 11 saniyeye kadar.

### Denenen kamera modları

MJPEG modunda her kare çözüldüğü için en ucuzu çözme gerektirmeyen YUYV oldu:

| Mod | CPU | Bellek |
|---|---|---|
| **320×240 YUYV 20 fps** | **%20** | 43 MB |
| 320×240 MJPEG 20 fps | %25 | 43 MB |
| 640×480 YUYV 20 fps | %32 | 47 MB |
| 800×600 YUYV 10 fps | %28 | 50 MB |
| 1280×720 YUYV 3 fps | %39 | 60 MB |
| 1920×1080 YUYV 5 fps | %47 | 84 MB |
| 1280×720 MJPEG 20 fps | %110 | 62 MB |

Mod, yeniden derlemeden değiştirilebilir:

```bash
adb shell run-as com.user.autobrightness sh -c 'echo "640x480 YUYV 20" > files/uvc_mode.txt'
```

## Sınırlamalar

* `picture_backlight` satıcıya özel bir anahtardır; başka yazılımda adı farklı olabilir.
* Bazı kameralar (örneğin DEXP M100 R1) 320×240'ta istenen fps'i yok sayar — yalnızca 30/25/20 fps vardır.
* Yoklama modunda **kamera LED'i** her ölçümde yanıp söner — bu normaldir.
* Uygulama USB iletişim penceresini Accessibility servisi (`UsbPermissionAccessibility`) ile onaylar. Kapalıysa her açılışta erişimi kumandayla onaylamanız gerekir.
* `WRITE_SECURE_SETTINGS` adb olmadan verilemez.

## Kaynaktan derleme

```bash
cd auto-brightness-android-tv
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Teknoloji: Kotlin, `minSdk 24`, `targetSdk 34`, AGP 9.4.1, `AndroidUSBCamera` üzerinden libuvc.

## Katkı

Issue ve pull request'ler memnuniyetle karşılanır: diğer yazılımlar için arka ışık anahtarları, başka kamera desteği, optimizasyonlar. Panelinizde çalıştıysa issue'da modelini yazın, uyumluluk listesine ekleyeyim.

## Lisans

MIT — bkz. [LICENSE](LICENSE).
