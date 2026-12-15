package com.sade.notlar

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

    /** Kalınlık da orantılıdır; aksi halde tam boy resimde kıl gibi ince çıkar. */
    fun strokeWidth(w: Int, h: Int) = max(w, h) * 0.006f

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

    // ---- Metin kutusu ----
    // Yazı her zaman uzun kenarı REF olan hayali bir resimde dizilir, sonra tuval ölçeklenir.
    // Doğrudan gerçek boyutta dizseydik yuvarlama farkı yüzünden satırlar ekranda ve Excel'de
    // farklı yerlerden bölünebilirdi.
    private const val REF = 2000f

    private fun textPaint(s: Shape) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
        textSize = s.textSize * REF
        typeface = Typeface.DEFAULT_BOLD
        strokeJoin = Paint.Join.ROUND
        color = s.color
    }

    private fun padding(s: Shape) = s.textSize * REF * 0.35f

    private fun layout(s: Shape, p: TextPaint, w: Int, h: Int): StaticLayout {
        val boxWidth = (s.points[2] - s.points[0]) * w * REF / max(w, h)
        return StaticLayout.Builder.obtain(s.text, 0, s.text.length, p, max(1, (boxWidth - 2 * padding(s)).toInt())).build()
    }

    /** Yeni kutunun, yazı tek satıra sığacak genişliği (resim genişliğine oran). */
    fun naturalWidth(s: Shape, w: Int, h: Int): Float {
        val p = textPaint(s)
        return (s.text.split('\n').maxOf { p.measureText(it) } + 2 * padding(s) + 4) / REF * max(w, h) / w
    }

    private fun drawText(c: Canvas, s: Shape, w: Int, h: Int) {
        val k = max(w, h) / REF
        val p = textPaint(s)
        val l = layout(s, p, w, h)
        val pad = padding(s)
        val box = RectF(0f, 0f, (s.points[2] - s.points[0]) * w / k, l.height + 2 * pad)
        c.save()
        c.translate(s.points[0] * w, s.points[1] * h)
        c.scale(k, k)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        s.background?.let {
            fill.color = it
            fill.alpha = 255 * (100 - s.transparency) / 100
            c.drawRect(box, fill)
        }
        if (s.frame) {
            fill.style = Paint.Style.STROKE
            fill.strokeWidth = REF * 0.003f
            fill.color = s.color
            c.drawRect(box, fill)
        }
        c.translate(pad, pad)
        if (s.background == null) {
            // Arka plan yoksa harflerin çevresine ince kontur: her zeminde okunsun
            p.style = Paint.Style.STROKE
            p.strokeWidth = p.textSize * 0.2f
            p.color = if (s.color == Color.WHITE) Color.BLACK else Color.WHITE
            l.draw(c)
            p.style = Paint.Style.FILL
            p.color = s.color
        }
        l.draw(c)
        c.restore()
    }

    /** İşaretin kapladığı kutu (resim pikseli). */
    fun bounds(s: Shape, w: Int, h: Int): RectF {
        if (s.type == ShapeType.TEXT) {
            val x = s.points[0] * w
            val y = s.points[1] * h
            val height = (layout(s, textPaint(s), w, h).height + 2 * padding(s)) * max(w, h) / REF
            return RectF(x, y, s.points[2] * w, y + height)
        }
        val xs = s.points.filterIndexed { i, _ -> i % 2 == 0 }
        val ys = s.points.filterIndexed { i, _ -> i % 2 == 1 }
        return RectF(xs.min() * w, ys.min() * h, xs.max() * w, ys.max() * h)
    }

    /** (px,py) noktasının işaretin ÇİZGİSİNE uzaklığı (resim pikseli). Metinde kutunun içi 0 sayılır. */
    fun distance(s: Shape, px: Float, py: Float, w: Int, h: Int): Float {
        val b = bounds(s, w, h)
        val line: List<Float> = when (s.type) {
            ShapeType.TEXT -> {
                val dx = max(0f, max(b.left - px, px - b.right))
                val dy = max(0f, max(b.top - py, py - b.bottom))
                return hypot(dx, dy)
            }
            ShapeType.RECT -> listOf(b.left, b.top, b.right, b.top, b.right, b.bottom, b.left, b.bottom, b.left, b.top)
            ShapeType.ELLIPSE -> (0..32).flatMap {
                val a = it * Math.PI.toFloat() / 16
                listOf(b.centerX() + cos(a) * b.width() / 2, b.centerY() + sin(a) * b.height() / 2)
            }
            else -> s.points.mapIndexed { i, v -> if (i % 2 == 0) v * w else v * h }
        }
        var best = Float.MAX_VALUE
        for (i in 0 until line.size - 3 step 2) {
            // Noktanın doğru parçasına uzaklığı
            val ax = line[i]; val ay = line[i + 1]
            val dx = line[i + 2] - ax; val dy = line[i + 3] - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
            best = min(best, hypot(px - ax - t * dx, py - ay - t * dy))
        }
        return best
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
