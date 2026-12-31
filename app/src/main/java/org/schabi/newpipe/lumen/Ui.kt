/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Material Design 3 colour roles. Uses Material You dynamic colours on Android 12+,
 * and the M3 baseline palette otherwise. Light and dark schemes follow the system.
 */
object Palette {
    var ACCENT = 0xFF6750A4.toInt() // primary
    var ON_ACCENT = 0xFFFFFFFF.toInt() // onPrimary
    var ACCENT_SOFT = 0xFFE8DEF8.toInt() // secondaryContainer
    var ON_SOFT = 0xFF1D192B.toInt() // onSecondaryContainer
    var FAB = 0xFFEADDFF.toInt() // primaryContainer
    var ON_FAB = 0xFF21005D.toInt() // onPrimaryContainer
    var SURFACE = 0xFFFEF7FF.toInt()
    var CARD = 0xFFF3EDF7.toInt() // surfaceContainer
    var ON_SURFACE = 0xFF1D1B20.toInt()
    var MUTED = 0xFF49454F.toInt() // onSurfaceVariant
    var OUTLINE = 0xFF79747E.toInt()
    var BAD = 0xFFB3261E.toInt() // error
    var OK = 0xFF2E7D32.toInt()
    var WARN = 0xFFB26A00.toInt()
    /** surfaceContainerHigh: tracks, idle parts of controls. */
    var HIGH = 0xFFECE6F0.toInt()
    /** Dialogs and sheets. */
    var SHEET = 0xFFFEF7FF.toInt()

    /** Fixed accent presets: light (primary, onPrimary, container, onContainer), dark (same). */
    private val accents = mapOf(
        "purple" to listOf(0xFF6750A4, 0xFFFFFFFF, 0xFFEADDFF, 0xFF21005D, 0xFFD0BCFF, 0xFF381E72, 0xFF4F378B, 0xFFEADDFF),
        "blue" to listOf(0xFF0B57D0, 0xFFFFFFFF, 0xFFD3E3FD, 0xFF041E49, 0xFFA8C7FA, 0xFF062E6F, 0xFF0842A0, 0xFFD3E3FD),
        "green" to listOf(0xFF1B6C2F, 0xFFFFFFFF, 0xFFA6F5B0, 0xFF002108, 0xFF8AD896, 0xFF00391A, 0xFF005226, 0xFFA6F5B0),
        "red" to listOf(0xFFB3261E, 0xFFFFFFFF, 0xFFFFDAD6, 0xFF410002, 0xFFFFB4AB, 0xFF690005, 0xFF93000A, 0xFFFFDAD6),
        "orange" to listOf(0xFF9A4600, 0xFFFFFFFF, 0xFFFFDBC8, 0xFF321300, 0xFFFFB68A, 0xFF512400, 0xFF743400, 0xFFFFDBC8),
        "teal" to listOf(0xFF006B5E, 0xFFFFFFFF, 0xFF9EF2E0, 0xFF00201B, 0xFF82D5C4, 0xFF00382F, 0xFF005046, 0xFF9EF2E0)
    )
    val accentNames get() = (if (Fresh.on) listOf("lumen" to t("Синий (Lumen)", "Blue (Lumen)")) else emptyList()) + listOf("dynamic" to t("Динамический (Android 12+)", "Dynamic (Android 12+)"), "purple" to t("Фиолетовый", "Purple"),
        "blue" to t("Синий", "Blue"), "green" to t("Зелёный", "Green"), "red" to t("Красный", "Red"),
        "orange" to t("Оранжевый", "Orange"), "teal" to t("Бирюзовый", "Teal"))

    /** Ready-made gradient themes: (dark?, gradient colours, accent, onAccent, container, onContainer). */
    private class Grad(val dark: Boolean, val bg: IntArray, val accent: Long, val onAccent: Long, val cont: Long, val onCont: Long)
    // Soft analogous gradients: neighbouring stops differ only slightly in hue and tone (M3 tones ~6-18 dark,
    // ~92-98 light); accents follow M3 tonal roles (dark: primary 80 / on 20 / container 30 / on 90,
    // light: primary 40 / white / container 90 / on 10), so buttons stay calm and readable (checked by tests).
    private val gradients = mapOf(
        "aurora" to Grad(true, intArrayOf(0xFF0D1B2A.toInt(), 0xFF0F2A3A.toInt(), 0xFF0F3B3F.toInt()), 0xFF80D5CB, 0xFF003731, 0xFF00504A, 0xFF9CF2E7),
        "sunset" to Grad(true, intArrayOf(0xFF1E1226.toInt(), 0xFF2E1530.toInt(), 0xFF3D1C2A.toInt()), 0xFFFFB1C4, 0xFF5E1130, 0xFF7B2946, 0xFFFFD9E1),
        "neon" to Grad(true, intArrayOf(0xFF16132C.toInt(), 0xFF1F1A3D.toInt(), 0xFF2A1C47.toInt()), 0xFFD0BCFF, 0xFF381E72, 0xFF4F378B, 0xFFEADDFF),
        "ocean" to Grad(true, intArrayOf(0xFF0A1726.toInt(), 0xFF0C2338.toInt(), 0xFF0D3047.toInt()), 0xFF9ECAFF, 0xFF003258, 0xFF00497D, 0xFFD1E4FF),
        "forest" to Grad(true, intArrayOf(0xFF0F1A13.toInt(), 0xFF15261B.toInt(), 0xFF1C3222.toInt()), 0xFF95D5A3, 0xFF00391A, 0xFF19512D, 0xFFB1F1BE),
        "ember" to Grad(true, intArrayOf(0xFF1C1210.toInt(), 0xFF2A1714.toInt(), 0xFF3A1E16.toInt()), 0xFFFFB59D, 0xFF5D1900, 0xFF73341E, 0xFFFFDBD0)
    )
    val gradientNames get() = listOf("none" to t("Белая", "White"),
        "aurora" to t("Аврора", "Aurora"), "sunset" to t("Закат", "Sunset"), "neon" to t("Неон", "Neon"),
        "ocean" to t("Океан", "Ocean"), "forest" to t("Лес", "Forest"), "ember" to t("Угли", "Ember"))

    /** Light gradient themes that were removed: a saved one turns into the plain white theme. */
    val REMOVED_LIGHT = setOf("candy", "peach", "mint", "sky", "lavender", "sunrise", "rose", "pearl")

    /** Keys of light / dark gradient themes, in menu order; "none" (the plain white theme) is the light group. */
    val lightGradients get() = gradientNames.map { it.first }.filter { gradients[it]?.dark != true }
    val darkGradients get() = gradientNames.map { it.first }.filter { gradients[it]?.dark == true }

    /** Every menu key except "none" has a theme behind it (checked by tests). */
    fun hasGradient(key: String) = key in gradients

    /** Tile preview for a gradient theme: colours and whether it is dark; null for "none". */
    fun gradientPreview(name: String): Pair<IntArray, Boolean>? = gradients[name]?.let { it.bg to it.dark }

    /** Accent and onAccent, container and onContainer of a gradient theme; null for "none". */
    fun gradientAccent(name: String): IntArray? =
        gradients[name]?.let { intArrayOf(it.accent.toInt(), it.onAccent.toInt(), it.cont.toInt(), it.onCont.toInt()) }

    /** WCAG contrast ratio of two opaque ARGB colours (1..21). */
    fun contrast(a: Int, b: Int): Double {
        fun lum(c: Int): Double {
            fun ch(v: Int): Double { val x = v / 255.0; return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4) }
            return 0.2126 * ch(c shr 16 and 0xFF) + 0.7152 * ch(c shr 8 and 0xFF) + 0.0722 * ch(c and 0xFF)
        }
        val (x, y) = lum(a) to lum(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    /** Active gradient colours or null; windows and pages paint this behind transparent content. */
    val gradient: IntArray? get() = if (LumenEnv.ready) gradients[Settings.style]?.bg else null

    val gradientDark: Boolean? get() = if (LumenEnv.ready) gradients[Settings.style]?.dark else null

    fun background(): android.graphics.drawable.Drawable =
        gradient?.let { android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, it) }
            ?: android.graphics.drawable.ColorDrawable(SURFACE)

    fun init(ctx: Context) {
        val night = ctx.isNight()
        initBase(ctx, night)
        HIGH = if (Fresh.on) (if (night) Fresh.DARK else Fresh.LIGHT).high else if (night) 0xFF2B2930.toInt() else 0xFFECE6F0.toInt()
        try {
            initLook(night)
        } finally {
            SHEET = if (Fresh.on && night) (if (gradients[Settings.style] != null) blend(SURFACE, 0xFFFFFFFF.toInt(), 0.08f) else blend(CARD, 0xFF000000.toInt(), 0f)) else SURFACE
        }
    }

    /** [a] with [k] of [b] mixed in, opaque. */
    fun blend(a: Int, b: Int, k: Float): Int {
        fun ch(sh: Int) = ((a shr sh and 0xFF) * (1 - k) + (b shr sh and 0xFF) * k).toInt() shl sh
        return 0xFF000000.toInt() or ch(16) or ch(8) or ch(0)
    }

    private fun initLook(night: Boolean) {
        gradients[Settings.style]?.let { g ->
            val a = g.accent.toInt()
            ACCENT = a; ON_ACCENT = g.onAccent.toInt(); FAB = g.cont.toInt(); ON_FAB = g.onCont.toInt()
            ACCENT_SOFT = FAB; ON_SOFT = ON_FAB
            if (g.dark) {
                SURFACE = g.bg[0]
                CARD = 0x1FFFFFFF // light tonal overlay over the gradient (M3 elevation-like)
                ON_SURFACE = 0xFFE9E6EE.toInt(); MUTED = 0xFFCAC4D0.toInt(); OUTLINE = 0xFF938F99.toInt()
                BAD = 0xFFFFB4AB.toInt(); OK = 0xFF81C995.toInt(); WARN = 0xFFFFCC80.toInt()
            } else {
                SURFACE = g.bg[0]
                CARD = 0xB3FFFFFF.toInt()
                ON_SURFACE = 0xFF1D1B20.toInt(); MUTED = 0xFF49454F.toInt(); OUTLINE = 0xFF79747E.toInt()
                BAD = 0xFFB3261E.toInt(); OK = 0xFF2E7D32.toInt(); WARN = 0xFFB26A00.toInt()
            }
            return
        }
        accents[Settings.accent]?.let { a ->
            val o = if (night) 4 else 0
            ACCENT = a[o].toInt(); ON_ACCENT = a[o + 1].toInt()
            FAB = if (night) a[6].toInt() else a[2].toInt(); ON_FAB = if (night) a[7].toInt() else a[3].toInt()
            ACCENT_SOFT = FAB; ON_SOFT = ON_FAB
        }
        if (night && Settings.theme == "black") {
            SURFACE = 0xFF000000.toInt()
            CARD = 0xFF121212.toInt()
        }
    }

    private fun initBase(ctx: Context, night: Boolean) {
        if (Fresh.on && (Settings.accent != "dynamic" || Build.VERSION.SDK_INT < 31)) {
            val f = if (night) Fresh.DARK else Fresh.LIGHT
            ACCENT = f.primary; ON_ACCENT = f.onPrimary; ACCENT_SOFT = f.soft; ON_SOFT = f.onSoft; FAB = f.soft; ON_FAB = f.onSoft
            SURFACE = f.bg; CARD = f.box; ON_SURFACE = f.ink; MUTED = f.muted; OUTLINE = f.outline
            BAD = f.bad; OK = f.ok; WARN = f.warn
            return
        }
        if (Build.VERSION.SDK_INT >= 31 && Settings.accent == "dynamic") {
            fun c(id: Int) = ctx.resources.getColor(id, ctx.theme)
            if (night) {
                ACCENT = c(android.R.color.system_accent1_200)
                ON_ACCENT = c(android.R.color.system_accent1_800)
                ACCENT_SOFT = c(android.R.color.system_accent2_700)
                ON_SOFT = c(android.R.color.system_accent2_100)
                FAB = c(android.R.color.system_accent1_700)
                ON_FAB = c(android.R.color.system_accent1_100)
                SURFACE = c(android.R.color.system_neutral1_900)
                CARD = c(android.R.color.system_neutral1_800)
                ON_SURFACE = c(android.R.color.system_neutral1_100)
                MUTED = c(android.R.color.system_neutral2_200)
                OUTLINE = c(android.R.color.system_neutral2_400)
            } else {
                ACCENT = c(android.R.color.system_accent1_600)
                ON_ACCENT = c(android.R.color.system_accent1_0)
                ACCENT_SOFT = c(android.R.color.system_accent2_100)
                ON_SOFT = c(android.R.color.system_accent2_900)
                FAB = c(android.R.color.system_accent1_100)
                ON_FAB = c(android.R.color.system_accent1_900)
                SURFACE = c(android.R.color.system_neutral1_10)
                CARD = c(android.R.color.system_neutral1_50)
                ON_SURFACE = c(android.R.color.system_neutral1_900)
                MUTED = c(android.R.color.system_neutral2_700)
                OUTLINE = c(android.R.color.system_neutral2_500)
            }
        } else if (night) {
            ACCENT = 0xFFD0BCFF.toInt()
            ON_ACCENT = 0xFF381E72.toInt()
            ACCENT_SOFT = 0xFF4A4458.toInt()
            ON_SOFT = 0xFFE8DEF8.toInt()
            FAB = 0xFF4F378B.toInt()
            ON_FAB = 0xFFEADDFF.toInt()
            SURFACE = 0xFF141218.toInt()
            CARD = 0xFF211F26.toInt()
            ON_SURFACE = 0xFFE6E0E9.toInt()
            MUTED = 0xFFCAC4D0.toInt()
            OUTLINE = 0xFF938F99.toInt()
        } else {
            ACCENT = 0xFF6750A4.toInt()
            ON_ACCENT = 0xFFFFFFFF.toInt()
            ACCENT_SOFT = 0xFFE8DEF8.toInt()
            ON_SOFT = 0xFF1D192B.toInt()
            FAB = 0xFFEADDFF.toInt()
            ON_FAB = 0xFF21005D.toInt()
            SURFACE = 0xFFFEF7FF.toInt()
            CARD = 0xFFF3EDF7.toInt()
            ON_SURFACE = 0xFF1D1B20.toInt()
            MUTED = 0xFF49454F.toInt()
            OUTLINE = 0xFF79747E.toInt()
        }
        BAD = if (night) 0xFFF2B8B5.toInt() else 0xFFB3261E.toInt()
        OK = if (night) 0xFF81C995.toInt() else 0xFF2E7D32.toInt()
        WARN = if (night) 0xFFFFCC80.toInt() else 0xFFB26A00.toInt()
    }
}

/** M3 type scale. */
object Type {
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    const val HEADLINE = 28f
    const val TITLE_L = 22f
    const val TITLE_M = 16f
    const val BODY = 14f
    const val LABEL = 12f
}

fun Context.dp(v: Int): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

fun Context.isNight(): Boolean = if (LumenEnv.ready && Palette.gradientDark != null) Palette.gradientDark == true else when (if (LumenEnv.ready) Settings.theme else "system") {
    "light" -> false
    "dark", "black" -> true
    else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
}

/** Short message: an M3 snackbar on a visible Lumen screen (no sheet open), otherwise a system toast. */
fun Context.toast(s: String) {
    val a = this as? LumenBase
    if (a != null && a.canSnack()) a.snack(s) else Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}

fun Context.openUrl(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        toast(url)
    }
}

/** Opens a video in the Lumen player (player mode) or in an external app. */
fun Context.openVideo(url: String) {
    if (Settings.mode == "player" && YtQuery.videoIdFromUrl(url) != null) {
        try {
            PlayerActivity.open(this, url)
            return
        } catch (e: Exception) {
            // fall back to external app
        }
    }
    openUrl(url)
}

fun roundBg(color: Int, radiusDp: Float = 12f, ctx: Context, stroke: Int = 0): GradientDrawable = GradientDrawable().apply {
    setColor(color)
    cornerRadius = ctx.dp(1) * radiusDp
    if (stroke != 0) setStroke(ctx.dp(1), stroke)
}

/** Background with ripple touch feedback (M3 state layer). */
fun ripple(ctx: Context, content: Drawable, onColor: Int): RippleDrawable {
    val stateLayer = (onColor and 0x00FFFFFF) or 0x29000000
    return RippleDrawable(ColorStateList.valueOf(stateLayer), content, null)
}

/** Line icons for the top app bar, drawn in code on a 24-unit grid (Material Symbols Outlined look). */
enum class Ic { BACK, MORE, ADD, SETTINGS, BUG, SHARE, OPEN, FIT, COPY, DELETE, JOURNAL, WEB, SPEAKER, HOME, LIST, CHART, SPARK, SEARCH, HELP, MOVIE, PLAY, CLIP }

/** App-bar actions are passed as short glyphs; this maps them to an icon (null = draw the glyph as text). */
fun glyphIcon(glyph: String): Ic? = when (glyph) {
    "←" -> Ic.BACK
    "⋮" -> Ic.MORE
    "＋", "+" -> Ic.ADD
    "⚙" -> Ic.SETTINGS
    "🐞" -> Ic.BUG
    "⤴" -> Ic.SHARE
    "↗" -> Ic.OPEN
    "⤢" -> Ic.FIT
    "⧉" -> Ic.COPY
    "🗑" -> Ic.DELETE
    "🧾" -> Ic.JOURNAL
    "🌐" -> Ic.WEB
    "🔊" -> Ic.SPEAKER
    "?" -> Ic.HELP
    "🎬" -> Ic.MOVIE
    "🔍", "🔎" -> Ic.SEARCH
    else -> null
}

/** Spoken label for an app-bar action (TalkBack), falls back to the glyph itself. */
fun glyphLabel(glyph: String): String = when (glyphIcon(glyph)) {
    Ic.BACK -> t("Назад", "Back")
    Ic.MORE -> t("Ещё", "More")
    Ic.ADD -> t("Добавить", "Add")
    Ic.SETTINGS -> t("Настройки", "Settings")
    Ic.BUG -> t("Журнал и отчёт об ошибке", "Logs and bug report")
    Ic.SHARE -> t("Поделиться", "Share")
    Ic.OPEN -> t("Открыть в браузере", "Open in browser")
    Ic.FIT -> t("Вписать в экран", "Fit to screen")
    Ic.COPY -> t("Копировать", "Copy")
    Ic.DELETE -> t("Удалить", "Delete")
    Ic.JOURNAL -> t("Ответы AI", "AI answers")
    Ic.WEB -> t("Браузер", "Browser")
    Ic.SPEAKER -> t("Озвучить текст", "Read text aloud")
    Ic.HELP -> t("Справка", "Help")
    Ic.MOVIE -> "Lumen Studio"
    Ic.PLAY -> t("Плеер", "Player")
    Ic.CLIP -> t("Ролики", "Clips")
    Ic.SEARCH -> t("Поиск", "Search")
    Ic.HOME, Ic.LIST, Ic.CHART, Ic.SPARK -> glyph
    null -> if (glyph == "🗺") t("Карта знаний", "Knowledge map") else glyph
}

class IconDrawable(private val ic: Ic, color: Int) : Drawable() {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2f
        this.color = color
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val k = minOf(b.width(), b.height()) / 24f
        canvas.save()
        canvas.translate(b.left + (b.width() - 24 * k) / 2, b.top + (b.height() - 24 * k) / 2)
        canvas.scale(k, k)
        fun line(vararg p: Float) {
            val path = Path().apply {
                moveTo(p[0], p[1])
                var i = 2
                while (i < p.size) {
                    lineTo(p[i], p[i + 1])
                    i += 2
                }
            }
            canvas.drawPath(path, stroke)
        }
        when (ic) {
            Ic.BACK -> {
                line(20f, 12f, 4f, 12f)
                line(11f, 5f, 4f, 12f, 11f, 19f)
            }
            Ic.MORE -> floatArrayOf(5f, 12f, 19f).forEach { canvas.drawCircle(12f, it, 1.8f, fill) }
            Ic.ADD -> {
                line(12f, 5f, 12f, 19f)
                line(5f, 12f, 19f, 12f)
            }
            Ic.SETTINGS -> {
                canvas.drawCircle(12f, 12f, 3f, stroke)
                canvas.drawCircle(12f, 12f, 7f, stroke)
                for (i in 0 until 8) {
                    val a = Math.PI * i / 4
                    val c = Math.cos(a).toFloat()
                    val s = Math.sin(a).toFloat()
                    line(12 + 7 * c, 12 + 7 * s, 12 + 9.5f * c, 12 + 9.5f * s)
                }
            }
            Ic.BUG -> {
                canvas.drawRoundRect(RectF(7f, 8f, 17f, 21f), 5f, 5f, stroke)
                line(12f, 12f, 12f, 21f)
                line(9f, 8f, 7f, 4f)
                line(15f, 8f, 17f, 4f)
                line(7f, 13f, 3f, 12f)
                line(17f, 13f, 21f, 12f)
                line(7f, 17f, 3f, 18f)
                line(17f, 17f, 21f, 18f)
            }
            Ic.SHARE -> {
                canvas.drawCircle(18f, 5f, 2.5f, stroke)
                canvas.drawCircle(6f, 12f, 2.5f, stroke)
                canvas.drawCircle(18f, 19f, 2.5f, stroke)
                line(8.2f, 10.8f, 15.8f, 6.2f)
                line(8.2f, 13.2f, 15.8f, 17.8f)
            }
            Ic.OPEN -> {
                line(11f, 4f, 4f, 4f, 4f, 20f, 20f, 20f, 20f, 13f)
                line(10f, 14f, 20f, 4f)
                line(14f, 4f, 20f, 4f, 20f, 10f)
            }
            Ic.FIT -> {
                line(4f, 9f, 4f, 4f, 9f, 4f)
                line(15f, 4f, 20f, 4f, 20f, 9f)
                line(20f, 15f, 20f, 20f, 15f, 20f)
                line(9f, 20f, 4f, 20f, 4f, 15f)
            }
            Ic.COPY -> {
                canvas.drawRoundRect(RectF(8f, 8f, 20f, 20f), 2f, 2f, stroke)
                line(16f, 4f, 6f, 4f, 4f, 6f, 4f, 16f)
            }
            Ic.DELETE -> {
                line(4f, 6f, 20f, 6f)
                line(9f, 6f, 9f, 3f, 15f, 3f, 15f, 6f)
                line(6f, 6f, 7f, 21f, 17f, 21f, 18f, 6f)
                line(10f, 10f, 10f, 17f)
                line(14f, 10f, 14f, 17f)
            }
            Ic.JOURNAL -> {
                line(6f, 3f, 18f, 3f, 18f, 21f, 15f, 19f, 12f, 21f, 9f, 19f, 6f, 21f, 6f, 3f)
                line(9f, 8f, 15f, 8f)
                line(9f, 12f, 15f, 12f)
            }
            Ic.WEB -> {
                canvas.drawCircle(12f, 12f, 9f, stroke)
                canvas.drawOval(RectF(8f, 3f, 16f, 21f), stroke)
                line(3f, 12f, 21f, 12f)
            }
            Ic.SPEAKER -> {
                line(4f, 9f, 8f, 9f, 13f, 4f, 13f, 20f, 8f, 15f, 4f, 15f, 4f, 9f)
                canvas.drawArc(RectF(11f, 8f, 19f, 16f), -50f, 100f, false, stroke)
                canvas.drawArc(RectF(9f, 4f, 23f, 20f), -50f, 100f, false, stroke)
            }
            Ic.HOME -> {
                line(3f, 11f, 12f, 4f, 21f, 11f)
                line(6f, 9f, 6f, 20f, 18f, 20f, 18f, 9f)
            }
            Ic.LIST -> {
                floatArrayOf(6f, 12f, 18f).forEach {
                    canvas.drawCircle(4.5f, it, 1.3f, fill)
                    line(9f, it, 20f, it)
                }
            }
            Ic.CHART -> {
                line(4f, 20f, 20f, 20f)
                line(7f, 17f, 7f, 11f)
                line(12f, 17f, 12f, 5f)
                line(17f, 17f, 17f, 13f)
            }
            Ic.SPARK -> line(12f, 3f, 14f, 10f, 21f, 12f, 14f, 14f, 12f, 21f, 10f, 14f, 3f, 12f, 10f, 10f, 12f, 3f)
            Ic.SEARCH -> {
                canvas.drawCircle(11f, 11f, 6f, stroke)
                line(15.5f, 15.5f, 20f, 20f)
            }
            Ic.HELP -> {
                canvas.drawCircle(12f, 12f, 9f, stroke)
                canvas.drawArc(RectF(9f, 6.5f, 15f, 12.5f), 180f, 270f, false, stroke)
                line(12f, 12.5f, 12f, 14f)
                canvas.drawCircle(12f, 17.2f, 1.1f, fill)
            }
            Ic.MOVIE -> {
                canvas.drawRoundRect(RectF(3f, 8f, 21f, 20f), 2f, 2f, stroke)
                line(3f, 8f, 20f, 4f)
                line(8f, 6.9f, 10f, 9.5f)
                line(14f, 5.5f, 16f, 8.2f)
                line(10f, 11f, 10f, 17f, 15f, 14f, 10f, 11f)
            }
            Ic.CLIP -> {
                // a vertical video with sparks beside it
                canvas.drawRoundRect(RectF(4f, 3f, 15f, 21f), 2.5f, 2.5f, stroke)
                line(8f, 9f, 8f, 15f, 12f, 12f, 8f, 9f)
                line(19.5f, 4f, 19.5f, 9f)
                line(17f, 6.5f, 22f, 6.5f)
                line(19.5f, 14f, 19.5f, 17f)
                line(18f, 15.5f, 21f, 15.5f)
            }
            Ic.PLAY -> {
                canvas.drawRoundRect(RectF(3f, 5f, 21f, 19f), 4f, 4f, stroke)
                line(10f, 9f, 10f, 15f, 15.5f, 12f, 10f, 9f)
            }
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        stroke.alpha = alpha
        fill.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        stroke.colorFilter = colorFilter
        fill.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** 48dp icon button with a circular state layer; glyphs without an icon are drawn as text. */
fun iconBtn(ctx: Context, glyph: String, color: Int = Palette.ON_SURFACE, onClick: () -> Unit): View {
    val ic = glyphIcon(glyph)
    val sym = if (Fresh.on) (if (glyph == "?") "help" else Fresh.symbol(glyph)) else null
    val v: View = if (sym != null) {
        ImageView(ctx).apply {
            setImageDrawable(SymDrawable(ctx, sym, color))
            scaleType = ImageView.ScaleType.CENTER
        }
    } else if (ic != null) {
        ImageView(ctx).apply {
            setImageDrawable(IconDrawable(ic, color))
            val p = ctx.dp(12)
            setPadding(p, p, p, p)
        }
    } else {
        text(ctx, glyph, 22f, color = color).apply { gravity = Gravity.CENTER }
    }
    return v.apply {
        contentDescription = glyphLabel(glyph).let { l -> if (l == glyph) A11yText.label(glyph) ?: l else l }
        minimumWidth = ctx.dp(48)
        minimumHeight = ctx.dp(48)
        background = ripple(ctx, roundBg(0x00000000, 24f, ctx), Palette.ON_SURFACE)
        setOnClickListener { onClick() }
    }
}

enum class BtnStyle { FILLED, TONAL, OUTLINED, TEXT }

/** Размер шрифта с учётом настройки «Размер текста». */
fun sp(size: Float): Float = size * (if (LumenEnv.ready) Settings.textScale / 100f else 1f)

fun text(ctx: Context, s: String, size: Float = Type.BODY, bold: Boolean = false, color: Int = Palette.ON_SURFACE) = TextView(ctx).apply {
    text = s
    textSize = sp(size)
    setTextColor(color)
    setLineSpacing(0f, 1.15f)
    if (bold) typeface = Type.medium
}

/** M3 common button: 40dp visual height inside a 48dp touch target, pill shape. */
fun btn(ctx: Context, s: String, primary: Boolean = false, style: BtnStyle? = null, onClick: () -> Unit): Button =
    if (Fresh.on) freshBtn(ctx, s, style ?: if (primary) BtnStyle.FILLED else BtnStyle.TONAL, onClick)
    else classicBtn(ctx, s, style ?: if (primary) BtnStyle.FILLED else BtnStyle.TONAL, onClick)

/** New look: the main action is 56dp tall, the others 48dp; the emoji of the label becomes a symbol. */
private fun freshBtn(ctx: Context, s: String, st: BtnStyle, onClick: () -> Unit) = LumenButton(ctx, st).apply {
    text = s
    isAllCaps = false
    textSize = sp(if (st == BtnStyle.FILLED) 16f else 15f)
    typeface = Type.medium
    letterSpacing = 0f
    stateListAnimator = null
    val h = ctx.dp(if (st == BtnStyle.FILLED) 56 else 52)
    minHeight = h
    minimumHeight = h
    val (bg, fg, stroke) = when (st) {
        BtnStyle.FILLED -> Triple(Palette.ACCENT, Palette.ON_ACCENT, 0)
        BtnStyle.TONAL -> Triple(Palette.ACCENT_SOFT, Palette.ON_SOFT, 0)
        BtnStyle.OUTLINED -> Triple(0x00000000, Palette.ACCENT, Palette.OUTLINE)
        BtnStyle.TEXT -> Triple(0x00000000, Palette.ACCENT, 0)
    }
    val inset = android.graphics.drawable.InsetDrawable(roundBg(bg, 28f, ctx, stroke), 0, ctx.dp(4), 0, ctx.dp(4))
    background = ripple(ctx, inset, fg)
    setTextColor(fg)
    val p = ctx.dp(if (A11yText.glyphOnly(s)) 12 else if (st == BtnStyle.TEXT) 12 else 18)
    setPadding(p, 0, p, 0)
    minWidth = ctx.dp(48)
    minimumWidth = ctx.dp(48)
    hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
    setOnClickListener { onClick() }
}

private fun classicBtn(ctx: Context, s: String, st: BtnStyle, onClick: () -> Unit) = Button(ctx).apply {
    text = s
    isAllCaps = false
    textSize = sp(14f)
    typeface = Type.medium
    stateListAnimator = null
    minHeight = ctx.dp(48)
    minimumHeight = ctx.dp(48)
    val (bg, fg, stroke) = when (st) {
        BtnStyle.FILLED -> Triple(Palette.ACCENT, Palette.ON_ACCENT, 0)
        BtnStyle.TONAL -> Triple(Palette.ACCENT_SOFT, Palette.ON_SOFT, 0)
        BtnStyle.OUTLINED -> Triple(0x00000000, Palette.ACCENT, Palette.OUTLINE)
        BtnStyle.TEXT -> Triple(0x00000000, Palette.ACCENT, 0)
    }
    val shape = roundBg(bg, 20f, ctx, stroke)
    val inset = android.graphics.drawable.InsetDrawable(shape, 0, ctx.dp(4), 0, ctx.dp(4))
    background = ripple(ctx, inset, fg)
    setTextColor(fg)
    val p = ctx.dp(if (A11yText.glyphOnly(s)) 12 else 24)
    setPadding(p, 0, p, 0)
    minWidth = ctx.dp(48)
    minimumWidth = ctx.dp(48)
    A11yText.label(s)?.let { contentDescription = it }
    setOnClickListener { onClick() }
}

fun chk(ctx: Context, s: String, value: Boolean, onChange: (Boolean) -> Unit) = CheckBox(ctx).apply {
    text = s
    textSize = sp(Type.BODY)
    setTextColor(Palette.ON_SURFACE)
    buttonTintList = ColorStateList.valueOf(Palette.ACCENT)
    minHeight = ctx.dp(48)
    if (Fresh.on) {
        text = Fresh.plain(s)
        textSize = sp(16f)
        setPadding(ctx.dp(12), 0, 0, 0)
    }
    isChecked = value
    setOnCheckedChangeListener { _, b -> onChange(b) }
}

/** A setting: the switch sits at the end of an edge-to-edge row (classic look: a checkbox). */
fun toggle(ctx: Context, s: String, value: Boolean, onChange: (Boolean) -> Unit): CheckBox = chk(ctx, s, value, onChange).apply {
    if (!Fresh.on) return@apply
    text = detailed(ctx, Fresh.plain(s))
    buttonDrawable = null
    minHeight = ctx.dp(56)
    gravity = Gravity.CENTER_VERTICAL or Gravity.START
    background = ripple(ctx, roundBg(0x00000000, 0f, ctx), Palette.ON_SURFACE)
    compoundDrawablePadding = ctx.dp(16)
    setPadding(ctx.dp(16), ctx.dp(8), ctx.dp(16), ctx.dp(8))
    setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, SwitchDrawable(ctx), null)
}

/** M3 outlined text field look. */
fun edt(ctx: Context, hint: String, value: String = "", multiline: Boolean = false, number: Boolean = false): EditText = LumenEdit(ctx).apply {
    this.hint = Fresh.plain(hint)
    setText(value)
    textSize = sp(16f)
    setTextColor(Palette.ON_SURFACE)
    setHintTextColor(Palette.MUTED)
    background = roundBg(0x00000000, 4f, ctx, Palette.OUTLINE)
    val h = ctx.dp(16)
    setPadding(h, ctx.dp(14), h, ctx.dp(14))
    minHeight = ctx.dp(56)
    inputType = when {
        number -> InputType.TYPE_CLASS_NUMBER
        multiline -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        else -> InputType.TYPE_CLASS_TEXT
    }
    if (multiline) {
        minLines = 3
        gravity = Gravity.TOP or Gravity.START
    } else {
        isSingleLine = true
    }
    setOnFocusChangeListener { _, focused ->
        background = if (Fresh.on) fieldBg(ctx, focused) else if (focused) roundBg(0x00000000, 4f, ctx, Palette.ACCENT).apply { setStroke(ctx.dp(2), Palette.ACCENT) }
        else roundBg(0x00000000, 4f, ctx, Palette.OUTLINE)
    }
    if (Fresh.on) {
        background = fieldBg(ctx)
        settle()
    }
}

fun <T> spin(ctx: Context, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) = Spinner(ctx).apply {
    adapter = object : ArrayAdapter<String>(ctx, android.R.layout.simple_spinner_dropdown_item, options.map { it.second }) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            super.getView(position, convertView, parent).also { (it as? TextView)?.apply { setTextColor(Palette.ON_SURFACE); textSize = sp(16f) } }
        override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
            super.getDropDownView(position, convertView, parent).also { (it as? TextView)?.apply { textSize = sp(16f); if (Fresh.on) setTextColor(Palette.ON_SURFACE) } }
    }
    background = roundBg(0x00000000, 4f, ctx, Palette.OUTLINE)
    minimumHeight = ctx.dp(56)
    setPadding(ctx.dp(8), 0, ctx.dp(8), 0)
    if (Fresh.on) {
        background = fieldBg(ctx, arrow = true)
        setPadding(ctx.dp(8), 0, ctx.dp(44), 0)
        setPopupBackgroundDrawable(roundBg(Palette.SHEET, 16f, ctx))
    }
    setSelection(maxOf(0, options.indexOfFirst { it.first == selected }))
    // Spinner reports its first selection on layout by itself: a callback that redraws the screen would build
    // a new spinner that reports again — an endless redraw (the screen hangs). Only a real change goes on.
    var current = selected
    onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
            val v = options.getOrNull(position)?.first ?: return
            if (v == current) return
            current = v
            onSelect(v)
        }
        override fun onNothingSelected(parent: AdapterView<*>?) {}
    }
}

/** M3 filter/assist chip. */
fun chip(ctx: Context, s: String, selected: Boolean = false, onClick: (() -> Unit)? = null): TextView = (if (Fresh.on) LumenLabel(ctx, 18, lone = s != "🔁" && s != "⟦⟧",
    forced = if (selected && onClick != null && !A11yText.glyphOnly(s) && s[0] != '+') "check" else null) else TextView(ctx)).apply {
    text = s
    textSize = sp(14f)
    typeface = Type.medium
    gravity = Gravity.CENTER
    minHeight = ctx.dp(32)
    val h = ctx.dp(12)
    setPadding(h, ctx.dp(6), h, ctx.dp(6))
    setTextColor(if (selected) Palette.ON_SOFT else Palette.MUTED)
    val shape = if (selected) roundBg(Palette.ACCENT_SOFT, 8f, ctx) else roundBg(0x00000000, 8f, ctx, Palette.OUTLINE)
    background = if (onClick != null) ripple(ctx, shape, Palette.ON_SURFACE) else shape
    isSelected = selected
    A11yText.label(s)?.let { contentDescription = it }
    if (onClick != null) {
        minHeight = ctx.dp(40)
        if (Build.VERSION.SDK_INT >= 30) stateDescription = if (selected) t("выбрано", "selected") else null
    }
    if (Fresh.on) {
        setTextColor(if (selected) Palette.ON_SOFT else Palette.ON_SURFACE)
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(ctx.dp(14), ctx.dp(7), ctx.dp(14), ctx.dp(7))
        if (onClick != null) minHeight = ctx.dp(40)
    }
    onClick?.let { cb -> setOnClickListener { cb() } }
}

fun rowOf(ctx: Context, vararg views: View): LinearLayout = (if (Fresh.on) FitRow(ctx) else LinearLayout(ctx)).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    views.forEachIndexed { i, v ->
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        if (i > 0) lp.marginStart = ctx.dp(8)
        addView(v, lp)
    }
}

/** Lays children out left to right and wraps to the next line when the row is full. */
class FlowLayout(ctx: Context, private val hGap: Int, private val vGap: Int) : ViewGroup(ctx) {
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val maxW = (MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
        var x = 0
        var y = 0
        var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            c.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + c.measuredWidth > maxW) {
                y += rowH + vGap
                x = 0
                rowH = 0
            }
            x += c.measuredWidth + hGap
            rowH = maxOf(rowH, c.measuredHeight)
        }
        setMeasuredDimension(resolveSize(maxW + paddingLeft + paddingRight, widthSpec), resolveSize(y + rowH + paddingTop + paddingBottom, heightSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = r - l - paddingLeft - paddingRight
        var x = 0
        var y = 0
        var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            if (x > 0 && x + c.measuredWidth > maxW) {
                y += rowH + vGap
                x = 0
                rowH = 0
            }
            c.layout(paddingLeft + x, paddingTop + y, paddingLeft + x + c.measuredWidth, paddingTop + y + c.measuredHeight)
            x += c.measuredWidth + hGap
            rowH = maxOf(rowH, c.measuredHeight)
        }
    }
}

/** Chips that wrap onto several lines; past [collapseAfter] chips the rest hides behind a "+ N more" chip. */
fun chipRow(ctx: Context, chips: List<View>, collapseAfter: Int = 9): ViewGroup {
    val flow = FlowLayout(ctx, ctx.dp(8), ctx.dp(8))
    if (chips.size <= collapseAfter + 1) {
        chips.forEach { flow.addView(it) }
        return flow
    }
    chips.take(collapseAfter).forEach { flow.addView(it) }
    val rest = chips.drop(collapseAfter)
    lateinit var more: View
    more = chip(ctx, t("+ ещё ${rest.size}", "+ ${rest.size} more"), true) {
        flow.removeView(more)
        rest.forEach { flow.addView(it) }
    }
    flow.addView(more)
    return flow
}

/** One horizontal scrolling line of chips, for a fixed header that must stay a single row. */
fun chipScroller(ctx: Context, chips: List<View>): HorizontalScrollView {
    val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    chips.forEach {
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.marginEnd = ctx.dp(8)
        row.addView(it, lp)
    }
    return HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        addView(row)
    }
}

/** Single-choice group as wrapping chips: one tap, every option visible. */
fun <T> choiceChips(ctx: Context, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit): ViewGroup {
    val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    fun fill(sel: T) {
        box.removeAllViews()
        box.addView(chipRow(ctx, options.map { (v, label) ->
            chip(ctx, label, v == sel) {
                if (v != sel) {
                    fill(v)
                    onSelect(v)
                }
            }
        }, collapseAfter = 99))
    }
    fill(selected)
    return box
}

/** M3 segmented button: 2-4 short options in one row, no scrolling. */
fun segBar(ctx: Context, labels: List<String>, selected: Int, onSelect: (Int) -> Unit): View {
    if (Fresh.on) return freshSegBar(ctx, labels, selected, onSelect)
    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        background = roundBg(0x00000000, 20f, ctx, Palette.OUTLINE)
    }
    labels.forEachIndexed { i, s ->
        val on = i == selected
        val tv = text(ctx, s, if (s.length > 10) 12f else 14f, bold = true, color = if (on) Palette.ON_SOFT else Palette.MUTED).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(ctx.dp(4), 0, ctx.dp(4), 0)
            background = ripple(ctx, roundBg(if (on) Palette.ACCENT_SOFT else 0x00000000, 20f, ctx), Palette.ON_SURFACE)
            contentDescription = A11yText.label(s) ?: s
            isSelected = on
            if (Build.VERSION.SDK_INT >= 30) stateDescription = if (on) t("выбрано", "selected") else null
            setOnClickListener { if (!on) onSelect(i) }
        }
        row.addView(tv, LinearLayout.LayoutParams(0, ctx.dp(48), 1f))
    }
    return row
}

/** Two or three short views of the same thing: a filled track with the current one raised. */
private fun freshSegBar(ctx: Context, labels: List<String>, selected: Int, onSelect: (Int) -> Unit): View {
    val names = labels.map { Fresh.plain(it) }
    // long names would be cut: chips wrap instead
    if (names.size > 4 || names.sumOf { it.length } > 34) return chipRow(ctx, labels.mapIndexed { i, s -> chip(ctx, s, i == selected) { if (i != selected) onSelect(i) } }, 99)
    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        background = roundBg(Palette.CARD, 24f, ctx)
        setPadding(ctx.dp(4), ctx.dp(4), ctx.dp(4), ctx.dp(4))
    }
    names.forEachIndexed { i, s ->
        val on = i == selected
        row.addView(text(ctx, s, 14f, bold = true, color = if (on) Palette.ON_SOFT else Palette.MUTED).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            background = ripple(ctx, roundBg(if (on) Palette.ACCENT_SOFT else 0x00000000, 20f, ctx), Palette.ON_SURFACE)
            contentDescription = A11yText.label(labels[i]) ?: s
            isSelected = on
            if (Build.VERSION.SDK_INT >= 30) stateDescription = if (on) t("выбрано", "selected") else null
            setOnClickListener { if (!on) onSelect(i) }
        }, LinearLayout.LayoutParams(0, ctx.dp(44), 1f + s.length / 14f))
    }
    return row
}

/** M3 navigation bar: icon in a pill, label under it; the active destination is bold. */
fun bottomNav(ctx: Context, items: List<Pair<Ic, String>>, selected: Int, onSelect: (Int) -> Unit): View {
    val bar = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        setBackgroundColor(Palette.CARD)
        setPadding(ctx.dp(4), ctx.dp(8), ctx.dp(4), ctx.dp(8))
    }
    // six sections on a 360dp phone get 58dp each: a narrower pill and smaller labels, cut with "…" at a large system font
    val tight = items.size > 5
    val names = mapOf(Ic.HOME to "home", Ic.LIST to "view_list", Ic.CHART to "analytics", Ic.SPARK to "wand_stars", Ic.MORE to "more_horiz", Ic.WEB to "language",
        Ic.SPEAKER to "volume_up", Ic.MOVIE to "movie", Ic.CLIP to "content_cut", Ic.SETTINGS to "settings", Ic.ADD to "add_circle", Ic.PLAY to "play_circle", Ic.OPEN to "folder")
    items.forEachIndexed { i, (ic, label) ->
        val on = i == selected
        val color = if (on) Palette.ON_SURFACE else Palette.MUTED
        val pill = ImageView(ctx).apply {
            val tint = if (on) Palette.ON_SOFT else color
            val sym = if (Fresh.on) names[ic] else null
            setImageDrawable(if (sym != null) SymDrawable(ctx, if (on && Sym.path("$sym.fill") != null) "$sym.fill" else sym, tint) else IconDrawable(ic, tint))
            background = roundBg(if (on) Palette.ACCENT_SOFT else 0x00000000, 16f, ctx)
            val p = ctx.dp(4)
            val side = ctx.dp(if (tight) 14 else 20)
            setPadding(side, p, side, p)
        }
        val cell = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            minimumHeight = ctx.dp(56)
            contentDescription = label
            isSelected = on
            if (Build.VERSION.SDK_INT >= 30) stateDescription = if (on) t("открыто", "current") else null
            addView(pill, LinearLayout.LayoutParams(ctx.dp(if (tight) 52 else 64), ctx.dp(32)))
            addView(text(ctx, label, if (tight) 11f else 12f, bold = on, color = color).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_HORIZONTAL
                if (Fresh.on) setPadding(0, ctx.dp(4), 0, 0)
            })
            setOnClickListener { onSelect(i) }
        }
        bar.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
    return bar
}

/** Tiny view DSL so screens can be built in code without XML or extra libraries (8dp grid). */
class Col(val ctx: Context, padding: Int = 16) {
    val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        val p = ctx.dp(padding)
        setPadding(p, p, p, p)
    }

    fun <T : View> add(v: T, marginTop: Int = 8): T {
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = ctx.dp(if (Fresh.on && root.childCount == 0) minOf(marginTop, 4) else marginTop)
        if (Fresh.on) fresh(v, lp)
        root.addView(v, lp)
        return v
    }

    /** New look: secondary buttons and switches of a column are edge-to-edge rows, the main button gets some air. */
    private fun fresh(v: View, lp: LinearLayout.LayoutParams) {
        if (v is LumenButton) {
            if (v.look == BtnStyle.FILLED) { lp.topMargin = maxOf(lp.topMargin, ctx.dp(12)); return }
            if (!v.asRow()) return
        } else if (v !is CheckBox || v.buttonDrawable != null) return
        lp.topMargin = 0
        lp.marginStart = -root.paddingStart
        lp.marginEnd = -root.paddingEnd
        root.clipToPadding = false
    }

    fun title(s: String) = add(text(ctx, Fresh.plain(s), Type.HEADLINE).apply { heading() }, 4)
    /** New look: cards of this column are drawn without a box, from edge to edge (one step of a wizard per screen). */
    var flat = false

    fun h2(s: String) = if (Fresh.on) add(text(ctx, Fresh.plain(s), 15f, bold = true, color = Palette.ACCENT).apply { heading() }, 28) else add(text(ctx, s, Type.TITLE_M, bold = true).apply { heading() }, 24)
    fun p(s: String, size: Float = if (Fresh.on) 16f else Type.BODY, color: Int? = null) = add(text(ctx, s, size, color = color ?: Palette.ON_SURFACE))
    /** Quiet explanation; in the new look a long one shows its first two lines and opens on a tap. */
    fun muted(s: String) = if (Fresh.on && s.length > 130) add(text(ctx, Fresh.plain(s), 14f, color = Palette.MUTED).apply {
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        val arrow = SymDrawable(ctx, "keyboard_arrow_down", Palette.ACCENT, 20)
        setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, arrow, null)
        compoundDrawablePadding = ctx.dp(8)
        minHeight = ctx.dp(48)
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setOnClickListener {
            maxLines = Int.MAX_VALUE
            setCompoundDrawablesRelative(null, null, null, null)
            setOnClickListener(null)
            isClickable = false
        }
    }, 4) else add(text(ctx, Fresh.plain(s), if (Fresh.on) 14f else 13f, color = Palette.MUTED), 4)

    /** "Something is happening" line: status text plus a moving bar (determinate when the text carries "i/n"). */
    fun working(s: String, bold: Boolean = true): Pair<TextView, ProgressBar> {
        val tv = add(text(ctx, s, 14f, bold = bold, color = Palette.ON_SURFACE), 0) as TextView
        val bar = add(busyBar(ctx), 8) as ProgressBar
        bar.layoutParams.height = ctx.dp(4)
        bar.showProgress(s)
        return tv to bar
    }
    fun button(s: String, primary: Boolean = false, style: BtnStyle? = null, onClick: () -> Unit) = add(btn(ctx, s, primary, style, onClick), 4)
    fun check(s: String, value: Boolean, onChange: (Boolean) -> Unit) = add(toggle(ctx, s, value, onChange), 0)
    fun edit(hint: String, value: String = "", multiline: Boolean = false, number: Boolean = false, onEnter: ((String) -> Unit)? = null) =
        add(edt(ctx, hint, value, multiline, number).also { e -> if (onEnter != null && !multiline) e.onEnter(search = false, act = onEnter) })

    /** Up to 7 short options show as chips (one tap); long or numeric lists stay a dropdown. */
    fun <T> spinner(label: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit): View {
        // a long list of choices is one line "what: current value"; the choices open over the screen
        if (Fresh.on && options.isNotEmpty() && !(options.size in 2..5 && options.sumOf { it.second.length } <= 44) && label.isNotBlank()) {
            return bleed(choiceRow(ctx, label, options, selected, onSelect), 4)
        }
        if (Fresh.on) { if (label.isNotBlank()) add(text(ctx, Fresh.plain(label), 14f, bold = true, color = Palette.MUTED), 20) }
        else add(text(ctx, label, Type.LABEL, bold = true, color = Palette.MUTED), 12)
        if (options.size in 2..7 && options.all { it.second.length <= 26 } && options.any { it.first == selected }) {
            return add(choiceChips(ctx, options, selected, onSelect), if (Fresh.on) 8 else 4)
        }
        return add(spin(ctx, options, selected, onSelect), if (Fresh.on) 8 else 4)
    }

    fun chips(chips: List<View>, collapseAfter: Int = 9) = add(chipRow(ctx, chips, collapseAfter), 8)
    fun row(vararg views: View): LinearLayout = add(rowOf(ctx, *views), 4)

    /** M3 filled card, 12dp corners, 16dp inner padding. */
    fun card(build: Col.() -> Unit): LinearLayout {
        val c = Col(ctx)
        if (Fresh.on && flat) {
            c.root.setPadding(root.paddingStart, 0, root.paddingEnd, 0)
            c.build()
            return bleed(c.root)
        }
        c.root.background = ripple(ctx, roundBg(Palette.CARD, if (Fresh.on) 20f else 12f, ctx), Palette.ON_SURFACE)
        if (Fresh.on) c.root.clipToOutline = true
        c.build()
        // a row at the end brings its own air
        if (Fresh.on) (c.root.getChildAt(c.root.childCount - 1) as? LumenButton)?.let { if (it.look != BtnStyle.FILLED) c.root.setPadding(c.root.paddingLeft, c.root.paddingTop, c.root.paddingRight, ctx.dp(6)) }
        return add(c.root, 12)
    }

    /** Expandable section: a header row with a one-line summary; the body is built only when opened. */
    fun section(title: String, summary: String, expanded: Boolean, onToggle: (Boolean) -> Unit, build: Col.() -> Unit) {
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ctx.dp(56)
            background = ripple(ctx, roundBg(0x00000000, 12f, ctx), Palette.ON_SURFACE)
            setPadding(ctx.dp(4), 0, ctx.dp(4), 0)
            val texts = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(ctx, Fresh.plain(title), Type.TITLE_M, bold = !Fresh.on))
                if (!expanded && summary.isNotBlank()) addView(text(ctx, summary, 13f, color = Palette.MUTED))
            }
            addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (Fresh.on) {
                minimumHeight = ctx.dp(64)
                Fresh.symbol(title)?.let { s ->
                    addView(ImageView(ctx).apply { setImageDrawable(SymDrawable(ctx, s, Palette.MUTED)) }, 0,
                        LinearLayout.LayoutParams(ctx.dp(24), ctx.dp(24)).apply { marginEnd = ctx.dp(16) })
                }
                addView(ImageView(ctx).apply { setImageDrawable(SymDrawable(ctx, if (expanded) "keyboard_arrow_up" else "keyboard_arrow_down", Palette.MUTED)) },
                    LinearLayout.LayoutParams(ctx.dp(24), ctx.dp(24)))
            } else addView(text(ctx, if (expanded) "▴" else "▾", 18f, color = Palette.MUTED))
            contentDescription = title + ". " + if (expanded) t("Свернуть", "Collapse") else t("Развернуть", "Expand")
            setOnClickListener { onToggle(!expanded) }
        }
        if (Fresh.on) {
            head.background = ripple(ctx, roundBg(0x00000000, 0f, ctx), Palette.ON_SURFACE)
            head.setPadding(ctx.dp(16), ctx.dp(6), ctx.dp(16), ctx.dp(6))
            bleed(head, 4)
        } else add(head, 16)
        if (expanded) build()
    }

    /** Segmented step indicator (M3 linear progress look). */
    fun steps(current: Int, total: Int) {
        val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 0 until total) {
            val seg = View(ctx).apply { background = roundBg(if (i <= current) Palette.ACCENT else Palette.ACCENT_SOFT, 2f, ctx) }
            val lp = LinearLayout.LayoutParams(0, ctx.dp(4), 1f)
            if (i > 0) lp.marginStart = ctx.dp(4)
            bar.addView(seg, lp)
        }
        add(bar, 4)
    }

    /** Empty state: centred message and an optional call to action. */
    fun empty(title: String, body: String, action: String? = null, onAction: (() -> Unit)? = null) {
        val box = Col(ctx, 24)
        box.root.gravity = Gravity.CENTER_HORIZONTAL
        box.root.background = roundBg(Palette.CARD, 16f, ctx)
        box.add(text(ctx, Fresh.plain(title), if (Fresh.on) 20f else Type.TITLE_M, bold = true).apply { gravity = Gravity.CENTER }, 0)
        box.add(text(ctx, body, Type.BODY, color = Palette.MUTED).apply { gravity = Gravity.CENTER }, 8)
        if (action != null && onAction != null) {
            box.add(btn(ctx, action, primary = true, onClick = onAction), 16).layoutParams =
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dp(16) }
        }
        if (Fresh.on) {
            box.root.background = null
            Fresh.symbol(title)?.let { s -> box.root.addView(symBadge(ctx, s, 72), 0) }
        }
        add(box.root, 16)
    }

    fun divider() = add(View(ctx).apply { setBackgroundColor((Palette.OUTLINE and 0x00FFFFFF) or 0x40000000) }, 16).also {
        it.layoutParams.height = ctx.dp(1)
    }

    fun clear() = root.removeAllViews()
}

/**
 * M3 primary tabs (scrollable): label + 3dp active indicator, bottom divider.
 * The selected tab is scrolled into view, so tabs far to the right are never hidden.
 */
fun tabBar(ctx: Context, tabs: List<String>, selected: Int, onSelect: (Int) -> Unit): View {
    val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    val labels = mutableListOf<TextView>()
    val marks = mutableListOf<View>()
    val scroller = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        setPadding(ctx.dp(8), 0, ctx.dp(8), 0)
        clipToPadding = false
        addView(row)
    }
    fun paint(sel: Int) {
        labels.forEachIndexed { i, l -> l.setTextColor(if (i == sel) Palette.ACCENT else Palette.MUTED) }
        marks.forEachIndexed { i, m -> m.background = if (i == sel) roundBg(Palette.ACCENT, 3f, ctx) else null }
    }
    fun reveal(i: Int) = scroller.post {
        val v = row.getChildAt(i) ?: return@post
        scroller.smoothScrollTo(maxOf(0, v.left - (scroller.width - v.width) / 2), 0)
    }
    tabs.forEachIndexed { i, s ->
        val label = text(ctx, Fresh.plain(s), 14f, bold = true).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
        }
        val mark = View(ctx)
        val cell = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            minimumHeight = ctx.dp(48)
            setPadding(ctx.dp(16), 0, ctx.dp(16), 0)
            background = ripple(ctx, roundBg(0x00000000, 0f, ctx), Palette.ON_SURFACE)
            addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, 0, 1f))
            addView(mark, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dp(3)))
            contentDescription = s
            setOnClickListener {
                paint(i)
                reveal(i)
                onSelect(i)
            }
        }
        labels.add(label)
        marks.add(mark)
        row.addView(cell, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ctx.dp(48)))
    }
    paint(selected)
    reveal(selected)
    return LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(scroller)
        addView(View(ctx).apply { setBackgroundColor((Palette.OUTLINE and 0x00FFFFFF) or 0x40000000) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.dp(1)))
    }
}

fun Activity.scrollPage(col: Col): ScrollView = ScrollView(this).apply {
    isFillViewport = true
    addView(col.root)
}

fun Activity.confirm(title: String, message: String, ok: String = "OK", danger: Boolean = false, onOk: () -> Unit) {
    val d = Dlg(this).setTitle(title).setMessage(message.ifBlank { null })
        .setPositiveButton(ok) { _, _ -> onOk() }
        .setNegativeButton(t("Отмена", "Cancel"), null).show()
    // destructive: the confirming verb in the error colour (M3)
    if (danger || ok == t("Удалить", "Delete") || ok == t("Очистить", "Clear") || ok == t("Сбросить", "Reset")) {
        d.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(Palette.BAD)
    }
}

/** Marks a text as a heading for TalkBack (jump by headings). */
fun TextView.heading() {
    if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
}

/** Keyboard action: Enter runs [act] with the text (search or done), the keyboard hides. */
fun EditText.onEnter(search: Boolean = true, act: (String) -> Unit) {
    imeOptions = if (search) android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH else android.view.inputmethod.EditorInfo.IME_ACTION_DONE
    setOnEditorActionListener { v, actionId, ev ->
        val enter = ev != null && ev.keyCode == android.view.KeyEvent.KEYCODE_ENTER && ev.action == android.view.KeyEvent.ACTION_DOWN
        if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH || actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE || enter) {
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.hideSoftInputFromWindow(v.windowToken, 0)
            act(text.toString())
            true
        } else false
    }
}

fun Activity.prompt(title: String, hint: String, value: String = "", multiline: Boolean = false, onOk: (String) -> Unit) {
    val e = edt(this, hint, value, multiline)
    val box = LinearLayout(this).apply {
        val p = dp(24)
        setPadding(p, dp(8), p, 0)
        addView(e, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    Dlg(this).setTitle(title).setView(box)
        .setPositiveButton("OK") { _, _ -> onOk(e.text.toString()) }
        .setNegativeButton(t("Отмена", "Cancel"), null).show()
}

fun Activity.showText(title: String, body: String) {
    val tv = text(this, body, 14f).apply {
        setTextIsSelectable(true)
        val p = dp(24)
        setPadding(p, dp(8), p, dp(8))
    }
    Dlg(this).setTitle(title).setView(ScrollView(this).apply { addView(tv) })
        .setPositiveButton("OK", null)
        .setNeutralButton(t("Поделиться", "Share")) { _, _ -> shareText(title, body) }
        .setNegativeButton(t("🔊 Озвучить", "🔊 Read aloud")) { _, _ -> TtsActivity.open(this, body, title) }
        .show()
}

fun Context.shareText(subject: String, body: String) {
    val i = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, body)
    startActivity(Intent.createChooser(i, subject).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/**
 * Base activity: M3 colours, top app bar, edge-to-edge insets (required for targetSdk 35),
 * optional extended FAB for the primary action of the screen.
 */
abstract class LumenBase : Activity() {
    /** Lumen Studio: the screen in the chosen interface language (dates, system dialogs, RTL for Arabic). */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        if (!Flavor.STUDIO) return
        try {
            Lumen.init(newBase)
            val loc = java.util.Locale.forLanguageTag(Settings.lang)
            // a delta: Configuration() is all "undefined", so font scale, night mode, orientation stay the system's
            val cfg = Configuration()
            cfg.fontScale = 0f
            cfg.setLocale(loc)
            cfg.setLayoutDirection(loc)
            applyOverrideConfiguration(cfg)
        } catch (e: Exception) {
            L.w("i18n", "locale: ${e.message}")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Lumen.init(this)
        Palette.init(this)
        look = Settings.design
        Fresh.theme(this).takeIf { it != 0 }?.let { setTheme(it) }
        super.onCreate(savedInstanceState)
        if (Flavor.STUDIO) {
            window.decorView.layoutDirection = if (I18n.rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            if (savedInstanceState == null) {
                if (I18n.needsAsk()) I18n.ask(this)
                else if (I18n.needsMachine()) I18n.offerMachine(this) { recreate() }
            }
        }
        actionBar?.hide()
        @Suppress("DEPRECATION")
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Palette.SURFACE
        window.setBackgroundDrawable(Palette.background())
        if (!isNight()) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                (if (Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
        }
    }

    /** Design this screen was built with: after a switch in Settings the screens below rebuild themselves ([onResume]). */
    private var look = ""

    /** Set by a tap on "⋮": the menu that opens next also offers the help of the screen. */
    private var menuHelp = false
    fun takeHelp(): Boolean = menuHelp.also { menuHelp = false }
    /** Music being tried in [musicPicker]; silent when the screen is left. */
    internal var musicTry: MusicTry? = null
    private var soundPicked: (() -> Unit)? = null

    /** A sound file of the phone into [MusicLib]; [then] when it is there. */
    internal fun pickSound(then: () -> Unit) {
        soundPicked = then
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("audio/*"), REQ_SOUND)
        } catch (e: Exception) {
            err(e)
        }
    }

    private fun soundChosen(resultCode: Int, data: android.content.Intent?) {
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        val then = soundPicked
        soundPicked = null
        val app = applicationContext
        toast(t("Копирую…", "Copying…"))
        Lumen.async({ MusicLib.import(app, uri) }, { err(it) }) { x ->
            toast(t("Добавлено в «Мою музыку»: ", "Added to \"My music\": ") + x.name)
            if (!isDestroyed) then?.invoke()
        }
    }

    private var pageScroll: ScrollView? = null
    private var pageKey: String? = null
    private val scrollMemo = ScrollMemo()

    /** Texts of the selected tabs / nav items inside [v]: part of the page key. */
    private fun selectedLabels(v: View?): String {
        val out = StringBuilder()
        fun walk(x: View) {
            if (x is TextView && x.isSelected) out.append(x.text).append(';')
            if (x is ViewGroup) for (i in 0 until x.childCount) walk(x.getChildAt(i))
        }
        v?.let { walk(it) }
        return out.toString()
    }

    /**
     * Scrolls [sv] to [y] once laid out; content that grows a moment later (loaded rows) is followed for up to 1.5 s,
     * unless the user touches the page first.
     */
    private fun restoreScroll(sv: ScrollView, y: Int, ownTouch: Boolean) {
        val until = System.currentTimeMillis() + 1500
        var done = false
        val child = sv.getChildAt(0)
        val listener = object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, tp: Int, r: Int, b: Int, ol: Int, ot: Int, orr: Int, ob: Int) {
                if (done || System.currentTimeMillis() > until) { done = true; v.removeOnLayoutChangeListener(this); return }
                sv.scrollTo(0, y)
                if (sv.scrollY >= y) { done = true; v.removeOnLayoutChangeListener(this) }
            }
        }
        child?.addOnLayoutChangeListener(listener)
        if (ownTouch) sv.setOnTouchListener { _, _ -> if (!done) { done = true; child?.removeOnLayoutChangeListener(listener) }; false }
        sv.post { if (!done) sv.scrollTo(0, y) }
    }
    private var pageFooter: View? = null

    // ---------- snackbar, undo, remembered fields (UX_AUDIT stage 1) ----------

    private val undoSlot = UndoSlot()
    private var snackView: View? = null
    private var snackText = ""
    private var snackAt = 0L
    private var openSheets = 0
    private val snackHide = Runnable { hideSnack(timeout = true) }
    private var snackTimeout: (() -> Unit)? = null

    /** A snackbar can show: the screen is up and no bottom sheet covers its bottom edge. */
    fun canSnack(): Boolean = !isFinishing && !isDestroyed && openSheets == 0 && window?.decorView?.isAttachedToWindow == true &&
        android.os.Looper.myLooper() == android.os.Looper.getMainLooper()

    /**
     * M3 snackbar over the bottom of the screen (above the navigation bar and footer): a message and an optional action.
     * One at a time; 4 s, or 8 s with an action. [onTimeout] runs when it goes away without the action.
     */
    fun snack(msg: String, action: String? = null, onTimeout: (() -> Unit)? = null, onAction: (() -> Unit)? = null) {
        if (!canSnack()) {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            onTimeout?.invoke()
            return
        }
        hideSnack(timeout = true)
        val content = findViewById<ViewGroup>(android.R.id.content) ?: return
        val inverse = if (isNight()) 0xFFE6E0E9.toInt() else 0xFF322F35.toInt()
        val onInverse = if (isNight()) 0xFF322F35.toInt() else 0xFFF5EFF7.toInt()
        val actionColor = if (isNight()) 0xFF6750A4.toInt() else 0xFFD0BCFF.toInt()
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            background = roundBg(inverse, if (Fresh.on) 14f else 4f, this@LumenBase)
            elevation = dp(6).toFloat()
            setPadding(dp(16), dp(4), dp(8), dp(4))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        bar.addView(text(this, Fresh.plain(msg), 14f, color = onInverse).apply {
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(10), dp(8), dp(10))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (action != null && onAction != null) {
            bar.addView(text(this, action, 14f, bold = true, color = actionColor).apply {
                gravity = Gravity.CENTER
                minHeight = dp(48)
                minWidth = dp(48)
                setPadding(dp(12), 0, dp(12), 0)
                background = ripple(this@LumenBase, roundBg(0x00000000, 20f, this@LumenBase), onInverse)
                setOnClickListener {
                    snackTimeout = null
                    hideSnack(timeout = false)
                    onAction()
                }
            })
        }
        // tap on the message or a sideways swipe dismisses it
        var downX = 0f
        bar.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> downX = e.rawX
                android.view.MotionEvent.ACTION_MOVE -> v.translationX = e.rawX - downX
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (kotlin.math.abs(v.translationX) > v.width / 3 || kotlin.math.abs(e.rawX - downX) < dp(8)) hideSnack(timeout = true)
                    else v.animate().translationX(0f).setDuration(150).start()
                }
            }
            true
        }
        @Suppress("DEPRECATION")
        val navInset = window.decorView.rootWindowInsets?.systemWindowInsetBottom ?: 0
        val footerH = pageFooter?.takeIf { it.isShown }?.height ?: 0
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        lp.setMargins(dp(12), 0, dp(12), dp(12) + navInset + footerH)
        content.addView(bar, lp)
        bar.alpha = 0f
        bar.translationY = dp(16).toFloat()
        bar.animate().alpha(1f).translationY(0f).setDuration(180).start()
        snackView = bar
        snackText = msg
        snackAt = System.currentTimeMillis()
        snackTimeout = onTimeout
        bar.postDelayed(snackHide, if (action != null) 8000L else 4000L)
    }

    private fun hideSnack(timeout: Boolean) {
        val v = snackView ?: return
        snackView = null
        v.removeCallbacks(snackHide)
        (v.parent as? ViewGroup)?.removeView(v)
        val cb = snackTimeout
        snackTimeout = null
        if (timeout) cb?.invoke()
    }

    /**
     * An action applied at once with "Undo" in a snackbar. [revert] puts things back; [commit] makes it final
     * (snackbar gone, another undoable action, or the screen left).
     */
    fun undoable(message: String, apply: () -> Unit, revert: () -> Unit, commit: () -> Unit = {}) {
        apply()
        val id = undoSlot.push(message, revert, commit)
        snack(message, t("Отменить", "Undo"), onTimeout = { undoSlot.commit(id) }) {
            if (undoSlot.undo(id)) announce(t("Отменено", "Undone"))
        }
    }

    /** Spoken by TalkBack without moving focus. */
    fun announce(s: String) = window?.decorView?.announceForAccessibility(s)

    override fun onPause() {
        musicTry?.stop()
        // a message shown just before leaving the screen would be lost: hand it to the system toast
        if (snackView != null && System.currentTimeMillis() - snackAt < 1500) Toast.makeText(this, snackText, Toast.LENGTH_LONG).show()
        visible = maxOf(0, visible - 1)
        super.onPause()
    }

    override fun onStop() {
        undoSlot.commit()
        super.onStop()
    }

    override fun finish() {
        if (snackView != null && System.currentTimeMillis() - snackAt < 1500) Toast.makeText(this, snackText, Toast.LENGTH_LONG).show()
        hideSnack(timeout = true)
        undoSlot.commit()
        super.finish()
    }

    /** All text fields of the screen, in layout order. */
    private fun fields(v: View?, out: MutableList<EditText>) {
        when (v) {
            is EditText -> out.add(v)
            is ViewGroup -> for (i in 0 until v.childCount) fields(v.getChildAt(i), out)
        }
    }

    private fun EditText.isPassword(): Boolean {
        val c = inputType and InputType.TYPE_MASK_VARIATION
        return c == InputType.TYPE_TEXT_VARIATION_PASSWORD || c == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            c == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || c == InputType.TYPE_NUMBER_VARIATION_PASSWORD
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        runCatching {
            val list = ArrayList<EditText>()
            fields(findViewById(android.R.id.content), list)
            val kept = FieldMemo.keep(list.filter { !FieldMemo.sensitive(it.hint?.toString().orEmpty(), it.isPassword()) }
                .map { (it.hint?.toString().orEmpty()) to it.text.toString() })
            outState.putStringArrayList("lumen.f.h", ArrayList(kept.map { it.first }))
            outState.putStringArrayList("lumen.f.v", ArrayList(kept.map { it.second }))
            outState.putInt("lumen.scroll", pageScroll?.scrollY ?: 0)
        }
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        val hs = savedInstanceState.getStringArrayList("lumen.f.h") ?: return
        val vs = savedInstanceState.getStringArrayList("lumen.f.v") ?: return
        val y = savedInstanceState.getInt("lumen.scroll", 0)
        // after the first render (screens build their views in onCreate / onResume)
        window.decorView.post {
            runCatching {
                val list = ArrayList<EditText>()
                fields(findViewById(android.R.id.content), list)
                val back = FieldMemo.match(hs.zip(vs), list.map { it.hint?.toString().orEmpty() })
                list.forEachIndexed { i, e ->
                    val v = back[i] ?: return@forEachIndexed
                    if (v.isNotEmpty() && v != e.text.toString() && !e.isPassword()) e.setText(v)
                }
                if (y > 0) pageScroll?.scrollTo(0, y)
            }
        }
    }

    /** Receiver of the next dictation result (see [listen] in AskAi.kt). */
    var voiceCallback: ((String) -> Unit)? = null

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SOUND) return soundChosen(resultCode, data)
        if (requestCode != AskAi.REQ_VOICE) return
        val cb = voiceCallback
        voiceCallback = null
        if (resultCode == RESULT_OK) {
            AskAi.spoken(data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS))?.let { cb?.invoke(it) }
        }
    }

    /** The app-bar arrow; screens with inner levels override it. */
    open fun navigateUp() = finish()

    /** Help section opened by the "?" in the top bar of this screen. */
    open val helpTopic: String get() = HelpMap.topicFor(javaClass.simpleName)

    /** M3 small top app bar: navigation icon, title, trailing action icons. */
    private fun appBar(title: String, back: Boolean, actions: List<Pair<String, () -> Unit>>): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(4), 0, dp(4), 0)
            if (Palette.gradient == null) setBackgroundColor(Palette.SURFACE)
        }
        val size = dp(48)
        if (back) bar.addView(iconBtn(this, "←") { navigateUp() }, LinearLayout.LayoutParams(size, size))
        val main = Fresh.on && !back
        if (main) bar.minimumHeight = dp(72)
        val tv = text(this, Fresh.plain(title), if (main) 28f else if (Fresh.on) 20f else Type.TITLE_L, bold = Fresh.on).apply {
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(if (back) dp(4) else dp(12), 0, 0, 0)
        }
        bar.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val menu = Fresh.on && this !is HelpActivity && actions.any { it.first == "⋮" }
        actions.forEach { (glyph, cb) ->
            val act = if (menu && glyph == "⋮") ({ menuHelp = true; cb() }) else cb
            bar.addView(iconBtn(this, glyph, onClick = act), LinearLayout.LayoutParams(size, size))
        }
        // every screen gets its help; the help screen itself does not need one
        if (this !is HelpActivity && !menu && actions.none { it.first == "?" }) {
            bar.addView(iconBtn(this, "?") { HelpActivity.open(this, helpTopic) }, LinearLayout.LayoutParams(size, size))
        }
        return bar
    }

    /**
     * Sets the screen: top app bar + optional fixed header (e.g. tabs) + scrolling content + optional FAB.
     */
    fun page(
        title: String,
        content: View,
        back: Boolean = true,
        actions: List<Pair<String, () -> Unit>> = emptyList(),
        header: View? = null,
        fab: Pair<String, () -> Unit>? = null,
        scroll: Boolean = true,
        footer: View? = null,
        keepScroll: Boolean = false,
        footerExtra: Int = 0
    ) {
        // views may be reused between re-renders (e.g. the graph view): detach them from the old layout first
        (content.parent as? ViewGroup)?.removeView(content)
        header?.let { h -> (h.parent as? ViewGroup)?.removeView(h) }
        footer?.let { f -> (f.parent as? ViewGroup)?.removeView(f) }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (Palette.gradient == null) setBackgroundColor(Palette.SURFACE)
        }
        column.addView(appBar(title, back, actions))
        header?.let { column.addView(it) }
        // same view (title + selected tabs) keeps its place after a tap; each tab remembers its own
        val key = title + "|" + selectedLabels(header) + "|" + selectedLabels(footer)
        val prevY = scrollMemo.target(pageKey, key, pageScroll?.scrollY ?: 0, keepScroll)
        pageKey = key
        val body = if (!scroll || content is ScrollView) content else ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        pageScroll = body as? ScrollView
        if (prevY > 0) pageScroll?.let { restoreScroll(it, prevY, ownTouch = body !== content) }
        column.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        footer?.let { column.addView(it) }
        pageFooter = footer
        val frame = FrameLayout(this).apply { background = Palette.background() }
        frame.addView(column)
        if (fab != null && Fresh.on && !(footer != null && !back)) {
            // the main action of the screen: always in the same place, never over the content
            val b = btn(this, fab.first.replace("  ", " "), primary = true) { fab.second() }
            val holder = FrameLayout(this).apply {
                setPadding(dp(16), dp(8), dp(16), dp(if (footer == null) 12 else 8))
                addView(b, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            column.addView(holder, column.indexOfChild(body) + 1)
        } else if (fab != null) {
            val f = label(this, fab.first.replace("  ", " "), 16f, bold = true, color = Palette.ON_FAB).apply {
                gravity = Gravity.CENTER
                minHeight = dp(56)
                setPadding(dp(20), 0, dp(20), 0)
                background = ripple(this@LumenBase, roundBg(Palette.FAB, 16f, this@LumenBase), Palette.ON_FAB)
                elevation = dp(6).toFloat()
                setOnClickListener { fab.second() }
            }
            val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(56), Gravity.BOTTOM or Gravity.END)
            lp.setMargins(dp(16), dp(16), dp(16), dp(16) + if (footer != null) dp(80) + footerExtra else 0)
            frame.addView(f, lp)
            // leave room so the FAB never covers the last item
            if (scroll) (content as? ViewGroup)?.let { it.setPadding(it.paddingLeft, it.paddingTop, it.paddingRight, it.paddingBottom + dp(88)) }
        }
        // edge-to-edge: pad by system bar insets
        frame.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
        setContentView(frame)
        frame.requestApplyInsets()
    }

    /** M3 bottom sheet: a titled panel pinned to the bottom edge; [build] fills it and gets a dismiss callback. */
    fun bottomSheet(title: String, onDismiss: () -> Unit = {}, build: Col.(dismiss: () -> Unit) -> Unit) {
        val dialog = android.app.Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val c = Col(this, 20)
        c.root.background = roundBg(Palette.SHEET, 28f, this)
        c.add(text(this, Fresh.plain(title), Type.TITLE_L, bold = Fresh.on), 0)
        c.build { dialog.dismiss() }
        val scroll = ScrollView(this).apply { addView(c.root) }
        dialog.setContentView(scroll)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0x00000000))
            setGravity(Gravity.BOTTOM)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.setOnDismissListener {
            openSheets = maxOf(0, openSheets - 1)
            onDismiss()
        }
        openSheets++
        dialog.show()
    }

    /** Shows an error, logs it, and offers to share a developer report. */
    fun err(t: Throwable) = err(t, null)

    /** Shows an error with "Retry" ([retry] repeats the failed action), a report and the last AI answer. */
    fun err(t: Throwable, retry: (() -> Unit)?) {
        if (t is java.util.concurrent.CancellationException) {
            if (!isFinishing && !isDestroyed) toast(t("Задача остановлена", "Task stopped"))
            return
        }
        val msg = (t.message ?: t.javaClass.simpleName).take(500)
        L.e("ui", "${javaClass.simpleName}: $msg", t)
        // the screen may be gone by the time a background job fails: no window to attach a dialog to
        if (isFinishing || isDestroyed) return
        Dlg(this).setTitle(t("Ошибка", "Error")).setMessage(msg)
            .also { b -> if (retry != null) b.setPositiveButton(t("Повторить", "Retry")) { _, _ -> retry() } else b.setPositiveButton("OK", null) }
            .setNeutralButton(t("Отчёт", "Report")) { _, _ ->
                shareText("Lumen report", L.report(this, t, "screen: ${javaClass.simpleName}", errorsOnly = true, maxLines = 150))
            }
            .also { b ->
                // any recent AI answer (incl. cut-off / invalid) can be opened right from the error
                val last = AiJournal.latest()?.takeIf { System.currentTimeMillis() - it.at < 10 * 60_000 }
                if (last != null) b.setNegativeButton(t("Ответ AI", "AI answer")) { _, _ -> AiJournalActivity.open(this, id = last.id) }
            }.show()
    }

    override fun onResume() {
        super.onResume()
        visible++
        menuHelp = false
        if (look.isNotEmpty() && look != Settings.design) window.decorView.post { if (!isFinishing && !isDestroyed) recreate() }
        L.d("ui", "open ${javaClass.simpleName}")
    }

    companion object {
        private const val REQ_SOUND = 7741
        /** Lumen screens currently on top; the AI send review opens by itself only while one is visible. */
        @Volatile var visible = 0
    }
}

/** List row of a video: small thumbnail, title (2 lines), channel and a metrics line; with [url] a "⋮" button (background / download). */
fun videoListRow(ctx: Context, thumb: String, title: String, sub: String, meta: String, url: String = "", onClick: () -> Unit): LinearLayout {
    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = ripple(ctx, roundBg(if (Fresh.on) 0x00000000 else Palette.CARD, if (Fresh.on) 16f else 12f, ctx), Palette.ON_SURFACE)
        if (Fresh.on) setPadding(0, ctx.dp(8), ctx.dp(8), ctx.dp(8)) else setPadding(ctx.dp(8), ctx.dp(8), ctx.dp(12), ctx.dp(8))
        setOnClickListener { onClick() }
    }
    val img = ImageView(ctx).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = roundBg(Palette.ACCENT_SOFT, if (Fresh.on) 12f else 8f, ctx)
        clipToOutline = true
        contentDescription = title
    }
    row.addView(img, LinearLayout.LayoutParams(ctx.dp(if (Fresh.on) 120 else 96), ctx.dp(if (Fresh.on) 68 else 54)).apply { marginEnd = ctx.dp(12) })
    Thumbs.load(img, thumb)
    val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    info.addView(text(ctx, title, if (Fresh.on) 15f else 14f, bold = true).apply {
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    })
    if (sub.isNotBlank()) info.addView(text(ctx, sub, if (Fresh.on) 13f else 12f, color = Palette.MUTED).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
    if (meta.isNotBlank()) info.addView(text(ctx, meta, if (Fresh.on) 13f else 12f, color = Palette.MUTED))
    row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
    if (url.isNotBlank()) {
        row.setPadding(if (Fresh.on) 0 else ctx.dp(8), ctx.dp(8), 0, ctx.dp(8))
        row.addView(mediaBtn(ctx, url, title), LinearLayout.LayoutParams(ctx.dp(44), ctx.dp(48)))
    }
    return row
}

/** Minimal async thumbnail loader with a memory cache. */
object Thumbs {
    private val pool = Executors.newFixedThreadPool(4)
    private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun load(iv: ImageView, url: String) {
        iv.tag = url
        if (url.isEmpty()) {
            iv.setImageDrawable(null)
            return
        }
        cache.get(url)?.let {
            iv.setImageBitmap(it)
            return
        }
        iv.setImageDrawable(null)
        pool.execute {
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 15000
                c.readTimeout = 15000
                val opts = BitmapFactory.Options().apply { inSampleSize = if (url.contains("mqdefault")) 1 else 2 }
                val bmp = c.inputStream.use { BitmapFactory.decodeStream(it, null, opts) }
                if (bmp != null) {
                    cache.put(url, bmp)
                    Lumen.ui { if (iv.tag == url) iv.setImageBitmap(bmp) }
                }
            } catch (e: Exception) {
                // thumbnails are optional
            }
        }
    }
}


/** Parses "3/10"-style counters out of progress messages. */
object ProgressText {
    private val rx = Regex("""(\d+)\s*/\s*(\d+)""")

    /** Fraction 0..1 from the last "done/total" in [s]; null when absent or nonsensical. */
    fun fraction(s: String): Float? {
        val m = rx.findAll(s).lastOrNull() ?: return null
        val done = m.groupValues[1].toLongOrNull() ?: return null
        val total = m.groupValues[2].toLongOrNull() ?: return null
        if (total <= 0 || done > total) return null
        return done.toFloat() / total
    }
}

/** Thin M3-style linear progress; indeterminate until [showProgress] finds a counter. */
fun busyBar(ctx: Context): ProgressBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
    max = 1000
    isIndeterminate = true
    indeterminateTintList = ColorStateList.valueOf(Palette.ACCENT)
    progressTintList = ColorStateList.valueOf(Palette.ACCENT)
    progressBackgroundTintList = ColorStateList.valueOf(Palette.ACCENT_SOFT)
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

/** Switches the bar between determinate (message has "i/n") and indeterminate. */
fun ProgressBar.showProgress(message: String) {
    val f = ProgressText.fraction(message)
    if (f == null) {
        if (!isIndeterminate) isIndeterminate = true
    } else {
        if (isIndeterminate) isIndeterminate = false
        progress = (f * max).toInt()
    }
}

/**
 * Sideways swipe on a row inside a vertical list: the row follows the finger; past a third of its width
 * it slides out and [onSwiped] runs (direction -1 left, 1 right), otherwise it springs back. Taps and long presses still work.
 */
fun View.onSwipe(onSwiped: (Int) -> Unit) {
    val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    var x0 = 0f
    var y0 = 0f
    var dragging = false
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                x0 = e.rawX; y0 = e.rawY; dragging = false
                false
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - x0
                val dy = e.rawY - y0
                if (!dragging && kotlin.math.abs(dx) > slop * 2 && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f) {
                    dragging = true
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    v.cancelLongPress()
                    v.isPressed = false
                }
                if (dragging) {
                    v.translationX = dx
                    v.alpha = 1f - minOf(0.6f, kotlin.math.abs(dx) / v.width.coerceAtLeast(1))
                }
                dragging
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return@setOnTouchListener false
                dragging = false
                val dx = v.translationX
                if (e.actionMasked == android.view.MotionEvent.ACTION_UP && kotlin.math.abs(dx) > v.width / 3f) {
                    val dir = if (dx < 0) -1 else 1
                    v.animate().translationX(dir * v.width.toFloat()).alpha(0f).setDuration(160).withEndAction {
                        onSwiped(dir)
                    }.start()
                } else v.animate().translationX(0f).alpha(1f).setDuration(160).start()
                true
            }
            else -> dragging
        }
    }
}
