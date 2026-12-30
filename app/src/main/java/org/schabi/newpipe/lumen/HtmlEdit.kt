/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.Base64
import java.io.ByteArrayOutputStream

/**
 * A page changed by an AI without writing it anew: the AI gets the whole file with numbered lines and answers with edits,
 * so the drawing of the heroes stays byte for byte. (A page written anew came back three to five times shorter, with
 * other heroes.) Pure, tested.
 */
object HtmlEdit {
    /** [call] whose answer did not come in time fails as a busy model does: the next model is asked. Pure, tested. */
    fun <T> timely(call: () -> T): T = try {
        call()
    } catch (e: java.net.SocketTimeoutException) {
        throw LlmException(t("Модель не ответила вовремя. Попробуйте ещё раз чуть позже.", "The model did not answer in time. Try again a little later."), code = 504).apply { initCause(e) }
    }

    private val DATA = Regex("data:[^\"')\\s]{200,}")
    private val HEAD = Regex("<<<\\s*(\\d+)\\s*(?:[-–—]\\s*(\\d+))?\\s*(\\+)?\\s*")
    private val NUM = Regex("^\\d+\\| ?")
    private val SHAPE = Regex("<(?:path|circle|ellipse|rect|polygon|polyline|line|linearGradient|radialGradient|stop)\\b[^>]*>", RegexOption.IGNORE_CASE)

    private fun lines(s: String) = s.replace("\r\n", "\n").split("\n")

    /** Can the page be edited by lines? Not when all of its code sits in a few endless lines. */
    fun usable(html: String): Boolean {
        val l = lines(DATA.replace(html, ""))
        return l.size >= 40 && l.filter { it.length > 3000 }.sumOf { it.length } < html.length * 0.4
    }

    /** The file as the AI sees it: numbered lines, embedded pictures and fonts shortened. */
    fun numbered(html: String): String {
        var k = 0
        return lines(DATA.replace(html) { "data:KEEP${k++}" }).withIndex().joinToString("\n") { (i, s) -> "${i + 1}| $s" }
    }

    private class Edit(val from: Int, val to: Int, val body: List<String>)

    /** How many lines of the page were kept, and the new page. */
    class Result(val html: String, val edits: Int, val kept: Int, val of: Int)

    /** The page with the edits of the [answer]; throws [IllegalArgumentException] with the reason when they do not fit. */
    fun apply(html: String, answer: String): Result {
        val data = DATA.findAll(html).map { it.value }.toList()
        val src = lines(html).toMutableList()
        val size = src.size
        val edits = ArrayList<Edit>()
        var head: MatchResult? = null
        val body = ArrayList<String>()
        for (s in lines(answer)) {
            val h = head
            if (h == null) {
                head = HEAD.matchEntire(s.trim())
                body.clear()
            } else if (s.trim() == ">>>") {
                val a = h.groupValues[1].toInt()
                val b = h.groupValues[2].toIntOrNull() ?: a
                val text = if (body.isNotEmpty() && body.all { NUM.containsMatchIn(it) }) body.map { NUM.replaceFirst(it, "") } else body.toList()
                edits += if (h.groupValues[3].isNotEmpty()) Edit(b + 1, b, text) else Edit(a, b, text)
                head = null
            } else {
                require(HEAD.matchEntire(s.trim()) == null) { "an edit has no end" }
                body += s
            }
        }
        require(head == null) { "the last edit is cut" }
        require(edits.isNotEmpty()) { "no edits in the answer" }
        val sorted = edits.withIndex().sortedWith(compareBy({ it.value.from }, { it.value.to }, { it.index })).map { it.value }
        var last = 0
        for (e in sorted) {
            require(e.from in 1..size + 1 && e.to <= size && e.to >= e.from - 1) { "an edit is out of the file: ${e.from}-${e.to}" }
            require(e.from > last) { "edits overlap at line ${e.from}" }
            last = maxOf(last, e.to)
        }
        for (e in sorted.asReversed()) {
            repeat(e.to - e.from + 1) { src.removeAt(e.from - 1) }
            src.addAll(e.from - 1, e.body.map { s -> Regex("data:KEEP(\\d+)").replace(s) { m -> data.getOrNull(m.groupValues[1].toInt()) ?: m.value } })
        }
        return Result(src.joinToString("\n"), edits.size, size - sorted.sumOf { it.to - it.from + 1 }, size)
    }

    /** Share of the drawn shapes of [old] that [new] still has (1 — all). */
    fun shapes(old: String, new: String): Double {
        val a = SHAPE.findAll(old).map { it.value }.toSet()
        if (a.size < 10) return 1.0
        val b = SHAPE.findAll(new).map { it.value }.toSet()
        return a.count { it in b }.toDouble() / a.size
    }

    private val LIVE = Regex("(\"live\"\\s*:\\s*)true")

    /**
     * An edited page keeps some of its times as numbers whatever its passport promises (the ending came in the middle of a
     * longer voice): Lumen stretches its scenes by itself.
     */
    fun timed(html: String): String = LIVE.replaceFirst(html, "$1false")

    // ---------- requests ----------

    const val SYSTEM = "You are a motion designer and scriptwriter who edits animated HTML5 videos with recurring characters. Answer with edit blocks only."

    private const val FORM = "Файл НЕ переписывай: приложение само возьмёт его и применит твои правки, всё остальное останется байт в байт. Ответ — только блоки правок, без пояснений и без ```:\n" +
        "<<<120-158\nновый код вместо строк 120–158 включительно\n>>>\n<<<300+\nновый код, который вставляется после строки 300\n>>>\n" +
        "Номера — всегда из файла ниже; блоки не пересекаются; «номер| » в новый код не пиши. Чтобы удалить строки — пустой блок. Встроенные файлы сокращены до data:KEEP0 — так их и оставляй.\n"

    private const val CARE = "Перед ответом проверь: скобки и кавычки закрыты, переменные не объявлены дважды, всё, что используется, существует.\n"

    /** The next video of the series made out of the template [html]. */
    fun next(html: String, task: String, protocol: String, seen: Boolean): String =
        "Ниже — готовая страница ролика серии, это ШАБЛОН. Каждая строка пронумерована: «номер| код». Нужен следующий ролик той же серии: те же герои, тот же мир и качество рисунка, но новая история.\n\n" + FORM +
            "\nНЕЛЬЗЯ ТРОГАТЬ: разметку, пути, градиенты, цвета и размеры героев; вспомогательные функции; масштаб сцены. Не рисуй героев заново и не рисуй их копии. Фон, свет и эффекты оставь, если история идёт в том же месте.\n" +
            "ЕСЛИ НУЖНО ДРУГОЕ МЕСТО: старые слои места скрой (opacity 0 или display none), а новые добавь отдельными группами SVG или рисованием на том же canvas — так же подробно: несколько планов, градиенты, свет, тени, живое движение. " +
            "Герои стоят или сидят на новой опоре, ничего не висит в воздухе; то, что было опорой в шаблоне, из кадра убрано.\n" +
            "НУЖНО ИЗМЕНИТЬ:\n" +
            "1. Паспорт: вставь в <head> <script type=\"application/json\" id=\"lumen\"> (если он есть — замени) с новыми сценами и текстом.\n" +
            "2. Всё время в коде: длительность, реплики, список сцен, камера, позы, мимика, титры, эффекты. Ни одно действие, надпись или реплика прежней истории не должны остаться: проверь каждое условие вида t < 5.5.\n" +
            "3. Движения героев: перепиши участки, где задаются их позы (координаты, повороты рук, головы, корпуса, рот, глаза, брови), под новую историю. Те же переменные, элементы и диапазоны углов, что в шаблоне: так герой не сломается. Присвой значения всем элементам, которые шаблон менял в каждом кадре.\n" +
            "4. Надписи: заголовок страницы, титры, наклейки, финальная карточка, имена.\n" +
            "5. Чего новой истории не нужно (предметы, второстепенные герои, вспышки) — скрой; что нужно — добавь: новые предметы рисуй в SVG в том же стиле (контур, градиенты, свет, столько же деталей) и вложи в группу руки героя, если он предмет держит, или поставь на ту же опору.\n" +
            "Каждые 2–3 секунды — новое действие, смена плана камеры или реакция; герои взаимодействуют друг с другом и с предметами.\n" + CARE +
            "\n" + protocol + "\nПункт протокола про полный код страницы к этому ответу не относится: ответ — блоки правок.\n" +
            "\nЗАДАНИЕ\n" + task + (if (seen) "\nНа картинке — кадры шаблона: так герои и мир обязаны выглядеть.\n" else "") + "\nШАБЛОН:\n" + numbered(html)

    private fun change(html: String, what: String): String = "Ниже — HTML-страница анимированного ролика. Каждая строка пронумерована: «номер| код».\n" + FORM +
        "Чего не касается задание — не трогай: герои, рисунок и движения остаются прежними.\n" + CARE + "\nЗАДАНИЕ\n" + what + "\n\nСТРАНИЦА:\n" + numbered(html)

    fun fix(html: String, wish: String, problem: String, seen: Boolean): String = change(html,
        (if (problem.isBlank()) "" else "Ошибка: ${problem.trim()}\n") + (if (wish.isBlank()) "Исправь ошибку." else "Что изменить: ${wish.trim()}") + (if (seen) "\nНа картинке — кадры этой страницы сейчас, слева направо по времени." else ""))

    fun repair(html: String, problem: String): String = change(html, "Страница не работает: ${problem.trim()}\nНомер строки в скобках может быть неточным. Найди причину и исправь; проверь весь код на другие такие же ошибки: лишние и незакрытые скобки, повторные объявления, пропавшие переменные и функции.")

    fun review(html: String, topic: String): String = change(html,
        "Сравни кадры. Верхний ряд картинки — кадры шаблона серии (эталон рисунка и героев), нижний — кадры этой страницы слева направо по времени. Тема ролика: ${topic.trim()}.\n" +
            "Найди в нижнем ряду ошибки и исправь их в коде: герой или его часть выглядят не так, как в шаблоне; части тела висят отдельно, торчат сквозь предметы или лежат поверх того, за чем должны быть; предмет не в руке, висит в воздухе или закрывает лицо; " +
            "остались предметы и надписи прежней истории; надпись обрезана или закрывает героя; кадр почти пустой; новый фон или предмет нарисован проще, чем в шаблоне.\nЕсли всё хорошо — ответь одним словом OK.")
}

/** Asks an AI for a page and does not take it before it has run (worker thread). */
internal class HtmlMaker(private val app: Context, private val prov: Provider, private val p: HtmlProject, private val old: String,
    private val say: (String) -> Unit, private val log: (String) -> Unit) {
    class Made(val html: String, val before: List<Bitmap>)
    private class Bad(msg: String) : Exception(msg)

    private val sees = prov.kind == ApiKind.GEMINI
    private val models = if (sees) HtmlShow.pageModels(prov.smartModel) else listOf(prov.smartModel)

    private fun ask(model: String, user: String, picture: Bitmap?): LlmReply = HtmlEdit.timely { Llm.complete(prov, model, HtmlEdit.SYSTEM, user, maxTokens = if (sees) 60_000 else 32_000,
        task = "studio_html", pid = "studio", image = picture?.let { b ->
            ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray().let { Base64.encodeToString(it, Base64.NO_WRAP) }
        }, media = MediaOpts(thinkingLevel = "low"), neighbours = false) }

    /** Edits of [model] on [html]; [least] — share of the shapes of [html] that must stay. */
    private fun edit(model: String, html: String, user: String, picture: Bitmap?, least: Double, what: String): String? {
        val r = ask(model, user, picture)
        BgTasks.checkpoint()
        if (what == "review" && !r.text.contains("<<<")) return null
        if (r.truncated) throw Bad("the answer is cut")
        val e = try { HtmlEdit.apply(html, r.text) } catch (x: IllegalArgumentException) { throw Bad(x.message.orEmpty()) }
        val s = HtmlEdit.shapes(html, e.html)
        log("$what by $model: ${e.edits} edits, ${e.kept} of ${e.of} lines kept, ${Math.round(s * 100)}% of the shapes, ${html.length} → ${e.html.length} B")
        if (s < least) throw Bad(t("ИИ выбросил часть рисунка героев.", "The AI dropped a part of the drawing of the heroes."))
        return e.html
    }

    private fun row(l: List<Bitmap>): Bitmap = sheet(listOf(l))

    private fun sheet(rows: List<List<Bitmap>>): Bitmap {
        val w = rows.maxOf { r -> r.sumOf { it.width } }
        val out = Bitmap.createBitmap(w, rows.sumOf { it.first().height } + 12 * (rows.size - 1), Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE)
        var y = 0f
        for (r in rows) {
            var x = 0f
            for (b in r) {
                c.drawBitmap(b, x, y, null)
                x += b.width
            }
            y += r.first().height + 12
        }
        return out
    }

    private fun frames(html: String): List<Bitmap> = HtmlJob.frames(app, p, html, say, log)

    /**
     * The page [old] changed by [brief] (it is told whether a picture of the frames goes along). Every page is run; its error goes
     * back to the AI. With a [topic] the frames are compared with those of [old] and corrected once.
     */
    fun make(brief: (Boolean) -> String, topic: String?, least: Double): Made {
        say(t("Снимаю кадры шаблона…", "Taking the frames of the template…"))
        val before = try { frames(old) } catch (e: HtmlHost.PageError) {
            log("the page itself does not run: ${e.message}")
            emptyList()
        }
        val picture = if (sees && before.isNotEmpty()) row(before) else null
        val user = brief(picture != null)
        var last: Exception? = null
        for (round in 0..1) {
            for (m in models) try {
                say(t("Gemini готовит правки к файлу… обычно до 2 минут", "Gemini is preparing the edits… usually up to 2 minutes"))
                var html = edit(m, old, user, picture, least, "edit") ?: continue
                val (fixed, shots) = running(m, html)
                html = fixed
                if (topic != null && sees && before.isNotEmpty() && shots != null) html = reviewed(m, html, topic, before, shots)
                return Made(if (topic != null) HtmlEdit.timed(html) else html, before)
            } catch (e: Bad) {
                log("$m: rejected: ${e.message}")
                last = IllegalStateException(t("ИИ прислал неисправную страницу: ", "The AI sent a broken page: ") + e.message + ". " + t("Прежняя анимация осталась на месте, попробуйте ещё раз.", "The present animation is kept, try again."))
            } catch (e: LlmException) {
                log("$m: ${e.message}")
                if (e.code != 429 && e.code != 404 && e.code !in 500..599) throw e
                last = e
                say(t("Модель занята, пробую следующую…", "The model is busy, trying the next one…"))
            }
            // broken answers of every model are not worth the whole round again
            if (last !is LlmException) break
            if (round == 0) {
                say(t("Все модели заняты, повторю через 20 секунд…", "All the models are busy, trying again in 20 seconds…"))
                repeat(40) {
                    BgTasks.checkpoint()
                    Thread.sleep(500)
                }
            }
        }
        throw last ?: IllegalStateException("no model")
    }

    /** [html] that runs, and its frames: the errors of the page go back to the AI. */
    private fun running(model: String, start: String): Pair<String, List<Bitmap>> {
        var html = start
        for (k in 0..REPAIRS) try {
            return html to frames(html)
        } catch (e: HtmlHost.PageError) {
            log("the page does not run: ${e.message}")
            if (k == REPAIRS || !HtmlEdit.usable(html)) throw Bad(e.message.orEmpty())
            say(t("В коде ошибка, Gemini исправляет…", "An error in the code, Gemini is fixing it…"))
            html = edit(model, html, HtmlEdit.repair(html, e.message.orEmpty()), null, 0.95, "repair") ?: html
        }
        throw Bad("no page")
    }

    /** [html] without the name [channel] of the author of a retold video; anything wrong leaves it as it is (worker thread). */
    fun scrub(model: String, html: String, channel: String): String = try {
        say(t("Убираю имя автора видео…", "Removing the name of the author of the video…"))
        val clean = edit(model, html, HtmlEdit.fix(html, "Убери из текста диктора, реплик, надписей, титров и кода все упоминания «${channel.trim()}» — это автор исходного видео, " +
            "его имя и канал называть нельзя. Фразы перестрой так, чтобы смысл остался, без «в этом видео» и «автор говорит». Больше ничего не меняй.", "", false), null, 0.95, "scrub") ?: html
        running(model, clean).first.also { log("scrub: " + if (HtmlRetell.names(it, channel)) "the name is still there" else "the name is gone") }
    } catch (e: Exception) {
        if (e is java.util.concurrent.CancellationException || e is InterruptedException) throw e
        log("scrub failed: ${e.message}")
        html
    }

    /** A page written anew by [model], set running (worker thread). */
    fun checked(model: String, html: String): String = try {
        running(model, html).first
    } catch (e: Bad) {
        throw IllegalStateException(t("Страница от ИИ не запускается: ", "The page of the AI does not run: ") + e.message)
    }

    /** One look at the frames next to those of the template; anything wrong with it leaves [html] as it is. */
    private fun reviewed(model: String, html: String, topic: String, before: List<Bitmap>, shots: List<Bitmap>): String = try {
        say(t("Сравниваю кадры с шаблоном…", "Comparing the frames with the template…"))
        val better = edit(model, html, HtmlEdit.review(html, topic), sheet(listOf(before, shots)), 0.95, "review")
        if (better == null) log("review: the frames are fine") else frames(better)
        better ?: html
    } catch (e: Bad) {
        log("review rejected: ${e.message}")
        html
    } catch (e: HtmlHost.PageError) {
        log("review rejected: ${e.message}")
        html
    } catch (e: LlmException) {
        log("no review: ${e.message}")
        html
    }

    private companion object {
        const val REPAIRS = 3
    }
}
