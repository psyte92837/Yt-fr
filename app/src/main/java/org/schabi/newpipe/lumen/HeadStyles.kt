/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

/**
 * 100 plates for the headline at the top of a video, 10 in each of 10 groups. They are caption styles ([TextStyle]) that
 * are worn like the others (look "ts:<id>") but kept out of the lists for subtitles: they stand still after coming in.
 * Pure, no Android.
 */
object HeadStyles {
    const val AUTO = "auto"
    /** The plain dark plate. */
    const val PLAIN = ""

    val AREAS = listOf(
        TextStyles.Area("h_news", "📰 Новостные", "📰 News"),
        TextStyles.Area("h_urgent", "🚨 Яркие и срочные", "🚨 Bright & urgent"),
        TextStyles.Area("h_clean", "▫️ Минимализм", "▫️ Minimal"),
        TextStyles.Area("h_biz", "💼 Деловые", "💼 Business"),
        TextStyles.Area("h_tech", "💻 Технологии", "💻 Technology"),
        TextStyles.Area("h_fun", "😄 Весёлые", "😄 Fun"),
        TextStyles.Area("h_drama", "🎬 Кино и драма", "🎬 Film & drama"),
        TextStyles.Area("h_calm", "🌿 Спокойные", "🌿 Calm"),
        TextStyles.Area("h_luxe", "💎 Премиум", "💎 Premium"),
        TextStyles.Area("h_know", "🎓 Наука и знания", "🎓 Science & knowledge")
    )

    private fun c(v: Long): Int = v.toInt()
    private val W = c(0xFFFFFFFF)
    private val D = c(0xFF111318)

    private fun h(g: String, n: Int, ru: String, en: String, font: String, plate: String, plateColor: Int, ink: Int, anim: String, upper: Boolean = true, stroke: Float = 0f,
                  strokeColor: Int = c(0xFF000000), shadow: String = "none", shadowColor: Int = c(0x99000000), spacing: Float = 0f, tilt: Float = 0f, hot: Int = ink,
                  ink2: Int? = null, inkMid: Int? = null, grad: String = "down") =
        TextStyle("h_${g}_$n", ru, en, "h_$g", "lf:$font", plate, plateColor, ink, hot, stroke, strokeColor, shadow, shadowColor, upper, spacing, motion = "", anim = anim,
            words = 6, tilt = tilt, ink2 = ink2, inkMid = inkMid, grad = grad)

    val ALL: List<TextStyle> = listOf(
        // ---------- news ----------
        h("news", 1, "Красная лента", "Red band", "oswald", "band", c(0xF2C4161C), W, "slide"),
        h("news", 2, "Синяя лента", "Blue band", "oswald", "band", c(0xF20B3D91), W, "slide"),
        h("news", 3, "Чёрная с жёлтым", "Black and yellow", "oswald", "band", c(0xF2101010), c(0xFFFFD60A), "wipe"),
        h("news", 4, "Белый эфир", "White on air", "montserrat", "box", c(0xF7FFFFFF), D, "drop"),
        h("news", 5, "Студия", "Studio", "montserrat", "box", c(0xF2122A4A), W, "drop"),
        h("news", 6, "Телетайп", "Teletype", "jetbrainsmono", "box", c(0xF20C1B14), c(0xFF7CFFB2), "type", upper = false),
        h("news", 7, "Газета", "Newspaper", "yesevaone", "box", c(0xF7F4ECD8), c(0xFF1B1B1B), "fade", upper = false),
        h("news", 8, "Построчно красным", "Red lines", "montserrat", "line", c(0xF2C4161C), W, "wipe"),
        h("news", 9, "Построчно белым", "White lines", "inter", "line", c(0xF7FFFFFF), D, "wipe", upper = false),
        h("news", 10, "Вечерний выпуск", "Evening edition", "exo2", "band", c(0xE61B1440), c(0xFFFFE9B0), "slide"),
        // ---------- urgent ----------
        h("urgent", 1, "Тревожный красный", "Alarm red", "russoone", "box", c(0xF2B80012), W, "pop"),
        h("urgent", 2, "Жёлтый сигнал", "Yellow signal", "rubikmonoone", "box", c(0xF7FFD600), c(0xFF111111), "pop"),
        h("urgent", 3, "Наклейка", "Sticker", "montserrat", "tag", c(0xF7FFD600), c(0xFF111111), "spin", tilt = -3f),
        h("urgent", 4, "Красная наклейка", "Red sticker", "montserrat", "tag", c(0xF2C4161C), W, "spin", tilt = 3f),
        h("urgent", 5, "Оранжевый удар", "Orange punch", "daysone", "pill", c(0xF7FF8A00), c(0xFF111111), "zoom"),
        h("urgent", 6, "Плакат", "Poster", "unbounded", "band", c(0xF2B80012), c(0xFFFFF3D6), "drop"),
        h("urgent", 7, "Жирный контур", "Heavy outline", "montserrat", "none", 0, W, "zoom", stroke = 0.16f, shadow = "drop"),
        h("urgent", 8, "Жёлтый с контуром", "Yellow outlined", "russoone", "none", 0, c(0xFFFFD60A), "pop", stroke = 0.16f, shadow = "drop"),
        h("urgent", 9, "Красная тень", "Red shadow", "inter", "none", 0, W, "drop", stroke = 0.1f, shadow = "hard", shadowColor = c(0xFFE0001B)),
        h("urgent", 10, "Лимонные строки", "Lemon lines", "daysone", "line", c(0xF7E6FF3A), c(0xFF111111), "wipe"),
        // ---------- clean ----------
        h("clean", 1, "Белый текст", "White text", "inter", "none", 0, W, "fade", shadow = "halo", upper = false),
        h("clean", 2, "Тонкая рамка", "Thin frame", "montserrat", "outline", c(0xFFFFFFFF), W, "fade", shadow = "drop", upper = false),
        h("clean", 3, "Матовое стекло", "Frosted glass", "inter", "box", c(0xB3101318), W, "fade", upper = false),
        h("clean", 4, "Светлая капсула", "Light capsule", "inter", "pill", c(0xF2FFFFFF), D, "pop", upper = false),
        h("clean", 5, "Тёмная капсула", "Dark capsule", "inter", "pill", c(0xE6101318), W, "pop", upper = false),
        h("clean", 6, "Подчёркнутый", "Underlined", "montserrat", "under", c(0xCC2F6BFF), W, "wipe", shadow = "drop", upper = false),
        h("clean", 7, "Белые строки", "Plain white lines", "inter", "line", c(0xF7FFFFFF), D, "fade", upper = false),
        h("clean", 8, "Чёрные строки", "Black lines", "inter", "line", c(0xE6000000), W, "fade", upper = false),
        h("clean", 9, "Узкий заголовок", "Condensed", "oswald", "none", 0, W, "slide", shadow = "drop"),
        h("clean", 10, "Серый блок", "Grey block", "montserrat", "box", c(0xF2E6E8EC), c(0xFF22262E), "slide", upper = false),
        // ---------- biz ----------
        h("biz", 1, "Биржевой зелёный", "Market green", "montserrat", "box", c(0xF2063B2A), c(0xFF8CFFC1), "slide"),
        h("biz", 2, "Тёмно-синий костюм", "Navy suit", "montserrat", "band", c(0xF20A1F3C), W, "slide", upper = false),
        h("biz", 3, "Отчёт", "Report", "inter", "box", c(0xF7FFFFFF), c(0xFF0A1F3C), "wipe", upper = false),
        h("biz", 4, "Золотой актив", "Gold asset", "yesevaone", "box", c(0xF2131313), c(0xFFF5C76B), "fade", upper = false),
        h("biz", 5, "Графит", "Graphite", "oswald", "box", c(0xF2262A30), c(0xFFF2F4F7), "slide"),
        h("biz", 6, "Изумруд", "Emerald", "exo2", "pill", c(0xF2075E45), W, "pop", upper = false),
        h("biz", 7, "Деловая газета", "Financial paper", "yesevaone", "band", c(0xF7FBE3D0), c(0xFF2A1A12), "wipe", upper = false),
        h("biz", 8, "Строгие строки", "Strict lines", "oswald", "line", c(0xF20A1F3C), W, "wipe"),
        h("biz", 9, "Бордо", "Burgundy", "philosopher", "box", c(0xF2521020), c(0xFFFFE8D9), "fade", upper = false),
        h("biz", 10, "Синяя рамка", "Blue frame", "montserrat", "outline", c(0xFF5FA8FF), W, "zoom", shadow = "drop", upper = false),
        // ---------- tech ----------
        h("tech", 1, "Кибер", "Cyber", "tektur", "box", c(0xF2071A2B), c(0xFF5CF2FF), "wipe"),
        h("tech", 2, "Неон", "Neon", "tektur", "none", 0, c(0xFFE9FDFF), "zoom", stroke = 0.05f, strokeColor = c(0xFF00384A), shadow = "neon", shadowColor = c(0xDD00C2FF)),
        h("tech", 3, "Терминал", "Terminal", "jetbrainsmono", "box", c(0xF2000000), c(0xFF4BFF7A), "type", upper = false),
        h("tech", 4, "Глитч", "Glitch", "tektur", "none", 0, W, "pop", stroke = 0.06f, shadow = "glitch", shadowColor = c(0xFFFF2D78), hot = c(0xFF00E5FF)),
        h("tech", 5, "Градиент будущего", "Future gradient", "exo2", "none", 0, c(0xFF7DF9FF), "zoom", ink2 = c(0xFFC79BFF), grad = "across", stroke = 0.1f, strokeColor = c(0xFF0A0A2A)),
        h("tech", 6, "Фиолетовый чип", "Violet chip", "exo2", "pill", c(0xF2421B9E), W, "pop"),
        h("tech", 7, "Чертёж", "Blueprint", "jura", "box", c(0xF20B3A75), c(0xFFE6F3FF), "wipe", upper = false),
        h("tech", 8, "Рамка интерфейса", "HUD frame", "jura", "outline", c(0xFF5CF2FF), c(0xFFDDFBFF), "fade", shadow = "glow", shadowColor = c(0xCC006A80)),
        h("tech", 9, "Кислотные строки", "Acid lines", "tektur", "line", c(0xF70B0B0B), c(0xFFC6FF3A), "wipe"),
        h("tech", 10, "Пиксельное табло", "Pixel board", "departuremono", "box", c(0xF2141414), c(0xFFFFB000), "type", upper = false),
        // ---------- fun ----------
        h("fun", 1, "Розовая жвачка", "Bubble gum", "daysone", "pill", c(0xF7FFB3D9), c(0xFF4A0D33), "pop", upper = false),
        h("fun", 2, "Лимонад", "Lemonade", "comfortaa", "pill", c(0xF7FFE24A), c(0xFF3A2A00), "pop", upper = false),
        h("fun", 3, "Комикс", "Comic", "rubikmonoone", "tag", c(0xF7FFFFFF), c(0xFF111111), "spin", tilt = -4f),
        h("fun", 4, "Пузыри", "Bubbles", "rubikbubbles", "none", 0, c(0xFFFFF06A), "pop", stroke = 0.14f, strokeColor = c(0xFF5A189A)),
        h("fun", 5, "От руки", "Handwritten", "caveat", "box", c(0xF7FFF8D6), c(0xFF2B2B2B), "spin", upper = false, tilt = -2f),
        h("fun", 6, "Мятная наклейка", "Mint sticker", "daysone", "tag", c(0xF79BF6D0), c(0xFF06382A), "drop", upper = false, tilt = 3f),
        h("fun", 7, "Ретро-вывеска", "Retro sign", "pacifico", "none", 0, c(0xFFFFE08A), "zoom", stroke = 0.12f, strokeColor = c(0xFFB0123B), upper = false),
        h("fun", 8, "Мармелад", "Jelly", "comfortaa", "none", 0, c(0xFFFF9BD2), "pop", ink2 = c(0xFFFFE36A), stroke = 0.14f, strokeColor = c(0xFF3B1466), upper = false),
        h("fun", 9, "Апельсин", "Orange", "montserrat", "line", c(0xF7FFA62B), c(0xFF2A1500), "pop", upper = false),
        h("fun", 10, "Праздник", "Party", "oi", "none", 0, W, "spin", stroke = 0.12f, strokeColor = c(0xFFD6006E), upper = false),
        // ---------- drama ----------
        h("drama", 1, "Кинотитр", "Film title", "cormorantsc", "none", 0, W, "fade", shadow = "halo", spacing = 0.06f),
        h("drama", 2, "Трейлер", "Trailer", "oswald", "none", 0, c(0xFFFFE9C2), "zoom", shadow = "drop", spacing = 0.08f),
        h("drama", 3, "Нуар", "Noir", "yesevaone", "band", c(0xE6000000), c(0xFFEDEDED), "fade", upper = false),
        h("drama", 4, "Кровавый закат", "Blood sunset", "russoone", "none", 0, c(0xFFFFC16B), "zoom", ink2 = c(0xFFFF5A3C), stroke = 0.1f, strokeColor = c(0xFF1A0000)),
        h("drama", 5, "Детектив", "Detective", "underdog", "box", c(0xF2E9DCC0), c(0xFF241A10), "type"),
        h("drama", 6, "Расследование", "Investigation", "jetbrainsmono", "line", c(0xF2000000), c(0xFFFF7A7A), "type", upper = false),
        h("drama", 7, "Холодная сталь", "Cold steel", "oswald", "box", c(0xF21A222C), c(0xFFC9DCF2), "slide", spacing = 0.04f),
        h("drama", 8, "Тайна", "Mystery", "philosopher", "box", c(0xF21D1033), c(0xFFE3CCFF), "fade", upper = false),
        h("drama", 9, "Пламя", "Flame", "daysone", "none", 0, c(0xFFFFE45C), "drop", ink2 = c(0xFFFF7A2F), stroke = 0.12f, strokeColor = c(0xFF2A0A00)),
        h("drama", 10, "Архив", "Archive", "kurale", "box", c(0xF2D9C7A0), c(0xFF2B1D0E), "wipe", upper = false),
        // ---------- calm ----------
        h("calm", 1, "Шалфей", "Sage", "comfortaa", "box", c(0xF2DDE8D8), c(0xFF23402B), "fade", upper = false),
        h("calm", 2, "Утренний туман", "Morning mist", "comfortaa", "pill", c(0xF2EAF1F7), c(0xFF23374A), "fade", upper = false),
        h("calm", 3, "Лаванда", "Lavender", "philosopher", "box", c(0xF2E8E0F7), c(0xFF3A2760), "fade", upper = false),
        h("calm", 4, "Песок", "Sand", "philosopher", "pill", c(0xF2F4E7D0), c(0xFF4A3418), "slide", upper = false),
        h("calm", 5, "Глубокое море", "Deep sea", "comfortaa", "box", c(0xF20B3442), c(0xFFD5F5F6), "fade", upper = false),
        h("calm", 6, "Лесная тень", "Forest shade", "kurale", "box", c(0xF2173324), c(0xFFE4F4DA), "fade", upper = false),
        h("calm", 7, "Письмо", "Letter", "marckscript", "box", c(0xF7FFFBF0), c(0xFF2E2A3A), "wipe", upper = false),
        h("calm", 8, "Луна", "Moon", "philosopher", "none", 0, c(0xFFEAF0FF), "fade", upper = false, shadow = "glow", shadowColor = c(0xCC22305E)),
        h("calm", 9, "Пудра", "Powder", "comfortaa", "line", c(0xF7F8DDE0), c(0xFF55202E), "fade", upper = false),
        h("calm", 10, "Тишина", "Silence", "jura", "none", 0, W, "fade", upper = false, shadow = "halo"),
        // ---------- luxe ----------
        h("luxe", 1, "Чёрное золото", "Black gold", "cormorantsc", "box", c(0xF20D0D0D), c(0xFFF3D28B), "fade", spacing = 0.03f),
        h("luxe", 2, "Золотая рамка", "Gold frame", "cormorantsc", "outline", c(0xFFE3BD6A), c(0xFFFFF1CF), "zoom", shadow = "drop"),
        h("luxe", 3, "Жидкое золото", "Liquid gold", "yesevaone", "none", 0, c(0xFFFFF0B8), "fade", inkMid = c(0xFFF2C04E), ink2 = c(0xFFD9962B), stroke = 0.08f, strokeColor = c(0xFF2A1A00), upper = false),
        h("luxe", 4, "Слоновая кость", "Ivory", "yesevaone", "box", c(0xF7FBF6EA), c(0xFF2D2417), "wipe", upper = false),
        h("luxe", 5, "Бархат", "Velvet", "cormorantsc", "box", c(0xF23A0A24), c(0xFFFFDCE8), "fade"),
        h("luxe", 6, "Серебро", "Silver", "cormorantsc", "none", 0, W, "zoom", ink2 = c(0xFFB9C4D2), stroke = 0.08f, strokeColor = c(0xFF14181F)),
        h("luxe", 7, "Мрамор", "Marble", "yesevaone", "band", c(0xF2F2F2F0), c(0xFF1E1E1E), "slide", upper = false),
        h("luxe", 8, "Тёмный изумруд", "Dark emerald", "cormorantsc", "box", c(0xF2062E25), c(0xFFEBD9A0), "fade"),
        h("luxe", 9, "Каллиграфия", "Calligraphy", "greatvibes", "none", 0, c(0xFFFFEFC6), "fade", stroke = 0.06f, strokeColor = c(0xFF241800), shadow = "halo", upper = false),
        h("luxe", 10, "Полночь", "Midnight", "philosopher", "band", c(0xF20B1030), c(0xFFD9DEFF), "fade", upper = false),
        // ---------- know ----------
        h("know", 1, "Школьная доска", "Blackboard", "caveat", "box", c(0xF2203A2E), c(0xFFF7FFF2), "type", upper = false),
        h("know", 2, "Маркер", "Highlighter", "montserrat", "line", c(0xF7FFF176), c(0xFF1E1E1E), "wipe", upper = false),
        h("know", 3, "Учебник", "Textbook", "kurale", "box", c(0xF7FFFDF5), c(0xFF1F2A44), "fade", upper = false),
        h("know", 4, "Лаборатория", "Laboratory", "jura", "box", c(0xF2E3F6F5), c(0xFF05434A), "slide", upper = false),
        h("know", 5, "Космос", "Space", "exo2", "box", c(0xF20A0B2E), c(0xFFCBD6FF), "zoom"),
        h("know", 6, "Энциклопедия", "Encyclopedia", "alice", "box", c(0xF2F3EBDA), c(0xFF3A2412), "fade", upper = false),
        h("know", 7, "Формула", "Formula", "jetbrainsmono", "outline", c(0xFFFFFFFF), W, "type", shadow = "drop", upper = false),
        h("know", 8, "Синий конспект", "Blue notes", "caveat", "box", c(0xF7EAF2FF), c(0xFF16367A), "slide", upper = false),
        h("know", 9, "Природа", "Nature", "comfortaa", "pill", c(0xF2235C35), c(0xFFF1FFE8), "pop", upper = false),
        h("know", 10, "Факт дня", "Fact of the day", "daysone", "tag", c(0xF7FFFFFF), c(0xFF1746A2), "drop", upper = false, tilt = -2f)
    )

    fun inArea(area: String): List<TextStyle> = ALL.filter { it.area == area }

    fun areaName(id: String, ru: Boolean): String = AREAS.firstOrNull { it.id == id }?.let { if (ru) it.name else it.nameEn } ?: id

    fun search(q: String): List<TextStyle> {
        val words = q.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return ALL.filter { s -> "${s.name} ${s.nameEn} ${areaName(s.area, true)} ${areaName(s.area, false)}".lowercase().let { x -> words.all { it in x } } }
    }

    /** The groups as the AI names them. */
    val KINDS: List<String> = AREAS.map { it.id.removePrefix("h_") }

    /** Asked together with the text when the plate is picked by the content. */
    val RULE get() = "\n\nПЛАШКА: в поле plate напиши, какой плашке заголовка подходит эта новость, одно слово из списка: news — обычная новость, urgent — срочная и громкая, " +
        "clean — нейтральная, biz — деньги и бизнес, tech — технологии, fun — весёлая, drama — преступление, конфликт, интрига, calm — здоровье, дом, природа, грустное, " +
        "luxe — роскошь, мода, искусство, know — наука, история, обучение."

    /** A plate for the content: [kind] by the AI, else by the [mood] of the music; the [title] picks one of the ten, always the same for it. */
    fun pick(kind: String, mood: String, title: String): TextStyle {
        val k = kind.trim().lowercase().takeIf { it in KINDS } ?: when (mood) {
            "energy" -> "urgent"
            "inspire" -> "know"
            "calm", "sad" -> "calm"
            "mystery", "drama" -> "drama"
            "fun" -> "fun"
            "tech" -> "tech"
            "lounge" -> "luxe"
            else -> "news"
        }
        return inArea("h_$k").let { it[Math.floorMod(title.trim().hashCode(), it.size)] }
    }
}
