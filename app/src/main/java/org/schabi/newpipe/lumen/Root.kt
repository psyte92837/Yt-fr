/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import android.content.Intent
import android.os.Bundle
import android.view.View

/** The four sections of the new look: every screen of the app is reached from one of them. */
object Root {
    const val PROJECTS = 0
    const val CREATE = 1
    const val WATCH = 2
    const val MORE = 3

    fun nav(act: LumenBase, selected: Int): View = bottomNav(act, listOf(
        Ic.OPEN to t("Проекты", "Projects"), Ic.ADD to t("Создать", "Create"),
        Ic.PLAY to t("Смотреть", "Watch"), Ic.MORE to t("Ещё", "More")
    ), selected) { if (it != selected) go(act, it) }

    /** Sections lie side by side over the home screen: Back from any of them leads to the projects. */
    @Suppress("DEPRECATION")
    fun go(act: LumenBase, to: Int) {
        val i = when (to) {
            CREATE -> Intent(act, CreateActivity::class.java)
            WATCH -> Intent(act, PlayerActivity::class.java)
            MORE -> Intent(act, SettingsActivity::class.java)
            else -> Intent(act, LumenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        act.startActivity(i)
        if (act !is LumenActivity) act.finish()
        act.overridePendingTransition(0, 0)
    }
}

/** "Create" of the new look: what to make first, the tools after. */
class CreateActivity : LumenBase() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val c = Col(this)
        createList(c, this, listOf(
            Tile("autorenew", t("Ролик из ролика", "Video from a video"), t("Пересказ, перевод, новости", "Retelling, translation, news")) { RemakeActivity.open(this) },
            Tile("translate", t("Переводы", "Translations"), t("Видео с голосом Яндекса и поиск по темам", "Videos with the voice of Yandex, search in topics")) { TransActivity.open(this) }
        ))
        page(t("Создать", "Create"), c.root, back = false, actions = listOf("⋮" to { menu() }), footer = Root.nav(this, Root.CREATE), keepScroll = true)
    }

    private fun menu() {
        val items = listOf<Pair<String, () -> Unit>>(
            t("🧪 Шаблоны графики и режиссуры", "🧪 Templates of graphics and direction") to { StudioTemplatesActivity.open(this) },
            t("⚙ Настройки Студии", "⚙ Studio settings") to { startActivity(Intent(this, SettingsActivity::class.java).putExtra("studio", true)) }
        )
        Dlg(this).setTitle(t("Создать", "Create")).setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.show()
    }
}
