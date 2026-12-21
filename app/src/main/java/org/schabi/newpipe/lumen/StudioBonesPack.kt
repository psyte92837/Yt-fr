/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/** A picture of a pack: file bytes and their kind ("svg", "png", "jpg" or "webp"). */
class BoneArt(val bytes: ByteArray, val ext: String)

/** What a pack brought: a plan of scenes and/or pictures by part name; [skipped] = files and parts that were not taken. */
class BonePack(val plan: BonePlan?, val art: Map<String, BoneArt>, val skipped: List<String>)

/**
 * Protocol "lumen.bones-pack v1": the whole animation in one file, made in any AI chat (a choice next to the AI of the app).
 * Either JSON {"format":"lumen.bones-pack","version":1,"title":…,"scenes":[…],"art":{"head":"<svg…>" or "data:image/png;base64,…"}}
 * or a ZIP with such a JSON and pictures named after the parts (head.png, sky.jpg, torso.svg…). Everything is optional: only
 * scenes, only a hero, only a background. Pictures are data: nothing from the file is run. Pure logic, no Android here.
 */
object StudioBonesPack {
    const val FORMAT = "lumen.bones-pack"
    const val MAX_FILE = 24 * 1024 * 1024
    /** Unpacked size of one picture and of all of them. */
    const val MAX_ART = 6 * 1024 * 1024
    const val MAX_TOTAL = 40 * 1024 * 1024
    private const val MAX_ENTRIES = 200

    /** A part to draw: its size in the frame and what the artist has to know. */
    class Part(val name: String, val w: Int, val h: Int, val note: String)

    /** Parts of the hero. Limbs lie along the picture from left to right, the joint points are given in its pixels. */
    val HERO = listOf(
        Part("head", 250, 196, "голова, лицом чуть вправо; низ головы — шея"),
        Part("visor", 186, 118, "место лица под глазами и ртом (экран, морда); если лицо прямо на голове — пустой svg"),
        Part("eye", 60, 60, "один открытый глаз"),
        Part("eye-wide", 60, 60, "тот же глаз широко открыт"),
        Part("eye-happy", 60, 60, "тот же глаз улыбается, дугой"),
        Part("m-flat", 60, 60, "рот закрыт"),
        Part("m-o", 60, 60, "рот открыт"),
        Part("m-smile", 60, 60, "рот улыбается"),
        Part("torso", 160, 160, "корпус"),
        Part("core", 60, 60, "деталь на груди: значок, пуговица"),
        Part("pack", 80, 116, "что за спиной: рюкзак, крыло, хвост"),
        Part("upper", 86, 30, "плечо: сустав плеча x=15, локоть x=71"),
        Part("fore", 88, 36, "предплечье: локоть x=18, запястье x=70"),
        Part("hand", 58, 58, "кисть: запястье x=19, пальцы вправо"),
        Part("thigh", 96, 34, "бедро: таз x=17, колено x=79"),
        Part("shin", 106, 44, "голень: колено x=22, щиколотка x=84"),
        Part("foot", 104, 56, "ступня: щиколотка x=38 y=30, носок вправо, подошва внизу"),
        Part("scarf", 220, 56, "шарф или грива: крепление слева, конец справа"),
        Part("collar", 150, 48, "воротник, закрывает стык головы и корпуса"),
        Part("ant", 34, 14, "звено антенны или стебелька на голове, их три подряд"),
        Part("bulb-off", 64, 64, "кончик антенны, погашен"),
        Part("bulb-on", 64, 64, "он же светится")
    )

    /** Layers of the place; -n = night, -d = day. "sky" without a suffix stands for both. */
    val SCENE = listOf(
        Part("sky", 2400, 1400, "небо и всё самое дальнее, без прозрачности"),
        Part("far", 2700, 620, "дальний план, верх прозрачный"),
        Part("mid", 3300, 620, "средний план, верх прозрачный"),
        Part("ground", 4400, 440, "земля: дорога, по которой идёт герой, на высоте y=115 от верха, выше прозрачно"),
        Part("fore", 5600, 300, "редкие предметы у самой камеры, почти всё прозрачно")
    )
    private val EXTRA = listOf("moon", "sun", "star", "stem", "f1", "f2", "f3")

    private val names: Set<String> = (HERO.map { it.name } + SCENE.flatMap { listOf(it.name, it.name + "-n", it.name + "-d") } + EXTRA).toSet()
    private val heroNames = HERO.map { it.name }.toSet()
    /** Pictures of the stage that a new place replaces or hides. */
    private val sceneNames = SCENE.flatMap { listOf(it.name + "-n", it.name + "-d") }.toSet() + setOf("moon", "sun", "stem", "f1", "f2", "f3")

    fun read(bytes: ByteArray): BonePack {
        require(bytes.size <= MAX_FILE) { t("Файл слишком большой: до ${MAX_FILE / 1024 / 1024} МБ", "The file is too big: up to ${MAX_FILE / 1024 / 1024} MB") }
        val pack = if (bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) zip(bytes) else json(String(bytes, Charsets.UTF_8))
        require(pack.plan != null || pack.art.isNotEmpty()) {
            t("В файле нет ни сцен, ни картинок по протоколу $FORMAT", "The file has neither scenes nor pictures of the $FORMAT protocol") +
                pack.skipped.take(5).joinToString(", ").let { if (it.isEmpty()) "" else ": $it" }
        }
        return pack
    }

    private fun json(text: String): BonePack {
        // a chat may put words around the JSON, and new lines inside the SVG strings
        val o = JsonText.firstObject(text)?.let { s -> runCatching { JSONObject(s) }.getOrNull() ?: runCatching { JSONObject(flat(s)) }.getOrNull() }
            ?: return BonePack(null, emptyMap(), emptyList())
        val art = LinkedHashMap<String, BoneArt>()
        val skipped = mutableListOf<String>()
        var total = 0
        o.optJSONObject("art")?.let { a ->
            for (k in a.keys()) {
                val name = k.trim().lowercase().substringBeforeLast('.')
                val pic = if (name in names) picture(a.optString(k)) else null
                if (pic == null || total + pic.bytes.size > MAX_TOTAL) skipped += k
                else {
                    art[name] = pic
                    total += pic.bytes.size
                }
            }
        }
        return BonePack(StudioBones.parse(o.toString()), art, skipped)
    }

    /** Raw line breaks and tabs inside strings, which strict JSON forbids, as spaces. */
    private fun flat(s: String): String = s.map { if (it < ' ') ' ' else it }.joinToString("")

    /** A picture written as text: SVG code or a data URI. */
    fun picture(s: String): BoneArt? {
        val v = s.trim()
        if (v.startsWith("data:")) {
            val head = v.substringBefore(',')
            if (!head.endsWith(";base64")) return null
            return runCatching { base64(v.substringAfter(',')) }.getOrNull()?.let(::sniff)
        }
        return if (v.startsWith("<")) sniff(v.toByteArray()) else null
    }

    /** The kind of a picture by its first bytes, not by its name; null when it is none or too big. */
    fun sniff(b: ByteArray): BoneArt? {
        if (b.size < 16 || b.size > MAX_ART) return null
        fun at(i: Int) = b[i].toInt() and 0xFF
        val ext = when {
            at(0) == 0x89 && at(1) == 'P'.code -> "png"
            at(0) == 0xFF && at(1) == 0xD8 -> "jpg"
            String(b, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(b, 8, 4, Charsets.ISO_8859_1) == "WEBP" -> "webp"
            else -> {
                val text = String(b, Charsets.UTF_8)
                // links to files and the network, and entities, have no place in a part
                if (!text.contains("<svg") || Regex("""<!ENTITY|<script|<foreignObject|<image\b|href\s*=\s*["'](?!#)""", RegexOption.IGNORE_CASE).containsMatchIn(text)) return null
                "svg"
            }
        }
        return BoneArt(b, ext)
    }

    /** Base64 without java.util.Base64 (Android 8+) and android.util (this file is tested on the JVM). */
    fun base64(s: String): ByteArray {
        val abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val out = ByteArrayOutputStream(s.length * 3 / 4)
        var acc = 0
        var bits = 0
        for (c in s) {
            if (c == '=') break
            if (c.isWhitespace()) continue
            val v = abc.indexOf(if (c == '-') '+' else if (c == '_') '/' else c)
            require(v >= 0) { "base64" }
            acc = (acc shl 6 or v) and 0xFFFFFF
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write(acc shr bits and 0xFF)
            }
        }
        return out.toByteArray()
    }

    private fun zip(bytes: ByteArray): BonePack {
        var plan: BonePlan? = null
        val art = LinkedHashMap<String, BoneArt>()
        val skipped = mutableListOf<String>()
        var total = 0
        ZipInputStream(bytes.inputStream()).use { z ->
            var n = 0
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                require(++n <= MAX_ENTRIES) { t("В архиве слишком много файлов", "Too many files in the archive") }
                val file = e.name.replace('\\', '/').substringAfterLast('/')
                if (file.startsWith(".") || e.name.startsWith("__MACOSX")) continue
                val data = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val r = z.read(buf)
                    if (r < 0) break
                    data.write(buf, 0, r)
                    // checked while unpacking: a small archive may hold gigabytes
                    require(total + data.size() <= MAX_TOTAL) { t("Архив слишком большой после распаковки", "The archive is too big when unpacked") }
                }
                val b = data.toByteArray()
                total += b.size
                val name = file.substringBeforeLast('.').lowercase()
                if (file.substringAfterLast('.').lowercase() in listOf("json", "txt", "md")) {
                    val p = json(String(b, Charsets.UTF_8))
                    if (plan == null) plan = p.plan
                    for ((k, v) in p.art) if (k !in art) art[k] = v
                    skipped += p.skipped
                } else {
                    val pic = if (name in names) sniff(b) else null
                    if (pic == null) skipped += file else art[name] = pic
                }
            }
        }
        return BonePack(plan, art, skipped)
    }

    /**
     * Which own picture stands for the picture [id] of the stage, given the [own] parts: a name of [own]; null = the built-in
     * picture; "" = nothing is drawn (a part the new hero or place does not have must not stay from the old one).
     */
    fun pick(id: String, own: Set<String>): String? {
        if (id in own) return id
        if (id in heroNames && own.any { it in heroNames }) return when (id) {
            "eye-wide", "eye-happy" -> "eye".takeIf { it in own }.orEmpty()
            "m-o", "m-smile", "m-flat" -> listOf("m-flat", "m-smile", "m-o").firstOrNull { it in own }.orEmpty()
            "bulb-on" -> "bulb-off".takeIf { it in own }.orEmpty()
            else -> ""
        }
        if (id in sceneNames && own.any { it in sceneNames || it in SCENE.map { s -> s.name } }) {
            if (!id.endsWith("-n") && !id.endsWith("-d")) return ""
            val base = id.dropLast(2)
            val other = base + if (id.endsWith("-n")) "-d" else "-n"
            // the hero needs something to walk on: the ground stays when there is no new one
            return base.takeIf { it in own } ?: other.takeIf { it in own } ?: if (base == "ground") null else ""
        }
        return null
    }

    /** The task to paste into an AI chat: [plan] = the filled request for the scenes; [hero] / [place] = wishes, null = not needed. */
    fun request(plan: String, hero: String?, place: String?): String = buildString {
        append("⟦Lumen → AI · ").append(FORMAT).append(" v1⟧\n")
        append("Собери один файл для приложения Lumen. Если умеешь создавать файлы — дай скачать lumen-bones.json; если делаешь растровые картинки — lumen-bones.zip " +
            "(внутри lumen-bones.json и картинки PNG с прозрачным фоном, имя файла = имя детали, например head.png). Иначе верни весь JSON одним блоком кода, без сокращений и «…».\n" +
            "Вид файла: {\"format\":\"").append(FORMAT).append("\",\"version\":1,\"title\":\"…\",\"scenes\":[…]")
        if (hero != null || place != null) append(",\"art\":{\"имя детали\":\"<svg …>…</svg>\"}")
        append("}\n\n=== СЦЕНЫ ===\n").append(plan.trim()).append('\n')
        if (hero == null && place == null) return@buildString
        append("\n=== КАРТИНКИ (art) ===\n" +
            "Каждая деталь — отдельный SVG: viewBox=\"0 0 ширина высота\" точно по таблице, фон прозрачный, атрибуты в одинарных кавычках. " +
            "Можно path, rect, circle, ellipse, polygon, g, linearGradient, radialGradient; нельзя filter, image, text, style, script и ссылки наружу. " +
            "Один стиль, палитра и толщина контура у всех деталей; свет сверху слева.\n")
        if (hero != null) {
            append("\nГерой: ").append(hero.trim().ifEmpty { "придумай по теме ролика" }).append(". Он стоит вполоборота вправо. Руки и ноги нарисованы лёжа слева направо: " +
                "верхний край картинки — передняя сторона, концы скруглены и заходят за сустав. Нарисуй все детали; чего у героя нет — пустой svg. " +
                "Каждая деталь занимает всю свою рамку почти до краёв, иначе между суставами будут щели. Главный признак героя (уши, морда, шерсть, причёска) должен быть крупным и ясным в head; " +
                "добавь тень, блик и узор, не только простые фигуры.\n")
            HERO.forEach { append(it.name).append(' ').append(it.w).append('×').append(it.h).append(" — ").append(it.note).append('\n') }
        }
        if (place != null) {
            append("\nМесто: ").append(place.trim().ifEmpty { "придумай по теме ролика" }).append(". Слои от дальнего к ближнему; для ночи и дня — отдельно с -n и -d (sky-n, sky-d), " +
                "или один слой на всё время без окончания.\n")
            SCENE.forEach { append(it.name).append(' ').append(it.w).append('×').append(it.h).append(" — ").append(it.note).append('\n') }
        }
    }
}
