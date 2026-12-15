package com.sade.denetim

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * İşaretleri çizen TEK yer. Hem düzenleme ekranı hem Excel aktarımı bunu kullanır;
 * böylece ekranda gördüğünüz ile Excel'e giden resim birebir aynı olur.
 */
object Annotator {

    /** Kalınlık ve yazı boyu da orantılıdır; aksi halde tam boy resimde kıl gibi ince çıkarlar. */
    fun strokeWidth(w: Int, h: Int) = max(w, h) * 0.006f
    private fun textSize(w: Int, h: Int) = max(w, h) * 0.035f

    fun draw(c: Canvas, shapes: List<Shape>, w: Int, h: Int) {
        val sw = strokeWidth(w, h)
        for (s in shapes) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            }
            if (s.type == ShapeType.TEXT) {
                drawText(c, s, w, h)
                continue
            }
            val path = path(s, w, h, sw)
            // Önce beyaz kenar, sonra renk: kırmızı ok kırmızı zeminde de seçilsin
            p.color = if (s.color == Color.WHITE) Color.BLACK else Color.WHITE
            p.strokeWidth = sw * 1.8f
            c.drawPath(path, p)
            p.color = s.color
            p.strokeWidth = sw
            c.drawPath(path, p)
        }
    }

    private fun path(s: Shape, w: Int, h: Int, sw: Float): Path {
        val path = Path()
        val v = s.points
        if (s.type == ShapeType.FREE) {
            path.moveTo(v[0] * w, v[1] * h)
            for (i in 2 until v.size - 1 step 2) path.lineTo(v[i] * w, v[i + 1] * h)
            return path
        }
        val x1 = v[0] * w; val y1 = v[1] * h
        val x2 = v[2] * w; val y2 = v[3] * h
        val box = RectF(min(x1, x2), min(y1, y2), max(x1, x2), max(y1, y2))
        when (s.type) {
            ShapeType.RECT -> path.addRect(box, Path.Direction.CW)
            ShapeType.ELLIPSE -> path.addOval(box, Path.Direction.CW)
            else -> { // Ok: gövde + uçta ±28 derecelik iki kanat
                path.moveTo(x1, y1)
                path.lineTo(x2, y2)
                val angle = atan2(y2 - y1, x2 - x1)
                val head = min(sw * 6, hypot(x2 - x1, y2 - y1) * 0.5f)
                for (side in floatArrayOf(-0.49f, 0.49f)) {
                    path.moveTo(x2, y2)
                    path.lineTo(x2 - head * cos(angle + side), y2 - head * sin(angle + side))
                }
            }
        }
        return path
    }

    private fun textPaint(w: Int, h: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = textSize(w, h)
        typeface = Typeface.DEFAULT_BOLD
        strokeJoin = Paint.Join.ROUND
    }

    private fun drawText(c: Canvas, s: Shape, w: Int, h: Int) {
        val p = textPaint(w, h)
        s.text.split('\n').forEachIndexed { i, line ->
            val x = s.points[0] * w
            val y = s.points[1] * h + p.textSize * (1 + i * 1.2f)
            p.style = Paint.Style.STROKE
            p.strokeWidth = p.textSize * 0.2f
            p.color = if (s.color == Color.WHITE) Color.BLACK else Color.WHITE
            c.drawText(line, x, y, p)
            p.style = Paint.Style.FILL
            p.color = s.color
            c.drawText(line, x, y, p)
        }
    }

    /** İşaretin kapladığı kutu (resim pikseli). Seçme ve seçim çerçevesi için. */
    fun bounds(s: Shape, w: Int, h: Int): RectF {
        if (s.type == ShapeType.TEXT) {
            val p = textPaint(w, h)
            val lines = s.text.split('\n')
            val x = s.points[0] * w
            val y = s.points[1] * h
            return RectF(x, y, x + lines.maxOf { p.measureText(it) }, y + p.textSize * 1.2f * lines.size)
        }
        val xs = s.points.filterIndexed { i, _ -> i % 2 == 0 }
        val ys = s.points.filterIndexed { i, _ -> i % 2 == 1 }
        return RectF(xs.min() * w, ys.min() * h, xs.max() * w, ys.max() * h)
    }

    /** Aktarılacak resmi üretir. İstenirse notu resmin ALTINA şerit olarak ekler (fotoğrafı kapatmaz). */
    fun render(photo: Bitmap, info: Photo): Bitmap {
        val w = photo.width
        val h = photo.height
        val pad = (max(w, h) * 0.015f).toInt()
        val strip = if (info.burnNote && info.note.isNotBlank()) {
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = max(w, h) * 0.024f
            }
            StaticLayout.Builder.obtain(info.note, 0, info.note.length, tp, w - 2 * pad)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        } else null
        val out = Bitmap.createBitmap(w, h + (strip?.let { it.height + 2 * pad } ?: 0), Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE) // JPEG'de saydamlık yok; saydam PNG siyah çıkmasın
        c.drawBitmap(photo, 0f, 0f, null)
        c.save()
        c.clipRect(0, 0, w, h)
        draw(c, info.shapes, w, h)
        c.restore()
        if (strip != null) {
            c.translate(pad.toFloat(), (h + pad).toFloat())
            strip.draw(c)
        }
        return out
    }
}
