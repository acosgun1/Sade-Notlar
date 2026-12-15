package com.sade.notlar

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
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
    private lateinit var panel: FrameLayout
    private lateinit var notePanel: LinearLayout
    private lateinit var selectPanel: LinearLayout

    // Metin kutusu seçenekleri
    private lateinit var textOptions: LinearLayout
    private lateinit var editText: TextView
    private lateinit var frame: CheckBox
    private lateinit var clear: SeekBar
    private lateinit var clearLabel: TextView
    private val backButtons = ArrayList<Pair<Int?, TextView>>()
    private var refreshing = false // kutuları biz doldururken dinleyicileri sustur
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
            Ui.ask(this, "Metin kutusu", "Resmin üzerine yazılacak metin", "Ekle", multiline = true) { canvas.addText(x, y, it) }
        }
        canvas.onTextEdit = { editText() }
        canvas.onChanged = { refreshSelection() }
        note = EditText(this).apply {
            hint = "Not (Excel'de ayrı hücreye yazılır)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP
        }
        burn = CheckBox(this).apply { text = "Notu aktarılan resmin altına da yaz"; minHeight = Ui.dp(context, 48) }

        notePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(note, Ui.lp(context, Ui.MATCH, Ui.WRAP))
            addView(burn, Ui.lp(context, Ui.MATCH, Ui.WRAP, m = 0))
            addView(LinearLayout(context).apply {
                addView(Ui.button(context, "Önceki") { go(-1) }, Ui.lp(context, 0, Ui.WRAP, 1f))
                addView(Ui.button(context, "Sonraki") { go(1) }, Ui.lp(context, 0, Ui.WRAP, 1f))
            })
        }
        selectPanel = selectionPanel()
        // İki panel üst üste durur, biri görünür. GONE yerine INVISIBLE: yükseklik sabit kalır,
        // seçim yapınca fotoğraf zıplamaz.
        panel = FrameLayout(this).apply { addView(notePanel); addView(selectPanel) }
        body = LinearLayout(this)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(tools())
            addView(body, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        })
        arrange()
        selectTool(ShapeType.ARROW)
        canvas.color = COLORS[0]
        refreshSelection()
        open()
    }

    /** Dikeyde panel altta, yatayda sağda durur; yatay ekranda fotoğrafa yer kalsın. */
    private fun arrange() {
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        body.removeAllViews()
        body.orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        body.addView(canvas, if (land) LinearLayout.LayoutParams(0, Ui.MATCH, 1f) else LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
(panel.parent as? ScrollView)?.removeView(panel)
        val scroll = ScrollView(this).apply { addView(panel) }
        body.addView(scroll, if (land) LinearLayout.LayoutParams(Ui.dp(this, 300), Ui.MATCH) else LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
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
        tool("Metin kutusu", ShapeType.TEXT)
        tool("Seç", null)

        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        for ((i, c) in COLORS.withIndex()) {
            val v = View(this).apply {
                contentDescription = COLOR_NAMES[i]
                setOnClickListener {
                    canvas.color = c
                    canvas.editSelection { it.copy(color = c) } // seçili işaret varsa onu da boyar
                    paintColors(c)
                }
            }
            colorButtons += c to v
            actions.addView(v, Ui.lp(this, Ui.dp(this, 40), Ui.dp(this, 40), m = 4))
        }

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

    private fun paintColors(c: Int) {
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

    // ---- Seçili işaretin ayarları ----

    private fun selectionPanel() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val c = context
        textOptions = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            frame = CheckBox(c).apply {
                text = "Çerçeve"
                minHeight = Ui.dp(c, 44)
                setOnCheckedChangeListener { _, on -> if (!refreshing) canvas.editSelection { it.copy(frame = on) } }
            }
            editText = Ui.button(c, "Yazıyı değiştir") { editText() }
            addView(LinearLayout(c).apply {
                addView(editText, Ui.lp(c, 0, Ui.WRAP, 1f))
                addView(frame, Ui.lp(c, 0, Ui.WRAP, 1f))
            })
            val backs = LinearLayout(c).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(c).apply { text = "Arka plan"; setTextColor(Ui.textColor(c)) }, Ui.lp(c, Ui.WRAP, Ui.WRAP, m = 6))
            }
            for (color in listOf<Int?>(null) + BACKS.toList()) {
                val b = TextView(c).apply {
                    gravity = Gravity.CENTER
                    text = if (color == null) "Yok" else ""
                    setTextColor(Ui.textColor(c))
                    contentDescription = if (color == null) "Arka plan yok" else "Arka plan ${COLOR_NAMES[COLORS.indexOf(color)]}"
                    setOnClickListener { canvas.editSelection { it.copy(background = color) } }
                }
                backButtons += color to b
                backs.addView(b, Ui.lp(c, Ui.dp(c, if (color == null) 52 else 38), Ui.dp(c, 38), m = 3))
            }
            addView(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(backs) })
            clearLabel = TextView(c).apply { setTextColor(Ui.textColor(c)) }
            clear = SeekBar(c).apply {
                max = 100
                contentDescription = "Arka plan saydamlığı"
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    private var old: List<Shape>? = null
                    override fun onStartTrackingTouch(s: SeekBar) { old = canvas.shapes }
                    override fun onProgressChanged(s: SeekBar, v: Int, user: Boolean) {
                        // Sürüklerken her yüzde ayrı "geri al" adımı olmasın
                        if (user) canvas.editSelection(remember = old == null) { it.copy(transparency = v) }
                    }
                    override fun onStopTrackingTouch(s: SeekBar) { old?.let { canvas.commitFrom(it) }; old = null }
                })
            }
            addView(LinearLayout(c).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(clearLabel, Ui.lp(c, Ui.dp(c, 120), Ui.WRAP, m = 6))
                addView(clear, LinearLayout.LayoutParams(0, Ui.dp(c, 40), 1f))
            })
        }
        addView(textOptions)
        addView(LinearLayout(c).apply {
            addView(Ui.button(c, "Sil") { canvas.deleteSelection() }, Ui.lp(c, 0, Ui.WRAP, 1f))
            addView(Ui.button(c, "Tamam", true) { canvas.clearSelection() }, Ui.lp(c, 0, Ui.WRAP, 1f))
        })
    }

    private fun editText() {
        val s = canvas.selection ?: return
        Ui.ask(this, "Metin kutusu", "Metin", "Kaydet", multiline = true, initial = s.text) { t ->
            canvas.editSelection { it.copy(text = t) }
        }
    }

    /** Seçim ya da geçmiş değişti: paneli, renkleri ve geri al düğmelerini güncelle. */
    private fun refreshSelection() {
        val s = canvas.selection
        notePanel.visibility = if (s == null) View.VISIBLE else View.INVISIBLE
        selectPanel.visibility = if (s == null) View.INVISIBLE else View.VISIBLE
        paintColors(s?.color ?: canvas.color)
        textOptions.visibility = if (s?.type == ShapeType.TEXT) View.VISIBLE else View.GONE
        if (s?.type == ShapeType.TEXT) {
            refreshing = true
            frame.isChecked = s.frame
            clear.progress = s.transparency
            clear.isEnabled = s.background != null
            clearLabel.text = "Saydamlık %${s.transparency}"
            for ((color, b) in backButtons) {
                val on = color == s.background
                b.background = Ui.rounded(this, color ?: Ui.cardColor(this), 8).apply {
                    setStroke(Ui.dp(this@EditorActivity, if (on) 3 else 1), if (on) 0xFF2196F3.toInt() else Color.GRAY)
                }
                b.isSelected = on
            }
            refreshing = false
        }
        invalidateOptionsMenu()
    }

    // ---- Geri al / yinele (üst çubukta) ----

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, UNDO, 0, "Geri al").setIcon(R.drawable.ic_undo).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        menu.add(0, REDO, 1, "Yinele").setIcon(R.drawable.ic_redo).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        for ((id, on) in listOf(UNDO to canvas.canUndo, REDO to canvas.canRedo)) {
            menu.findItem(id).apply { isEnabled = on; icon?.mutate()?.alpha = if (on) 255 else 80 }
        }
        return true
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
        when (item.itemId) {
            android.R.id.home -> finish()
            UNDO -> canvas.undo()
            REDO -> canvas.redo()
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    companion object {
        const val PHOTO = "photo"
        private const val UNDO = 1
        private const val REDO = 2
        private val COLORS = intArrayOf(0xFFE5352B.toInt(), 0xFFFFC400.toInt(), 0xFF1E88E5.toInt(), 0xFF2EAD4B.toInt(), Color.WHITE, Color.BLACK)
        private val BACKS = intArrayOf(Color.WHITE, Color.BLACK, 0xFFFFC400.toInt(), 0xFFE5352B.toInt(), 0xFF1E88E5.toInt(), 0xFF2EAD4B.toInt())
        private val COLOR_NAMES = arrayOf("Kırmızı", "Sarı", "Mavi", "Yeşil", "Beyaz", "Siyah")
    }
}
