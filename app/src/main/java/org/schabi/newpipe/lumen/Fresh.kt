/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.ReplacementSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.PathParser

/**
 * The new look of Lumen (default) next to the classic one. Every shared widget of Ui.kt asks [on]; the classic branch stays
 * as it was, so switching in Settings brings the old look and the old screens back completely.
 */
object Fresh {
    const val NEW = "new"
    const val CLASSIC = "classic"

    /** The new design is active. */
    val on: Boolean get() = LumenEnv.ready && Settings.design != CLASSIC

    /** Colour roles of the new look: background, container, high container, ink, muted, primary, on primary, soft, on soft, field outline. */
    class Scheme(val bg: Int, val box: Int, val high: Int, val ink: Int, val muted: Int, val primary: Int, val onPrimary: Int,
        val soft: Int, val onSoft: Int, val outline: Int, val bad: Int, val ok: Int, val warn: Int)

    val LIGHT = Scheme(0xFFFFFFFF.toInt(), 0xFFF2F4FA.toInt(), 0xFFE6EAF4.toInt(), 0xFF1A1C20.toInt(), 0xFF565B66.toInt(), 0xFF1F5FBF.toInt(),
        0xFFFFFFFF.toInt(), 0xFFD8E5FC.toInt(), 0xFF0B2D63.toInt(), 0xFF868B97.toInt(), 0xFFB3261E.toInt(), 0xFF22703B.toInt(), 0xFF8A5300.toInt())
    val DARK = Scheme(0xFF111318.toInt(), 0xFF1D2026.toInt(), 0xFF2A2E37.toInt(), 0xFFE3E5EB.toInt(), 0xFFA9AFBB.toInt(), 0xFFA9C7FF.toInt(),
        0xFF0A305F.toInt(), 0xFF254777.toInt(), 0xFFD8E5FC.toInt(), 0xFF7C8290.toInt(), 0xFFFFB4AB.toInt(), 0xFF81C995.toInt(), 0xFFFFCC80.toInt())

    /** Container / content pairs of the coloured tiles, light then dark. */
    val TILES_LIGHT = listOf(0xFFFFCFAE to 0xFF4A1F00, 0xFFC3DCFF to 0xFF00275A, 0xFFF3E08A to 0xFF3A3000, 0xFFA6EFE4 to 0xFF00302B)
        .map { it.first.toInt() to it.second.toInt() }
    val TILES_DARK = listOf(0xFF6B3410 to 0xFFFFDCC4, 0xFF1B3F73 to 0xFFD6E6FF, 0xFF524600 to 0xFFFAE98F, 0xFF00504A to 0xFFA6EFE4)
        .map { it.first.toInt() to it.second.toInt() }

    /** Characters that lead a label as decoration: arrows, technical signs, shapes, dingbats, emoji — not punctuation, maths or money. */
    private fun deco(cp: Int) = cp == 0xFE0F || cp == 0x200D || cp == 0x20E3 || cp == 0xFF0B || cp in 0x2190..0x21FF ||
        cp in 0x2300..0x23FF || cp in 0x2500..0x2604 || cp in 0x2606..0x27BF || cp in 0x27E6..0x27FF || cp in 0x2295..0x229F || cp == 0x2261 || cp == 0x2039 || cp == 0x203A || cp in 0x2900..0x2BFF || cp in 0x1F000..0x1FAFF

    /** "🔎 Найти  →" → ("🔎", "Найти"): the leading sign and the words; the sign is null when there is none. */
    fun split(s: String): Pair<String?, String> {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (!deco(cp) && !(i > 0 && cp == ' '.code)) break
            i += Character.charCount(cp)
        }
        if (i == 0 || (i < s.length && s[i - 1] != ' ')) return null to s
        val sign = s.substring(0, i).trim().substringBefore(' ')
        return sign to s.substring(i).trimEnd('→', ' ')
    }

    /** The words of a UI label without its leading emoji (new look), unchanged in the classic one. A sentence about a sign ("⋮ in the top bar…") keeps it. */
    fun plain(s: String): String = if (on) split(s).let { (e, r) -> if (e == null || r.isBlank() || (r.length > 40 && r[0].isLowerCase())) s else r } else s

    /** Symbol name for a UI label or a lone glyph, null when it has none. */
    fun symbol(s: String): String? = split(s).first?.let { Sym.of(it) }

    private const val GAP = 10

    /** The label with its emoji replaced by a line symbol of the text colour; [keepLone] leaves a lone emoji alone (stickers). */
    fun decorate(ctx: Context, src: CharSequence, iconDp: Int, keepLone: Boolean, forced: String? = null): CharSequence {
        if (!on || src is Spanned) return src
        val s = src.toString()
        val (sign, all) = split(s)
        val tail = TAILS[all.lastOrNull()]?.takeIf { all.length > 1 }
        if (sign == null && forced == null && tail == null) return src
        val name = forced ?: Sym.of(sign.orEmpty())
        if (all.isBlank() && (keepLone || name == null)) return src
        val words = if (tail == null) all else all.dropLast(1).trimEnd() + "\u00A0\uFFFC"
        if (name == null && tail == null) return words
        val out = SpannableString((if (name == null) "" else "\uFFFC") + words)
        if (name != null) out.setSpan(SymSpan(ctx, name, iconDp, if (words.isBlank()) 0 else GAP), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (tail != null) out.setSpan(SymSpan(ctx, tail, 18, 0), out.length - 1, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return out
    }

    fun tileColors(i: Int, night: Boolean): Pair<Int, Int> = (if (night) TILES_DARK else TILES_LIGHT)[i % TILES_LIGHT.size]

    /** Signs at the end of a label: a list opens, another app opens. */
    private val TAILS = mapOf('▾' to "keyboard_arrow_down", '↗' to "open_in_new")

    private val AI = Regex("(?<![A-Za-z] )(?<![A-Za-z])AI(?![A-Za-z])(?! [A-Z][a-z])")

    /** One word for one thing: the Russian texts of the new look say "ИИ" everywhere. */
    fun ru(s: String): String = if (s.contains("AI") && on) AI.replace(s, "ИИ") else s

    /** Theme of the windows ([dialog]: of the dialogs) of the new look; 0 is the one from the manifest. */
    fun theme(ctx: Context, dialog: Boolean = false): Int = if (!on) 0 else ctx.resources.getIdentifier(
        (if (ctx.isNight()) "LumenFreshDark" else "LumenFreshLight") + if (dialog) "Dialog" else "", "style", ctx.packageName)
}

/** A Material symbol as a drawable of [sizeDp]. */
class SymDrawable(ctx: Context, name: String, color: Int, sizeDp: Int = 24) : Drawable() {
    private val px = ctx.dp(sizeDp)
    private val path: Path? = Sym.path(name)?.let { PathParser.createPathFromPathData(it) }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    override fun draw(canvas: Canvas) {
        val p = path ?: return
        val side = minOf(bounds.width(), bounds.height()).toFloat()
        canvas.save()
        canvas.translate(bounds.exactCenterX() - side / 2, bounds.exactCenterY() - side / 2)
        canvas.scale(side / 960f, side / 960f)
        canvas.translate(0f, 960f)
        canvas.drawPath(p, paint)
        canvas.restore()
    }

    override fun getIntrinsicWidth() = px
    override fun getIntrinsicHeight() = px
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Symbol inside a line of text, centred on the capitals and painted with the colour of the text. */
class SymSpan(ctx: Context, name: String, sizeDp: Int, gapDp: Int) : ReplacementSpan() {
    private val px = ctx.dp(sizeDp)
    private val gap = if (gapDp == 0) 0 else ctx.dp(gapDp)
    private val path: Path? = Sym.path(name)?.let { PathParser.createPathFromPathData(it) }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun getSize(p: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        fm?.let {
            val m = p.fontMetricsInt
            val mid = (m.ascent + m.descent) / 2
            it.ascent = minOf(m.ascent, mid - px / 2); it.descent = maxOf(m.descent, mid + px / 2)
            it.top = it.ascent; it.bottom = it.descent
        }
        return px + gap
    }

    override fun draw(c: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
        val sh = path ?: return
        val m = p.fontMetricsInt
        paint.color = p.color
        c.save()
        c.translate(x, y + (m.ascent + m.descent) / 2f - px / 2f)
        c.scale(px / 960f, px / 960f)
        c.translate(0f, 960f)
        c.drawPath(sh, paint)
        c.restore()
    }
}

/** Button of the kit: turns emoji labels into symbols and can become a list row ([asRow]) inside a column. */
class LumenButton(ctx: Context, val look: BtnStyle) : Button(ctx) {
    private var row = false

    /** The label as the screen gave it, with its emoji. */
    private var original: String = ""

    override fun setText(text: CharSequence?, type: BufferType?) {
        // runs from the super constructor too, before the fields exist
        val s = text ?: ""
        if (s !is Spanned) original = s.toString()
        if (row) paintRow(s.toString()) else super.setText(Fresh.decorate(context, s, 20, keepLone = false), type)
        if (Fresh.on) A11yText.label(s.toString())?.let { contentDescription = it }
    }

    private fun paintRow(s: String) {
        val (sign, plain) = Fresh.split(s)
        val name = sign?.let { Sym.of(it) }
        val out = plain.endsWith("↗")
        super.setText(plain.removeSuffix("↗").trimEnd(), BufferType.NORMAL)
        val lead = name?.let { SymDrawable(context, it, if (look == BtnStyle.TEXT) Palette.ACCENT else Palette.MUTED) }
        val end = if (out) SymDrawable(context, "open_in_new", Palette.MUTED, 20) else if (name == null && look != BtnStyle.TEXT) SymDrawable(context, "chevron_right", Palette.MUTED, 22) else null
        setCompoundDrawablesRelativeWithIntrinsicBounds(lead, null, end, null)
    }

    /** A secondary action in a column: an edge-to-edge list row with a symbol instead of one more pill. */
    fun asRow(): Boolean {
        if (row) return true
        val lead = original
        if (look == BtnStyle.FILLED || lead.isBlank() || A11yText.glyphOnly(lead)) return false
        row = true
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        textSize = sp(16f)
        typeface = android.graphics.Typeface.DEFAULT
        minHeight = context.dp(56)
        minimumHeight = context.dp(56)
        compoundDrawablePadding = context.dp(16)
        setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(8))
        val fg = if (look == BtnStyle.TEXT) Palette.ACCENT else Palette.ON_SURFACE
        setTextColor(fg)
        background = ripple(context, roundBg(0x00000000, 0f, context), fg)
        paintRow(lead)
        return true
    }

}

/** Text of the kit whose leading emoji becomes a symbol; used by chips and captions. */
class LumenLabel(ctx: Context, private val iconDp: Int = 18, private val lone: Boolean = true, private val forced: String? = null) : TextView(ctx) {
    override fun setText(text: CharSequence?, type: BufferType?) {
        // from the super constructor the fields are still zero: that call always carries an empty text
        if (text.isNullOrEmpty()) super.setText(text, type)
        else super.setText(Fresh.decorate(context, text, iconDp, lone, forced), type)
    }
}

/** Caption with a symbol in place of its emoji (the classic look keeps the emoji). */
fun label(ctx: Context, s: String, size: Float = Type.BODY, bold: Boolean = false, color: Int = Palette.ON_SURFACE): TextView =
    if (!Fresh.on) text(ctx, s, size, bold, color) else LumenLabel(ctx, if (size >= 16f) 22 else 18, lone = false).apply {
        text = s
        textSize = sp(size)
        setTextColor(color)
        setLineSpacing(0f, 1.15f)
        if (bold) typeface = Type.medium
        A11yText.label(s)?.let { contentDescription = it }
    }

/** A lone sign of a tool ("✂", "⏸"): the symbol in the new look, the sign itself in the classic one; follows later changes of the text. */
fun glyph(ctx: Context, s: String, size: Float, bold: Boolean = false, color: Int = Palette.ON_SURFACE): TextView =
    if (!Fresh.on) text(ctx, s, size, bold, color) else LumenLabel(ctx, size.toInt() + 4, lone = false).apply {
        textSize = sp(size)
        setTextColor(color)
        text = s
        if (bold) typeface = Type.medium
        A11yText.label(s)?.let { contentDescription = it }
    }

/** Switch drawn at the end of a [chk] row; follows the checked state of the box. */
class SwitchDrawable(private val ctx: Context) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var checked = false

    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean {
        val now = state.contains(android.R.attr.state_checked)
        if (now == checked) return false
        checked = now
        invalidateSelf()
        return true
    }

    override fun draw(c: Canvas) {
        val w = ctx.dp(48).toFloat()
        val h = ctx.dp(28).toFloat()
        val x = bounds.exactCenterX() - w / 2
        val y = bounds.exactCenterY() - h / 2
        r.set(x, y, x + w, y + h)
        p.style = Paint.Style.FILL
        p.color = if (checked) Palette.ACCENT else Palette.HIGH
        c.drawRoundRect(r, h / 2, h / 2, p)
        if (!checked) {
            val s = ctx.dp(1).toFloat()
            r.inset(s / 2, s / 2)
            p.style = Paint.Style.STROKE
            p.strokeWidth = s
            p.color = Palette.MUTED
            c.drawRoundRect(r, h / 2, h / 2, p)
            p.style = Paint.Style.FILL
        }
        p.color = if (checked) Palette.ON_ACCENT else Palette.MUTED
        val rad = ctx.dp(if (checked) 10 else 8).toFloat()
        c.drawCircle(if (checked) x + w - h / 2 else x + h / 2, y + h / 2, rad, p)
    }

    override fun getIntrinsicWidth() = ctx.dp(48)
    override fun getIntrinsicHeight() = ctx.dp(28)
    override fun setAlpha(alpha: Int) { p.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Text field whose hint moves to a small label on top once there is a text, so a filled form stays readable. */
class LumenEdit(ctx: Context) : EditText(ctx) {
    private val pen = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private var raised = false

    fun settle() {
        val up = Fresh.on && !text.isNullOrEmpty() && !hint.isNullOrBlank()
        raised = up
        val h = context.dp(16)
        setPadding(h, context.dp(if (up) 26 else 16), h, context.dp(if (up) 10 else 16))
    }

    override fun onTextChanged(text: CharSequence?, start: Int, before: Int, after: Int) {
        super.onTextChanged(text, start, before, after)
        @Suppress("SENSELESS_COMPARISON")
        if (pen != null && Fresh.on && raised == text.isNullOrEmpty()) settle()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!raised) return
        pen.textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp(12f), resources.displayMetrics)
        pen.color = if (isFocused) Palette.ACCENT else Palette.MUTED
        val w = (width - paddingLeft - paddingRight).toFloat()
        val s = TextUtils.ellipsize(hint, pen, w, TextUtils.TruncateAt.END)
        val x = scrollX + if (layoutDirection == LAYOUT_DIRECTION_RTL) width - paddingRight - pen.measureText(s, 0, s.length) else paddingLeft.toFloat()
        canvas.drawText(s, 0, s.length, x, scrollY + context.dp(8) - pen.ascent(), pen)
    }
}

/** Field background: rounded outline, with a "▾" at the end for a dropdown. */
fun fieldBg(ctx: Context, focused: Boolean = false, arrow: Boolean = false): Drawable {
    val box = roundBg(0x00000000, 12f, ctx, Palette.OUTLINE).apply { if (focused) setStroke(ctx.dp(2), Palette.ACCENT) }
    if (!arrow) return box
    return LayerDrawable(arrayOf(box, EndDrawable(SymDrawable(ctx, "keyboard_arrow_down", Palette.MUTED), ctx.dp(16))))
}

/** Draws [d] at the end of the bounds, centred vertically. */
private class EndDrawable(private val d: Drawable, private val gap: Int) : Drawable() {
    override fun draw(canvas: Canvas) {
        val w = d.intrinsicWidth
        val y = bounds.centerY() - w / 2
        val x = if (layoutDirectionOf() == View.LAYOUT_DIRECTION_RTL) bounds.left + gap else bounds.right - gap - w
        d.setBounds(x, y, x + w, y + w)
        d.draw(canvas)
    }

    private fun layoutDirectionOf() = if (android.os.Build.VERSION.SDK_INT >= 23) layoutDirection else View.LAYOUT_DIRECTION_LTR
    override fun setAlpha(alpha: Int) { d.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { d.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** A row of controls that shares the width while every label fits and moves the rest to the next line instead of tearing words. */
class FitRow(ctx: Context) : LinearLayout(ctx) {
    private val gap = ctx.dp(8)
    private var lines: List<List<View>> = emptyList()

    private fun kids() = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val all = kids()
        if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED || w <= 0 || all.isEmpty() || !all.all { it is LumenButton }) {
            lines = emptyList()
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val need = all.associateWith { v -> v.measure(free, free); minOf(v.measuredWidth, w) }
        fun fits(l: List<View>) = l.sumOf { need.getValue(it) } + gap * (l.size - 1) <= w
        val out = ArrayList<List<View>>()
        if (fits(all)) out += all
        else {
            // even lines read better than one long line and a lone button
            var cur = ArrayList<View>()
            for (v in all) {
                if (cur.isNotEmpty() && !fits(cur + v)) { out += cur; cur = ArrayList() }
                cur += v
            }
            if (cur.isNotEmpty()) out += cur
        }
        lines = out
        var h = 0
        for (l in out) {
            val room = w - gap * (l.size - 1)
            val even = room / l.size
            val spare = (room - l.sumOf { need.getValue(it) }) / l.size
            var top = 0
            for (v in l) {
                val vw = if (l.all { need.getValue(it) <= even }) even else need.getValue(v) + spare
                v.measure(MeasureSpec.makeMeasureSpec(vw, MeasureSpec.EXACTLY), free)
                top = maxOf(top, v.measuredHeight)
            }
            h += top
        }
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), resolveSize(h + paddingTop + paddingBottom, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        if (lines.isEmpty()) return super.onLayout(changed, l, t, r, b)
        var y = paddingTop
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        for (line in lines) {
            var x = paddingLeft
            val top = line.maxOf { it.measuredHeight }
            for (v in if (rtl) line.reversed() else line) {
                v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
                x += v.measuredWidth + gap
            }
            y += top
        }
    }
}

/** What a list row shows at its end. */
sealed class Trail {
    object None : Trail()
    object Chevron : Trail()
    /** The row opens a list of values. */
    object More : Trail()
    class Text(val s: String) : Trail()
    /** Accent pill, e.g. the number of new videos. */
    class Badge(val s: String) : Trail()
    class Switch(val on: Boolean, val change: (Boolean) -> Unit) : Trail()
    /** Round action button with a symbol. */
    class Action(val symbol: String, val name: String, val act: () -> Unit) : Trail()
    /** Quiet "more" button. */
    class Menu(val act: () -> Unit) : Trail()
}

/** Round soft container with a symbol. */
fun symBadge(ctx: Context, symbol: String, sizeDp: Int = 40, bg: Int = Palette.ACCENT_SOFT, fg: Int = Palette.ON_SOFT): View = android.widget.ImageView(ctx).apply {
    setImageDrawable(SymDrawable(ctx, symbol, fg, sizeDp / 2 + 2))
    scaleType = android.widget.ImageView.ScaleType.CENTER
    background = roundBg(bg, sizeDp / 2f, ctx)
    layoutParams = LinearLayout.LayoutParams(ctx.dp(sizeDp), ctx.dp(sizeDp))
}

/** 48dp button with a symbol. */
fun symBtn(ctx: Context, symbol: String, name: String, color: Int = Palette.ON_SURFACE, onClick: () -> Unit): View = android.widget.ImageView(ctx).apply {
    setImageDrawable(SymDrawable(ctx, symbol, color))
    scaleType = android.widget.ImageView.ScaleType.CENTER
    contentDescription = name
    background = ripple(ctx, roundBg(0x00000000, 24f, ctx), Palette.ON_SURFACE)
    minimumWidth = ctx.dp(48)
    minimumHeight = ctx.dp(48)
    setOnClickListener { onClick() }
}

/** One line of a list: symbol, title, a quiet second line and something at the end; the whole row is one target. */
fun listRow(ctx: Context, symbol: String?, title: String, sub: String = "", trail: Trail = Trail.Chevron, danger: Boolean = false,
    lead: View? = null, onClick: (() -> Unit)? = null): LinearLayout = LinearLayout(ctx).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    minimumHeight = ctx.dp(if (sub.isBlank()) 56 else 68)
    val ink = if (danger) Palette.BAD else Palette.ON_SURFACE
    background = if (onClick != null || trail is Trail.Switch) ripple(ctx, roundBg(0x00000000, 0f, ctx), ink) else null
    setPadding(ctx.dp(16), ctx.dp(8), ctx.dp(if (trail is Trail.Menu || trail is Trail.Action) 8 else 16), ctx.dp(8))
    val first = lead ?: symbol?.let { s ->
        android.widget.ImageView(ctx).apply {
            setImageDrawable(SymDrawable(ctx, s, if (danger) Palette.BAD else Palette.MUTED))
            layoutParams = LinearLayout.LayoutParams(ctx.dp(24), ctx.dp(24))
        }
    }
    first?.let { v ->
        val lp = (v.layoutParams as? LinearLayout.LayoutParams) ?: LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.marginEnd = ctx.dp(16)
        addView(v, lp)
    }
    addView(LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(text(ctx, title, 16f, color = ink).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END })
        if (sub.isNotBlank()) addView(text(ctx, sub, 14f, color = Palette.MUTED).apply { tag = "sub"; maxLines = 3; ellipsize = TextUtils.TruncateAt.END; setPadding(0, ctx.dp(1), 0, 0) })
    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    contentDescription = if (sub.isBlank()) title else "$title. $sub"
    fun end(v: View, w: Int = ViewGroup.LayoutParams.WRAP_CONTENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT) =
        addView(v, LinearLayout.LayoutParams(w, h).apply { marginStart = ctx.dp(12) })
    when (trail) {
        Trail.None -> Unit
        Trail.Chevron -> end(android.widget.ImageView(ctx).apply { setImageDrawable(SymDrawable(ctx, "chevron_right", Palette.MUTED, 22)) }, ctx.dp(22), ctx.dp(22))
        Trail.More -> end(android.widget.ImageView(ctx).apply { setImageDrawable(SymDrawable(ctx, "keyboard_arrow_down", Palette.MUTED, 22)) }, ctx.dp(22), ctx.dp(22))
        is Trail.Text -> end(text(ctx, trail.s, 13f, color = Palette.MUTED))
        is Trail.Badge -> end(text(ctx, trail.s, 13f, bold = true, color = Palette.ON_ACCENT).apply {
            background = roundBg(Palette.ACCENT, 12f, ctx)
            setPadding(ctx.dp(9), ctx.dp(3), ctx.dp(9), ctx.dp(3))
        })
        is Trail.Switch -> {
            val box = android.widget.CheckBox(ctx).apply {
                buttonDrawable = null
                background = null
                setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, SwitchDrawable(ctx), null)
                isChecked = trail.on
                contentDescription = title
                minHeight = ctx.dp(48)
                setOnCheckedChangeListener { _, v -> trail.change(v) }
            }
            end(box)
            setOnClickListener { box.toggle() }
        }
        is Trail.Action -> end(symBadge(ctx, trail.symbol).apply { contentDescription = trail.name; setOnClickListener { trail.act() } }, ctx.dp(40), ctx.dp(40))
        is Trail.Menu -> end(symBtn(ctx, "more_vert", t("Ещё", "More"), Palette.MUTED, trail.act), ctx.dp(48), ctx.dp(48))
    }
    onClick?.let { cb -> setOnClickListener { cb() } }
}

/** A setting with many values: its name, the current value under it, the list of values on a tap. */
fun <T> choiceRow(ctx: Context, label: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit): View {
    var cur = selected
    fun name() = Fresh.plain(options.firstOrNull { it.first == cur }?.second ?: "—").ifBlank { "—" }
    lateinit var row: LinearLayout
    row = listRow(ctx, null, Fresh.plain(label), name(), Trail.More) {
        // a list of all countries is not for scrolling: type a few letters
        if (options.size > 40 && ctx is LumenBase) return@listRow ctx.bottomSheet(label) { dismiss ->
            val find = edit(t("Найти", "Find"))
            val box = Col(ctx, 0)
            fun fill(s: String) {
                box.root.removeAllViews()
                for ((v, n) in options) if (s.isBlank() || Fresh.plain(n).contains(s.trim(), true)) box.item(if (v == cur) "check" else null, Fresh.plain(n), trail = Trail.None) {
                    dismiss()
                    if (v == cur) return@item
                    cur = v
                    row.findViewWithTag<TextView>("sub")?.text = name()
                    row.contentDescription = Fresh.plain(label) + ". " + name()
                    onSelect(v)
                }
            }
            find.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable) = fill(s.toString())
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) = Unit
            })
            fill("")
            add(box.root, 0)
        }
        Dlg(ctx).setTitle(label).setSingleChoiceItems(options.map { Fresh.plain(it.second) }.toTypedArray(), options.indexOfFirst { it.first == cur }) { d, i ->
            d.dismiss()
            if (options[i].first == cur) return@setSingleChoiceItems
            cur = options[i].first
            row.findViewWithTag<TextView>("sub")?.text = name()
            row.contentDescription = Fresh.plain(label) + ". " + name()
            onSelect(cur)
        }.show()
    }
    row.minimumHeight = ctx.dp(60)
    return row
}

/** "Name (details)" of a setting as a name with a quiet second line. */
fun detailed(ctx: Context, s: String): CharSequence {
    val m = Regex("^(.{3,}?)\\s*\\(([^()]{8,})\\)$").find(s) ?: return s
    val (name, more) = m.destructured
    return android.text.SpannableString(name + "\n" + more.replaceFirstChar { it.uppercase() }).apply {
        val from = name.length + 1
        setSpan(android.text.style.RelativeSizeSpan(0.875f), from, length, 0)
        setSpan(android.text.style.ForegroundColorSpan(Palette.MUTED), from, length, 0)
    }
}

/** Round badge with the first letter of a name: tells projects and channels apart in a list. */
fun letterBadge(ctx: Context, name: String): View {
    val key = Fresh.plain(name).trim()
    val (bg, fg) = Fresh.tileColors((key.hashCode() and 0x7FFFFFFF) % 6, ctx.isNight())
    return text(ctx, key.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "•", 17f, bold = true, color = fg).apply {
        gravity = Gravity.CENTER
        background = roundBg(bg, 20f, ctx)
        layoutParams = LinearLayout.LayoutParams(ctx.dp(40), ctx.dp(40))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
}

/** Small picture of a video for a list row. */
fun videoThumb(ctx: Context, id: String): View = android.widget.ImageView(ctx).apply {
    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
    background = roundBg(Palette.HIGH, 8f, ctx)
    clipToOutline = true
    layoutParams = LinearLayout.LayoutParams(ctx.dp(80), ctx.dp(45))
    Thumbs.load(this, ThumbUrl.mini(id, ""))
}

/** Adds an edge-to-edge list row to the column. */
fun Col.item(symbol: String?, title: String, sub: String = "", trail: Trail = Trail.Chevron, danger: Boolean = false, lead: View? = null,
    onClick: (() -> Unit)? = null): LinearLayout = bleed(listRow(ctx, symbol, title, sub, trail, danger, lead, onClick))

/** Adds [v] from edge to edge of the column, over its side padding. */
fun <T : View> Col.bleed(v: T, top: Int = 0): T {
    add(v, top)
    (v.layoutParams as LinearLayout.LayoutParams).apply { marginStart = -root.paddingStart; marginEnd = -root.paddingEnd }
    root.clipToPadding = false
    return v
}

/** Big number with a caption; up to four in a row. */
fun Col.stats(vararg cells: Pair<String, String>) {
    val box = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        background = roundBg(Palette.CARD, 16f, ctx)
        setPadding(ctx.dp(8), ctx.dp(14), ctx.dp(8), ctx.dp(14))
    }
    cells.forEach { (n, cap) ->
        box.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(text(ctx, n, 22f, bold = true).apply { gravity = Gravity.CENTER; maxLines = 1 })
            addView(text(ctx, cap, 13f, color = Palette.MUTED).apply { gravity = Gravity.CENTER; maxLines = 2 })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
    add(box, 12)
}

/** Quiet notice with a symbol and an optional action at the end. */
fun Col.note(symbol: String, s: String, action: String? = null, onAction: (() -> Unit)? = null) {
    val box = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = ctx.dp(56)
        background = roundBg(Palette.CARD, 16f, ctx)
        setPadding(ctx.dp(16), ctx.dp(8), ctx.dp(if (action == null) 16 else 4), ctx.dp(8))
        addView(android.widget.ImageView(ctx).apply { setImageDrawable(SymDrawable(ctx, symbol, Palette.ACCENT)) },
            LinearLayout.LayoutParams(ctx.dp(24), ctx.dp(24)).apply { marginEnd = ctx.dp(12) })
        addView(text(ctx, s, 14f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (action != null && onAction != null) addView(btn(ctx, action, style = BtnStyle.TEXT, onClick = onAction).apply {
            setPadding(ctx.dp(12), 0, ctx.dp(12), 0)
        })
    }
    add(box, 12)
}

/** A coloured tile that starts something. */
class Tile(val symbol: String, val title: String, val sub: String, val act: () -> Unit)

/** Two columns of coloured tiles (one column at a very large text size). */
fun Col.tiles(list: List<Tile>) {
    val night = ctx.isNight()
    val cols = if (LumenEnv.ready && Settings.textScale > 150) 1 else 2
    list.chunked(cols).forEachIndexed { r, line ->
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        line.forEachIndexed { k, tl ->
            val (bg, fg) = Fresh.tileColors(r * cols + k, night)
            val cell = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = ctx.dp(112)
                setPadding(ctx.dp(16), ctx.dp(16), ctx.dp(12), ctx.dp(14))
                background = ripple(ctx, roundBg(bg, 24f, ctx), fg)
                addView(android.widget.ImageView(ctx).apply { setImageDrawable(SymDrawable(ctx, tl.symbol, fg, 28)) }, LinearLayout.LayoutParams(ctx.dp(28), ctx.dp(28)))
                addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
                addView(text(ctx, tl.title, 17f, bold = true, color = fg).apply { setPadding(0, ctx.dp(12), 0, 0); maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                if (tl.sub.isNotBlank()) addView(text(ctx, tl.sub, 13f, color = fg).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                contentDescription = tl.title + ". " + tl.sub
                setOnClickListener { tl.act() }
            }
            row.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { if (k > 0) marginStart = ctx.dp(10) })
        }
        if (line.size < cols) row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = ctx.dp(10) })
        add(row, 10)
    }
}

/**
 * Dialog builder of Lumen. In the new look a plain menu ([setItems]) becomes a list of rows with symbols in a sheet at the bottom,
 * within reach of the thumb; opened from "⋮" of a screen it also carries the help of that screen.
 */
class Dlg(private val ctx: Context, classic: Int = 0) : AlertDialog.Builder(ctx, Fresh.theme(ctx, dialog = true).takeIf { it != 0 } ?: classic) {
    private var menu = false
    private var buttons = false

    override fun setTitle(title: CharSequence?): AlertDialog.Builder = super.setTitle(title?.let { Fresh.plain(it.toString()) })
    override fun setPositiveButton(s: CharSequence?, l: DialogInterface.OnClickListener?): AlertDialog.Builder { buttons = true; return super.setPositiveButton(s?.let { Fresh.plain(it.toString()) }, l) }
    override fun setNegativeButton(s: CharSequence?, l: DialogInterface.OnClickListener?): AlertDialog.Builder { buttons = true; return super.setNegativeButton(s?.let { Fresh.plain(it.toString()) }, l) }
    override fun setNeutralButton(s: CharSequence?, l: DialogInterface.OnClickListener?): AlertDialog.Builder { buttons = true; return super.setNeutralButton(s?.let { Fresh.plain(it.toString()) }, l) }

    override fun setItems(items: Array<out CharSequence>?, listener: DialogInterface.OnClickListener?): AlertDialog.Builder {
        if (!Fresh.on || items == null) return super.setItems(items, listener)
        menu = true
        val base = ctx as? LumenBase
        val help = base?.takeHelp() == true
        val names = items.map { it.toString() } + if (help) listOf(t("❓ Справка по экрану", "❓ Help for this screen")) else emptyList()
        // a column of symbols only when most of the lines have one, otherwise the texts line up at the edge
        val symbols = names.map { Fresh.symbol(it) }
        val icons = symbols.count { it != null } * 2 >= names.size
        return super.setAdapter(object : ArrayAdapter<String>(ctx, android.R.layout.simple_list_item_1, names) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val s = names[position]
                val del = s.contains(t("Удалить", "Delete")) || s.contains(t("В корзину", "To trash"))
                return listRow(ctx, if (icons) symbols[position] ?: (if (del) "delete" else "") else null, Fresh.plain(s), trail = Trail.None, danger = del).apply {
                    setPadding(ctx.dp(24), ctx.dp(8), ctx.dp(24), ctx.dp(8))
                }
            }
        }) { d, i -> if (help && i == names.size - 1) base?.let { HelpActivity.open(it, it.helpTopic) } else listener?.onClick(d, i) }
    }

    override fun create(): AlertDialog = super.create().also { d ->
        if (!Fresh.on) return@also
        d.setOnShowListener { style(d) }
    }

    override fun show(): AlertDialog {
        val d = super.show()
        if (Fresh.on) style(d)
        return d
    }

    private fun style(d: AlertDialog) {
        val w = d.window ?: return
        val sheet = menu && !buttons
        val box = roundBg(Palette.SHEET, 28f, ctx)
        if (sheet) {
            w.setBackgroundDrawable(InsetDrawable(box, ctx.dp(8), 0, ctx.dp(8), ctx.dp(8)))
            w.setGravity(Gravity.BOTTOM)
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        } else w.setBackgroundDrawable(InsetDrawable(box, ctx.dp(20)))
        d.listView?.apply { divider = null; setPadding(0, ctx.dp(8), 0, ctx.dp(12)); clipToPadding = false }
        for (b in listOf(DialogInterface.BUTTON_POSITIVE, DialogInterface.BUTTON_NEGATIVE, DialogInterface.BUTTON_NEUTRAL)) d.getButton(b)?.apply {
            isAllCaps = false
            setTextColor(Palette.ACCENT)
        }
    }
}
