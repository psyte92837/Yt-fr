/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.widget.EditText

/** The field of the author's ending with ready ones under it, the same in every section. */
fun Col.endingField(value: String, title: Boolean = false, chips: Boolean = true, onChange: (String) -> Unit): EditText {
    if (title) h2(t("Текст в конце", "Text at the end"))
    val e = edit(t("Призыв в конце (необязательно)", "Call at the end (optional)"), value, multiline = true)
    e.addTextChangedListener(SimpleWatcher { onChange(it.trim()) })
    if (chips) add(choiceChips(ctx, listOf(t("Подписывайтесь на канал!", "Subscribe to the channel!"), t("Ставьте лайк и подписывайтесь!", "Like and subscribe!"),
        t("Ссылка на товар — в описании.", "The link to the product is in the description."), t("Пишите в комментариях, что думаете!", "Tell us what you think in the comments!")).map { it to it }, "") { e.setText(it) }, 4)
    muted(t("Прозвучит последним, слово в слово, и всегда на языке сценария: призыв на другом языке переведётся сам.",
        "Said last, word for word, and always in the language of the script: a call in another language is translated by itself."))
    return e
}
