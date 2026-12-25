/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.pm.PackageManager
import android.text.Editable
import android.text.TextWatcher
import android.util.Base64
import android.view.View
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/*
 * Controls of several voices, shared by "🎬 Clips" and the Cuts of the Studio: a joking style, roles, intonations and
 * the author's own voices.
 */

private val ru get() = Settings.lang == "ru"

private fun written(f: (String) -> Unit) = object : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
    override fun afterTextChanged(s: Editable?) = f(s?.toString().orEmpty())
}

/** The joking style of a text the AI writes ("" — serious). */
internal fun comicPicker(c: Col, start: String, onChange: (String) -> Unit) = with(c) {
    spinner(t("😂 Стиль шутки", "😂 Joking style"), listOf("" to t("Без шуток (обычный текст)", "None (a plain text)")) +
        VoiceCast.COMICS.map { it.id to it.emoji + " " + if (ru) it.ru else it.en }, start) { onChange(it) }
}

/** Several voices and intonations; all off — one voice as before. */
internal fun castOptions(c: Col, start: CastOpt, onChange: (CastOpt) -> Unit) = with(c) {
    var o = start
    val more = Col(ctx, 0)
    val roster = Col(ctx, 0)
    val wish = Col(ctx, 0)
    fun set(n: CastOpt) {
        o = n
        more.root.visibility = if (n.on) View.VISIBLE else View.GONE
        roster.root.visibility = if (n.auto) View.GONE else View.VISIBLE
        wish.root.visibility = if (n.used) View.VISIBLE else View.GONE
        onChange(n)
    }
    check(t("🎭 Многоголосая озвучка: у каждого героя свой голос", "🎭 Several voices: every character has their own"), o.on) { set(o.copy(on = it)) }
    add(more.root, 0)
    more.check(t("✨ Роли голосам раздаёт Gemini по описанию героев", "✨ Gemini gives the voices to the roles by their description"), o.auto) { set(o.copy(auto = it)) }
    more.muted(t("Gemini слушает героев оригинала или читает сценарий, описывает каждого (пол, возраст, характер) и берёт подходящий голос. Каждый голос — отдельный запрос озвучки из дневного лимита.",
        "Gemini hears the people of the original or reads the script, describes each (gender, age, character) and takes a fitting voice. Every voice is a voice request of its own from the daily limit."))
    more.add(roster.root, 0)
    roster.muted(t("Свои голоса по порядку: первая роль — первый голос. «Сам» — любой свободный, подходящий по полу.", "Your voices in order: the first role gets the first voice. \"Any\" — a free one of the right gender."))
    for (k in 0 until 4) roster.spinner(t("Роль ", "Role ") + (k + 1), listOf("" to t("Сам", "Any")) + MyVoices.choices(ru), o.voices.getOrNull(k).orEmpty()) { v ->
        set(o.copy(voices = List(maxOf(4, o.voices.size)) { i -> if (i == k) v else o.voices.getOrNull(i).orEmpty() }))
    }
    check(t("🎚 Своя интонация у каждой реплики", "🎚 An intonation of its own for every line"), o.emote) { set(o.copy(emote = it)) }
    add(wish.root, 0)
    wish.edit(t("Кто говорит и как (необязательно): «ведущий — хриплый и усталый, гость — восторженный»", "Who speaks and how (optional): \"the host is hoarse and tired, the guest is thrilled\""), o.wish, multiline = true)
        .addTextChangedListener(written { set(o.copy(wish = it.trim())) })
    more.root.visibility = if (o.on) View.VISIBLE else View.GONE
    roster.root.visibility = if (o.auto) View.GONE else View.VISIBLE
    wish.root.visibility = if (o.used) View.VISIBLE else View.GONE
}

/** The roles that were given out: every voice can be changed. */
internal fun rolesEditor(c: Col, roles: List<CastRole>, onChange: (List<CastRole>) -> Unit) = with(c) {
    var l = roles
    roles.forEachIndexed { i, r ->
        val who = "🎭 " + r.name + if (r.about.isBlank()) "" else " — " + r.about
        val all = MyVoices.choices(ru)
        spinner(who, if (all.any { it.first == r.voice }) all else listOf(r.voice to MyVoices.nameOf(r.voice)) + all, r.voice) { v ->
            l = l.mapIndexed { k, x -> if (k == i) x.copy(voice = v) else x }
            onChange(l)
        }
    }
}

// ---------- the author's own voices ----------

private var sound: android.media.MediaPlayer? = null

private fun LumenBase.play(base64: String) {
    if (base64.isEmpty()) return
    val f = File(cacheDir, "my_voice_try.wav")
    f.writeBytes(Base64.decode(base64, Base64.DEFAULT))
    sound?.release()
    sound = android.media.MediaPlayer().apply {
        setDataSource(f.absolutePath)
        setOnPreparedListener { it.start() }
        prepareAsync()
    }
}

/** A recording as Google takes it: mono, 16 bit, [MyVoices.RATE], a WAV file in base64. */
private fun wav(pcm: ShortArray, rate: Int): String {
    val p = Studio.normalize(Studio.resample(pcm, rate, MyVoices.RATE))
    val b = ByteBuffer.allocate(p.size * 2).order(ByteOrder.LITTLE_ENDIAN)
    b.asShortBuffer().put(p)
    return Base64.encodeToString(Studio.wavHeader(p.size * 2, MyVoices.RATE) + b.array(), Base64.NO_WRAP)
}

/** "🎤 My voices": invent one by a description or copy one's own; [done] — the list may have changed. */
internal fun LumenBase.myVoices(done: () -> Unit): Unit = bottomSheet(t("🎤 Мои голоса", "🎤 My voices"), onDismiss = done) { dismiss ->
    muted(t("Свой голос появится в списке голосов «Роликов» и «Клипов». Его хранит Google на том ключе Gemini, которым он создан; без использования — год.",
        "Your voice appears among the voices of \"Clips\" and the Cuts. Google keeps it with the Gemini key that made it, a year after its last use."))
    for (v in MyVoices.list) {
        p((if (v.kind == MyVoices.COPY) "🎤 " else "🪄 ") + v.name + if (v.about.isBlank()) "" else " — " + v.about.take(120), 15f)
        button(t("🗑 Удалить", "🗑 Delete"), style = BtnStyle.TEXT) {
            android.app.AlertDialog.Builder(ctx).setTitle(t("Удалить голос «${v.name}»?", "Delete the voice \"${v.name}\"?"))
                .setMessage(t("Он удалится и у Google. Готовые ролики останутся.", "It is deleted at Google too. The videos already made stay."))
                .setPositiveButton(t("Удалить", "Delete")) { _, _ -> Lumen.async({ MyVoices.delete(v) }, ::err) { toast(t("Удалён", "Deleted")); dismiss(); myVoices(done) } }
                .setNegativeButton(t("Отмена", "Cancel"), null).show()
        }
    }

    h2(t("🪄 Придумать голос", "🪄 Invent a voice"))
    muted(t("Опишите словами: пол, возраст, тембр, характер. Настоящих людей не называйте — опишите манеру.", "Describe it: gender, age, timbre, character. Name no real people — describe the manner."))
    val name = edit(t("Название: «Усталый переводчик»", "Name: \"The tired translator\""))
    val about = edit(t("Хриплый мужчина лет пятидесяти, чуть в нос, невозмутимый и ироничный", "A hoarse man of about fifty, slightly nasal, deadpan and ironic"), multiline = true)
    var busy = false
    fun make(kind: String, title: String, words: String, body: () -> String) {
        if (busy) return
        busy = true
        toast(t("Google создаёт голос…", "Google is making the voice…"))
        Lumen.async({ MyVoices.make(kind, title, words, body()) }, { busy = false; err(it) }) { (v, sample) ->
            busy = false
            if (isDestroyed) return@async
            toast(t("Голос «${v.name}» готов", "The voice \"${v.name}\" is ready"))
            play(sample)
            dismiss()
            myVoices(done)
        }
    }
    button(t("🪄 Создать и послушать", "🪄 Make and listen"), style = BtnStyle.TONAL) {
        val s = about.text.toString().trim()
        if (s.length < 10) return@button toast(t("Опишите голос подробнее", "Describe the voice in more detail"))
        make(MyVoices.DESIGN, name.text.toString().trim().ifEmpty { s.take(24) }, s) { MyVoices.designBody(name.text.toString().trim().ifEmpty { s.take(24) }, s) }
    }

    h2(t("🎤 Скопировать свой голос", "🎤 Copy your own voice"))
    muted(t("Нужен ключ Gemini с платным тарифом (на бесплатном Google голоса не копирует). Только голос взрослого: свой или человека, который рядом и сам прочитает согласие: Google сверяет, что обе записи — один человек. Чужие голоса из видео копировать нельзя. Записи уходят в Google, в Lumen не сохраняются.",
        "A Gemini key with billing is needed (Google copies no voices on the free tier). Only an adult's voice: your own or that of a person who is with you and reads the consent: Google checks that both recordings are one person. Voices from videos cannot be copied. The recordings go to Google and are not kept in Lumen."))
    val mine = edit(t("Название голоса", "Name of the voice"))
    var sample: String? = null
    var consent: String? = null
    var rec: StudioRecorder? = null
    fun recorder(label: String, min: Int, max: Int, onDone: (String) -> Unit) {
        lateinit var b: android.widget.TextView
        val mark = add(text(ctx, "", 13f, color = Palette.MUTED), 0) as android.widget.TextView
        var own: StudioRecorder? = null
        fun stop() {
            val r = own ?: return
            own = null
            rec = null
            val pcm = r.stop()
            b.text = label
            val sec = Studio.durationMs(pcm.size, r.rate) / 1000
            if (sec < min) { mark.text = t("Слишком коротко: $sec с, нужно от $min с", "Too short: $sec s, at least $min s are needed"); return }
            mark.text = t("✓ Записано: $sec с", "✓ Recorded: $sec s")
            onDone(wav(pcm.copyOf(minOf(pcm.size, r.rate * max)), r.rate))
        }
        b = button(label, style = BtnStyle.OUTLINED) {
            if (own != null) return@button stop()
            if (rec != null) return@button toast(t("Сначала остановите другую запись", "Stop the other recording first"))
            if (android.os.Build.VERSION.SDK_INT >= 23 && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 77)
                return@button toast(t("Разрешите микрофон и нажмите ещё раз", "Allow the microphone and tap again"))
            }
            val r = StudioRecorder { _, ms -> if (own != null) { mark.text = "● ${ms / 1000} / $max"; if (ms >= max * 1000L || !b.isAttachedToWindow) stop() } }
            try {
                r.start()
                own = r
                rec = r
                b.text = t("⏹ Остановить", "⏹ Stop")
            } catch (e: Exception) { err(e) }
        } as android.widget.TextView
    }
    p(t("1. Образец: ${MyVoices.MIN_SEC}–${MyVoices.MAX_SEC} секунд любой живой речи в тишине", "1. A sample: ${MyVoices.MIN_SEC}–${MyVoices.MAX_SEC} seconds of any lively speech in silence"), 15f)
    recorder(t("● Записать образец", "● Record the sample"), MyVoices.MIN_SEC, MyVoices.MAX_SEC) { sample = it }
    p(t("2. Согласие: прочитайте слово в слово", "2. The consent: read it word for word"), 15f)
    p("«" + MyVoices.consent(ru) + "»", 15f)
    recorder(t("● Записать согласие", "● Record the consent"), 2, MyVoices.MAX_SEC) { consent = it }
    button(t("🎤 Создать копию голоса", "🎤 Make the copy"), style = BtnStyle.TONAL) {
        val a = sample
        val b = consent
        if (a == null || b == null) return@button toast(t("Нужны обе записи: образец и согласие", "Both recordings are needed: the sample and the consent"))
        val title = mine.text.toString().trim().ifEmpty { t("Мой голос", "My voice") }
        make(MyVoices.COPY, title, "") { MyVoices.copyBody(title, a, b) }
    }
}
