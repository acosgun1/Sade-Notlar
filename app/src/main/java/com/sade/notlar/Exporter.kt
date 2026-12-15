package com.sade.notlar

import android.graphics.Bitmap
import android.media.ExifInterface
import com.sade.notlar.core.XlsxWriter
import com.sade.notlar.core.XlsxWriter.Cell
import com.sade.notlar.core.XlsxWriter.Column
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.max

/** Resim boyutu seçenekleri. [roughKb]: "yaklaşık boyut" göstermek için kaba tahmin. */
enum class Quality(val label: String, val maxSide: Int, val jpeg: Int, val roughKb: Int) {
    SMALL("Küçük (1024 piksel)", 1024, 75, 200),
    BALANCED("Dengeli (1600 piksel)", 1600, 82, 450),
    ORIGINAL("Orijinal boyut", Images.MAX_SIDE, 95, 0),
}

class ExportOptions(
    val quality: Quality,
    val withOriginals: Boolean, // "Asıl resim" sütunu
    val inCell: Boolean,        // gerçek hücre içi resim (yeni Excel gerekir)
    val originalsZip: Boolean,  // dokunulmamış asılları ayrı ZIP yap
)

/** Klasörü Excel'e çevirir. Uzun sürer, arka planda çağırın. */
class Exporter(private val store: Store) {

    /** @return hazırlanan dosyalar (.xlsx ve istenirse .zip) */
    fun export(folder: Folder, opt: ExportOptions, progress: (Int) -> Unit): List<File> {
        // Önceki yarım kalmış denemelerin artıkları
        store.exports.listFiles { f -> f.name.endsWith(TMP) }?.forEach { it.delete() }

        val base = fileName(folder.name) + "_" + SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US).format(Date())
        val done = ArrayList<File>()
        try {
            // Önce ZIP: "Dosyalar" yeniden eskiye sıralı, Excel en üstte görünsün
            if (opt.originalsZip) done += writeTo("${base}_asillar.zip") { zip(it, folder) }
            done += writeTo("$base.xlsx") { excel(it, folder, opt, progress) }
            return done
        } catch (e: Throwable) {
            done.forEach { it.delete() }
            throw e
        }
    }

    /** Dosya ancak tamamlanınca gerçek adını alır; "Dosyalar" sekmesinde yarım dosya görünmez. */
    private fun writeTo(name: String, write: (File) -> Unit): File {
        val tmp = File(store.exports, name + TMP)
        val target = File(store.exports, name)
        try {
            write(tmp)
            check(tmp.renameTo(target)) { "Dosya kaydedilemedi" }
            return target
        } finally {
            tmp.delete()
        }
    }

    private fun excel(file: File, folder: Folder, opt: ExportOptions, progress: (Int) -> Unit) {
        val columns = arrayListOf(
            Column("No", 45), Column("Tarih", 120), Column("Not", NOTE_PX), Column("İşaretli resim", IMAGE_PX)
        )
        if (opt.withOriginals) columns += Column("Asıl resim", IMAGE_PX)
        val date = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US)

        XlsxWriter(file, folder.name, columns, opt.inCell).use { x ->
            folder.photos.forEachIndexed { i, p ->
                val source = store.photoFile(folder.id, p)
                val cells = arrayListOf(
                    Cell.Number(i + 1), Cell.Text(date.format(Date(p.takenAt))), Cell.Text(p.note)
                )
                val bmp = Images.decode(source, opt.quality.maxSide)
                    ?: throw IllegalStateException("${i + 1}. fotoğraf okunamadı")

                val plain = p.shapes.isEmpty() && !(p.burnNote && p.note.isNotBlank())
                val marked = Annotator.render(bmp, p)
                val markedMedia = addJpeg(x, marked, opt.quality.jpeg)
                cells += Cell.Image(markedMedia)

                if (opt.withOriginals) {
                    // Excel, EXIF yönünü her zaman uygulamaz; çevrilmiş fotoğrafı bu yüzden yeniden kaydediyoruz.
                    val rawOk = opt.quality == Quality.ORIGINAL && source.extension == "jpg" && isJpeg(source) &&
                        Images.orientation(source) in listOf(ExifInterface.ORIENTATION_NORMAL, ExifInterface.ORIENTATION_UNDEFINED)
                    cells += Cell.Image(
                        when {
                            rawOk -> x.addMedia(source.inputStream(), "jpeg", bmp.width, bmp.height) // bayt bayt aynı
                            plain -> markedMedia // işaret yok: aynı resmi iki kez gömme
                            else -> addJpeg(x, bmp, opt.quality.jpeg)
                        }
                    )
                }
                marked.recycle()
                bmp.recycle() // sıradakini açmadan belleği hemen boşalt
                x.addRow(cells, max(ROW_PX, XlsxWriter.textHeightPx(p.note, NOTE_PX)))
                progress(i + 1)
            }
            x.finish()
        }
    }

    private fun addJpeg(x: XlsxWriter, b: Bitmap, quality: Int): XlsxWriter.Media {
        val out = ByteArrayOutputStream()
        check(b.compress(Bitmap.CompressFormat.JPEG, quality, out)) { "Resim sıkıştırılamadı" }
        return x.addMedia(ByteArrayInputStream(out.toByteArray()), "jpeg", b.width, b.height)
    }

    /** Türü bilinmeyen dosyalar da .jpg adıyla saklanır; gerçekten JPEG mi diye ilk baytlara bakarız. */
    private fun isJpeg(f: File) = f.inputStream().use { it.read() == 0xFF && it.read() == 0xD8 }

    private fun zip(file: File, folder: Folder) {
        ZipOutputStream(file.outputStream().buffered()).use { z ->
            z.setLevel(Deflater.NO_COMPRESSION) // JPEG zaten sıkışık, boşuna uğraşmayalım
            folder.photos.forEachIndexed { i, p ->
                val f = store.photoFile(folder.id, p)
                // Ad, Excel'deki "No" sütunuyla eşleşir: 001.jpg, 002.jpg ...
                z.putNextEntry(ZipEntry(String.format(Locale.US, "%03d.%s", i + 1, f.extension)))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
    }

    companion object {
        private const val TMP = ".tmp"
        private const val NOTE_PX = 290
        private const val IMAGE_PX = 330
        private const val ROW_PX = 300

        private fun fileName(s: String) =
            s.replace(Regex("[^\\p{L}\\p{N}_-]+"), "_").trim('_').take(60).ifEmpty { "Notlar" }

        /** Aktarma penceresindeki "yaklaşık" boyut (bayt). */
        fun estimate(store: Store, folder: Folder, q: Quality, withOriginals: Boolean): Long {
            val originals = folder.photos.sumOf { store.photoFile(folder.id, it).length() }
            val copies = if (withOriginals) 2 else 1
            val one = if (q == Quality.ORIGINAL) originals else minOf(originals, folder.photos.size * q.roughKb * 1024L)
            return one * copies
        }
    }
}
