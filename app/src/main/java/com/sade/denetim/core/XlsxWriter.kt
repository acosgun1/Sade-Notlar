package com.sade.denetim.core

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Resimli, tek sayfalık .xlsx yazar. Android'e bağımlı değildir, düz Java'da da çalışır.
 *
 * Bir .xlsx aslında içinde XML dosyaları olan bir ZIP'tir (uzantısını .zip yapıp açabilirsiniz):
 *   xl/worksheets/sheet1.xml   hücreler
 *   xl/media/                  resimlerin kendisi
 *   xl/drawings/drawing1.xml   resmin hangi hücrenin üstünde duracağı (UYUMLU mod)
 *   xl/richData/, metadata.xml hücrenin DEĞERİ olan resimler (HÜCRE İÇİ mod)
 *
 * @param inCell true: Excel 365/2024'ün "Hücreye Yerleştir" özelliği. Eski sürümler #DEĞER! gösterir.
 *               false: resim hücreye oturtulur, hücreyle taşınır/boyutlanır. Her sürümde açılır.
 */
class XlsxWriter(
    file: File,
    private val sheetName: String,
    private val columns: List<Column>,
    private val inCell: Boolean,
) : Closeable {

    /** Genişlikler piksel cinsinden (96 dpi). */
    class Column(val title: String, val widthPx: Int)

    sealed class Cell {
        class Text(val value: String) : Cell()
        class Number(val value: Int) : Cell()
        class Image(val media: Media) : Cell()
        object Empty : Cell()
    }

    /** ZIP'e yazılmış bir resim. Aynı nesneyi iki hücrede kullanmak dosyayı büyütmez. */
    class Media(val index: Int, val ext: String, val width: Int, val height: Int)

    private class Placed(val row: Int, val col: Int, val media: Media, val rowPx: Int)

    private val zip = ZipOutputStream(file.outputStream().buffered())
    private val media = ArrayList<Media>()
    private val placed = ArrayList<Placed>()
    private val rows = StringBuilder()
    private var rowCount = 1 // 1. satır başlık
    private var finished = false

    init {
        val head = StringBuilder("<row r=\"1\" ht=\"21\" customHeight=\"1\">")
        columns.forEachIndexed { i, c -> head.append(textCell(i, 1, c.title, STYLE_HEADER)) }
        rows.append(head).append("</row>")
    }

    /** Resmi hemen ZIP'e akıtır; yüzlerce fotoğrafta bile bellek dolmaz. [ext]: "jpeg" veya "png". */
    fun addMedia(input: InputStream, ext: String, width: Int, height: Int): Media {
        val m = Media(media.size + 1, ext, width, height)
        zip.putNextEntry(ZipEntry("xl/media/image${m.index}.$ext"))
        input.use { it.copyTo(zip) }
        zip.closeEntry()
        media.add(m)
        return m
    }

    fun addRow(cells: List<Cell>, heightPx: Int) {
        val r = ++rowCount
        val h = min(heightPx, MAX_ROW_PX)
        rows.append("<row r=\"$r\" ht=\"${h * 0.75}\" customHeight=\"1\">") // 1 px = 0,75 punto
        cells.forEachIndexed { c, cell ->
            when (cell) {
                is Cell.Text -> rows.append(textCell(c, r, cell.value, STYLE_TEXT))
                is Cell.Number -> rows.append("<c r=\"${ref(c, r)}\" s=\"$STYLE_CENTER\"><v>${cell.value}</v></c>")
                is Cell.Empty -> rows.append("<c r=\"${ref(c, r)}\" s=\"$STYLE_CENTER\"/>")
                is Cell.Image -> {
                    placed.add(Placed(r, c, cell.media, h))
                    if (inCell) {
                        // vm = metadata.xml'deki kaçıncı değer. #VALUE! yalnızca eski sürümlerin göreceği yedek.
                        rows.append("<c r=\"${ref(c, r)}\" s=\"$STYLE_CENTER\" t=\"e\" vm=\"${placed.size}\"><v>#VALUE!</v></c>")
                    } else {
                        rows.append("<c r=\"${ref(c, r)}\" s=\"$STYLE_CENTER\"/>")
                    }
                }
            }
        }
        rows.append("</row>")
    }

    /** Geri kalan XML'leri yazıp dosyayı tamamlar. Çağrılmazsa dosya geçersizdir. */
    fun finish() {
        val hasImages = placed.isNotEmpty()
        val drawing = hasImages && !inCell
        val rich = hasImages && inCell
        contentTypes(drawing, rich)
        entry("_rels/.rels", rels(listOf("$R/officeDocument" to "xl/workbook.xml")))
        entry(
            "xl/workbook.xml",
            "<workbook xmlns=\"$MAIN\" xmlns:r=\"$R\"><sheets><sheet name=\"${esc(safeSheetName(sheetName))}\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>"
        )
        val wbRels = arrayListOf("$R/worksheet" to "worksheets/sheet1.xml", "$R/styles" to "styles.xml")
        if (rich) {
            wbRels += "$R/sheetMetadata" to "metadata.xml"
            wbRels += "$MS/2022/10/relationships/richValueRel" to "richData/richValueRel.xml"
            wbRels += "$MS/2017/06/relationships/rdRichValue" to "richData/rdrichvalue.xml"
            wbRels += "$MS/2017/06/relationships/rdRichValueStructure" to "richData/rdrichvaluestructure.xml"
            wbRels += "$MS/2017/06/relationships/rdRichValueTypes" to "richData/rdRichValueTypes.xml"
        }
        entry("xl/_rels/workbook.xml.rels", rels(wbRels))
        entry("xl/styles.xml", STYLES)
        sheet(drawing)
        if (drawing) drawing()
        if (rich) richData()
        zip.finish()
        finished = true
    }

    override fun close() {
        // finish() çağrılmadıysa (hata/iptal) boş ZIP uyarısı fırlatmasın diye yutuyoruz.
        if (finished) zip.close() else runCatching { zip.close() }
    }

    // ---- XML parçaları ----

    private fun sheet(drawing: Boolean) {
        val cols = columns.mapIndexed { i, c ->
            // Excel sütun genişliğini "karakter" ile ölçer: Calibri 11'de 1 karakter = 7 px, +5 px boşluk.
            "<col min=\"${i + 1}\" max=\"${i + 1}\" width=\"${(c.widthPx - 5) / 7.0}\" customWidth=\"1\"/>"
        }.joinToString("")
        entry(
            "xl/worksheets/sheet1.xml",
            "<worksheet xmlns=\"$MAIN\" xmlns:r=\"$R\">" +
                "<sheetPr><pageSetUpPr fitToPage=\"1\"/></sheetPr>" +
                // Başlık satırı kaydırınca sabit kalsın
                "<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>" +
                "<sheetFormatPr defaultRowHeight=\"15\"/><cols>$cols</cols><sheetData>$rows</sheetData>" +
                "<pageMargins left=\"0.4\" right=\"0.4\" top=\"0.5\" bottom=\"0.5\" header=\"0.3\" footer=\"0.3\"/>" +
                // Yazdırınca: A4 yatay, genişlik tek sayfaya sığsın
                "<pageSetup paperSize=\"9\" orientation=\"landscape\" fitToHeight=\"0\"/>" +
                (if (drawing) "<drawing r:id=\"rId1\"/>" else "") + "</worksheet>"
        )
        if (drawing) entry("xl/worksheets/_rels/sheet1.xml.rels", rels(listOf("$R/drawing" to "../drawings/drawing1.xml")))
    }

    private fun drawing() {
        val sb = StringBuilder("<xdr:wsDr xmlns:xdr=\"http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing\" xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"$R\">")
        placed.forEachIndexed { i, p ->
            // Resmi oranını bozmadan hücreye sığdır ve ortala
            val cw = columns[p.col].widthPx
            val scale = min((cw - 2.0 * PAD) / p.media.width, (p.rowPx - 2.0 * PAD) / p.media.height)
            val w = p.media.width * scale
            val h = p.media.height * scale
            val x = (cw - w) / 2
            val y = (p.rowPx - h) / 2
            fun corner(tag: String, cx: Double, cy: Double) =
                "<xdr:$tag><xdr:col>${p.col}</xdr:col><xdr:colOff>${emu(cx)}</xdr:colOff><xdr:row>${p.row - 1}</xdr:row><xdr:rowOff>${emu(cy)}</xdr:rowOff></xdr:$tag>"
            // editAs="twoCell": "Hücrelerle taşı ve boyutlandır". Sıralama/filtrelemede resim satırıyla gider.
            sb.append("<xdr:twoCellAnchor editAs=\"twoCell\">")
                .append(corner("from", x, y)).append(corner("to", x + w, y + h))
                .append("<xdr:pic><xdr:nvPicPr><xdr:cNvPr id=\"${i + 2}\" name=\"Resim ${i + 1}\"/><xdr:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></xdr:cNvPicPr></xdr:nvPicPr>")
                .append("<xdr:blipFill><a:blip r:embed=\"rId${p.media.index}\"/><a:stretch><a:fillRect/></a:stretch></xdr:blipFill>")
                .append("<xdr:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"${emu(w)}\" cy=\"${emu(h)}\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></xdr:spPr></xdr:pic><xdr:clientData/></xdr:twoCellAnchor>")
        }
        entry("xl/drawings/drawing1.xml", sb.append("</xdr:wsDr>").toString())
        entry("xl/drawings/_rels/drawing1.xml.rels", mediaRels())
    }

    /**
     * Hücre içi resim zinciri:
     * hücre (vm) -> metadata valueMetadata -> futureMetadata -> rdrichvalue -> richValueRel -> media
     */
    private fun richData() {
        val n = placed.size
        val rd = "http://schemas.microsoft.com/office/spreadsheetml/2017/richdata"
        entry(
            "xl/metadata.xml",
            "<metadata xmlns=\"$MAIN\" xmlns:xlrd=\"$rd\"><metadataTypes count=\"1\"><metadataType name=\"XLRICHVALUE\" minSupportedVersion=\"120000\" copy=\"1\" pasteAll=\"1\" pasteValues=\"1\" merge=\"1\" splitFirst=\"1\" rowColShift=\"1\" clearFormats=\"1\" clearComments=\"1\" assign=\"1\" coerce=\"1\"/></metadataTypes>" +
                "<futureMetadata name=\"XLRICHVALUE\" count=\"$n\">" +
                (0 until n).joinToString("") { "<bk><extLst><ext uri=\"{3e2802c4-a4d2-4d8b-9148-e3be6c30e623}\"><xlrd:rvb i=\"$it\"/></ext></extLst></bk>" } +
                "</futureMetadata><valueMetadata count=\"$n\">" +
                (0 until n).joinToString("") { "<bk><rc t=\"1\" v=\"$it\"/></bk>" } + "</valueMetadata></metadata>"
        )
        entry(
            "xl/richData/rdrichvalue.xml",
            "<rvData xmlns=\"$rd\" count=\"$n\">" +
                placed.joinToString("") { "<rv s=\"0\"><v>${it.media.index - 1}</v><v>5</v></rv>" } + "</rvData>"
        )
        entry(
            "xl/richData/rdrichvaluestructure.xml",
            "<rvStructures xmlns=\"$rd\" count=\"1\"><s t=\"_localImage\"><k n=\"_rvRel:LocalImageIdentifier\" t=\"i\"/><k n=\"CalcOrigin\" t=\"i\"/></s></rvStructures>"
        )
        // Excel'in kendi dosyalarında da bulunan sabit tür tanımları
        val typeKeys = listOf("_DisplayString", "_Flags", "_Format", "_SubLabel", "_Attribution", "_Icon", "_Display", "_CanonicalPropertyNames", "_ClassificationId")
        entry(
            "xl/richData/rdRichValueTypes.xml",
            "<rvTypesInfo xmlns=\"http://schemas.microsoft.com/office/spreadsheetml/2017/richdata2\" xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\" mc:Ignorable=\"x\" xmlns:x=\"$MAIN\"><global><keyFlags><key name=\"_Self\"><flag name=\"ExcludeFromFile\" value=\"1\"/><flag name=\"ExcludeFromCalcComparison\" value=\"1\"/></key>" +
                typeKeys.joinToString("") { "<key name=\"$it\"><flag name=\"ExcludeFromCalcComparison\" value=\"1\"/></key>" } +
                "</keyFlags></global></rvTypesInfo>"
        )
        entry(
            "xl/richData/richValueRel.xml",
            "<richValueRels xmlns=\"http://schemas.microsoft.com/office/spreadsheetml/2022/richvaluerel\" xmlns:r=\"$R\">" +
                media.joinToString("") { "<rel r:id=\"rId${it.index}\"/>" } + "</richValueRels>"
        )
        entry("xl/richData/_rels/richValueRel.xml.rels", mediaRels())
    }

    private fun contentTypes(drawing: Boolean, rich: Boolean) {
        val ss = "application/vnd.openxmlformats-officedocument.spreadsheetml"
        val parts = arrayListOf(
            "xl/workbook.xml" to "$ss.sheet.main+xml",
            "xl/worksheets/sheet1.xml" to "$ss.worksheet+xml",
            "xl/styles.xml" to "$ss.styles+xml",
        )
        if (drawing) parts += "xl/drawings/drawing1.xml" to "application/vnd.openxmlformats-officedocument.drawing+xml"
        if (rich) {
            parts += "xl/metadata.xml" to "$ss.sheetMetadata+xml"
            parts += "xl/richData/rdrichvalue.xml" to "application/vnd.ms-excel.rdrichvalue+xml"
            parts += "xl/richData/rdrichvaluestructure.xml" to "application/vnd.ms-excel.rdrichvaluestructure+xml"
            parts += "xl/richData/rdRichValueTypes.xml" to "application/vnd.ms-excel.rdrichvaluetypes+xml"
            parts += "xl/richData/richValueRel.xml" to "application/vnd.ms-excel.richvaluerel+xml"
        }
        entry(
            "[Content_Types].xml",
            "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/><Default Extension=\"png\" ContentType=\"image/png\"/>" +
                parts.joinToString("") { "<Override PartName=\"/${it.first}\" ContentType=\"${it.second}\"/>" } + "</Types>"
        )
    }

    private fun mediaRels() = rels(media.map { "$R/image" to "../media/image${it.index}.${it.ext}" })

    private fun rels(items: List<Pair<String, String>>) =
        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            items.mapIndexed { i, (type, target) -> "<Relationship Id=\"rId${i + 1}\" Type=\"$type\" Target=\"$target\"/>" }.joinToString("") +
            "</Relationships>"

    private fun entry(name: String, xml: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n$xml".toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun textCell(c: Int, r: Int, text: String, style: Int) =
        // Metin olarak yazıldığı için "=..." ile başlayan not formül sayılmaz. Hücre sınırı 32767 karakter.
        "<c r=\"${ref(c, r)}\" s=\"$style\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${esc(text.take(32767))}</t></is></c>"

    companion object {
        const val MAX_ROW_PX = 545 // Excel sınırı 409 punto
        private const val PAD = 4
        private const val STYLE_HEADER = 1
        private const val STYLE_TEXT = 2
        private const val STYLE_CENTER = 3
        private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
        private const val R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        private const val MS = "http://schemas.microsoft.com/office"

        // Excel'in iç birimi EMU: 1 px = 9525 EMU
        private fun emu(px: Double) = (px * 9525).roundToLong()

        private fun ref(col: Int, row: Int) = "${'A' + col}$row" // 26 sütuna kadar yeter

        /** XML'de yasak karakterleri kaçırır, kontrol karakterlerini atar (dosyayı bozarlar). */
        internal fun esc(s: String): String {
            val sb = StringBuilder(s.length + 16)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                when {
                    c == '&' -> sb.append("&amp;")
                    c == '<' -> sb.append("&lt;")
                    c == '>' -> sb.append("&gt;")
                    c == '"' -> sb.append("&quot;")
                    c.isHighSurrogate() ->
                        if (i + 1 < s.length && s[i + 1].isLowSurrogate()) sb.append(c).append(s[++i])
                    c.isLowSurrogate() || c == '￾' || c == '￿' -> Unit
                    c >= ' ' || c == '\n' || c == '\t' -> sb.append(c)
                }
                i++
            }
            return sb.toString()
        }

        /** Excel sayfa adı: en çok 31 karakter, []:*?/\ yasak, kesme işaretiyle başlayıp bitemez. */
        internal fun safeSheetName(s: String) =
            s.replace(Regex("[\\[\\]:*?/\\\\\\p{Cntrl}]"), " ").trim(' ', '\'').take(31).trim(' ', '\'').ifEmpty { "Denetim" }

        /** Not uzunsa satırı notun tamamı görünecek kadar yükseltmek için kaba hesap. */
        fun textHeightPx(text: String, widthPx: Int): Int {
            val perLine = maxOf(1, (widthPx / 6.8).roundToInt())
            return text.split('\n').sumOf { 1 + it.length / perLine } * 20 + 10
        }

        private const val BORDER = "<border><left style=\"thin\"><color rgb=\"FFBFC7C6\"/></left><right style=\"thin\"><color rgb=\"FFBFC7C6\"/></right><top style=\"thin\"><color rgb=\"FFBFC7C6\"/></top><bottom style=\"thin\"><color rgb=\"FFBFC7C6\"/></bottom><diagonal/></border>"
        private const val STYLES = "<styleSheet xmlns=\"$MAIN\">" +
            "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/><family val=\"2\"/></font><font><b/><sz val=\"11\"/><color rgb=\"FFFFFFFF\"/><name val=\"Calibri\"/><family val=\"2\"/></font></fonts>" +
            "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill><fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF0F6E66\"/><bgColor indexed=\"64\"/></patternFill></fill></fills>" +
            "<borders count=\"2\"><border><left/><right/><top/><bottom/><diagonal/></border>$BORDER</borders>" +
            "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
            "<cellXfs count=\"4\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>" +
            "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>" +
            "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyBorder=\"1\" applyAlignment=\"1\"><alignment vertical=\"top\" wrapText=\"1\"/></xf>" +
            "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf></cellXfs>" +
            "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>"
    }
}
