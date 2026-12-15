package com.sade.denetim

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Tek fotoğrafı işaretleme ve not yazma ekranı.
 * "Kaydet" düğmesi yok: ekrandan çıkarken ve fotoğraf değiştirirken kendiliğinden kaydeder.
 */
class EditorActivity : Activity() {
    private lateinit var store: Store
    private lateinit var folderId: String
    private var photoId = ""
    private var loaded = false // resim açılmadan kaydedersek işaretleri boş listeyle ezeriz

    private lateinit var canvas: AnnotateView
    private lateinit var note: EditText
    private lateinit var burn: CheckBox
    private lateinit var body: LinearLayout
    private lateinit var panel: LinearLayout
    private val toolButtons = ArrayList<Pair<ShapeType?, TextView>>()
    private val colorButtons = ArrayList<Pair<Int, View>>()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = Store(this)
        folderId = intent.getStringExtra(FolderActivity.FOLDER).orEmpty()
        photoId = state?.getString(PHOTO) ?: intent.getStringExtra(PHOTO).orEmpty()
        actionBar?.setDisplayHomeAsUpEnabled(true)

        canvas = AnnotateView(this)
        canvas.onTextRequested = { x, y ->
            Ui.ask(this, "Resim üzerine yazı", "Örn. Çatlak", "Ekle", multiline = true) { canvas.addText(x, y, it) }
        }
        note = EditText(this).apply {
            hint = "Not (Excel'de ayrı hücreye yazılır)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP
        }
        burn = CheckBox(this).apply { text = "Notu resmin altına da yaz"; minHeight = Ui.dp(context, 48) }

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(note, Ui.lp(context, Ui.MATCH, Ui.WRAP))
            addView(burn, Ui.lp(context, Ui.MATCH, Ui.WRAP, m = 0))
            addView(LinearLayout(context).apply {
                addView(Ui.button(context, "Önceki") { go(-1) }, Ui.lp(context, 0, Ui.WRAP, 1f))
                addView(Ui.button(context, "Sonraki") { go(1) }, Ui.lp(context, 0, Ui.WRAP, 1f))
            })
        }
        body = LinearLayout(this)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(tools())
            addView(body, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        })
        arrange()
        selectTool(ShapeType.ARROW)
        selectColor(COLORS[0])
        open()
    }

    /** Dikeyde panel altta, yatayda sağda durur; yatay ekranda fotoğrafa yer kalsın. */
    private fun arrange() {
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        body.removeAllViews()
        body.orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        body.addView(canvas, if (land) LinearLayout.LayoutParams(0, Ui.MATCH, 1f) else LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        body.addView(panel, LinearLayout.LayoutParams(if (land) Ui.dp(this, 280) else Ui.MATCH, Ui.WRAP))
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        arrange()
    }

    private fun tools(): View {
        val row = LinearLayout(this)
        fun tool(label: String, type: ShapeType?) {
            val b = Ui.button(this, label) { selectTool(type) }
            toolButtons += type to b
            row.addView(b, Ui.lp(this, Ui.WRAP, Ui.WRAP, m = 3))
        }
        tool("Ok", ShapeType.ARROW)
        tool("Daire", ShapeType.ELLIPSE)
        tool("Dikdörtgen", ShapeType.RECT)
        tool("Serbest", ShapeType.FREE)
        tool("Yazı", ShapeType.TEXT)
        tool("Seç/Taşı", null)

        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        for ((i, c) in COLORS.withIndex()) {
            val v = View(this).apply {
                contentDescription = COLOR_NAMES[i]
                setOnClickListener { selectColor(c) }
            }
            colorButtons += c to v
            actions.addView(v, Ui.lp(this, Ui.dp(this, 40), Ui.dp(this, 40), m = 4))
        }
        actions.addView(Ui.button(this, "Geri al") { canvas.undo() }, Ui.lp(this, Ui.WRAP, Ui.WRAP, m = 3))
        actions.addView(Ui.button(this, "Sil") {
            if (!canvas.deleteSelected()) Ui.toast(this, "Önce \"Seç/Taşı\" ile bir işarete dokunun")
        }, Ui.lp(this, Ui.WRAP, Ui.WRAP, m = 3))

        fun scroll(v: View) = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(v) }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(scroll(row))
            addView(scroll(actions))
        }
    }

    private fun selectTool(t: ShapeType?) {
        canvas.tool = t
        toolButtons.forEach { (type, b) -> Ui.paint(b, type == t) }
    }

    private fun selectColor(c: Int) {
        canvas.color = c
        colorButtons.forEach { (color, v) ->
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                val on = color == c
                setStroke(Ui.dp(this@EditorActivity, if (on) 4 else 1), if (on) Ui.textColor(this@EditorActivity) else Color.GRAY)
            }
            v.isSelected = color == c
        }
    }

    // ---- Açma / kaydetme ----

    private fun open() {
        val f = store.load(folderId)
        val i = f?.photos?.indexOfFirst { it.id == photoId } ?: -1
        if (f == null || i < 0) { finish(); return }
        val p = f.photos[i]
        title = "Fotoğraf ${i + 1} / ${f.photos.size}"
        loaded = false
        canvas.setPhoto(null, emptyList())
        note.setText(p.note)
        burn.isChecked = p.burnNote
        val file = store.photoFile(folderId, p)
        Ui.thumb {
            val b = runCatching { Images.decode(file, 2048) }.getOrNull()
            Ui.main {
                if (isDestroyed || photoId != p.id) return@main // bu arada başka fotoğrafa geçildi
                if (b == null) Ui.toast(this, "Fotoğraf açılamadı")
                else { canvas.setPhoto(b, p.shapes); loaded = true }
            }
        }
    }

    private fun save() {
        val shapes = if (loaded) canvas.shapes else null
        val text = note.text.toString().trim()
        val b = burn.isChecked
        // Depolama doluysa yazma hata verir; uygulama çökmesin, kullanıcı bilsin
        runCatching { store.updatePhoto(folderId, photoId) { it.copy(note = text, burnNote = b, shapes = shapes ?: it.shapes) } }
            .onFailure { Ui.toast(this, "Kaydedilemedi. Depolama alanı dolu olabilir.") }
    }

    private fun go(step: Int) {
        save()
        val photos = store.load(folderId)?.photos ?: return
        val next = photos.getOrNull(photos.indexOfFirst { it.id == photoId } + step)
        if (next == null) { Ui.toast(this, if (step > 0) "Son fotoğraf" else "İlk fotoğraf"); return }
        photoId = next.id
        open()
    }

    override fun onPause() {
        super.onPause()
        save()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString(PHOTO, photoId)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }

    companion object {
        const val PHOTO = "photo"
        private val COLORS = intArrayOf(0xFFE5352B.toInt(), 0xFFFFC400.toInt(), 0xFF1E88E5.toInt(), 0xFF2EAD4B.toInt(), Color.WHITE, Color.BLACK)
        private val COLOR_NAMES = arrayOf("Kırmızı", "Sarı", "Mavi", "Yeşil", "Beyaz", "Siyah")
    }
}
