package com.sade.notlar

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import java.util.concurrent.Executors

/** Ekranların ortak parçaları. Arayüzü XML yerine kodla kuruyoruz: az dosya, tek yerden okunur. */
object Ui {
    val ACCENT = 0xFF0F6E66.toInt()

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()      // içe/dışa aktarma: sırayla
    private val thumbs = Executors.newFixedThreadPool(2)          // küçük resimler

    // Android'de ekran tek iş parçacığında çizilir. Uzun işi orada yaparsak uygulama donar;
    // bu yüzden iş arka planda koşar, sonucu main() ile ekrana döner.
    fun background(job: () -> Unit) = worker.execute(job)
    fun thumb(job: () -> Unit) = thumbs.execute(job)
    fun main(job: () -> Unit) { main.post(job) }

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density + 0.5f).toInt()

    fun isNight(c: Context) =
        c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    fun cardColor(c: Context) = if (isNight(c)) 0xFF262B2B.toInt() else 0xFFE9EEED.toInt()
    fun textColor(c: Context) = if (isNight(c)) 0xFFECEFEE.toInt() else 0xFF1A2322.toInt()
    fun dimColor(c: Context) = if (isNight(c)) 0xFFA3AEAC.toInt() else 0xFF55625F.toInt()

    fun rounded(c: Context, color: Int, radius: Int = 10) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(c, radius).toFloat()
    }

    /** Yazılı düğme. [primary] ana işlem içindir (dolu renk). En az 48 dp: eldivenle bile basılabilsin. */
    fun button(c: Context, label: String, primary: Boolean = false, onClick: () -> Unit) = TextView(c).apply {
        text = label
        textSize = 15f
        gravity = Gravity.CENTER
        minHeight = dp(c, 48)
        minWidth = dp(c, 48)
        setPadding(dp(c, 10), dp(c, 8), dp(c, 10), dp(c, 8))
        // Dar ekranda ya da büyük yazı tipinde kelime ortadan bölünmesin, yazı biraz küçülsün
        maxLines = 1
        setAutoSizeTextTypeUniformWithConfiguration(10, 15, 1, TypedValue.COMPLEX_UNIT_SP)
        paint(this, primary)
        setOnClickListener { onClick() }
    }

    fun paint(v: TextView, active: Boolean) {
        val c = v.context
        v.background = RippleDrawable(
            ColorStateList.valueOf(0x40808080), rounded(c, if (active) ACCENT else cardColor(c)), null
        )
        v.setTextColor(if (active) Color.WHITE else textColor(c))
        v.isSelected = active // TalkBack seçili olanı söylesin
    }

    /** Yatayda/dikeyde paylaşımlı yerleşim parametresi; [m] dp kenar boşluğu. */
    fun lp(c: Context, w: Int, h: Int, weight: Float = 0f, m: Int = 4) =
        LinearLayout.LayoutParams(w, h, weight).apply { dp(c, m).let { setMargins(it, it, it, it) } }

    const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun toast(c: Context, s: String) = Toast.makeText(c, s, Toast.LENGTH_LONG).show()

    fun size(bytes: Long): String =
        if (bytes < 1024 * 1024) "${maxOf(1, bytes / 1024)} KB"
        else String.format(Locale.US, "%.1f MB", bytes / 1048576.0).replace('.', ',')

    /** Tek satırlık ya da çok satırlık yazı soran pencere. [allowEmpty] değilse boş yazı kabul edilmez. */
    fun ask(a: Activity, title: String, hint: String, ok: String, multiline: Boolean = false, initial: String = "", allowEmpty: Boolean = false, onText: (String) -> Unit) {
        val input = EditText(a).apply {
            this.hint = hint
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                (if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
            setText(initial)
            setSelection(text.length)
        }
        val box = FrameLayout(a).apply {
            setPadding(dp(a, 20), dp(a, 8), dp(a, 20), 0)
            addView(input)
        }
        // Pencere kapanınca klavye kendiliğinden kapanmıyor; kapatmazsak fotoğrafa yer kalmıyor
        val imm = a.getSystemService(InputMethodManager::class.java)
        fun hideKeyboard() {
            imm.hideSoftInputFromWindow(input.windowToken, 0)
            a.window.decorView.postDelayed({ imm.hideSoftInputFromWindow(a.window.decorView.windowToken, 0) }, 150)
        }
        val d = AlertDialog.Builder(a).setTitle(title).setView(box)
            .setOnDismissListener { hideKeyboard() }
            .setPositiveButton(ok) { _, _ ->
                hideKeyboard()
                val t = input.text.toString().trim()
                if (t.isNotEmpty() || allowEmpty) onText(t) else toast(a, "Boş bırakılamaz")
            }
            .setNegativeButton("Vazgeç", null).create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        input.requestFocus()
    }

    fun confirm(a: Activity, title: String, message: String, ok: String, onOk: () -> Unit) {
        AlertDialog.Builder(a).setTitle(title).setMessage(message)
            .setPositiveButton(ok) { _, _ -> onOk() }.setNegativeButton("Vazgeç", null).show()
    }
}
