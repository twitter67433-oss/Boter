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

## v1.1 yenilikleri

- **Bütün coinler**: Döngü ve Çökmüş katalogları artık tüm USDT
  perpetual'ları (~514 coin) kapsar; aşamalı yüklenir, ilerleme çubuğu
  gösterilir, sonuçlar disk önbelleğine alınır (tekrar açılış hızlı).
  Yeni listelenen coinlerde mevcut geçmiş kullanılır ve etiketlenir.
- **Arka plan uyarıları**: 30 dakikada bir tarama (WorkManager);
  erken yükseliş, SHORT tetiği, iğne tekrarı, fiyat alarmı ve
  destek/direnç kırılımında bildirim. Diğer sekmesinden açılır,
  Android 13+ bildirim izni ister. Aynı coin+setup 6 saatte bir
  tekrar bildirilmez.
- **Gerçek likidasyon akışı**: Binance (`!forceOrder@arr`), Bybit
  (`allLiquidation`) ve OKX (`liquidation-orders`) herkese açık
  WebSocket'leri, uygulama açıkken. Borsa etiketi ve saat gösterilir.
  Tahmini likidasyon bölgeleri ayrıca ve açıkça "tahmini" diye gösterilir;
  gerçek likidasyon haritası değildir.
- **Balina hareketleri**: büyük aggTrades (son 1s alım/satım ayrımı).
- **Fonlama aşırılıkları, hacim patlaması radarı, volatilite sıkışması,
  emir defteri duvarları, long/short oranı aşırılıkları** ve
  **piyasa havası** (BTC dominansı CoinGecko, Korku/Açgözlülük
  alternative.me, BTC 24s Binance).
- **Isı haritası**: tüm coinler 24s değişimine göre renkli kareler.
- **Takip listesi düzenleme**, **ayarlar** (pump eşiği %30/50/100,
  erken yükseliş alt sınırı), **fiyat alarmları**, **işlem günlüğü**
  (net PnL, +50/-50 fren ve 3 işlem kontrolü), **pozisyon hesaplayıcı**
  ve **geri test** (günlük veriyle yaklaşık, örnek sayısı gösterilir).
- **Yeni listelenenler**: exchangeInfo karşılaştırmasından tespit edilir,
  resmi duyuru değildir.
- **Ana ekran widget'ı**: BTC 24s, en iyi erken yükseliş ve SHORT adayı,
  son güncelleme; dokununca uygulama açılır.
- Coin detayında son 90 gün mum grafiği, pump/dump işaretleriyle.
- Yakala sekmesi açıkken 3 dakikada bir otomatik yenilenir.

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

## v1.3 yenilikleri

- **Scalp sekmesi** (⚡, alt menüde 6 bölüm): 5dk mumlar yönü, 1dk
  mumlar giriş zamanlamasını belirler. Takip listesi + tarayıcı
  adayları + en hareketli coinler (en fazla 60) 30 saniyede bir
  taranır, geri sayım gösterilir.
- **Net karar dili**: sadece 5dk yön + 1dk tetik aynı anda tutar ve
  birleşik skor eşiği geçerse büyük **GİR LONG** (yeşil) /
  **GİR SHORT** (kırmızı) kartı çıkar: giriş, stop, hedef, 10 dolar
  riskle pozisyon ve tek satır sebep. Fırsat yoksa tek sakin ekran:
  **"Şu an girme — fırsat yok"** ve en yakın coin + eksik şart.
  Teknik detay karta dokununca açılan coin detayında.
- Yeni GİR çıkınca ses + titreşim (Diğer > Ayarlar'dan kapatılır).
- **Özet kartlarında da GİR/GİRME**: Dip Long ve Tepe Short
  adaylarında skor eşiği + tetik tutuyorsa büyük GİR, tutmuyorsa
  **GİRME — bekle** rozeti ve tek satır sebep; skor detayı dokunma
  arkasında. Aday yoksa kart GİRME der.
- **Yakala satırlarında küçük GİR/GİRME rozeti**: erken yükseliş,
  short (tetik şartıyla), dip long, iğne kategorilerinde şartlar
  tutarsa GİR; fonlama/duvar/balina gibi tek başına yetmeyen
  kategorilerde her zaman GİRME.
- Arka plan uyarılarına **Scalp GİR bildirimi** eklendi (aynı mantık,
  coin+yön başına 1 saat tekilleştirme; Ayarlar'dan açılır).
- Skor güven skorudur, **garanti değildir**; fren hatırlatması her
  ekranda durur.

## v1.2 yenilikleri

- **Yeni tasarım**: altta 5 bölümlü gezinme çubuğu (Özet, Yakala,
  Takip, Katalog, Diğer). Her şey tek uzun liste değil; Yakala ve
  Diğer bölümlerinde kategori çipleriyle tek kategori gösterilir.
- **Özet ekranı**: piyasa havası, en güçlü dip long ve tepe short
  adayları, takip listesi özeti, ısı haritası ve likidasyon önizlemesi
  tek ekranda.
- **Birleşik güven skoru**: döngü konumu, taban/şişme yapısı, RSI/EMA,
  fonlama, long/short oranı, OI, hacim, sıkışma, iğne süpürme, balina
  akışı, likidasyonlar, emir duvarları, destek/direnç mesafesi ve geri
  test sonucu tek skorda birleşir (100 üzerinden). Her adayın bileşen
  listesi ✓/✗ ve değerleriyle gösterilir; veri yoksa "veri yok" yazar
  ve skor mevcut veriye göre normalize edilir.
- Skor eşiğini (65) geçen aday yoksa uygulama "şu an güçlü aday yok,
  bekle" der; zorla aday üretmez. **Skor garanti değildir**, en güçlü
  adayları sıralar. Her adayda giriş bölgesi, stop, hedef ve 10 dolar
  riskle pozisyon büyüklüğü gösterilir.
- Arka plan uyarıları aynı eşikle en güçlü adayları da bildirir.

## v1.4 hız

- Açılışta önbellek ana iş parçacığını bloklamadan yüklenir, Özet anında gelir.
- Ağ tek OkHttp istemcisiyle (bağlantı yeniden kullanımı); exchangeInfo,
  ticker, fonlama ve mum verileri kısa süreli önbellekte.
- Ağır hesaplar (coin istatistiği, tarayıcı, skor) arka planda; tarayıcı
  aşamaları paralel, detay taraması daha sıkı ön filtreyle (120 coin).
- Likidasyon akışı ekrana saniyede en fazla bir kez yansır.
- Geri sayım ve liste güncellemeleri tüm ekranı yeniden çizmez.

## Sınırlar

- Döngü/Çökmüş tüm USDT perpetual'ları kapsar. Yakala tarayıcısı tüm
  coinleri 24s ticker ile ön tarar, saatlik/15dk detayı adaylara ve
  takip listesine bakar; taranan/detaylı sayıları ekranda yazar.
- Likidasyon akışı sadece uygulama açıkken çalışır; Binance akışı
  sembol başına saniyede en fazla bir baskı verdiği için eksik sayar.
  OKX USD değerleri kontrat değerinden yaklaşık hesaplanır.
- Geri test günlük mumla yaklaşık yapılır, saatlik setup'ların birebir
  aynısı değildir.
- Pump tanımı: 14 gün içinde dipten zirveye seçili eşik (%30/50/100) üstü yükseliş.
  Dump tanımı: zirveden -%30 kapanış.
- Geçmiş döngü gelecekte tekrar edecek diye bir garanti yoktur.
- Fren hatırlatması uygulamada sabittir: işlem başına 10 dolar risk,
  günlük -50 dolar stop.

## Teknik

- Kotlin + Jetpack Compose, tek modül, minSdk 26, targetSdk 34.
- Ağ: OkHttp + coroutines, JSON: org.json.
- CI: GitHub Actions, JDK 17, Gradle 8.9, `assembleDebug`.
- Yerelde derlemek için Android Studio veya Gradle 8.9 + Android SDK 34
  gerekir. Gradle wrapper jar dosyası repoda yok; ilk sefer
  `gradle wrapper` çalıştırırsan üretilir. Actions tarafı Gradle'ı
  kendisi kurar, wrapper gerekmez.
