package com.sade.notlar

import org.json.JSONArray
import org.json.JSONObject

/** Çizim türleri. JSON'a adıyla yazılır; bu adları değiştirmek eski klasörleri okunmaz yapar. */
enum class ShapeType { ARROW, ELLIPSE, RECT, FREE, TEXT }

/**
 * Fotoğrafın üzerindeki tek bir işaret.
 *
 * Koordinatlar piksel değil 0..1 ORANIDIR (0,5 = resmin ortası). Böylece ekranda küçük
 * kopyaya çizilen ok, aktarırken tam boy fotoğrafta da aynı yere düşer.
 *
 * points: ok/daire/dikdörtgen için [x1,y1,x2,y2], serbest çizimde [x,y,x,y,...],
 * metin kutusunda [x, y, sağ kenar x] (yükseklik yazıya göre kendiliğinden hesaplanır)
 *
 * Değişmez (immutable) sınıf: "taşımak" yeni kopya üretir. Geri al bu sayede çok basit:
 * eski listeyi saklamak yetiyor.
 */
data class Shape(
    val type: ShapeType,
    val points: List<Float>,
    val color: Int,
    // Bundan sonrası yalnızca metin kutusu için
    val text: String = "",
    val textSize: Float = 0.035f,  // resmin uzun kenarına oran
    val frame: Boolean = false,    // çerçeve (yazı renginde)
    val background: Int? = null,   // null: arka plan yok
    val transparency: Int = 0,     // arka plan saydamlığı, yüzde (0 = dolu)
) {
    fun moved(dx: Float, dy: Float) =
        copy(points = points.mapIndexed { i, v -> if (i % 2 == 0) v + dx else v + dy })

    fun toJson(): JSONObject = JSONObject()
        .put("type", type.name)
        .put("color", color)
        .put("text", text).put("textSize", textSize.toDouble()).put("frame", frame)
        .put("background", background ?: JSONObject.NULL).put("transparency", transparency)
        .put("points", JSONArray().also { a -> points.forEach { a.put(it.toDouble()) } })

    companion object {
        fun fromJson(o: JSONObject): Shape {
            val a = o.getJSONArray("points")
            return Shape(
                ShapeType.valueOf(o.getString("type")),
                List(a.length()) { a.getDouble(it).toFloat() },
                o.getInt("color"),
                o.optString("text"),
                o.optDouble("textSize", 0.035).toFloat(),
                o.optBoolean("frame"),
                if (o.isNull("background")) null else o.getInt("background"),
                o.optInt("transparency"),
            )
        }
    }
}

/** Klasördeki bir fotoğraf. [file] yalnızca dosya adıdır; asıl dosyaya hiçbir zaman yazılmaz. */
data class Photo(
    val id: String,
    val file: String,
    val takenAt: Long,
    val note: String = "",
    val burnNote: Boolean = false, // true: not, aktarılan resmin altına da basılır
    val shapes: List<Shape> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("file", file).put("takenAt", takenAt)
        .put("note", note).put("burnNote", burnNote)
        .put("shapes", JSONArray().also { a -> shapes.forEach { a.put(it.toJson()) } })

    companion object {
        fun fromJson(o: JSONObject): Photo {
            val s = o.getJSONArray("shapes")
            return Photo(
                o.getString("id"), o.getString("file"), o.getLong("takenAt"),
                o.optString("note"), o.optBoolean("burnNote"),
                List(s.length()) { Shape.fromJson(s.getJSONObject(it)) },
            )
        }
    }
}

data class Folder(
    val id: String,
    val name: String,
    val createdAt: Long,
    val photos: List<Photo> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("createdAt", createdAt)
        .put("photos", JSONArray().also { a -> photos.forEach { a.put(it.toJson()) } })

    companion object {
        fun fromJson(o: JSONObject): Folder {
            val p = o.getJSONArray("photos")
            return Folder(
                o.getString("id"), o.getString("name"), o.getLong("createdAt"),
                List(p.length()) { Photo.fromJson(p.getJSONObject(it)) },
            )
        }
    }
}
