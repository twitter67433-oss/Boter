# Pump Dump Analiz (Android)

Binance Futures'ta hangi coinlerin pump yapıp kaç gün sonra dump yaptığını,
çökmüş coinleri ve erken yükseliş / short / dip long / iğne avı adaylarını
gösteren Türkçe analiz uygulaması.

**Bu uygulama istatistik gösterir, sinyal veya kâr garantisi değildir.**
API anahtarı istemez, emir göndermez, sadece Binance'in herkese açık
verisini okur.

## APK'yı indirme (GitHub Actions)

1. Bu projeyi GitHub'da bir repo olarak aç (aşağıda).
2. Repo sayfasında **Actions** sekmesine git.
3. **Build APK** çalışması bitince (yeşil tik) çalışmaya tıkla.
4. Altta **Artifacts** bölümünden `pump-dump-analiz-apk` dosyasını indir.
5. Zip içindeki `pump-dump-analiz.apk` dosyasını telefonuna at ve kur.
   Android "bilinmeyen kaynak" uyarısı verirse kurulum için izin ver.

`v1.0` gibi bir etiket (tag) atarsan APK ayrıca **Releases** bölümüne de eklenir.

## Projeyi GitHub'a yükleme

Bilgisayarda veya Termux'ta:

```bash
git init
git add .
git commit -m "Pump Dump Analiz ilk surum"
git branch -M main
git remote add origin https://github.com/KULLANICI_ADIN/pump-dump-analiz.git
git push -u origin main
```

Push sonrası Actions otomatik çalışır ve APK üretilir. Elle çalıştırmak
istersen: Actions > Build APK > **Run workflow**.

## Uygulamada ne var?

- **Yakala**: erken yükseliş (gece başlayıp 8 saatte yavaş yavaş +%8-40
  çıkanlar, +%15 hedef ve geçersizlik seviyesiyle), SHORT adayları
  (24 saatte +%35 üstü, saatlik RSI 85 üstü, funding/OI ve tetik durumu),
  DİP LONG izleme (dump sonrası taban yapanlar) ve İğne avı
  (15 dakikalıkta yatay + eski tepeye uzun iğne, tekrar sayısı ve
  10 dolar riskle pozisyon büyüklüğü).
- **Takip**: EVAA, BLESS, FIGHT, SKYAI, USELESS, ALLO, INIT.
- **Çökmüş**: zirvesinden %80'den fazla düşmüş coinler; zirve fiyatı/tarihi,
  önceki çıkış katı, zirveden beri geçen gün.
- **Döngü**: son 1 yılda %50 üstü pump sayısı, ortalama yükseliş, zirveden
  kaç gün sonra -%30 dump geldiği, döngü aralığı ve SL süpürme sayısı.
- **Coin detayı**: 1 yıllık grafik (pump zirveleri işaretli), pump olay
  listesi ve pro panel (15dk/1s/4s/1g trend + RSI, funding, OI değişimi,
  long/short oranı, 1 yıllık zirve/dip).

Veri kaynağı ekranda yazar. Önce `www.binance.com`, olmazsa
`fapi.binance.com` denenir. Veri alınamazsa uygulama hata gösterir,
uydurma veri göstermez.

## Sınırlar

- Tarama hacme göre en büyük 100 USDT perpetual + takip listesiyle yapılır;
  çökmüş katalog bu evren içindedir, bütün coinler taranmaz.
- Pump tanımı: 14 gün içinde dipten zirveye %50 üstü yükseliş.
  Dump tanımı: zirveden -%30 kapanış.
- Geçmiş döngü gelecekte tekrar edecek diye bir garanti yoktur.
- Fren hatırlatması uygulamada sabittir: işlem başına 10 dolar risk,
  günlük -50 dolar stop.

## Teknik

- Kotlin + Jetpack Compose, tek modül, minSdk 26, targetSdk 34.
- Ağ: HttpURLConnection + coroutines, JSON: org.json. Ekstra ağır
  kütüphane yok.
- CI: GitHub Actions, JDK 17, Gradle 8.9, `assembleDebug`.
- Yerelde derlemek için Android Studio veya Gradle 8.9 + Android SDK 34
  gerekir. Gradle wrapper jar dosyası repoda yok; ilk sefer
  `gradle wrapper` çalıştırırsan üretilir. Actions tarafı Gradle'ı
  kendisi kurar, wrapper gerekmez.
