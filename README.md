# Namaz Asistanı

Namaz vaktinde gelen ve cevaplanmayan aramalara otomatik SMS gönderen Android uygulaması.

Örnek: Öğle namazı 12:50'de girdi, namaz süresi 25 dk. 13:15'e kadar gelen bir arama yaklaşık 3. çalışta cevaplanmamışsa arayana şu SMS gider:

> Şu an namazdayım, yaklaşık 18 dakika sonra arayınız.

## Özellikler

- Konuma göre Diyanet namaz vakitleri (Aladhan API, `method=13`), günlük önbellek
- **Herkese** veya **sadece rehberde kayıtlı olanlara** gönderme seçeneği
- Hangi vakitlerde çalışacağı seçilebilir (Sabah, Öğle, İkindi, Akşam, Yatsı)
- Namaz süresi, vakitten kaç dk sonra başlayacağı, SMS gecikmesi (3. çalış ≈ 14 sn) ayarlanabilir
- SMS gönderildikten sonra aramaya ne olacağı seçilebilir: çalmaya devam / sessize al (Rahatsız Etmeyin erişimi gerekir) / reddet (meşgul)
- İsteğe bağlı: namaz süresince telefonu sessize alma. Sessize geçerken tek kısa titreşim verir, süre bitince zil modu eski haline döner (Rahatsız Etmeyin erişimi gerekir)
- Düzenlenebilir mesaj metni, `{dk}` yerine namazın bitmesine kalan dakika yazılır
- Aynı numaraya tekrar tekrar SMS atmayı önleyen bekleme süresi (varsayılan 30 dk)
- Namaz vakti girince bildirim çıkar ("Öğle namazı vakti girdi, 13:15'e kadar..."), süre bitince kendiliğinden kalkar, bir sonraki vakitte yeniden çıkar
- Asistan yalnızca namaz penceresinde çalışır: vakitten 5 dk önce kendiliğinden başlar (bildirim çubuğunda görünür), süre bitince kapanır. Diğer zamanlarda hiçbir şey çalışmaz
- Uygulama ikonu: yeşil kubbe
- Telefon yeniden başlayınca otomatik devam eder

## Kurulum (bilgisayarsız, sadece telefonla)

1. GitHub'da bu deponun **Actions** sekmesine girin, **APK derle** iş akışını seçin, **Run workflow**'a basın.
2. İş bitince çıktıdaki **NamazAsistan-debug-apk** dosyasını indirin, zip'ten çıkarın.
3. `app-debug.apk` dosyasını telefona yükleyin (bilinmeyen kaynaklardan yüklemeye izin vermeniz gerekir).

Android Studio ile açmak isterseniz klasörü olduğu gibi açıp **Run** demeniz yeterli.

## İlk kullanım

1. Uygulamayı açın, **İzinleri ver** düğmesine basıp hepsini onaylayın.
2. **Pil kısıtlamasını kaldır** düğmesiyle uygulamayı pil optimizasyonundan çıkarın. Aksi halde bazı telefonlar arka plandaki servisi kapatır.
3. Ayarları yapın, **Aktif** anahtarını açıp **Kaydet ve başlat**'a basın.

## Önemli notlar

- Çalış sayısını Android doğrudan vermez. Aramanın cevaplanmadan geçen süresiyle tahmin edilir (varsayılan 14 sn). Operatörünüze göre ayarlayın.
- Arayan numara için `READ_CALL_LOG` izni gerekir. Numara gizliyse SMS atılamaz.
- SMS ücretleri operatör tarifenize göre yansır.
- Uygulama Google Play politikaları nedeniyle (SMS ve arama kaydı izinleri) mağazaya uygun değildir; APK olarak kişisel kullanım içindir.
- Asistanı zamanında başlatmak için izin gerektirmeyen "saat alarmı" kullanılır; bu yüzden durum çubuğunda küçük bir saat simgesi görünebilir. Pil kısıtlamasını kaldırmanız önerilir.
- Konum hiç alınamazsa İstanbul varsayılan kullanılır. "Konum ve namaz vakitlerini yenile" düğmesiyle güncelleyin. Şehir değiştirdiğinizde de aynı düğmeyi kullanın.
- Namaz sırasında çağrıyı kendiniz reddederseniz veya cevaplarsanız SMS gönderilmez.

## Yapı

```
app/src/main/java/com/namazasistan/
  MainActivity.kt        Ayarlar ekranı
  CallMonitorService.kt  Arama izleme, kural kontrolü, SMS gönderme
  PrayerTimes.kt         Vakit çekme, önbellek, namaz penceresi hesabı
  PrayerScheduler.kt     Vakit alarmı ve süreli bildirim
  PrayerAlarmReceiver.kt Alarm gelince bildirimi gösterir, sonraki vakti kurar
  Loc.kt                 Son bilinen konum
  BootReceiver.kt        Açılışta servisi başlatma
```
