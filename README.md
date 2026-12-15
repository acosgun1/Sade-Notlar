# Sade Notlar

Fotoğraflı not alma uygulaması (Android). Fotoğrafları klasörler, üzerine işaret ve metin kutusu koyar, yanına not yazar ve hepsini Excel'e aktarır. İnternet kullanmaz, izin istemez. Android 10 ve üzeri.

## Kullanım

1. **Klasör** açın.
2. **Fotoğraf çek** (seri çekim: her fotoğraftan sonra kamera yeniden açılır, bitirmek için geri tuşu) ya da **Galeriden ekle** (çoklu seçim). Listede resim solda, not sağdadır; **basılı tutup sürükleyerek** sıralayın.
3. Fotoğrafa dokunup işaretleyin: ok, daire, dikdörtgen, serbest çizim, metin kutusu.
   - Çizdiğiniz şekle dokununca seçilir: sürükleyip taşıyın, mavi noktalardan boyutlandırın, rengini değiştirin ya da silin.
   - Metin kutusunda çerçeve, arka plan ve arka plan saydamlığı ayarlanır. Sol alttaki nokta yazıyı büyütür, sağ ortadaki kutuyu genişletir.
   - Geri al ve yinele üst çubuktadır. İki parmakla yakınlaşır.
4. **Excel'e aktar**: resim boyutunu ve asıl resim sütununu seçin.
5. Hazırlanan dosya **Dosyalar** sekmesinde durur: Paylaş, Aç, İndirilenler'e kaydet, Sil.

Excel düzeni: No | Tarih | Not | İşaretli resim | Asıl resim (isteğe bağlı)

## Bilinmesi gerekenler

- Uygulama silinirse içindeki klasörler, fotoğraflar ve Excel dosyaları da silinir. Bulut yedeği bilerek kapalıdır.
- Asıl fotoğraflar (ZIP) çekim konumu gibi gizli bilgileri içerebilir. Yeniden kaydedilen resimlerde bu bilgiler yoktur.
- "Gerçek hücre içi resim" eski Excel sürümlerinde #DEĞER! gösterir. Emin değilseniz kapalı bırakın.
- Kalıcı imza anahtarı (`app/imza.p12`) herkese açık repoya konmaz. Anahtar yoksa APK geçici anahtarla imzalanır ve sonraki sürüm üzerine kurulamaz. Anahtar, `IMZA_P12_B64` adlı GitHub Secret olarak verilebilir.

## Kodda nereye bakmalı

| Dosya | Görevi |
|---|---|
| `Model.kt` | Klasör, fotoğraf, işaret veri yapıları |
| `Store.kt` | Dosyaya kaydetme ve fotoğraf kopyalama |
| `Images.kt` | Resmi küçülterek ve doğru yönde açma |
| `Annotator.kt` | İşaretleri çizme (ekran ve Excel ortak kullanır) |
| `AnnotateView.kt` | Dokunarak çizme, yakınlaştırma, geri alma |
| `Exporter.kt` | Klasörü Excel ve ZIP'e çevirme |
| `core/XlsxWriter.kt` | .xlsx biçimini yazan kısım |
| `MainActivity.kt`, `FolderActivity.kt`, `EditorActivity.kt` | Ekranlar |
| `Ui.kt` | Ortak düğme, renk ve pencereler |

## Derleme

`main` dalına her `push` sonrası GitHub Actions APK'yı derler ve **Releases → son-surum** altına `SadeNotlar.apk` olarak koyar. Yeni sürümde `app/build.gradle` içindeki `versionCode` artırılmalıdır.
