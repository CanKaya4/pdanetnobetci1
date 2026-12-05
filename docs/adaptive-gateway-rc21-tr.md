# TetherMax RC21 — doğrudan kullanım ve Wi-Fi dağıtımı

5 Aralık 2026. Aynı masaüstü ve Android paketi iki yerleşimde kullanılır:

| Yerleşim | Bağlantı |
|---|---|
| Oyun laptopu | Telefon → USB → oyun laptopu; aynı anda TV ve diğer cihazlara Wi-Fi paylaşımı |
| Ayrı dağıtıcı | Telefon → USB → iş laptopu; oyun laptopu ve TV bu laptopun Wi-Fi ağına bağlanır |

Telefonun takılı olduğu bilgisayarda **Otomatik**, adaptif izleme açık ve genel
indirme/yükleme tavanları **0** kullanılır. Wi-Fi paylaşımı aynı bilgisayardan
başlatılır. Başka laptopta oyun oynamak için o laptopun USB bağlantısı başlatılmaz.
Her bilgisayarla telefonun ilk güven eşleştirmesi ayrıdır.

## Trafik davranışı

- Yerel oyun süreci doğrulanabildiğinde mevcut süreç önceliği uygulanır.
- Paylaşılan Wi-Fi trafiğindeki küçük UDP oyun/görüşme paketleri de öncelik
  alır. Bu sınıflandırma sınırlı kredi kullanır; sürekli küçük paket gönderen
  bir indirme bütün bağlantıyı gerçek zamanlı trafik gibi sahiplenemez.
- Yayın/indirme akışları kalan kapasiteyi paylaşır. NAT arkasındaki uygulamanın
  adı, video çözünürlüğü veya gerçek oyun sunucusu pingi uydurulmaz.
- Genel sabit hız sınırının varsayılanı sıfırdır. Yalnız güncel iki yol ölçümü
  ve gerçek yük birlikte yoğunluk gösterdiğinde geçici hız denemesi yapılır.
- Aynı denemede şekillenmiş hız tekrar tekrar yüzde 15 azaltılmaz. Ölçüm
  yetkisi sekiz saniyede, tek deneme en fazla otuz saniyede sona erer.
- Üç saniyelik deneme anlamlı gecikme rahatlaması sağlamıyorsa hız sınırı
  kaldırılır; iki yol tekrar kararlı biçimde sağlıklı olana kadar yalnız
  adil paket önceliği kullanılır. Normal talep ve sağlıklı ölçümlerle hız açılır.
- Windows, sınırlı süreli denetleyicisini telefona bildirir. Android aynı
  şekillenmiş hızdan ikinci bir otomatik sınır üretmez. Önceki Windows
  sürümleriyle telefonun mevcut sınırlı koruması uyumluluk için korunur.

## DNS ve paylaşım

Wi-Fi yayını açılmış olması internet paylaşımının hazır olduğu sayılmaz.
Native Mobile Hotspot'ta tam eşleşen WinRT kaynak profili, SSID/bant, işletim
durumu, özel adaptör ve ağ geçidi denetlenir. Eski COM ICS API'si native
sağlayıcının rollerini güvenilir biçimde bildirmediğinden açık native ağa
`EnableSharing` çağrısı yapılmaz. İlk fiziksel RC21 denemesinde bu karışım
`0x80040201` Windows olay abonesi hatası verdi; bu yol kaldırıldı. Eski ICS
sağlayıcısında public/private rollerin doğrulaması ayrıca korunur.
Kapanışta yalnız oturuma ait roller temizlenir; Windows'un native özel adaptör
IP/DNS ayarları sahiplenilmez. İzleme, eksik paylaşımı kullanıcıya bildirir ve çalışan USB'yi sıfırlamaz;
güvenlik filtresi kaybı mevcut güvenli durdurma davranışını korur.

Yeni kurulumda filtresiz Cloudflare profili varsayılandır; kayıtlı DNS
tercihleri korunur. Telefonun DNS katmanında mevcut sertifika doğrulamalı
iki HTTPS uç noktası ve ağ başına sağlıklı hedef seçimi korunur.

ONVO TV'nin bu oturumdaki DHCP kayıtlarında DNS listesi boştu. TV'de mevcut
192.168.137.117/24 ve 192.168.137.1 ağ geçidi korunup 1.1.1.1 / 1.0.0.1 DNS
kaydedildi. Kullanıcı YouTube'un yeniden açıldığını doğruladı. Bu, yeni
Windows paketinin bütün cihazlarda DHCP kabulünü geçtiği anlamına gelmez.

## Kurulum ve yerleşim

Windows x64 MSI kendi .NET çalışma zamanını içerir. Android APK mevcut
imza kimliğiyle güncellenir; uygulama verisini silmek gerekmez. İki paket
birlikte güncellendiğinde tek denetleyici özelliği kullanılır.

Dağıtıcı laptopu prize bağlı ve açık tutun. Mevcut TetherMax oturumluk güç
isteği korunur; kapak kapatma, zorunlu uyku ve şirket ilkeleri ayrıca etki
edebilir. Genel Windows güç planı değiştirilmez.

Yakın, destekleyen cihazlarda 5 GHz öncelikli seçenek kullanılabilir. Birden
fazla duvar veya 5 GHz desteklemeyen TV için 2,4 GHz kullanılabilir. Açık ağ
oyun sırasında kendiliğinden başka banda geçirilmez; böyle bir değişim mevcut
Wi-Fi oturumunu koparır. Yazılım laptop anteninin yayın gücünü artıramaz.

## Doğrulama kapsamı

Go zamanlayıcı/kuyruk regresyonları, gerçek Java loopback aktarımı, saf Java
mobil politikaları, sahte ICS ile Windows yaşam döngüsü, masaüstü UI kontrolü,
APK imzası ve MSI içerik incelemesi ayrı raporlanır. Tamamlanmış sonuçlar sürüm
manifestinde yer alır. Yeni paketlerin iş laptopunda gerçek oyun + TV + toplantı
yükü altında kabulü, fiziksel 5 GHz menzili ve 24–72 saat kararlılığı bu izole
testlerden çıkarılamaz. Kesintisizlik veya her koşulda belirli ping garanti edilmez.

## Teknik dayanaklar

- [NetLimiter: öncelik ve sabit hız sınırı farkı](https://netlimiter.com/faqs/what-is-the-difference-between-limit-and-priority)
- [cFosSpeed: trafik şekillendirme ve kalibrasyon](https://www.cfos.de/en/traffic-shaping/calibration2.htm)
- [Microsoft: tam ICS ve yalnız DHCP paylaşımı](https://learn.microsoft.com/en-us/windows/win32/nativewifi/using-hosted-network-and-internet-connection-sharing)
- [IETF: FQ-CoDel](https://datatracker.ietf.org/doc/html/rfc8290)

Ticari uygulamaların ikili dosyaları/kodu eklenmez. TetherMax'in kendi
önceliklendirme, kuyruk ve ölçüme dayalı kontrolü geliştirilir.
