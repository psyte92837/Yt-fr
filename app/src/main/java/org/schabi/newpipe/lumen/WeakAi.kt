/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import org.json.JSONObject

/** Warns when a request of any function of the app was answered by a weak model. */
object WeakAi {
    const val ALL = "all"
    const val SPARE = "spare"
    const val OFF = "off"
    private const val NOTE = 8_872
    /** A spare model is told about again after half an hour, a weak one chosen in the settings — once a day per function. */
    const val SPARE_MS = 30 * 60_000L
    const val CHOSEN_MS = 24 * 3_600_000L

    /** Which answers are told about: every weak one, only instead of a stronger model, none. */
    var mode: String
        get() = Lumen.prefs.getString("weak_ai", ALL) ?: ALL
        set(v) = Lumen.prefs.edit().putString("weak_ai", v).apply()

    private val lock = Any()
    private val lines = ArrayDeque<String>()
    private var lastAt = 0L

    /** Called after every answer ([Flavor.answered]): the function, the model that was wanted and the one that answered. */
    fun answered(task: String, wanted: String, used: String) {
        if (task == Remake.VOICE_CHECK || task == VoiceEar.STUDIO) return
        val spare = LlmTier.weaker(used, wanted)
        if (!LlmTier.told(mode, used, wanted)) return
        val now = System.currentTimeMillis()
        val key = "$task@$used@$spare"
        val text = synchronized(lock) {
            val told = runCatching { JSONObject(Lumen.prefs.getString("weak_told", "{}") ?: "{}") }.getOrDefault(JSONObject())
            if (now - told.optLong(key) < (if (spare) SPARE_MS else CHOSEN_MS)) return
            for (k in told.keys().asSequence().toList()) if (now - told.optLong(k) > CHOSEN_MS) told.remove(k)
            Lumen.prefs.edit().putString("weak_told", told.put(key, now).toString()).apply()
            if (now - lastAt > SPARE_MS) lines.clear()
            lastAt = now
            val l = line(task, wanted, used, spare)
            lines.remove(l)
            lines.addFirst(l)
            while (lines.size > 6) lines.removeLast()
            lines.joinToString("\n")
        }
        L.w("llm", "weak model: $task · $used" + if (spare) " instead of $wanted" else " (chosen)")
        show(Lumen.app, text)
    }

    private fun line(task: String, wanted: String, used: String, spare: Boolean): String {
        return "• " + name(task) + ": " + short(used) + if (!spare) t(" (так выбрано в настройках)", " (chosen in the settings)")
        else t(" вместо ", " instead of ") + short(wanted) + why(wanted)
    }

    /** What happened to the wanted model: which of the author's keys are out, or that the keys are not to blame. */
    private fun why(wanted: String): String {
        if (!wanted.removePrefix("models/").startsWith("gemini")) return ""
        val out = GeminiPool.spentKeys(wanted)
        val left = GeminiPool.all().size - out.size
        return when {
            out.isEmpty() -> t(". Ключи не на лимите: модель перегружена или не ответила", ". No key is at its limit: the model is overloaded or did not answer")
            left > 0 -> ". " + out.joinToString("; ") + t(". Другие ключи не на лимите, но модель не ответила", ". The other keys are not at a limit, but the model did not answer")
            else -> ". " + out.joinToString("; ")
        }
    }

    private fun short(model: String) = model.removePrefix("models/").removePrefix("gemini-").replace("-preview", "").replace('-', ' ')

    private fun show(ctx: Context, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val title = t("⚠ Ответила слабая модель ИИ", "⚠ A weak AI model answered")
        if (!nm.areNotificationsEnabled()) {
            Lumen.ui { Toast.makeText(ctx, title + "\n" + text.lineSequence().first(), Toast.LENGTH_LONG).show() }
            return
        }
        Notify.channels(ctx)
        val body = text + "\n" + t("Результат может быть хуже: проверьте его или повторите позже.", "The result may be worse: check it or repeat later.")
        val b = Notify.builder(ctx, Notify.CH_MONITOR).setSmallIcon(android.R.drawable.stat_notify_error).setContentTitle(title).setContentText(text.lineSequence().first().removePrefix("• "))
            .setStyle(Notification.BigTextStyle().bigText(body)).setAutoCancel(true)
            .setContentIntent(Nav.pending(ctx, NOTE, Intent(ctx, AiJournalActivity::class.java)))
        try {
            nm.notify(NOTE, b.build())
        } catch (e: SecurityException) {
            // notifications permission not granted
        }
    }

    /** The function in words; one without a name of its own is told by its section. */
    private fun name(task: String): String = when {
        task == Remake.TASK -> t("Реплики ролика", "Lines of a video")
        task.startsWith("remake_voice") -> t("Озвучка ролика", "Voice of a video")
        task.startsWith("remake_proof") -> t("Вычитка текста ролика", "Proofreading of a video")
        task == "remake_find" || task == "remake_pick" -> t("Поиск видео для пачки", "Finding videos for a batch")
        task == "remake_topic" -> t("Запросы для тем", "Queries of the themes")
        task == Retell.TASK -> t("Пересказ новости", "Retelling of a news")
        task == "remake_news" -> t("Новости для роликов", "News for videos")
        task.startsWith("remake") -> t("Ролики", "Clips")
        task.startsWith("studio_tts") -> t("Озвучка в Студии", "Voice in the Studio")
        task.startsWith("studio") -> t("Студия", "Studio")
        task.startsWith("bot") -> t("Бот", "Bot")
        task.startsWith("ideas") -> t("Идеи", "Ideas")
        task.startsWith("predict") || task == "algo_pitch" -> t("Прогноз", "Forecast")
        task.startsWith("algo") -> t("Анализ алгоритма", "Algorithm analysis")
        task.startsWith("seo") -> "SEO"
        task.startsWith("watch") -> t("Слежение", "Watching")
        task.startsWith("harvest") -> t("Сбор видео", "Video collection")
        task.startsWith("dossier") -> t("Досье канала", "Channel dossier")
        task.startsWith("langgame") -> t("Языковая игра", "Language game")
        task.startsWith("kmap") -> t("Карта знаний", "Knowledge map")
        "summary" in task || task in setOf("clusters", "sentiment", "domain") -> t("Анализ видео", "Video analysis")
        task.isBlank() -> t("Запрос к ИИ", "AI request")
        else -> t("Запрос к ИИ", "AI request") + " ($task)"
    }
}
