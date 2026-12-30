/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

/** The "Retelling" tab of [RemakeActivity]: a link to a news, the length and one button. */
internal class RemakeRetellUi(private val a: RemakeActivity) {
    /** The link or the text typed in. */
    var input = ""

    fun main(c: Col) {
        c.muted(t("Gemini сам открывает ссылку, читает статью и интересно её пересказывает, а видеоряд собирается из картинок самой статьи. Получается вертикальный ролик с озвучкой и субтитрами.",
            "Gemini opens the link itself, reads the article and retells it, and the pictures come from the article itself. The result is a vertical video with a voice and subtitles."))
        c.card {
            h2(t("1. Новость", "1. The news"))
            edit(t("Ссылка на статью или её текст", "A link to the article or its text"), input, multiline = true).apply { maxLines = 6 }.addTextChangedListener(a.changed { input = it })
            muted(t("Проще всего: в браузере или Google «Поделиться» → «Пересказать новость». Если сайт не открывается, вставьте сам текст.",
                "The easiest way: \"Share\" → \"Пересказать новость\" in a browser or Google. If the site does not open, paste the text itself."))
        }
        c.card {
            h2(t("Из чего видеоряд", "What the picture is made of"))
            muted(t("Здесь ниже — ролик из картинок самой статьи. Ту же новость можно рассказать и без них: персонажами в анимации или видеоклипами, подобранными по смыслу. У этих способов свои настройки, они откроются с вашей ссылкой.",
                "Below is a video of the pictures of the article itself. The same news can be told without them: by characters in an animation or with video clips found by the meaning. These ways have their own settings and open with your link."))
            button(t("🧩 Пересказать в анимации", "🧩 Retell in an animation"), style = BtnStyle.TONAL) { other { HtmlActivity.retellIntent(a, it, true) } }
            button(t("🎞 Пересказать через клипы", "🎞 Retell through the Clips"), style = BtnStyle.TONAL) { other { StudioActivity.retellIntent(a, it, true) } }
        }
        c.card {
            h2(t("2. Длительность", "2. Length"))
            val own = edit(t("Секунд (от ${Retell.MIN_SEC} до ${Retell.MAX_SEC})", "Seconds (${Retell.MIN_SEC} to ${Retell.MAX_SEC})"), RetellPrefs.sec.toString(), number = true)
            own.addTextChangedListener(a.changed { s -> s.trim().toIntOrNull()?.let { RetellPrefs.sec = it } })
            add(choiceChips(ctx, Retell.SECS.map { it to t("$it с", "$it s") }, RetellPrefs.sec) { own.setText(it.toString()) }, 4)
        }
        c.card {
            h2(t("3. Плашка с названием", "3. Headline plate"))
            a.headOptions(this, RetellPrefs.opt) { o -> RetellPrefs.opt = RetellPrefs.opt.copy(head = o.head, headStyle = o.headStyle, headSrc = o.headSrc) }
        }
        c.card {
            h2(t("4. Как", "4. How"))
            button(t("📚 100 шаблонов пересказа", "📚 100 retelling templates"), style = BtnStyle.TONAL) { a.retellTemplates { a.redraw() } }
            RetellTemplates.of(RetellPrefs.wish)?.let { r ->
                muted(t("Выбран шаблон: ${r.emoji} ${r.ru}. Интонация шаблона: ${VoiceTone.label(VoiceTone.of(r.tone), true)}, ${r.say}. Её можно сменить ниже, в «Манере голоса».",
                    "Template: ${r.emoji} ${r.en}. Its intonation: ${VoiceTone.label(VoiceTone.of(r.tone), false)}. You can change it below, in \"Manner of the voice\"."))
            }
            edit(t("Пожелания: с юмором, для подростков… (необязательно)", "Wishes: with humour, for teenagers… (optional)"), RetellPrefs.wish, multiline = true).addTextChangedListener(a.changed { RetellPrefs.wish = it })
            edit(t("Призыв в конце (необязательно)", "Call at the end (optional)"), RetellPrefs.opt.tail, multiline = true).addTextChangedListener(a.changed { s -> RetellPrefs.opt = RetellPrefs.opt.copy(tail = s.trim()) })
            with(a) { options(RetellPrefs.opt, full = true, section = false) { o -> RetellPrefs.opt.let { now -> RetellPrefs.opt = o.copy(tail = now.tail, head = now.head, headStyle = now.headStyle, headSrc = now.headSrc) } } }
        }
        c.button(t("🗞 Пересказать новость", "🗞 Retell the news"), primary = true) { start() }
    }

    /** The same news in another section; an empty field is filled in there. */
    private fun other(to: (String) -> android.content.Intent) {
        if (NewsRetell.source(input) == null && YtLink.extractUrl(input) != null) return a.toast(t("Это видео. Для него есть вкладка «＋ Ролик».", "This is a video. Use the \"＋ Video\" tab for it."))
        a.startActivity(to(input))
    }

    private fun start() {
        val link = Retell.link(input)
        if (link == null && YtLink.extractUrl(input) != null) return a.toast(t("Это видео. Для него есть вкладка «＋ Ролик».", "This is a video. Use the \"＋ Video\" tab for it."))
        if (link == null && input.trim().length < News.MIN_TEXT) return a.toast(t("Вставьте ссылку на новость или её текст целиком", "Paste a link to the news or its whole text"))
        a.askNotes()
        a.show(RemakeRetell.start(a, link.orEmpty(), input, a::ended).id)
    }
}
