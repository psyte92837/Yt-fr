/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.text.method.LinkMovementMethod
import android.text.util.Linkify
import android.widget.ScrollView

/** Share → Lumen → "📕 Book of complaints": how many similar videos to walk and the topic in own words. [onDone] runs after start or cancel. */
fun Activity.complaintsSetup(url: String, onDone: () -> Unit = {}) {
    var count = Lumen.prefs.getInt("complaints_videos", 10)
    val c = Col(this, 20)
    c.muted(t("Lumen поймёт тему, обойдёт похожие и рекомендованные видео по ней, прочитает комментарии и соберёт, на что жалуются люди: слово в слово, с числом людей и ссылками.",
        "Lumen finds the topic, walks the similar and recommended videos on it, reads the comments and collects what people complain about: word for word, with the number of people and links."))
    c.spinner(t("Похожих видео", "Similar videos"), listOf(0 to t("только это", "only this"), 5 to "5", 10 to "10", 20 to "20", 30 to "30"), count) { count = it }
    val hint = c.edit(t("Тема своими словами (необязательно)", "The topic in your own words (optional)"))
    c.muted(if (Provider.active() == null) t("ИИ не подключён: тема и жалобы — по ключевым словам. Лучше подключить ключ в настройках.", "No AI connected: topic and complaints by keywords. Better connect a key in Settings.")
        else t("ИИ: примерно 1 запрос на видео и ещё несколько на тему и книгу. Идёт в фоне несколько минут.", "AI: about 1 request per video and a few more for the topic and the book. Runs in the background for a few minutes."))
    val theme = if (isNight()) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
    AlertDialog.Builder(this, theme).setTitle(t("📕 Книга жалоб", "📕 Book of complaints"))
        .setView(ScrollView(this).apply { addView(c.root) })
        .setPositiveButton(t("Собрать", "Collect")) { _, _ ->
            Lumen.prefs.edit().putInt("complaints_videos", count).apply()
            QuickAnalysis.start(this, url, Complaints.MODE) { Complaints.saveCfg(it.id, Complaints.Cfg(count, hint.text.toString().trim())) }
        }
        .setNegativeButton(t("Отмена", "Cancel"), null)
        .setOnDismissListener { onDone() }
        .show()
}

/** The book on the overview of its project. */
fun ProjectActivity.complaintsCard(c: Col) {
    c.h2("📕 " + t("Книга жалоб", "Book of complaints"))
    val b = Complaints.load(project.id)
    val running = CollectState.running && CollectState.projectId == project.id
    if (b == null) {
        c.muted(if (running) t("Собирается: тема → похожие видео → комментарии → жалобы. Экран можно закрыть.", "In progress: topic → similar videos → comments → complaints. You can leave this screen.")
        else t("Книги пока нет: посмотрите шаги выше и перезапустите анализ.", "No book yet: see the steps above and restart the analysis."))
        return
    }
    c.add(text(this, b.topic, 16f, bold = true), 0)
    c.muted(t("видео: ", "videos: ") + b.videos + t(" · комментариев: ", " · comments: ") + b.comments + t(" · жалоб: ", " · complaints: ") + b.list.size +
        " · " + Fmt.dateTime(b.at))
    if (b.audience.isNotBlank() || b.summary.isNotBlank()) c.card {
        add(text(ctx, listOf(b.audience, b.summary).filter { it.isNotBlank() }.joinToString("\n\n"), 14f).apply { setTextIsSelectable(true) }, 0)
    }
    val all = ui["complaintsAll"] == true
    b.list.take(if (all) b.list.size else 7).forEachIndexed { i, x ->
        c.card {
            add(text(ctx, "${i + 1}. " + x.title, 15f, bold = true), 0)
            muted(Complaints.numbers(x))
            if (x.detail.isNotBlank()) add(text(ctx, x.detail, 13f), 4)
            if (b.model.isNotBlank()) x.quotes.take(2).forEach { add(text(ctx, "«" + it.text.take(220) + "»", 13f, color = Palette.MUTED), 4) }
            if (x.product.isNotBlank()) add(text(ctx, "💡 " + x.product, 13f), 4)
        }.setOnClickListener { complaintDialog(x) }
    }
    if (!all && b.list.size > 7) c.button(t("Все жалобы: ", "All complaints: ") + b.list.size, style = BtnStyle.TEXT) {
        ui["complaintsAll"] = true
        render()
    }
    c.muted(Complaints.note(b))
    c.button(t("📋 Фразы слово в слово + запрос для ИИ", "📋 Phrases word for word + a request for AI"), primary = true) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("lumen", Complaints.phrases(b)))
        toast(t("Скопировано: вставьте в Claude или другой ИИ", "Copied: paste into Claude or another AI"))
    }
    c.row(
        btn(this, t("PDF ↗", "PDF ↗"), style = BtnStyle.TONAL) { shareComplaints(b) },
        btn(this, t("Текст ↗", "Text ↗"), style = BtnStyle.TONAL) { shareText(project.name, Complaints.text(b)) }
    )
    if (running) return
    c.row(
        btn(this, t("➕ Ещё 10 видео", "➕ 10 more videos"), style = BtnStyle.OUTLINED) {
            if (CollectState.running) return@btn toast(t("Уже идёт задача", "A task is running"))
            val had = videos.values.count { it.query == Complaints.TAG }
            Complaints.saveCfg(project.id, Complaints.cfg(project.id).copy(videos = had + 10))
            CollectService.startKind(this, project.id, "quick")
            toast(t("Собираю ещё", "Collecting more"))
        },
        btn(this, t("Обновить через ИИ", "Refresh with AI"), style = BtnStyle.TEXT) {
            if (Provider.active() == null) return@btn toast(t("Подключите ИИ в настройках", "Connect AI in Settings"))
            toast(t("ИИ собирает книгу жалоб…", "AI writes the book of complaints…"))
            bgTask(t("AI: книга жалоб", "AI: book of complaints"), { Complaints.build(project, force = true) }, { err(it) }) {
                if (!isFinishing) {
                    reload()
                    render()
                }
            }
        }
    )
}

/** A complaint with all its quotes; a link opens the comment itself on YouTube. */
private fun Activity.complaintDialog(x: Complaints.Complaint) {
    val body = Complaints.detail(x)
    val tv = text(this, body, 14f).apply {
        setTextIsSelectable(true)
        Linkify.addLinks(this, Linkify.WEB_URLS)
        movementMethod = LinkMovementMethod.getInstance()
        setPadding(dp(24), dp(8), dp(24), dp(8))
    }
    AlertDialog.Builder(this).setTitle(x.title).setView(ScrollView(this).apply { addView(tv) })
        .setPositiveButton("OK", null)
        .setNeutralButton(t("Поделиться", "Share")) { _, _ -> shareText(x.title, body) }
        .show()
}

private fun ProjectActivity.shareComplaints(b: Complaints.Book) {
    val name = ReportKit.safeName(t("жалобы_", "complaints_") + b.topic) + ".pdf"
    Lumen.async({
        val f = ReportKit.shareFile(this, name)
        f.outputStream().use { Complaints.write(b, true, it) }
        f
    }, { err(it) }) { f -> ReportKit.share(this, f, true, project.name) }
}
