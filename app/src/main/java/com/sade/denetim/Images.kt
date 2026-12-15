package com.sade.denetim

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.max

/** Resim okuma yardımcıları. Hepsi yavaştır, arka planda çağırın. */
object Images {

    /** Aktarmada bile bundan büyüğünü açmayız; 108 MP bir fotoğraf belleği tek başına doldurur. */
    const val MAX_SIDE = 6000

    /**
     * Resmi, uzun kenarı en çok [maxSide] olacak şekilde ve DÜZ (EXIF yönü uygulanmış) açar.
     * Telefonlar dikey fotoğrafı yatay kaydedip "90° çevir" notu düşer; o notu burada uyguluyoruz.
     */
    fun decode(file: File, maxSide: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        val longSide = max(o.outWidth, o.outHeight)
        if (longSide <= 0) return null
        // inSampleSize 2'nin katlarıyla küçültür: 12 MP'yi önce dev açıp sonra küçültmekten çok daha az bellek
        var sample = 1
        while (longSide / (sample * 2) >= maxSide) sample *= 2
        val raw = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null

        val m = exifMatrix(orientation(file))
        val scale = maxSide.toFloat() / max(raw.width, raw.height)
        if (scale < 1f) m.postScale(scale, scale)
        if (m.isIdentity) return raw
        val out = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
        if (out !== raw) raw.recycle()
        return out
    }

    fun orientation(file: File): Int = runCatching {
        ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    /** Çekim tarihi (varsa). Galeriden eski fotoğraf eklenince ekleme anı değil çekim anı yazılsın diye. */
    fun takenAt(file: File): Long? = runCatching {
        val s = ExifInterface(file.path).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: return null
        SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(s)?.time
    }.getOrNull()

    private fun exifMatrix(orientation: Int) = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(270f); postScale(-1f, 1f) }
        }
    }
}
