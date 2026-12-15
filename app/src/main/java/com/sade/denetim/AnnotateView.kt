package com.sade.denetim

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Fotoğrafı gösterip üzerine çizdiren görünüm.
 * Tek parmak: seçili araçla çiz (araç yoksa işareti seç/taşı, boş yerde resmi kaydır).
 * İki parmak: yakınlaştır ve kaydır.
 */
class AnnotateView(context: Context) : View(context) {

    /** Seçili araç. null = "Seç" modu. */
    var tool: ShapeType? = ShapeType.ARROW
        set(value) { field = value; selected = -1; invalidate() }

    /** Seçili bir işaret varsa rengini de değiştirir. */
    var color: Int = Color.RED
        set(value) {
            field = value
            shapes.getOrNull(selected)?.let { s ->
                if (s.color != value) { remember(); replaceSelected(s.copy(color = value)) }
            }
        }

    var shapes: List<Shape> = emptyList()
        private set

    /** Metin aracıyla dokununca çağrılır; yazıyı sormak ekranın (Activity) işi. */
    var onTextRequested: ((x: Float, y: Float) -> Unit)? = null

    private var bitmap: Bitmap? = null
    private val undo = ArrayDeque<List<Shape>>()
    private var selected = -1
    private var drawing: Shape? = null

    // Resim -> ekran dönüşümü: ekran = resim * scale + (tx, ty)
    private var fit = 1f
    private var scale = 1f
    private var tx = 0f
    private var ty = 0f

    // Dokunma durumu
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var multiTouch = false
    private var beforeMove: List<Shape>? = null

    private val density = resources.displayMetrics.density
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val selectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF2196F3.toInt()
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val ns = (scale * d.scaleFactor).coerceIn(fit, fit * 8)
            // Parmakların ortasındaki nokta yerinde kalsın
            tx = d.focusX - (d.focusX - tx) * ns / scale
            ty = d.focusY - (d.focusY - ty) * ns / scale
            scale = ns
            clampPan()
            invalidate()
            return true
        }
    })

    init {
        // Not kutusu yerine bu görünüm odak alsın, ekran açılınca klavye fırlamasın
        isFocusable = true
        isFocusableInTouchMode = true
        setBackgroundColor(0xFF1B1F1F.toInt())
    }

    fun setPhoto(b: Bitmap?, list: List<Shape>) {
        bitmap = b
        shapes = list
        undo.clear()
        selected = -1
        drawing = null
        resetZoom()
    }

    fun addText(x: Float, y: Float, text: String) {
        remember()
        shapes = shapes + Shape(ShapeType.TEXT, listOf(x, y), color, text)
        invalidate()
    }

    fun undo() {
        shapes = undo.removeLastOrNull() ?: return
        selected = -1
        invalidate()
    }

    /** Seçili işareti siler; seçim yoksa false. */
    fun deleteSelected(): Boolean {
        if (selected !in shapes.indices) return false
        remember()
        shapes = shapes.filterIndexed { i, _ -> i != selected }
        selected = -1
        invalidate()
        return true
    }

    private fun remember(state: List<Shape> = shapes) {
        undo.addLast(state)
        if (undo.size > 50) undo.removeFirst()
    }

    private fun replaceSelected(s: Shape) {
        shapes = shapes.mapIndexed { i, old -> if (i == selected) s else old }
        invalidate()
    }

    // ---- Görünüm ----

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = resetZoom()

    private fun resetZoom() {
        val b = bitmap
        if (b != null && width > 0 && height > 0) {
            fit = min(width.toFloat() / b.width, height.toFloat() / b.height)
            scale = fit
            clampPan()
        }
        invalidate()
    }

    /** Resim ekrandan küçükse ortala, büyükse kenarda boşluk bırakma. */
    private fun clampPan() {
        val b = bitmap ?: return
        val w = b.width * scale
        val h = b.height * scale
        tx = if (w <= width) (width - w) / 2 else tx.coerceIn(width - w, 0f)
        ty = if (h <= height) (height - h) / 2 else ty.coerceIn(height - h, 0f)
    }

    override fun onDraw(canvas: Canvas) {
        val b = bitmap ?: return
        canvas.save()
        canvas.translate(tx, ty)
        canvas.scale(scale, scale)
        canvas.clipRect(0, 0, b.width, b.height)
        canvas.drawBitmap(b, 0f, 0f, bitmapPaint)
        Annotator.draw(canvas, shapes, b.width, b.height)
        drawing?.let { Annotator.draw(canvas, listOf(it), b.width, b.height) }
        shapes.getOrNull(selected)?.let {
            val r = Annotator.bounds(it, b.width, b.height)
            val m = 10 * density / scale
            r.inset(-m, -m)
            selectPaint.strokeWidth = 2 * density / scale
            selectPaint.pathEffect = DashPathEffect(floatArrayOf(m, m * 0.6f), 0f)
            canvas.drawRect(r, selectPaint)
        }
        canvas.restore()
    }

    // ---- Dokunma ----

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val b = bitmap ?: return false
        pinch.onTouchEvent(e)
        // Ekran noktasını resmin 0..1 oranına çevir
        val x = ((e.x - tx) / scale / b.width).coerceIn(0f, 1f)
        val y = ((e.y - ty) / scale / b.height).coerceIn(0f, 1f)

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                multiTouch = false
                downX = e.x; downY = e.y
                lastX = e.x; lastY = e.y
                when (val t = tool) {
                    null -> { selected = hit(e.x, e.y, b); beforeMove = shapes }
                    ShapeType.TEXT -> Unit
                    ShapeType.FREE -> drawing = Shape(t, listOf(x, y), color)
                    else -> drawing = Shape(t, listOf(x, y, x, y), color)
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // İkinci parmak geldi: kullanıcı yakınlaştırmak istiyor, yarım çizimi bırak
                multiTouch = true
                drawing = null
                beforeMove?.let { shapes = it }
                beforeMove = null
            }
            MotionEvent.ACTION_MOVE -> {
                if (multiTouch) {
                    // İki parmakla kaydırma (parmakların ortası üzerinden)
                    if (e.pointerCount > 1) {
                        val fx = (e.getX(0) + e.getX(1)) / 2
                        val fy = (e.getY(0) + e.getY(1)) / 2
                        if (panning) { tx += fx - lastX; ty += fy - lastY; clampPan() }
                        panning = true
                        lastX = fx; lastY = fy
                    }
                } else {
                    val d = drawing
                    if (d != null) {
                        drawing = if (d.type == ShapeType.FREE) d.copy(points = d.points + listOf(x, y))
                        else d.copy(points = listOf(d.points[0], d.points[1], x, y))
                    } else if (tool == null) {
                        val dx = e.x - lastX
                        val dy = e.y - lastY
                        val s = shapes.getOrNull(selected)
                        if (s != null) replaceSelected(s.moved(dx / scale / b.width, dy / scale / b.height))
                        else { tx += dx; ty += dy; clampPan() }
                    }
                    lastX = e.x; lastY = e.y
                }
            }
            MotionEvent.ACTION_UP -> {
                val travel = hypot(e.x - downX, e.y - downY)
                if (!multiTouch) {
                    val d = drawing
                    if (d != null) {
                        // Yanlışlıkla dokunuşta nokta kadar şekil oluşmasın
                        val size = Annotator.bounds(d, b.width, b.height).let { max(it.width(), it.height()) * scale }
                        if (size > 12 * density) { remember(); shapes = shapes + d }
                    } else if (tool == ShapeType.TEXT && travel < 12 * density) {
                        onTextRequested?.invoke(x, y)
                    }
                    beforeMove?.let { if (it != shapes) remember(it) }
                }
                endTouch()
            }
            MotionEvent.ACTION_CANCEL -> {
                beforeMove?.let { shapes = it }
                endTouch()
            }
        }
        // Parmak sayısı değişince iki parmak kaydırmanın başlangıcı yeniden ölçülsün (sıçramasın)
        if (e.actionMasked != MotionEvent.ACTION_MOVE) panning = false
        invalidate()
        return true
    }

    private var panning = false

    private fun endTouch() {
        drawing = null
        beforeMove = null
    }

    /** Dokunulan yerdeki en üstteki işaret, yoksa -1. Parmak kalın olduğu için 20 dp pay var. */
    private fun hit(sx: Float, sy: Float, b: Bitmap): Int {
        val px = (sx - tx) / scale
        val py = (sy - ty) / scale
        val m = 20 * density / scale
        return shapes.indices.reversed().firstOrNull { i ->
            val r = RectF(Annotator.bounds(shapes[i], b.width, b.height))
            r.inset(-m, -m)
            r.contains(px, py)
        } ?: -1
    }
}
