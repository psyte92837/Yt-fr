/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Pictures drawn by the AI as SVG markup: cleaned before they are kept or drawn. */
object SvgArt {
    const val SIDE = 400
    private const val MAX = 30_000
    private val DROP = Regex("""<(script|foreignObject|style|image|text|a|use|animate\w*|set)\b[^>]*?(?:/>|>.*?</\1\s*>)""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val LEFT = Regex("""</?(script|foreignObject|style|image|text|a|use|animate\w*|set|svg)\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val META = Regex("""<\?.*?\?>|<!--.*?-->|<!.*?>""", RegexOption.DOT_MATCHES_ALL)
    private val ATTR = Regex("""\s(?:on\w+\s*=\s*(?:"[^"]*"|'[^']*')|(?:xlink:)?href\s*=\s*(?:"(?!#)[^"]*"|'(?!#)[^']*'))""", RegexOption.IGNORE_CASE)
    private val OUTSIDE = Regex("""url\(\s*['"]?(?!#)[^)]*\)""", RegexOption.IGNORE_CASE)
    private val VIEW = Regex("""<svg\b[^>]*?viewBox\s*=\s*["']([\d\s.,-]{3,60})["']""", RegexOption.IGNORE_CASE)
    private val TAG = Regex("""<(/?)([A-Za-z][\w:-]*)([^<>]*?)(/?)>""")

    /** Safe SVG document from [s] (a document or only its inside); empty when it is no drawing or its tags do not match. */
    fun clean(s: String): String {
        val raw = s.trim()
        if (raw.isEmpty() || raw.length > MAX || '<' !in raw) return ""
        val view = VIEW.find(raw)?.groupValues?.get(1)?.trim() ?: "0 0 $SIDE $SIDE"
        // a header with its own declarations ends at the picture itself
        var t = META.replace(raw.substring(maxOf(0, raw.indexOf("<svg"))), "")
        t = DROP.replace(t, "")
        t = LEFT.replace(t, "")
        t = ATTR.replace(t, "")
        t = OUTSIDE.replace(t, "none").trim()
        if (!balanced(t)) return ""
        return "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"$view\">$t</svg>"
    }

    private fun balanced(t: String): Boolean {
        val open = ArrayDeque<String>()
        var shapes = 0
        var at = 0
        for (m in TAG.findAll(t)) {
            if (t.substring(at, m.range.first).any { it == '<' || it == '>' }) return false
            at = m.range.last + 1
            val (close, name, _, self) = m.destructured
            if (close.isNotEmpty()) {
                if (open.removeLastOrNull() != name) return false
            } else {
                if (name in SHAPES) shapes++
                if (self.isEmpty()) open.addLast(name)
            }
        }
        return shapes > 0 && open.isEmpty() && t.substring(at).none { it == '<' || it == '>' }
    }

    private val SHAPES = setOf("path", "circle", "ellipse", "rect", "polygon", "polyline", "line")
}

/**
 * Infographic film (protocol lumen.film, doc/lumen-film-protocol.md): the AI fills ready animated templates with a
 * text, short labels and pictures it draws; every item appears on its spoken word. The film is as long as asked
 * (30 s by default) or, in "Auto", as long as its text and voice. Pure logic; the steps run in StudioActivity.
 */
object StudioFilm {
    /** Length "Auto": the text and the voice decide. */
    const val AUTO = 0
    const val DEFAULT = 30
    val LENGTHS = listOf(DEFAULT, AUTO, 15, 20, 45, 60)

    /** The last picture stays this long after the voice ([StudioPlan] adds it). */
    const val TAIL_MS = 500L
    /** A change of tempo bigger than this is heard: the text is rewritten instead. */
    const val SOFT = 0.12
    /** The most the tempo is changed when the text cannot be fitted any better. */
    const val HARD = 0.2
    /** Longest own text of an "Auto" film, characters. */
    const val MAX_TEXT = 6000
    private const val PREFIX = "tpl:film_"
    /** Syllables a second of a usual voice-over; only the first guess, then the real voice is measured. */
    private const val RATE = 5.0

    data class Kind(val id: String, val items: IntRange, val use: String)

    val KINDS = listOf(
        Kind("hero", 1..1, "один крупный предмет: начало, главная мысль, вывод"),
        Kind("steps", 2..4, "2-4 шага, причины или признака списком"),
        Kind("flow", 2..3, "2-3 звена: одно приводит к другому"),
        Kind("compare", 2..2, "два предмета с числами в одних единицах; value обязательно"),
        Kind("number", 1..1, "одно важное число; value обязательно")
    )

    fun isFilm(kind: String) = kind.startsWith(PREFIX)
    fun isFilm(s: SScript) = s.scenes.any { isFilm(it.kind) }
    private fun kindOf(kind: String) = KINDS.firstOrNull { PREFIX + it.id == kind }

    // ---------- templates ----------

    private const val TITLE = """{"el":"text","text":"§title","color":"ink","h":0.085,"fit":0.88,"keys":[{"t":0,"x":0.5,"y":0.135,"o":0,"s":0.9},{"t":380,"y":0.125,"o":1,"s":1,"ease":"out"}]}"""

    private val SOURCES = listOf(
        """{"id":"film_hero","name":"Главный предмет","layers":[$TITLE,
{"el":"ring","color":"accent","w":0.8,"h":0.8,"keys":[{"t":100,"x":0.5,"y":0.45,"o":0.45,"draw":0,"r":0},{"t":1100,"draw":1,"ease":"out"},{"at":"end","t":0,"r":40,"ease":"linear"}]},
{"el":"ring","color":"accent","w":0.66,"h":0.66,"keys":[{"t":300,"x":0.5,"y":0.45,"o":0.25,"draw":0,"r":180},{"t":1300,"draw":1,"ease":"out"}]},
{"each":"items","sync":"word","el":"art","w":0.6,"keys":[{"t":-150,"x":0.5,"y":0.47,"s":0.5,"o":0},{"t":350,"y":0.45,"s":1,"o":1,"ease":"back"},{"at":"end","t":0,"s":1.08,"y":0.445,"ease":"linear"}]},
{"each":"items","sync":"word","el":"text","text":"§it.label","fill":true,"color":"accent","h":0.06,"fit":0.8,"keys":[{"t":100,"x":0.5,"y":0.7,"o":0,"s":0.7},{"t":450,"o":1,"s":1,"ease":"back"}]}]}""",
        """{"id":"film_steps","name":"Шаги","layers":[$TITLE,
{"each":"items","el":"rect","fill":true,"color":"ink","w":0.88,"h":0.25,"keys":[{"at":"start","t":"i*90","x":0.5,"y":"0.47+(i-(n-1)/2)*0.145","o":0},{"at":"start","t":"300+i*90","o":0.09,"ease":"out"}]},
{"each":"items","sync":"word","el":"rect","color":"item","w":0.88,"h":0.25,"keys":[{"t":0,"x":0.5,"y":"0.47+(i-(n-1)/2)*0.145","o":1,"draw":0},{"t":600,"draw":1,"ease":"out"},{"t":1500,"o":0.35}]},
{"each":"items","sync":"word","el":"art","w":0.22,"keys":[{"t":-100,"x":0.21,"y":"0.47+(i-(n-1)/2)*0.145","s":0.3,"o":0},{"t":320,"s":1,"o":1,"ease":"back"}]},
{"each":"items","sync":"word","el":"text","text":"§it.label","color":"ink","align":"left","h":0.065,"fit":0.52,"keys":[{"t":0,"x":0.42,"y":"0.47+(i-(n-1)/2)*0.145","o":0},{"t":320,"x":0.37,"o":1,"ease":"out"}]}]}""",
        """{"id":"film_flow","name":"Цепочка","layers":[$TITLE,
{"each":"items","sync":"word","el":"circle","fill":true,"color":"item","w":0.33,"h":0.33,"keys":[{"t":-100,"x":"0.27+odd(i)*0.44","y":"0.45+(i-(n-1)/2)*0.17","s":0.4,"o":0},{"t":320,"s":1,"o":0.16,"ease":"back"}]},
{"each":"items","sync":"word","el":"art","w":0.29,"keys":[{"t":-100,"x":"0.27+odd(i)*0.44","y":"0.45+(i-(n-1)/2)*0.17","s":0.3,"o":0},{"t":350,"s":1,"o":1,"ease":"back"}]},
{"each":"items","sync":"word","el":"text","text":"§it.label","color":"ink","h":0.052,"fit":0.38,"keys":[{"t":100,"x":"0.27+odd(i)*0.44","y":"0.572+(i-(n-1)/2)*0.17","o":0},{"t":400,"y":"0.56+(i-(n-1)/2)*0.17","o":1,"ease":"out"}]},
{"each":"items","sync":"word","el":"arrow","color":"item","w":0.17,"keys":[{"t":350,"x":0.49,"y":"0.535+(i-(n-1)/2)*0.17","r":"32+odd(i)*116","o":"min(1,n-1-i)","draw":0},{"t":850,"draw":1,"ease":"out"}]}]}""",
        """{"id":"film_compare","name":"Сравнение","layers":[$TITLE,
{"each":"items","el":"rect","fill":true,"color":"ink","w":0.45,"h":0.96,"keys":[{"at":"start","t":"i*120","x":"0.262+i*0.476","y":0.455,"o":0},{"at":"start","t":"350+i*120","o":0.09,"ease":"out"}]},
{"each":"items","sync":"word","el":"art","w":0.3,"keys":[{"t":-100,"x":"0.262+i*0.476","y":0.295,"s":0.3,"o":0},{"t":320,"s":1,"o":1,"ease":"back"}]},
{"each":"items","sync":"word","el":"bar","color":"item","w":0.2,"h":"0.3*v","keys":[{"t":100,"x":"0.262+i*0.476","y":"0.62-0.084375*v","o":"min(1,v*100)","draw":0},{"t":1000,"draw":1,"ease":"out"}]},
{"each":"items","sync":"word","el":"count","text":"§it.value","color":"item","h":0.07,"fit":0.4,"keys":[{"t":100,"x":"0.262+i*0.476","y":0.59,"o":0,"draw":0},{"t":1000,"y":"0.59-0.16875*v","o":1,"draw":1,"ease":"out"}]},
{"each":"items","sync":"word","el":"text","text":"§it.label","color":"ink","h":0.052,"fit":0.4,"keys":[{"t":0,"x":"0.262+i*0.476","y":0.67,"o":0},{"t":320,"y":0.66,"o":1,"ease":"out"}]}]}""",
        """{"id":"film_number","name":"Число","layers":[$TITLE,
{"el":"ring","color":"ink","w":0.78,"h":0.78,"keys":[{"t":0,"x":0.5,"y":0.45,"o":0},{"t":300,"o":0.12}]},
{"each":"items","sync":"word","el":"ring","color":"accent","w":0.78,"h":0.78,"keys":[{"t":-100,"x":0.5,"y":0.45,"o":1,"draw":0},{"t":1200,"draw":"p","ease":"out"}]},
{"each":"items","sync":"word","el":"art","w":0.27,"keys":[{"t":-100,"x":0.5,"y":0.355,"s":0.3,"o":0},{"t":320,"s":1,"o":1,"ease":"back"}]},
{"each":"items","sync":"word","el":"count","text":"§it.value","color":"accent","h":0.16,"fit":0.62,"keys":[{"t":-100,"x":0.5,"y":0.485,"o":0,"draw":0},{"t":150,"o":1},{"t":1200,"draw":1,"ease":"out"}]},
{"each":"items","sync":"word","el":"text","text":"§it.label","color":"ink","h":0.052,"fit":0.5,"keys":[{"t":150,"x":0.5,"y":0.57,"o":0},{"t":500,"y":0.56,"o":1,"ease":"out"}]}]}"""
    )

    /** The ready templates by id; a template of the same id saved by the user goes before them. */
    val TEMPLATES: Map<String, MotionTpl> by lazy {
        SOURCES.map { StudioMotionTpl.parse(it.replace('§', '$')) }.mapNotNull { it.value }
            .map { t -> t.copy(use = KINDS.first { "film_" + it.id == t.id }.use) }.associateBy { it.id }
    }

    /** "5 500 °C" at [d] of its way from zero, in the same form. */
    fun counted(s: String, d: Float): String {
        if (d >= 0.999f) return s
        val m = Regex("""\d+(?:[   ]\d{3})*(?:[.,]\d+)?""").find(s) ?: return s
        val part = m.value
        val sep = part.firstOrNull { it == ' ' || it == ' ' || it == ' ' }
        val dot = part.indexOfFirst { it == '.' || it == ',' }
        val decimals = if (dot < 0) 0 else part.length - dot - 1
        val v = part.filter { it.isDigit() || it == '.' || it == ',' }.replace(',', '.').toDoubleOrNull() ?: return s
        var out = String.format(java.util.Locale.US, "%.${min(decimals, 6)}f", v * d.coerceIn(0f, 1f))
        val whole = out.substringBefore('.')
        if (sep != null) out = whole.reversed().chunked(3).joinToString(sep.toString()).reversed() + out.removePrefix(whole)
        if (dot >= 0 && part[dot] == ',') out = out.replace('.', ',')
        return s.replaceRange(m.range, out)
    }

    /** Black or white text, whichever is read better on [color]. */
    fun onColor(color: Int): Int {
        val y = 0.299 * (color shr 16 and 255) + 0.587 * (color shr 8 and 255) + 0.114 * (color and 255)
        return if (y > 150) 0xFF14161B.toInt() else 0xFFFFFFFF.toInt()
    }

    // ---------- length ----------

    /** Syllables of [s], near enough to tell how long it sounds: words are too uneven for that. */
    fun syllables(s: String): Int {
        var n = 0
        var latin = false
        var other = 0
        for (ch in s.lowercase()) {
            val v = ch in "aeiouyàáâãäåæèéêëìíîïòóôõöøùúûüýœąęěőűů"
            when {
                v -> if (!latin) n++
                ch in "аеёиоуыэюяіїєў" -> n++
                ch in '0'..'9' -> n += 2
                ch in '぀'..'ヿ' || ch in '一'..'鿿' || ch in '가'..'힣' -> n++
                ch.isLetter() && ch.code > 0x52F -> other++
            }
            latin = v
        }
        return n + (other + 2) / 3
    }

    fun syllables(s: SScript): Int = s.scenes.sumOf { syllables(it.say) }

    /** Syllables of a film of [seconds]. */
    fun budget(seconds: Int): Int = ((seconds - TAIL_MS / 1000.0) * RATE).roundToInt()

    /** How much faster the voice of [ms] must be to end with a film of [seconds]; 1 in "Auto". */
    fun tempo(ms: Long, seconds: Int): Double = if (seconds <= 0) 1.0 else ms / (seconds * 1000.0 - TAIL_MS)

    /** Syllables that would fit, by the voice just heard: [now] syllables took [tempo] of the room. */
    fun rebudget(now: Int, tempo: Double): Int = max(8, (now / tempo).roundToInt())

    fun stretch(words: List<SWord>, tempo: Double): List<SWord> =
        words.map { val a = (it.startMs / tempo).toLong(); SWord(it.text, a, max(a + 1, (it.endMs / tempo).toLong())) }

    private const val SCENE_MIN = 16
    private const val SCENE_MAX = 42

    /** The author's text cut into scenes at the ends of sentences, word for word. */
    fun cut(text: String): List<String> {
        val parts = Studio.parseText(text).scenes.flatMap { it.say.split(Regex("""(?<=[.!?…。！？])\s+""")) }.map { it.trim() }.filter { it.isNotEmpty() }
            .flatMap { s -> if (syllables(s) <= SCENE_MAX) listOf(s) else halves(s) }
        val out = mutableListOf<String>()
        for (p in parts) {
            val last = out.lastOrNull()
            if (last != null && (syllables(last) < SCENE_MIN || syllables(p) < SCENE_MIN / 2) && syllables(last) + syllables(p) <= SCENE_MAX) out[out.lastIndex] = "$last $p"
            else out += p
        }
        return out
    }

    /** A long sentence split at the comma (or the space) nearest to its middle, until the parts are short. */
    private fun halves(s: String): List<String> {
        if (syllables(s) <= SCENE_MAX) return listOf(s)
        val near = { ok: (Int) -> Boolean -> s.indices.filter { it in 1 until s.lastIndex && s[it] == ' ' && ok(it) }.minByOrNull { abs(it - s.length / 2) } }
        val at = near { s[it - 1] in ",;:—" && it in s.length / 5..s.length * 4 / 5 } ?: near { true } ?: return listOf(s)
        return halves(s.substring(0, at).trim()) + halves(s.substring(at).trim())
    }

    // ---------- plan ----------

    /** Lines about the templates for the prompt, with the saved ones that take pictures. */
    fun kinds(own: Collection<MotionTpl>): String = KINDS.joinToString("\n") {
        "${it.id} (items: ${if (it.items.first == it.items.last) "${it.items.first}" else "${it.items.first}-${it.items.last}"}) — ${it.use}"
    } + own.filter { t -> t.id !in TEMPLATES && t.layers.any { l -> l.el == "art" || l.children.any { it.el == "art" } } }.take(12)
        .joinToString("") { "\ntpl:${it.id} (items: 1-4) — ${it.use.ifBlank { it.name }}" }

    /** The plan from an AI reply; [says] are the scenes of the author's own text, kept word for word. */
    fun parse(reply: String, says: List<String> = emptyList()): SScript? {
        val o = JsonText.firstObject(reply)?.let { runCatching { JSONObject(it) }.getOrNull() }
            ?: JsonSalvage.array(reply, "scenes")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val arr = o.optJSONArray("scenes") ?: return null
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: continue
            val k = s.optString("kind").trim().lowercase()
            if (KINDS.any { it.id == k.removePrefix(PREFIX) }) s.put("kind", PREFIX + k.removePrefix(PREFIX))
            if (says.isNotEmpty()) says.getOrNull(i)?.let { s.put("say", it) }
        }
        val sc = Studio.parseScript(o.toString()) ?: return null
        return if (says.isEmpty()) sc else sc.copy(scenes = says.indices.map { sc.scenes.getOrNull(it) ?: SScene(says[it]) })
    }

    private fun wordAt(say: String, word: String): Int {
        val ws = Studio.tokens(say).mapIndexed { i, w -> SWord(w, i.toLong(), i + 1L) }
        return if (word.isBlank() || ws.isEmpty()) -1 else StudioCompact.find(ws, ws.indices, word) ?: -1
    }

    /** What the AI must fix: numbers of items, words that are not said, values, the length ([budget] syllables, 0 = any). */
    fun problems(s: SScript, budget: Int): List<String> {
        val e = mutableListOf<String>()
        val n = syllables(s)
        if (budget > 0 && abs(n - budget) > max(6, budget / 12)) {
            val words = max(1, (abs(n - budget) / 2.3).roundToInt())
            e += "во всех say вместе $n слогов, нужно около $budget: " + if (n > budget) "убери примерно $words слов" else "добавь примерно $words слов"
        }
        s.scenes.forEachIndexed { i, sc ->
            val at = "сцена ${i + 1}: "
            if (!Studio.isTpl(sc.kind)) {
                e += at + "kind — один из: " + KINDS.joinToString(", ") { it.id }
                return@forEachIndexed
            }
            val k = kindOf(sc.kind)
            val want = k?.items ?: 1..4
            if (sc.items.size !in want) e += at + "у ${k?.id ?: sc.kind} должно быть items: ${want.first}-${want.last}, сейчас ${sc.items.size}"
            val pos = sc.items.map { wordAt(sc.say, it.word) }
            sc.items.forEachIndexed { j, it ->
                if (pos[j] < 0) e += at + "слова «${it.word}» нет в say — скопируй одно слово буква в букву"
                if (it.draw.isBlank()) e += at + "у «${it.label}» нет draw"
                if (k?.id in VALUED && StudioDirector.number(it.value) == null) e += at + "у «${it.label}» нет числа в value"
            }
            if (pos.all { it >= 0 } && pos.zipWithNext().any { (a, b) -> b <= a }) e += at + "слова items должны быть разными и идти в порядке речи"
        }
        return e
    }

    private val VALUED = setOf("compare", "number")

    /** The plan made drawable whatever the AI left wrong: a template that fits the items, words that are really said. */
    fun settle(s: SScript): SScript = s.copy(scenes = s.scenes.map { sc ->
        val items = sc.items.filter { it.label.isNotBlank() || it.icon.isNotBlank() }
            .map { if (wordAt(sc.say, it.word) < 0) it.copy(word = "") else it }
        val k = kindOf(sc.kind)
        val valued = items.isNotEmpty() && items.all { StudioDirector.number(it.value) != null }
        when {
            k == null && Studio.isTpl(sc.kind) && items.isNotEmpty() -> sc.copy(items = items.take(4))
            items.isEmpty() -> sc.copy(kind = "text", items = items)
            k != null && items.size in k.items && (k.id !in VALUED || valued) -> sc.copy(items = items)
            items.size == 1 -> sc.copy(kind = PREFIX + "hero", items = items)
            k?.id == "flow" -> sc.copy(items = items.take(3))
            else -> sc.copy(kind = PREFIX + "steps", items = items.take(4))
        }
    })

    /**
     * The script edited as text has no pictures and words: they come back from the [saved] plan. A scene is found by
     * its place and words, an item by its label, else by its place.
     */
    fun attach(s: SScript, saved: SScript?): SScript {
        if (saved == null || s.scenes.none { Studio.isTpl(it.kind) }) return s
        val free = saved.scenes.indices.toMutableSet()
        return s.copy(scenes = s.scenes.mapIndexed { i, sc ->
            if (!Studio.isTpl(sc.kind) || sc.items.isEmpty()) return@mapIndexed sc
            val labels = sc.items.map { it.label }
            val from = free.maxByOrNull { k ->
                val o = saved.scenes[k]
                (if (o.say == sc.say) 8 else 0) + labels.count { l -> o.items.any { it.label == l } } * 3 +
                    (if (o.title == sc.title) 2 else 0) + (if (k == i) 1 else 0)
            } ?: return@mapIndexed sc
            free -= from
            val old = saved.scenes[from].items
            sc.copy(items = sc.items.mapIndexed { j, it ->
                val o = old.firstOrNull { o -> o.label == it.label } ?: old.getOrNull(j).takeIf { old.size == sc.items.size } ?: return@mapIndexed it
                // a picture stays while it still shows the same thing
                it.copy(word = it.word.ifBlank { o.word }, draw = it.draw.ifBlank { o.draw },
                    art = it.art.ifEmpty { if (it.draw.isBlank() || it.draw == o.draw || it.label == o.label) o.art else "" })
            })
        })
    }

    /** Sounds and the slide between scenes: a whoosh at the start, a pop for every item. */
    fun dress(s: SScript): SScript = s.copy(scenes = s.scenes.mapIndexed { i, sc ->
        if (!Studio.isTpl(sc.kind)) return@mapIndexed sc
        val pops = sc.items.map { wordAt(sc.say, it.word) }.filter { it > 0 }.map { SCue("sfx", it, "pop") }
        sc.copy(transition = if (i == 0) "none" else sc.transition.ifBlank { "slide" },
            cues = sc.cues.ifEmpty { listOf(SCue("sfx", 0, "whoosh")) + pops.take(StudioDirector.MAX_SFX - 1) })
    })

    /** What the plan prompt says about the subject and the length. */
    fun task(topic: String, own: String, seconds: Int, budget: Int, says: List<String>): String = when {
        says.isNotEmpty() -> "Это готовый текст автора, уже разбитый на сцены. Не меняй ни слова: say скопируй, сцен ровно ${says.size}. " +
            "Подбери каждой сцене шаблон, подписи и рисунки.\nТекст:\n" + says.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n")
        else -> "Тема: $topic.\n" + (if (own.isNotBlank()) "Опирайся только на текст автора, ничего не добавляй от себя; лишнее сократи:\n$own\n" else "") +
            if (budget > 0) "Ролик $seconds секунд: say вместе на все сцены — около $budget слогов (примерно ${(budget / 2.3).roundToInt()} слов), " +
                "сцен ${max(2, (seconds / 7.0).roundToInt())}-${max(3, (seconds / 5.0).roundToInt())}."
            else "Длину выбери сам: столько, сколько нужно теме без воды, 4-12 сцен."
    }

    /** The answer being fixed and what is wrong in it. */
    fun fix(s: SScript, bad: List<String>): String = "\n\nТвой прошлый ответ:\n" + Studio.toJson(bare(s)) + "\nИсправь ошибки, остальное сохрани:\n- " + bad.joinToString("\n- ")

    /** Without the pictures: they are long and the AI does not need them. */
    fun bare(s: SScript): SScript = s.copy(scenes = s.scenes.map { sc -> sc.copy(items = sc.items.map { it.copy(art = "") }) })

    // ---------- pictures ----------

    /** Pictures of one request. */
    const val ARTS = 4

    /** Items without a picture: (scene, item). */
    fun undrawn(s: SScript): List<Pair<Int, Int>> = s.scenes.flatMapIndexed { i, sc ->
        if (!Studio.isTpl(sc.kind)) emptyList() else sc.items.indices.filter { sc.items[it].art.isEmpty() }.map { i to it }
    }

    fun artLines(items: List<SItem>): String = items.mapIndexed { i, it -> "${i + 1}: " + it.draw.ifBlank { it.label } }.joinToString("\n")

    /** The pictures of a reply {"art":["…"]}, cleaned; an unusable one is empty. */
    fun arts(reply: String, count: Int): List<String> {
        val a = JsonText.firstObject(reply)?.let { runCatching { JSONObject(it).optJSONArray("art") }.getOrNull() } ?: JSONArray()
        return (0 until count).map { SvgArt.clean(a.optString(it)) }
    }

    fun withArt(s: SScript, scene: Int, item: Int, art: String): SScript = s.copy(scenes = s.scenes.mapIndexed { i, sc ->
        if (i != scene) sc else sc.copy(items = sc.items.mapIndexed { j, it -> if (j == item) it.copy(art = art) else it })
    })

    const val PLAN_PROMPT = "Ты сценарист и моушн-дизайнер информационного вертикального ролика. Язык текста и подписей: {lang}.\n{task}\n" +
        "say — закадровый текст сцены, 1-2 предложения, разговорно; числа словами. Первая сцена цепляет, последняя даёт вывод. " +
        "Только общеизвестные проверенные факты: в числе не уверен — обойдись без него; гипотезу называй гипотезой.\n" +
        "kind — шаблон сцены, соседние сцены с разными шаблонами:\n{kinds}\n" +
        "title — 1-4 слова на экране, не повторяет say.\n" +
        "items — в порядке речи: label — 1-2 слова на экране; word — ОДНО слово, скопированное из say этой сцены буква в букву, на нём элемент появится; " +
        "value — число с единицей, до 12 знаков (только если число звучит в say); icon — запасной эмодзи; " +
        "draw — что нарисовать, по-английски: один простой узнаваемый предмет без текста.\n" +
        "Верни строго JSON: {\"title\":\"...\",\"scenes\":[{\"say\":\"...\",\"kind\":\"hero\",\"title\":\"...\"," +
        "\"items\":[{\"label\":\"...\",\"word\":\"...\",\"value\":\"\",\"icon\":\"🌞\",\"draw\":\"...\"}]}]}{fix}"

    const val ART_PROMPT = "Draw {count} separate illustrations in ONE style: polished flat vector, soft gradients, highlight and shadow shapes, " +
        "for a {bg} background; accent {accent} plus the natural colours of the object. Instantly recognisable, 8-25 shapes each, " +
        "compact, about as wide as tall, filling the box.\n" +
        "Each is SVG inner markup for viewBox 0 0 400 400 (no <svg> tag), well-formed, attributes in single quotes. A landscape goes inside one big circle " +
        "(use clipPath). No text, filters, images, styles or background rectangle. Ids start with p1_, p2_… by the number of the picture.{wish}\n" +
        "Return strict JSON {\"art\":[\"markup of picture 1\", …]}.\n\n{items}"
}
