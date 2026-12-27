/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.text.Editable
import android.text.TextWatcher
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout

/*
 * Controls of "🎬 Clips" that the Cuts of the Studio use as well: the manner of the voice, the order of models, the
 * 100 prompts with the author's own ones, the transitions and the editor of a prompt.
 */

private val ru get() = Settings.lang == "ru"

internal fun typing(f: (String) -> Unit) = object : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
    override fun afterTextChanged(s: Editable?) = f(s?.toString().orEmpty())
}

internal fun transLabel(id: String) = "⇆ " + EditColor.transName(id)

/** The author's own order of models, of text or of the [voice]; [first] gets the top text model, [has] is told whether there is an order. */
internal fun LumenBase.modelOrder(c: Col, voice: Boolean = false, first: (String) -> Unit = {}, has: (Boolean) -> Unit) = with(c) {
    fun put(l: List<String>) { if (voice) RemakePrefs.voiceOrder = l else RemakePrefs.order = l }
    val box = Col(ctx, 0)
    fun fill() {
        val l = if (voice) RemakePrefs.voiceOrder else RemakePrefs.order
        has(l.isNotEmpty())
        if (!voice) l.firstOrNull()?.let(first)
        box.root.removeAllViews()
        box.h2(if (voice) t("🥇 Свой порядок моделей голоса", "🥇 Your own order of voice models") else t("🥇 Свой порядок моделей", "🥇 Your own order of models"))
        box.muted(if (voice) (if (l.isEmpty()) t("Не задан: действует «Модель голоса» выше. ", "Not set: \"Voice model\" above works. ") else "") +
            t("Озвучивать будут только отмеченные модели, каждая сначала на всех ваших ключах. Кончатся все — ролик остановится на озвучке, и его можно продолжить, когда лимит обновится. Flash Lite не слушается «Манеры голоса».",
                "Only the ticked models read, each with all your keys first. When all are out, the video stops at the voice and can go on once the limit is renewed. Flash Lite does not follow the manner of the voice.")
        else if (l.isEmpty()) t("Не задан: первой отвечает модель выше, потом запасные Lumen. Отметьте модели по порядку, и при лимите Lumen пойдёт по вашему списку.",
            "Not set: the model above answers first, then the spare ones of Lumen. Tick models in order, and at a limit Lumen goes by your list.")
        else t("Модель пробуется на всех ваших ключах, и только потом Lumen берёт следующую. Действует на реплики, вычитку и поиск видео.",
            "A model is tried with all your keys, only then Lumen takes the next one. It works for lines, proofreading and finding videos."))
        for ((k, m) in l.withIndex()) {
            box.p("${k + 1}. " + m.removePrefix("gemini-") + GeminiPool.spentKeys(m).let { s -> if (s.isEmpty()) "" else "\n⏳ " + s.joinToString("; ") }, 15f)
            box.row(
                btn(ctx, t("↑ Выше", "↑ Up"), style = BtnStyle.TEXT) { if (k > 0) { put(l.toMutableList().apply { add(k - 1, removeAt(k)) }); fill() } },
                btn(ctx, t("↓ Ниже", "↓ Down"), style = BtnStyle.TEXT) { if (k < l.lastIndex) { put(l.toMutableList().apply { add(k + 1, removeAt(k)) }); fill() } },
                btn(ctx, t("✕ Убрать", "✕ Remove"), style = BtnStyle.TEXT) { put(l - m); fill() }
            )
        }
        if (l.isNotEmpty() && !voice) box.check(t("Если все заняты, спросить запасные Lumen", "When all are out, ask the spare ones of Lumen"), RemakePrefs.spare) { RemakePrefs.spare = it }
        box.button(t("＋ Загрузить список моделей и отметить", "＋ Load the list of models and tick"), style = BtnStyle.TONAL) {
            toast(t("Загружаю список…", "Loading the list…"))
            Lumen.async({ Llm.listModels(Provider.GEMINI).let { if (voice) GeminiVoice.voiceModels(it) else Remake.textModels(it) } }, ::err) { all -> pickModels(all, voice) { fill() } }
        }
        if (l.isNotEmpty()) box.button(t("Вернуть порядок Lumen", "Back to the order of Lumen"), style = BtnStyle.TEXT) { put(emptyList()); fill() }
    }
    add(box.root, 0)
    fill()
}

/** Models of the key: a tap gives the next number, a tap again takes it away. */
private fun LumenBase.pickModels(all: List<String>, voice: Boolean, done: () -> Unit) {
    if (all.isEmpty()) return toast(t("Список пуст", "The list is empty"))
    bottomSheet(t("Модели по приоритету", "Models by priority"), onDismiss = done) { dismiss ->
        muted(if (voice) t("Нажимайте в том порядке, в каком им озвучивать: первая — главная. Если модель откажет, Lumen возьмёт следующую.", "Tap in the order they are to read: the first is the main one. When a model refuses, Lumen takes the next one.")
        else t("Нажимайте в том порядке, в каком их спрашивать: первая — главная. Не каждая модель умеет смотреть видео и работает на бесплатном ключе: если откажет, Lumen возьмёт следующую.",
            "Tap in the order they are to be asked: the first is the main one. Not every model can watch videos or works with a free key: when it refuses, Lumen takes the next one."))
        val box = Col(ctx, 0)
        fun fill() {
            val on = if (voice) RemakePrefs.voiceOrder else RemakePrefs.order
            box.root.removeAllViews()
            box.chips((on.filter { it !in all } + all).map { m ->
                val k = on.indexOf(m)
                chip(ctx, (if (k >= 0) "${k + 1}. " else "") + m.removePrefix("gemini-"), k >= 0) { (if (k >= 0) on - m else on + m).let { if (voice) RemakePrefs.voiceOrder = it else RemakePrefs.order = it }; fill() }
            }, collapseAfter = 99)
        }
        add(box.root, 4)
        fill()
        button(t("Готово", "Done"), primary = true) { dismiss() }
    }
}

/** Manner of the voice: a ready one, Gemini's choice ([auto]) and the author's own words, which can be kept in ⭐. */
internal fun LumenBase.manner(c: Col, start: ROptions, auto: Boolean, onChange: (ROptions) -> Unit) = with(c) {
    var o = start
    fun set(n: ROptions) { o = n; onChange(n) }
    spinner(t("Манера голоса", "Manner of the voice"), listOf("" to t("Без пожеланий (как читает голос)", "None (as the voice reads)")) +
        (if (auto) listOf(Remake.TONE_AUTO to t("✨ Авто: Gemini подберёт под текст", "✨ Auto: Gemini picks it for the text")) else emptyList()) +
        VoiceTone.ALL.map { it.id to VoiceTone.label(it, ru) }, if (!auto && o.tone == Remake.TONE_AUTO) "" else o.tone) { set(o.copy(tone = it)) }
    val w = edit(t("Свои пожелания: паузу перед ценой, в конце с улыбкой", "Your own wishes: a pause before the price, a smile at the end"), o.wish, multiline = true)
    w.addTextChangedListener(typing { s -> set(o.copy(wish = s.trim())) })
    row(
        btn(ctx, t("⭐ Мои", "⭐ Mine"), style = BtnStyle.TEXT) {
            val l = myWishes
            if (l.isEmpty()) toast(t("Пока пусто: напишите пожелание и нажмите «Сохранить»", "Empty so far: write a wish and tap Save"))
            else android.app.AlertDialog.Builder(ctx).setTitle(t("⭐ Мои пожелания", "⭐ My wishes")).setItems(l.toTypedArray()) { _, k -> w.setText(l[k]) }.setNegativeButton(t("Отмена", "Cancel"), null).show()
        },
        btn(ctx, t("＋ Сохранить", "＋ Save"), style = BtnStyle.TEXT) {
            val s = w.text.toString().trim()
            if (s.isEmpty()) toast(t("Напишите пожелание", "Write a wish")) else { myWishes = (listOf(s) + myWishes).distinct().take(50); toast(t("Сохранено в «⭐ Мои»", "Saved to ⭐ Mine")) }
        },
        btn(ctx, t("🗑 Из «Мои»", "🗑 From Mine"), style = BtnStyle.TEXT) {
            val s = w.text.toString().trim()
            if (s in myWishes) { myWishes = myWishes - s; toast(t("Убрано", "Removed")) } else toast(t("Такого пожелания в «Мои» нет", "There is no such wish in Mine"))
        }
    )
    muted(t("Пожелания выполняют сильная 3.8 Flash и запасная 3.1 Flash. Слабая 3.8 Flash Lite зачитывает их вслух, поэтому ей они не отправляются. Точную скорость словами не задать.",
        "The strong 3.8 Flash and the spare 3.1 Flash follow the wishes. The weak 3.8 Flash Lite reads them aloud, so it does not get them. Words cannot set the exact speed."))
}

private var myWishes: List<String>
    get() = runCatching { org.json.JSONArray(Lumen.prefs.getString("remake_my_wishes", "[]")).let { a -> (0 until a.length()).map { a.optString(it) } } }.getOrDefault(emptyList())
    set(v) = Lumen.prefs.edit().putString("remake_my_wishes", org.json.JSONArray(v).toString()).apply()

/** The 100 ready prompts and the author's own; [typed] — the text of the field (to keep it as a template), null — no such button. */
internal fun LumenBase.templates(typed: (() -> String)?, onPick: (String) -> Unit) = bottomSheet(t("📚 Готовые промпты", "📚 Ready prompts")) { dismiss ->
    muted(t("Нажмите — текст попадёт в поле, там его можно поправить. Язык выбирается отдельно. [В скобках] — то, что нужно вписать.",
        "Tap — the text goes to the field, where you can change it. The language is chosen apart. [Brackets] — what you have to fill in."))
    var mine = myTemplates
    val groups = listOf(RemakeTemplates.MINE_GROUP) + RemakeTemplates.GROUPS
    var group = Lumen.prefs.getString("remake_tpl_group", null)?.takeIf { g -> groups.any { it.id == g } }
        ?: if (mine.isNotEmpty()) RemakeTemplates.MINE else RemakeTemplates.GROUPS.first().id
    if (typed != null) button(t("＋ Сохранить текущий промпт в «Мои»", "＋ Save the current prompt to Mine"), style = BtnStyle.TONAL) {
        val cur = typed().trim()
        if (cur.none { it.isLetterOrDigit() }) return@button toast(t("Сначала напишите промпт в поле", "Write a prompt in the field first"))
        val name = EditText(ctx).apply { hint = t("Название шаблона", "Template name"); setText(cur.lineSequence().first().take(40)) }
        android.app.AlertDialog.Builder(ctx).setTitle(t("Сохранить шаблон", "Save the template")).setView(name)
            .setPositiveButton(t("Сохранить", "Save")) { _, _ ->
                myTemplates = RemakeTemplates.addMine(myTemplates, name.text.toString(), cur, "m" + System.currentTimeMillis())
                Lumen.prefs.edit().putString("remake_tpl_group", RemakeTemplates.MINE).apply()
                toast(t("Сохранено в «⭐ Мои»", "Saved to ⭐ Mine"))
                dismiss()
            }.setNegativeButton(t("Отмена", "Cancel"), null).show()
    }
    val q = edit(t("🔍 Поиск: реклама, шутка, новости…", "🔍 Search: ad, joke, news…"))
    val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    fun fill() {
        box.removeAllViews()
        val query = q.text.toString().trim()
        val list = if (query.isNotEmpty()) RemakeTemplates.search(query, mine) else if (group == RemakeTemplates.MINE) mine else RemakeTemplates.inGroup(group)
        if (query.isEmpty() && group == RemakeTemplates.MINE && mine.isEmpty())
            box.addView(text(ctx, t("Пока пусто. Напишите промпт в поле и нажмите «＋ Сохранить текущий промпт».", "Empty so far. Write a prompt in the field and tap \"＋ Save the current prompt\"."), 13f, color = Palette.MUTED))
        for (tpl in list) box.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundBg(Palette.ACCENT_SOFT, 12f, ctx)
            addView(text(ctx, tpl.emoji + " " + if (ru) tpl.ru else tpl.en, 15f, bold = true))
            addView(text(ctx, tpl.prompt, 13f, color = Palette.MUTED).apply { maxLines = 3 })
            if (tpl.group == RemakeTemplates.MINE) addView(btn(ctx, t("🗑 Удалить шаблон", "🗑 Delete the template"), style = BtnStyle.TEXT) {
                myTemplates = myTemplates.filter { it.id != tpl.id }
                mine = myTemplates
                fill()
            })
            isClickable = true
            setOnClickListener {
                Lumen.prefs.edit().putString("remake_tpl_group", tpl.group).apply()
                onPick(tpl.prompt)
                dismiss()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        if (list.isEmpty()) box.addView(text(ctx, t("Ничего не нашлось", "Nothing found"), 13f, color = Palette.MUTED))
    }
    add(choiceChips(ctx, groups.map { it.id to if (ru) it.ru else it.en }, group) { group = it; Lumen.prefs.edit().putString("remake_tpl_group", it).apply(); q.setText(""); fill() }, 4)
    q.addTextChangedListener(typing { fill() })
    add(box, 4)
    fill()
}

/** The 100 ways to retell a news. A tap puts the wishes and, when ticked, the intonation into [RetellPrefs]; then [onPick]. */
internal fun LumenBase.retellTemplates(onPick: () -> Unit) = bottomSheet(t("📚 Шаблоны пересказа", "📚 Retelling templates")) { dismiss ->
    muted(t("Нажмите на шаблон: текст попадёт в «Пожелания», там его можно поправить.", "Tap a template: its text goes to the wishes, where you can change it."))
    check(t("Ставить и интонацию шаблона", "Set the template's intonation too"), Lumen.prefs.getBoolean("retell_tpl_tone", true)) { Lumen.prefs.edit().putBoolean("retell_tpl_tone", it).apply() }
    val groups = RetellTemplates.GROUPS
    var group = Lumen.prefs.getString("retell_tpl_group", null)?.takeIf { g -> groups.any { it.id == g } } ?: groups.first().id
    val q = edit(t("🔍 Поиск: факты, шёпот, спорт…", "🔍 Search: facts, whisper, sport…"))
    val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    fun fill() {
        box.removeAllViews()
        val query = q.text.toString().trim()
        val list = if (query.isNotEmpty()) RetellTemplates.search(query) else RetellTemplates.inGroup(group)
        for (r in list) box.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundBg(Palette.ACCENT_SOFT, 12f, ctx)
            addView(text(ctx, r.emoji + " " + if (ru) r.ru else r.en, 15f, bold = true))
            addView(text(ctx, r.prompt, 13f, color = Palette.MUTED))
            addView(text(ctx, t("Интонация: ", "Intonation: ") + VoiceTone.label(VoiceTone.of(r.tone), ru) + ", " + r.say, 13f))
            isClickable = true
            setOnClickListener {
                Lumen.prefs.edit().putString("retell_tpl_group", r.group).apply()
                RetellPrefs.wish = r.prompt
                if (Lumen.prefs.getBoolean("retell_tpl_tone", true)) RetellPrefs.opt = RetellPrefs.opt.copy(tone = r.tone, wish = r.say)
                dismiss()
                onPick()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        if (list.isEmpty()) box.addView(text(ctx, t("Ничего не нашлось", "Nothing found"), 13f, color = Palette.MUTED))
    }
    add(choiceChips(ctx, groups.map { it.id to if (ru) it.ru else it.en }, group) { group = it; Lumen.prefs.edit().putString("retell_tpl_group", it).apply(); q.setText(""); fill() }, 4)
    q.addTextChangedListener(typing { fill() })
    add(box, 4)
    fill()
}

/** The author's own templates ("⭐ Mine"). */
private var myTemplates: List<RTemplate>
    get() = RemakeTemplates.mineFrom(Lumen.prefs.getString("remake_my_templates", "[]"))
    set(v) = Lumen.prefs.edit().putString("remake_my_templates", RemakeTemplates.mineJson(v)).apply()

/** The 50 transitions by groups; a tap picks one. */
internal fun LumenBase.transSheet(current: String, onPick: (String) -> Unit) = bottomSheet(t("⇆ Переход", "⇆ Transition")) { dismiss ->
    muted(t("Так ролик переходит в вашу концовку (и обратно, если она вставлена в середину или в начало).",
        "How the video goes into your clip (and back, when it is put at the start or in the middle)."))
    add(choiceChips(ctx, listOf("" to t("Без перехода (склейка)", "None (a cut)")), current) { onPick(it); dismiss() }, 8)
    for (g in EditTrans.GROUPS) {
        add(text(ctx, if (ru) g.ru else g.en, 14f, bold = true), 12)
        add(choiceChips(ctx, EditTrans.inGroup(g.id).map { it.id to if (ru) it.ru else it.en }, current) { onPick(it); dismiss() }, 4)
    }
}

internal fun LumenBase.promptEditor(c: Col, title: String, key: String, hint: String) = with(c) {
    h2(title)
    muted(hint)
    val pr = edit("", Prompts.get(key), multiline = true)
    pr.maxLines = 8
    row(
        btn(ctx, t("Сохранить", "Save"), style = BtnStyle.TONAL) {
            val v = pr.text.toString()
            Prompts.set(key, if (v.trim() == Prompts.defaults[key]?.trim()) "" else v)
            toast(t("Сохранено", "Saved"))
        },
        btn(ctx, t("Вернуть исходный", "Restore the default"), style = BtnStyle.TEXT) { Prompts.set(key, ""); pr.setText(Prompts.get(key)) }
    )
}
