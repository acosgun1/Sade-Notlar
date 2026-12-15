package com.sade.denetim

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Kalıcı kayıt. Veritabanı yerine düz dosya kullanıyoruz:
 *
 *   files/folders/<klasör id>/folder.json   ad, notlar, işaretler
 *   files/folders/<klasör id>/<id>.jpg      asıl fotoğraflar (galeriden KOPYALANIR)
 *   files/exports/                          hazırlanan .xlsx ve .zip dosyaları
 *
 * Bu alan uygulamaya özeldir: başka uygulama göremez, uygulama silinince o da silinir.
 */
class Store(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.filesDir, "folders").apply { mkdirs() }
    val exports = File(app.filesDir, "exports").apply { mkdirs() }

    private fun dir(folderId: String) = File(root, folderId)
    fun photoFile(folderId: String, photo: Photo) = File(dir(folderId), photo.file)

    fun list(): List<Folder> = synchronized(LOCK) {
        root.listFiles().orEmpty().mapNotNull { load(it.name) }.sortedByDescending { it.createdAt }
    }

    fun load(id: String): Folder? = synchronized(LOCK) {
        runCatching { Folder.fromJson(JSONObject(File(dir(id), JSON).readText())) }.getOrNull()
    }

    fun create(name: String): Folder = synchronized(LOCK) {
        val f = Folder(newId(), name, System.currentTimeMillis())
        dir(f.id).mkdirs()
        save(f)
        f
    }

    fun delete(id: String) = synchronized(LOCK) { dir(id).deleteRecursively() }

    /**
     * Oku-değiştir-yaz işlemini tek kilit altında yapar. Arka planda fotoğraf eklenirken
     * not yazılırsa biri diğerinin kaydını ezmesin diye TÜM değişiklikler buradan geçmeli.
     */
    fun update(id: String, change: (Folder) -> Folder): Folder? = synchronized(LOCK) {
        val old = load(id) ?: return null
        change(old).also { if (it != old) save(it) }
    }

    fun updatePhoto(folderId: String, photoId: String, change: (Photo) -> Photo) =
        update(folderId) { f -> f.copy(photos = f.photos.map { if (it.id == photoId) change(it) else it }) }

    fun deletePhoto(folderId: String, photo: Photo) {
        update(folderId) { f -> f.copy(photos = f.photos.filter { it.id != photo.id }) }
        photoFile(folderId, photo).delete()
    }

    /** Galeri ya da kameradan gelen resmi klasöre kopyalar. Resim değilse false. Arka planda çağırın. */
    fun importPhoto(folderId: String, uri: Uri): Boolean {
        val id = newId()
        val ext = when (app.contentResolver.getType(uri)) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/heic", "image/heif" -> "heic"
            else -> "jpg"
        }
        val target = File(dir(folderId), "$id.$ext")
        try {
            val input = app.contentResolver.openInputStream(uri) ?: return false
            input.use { i -> target.outputStream().use { i.copyTo(it) } }
            // Yalnızca boyutu okuyup gerçekten resim mi diye bakıyoruz
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(target.path, o)
            if (o.outWidth > 0) {
                val photo = Photo(id, target.name, Images.takenAt(target) ?: System.currentTimeMillis())
                if (update(folderId) { it.copy(photos = it.photos + photo) } != null) return true
            }
        } catch (e: Exception) {
            // Aşağıda yarım dosyayı silip false dönüyoruz
        }
        target.delete()
        return false
    }

    /** Önce geçici dosyaya yazıp sonra adını değiştirir: telefon o an kapansa bile eski kayıt bozulmaz. */
    private fun save(f: Folder) {
        val tmp = File(dir(f.id), "$JSON.tmp")
        tmp.writeText(f.toJson().toString())
        if (!tmp.renameTo(File(dir(f.id), JSON))) throw java.io.IOException("Kayıt yazılamadı")
    }

    companion object {
        private val LOCK = Any() // her ekran kendi Store'unu açar, kilit hepsinde ortak
        private const val JSON = "folder.json"
        fun newId() = UUID.randomUUID().toString()
    }
}
