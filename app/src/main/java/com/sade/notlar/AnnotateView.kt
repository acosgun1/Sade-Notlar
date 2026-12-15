package com.sade.notlar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Fotoğrafı gösterip üzerine çizdiren görünüm.
 *
 * Dokunma kuralları:
 *  - Boş yerde sürükle: seçili araçla çizer ("Seç" modunda resmi kaydırır)
 *  - Bir işarete dokun: seçer; mavi tutamaçlar çıkar
 *  - Seçili işareti sürükle: taşır, tutamacını sürükle: boyutlandırır
 *  - Boş yere dokun: seçimi bırakır
 *  - İki parmak: yakınlaştırır ve kaydırır
 */
class AnnotateView(context: Context) : View(context) {

    /** Seçili araç. null = "Seç" modu. */
    var tool: ShapeType? = ShapeType.ARROW
        set(value) { field = value; select(-1) }

    /** Yeni çizimlerin rengi. */
    var color: Int = Color.RED

    var shapes: List<Shape> = emptyList()
        private set

    /** Seçili işaret ya da null. */
    val selection: Shape? get() = shapes.getOrNull(selected)
    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    /** Seçim, işaretler ya da geri alma geçmişi değişince çağrılır. */
    var onChanged: (() -> Unit)? = null

    /** Metin aracıyla boş yere dokununca çağrılır; yazıyı sormak ekranın (Activity) işi. */
    var onTextRequested: ((x: Float, y: Float) -> Unit)? = null

    /** Zaten seçili metin kutusuna yeniden dokununca çağrılır. */
    var onTextEdit: (() -> Unit)? = null

    private var bitmap: Bitmap? = null
    private var selected = -1
    private var drawing: Shape? = null

    // Shape değişmez olduğu için geçmiş, eski listelerin kendisinden ibaret
    private val undoStack = ArrayDeque<List<Shape>>()
    private val redoStack = ArrayDeque<List<Shape>>()

    // Resim -> ekran dönüşümü: ekran = resim * scale + (tx, ty)
    private var fit = 1f
    private var scale = 1f
    private var tx = 0f
    private var ty = 0f

    // Dokunma durumu
    private enum class Drag { NONE, DRAW, MOVE, RESIZE, PAN }
    private var drag = Drag.NONE
    private var handle = -1
    private var before: List<Shape> = emptyList() // parmak değdiğindeki hâl
    private var wasSelected = -1
    private var moved = false // küçük titremeler sürükleme sayılmasın
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var multiTouch = false
    private var panning = false

    private val density = resources.displayMetrics.density
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val selectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = BLUE
        strokeWidth = 1.5f * density
        pathEffect = DashPathEffect(floatArrayOf(6 * density, 4 * density), 0f)
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)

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
        contentDescription = "Fotoğraf"
        isFocusable = true
        isFocusableInTouchMode = true
        setBackgroundColor(0xFF1B1F1F.toInt())
    }

    fun setPhoto(b: Bitmap?, list: List<Shape>) {
        bitmap = b
        shapes = list
        undoStack.clear()
        redoStack.clear()
        drawing = null
        resetZoom()
        select(-1)
    }

    // ---- Düzenleme ----

    /** Her değişiklik buradan geçer: önceki hâli geçmişe yazar, "yinele" listesini boşaltır. */
    private fun commit(new: List<Shape>, old: List<Shape> = shapes) {
        if (new == old) return
        undoStack.addLast(old)
        if (undoStack.size > 100) undoStack.removeFirst()
        redoStack.clear()
        shapes = new
        changed()
    }

    private fun changed() {
        invalidate()
        onChanged?.invoke()
    }

    private fun select(i: Int) {
        selected = i
        changed()
    }

    fun clearSelection() = select(-1)

    fun undo() = step(undoStack, redoStack)
    fun redo() = step(redoStack, undoStack)

    private fun step(from: ArrayDeque<List<Shape>>, to: ArrayDeque<List<Shape>>) {
        val s = from.removeLastOrNull() ?: return
        to.addLast(shapes)
        shapes = s
        select(-1)
    }

    /** Seçili işareti değiştirir. [remember] false ise geçmişe yazmaz (kaydırıcı sürüklenirken). */
    fun editSelection(remember: Boolean = true, change: (Shape) -> Shape) {
        val s = selection ?: return
        val new = with(change(s))
        if (remember) commit(new) else { shapes = new; changed() }
    }

    /** [editSelection] ile geçmişe yazılmadan yapılan bir dizi değişikliği tek adım olarak kaydeder. */
    fun commitFrom(old: List<Shape>) = commit(shapes, old)

    fun deleteSelection() {
        if (selection == null) return
        val new = shapes.filterIndexed { i, _ -> i != selected }
        selected = -1
        commit(new)
    }

    fun addText(x: Float, y: Float, text: String) {
        val b = bitmap ?: return
        val s = Shape(ShapeType.TEXT, listOf(x, y, 1f), color, text)
        // Kutu yazı kadar geniş olsun; sağa sığmıyorsa sola kaydır
        val width = Annotator.naturalWidth(s, b.width, b.height).coerceIn(0.05f, 0.9f)
        val left = min(x, 1f - width)
        selected = shapes.size // kutu seçili gelsin, çerçeve/arka plan seçenekleri hemen görünsün
        commit(shapes + s.copy(points = listOf(left, y, left + width)))
    }

    private fun with(s: Shape) = shapes.mapIndexed { i, old -> if (i == selected) s else old }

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
        canvas.restore()

        // Seçim çerçevesi ve tutamaçlar ekran ölçüsünde çizilir, yakınlaştırınca büyümezler
        val s = selection ?: return
        if (s.type != ShapeType.ARROW) {
            val r = Annotator.bounds(s, b.width, b.height)
            canvas.drawRect(r.left * scale + tx, r.top * scale + ty, r.right * scale + tx, r.bottom * scale + ty, selectPaint)
        }
        for ((x, y) in handles(s, b)) {
            handlePaint.color = Color.WHITE
            canvas.drawCircle(x, y, 9 * density, handlePaint)
            handlePaint.color = BLUE
            canvas.drawCircle(x, y, 7 * density, handlePaint)
        }
    }

    /**
     * Tutamaçların ekrandaki yerleri.
     * Ok: iki uç. Metin: sol alt (yazıyı büyütür), sağ orta (kutuyu genişletir). Diğerleri: dört köşe.
     */
    private fun handles(s: Shape, b: Bitmap): List<Pair<Float, Float>> {
        fun at(x: Float, y: Float) = Pair(x * scale + tx, y * scale + ty)
        if (s.type == ShapeType.ARROW) {
            val p = s.points
            return listOf(at(p[0] * b.width, p[1] * b.height), at(p[2] * b.width, p[3] * b.height))
        }
        val r = Annotator.bounds(s, b.width, b.height)
        return if (s.type == ShapeType.TEXT) listOf(at(r.left, r.bottom), at(r.right, r.centerY()))
        else listOf(at(r.left, r.top), at(r.right, r.top), at(r.right, r.bottom), at(r.left, r.bottom))
    }

    private fun handleAt(x: Float, y: Float, b: Bitmap): Int {
        val s = selection ?: return -1
        val r = Annotator.bounds(s, b.width, b.height)
        // Küçük şekilde tutamaçlar birbirine girer; dokunma alanını daraltıp ortayı taşımaya bırak
        val reach = (max(r.width(), r.height()) * scale / 3).coerceIn(14 * density, 26 * density)
        val (i, d) = handles(s, b).mapIndexed { i, (hx, hy) -> i to hypot(hx - x, hy - y) }.minByOrNull { it.second }!!
        return if (d <= reach) i else -1
    }

    // ---- Dokunma ----

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val b = bitmap ?: return false
        pinch.onTouchEvent(e)
        // Ekran noktasını resmin 0..1 oranına çevir
        val x = ((e.x - tx) / scale / b.width).coerceIn(0f, 1f)
        val y = ((e.y - ty) / scale / b.height).coerceIn(0f, 1f)

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> down(e, x, y, b)
            MotionEvent.ACTION_POINTER_DOWN -> {
                // İkinci parmak geldi: kullanıcı yakınlaştırmak istiyor, yarım işi bırak
                multiTouch = true
                cancelDrag()
            }
            MotionEvent.ACTION_MOVE -> if (multiTouch) panTwoFingers(e) else move(e, x, y, b)
            MotionEvent.ACTION_UP -> {
                if (!multiTouch) up(x, y, b)
                drag = Drag.NONE
                drawing = null
            }
            MotionEvent.ACTION_CANCEL -> cancelDrag()
        }
        // Parmak sayısı değişince kaydırmanın başlangıcı yeniden ölçülsün (resim sıçramasın)
        if (e.actionMasked != MotionEvent.ACTION_MOVE) panning = false
        invalidate()
        return true
    }

    private fun down(e: MotionEvent, x: Float, y: Float, b: Bitmap) {
        multiTouch = false
        moved = false
        before = shapes
        wasSelected = selected
        downX = e.x; downY = e.y
        lastX = e.x; lastY = e.y
        handle = handleAt(e.x, e.y, b)
        val t = tool
        drag = when {
            handle >= 0 -> Drag.RESIZE
            selected >= 0 && insideSelection(e.x, e.y, b) -> Drag.MOVE
            t == null -> {
                // "Seç" modunda önce dokunup seçmeye gerek yok, doğrudan tutup sürüklenebilir
                val i = hit(e.x, e.y, b)
                if (i >= 0) { select(i); Drag.MOVE } else Drag.PAN
            }
            t == ShapeType.TEXT -> Drag.NONE
            else -> {
                drawing = Shape(t, if (t == ShapeType.FREE) listOf(x, y) else listOf(x, y, x, y), color)
                Drag.DRAW
            }
        }
    }

    private fun move(e: MotionEvent, x: Float, y: Float, b: Bitmap) {
        if (!moved && hypot(e.x - downX, e.y - downY) < 8 * density) return
        moved = true
        val start = before.getOrNull(selected)
        when (drag) {
            Drag.DRAW -> {
                if (selected >= 0) select(-1)
                drawing = drawing?.let {
                    if (it.type == ShapeType.FREE) it.copy(points = it.points + listOf(x, y))
                    else it.copy(points = listOf(it.points[0], it.points[1], x, y))
                }
            }
            Drag.MOVE -> if (start != null) {
                // Ortası resmin dışına çıkamaz, yoksa bir daha yakalanamaz
                val r = Annotator.bounds(start, b.width, b.height)
                val cx = r.centerX() / b.width
                val cy = r.centerY() / b.height
                val dx = ((e.x - downX) / scale / b.width + cx).coerceIn(0f, 1f) - cx
                val dy = ((e.y - downY) / scale / b.height + cy).coerceIn(0f, 1f) - cy
                shapes = with(start.moved(dx, dy))
            }
            Drag.RESIZE -> if (start != null) shapes = with(resized(start, x, y, b))
            Drag.PAN -> { tx += e.x - lastX; ty += e.y - lastY; clampPan() }
            Drag.NONE -> Unit
        }
        lastX = e.x; lastY = e.y
    }

    private fun up(x: Float, y: Float, b: Bitmap) {
        if (!moved) { tap(x, y, b); return }
        val d = drawing
        if (d != null) {
            // Yanlışlıkla kısa sürtmede nokta kadar şekil oluşmasın
            val r = Annotator.bounds(d, b.width, b.height)
            if (max(r.width(), r.height()) * scale > 12 * density) commit(shapes + d)
        } else commit(shapes, before)
    }

    private fun tap(x: Float, y: Float, b: Bitmap) {
        val i = hit(downX, downY, b)
        when {
            i >= 0 && i == wasSelected && shapes[i].type == ShapeType.TEXT -> onTextEdit?.invoke()
            i >= 0 -> select(i)
            selected >= 0 -> select(-1)
            tool == ShapeType.TEXT -> onTextRequested?.invoke(x, y)
        }
    }

    private fun cancelDrag() {
        if (drag == Drag.MOVE || drag == Drag.RESIZE) shapes = before
        drag = Drag.NONE
        drawing = null
    }

    private fun panTwoFingers(e: MotionEvent) {
        if (e.pointerCount < 2) return
        val fx = (e.getX(0) + e.getX(1)) / 2
        val fy = (e.getY(0) + e.getY(1)) / 2
        if (panning) { tx += fx - lastX; ty += fy - lastY; clampPan() }
        panning = true
        lastX = fx; lastY = fy
    }

    /** Tutamacı (x,y) noktasına çekilmiş kopya. */
    private fun resized(s: Shape, x: Float, y: Float, b: Bitmap): Shape {
        val p = s.points
        if (s.type == ShapeType.ARROW) {
            return s.copy(points = if (handle == 0) listOf(x, y, p[2], p[3]) else listOf(p[0], p[1], x, y))
        }
        if (s.type == ShapeType.TEXT) {
            val old = p[2] - p[0]
            if (handle == 1) return s.copy(points = listOf(p[0], p[1], max(p[0] + 0.04f, x))) // yalnızca genişlik
            // Yazı ve kutu birlikte büyür, sağ üst köşe sabit kalır
            val size = (s.textSize * max(0.04f, p[2] - x) / old).coerceIn(0.01f, 0.25f)
            return s.copy(points = listOf(p[2] - old * size / s.textSize, p[1], p[2]), textSize = size)
        }
        // Karşı köşe sabit kalır, noktalar yeni kutuya orantılı yayılır
        val r = Annotator.bounds(s, b.width, b.height)
        val l = r.left / b.width; val t = r.top / b.height
        val w = r.width() / b.width; val h = r.height() / b.height
        val isLeft = handle == 0 || handle == 3
        val isTop = handle == 0 || handle == 1
        val nw = max(MIN, if (isLeft) l + w - x else x - l)
        val nh = max(MIN, if (isTop) t + h - y else y - t)
        val nl = if (isLeft) l + w - nw else l
        val nt = if (isTop) t + h - nh else t
        return s.copy(points = p.mapIndexed { i, v ->
            if (i % 2 == 0) { if (w < 0.0001f) v else nl + (v - l) / w * nw }
            else { if (h < 0.0001f) v else nt + (v - t) / h * nh }
        })
    }

    private fun insideSelection(sx: Float, sy: Float, b: Bitmap): Boolean {
        val s = selection ?: return false
        val px = (sx - tx) / scale
        val py = (sy - ty) / scale
        if (Annotator.distance(s, px, py, b.width, b.height) <= 20 * density / scale) return true
        return s.type != ShapeType.ARROW && Annotator.bounds(s, b.width, b.height).contains(px, py)
    }

    /** Dokunulan yerdeki işaret, yoksa -1. */
    private fun hit(sx: Float, sy: Float, b: Bitmap): Int {
        val px = (sx - tx) / scale
        val py = (sy - ty) / scale
        // Önce çizgisine en yakın olan (parmak kalın: 20 dp pay); eşitlikte üstteki kazanır
        val near = shapes.indices.reversed()
            .map { it to Annotator.distance(shapes[it], px, py, b.width, b.height) }
            .filter { it.second <= 20 * density / scale }
            .minByOrNull { it.second }
        if (near != null) return near.first
        // Çizgiye değmediyse dairenin/dikdörtgenin içi de sayılır; iç içeyse en küçüğü.
        // Metin aracında sayılmaz, yoksa dikdörtgenin içine yazı eklenemez.
        if (tool == ShapeType.TEXT) return -1
        return shapes.indices.reversed()
            .filter { shapes[it].type == ShapeType.RECT || shapes[it].type == ShapeType.ELLIPSE }
            .map { it to Annotator.bounds(shapes[it], b.width, b.height) }
            .filter { it.second.contains(px, py) }
            .minByOrNull { it.second.width() * it.second.height() }?.first ?: -1
    }

    private companion object {
        val BLUE = 0xFF2196F3.toInt()
        const val MIN = 0.01f // şekil ters dönmesin, yok olmasın
    }
}
