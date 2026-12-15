package com.sade.notlar

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ana ekran: "Klasörler" ve "Dosyalar" (hazırlanan Excel'ler) sekmeleri. */
class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var list: LinearLayout
    private lateinit var tabFolders: TextView
    private lateinit var tabFiles: TextView
    private lateinit var newFolder: TextView
    private var showFiles = false
    private val date = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = Store(this)
        showFiles = state?.getBoolean(FILES) ?: intent.getBooleanExtra(FILES, false)

        tabFolders = Ui.button(this, "Klasörler") { showFiles = false; refresh() }
        tabFiles = Ui.button(this, "Dosyalar") { showFiles = true; refresh() }
        newFolder = Ui.button(this, "Yeni klasör", true) {
            Ui.ask(this, "Yeni klasör", "Örn. Mutfak tadilatı", "Oluştur") { openFolder(store.create(it).id) }
        }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val pad = Ui.dp(this, 8)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(LinearLayout(context).apply {
                addView(tabFolders, Ui.lp(context, 0, Ui.WRAP, 1f))
                addView(tabFiles, Ui.lp(context, 0, Ui.WRAP, 1f))
            })
            addView(ScrollView(context).apply { addView(list) }, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
            addView(newFolder, Ui.lp(context, Ui.MATCH, Ui.WRAP))
        })
    }

    // Aktarma bitince FolderActivity bizi "Dosyalar" açık olacak şekilde çağırır
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        showFiles = intent.getBooleanExtra(FILES, showFiles)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean(FILES, showFiles)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        Ui.paint(tabFolders, !showFiles)
        Ui.paint(tabFiles, showFiles)
        newFolder.visibility = if (showFiles) View.GONE else View.VISIBLE
        list.removeAllViews()
        if (showFiles) files() else folders()
    }

    // ---- Klasörler ----

    private fun folders() {
        val all = store.list()
        if (all.isEmpty()) empty("Henüz klasör yok. Her konu için bir klasör açıp fotoğrafları içine ekleyin.")
        for (f in all) {
            val card = card(f.name, "${f.photos.size} fotoğraf, ${date.format(Date(f.createdAt))}")
            card.setOnClickListener { openFolder(f.id) }
            card.setOnLongClickListener {
                AlertDialog.Builder(this).setTitle(f.name)
                    .setItems(arrayOf("Yeniden adlandır", "Sil")) { _, which ->
                        if (which == 0) Ui.ask(this, "Yeniden adlandır", "Klasör adı", "Kaydet", initial = f.name) { name ->
                            store.update(f.id) { it.copy(name = name) }
                            refresh()
                        } else Ui.confirm(
                            this, "Klasör silinsin mi?",
                            "\"${f.name}\" ve içindeki ${f.photos.size} fotoğraf uygulamadan kalıcı olarak silinir. Galerideki fotoğraflarınız ve hazırlanmış Excel dosyaları kalır.", "Sil"
                        ) { store.delete(f.id); refresh() }
                    }.show()
                true
            }
        }
    }

    private fun openFolder(id: String) =
        startActivity(Intent(this, FolderActivity::class.java).putExtra(FolderActivity.FOLDER, id))

    // ---- Dosyalar ----

    private fun files() {
        val all = store.exports.listFiles { f -> f.extension in TYPES }.orEmpty()
            .sortedWith(compareByDescending<File> { it.lastModified() }.thenBy { it.extension }) // aynı anda bitenlerde xlsx önce
        if (all.isEmpty()) empty("Hazırlanmış dosya yok. Bir klasörü açıp \"Excel'e aktar\" deyin, dosya burada görünür.")
        for (f in all) {
            val card = card(f.name, "${Ui.size(f.length())}, ${date.format(Date(f.lastModified()))}")
            card.addView(LinearLayout(this).apply {
                addView(Ui.button(context, "Paylaş", true) { share(f) }, Ui.lp(context, 0, Ui.WRAP, 1f))
                addView(Ui.button(context, "Aç") { open(f) }, Ui.lp(context, 0, Ui.WRAP, 1f))
                addView(Ui.button(context, "Diğer") { more(f) }, Ui.lp(context, 0, Ui.WRAP, 1f))
            })
        }
    }

    private fun uri(f: File) = FileProvider.getUriForFile(this, AUTHORITY, f)

    /** Android'in paylaş menüsü: WhatsApp, e-posta, Drive... Hepsi bu tek Intent ile gelir. */
    private fun share(f: File) {
        val uri = uri(f)
        val send = Intent(Intent.ACTION_SEND)
            .setType(TYPES[f.extension])
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, f.nameWithoutExtension)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) // alıcı uygulama yalnızca bu dosyayı okuyabilir
        send.clipData = ClipData.newRawUri(f.name, uri)
        startActivity(Intent.createChooser(send, "Paylaş"))
    }

    private fun open(f: File) {
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri(f), TYPES[f.extension])
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (e: ActivityNotFoundException) {
            Ui.toast(this, "Bu dosyayı açacak bir uygulama yok")
        }
    }

    private fun more(f: File) {
        AlertDialog.Builder(this).setTitle(f.name)
            .setItems(arrayOf("İndirilenler'e kaydet", "Sil")) { _, which ->
                if (which == 0) saveToDownloads(f)
                else Ui.confirm(this, "Dosya silinsin mi?", "${f.name} kalıcı olarak silinir. Klasör ve fotoğraflar kalır.", "Sil") {
                    f.delete()
                    refresh()
                }
            }.show()
    }

    /** Android 10+ MediaStore ile İndirilenler'e yazmak izin gerektirmez. */
    private fun saveToDownloads(f: File) {
        val resolver = applicationContext.contentResolver
        Ui.background {
            val ok = runCatching {
                val v = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, TYPES[f.extension])
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Sade Notlar")
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                try {
                    resolver.openOutputStream(uri)!!.use { out -> f.inputStream().use { it.copyTo(out) } }
                } catch (e: Exception) {
                    resolver.delete(uri, null, null) // yarım dosya bırakma
                    throw e
                }
            }.isSuccess
            Ui.main { Ui.toast(applicationContext, if (ok) "İndirilenler/Sade Notlar içine kaydedildi" else "Kaydedilemedi") }
        }
    }

    // ---- Ortak ----

    private fun card(title: String, sub: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.rounded(context, Ui.cardColor(context))
        val p = Ui.dp(context, 12)
        setPadding(p, p, p, p)
        addView(TextView(context).apply { text = title; textSize = 17f; setTextColor(Ui.textColor(context)) })
        addView(TextView(context).apply { text = sub; textSize = 14f; setTextColor(Ui.dimColor(context)) })
        list.addView(this, Ui.lp(context, Ui.MATCH, Ui.WRAP))
    }

    private fun empty(message: String) = list.addView(TextView(this).apply {
        text = message
        textSize = 16f
        gravity = Gravity.CENTER
        setTextColor(Ui.dimColor(context))
        val p = Ui.dp(context, 32)
        setPadding(p, p, p, p)
    })

    companion object {
        const val FILES = "files"
        const val AUTHORITY = "com.sade.notlar.files" // AndroidManifest.xml ile aynı olmalı
        private val TYPES = mapOf(
            "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "zip" to "application/zip",
        )
    }
}
