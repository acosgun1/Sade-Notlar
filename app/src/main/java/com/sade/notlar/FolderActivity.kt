package com.sade.notlar

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.LruCache
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Bir klasörün içi: solda resim sağda not olan liste, sürükleyerek sıralama, çekim, galeriden ekleme ve Excel'e aktarma. */
class FolderActivity : Activity() {
    private lateinit var store: Store
    private lateinit var folder: Folder
    private lateinit var listView: RecyclerView
    private lateinit var empty: TextView
    private val adapter = PhotoAdapter()
    private var dragging = false
    private var pendingShot: String? = null // kameranın yazacağı geçici dosya

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = Store(this)
        folder = store.load(intent.getStringExtra(FOLDER).orEmpty()) ?: run { finish(); return }
        // Kamera açıkken Android uygulamamızı bellekten atabilir; dönüşte hangi dosyayı beklediğimizi bilelim
        pendingShot = state?.getString(SHOT)
        actionBar?.setDisplayHomeAsUpEnabled(true)

        listView = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@FolderActivity.adapter
        }
        ItemTouchHelper(sorter).attachToRecyclerView(listView)
        empty = TextView(this).apply {
            text = "Fotoğraf çekin ya da galeriden ekleyin.\nEklediğiniz fotoğrafa dokununca işaretleme açılır."
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Ui.dimColor(context))
            val p = Ui.dp(context, 32)
            setPadding(p, p, p, p)
        }
        val pad = Ui.dp(this, 8)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(empty, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
            addView(listView, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
            addView(LinearLayout(context).apply {
                addView(Ui.button(context, "Fotoğraf çek") { shoot() }, Ui.lp(context, 0, Ui.WRAP, 1f))
                addView(Ui.button(context, "Galeriden ekle") { pick() }, Ui.lp(context, 0, Ui.WRAP, 1f))
            })
            addView(Ui.button(context, "Excel'e aktar", true) { exportDialog() }, Ui.lp(context, Ui.MATCH, Ui.WRAP))
        })
    }

    override fun onResume() {
        super.onResume()
        if (!isFinishing) reload()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString(SHOT, pendingShot)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }

    private fun reload() {
        if (dragging) return // sürükleme bitince yeniden çağrılır; ortasında liste değişirse satır elden kaçar
        folder = store.load(folder.id) ?: run { finish(); return }
        title = folder.name
        empty.visibility = if (folder.photos.isEmpty()) View.VISIBLE else View.GONE
        listView.visibility = if (folder.photos.isEmpty()) View.GONE else View.VISIBLE
        adapter.notifyDataSetChanged()
    }

    // ---- Fotoğraf ekleme ----

    /** Telefonun kendi kamerası: HDR, yakınlaştırma, flaş... hepsi hazır ve izin gerekmez. */
    private fun shoot() {
        val file = File(File(cacheDir, "camera").apply { mkdirs() }, "${Store.newId()}.jpg")
        val uri = FileProvider.getUriForFile(this, MainActivity.AUTHORITY, file)
        val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri("", uri)
        try {
            pendingShot = file.path
            startActivityForResult(i, REQ_CAMERA)
        } catch (e: ActivityNotFoundException) {
            Ui.toast(this, "Kamera uygulaması bulunamadı")
        }
    }

    private fun pick() {
        val i = Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        try {
            startActivityForResult(Intent.createChooser(i, "Fotoğrafları seçin"), REQ_GALLERY)
        } catch (e: ActivityNotFoundException) {
            Ui.toast(this, "Galeri uygulaması bulunamadı")
        }
    }

    override fun onActivityResult(req: Int, result: Int, data: Intent?) {
        super.onActivityResult(req, result, data)
        if (req == REQ_CAMERA) {
            val f = pendingShot?.let { File(it) }
            pendingShot = null
            if (f == null) return
            if (result == RESULT_OK && f.length() > 0) {
                add(listOf(Uri.fromFile(f))) { f.delete() }
                shoot() // Seri çekim: kamera yeniden açılır, geri tuşuyla çıkınca durur
            } else f.delete()
        } else if (req == REQ_GALLERY && result == RESULT_OK && data != null) {
            val clip = data.clipData // çoklu seçim clipData ile, tekli seçim data ile gelir
            add(if (clip != null) List(clip.itemCount) { clip.getItemAt(it).uri } else listOfNotNull(data.data))
        }
    }

    private fun add(uris: List<Uri>, after: () -> Unit = {}) {
        val id = folder.id
        if (uris.size > 1) Ui.toast(this, "${uris.size} fotoğraf ekleniyor")
        Ui.background {
            val failed = uris.count { !store.importPhoto(id, it) }
            after()
            Ui.main {
                if (failed > 0) Ui.toast(applicationContext, "$failed fotoğraf eklenemedi. Depolama alanı dolu ya da dosya bozuk olabilir.")
                if (!isDestroyed) reload()
            }
        }
    }

    private fun photoMenu(p: Photo) {
        val items = arrayOf("Aç ve işaretle", "Notu düzenle", "Sil")
        AlertDialog.Builder(this).setItems(items) { _, which ->
            when (which) {
                0 -> openPhoto(p)
                1 -> editNote(p)
                else -> Ui.confirm(this, "Fotoğraf silinsin mi?", "Notu ve işaretleriyle birlikte klasörden kalıcı olarak silinir.", "Sil") {
                    store.deletePhoto(folder.id, p)
                    reload()
                }
            }
        }.show()
    }

    private fun openPhoto(p: Photo) = startActivity(
        Intent(this, EditorActivity::class.java).putExtra(FOLDER, folder.id).putExtra(EditorActivity.PHOTO, p.id)
    )

    private fun editNote(p: Photo) =
        Ui.ask(this, "Not", "Bu fotoğrafın notu", "Kaydet", multiline = true, initial = p.note, allowEmpty = true) { t ->
            store.updatePhoto(folder.id, p.id) { it.copy(note = t) }
            reload()
        }

    // ---- Sürükleyerek sıralama ----

    /** Uzun basışı ve kaydırmayı RecyclerView'ın kendi yardımcısı algılar; biz yalnızca sırayı değiştiririz. */
    private val sorter = object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
        override fun onMove(rv: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder): Boolean {
            val from = a.bindingAdapterPosition
            val to = b.bindingAdapterPosition
            if (from < 0 || to < 0) return false
            folder = folder.copy(photos = folder.photos.toMutableList().apply { add(to, removeAt(from)) })
            adapter.notifyItemMoved(from, to)
            return true
        }

        override fun onSwiped(h: RecyclerView.ViewHolder, direction: Int) = Unit // yana kaydırma kapalı

        override fun onSelectedChanged(h: RecyclerView.ViewHolder?, state: Int) {
            super.onSelectedChanged(h, state)
            if (state == ItemTouchHelper.ACTION_STATE_DRAG) {
                dragging = true
                h?.itemView?.alpha = 0.8f
            }
        }

        // Parmak kalkınca: sırayı bir kez kaydet
        override fun clearView(rv: RecyclerView, h: RecyclerView.ViewHolder) {
            super.clearView(rv, h)
            h.itemView.alpha = 1f
            dragging = false
            val order = folder.photos.map { it.id }
            store.update(folder.id) { f ->
                // Bu arada eklenen fotoğraf listede yoktur (-1); sona kalsın
                f.copy(photos = f.photos.sortedBy { p -> order.indexOf(p.id).let { if (it < 0) Int.MAX_VALUE else it } })
            }
            rv.post { if (!isDestroyed) reload() } // numaralar yenilensin
        }
    }

    // ---- Excel'e aktarma ----

    private fun exportDialog() {
        if (folder.photos.isEmpty()) { Ui.toast(this, "Önce fotoğraf ekleyin"); return }
        val prefs = getSharedPreferences("export", MODE_PRIVATE) // son seçimler hatırlansın
        val pad = Ui.dp(this, 20)

        val group = RadioGroup(this)
        Quality.values().forEach { q ->
            group.addView(RadioButton(this).apply { id = q.ordinal + 1; text = q.label; minHeight = Ui.dp(context, 44) })
        }
        group.check(prefs.getInt("quality", Quality.BALANCED.ordinal) + 1)

        fun check(label: String, key: String) = CheckBox(this).apply {
            text = label
            isChecked = prefs.getBoolean(key, false)
            minHeight = Ui.dp(context, 48)
        }
        val originals = check("Asıl resimleri yan sütuna ekle", "originals")
        val zip = check("Asılları ayrıca ZIP olarak hazırla (hiç dokunulmadan)", "zip")
        val inCell = check("Gerçek hücre içi resim (yalnızca Excel 365 / 2024)", "inCell")

        val estimate = TextView(this).apply { setPadding(0, Ui.dp(context, 8), 0, 0); setTextColor(Ui.dimColor(context)) }
        fun quality() = Quality.values()[(group.checkedRadioButtonId - 1).coerceAtLeast(0)]
        fun updateEstimate() {
            estimate.text = "${folder.photos.size} fotoğraf, Excel dosyası en fazla yaklaşık " +
                Ui.size(Exporter.estimate(store, folder, quality(), originals.isChecked))
        }
        group.setOnCheckedChangeListener { _, _ -> updateEstimate() }
        originals.setOnCheckedChangeListener { _, _ -> updateEstimate() }
        updateEstimate()

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, Ui.dp(context, 8), pad, 0)
            addView(TextView(context).apply { text = "Resim boyutu"; setTextColor(Ui.dimColor(context)) })
            listOf(group, originals, zip, inCell, estimate).forEach { addView(it) }
        }
        AlertDialog.Builder(this).setTitle("Excel'e aktar")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Aktar") { _, _ ->
                prefs.edit().putInt("quality", quality().ordinal).putBoolean("originals", originals.isChecked)
                    .putBoolean("zip", zip.isChecked).putBoolean("inCell", inCell.isChecked).apply()
                export(ExportOptions(quality(), originals.isChecked, inCell.isChecked, zip.isChecked))
            }
            .setNegativeButton("Vazgeç", null).show()
    }

    private fun export(opt: ExportOptions) {
        val total = folder.photos.size
        val id = folder.id
        val dialog = AlertDialog.Builder(this).setTitle("Hazırlanıyor").setMessage("0 / $total").setCancelable(false).show()
        Ui.background {
            // Throwable: bellek yetmezse OutOfMemoryError gelir, o Exception değildir
            val result = runCatching {
                val fresh = store.load(id) ?: error("Klasör bulunamadı") // sıradaki eklemeler bittikten sonraki hâli
                Exporter(store).export(fresh, opt) { n -> Ui.main { if (!isDestroyed) dialog.setMessage("$n / ${fresh.photos.size}") } }
            }
            Ui.main {
                if (isDestroyed) return@main
                dialog.dismiss()
                result.onSuccess {
                    startActivity(
                        Intent(this, MainActivity::class.java).putExtra(MainActivity.FILES, true)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    )
                }.onFailure { e ->
                    val why = if (e is OutOfMemoryError) "Bellek yetmedi. Daha küçük bir resim boyutu seçin." else e.message ?: e.toString()
                    AlertDialog.Builder(this).setTitle("Aktarılamadı").setMessage(why).setPositiveButton("Tamam", null).show()
                }
            }
        }
    }

    // ---- Liste ----

    private class Row(
        root: LinearLayout, val image: ImageView, val title: TextView, val note: TextView, val more: ImageButton,
    ) : RecyclerView.ViewHolder(root)

    private inner class PhotoAdapter : RecyclerView.Adapter<Row>() {
        private val date = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US)

        override fun getItemCount() = if (::folder.isInitialized) folder.photos.size else 0

        /** Satırın iskeleti. Ekrana sığan kadar üretilir, kaydırdıkça yeniden kullanılır. */
        override fun onCreateViewHolder(parent: ViewGroup, type: Int): Row {
            val c = this@FolderActivity
            val image = ImageView(c).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = Ui.rounded(c, 0x22808080, 8)
                clipToOutline = true
            }
            val title = TextView(c).apply { textSize = 13f; setTextColor(Ui.dimColor(c)) }
            val note = TextView(c).apply {
                textSize = 16f
                maxLines = 5
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val more = ImageButton(c).apply {
                setImageResource(R.drawable.ic_more)
                background = null
                contentDescription = "Seçenekler"
            }
            val root = LinearLayout(c).apply {
                gravity = Gravity.TOP
                background = Ui.rounded(c, Ui.cardColor(c))
                val p = Ui.dp(c, 8)
                setPadding(p, p, 0, p)
                addView(image, LinearLayout.LayoutParams(Ui.dp(c, 120), Ui.dp(c, 120)))
                addView(LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(Ui.dp(c, 12), 0, 0, 0)
                    addView(title)
                    addView(note)
                }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
                addView(more, LinearLayout.LayoutParams(Ui.dp(c, 48), Ui.dp(c, 48)))
                layoutParams = RecyclerView.LayoutParams(Ui.MATCH, Ui.WRAP).apply { Ui.dp(c, 4).let { setMargins(it, it, it, it) } }
            }
            return Row(root, image, title, note, more)
        }

        override fun onBindViewHolder(h: Row, i: Int) {
            val p = folder.photos[i]
            h.title.text = "${i + 1}. ${date.format(Date(p.takenAt))}"
            h.note.text = p.note.ifBlank { "Not eklenmemiş" }
            h.note.setTextColor(if (p.note.isBlank()) Ui.dimColor(this@FolderActivity) else Ui.textColor(this@FolderActivity))
            h.itemView.setOnClickListener { openPhoto(p) }
            h.more.setOnClickListener { photoMenu(p) }
            h.image.contentDescription = "Fotoğraf ${i + 1}"
            thumbnail(h.image, p)
        }

        private fun thumbnail(image: ImageView, p: Photo) {
            val key = "${p.id}/${p.shapes.hashCode()}" // işaretler değişince küçük resim de yenilenir
            image.tag = key
            val cached = CACHE.get(key)
            image.setImageBitmap(cached)
            if (cached != null) return
            val file = store.photoFile(folder.id, p)
            Ui.thumb {
                val b = runCatching { Images.decode(file, 400)?.let { Annotator.render(it, p.copy(burnNote = false)) } }.getOrNull()
                if (b != null) Ui.main {
                    CACHE.put(key, b)
                    // Satır bu arada başka fotoğrafa verilmiş olabilir
                    if (image.tag == key) image.setImageBitmap(b)
                }
            }
        }
    }

    companion object {
        const val FOLDER = "folder"
        private const val SHOT = "shot"
        private const val REQ_CAMERA = 1
        private const val REQ_GALLERY = 2
        private val CACHE = object : LruCache<String, Bitmap>(24 * 1024 * 1024) { // 24 MB küçük resim belleği
            override fun sizeOf(key: String, value: Bitmap) = value.byteCount
        }
    }
}
