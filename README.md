# Ezan Vakti

Seçtiğin konuma göre bir sonraki ezan vaktine kalan süreyi gösteren bir masaüstü ve telefon uygulaması.
Vakitler Diyanet tablosundan gelir.

## Telefonda kullanım

İlk açılışta vakitler için ülke, il ve ilçe seç. Sonraki ekranda
sayacın nasıl görüneceğini incele. Bildirimleri veya Canlı Etkinliği açabilir
ya da Şimdilik geç ile devam edebilirsin. Tercihini Ayarlar’dan değiştirebilirsin.

Kıble sekmesi telefonun o anki
konumunu kullanır. Konuma yalnızca kullanım sırasında izin ver, telefonu yere
paralel tut ve oku üstteki çizgiyle hizala. Gösterilen açı gerçek kuzeye göredir.
Konum ve yön ölçümleri cihazda işlenir. Pusula için fiziksel sensör gerekir.
Vakit hatırlatmaları uygulama ön plandayken görünür. Sürekli geri sayım ayrı bir ayardır.

- Android’de Ayarlar → Bildirimde geri sayım seçeneğini aç. Bildirimde sıradaki
  vakit ve canlı sayaç görünür. Durum çubuğunda son 60 dakikaya kadar hilal,
  ardından cami ve dakika görünür. Android 12+ kesin alarm erişimini kısıtlarsa
  simge geç yenilenebilir. Önbellekteki vakitler bittiğinde uygulamayı tekrar aç.
- iOS 16.2+ üzerinde Ayarlar → Canlı Etkinlik ile kilit ekranında ve desteklenen
  iPhone’larda Dynamic Island’da sayacı başlat. iOS etkinlik süresini ve arka
  plan yenilemelerini sınırlar. Yeni vakit için uygulamayı tekrar aç.
- TestFlight’ta Ezan Vakti → Otomatik Güncellemeler’i aç. Bu tercih cihazdadır.
  Android 0.2.5 ve sonrasında uygulama açılırken veya öne gelirken altı saatte
  bir yeni APK kontrol edilir. İndirme otomatiktir, kurulumu Android onaylatır.
  Ayarlar → Güncellemeleri denetle ile beklemeden kontrol edebilirsin.

Proje kökünde önce `pnpm install --frozen-lockfile` çalıştır. Rust ve
[Tauri mobil önkoşulları](https://v2.tauri.app/start/prerequisites/) gerekir.
`src-tauri/gen` yerel olarak üretilir. Her platformun init adımı ilk kurulum içindir.

**Android (ARM64)** — Android Studio JDK, SDK ve NDK yollarını sırasıyla
`JAVA_HOME`, `ANDROID_HOME` ve `NDK_HOME` olarak tanımla.

```sh
pnpm tauri android init
cp -R src-tauri/icons/android/* src-tauri/gen/android/app/src/main/res/
pnpm tauri android build --debug --apk --target aarch64
```

Derlemenin sonunda yazan APK dosyasını telefona kopyalayıp aç. USB hata
ayıklama açıksa `adb install -r <apk-yolu>` ile de kurulabilir.

Android düzeltmelerini yayımlamak için önce sürümü yükselt. Aynı anahtarla
imzalanmış yeni ve önceki APK için Android build-tools PATH üzerindeyken
`node scripts/android-update.mjs yeni.apk onceki.apk /tmp/ezan-release` çalıştır.
GitHub Releases üzerinde masaüstünün latest sürümünü değiştirmeyen
`android-latest` ön sürümüne önce `Ezan-Vakti-arm64.apk`, sonra `update.json`
yükle. Uygulama SHA-256, paket adı, sürüm kodu ve imzayı doğrular.

**iPhone (iOS 15+)** — Mac'te Xcode, XcodeGen ve CocoaPods gerekir.

```sh
pnpm tauri ios init
node scripts/ios-widget.mjs
pnpm tauri ios build --debug --open
```

Xcode'da uygulama hedefinin Signing & Capabilities bölümünde Apple hesabının
Team seçimini yap. Bağlı iPhone'u hedef seçip Run ile yükle. Gerekirse cihazda
Geliştirici Modu'nu aç. Ücretsiz Personal Team ile kurulum genellikle yedi gün
sonra yenilenmelidir.

Kurulumdan sonra fiziksel cihazda konum iznini reddetmeyi, ardından Ayarlar'dan
açıp tekrar denemeyi kontrol et. İstanbul merkezde kıble yaklaşık 152° olmalı.
Telefonu çeyrek tur döndürdüğünde açı sabit kalmalı, ok ters yönde dönmeli.
Arka plandan geri dönünce ölçüm yeniden başlamalı.

## Masaüstü indirme

**[Son sürümü indir](https://github.com/abdullahkaraman/ezan-vakti/releases/latest)**

| Sistem | Dosya |
| --- | --- |
| macOS 12+ (Apple Silicon ve Intel) | `Ezan.Vakti_*_universal.dmg` |
| Windows 10/11 (64 bit) | `Ezan.Vakti_*_x64-setup.exe` |

Uygulama ücretli bir geliştirici sertifikasıyla imzalı değildir, bu yüzden ilk açılışta sistem engeller.

**macOS** (bir kez yapılır):

1. DMG'yi aç ve uygulamayı `Applications` klasörüne sürükle.
2. Uygulamayı aç. "Ezan Vakti açılamadı" ya da "doğrulanamadı" uyarısı çıkarsa pencereyi kapat.
3. `Sistem Ayarları → Gizlilik ve Güvenlik` bölümünde `Güvenlik` başlığına kadar aşağı in.
4. Ezan Vakti'nin yanındaki `Yine de Aç` düğmesine bas ve parolanla ya da Touch ID ile onayla.

Güvenlik ayarını genel olarak değiştirmen gerekmez. Uygulama Dock'ta görünmez, menü çubuğuna yerleşir.

"Hasarlı" uyarısı çıkarsa Terminal'de şunu çalıştırıp yeniden aç:

```sh
xattr -cr "/Applications/Ezan Vakti.app"
```

**Windows:** "Windows kişisel bilgisayarınızı korudu" ekranında `Ek bilgi → Yine de çalıştır`.

## Kullanım

- **macOS:** Menü çubuğunda `İkindi'ye 43 dk` görünür. İkona tıklayınca bugünün vakitleri ve konum
  seçici açılır, sağ tıkta `Çıkış` vardır. Dock'ta görünmez.
- **Windows:** Sistem tepsisi ikonun yanına yazı kabul etmediği için dakika ikonun içinde görünür
  (`43`, 100 dakikadan sonra saat olarak `2s`); tam metin ikonun üzerine gelince çıkar. İkon görev
  çubuğundaki `^` menüsünde gizliyse sürükleyip görev çubuğuna al.

## Bildirimler ve güncelleme

- Pencerenin altındaki `Bildirimler` bölümünden Sabah, Öğle, İkindi, Akşam ve Yatsı için vaktin
  çıkmasına kaç dakika kala haber verileceğini seçebilirsin. Sabah vakti Güneş'te çıkar; Güneş'ten
  Öğle'ye kadar geçerli vakit yoktur, sayaç Öğle'ye sayar.
- Uygulama açılışta ve 6 saatte bir yeni sürümü denetler. Sürüm varsa bildirim gelir ve pencerede
  `Güncelle` düğmesi çıkar. **v0.1.0'da bu mekanizma yok; o sürümden bir kez elle güncellemek gerekir.**

## Çalıştırma

Gereksinimler: Xcode Command Line Tools veya Visual Studio C++ araçları, rustup, Node ve pnpm. Rust sürümü
`rust-toolchain.toml` ile sabittir.

```sh
pnpm install
pnpm dev     # geliştirme
pnpm build   # macOS: src-tauri/target/release/bundle/macos/Ezan Vakti.app
cd src-tauri && cargo test
```

## Veri

- Vakitler: `ezanvakti.emushaf.net`, Diyanet tablosunu ilçe bazında veren **resmi olmayan** bir
  ayna. Servis kapanır veya biçim değiştirirse uygulama yeni veri alamaz.
- Saat dilimi: Türkiye için sabit, diğer ülkelerde Open-Meteo Geocoding. Bulunamazsa Mac'in saati
  kullanılır ve pencerede yazar. API'nin `GreenwichOrtalamaZamani` alanı her ülkede `3.0` döndüğü
  için kullanılmaz.
- Vakitler ~30 gün, konum listeleri 30 gün yerelde saklanır. Yenileme, veri 7 günden aza inince
  yapılır. Başarısız deneme önbelleği silmez ve en erken 1 saat sonra tekrarlanır.

## Sürüm çıkarma

`v*` etiketi GitHub Actions'ta testleri çalıştırır, DMG ve Windows kurulumunu üretip taslak release
oluşturur. Dosyalar kontrol edilip taslak elle yayınlanır.

Güncellemeler `TAURI_SIGNING_PRIVATE_KEY` secret'ındaki anahtarla imzalanır. Eşi olan anahtar
`src-tauri/tauri.conf.json` içindedir; anahtar kaybolursa kullanıcılar bir kez elle güncellemek zorunda kalır.

## Bilinen sınırlar

- Açılışta otomatik başlamaz; bildirim veya ezan sesi yoktur.
- Windows ikonu 100 dakikadan sonra yalnız saati gösterir; tam süre ipucu metnindedir.
- Çalışırken Mac'in saat dilimi değişirse, yalnız saat dilimi çözülememiş konumlar için yeniden
  başlatma gerekir.

## Lisans

[MIT](LICENSE)
