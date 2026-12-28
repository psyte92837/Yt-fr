/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

/**
 * A ready animated caption style (protocol lumen.textstyle v1): font, colours, plate, outline, shadow and the
 * motion by the spoken words. A caption block wears it as look "ts:<id>" ([TextStyles.LOOK]); its font, accent and
 * capitals can still be changed over it ([EBlock.over]).
 *
 * [plate]: none, box (rounded plate), pill, line (a plate under every line, TikTok style), band (full width strip),
 * outline (a frame), tag (a tilted sticker), under (a marker bar under every line), ornament (a pointed cartouche with a
 * border and tulips of Tatar ornament), tulip (only the tulips and a flourish, no panel); [trim] — colour of the ornament. Colours are ARGB; [hot] null =
 * the accent of the video. [stroke] — outline width, a fraction of the letter size. [shadow]: none, drop, glow,
 * hard (an offset copy), long (a long flat shadow), extrude (a solid 3D block), neon (a coloured haze around a tube),
 * glitch (two colour channels pulled apart: [shadowColor] and the accent), halo (a wide soft dark haze).
 * [ink2] — last colour of a gradient fill, [inkMid] — its middle colour, [grad] — where it runs: down (every line from top
 * to bottom), across (over the whole caption from left to right), diag; [stroke2] — a second outer outline; [hollow] — only the outline is drawn
 * (the said word is filled). [spacing] — letter spacing, em. [words] — words in a caption.
 */
data class TextStyle(
    val id: String, val name: String, val nameEn: String, val area: String,
    val font: String = "lf:montserrat",
    val plate: String = "none", val plateColor: Int = 0,
    val ink: Int = WHITE, val hot: Int? = null,
    val stroke: Float = 0f, val strokeColor: Int = BLACK,
    val shadow: String = "none", val shadowColor: Int = 0x99000000.toInt(),
    val upper: Boolean = true, val spacing: Float = 0f,
    val motion: String = "karaoke", val anim: String = "pop", val words: Int = 3, val tilt: Float = 0f,
    val ink2: Int? = null, val stroke2: Float = 0f, val stroke2Color: Int = BLACK, val hollow: Boolean = false,
    val inkMid: Int? = null, val grad: String = "down", val trim: Int = 0
) {
    val look: String get() = TextStyles.LOOK + id

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val BLACK = 0xFF000000.toInt()
    }
}

/**
 * The built-in caption styles: 230 looks in 23 areas, made after what works in short videos, podcasts, lessons,
 * news, films, games, lifestyle, business, comedy and calm videos, plus marketing, gothic, arcade, secret, horror,
 * 80s neon, street, luxury, sci-fi, cute and fantasy looks that combine the fonts with outlines, 3D, neon and glitch, and
 * Tatar and oriental ones (fonts with Ә Ө Ү Җ Ң Һ, curled tails, tulip ornament, three-colour gradients). Rules they follow: the said word is marked by
 * colour, size or a plate (word-level motion keeps the eye on the text); 1–6 words a caption; on a live video the text
 * always has an outline, a shadow or a plate; one accent colour; contrast of the text to its plate at least 4.5:1.
 * Pure, no Android.
 */
object TextStyles {
    const val LOOK = "ts:"
    val PLATES = listOf("none", "box", "pill", "line", "band", "outline", "tag", "under", "ornament", "tulip")
    val GRADS = listOf("down", "across", "diag")
    val SHADOWS = listOf("none", "drop", "glow", "hard", "long", "extrude", "neon", "glitch", "halo")
    /** Ids of the fonts in assets/lumen_fonts ([LumenFonts.ALL]). */
    private val FONT_IDS = setOf("montserrat", "oswald", "unbounded", "russoone", "rubikmonoone", "daysone", "comfortaa", "yesevaone", "caveat", "amaticsc", "pressstart2p",
        "ruslandisplay", "triodion", "cormorantsc", "marckscript", "greatvibes", "philosopher", "kurale", "tektur", "exo2", "jura", "stalinistone",
        "jetbrainsmono", "departuremono", "inter", "rubikglitch", "rubikbeastly", "rubikwetpaint", "underdog", "pacifico", "rubikbubbles",
        "lumenpixel", "lumenled", "lumenscan", "lumenshamail", "lumenkufi", "elmessiri", "rubikgemstones", "oi", "alice")

    data class Area(val id: String, val name: String, val nameEn: String)

    val AREAS = listOf(
        Area("viral", "🔥 Вирусные Shorts", "🔥 Viral Shorts"),
        Area("podcast", "🎙 Подкаст и интервью", "🎙 Podcast & interview"),
        Area("edu", "🎓 Обучение", "🎓 Education"),
        Area("news", "📰 Новости и факты", "📰 News & facts"),
        Area("cinema", "🎬 Кино и документалка", "🎬 Film & documentary"),
        Area("gaming", "🎮 Игры и техно", "🎮 Gaming & tech"),
        Area("lifestyle", "🌸 Лайфстайл", "🌸 Lifestyle"),
        Area("business", "💼 Бизнес и деньги", "💼 Business & money"),
        Area("fun", "😂 Юмор и мемы", "😂 Comedy & memes"),
        Area("calm", "🌙 Спокойно и красиво", "🌙 Calm & aesthetic"),
        Area("marketing", "📣 Маркетинг и продажи", "📣 Marketing & sales"),
        Area("gothic", "🦇 Готика и средневековье", "🦇 Gothic & medieval"),
        Area("arcade", "🕹 Аркада и пиксели", "🕹 Arcade & pixels"),
        Area("secret", "🕵 Тайна и шифр", "🕵 Secret & cipher"),
        Area("horror", "🩸 Хоррор", "🩸 Horror"),
        Area("synth", "🌆 Ретро-неон 80-х", "🌆 80s retro neon"),
        Area("street", "🧱 Улица и граффити", "🧱 Street & graffiti"),
        Area("luxe", "💎 Люкс и мода", "💎 Luxury & fashion"),
        Area("scifi", "🛸 Фантастика и кибер", "🛸 Sci-fi & cyber"),
        Area("cute", "🧸 Мило и детское", "🧸 Cute & kids"),
        Area("fantasy", "🐉 Фэнтези и сказка", "🐉 Fantasy & fairy tale"),
        Area("tatar", "🌷 Татарская сказка", "🌷 Tatar fairy tale"),
        Area("orient", "🌙 Восточный неон", "🌙 Oriental neon")
    )

    private fun c(v: Long): Int = v.toInt()

    private const val W = 0xFFFFFFFFL
    private const val K = 0xFF000000L

    val ALL: List<TextStyle> = listOf(
        // ---------- viral Shorts: big bold capitals, outline, the said word in a bright colour ----------
        TextStyle("viral_yellow", "Жёлтый хайлайт", "Yellow highlight", "viral", stroke = 0.16f, shadow = "drop", hot = c(0xFFFFD60A)),
        TextStyle("viral_green", "Зелёный хайлайт", "Green highlight", "viral", stroke = 0.16f, shadow = "drop", hot = c(0xFF3DFF6E)),
        TextStyle("viral_pop", "Выпрыгивание", "Pop in", "viral", stroke = 0.14f, hot = c(0xFFFFD60A), motion = "pop"),
        TextStyle("viral_box", "Плашка под словом", "Box under the word", "viral", stroke = 0.1f, hot = c(0xFF7C3AED), motion = "box"),
        TextStyle("viral_one", "Одно слово крупно", "One big word", "viral", font = "lf:unbounded", stroke = 0.12f, shadow = "drop",
            hot = c(0xFFFFD60A), motion = "stamp", words = 1),
        TextStyle("viral_bounce", "Прыгающее слово", "Bouncing word", "viral", font = "lf:daysone", stroke = 0.14f, hot = c(0xFFFF3B6B), motion = "bounce"),
        TextStyle("viral_red", "Красный удар", "Red punch", "viral", font = "lf:russoone", stroke = 0.14f, hot = c(0xFFFF2D2D), motion = "stamp", words = 2),
        TextStyle("viral_duo", "Две краски", "Duotone", "viral", stroke = 0.12f, shadow = "hard", shadowColor = c(0xFFFF2D55), hot = c(0xFF00E5FF)),
        TextStyle("viral_tiktok", "Классика TikTok", "Classic TikTok", "viral", font = "", plate = "line", plateColor = c(0xFFFFFFFF),
            ink = c(0xFF111111), hot = c(0xFFFF2D55), upper = false, motion = "", anim = "fade", words = 6),
        TextStyle("viral_focus", "Фокус на слове", "Word in focus", "viral", stroke = 0.12f, hot = c(0xFFFFD60A), motion = "focus"),

        // ---------- podcast and interview: calm, readable lines, the voice marked softly ----------
        TextStyle("pod_clean", "Чистый подкаст", "Clean podcast", "podcast", shadow = "drop", hot = c(0xFFFFD60A), upper = false, anim = "fade", words = 6),
        TextStyle("pod_glass", "Стеклянная плашка", "Glass plate", "podcast", font = "sans", plate = "box", plateColor = c(0xB3101318),
            hot = c(0xFF8AB4FF), upper = false, anim = "fade", words = 6),
        TextStyle("pod_pill", "Капсула", "Capsule", "podcast", plate = "pill", plateColor = c(0xF2FFFFFF), ink = c(0xFF111111), hot = c(0xFFE8480C),
            upper = false, words = 4),
        TextStyle("pod_under", "Подчёркивание", "Underline", "podcast", shadow = "drop", hot = c(0xFFFFD60A), upper = false, motion = "underline", words = 4),
        TextStyle("pod_quote", "Цитата", "Quote", "podcast", font = "lf:yesevaone", shadow = "drop", hot = c(0xFFF5C26B), upper = false,
            motion = "word", anim = "fade", words = 6),
        TextStyle("pod_marker", "Маркер", "Highlighter", "podcast", stroke = 0.1f, hot = c(0xFFFF3D7F), upper = false, motion = "marker", words = 4),
        TextStyle("pod_lower", "Нижняя полоса", "Lower band", "podcast", font = "lf:oswald", plate = "band", plateColor = c(0xD9000000),
            hot = c(0xFFFFD60A), anim = "slide", words = 6),
        TextStyle("pod_soft", "Мягкая подсветка", "Soft light", "podcast", font = "lf:comfortaa", plate = "pill", plateColor = c(0xF2FFFFFF),
            ink = c(0xFF222222), hot = c(0xFF6A3DE8), upper = false, words = 4),
        TextStyle("pod_focus", "Затемнение лишнего", "Dim the rest", "podcast", shadow = "drop", hot = c(W), upper = false, motion = "focus", words = 6),
        TextStyle("pod_glow", "Свечение голоса", "Voice glow", "podcast", shadow = "drop", hot = c(0xFF8AF3FF), upper = false, motion = "glow", words = 4),

        // ---------- education: notes, boards, steps, a marker on the key term ----------
        TextStyle("edu_note", "Конспект", "Notebook", "edu", font = "lf:caveat", plate = "box", plateColor = c(0xF7FFF8E1), ink = c(0xFF2B2B2B),
            hot = c(0xFFD32F2F), upper = false, words = 4, tilt = -2f),
        TextStyle("edu_marker", "Маркер-выделение", "Marker", "edu", stroke = 0.12f, hot = c(0xFFFFEB3B), upper = false, motion = "marker", words = 4),
        TextStyle("edu_steps", "Шаги", "Steps", "edu", font = "lf:oswald", plate = "box", plateColor = c(0xF21565C0), hot = c(0xFFFFD54F),
            anim = "slide"),
        TextStyle("edu_board", "Доска", "Chalkboard", "edu", font = "lf:caveat", plate = "box", plateColor = c(0xF21E3A2F), ink = c(0xFFF4F1E8),
            hot = c(0xFFFFD166), upper = false, motion = "word", words = 5),
        TextStyle("edu_type", "Печатная машинка", "Typewriter", "edu", font = "mono", plate = "box", plateColor = c(0xE6111111), ink = c(0xFFE8E8E8),
            hot = c(0xFF7CFF6B), upper = false, motion = "type", anim = "none", words = 5),
        TextStyle("edu_kid", "Для детей", "For kids", "edu", font = "lf:comfortaa", plate = "pill", plateColor = c(0xFFFFE066), ink = c(0xFF2D2A6E),
            hot = c(0xFFD81B60), upper = false, motion = "bounce"),
        TextStyle("edu_formula", "Формула", "Formula", "edu", font = "serif", shadow = "drop", hot = c(0xFF7FDBFF), upper = false, motion = "word", words = 4),
        TextStyle("edu_check", "Чек-лист", "Checklist", "edu", plate = "box", plateColor = c(0xF2FFFFFF), ink = c(0xFF111111), hot = c(0xFF15803D),
            upper = false, words = 4),
        TextStyle("edu_book", "Учебник", "Textbook", "edu", font = "lf:yesevaone", shadow = "drop", hot = c(0xFFFFC857), upper = false,
            motion = "underline", words = 4),
        TextStyle("edu_wave", "Волна знаний", "Wave of knowledge", "edu", font = "lf:daysone", stroke = 0.1f, hot = c(0xFF4FC3F7), motion = "wave", words = 4),

        // ---------- news and facts: strict strips, a red accent, numbers that hit ----------
        TextStyle("news_red", "Срочно", "Breaking", "news", font = "lf:oswald", plate = "band", plateColor = c(0xF2C62828), hot = c(0xFFFFE082),
            anim = "slide", words = 6),
        TextStyle("news_white", "Белая лента", "White strip", "news", font = "lf:oswald", plate = "line", plateColor = c(0xF7FFFFFF), ink = c(0xFF0E1116),
            hot = c(0xFFC62828), anim = "slide", words = 5),
        TextStyle("news_fact", "Факт", "Fact", "news", font = "lf:russoone", plate = "box", plateColor = c(0xFF0E1116), hot = c(0xFFFF5252),
            motion = "stamp", words = 2),
        TextStyle("news_ticker", "Бегущая строка", "Ticker", "news", font = "condensed", plate = "band", plateColor = c(0xF2FFD600), ink = c(0xFF111111),
            hot = c(0xFFB71C1C), motion = "slide", anim = "slide", words = 6),
        TextStyle("news_quote", "Прямая речь", "Direct speech", "news", font = "serif", plate = "box", plateColor = c(0xD9101318), hot = c(0xFFFFD180),
            upper = false, motion = "word", anim = "fade", words = 6),
        TextStyle("news_data", "Цифры", "Numbers", "news", font = "lf:rubikmonoone", stroke = 0.1f, hot = c(0xFF00E676), motion = "stamp", words = 2),
        TextStyle("news_probe", "Расследование", "Investigation", "news", font = "mono", plate = "box", plateColor = c(0xE6000000), ink = c(0xFFF5F5F5),
            hot = c(0xFFFF1744), upper = false, motion = "type", words = 5),
        TextStyle("news_tag", "Метка", "Tag", "news", plate = "tag", plateColor = c(0xFFFFD60A), ink = c(0xFF111111), hot = c(0xFFB71C1C),
            motion = "pop", words = 2, tilt = -3f),
        TextStyle("news_blue", "Деловой синий", "Business blue", "news", font = "lf:oswald", plate = "line", plateColor = c(0xF21565C0),
            hot = c(0xFFFFD54F), words = 5),
        TextStyle("news_strict", "Строго", "Strict", "news", font = "sans", shadow = "drop", hot = c(0xFF90CAF9), upper = false, motion = "",
            anim = "fade", words = 6),

        // ---------- film and documentary: spaced titles, serif, slow fades ----------
        TextStyle("cine_title", "Титр", "Title card", "cinema", font = "lf:yesevaone", shadow = "drop", hot = c(0xFFF5E6C8), spacing = 0.12f,
            motion = "word", anim = "fade"),
        TextStyle("cine_subs", "Киносубтитры", "Film subtitles", "cinema", font = "sans", stroke = 0.08f, shadow = "drop", hot = c(0xFFFFF59D),
            upper = false, motion = "", anim = "fade", words = 6),
        TextStyle("cine_doc", "Документалка", "Documentary", "cinema", font = "lf:oswald", shadow = "drop", hot = c(0xFFE0C097), spacing = 0.2f,
            motion = "slide", words = 4),
        TextStyle("cine_noir", "Нуар", "Noir", "cinema", font = "serif", plate = "band", plateColor = c(0xE6000000), ink = c(0xFFEDEDED),
            hot = c(0xFFE53935), spacing = 0.1f, motion = "word", anim = "fade", words = 4),
        TextStyle("cine_gold", "Золото", "Gold", "cinema", font = "lf:yesevaone", ink = c(0xFFF5D78E), hot = c(0xFFFFF3C4), shadow = "glow",
            shadowColor = c(0x99C9A45C), motion = "glow"),
        TextStyle("cine_horror", "Ужас", "Horror", "cinema", font = "lf:amaticsc", ink = c(0xFFE8E8E8), hot = c(0xFFFF1744), shadow = "glow",
            shadowColor = c(0xCCB00020), motion = "shake"),
        TextStyle("cine_trailer", "Трейлер", "Trailer", "cinema", font = "lf:unbounded", hot = c(W), shadow = "glow", shadowColor = c(0x66FFFFFF),
            spacing = 0.15f, motion = "stamp", words = 2),
        TextStyle("cine_wide", "Широкий экран", "Widescreen", "cinema", font = "lf:oswald", shadow = "drop", hot = c(0xFFFFE0B2), spacing = 0.3f,
            motion = "focus", anim = "fade"),
        TextStyle("cine_vintage", "Старое кино", "Old film", "cinema", font = "serif", plate = "box", plateColor = c(0xE62B2118), ink = c(0xFFF4E9D8),
            hot = c(0xFFE0B46A), motion = "word", anim = "fade", words = 4),
        TextStyle("cine_chronicle", "Хроника", "Chronicle", "cinema", font = "mono", shadow = "drop", hot = c(0xFFFFCC80), motion = "type", words = 4),

        // ---------- gaming and tech: neon, pixels, glitch, HUD ----------
        TextStyle("game_neon", "Неон", "Neon", "gaming", font = "lf:unbounded", ink = c(0xFFE6F1FF), hot = c(0xFF00E5FF), shadow = "glow",
            shadowColor = c(0xCC00E5FF), motion = "glow"),
        TextStyle("game_pixel", "Пиксель", "Pixel", "gaming", font = "lf:pressstart2p", stroke = 0.14f, hot = c(0xFFFFDD00), motion = "pop", words = 2),
        TextStyle("game_cyber", "Киберпанк", "Cyberpunk", "gaming", font = "lf:oswald", plate = "tag", plateColor = c(0xFFFFE600), ink = c(0xFF111111),
            hot = c(0xFFD50032), motion = "shake", words = 2, tilt = -4f),
        TextStyle("game_glitch", "Глитч", "Glitch", "gaming", font = "lf:russoone", hot = c(0xFF00FFF0), shadow = "hard", shadowColor = c(0xCCFF00C8),
            motion = "shake"),
        TextStyle("game_esport", "Киберспорт", "Esports", "gaming", font = "lf:russoone", plate = "box", plateColor = c(0xF2111111), hot = c(0xFFFF3B30),
            motion = "stamp", anim = "slide", words = 2),
        TextStyle("game_terminal", "Терминал", "Terminal", "gaming", font = "mono", plate = "box", plateColor = c(0xF20A0F0A), ink = c(0xFF39FF14),
            hot = c(0xFFB9FFB0), upper = false, motion = "type", anim = "none", words = 5),
        TextStyle("game_hud", "Интерфейс HUD", "HUD", "gaming", font = "lf:oswald", plate = "outline", plateColor = c(0xCC00E5FF), ink = c(0xFFE6F1FF),
            hot = c(0xFF00E5FF), shadow = "drop", spacing = 0.08f),
        TextStyle("game_poster", "Плакат", "Poster", "gaming", font = "lf:rubikmonoone", ink = c(0xFFFFDD00), hot = c(W), stroke = 0.12f,
            motion = "bounce", words = 2),
        TextStyle("game_review", "Техно-обзор", "Tech review", "gaming", plate = "pill", plateColor = c(0xF21A1A2E), hot = c(0xFF8FA8FF),
            upper = false, words = 4),
        TextStyle("game_win", "Победа", "Victory", "gaming", font = "lf:daysone", ink = c(0xFFFFD600), hot = c(W), stroke = 0.16f, strokeColor = c(0xFF3E1F00),
            shadow = "hard", shadowColor = c(0xFFFF7A00), motion = "stamp", words = 1),

        // ---------- lifestyle and beauty: soft plates, handwriting, magazine serif ----------
        TextStyle("life_blush", "Пудровый", "Blush", "lifestyle", font = "lf:comfortaa", plate = "pill", plateColor = c(0xF2FFE4EC), ink = c(0xFF5A2A3A),
            hot = c(0xFFC2185B), upper = false, words = 4),
        TextStyle("life_script", "От руки", "Handwritten", "lifestyle", font = "lf:caveat", shadow = "drop", hot = c(0xFFFFB3C7), upper = false,
            motion = "word", anim = "fade", words = 4),
        TextStyle("life_vogue", "Журнал", "Magazine", "lifestyle", font = "lf:yesevaone", shadow = "drop", hot = c(0xFFF8BBD0), spacing = 0.1f,
            motion = "slide"),
        TextStyle("life_minimal", "Минимализм", "Minimal", "lifestyle", font = "sans", shadow = "drop", hot = c(0xFFFFFFFF), upper = false,
            motion = "word", anim = "fade", words = 5),
        TextStyle("life_food", "Рецепт", "Recipe", "lifestyle", font = "lf:daysone", plate = "tag", plateColor = c(0xFFFFF3E0), ink = c(0xFF4E2A10),
            hot = c(0xFFE65100), motion = "pop", words = 2, tilt = -3f),
        TextStyle("life_travel", "Путешествие", "Travel", "lifestyle", font = "lf:oswald", shadow = "drop", hot = c(0xFFFFE0B2), spacing = 0.25f,
            motion = "wave"),
        TextStyle("life_fit", "Фитнес", "Fitness", "lifestyle", font = "lf:russoone", stroke = 0.14f, hot = c(0xFFC6FF00), motion = "stamp", words = 2),
        TextStyle("life_mint", "Мята", "Mint", "lifestyle", font = "lf:comfortaa", plate = "box", plateColor = c(0xF2E8F5E9), ink = c(0xFF1B4332),
            hot = c(0xFF2D6A4F), upper = false, words = 4),
        TextStyle("life_sticker", "Стикер", "Sticker", "lifestyle", font = "lf:daysone", plate = "tag", plateColor = c(0xFFFFFFFF), ink = c(0xFF111111),
            hot = c(0xFFE91E63), motion = "bounce", words = 2, tilt = 3f),
        TextStyle("life_glow", "Сияние", "Shine", "lifestyle", shadow = "glow", shadowColor = c(0x99FF80C0), hot = c(0xFFFFD1F0), upper = false, motion = "glow"),

        // ---------- business and money: plates of a deck, green growth, gold of premium ----------
        TextStyle("biz_clean", "Деловой", "Business", "business", plate = "box", plateColor = c(0xF2FFFFFF), ink = c(0xFF0F172A), hot = c(0xFF2563EB),
            upper = false, words = 5),
        TextStyle("biz_dash", "Тёмный дашборд", "Dark dashboard", "business", plate = "box", plateColor = c(0xF20F172A), ink = c(0xFFE2E8F0),
            hot = c(0xFF22C55E), upper = false, words = 5),
        TextStyle("biz_money", "Деньги", "Money", "business", font = "lf:russoone", stroke = 0.14f, hot = c(0xFF22C55E), motion = "stamp", words = 2),
        TextStyle("biz_deck", "Презентация", "Slide deck", "business", font = "sans", shadow = "drop", hot = c(0xFF60A5FA), upper = false,
            motion = "underline", words = 5),
        TextStyle("biz_swiss", "Швейцарский", "Swiss", "business", font = "lf:oswald", plate = "band", plateColor = c(0xF2FFFFFF), ink = c(0xFF111111),
            hot = c(0xFFE30613), motion = "slide", words = 4),
        TextStyle("biz_luxury", "Премиум", "Premium", "business", font = "lf:yesevaone", plate = "box", plateColor = c(0xF2111111), ink = c(0xFFF5E6C8),
            hot = c(0xFFC9A45C), spacing = 0.08f, motion = "word", anim = "fade"),
        TextStyle("biz_growth", "Рост", "Growth", "business", font = "lf:unbounded", stroke = 0.1f, hot = c(0xFF34D399), motion = "wave"),
        TextStyle("biz_alert", "Важно", "Important", "business", font = "lf:oswald", plate = "box", plateColor = c(0xF2C62828), hot = c(0xFFFFE082),
            motion = "stamp", words = 2),
        TextStyle("biz_number", "Крупная цифра", "Big number", "business", font = "lf:rubikmonoone", hot = c(0xFFFACC15), shadow = "hard",
            shadowColor = c(0xCC000000), motion = "pop", words = 1),
        TextStyle("biz_analytics", "Аналитика", "Analytics", "business", font = "mono", shadow = "drop", hot = c(0xFF38BDF8), upper = false,
            motion = "type", words = 4),

        // ---------- comedy and memes: thick outlines, stickers, shaking ----------
        TextStyle("fun_meme", "Мем-классика", "Classic meme", "fun", font = "lf:oswald", stroke = 0.18f, motion = "", words = 6),
        TextStyle("fun_comic", "Комикс", "Comic", "fun", font = "lf:daysone", plate = "tag", plateColor = c(0xFFFFFFFF), ink = c(0xFF111111),
            hot = c(0xFFD50000), motion = "bounce", tilt = -2f),
        TextStyle("fun_shake", "Тряска", "Shake", "fun", font = "lf:russoone", stroke = 0.14f, hot = c(0xFFFFEA00), motion = "shake", words = 2),
        TextStyle("fun_bubble", "Пузырь", "Bubble", "fun", font = "lf:comfortaa", plate = "pill", plateColor = c(0xFFFFFFFF), ink = c(0xFF222222),
            hot = c(0xFF0277BD), upper = false, motion = "pop"),
        TextStyle("fun_felt", "Фломастер", "Felt pen", "fun", font = "lf:amaticsc", stroke = 0.12f, hot = c(0xFFFFEA00), motion = "bounce"),
        TextStyle("fun_cartoon", "Мультик", "Cartoon", "fun", font = "lf:daysone", ink = c(0xFFFFEB3B), hot = c(W), stroke = 0.18f,
            strokeColor = c(0xFF1A237E), shadow = "hard", shadowColor = c(0xFF1A237E), motion = "bounce", words = 2),
        TextStyle("fun_retro", "Ретро-70", "Retro 70s", "fun", font = "rounded", ink = c(0xFFFFB703), hot = c(0xFFFFE8A3), stroke = 0.08f,
            strokeColor = c(0xFF5A2A00), shadow = "long", shadowColor = c(0xFFB34700), motion = "wave", words = 2),
        TextStyle("fun_y2k", "Y2K", "Y2K", "fun", font = "lf:unbounded", ink = c(0xFFE0F7FF), hot = c(0xFFFF4FD8), shadow = "glow",
            shadowColor = c(0x99FF4FD8), motion = "pop", words = 2),
        TextStyle("fun_sarcasm", "Сарказм", "Sarcasm", "fun", font = "lf:caveat", plate = "box", plateColor = c(0xF2FFFF8D), ink = c(0xFF111111),
            hot = c(0xFFC51162), upper = false, motion = "word", words = 4, tilt = -2f),
        TextStyle("fun_boom", "Бум", "Boom", "fun", font = "lf:unbounded", ink = c(0xFFFFEA00), hot = c(0xFFFF6D00), stroke = 0.18f, shadow = "hard",
            shadowColor = c(0xFF000000), motion = "stamp", words = 1),

        // ---------- calm and aesthetic: lyrics, ASMR, nature, night ----------
        TextStyle("calm_lyrics", "Текст песни", "Lyrics", "calm", ink = c(0xE6FFFFFF), hot = c(0xFFFF80AB), shadow = "drop", upper = false,
            anim = "fade", words = 6),
        TextStyle("calm_asmr", "ASMR", "ASMR", "calm", font = "lf:comfortaa", ink = c(0xFFF5F5F5), hot = c(0xFFB3E5FC), shadow = "drop", upper = false,
            motion = "word", anim = "fade", words = 4),
        TextStyle("calm_serif", "Эстетика", "Aesthetic", "calm", font = "serif", shadow = "drop", hot = c(W), spacing = 0.05f, upper = false,
            motion = "focus", anim = "fade", words = 4),
        TextStyle("calm_film", "Плёнка", "Film grain", "calm", font = "mono", ink = c(0xFFF3E9D2), hot = c(0xFFFFCC80), shadow = "drop", spacing = 0.15f,
            motion = "type", words = 4),
        TextStyle("calm_nature", "Природа", "Nature", "calm", font = "lf:yesevaone", plate = "pill", plateColor = c(0xCC1B3A2A), ink = c(0xFFF1F8E9),
            hot = c(0xFFAED581), upper = false, motion = "word", anim = "fade", words = 5),
        TextStyle("calm_night", "Ночь", "Night", "calm", font = "sans", ink = c(0xFFE3F2FD), hot = c(0xFF90CAF9), shadow = "glow",
            shadowColor = c(0x6690CAF9), upper = false, motion = "glow", anim = "fade", words = 4),
        TextStyle("calm_diary", "Дневник", "Diary", "calm", font = "lf:caveat", plate = "box", plateColor = c(0xF2FFFDF5), ink = c(0xFF3E2723),
            hot = c(0xFF8D4F00), upper = false, motion = "underline", words = 5),
        TextStyle("calm_air", "Воздух", "Air", "calm", font = "lf:unbounded", shadow = "drop", hot = c(0xFFE1F5FE), spacing = 0.2f,
            motion = "slide", anim = "fade", words = 2),
        TextStyle("calm_mantra", "Мантра", "Mantra", "calm", font = "lf:amaticsc", hot = c(0xFFFFE0B2), shadow = "glow", shadowColor = c(0x66FFFFFF),
            motion = "wave", anim = "fade"),
        TextStyle("calm_poem", "Стихи", "Poem", "calm", font = "lf:yesevaone", ink = c(0xFFFFF8E1), hot = c(0xFFFFCC80), shadow = "drop", upper = false,
            motion = "word", anim = "fade", words = 6),

        // ---------- marketing and sales: prices, discounts, calls to action — loud, one accent, a plate or a 3D block ----------
        TextStyle("mkt_sale", "Распродажа", "Sale", "marketing", font = "lf:inter", plate = "band", plateColor = c(0xF2E11D2E), hot = c(0xFFFFE14D),
            motion = "stamp", anim = "zoom", words = 2),
        TextStyle("mkt_price", "Цена 3D", "3D price", "marketing", font = "lf:russoone", ink = c(0xFFFFE14D), stroke = 0.08f, strokeColor = c(0xFF7A1F00),
            shadow = "extrude", shadowColor = c(0xFFB8360B), hot = c(W), motion = "drop", words = 2),
        TextStyle("mkt_cta", "Призыв к действию", "Call to action", "marketing", font = "lf:inter", plate = "pill", plateColor = c(0xFF007A4D),
            ink = c(W), hot = c(0xFFFFF59D), motion = "bounce", words = 3),
        TextStyle("mkt_discount", "Ценник скидки", "Discount tag", "marketing", font = "lf:unbounded", plate = "tag", plateColor = c(0xFFFFD60A),
            ink = c(0xFF111111), hot = c(0xFFD50000), motion = "swing", words = 2, tilt = -6f),
        TextStyle("mkt_black", "Чёрная пятница", "Black Friday", "marketing", font = "lf:inter", plate = "box", plateColor = c(0xF5000000),
            hot = c(0xFFFFD60A), spacing = 0.04f, motion = "box", words = 3),
        TextStyle("mkt_new", "Новинка", "New in", "marketing", font = "lf:exo2", ink = c(0xFFFFFFFF), ink2 = c(0xFFFFC2E2), stroke = 0.1f,
            strokeColor = c(0xFF5B1050), shadow = "drop", hot = c(0xFFFF4FA3), motion = "zoom", words = 3),
        TextStyle("mkt_promo", "Промокод", "Promo code", "marketing", font = "lf:departuremono", plate = "outline", ink = c(W), stroke = 0.08f,
            hot = c(0xFF4DFFB8), shadow = "drop", spacing = 0.08f, motion = "type", words = 3),
        TextStyle("mkt_limited", "Ограничено", "Limited", "marketing", font = "lf:russoone", stroke = 0.1f, strokeColor = c(K), stroke2 = 0.1f,
            stroke2Color = c(0xFFFF2D2D), hot = c(0xFFFFE14D), motion = "shake", words = 2),
        TextStyle("mkt_review", "Отзыв клиента", "Customer review", "marketing", font = "lf:inter", plate = "box", plateColor = c(0xF7FFFFFF),
            ink = c(0xFF1A1A1A), hot = c(0xFF1565C0), upper = false, motion = "marker", anim = "slide", words = 5),
        TextStyle("mkt_brand", "Бренд-минимал", "Brand minimal", "marketing", font = "lf:inter", shadow = "halo", shadowColor = c(0xAA000000),
            hot = c(0xFF00E5FF), spacing = 0.18f, motion = "underline", anim = "fade", words = 2),

        // ---------- gothic and medieval: black letter, Old Slavonic, blood red and old gold ----------
        TextStyle("goth_slav", "Старославянский", "Old Slavonic", "gothic", font = "lf:ruslandisplay", ink = c(0xFFF3E3C3), stroke = 0.08f,
            strokeColor = c(0xFF2A0A0A), shadow = "drop", hot = c(0xFFD4202A), upper = false, motion = "word", anim = "fade", words = 3),
        TextStyle("goth_church", "Церковный устав", "Church uncial", "gothic", font = "lf:triodion", plate = "box", plateColor = c(0xF2F1E4C8),
            ink = c(0xFF2B1608), hot = c(0xFFB71C1C), upper = false, motion = "word", anim = "fade", words = 4),
        TextStyle("goth_blood", "Кровавая готика", "Blood gothic", "gothic", font = "lf:ruslandisplay", ink = c(0xFFFF3B3B), ink2 = c(0xFF7A0000),
            stroke = 0.07f, strokeColor = c(K), shadow = "glow", shadowColor = c(0xAA8B0000), hot = c(W), upper = false, motion = "focus", words = 3),
        TextStyle("goth_gold", "Золото собора", "Cathedral gold", "gothic", font = "lf:cormorantsc", ink = c(0xFFFFE9A8), ink2 = c(0xFFB8860B),
            stroke = 0.06f, strokeColor = c(0xFF2A1A00), shadow = "drop", hot = c(W), spacing = 0.1f, motion = "glow", anim = "fade", words = 3),
        TextStyle("goth_vamp", "Вампир", "Vampire", "gothic", font = "lf:marckscript", ink = c(0xFFF5F5F5), shadow = "glow", shadowColor = c(0xCCB00020),
            hot = c(0xFFFF1744), upper = false, motion = "wave", anim = "fade", words = 4),
        TextStyle("goth_crypt", "Склеп", "Crypt", "gothic", font = "lf:triodion", ink = c(0xFFCFD8DC), stroke = 0.08f, strokeColor = c(0xFF101418),
            shadow = "long", shadowColor = c(0xCC000000), hot = c(0xFF9CCC65), upper = false, motion = "word", words = 3),
        TextStyle("goth_scroll", "Свиток", "Scroll", "gothic", font = "lf:cormorantsc", plate = "band", plateColor = c(0xF2E8D5A9), ink = c(0xFF3B2410),
            hot = c(0xFF8B0000), spacing = 0.06f, motion = "underline", anim = "slide", words = 5),
        TextStyle("goth_raven", "Ворон", "Raven", "gothic", font = "lf:ruslandisplay", ink = c(0xFF111111), stroke = 0.1f, strokeColor = c(0xFFE0E0E0),
            shadow = "halo", shadowColor = c(0x99FFFFFF), hot = c(0xFFB71C1C), upper = false, motion = "stamp", words = 2),
        TextStyle("goth_knight", "Рыцарь", "Knight", "gothic", font = "lf:cormorantsc", ink = c(0xFFE0E0E0), ink2 = c(0xFF8E9AA5), stroke = 0.07f,
            strokeColor = c(0xFF1C2228), shadow = "extrude", shadowColor = c(0xFF2E3740), hot = c(0xFFFFC107), motion = "pop", words = 3),
        TextStyle("goth_rose", "Чёрная роза", "Black rose", "gothic", font = "lf:greatvibes", ink = c(0xFFFFEBEE), shadow = "glow",
            shadowColor = c(0xCC880E4F), hot = c(0xFFFF4081), upper = false, motion = "word", anim = "fade", words = 4),

        // ---------- arcade and pixels: 8-bit, LED boards, 3D blocks, scanlines ----------
        TextStyle("arc_8bit", "8 бит", "8-bit", "arcade", font = "lf:lumenpixel", ink = c(W), stroke = 0.08f, shadow = "hard", shadowColor = c(0xFF3A1FB8),
            hot = c(0xFFFFE14D), motion = "squash", words = 3),
        TextStyle("arc_led", "LED-табло", "LED board", "arcade", font = "lf:lumenled", plate = "box", plateColor = c(0xF2080808), ink = c(0xFFFFB300),
            hot = c(0xFFFF3D00), spacing = 0.05f, motion = "type", anim = "none", words = 3),
        TextStyle("arc_scan", "Развёртка ЭЛТ", "CRT scanlines", "arcade", font = "lf:lumenscan", ink = c(0xFF7CFFB2), shadow = "neon", shadowColor = c(0xCC00C853),
            hot = c(W), motion = "type", anim = "fade", words = 3),
        TextStyle("arc_coin", "Вставь монету", "Insert coin", "arcade", font = "lf:pressstart2p", ink = c(0xFFFFE14D), stroke = 0.1f, strokeColor = c(0xFF5D2E00),
            shadow = "extrude", shadowColor = c(0xFFB25E00), hot = c(W), motion = "bounce", words = 2),
        TextStyle("arc_hp", "Полоска жизней", "Health bar", "arcade", font = "lf:lumenpixel", plate = "line", plateColor = c(0xF2101010), ink = c(W),
            hot = c(0xFFFF1744), motion = "box", words = 3),
        TextStyle("arc_lvl", "Новый уровень", "Level up", "arcade", font = "lf:russoone", ink = c(0xFF00E5FF), ink2 = c(0xFF2962FF), stroke = 0.1f,
            strokeColor = c(W), stroke2 = 0.08f, stroke2Color = c(0xFF0D1B4D), hot = c(0xFFFFE14D), motion = "stamp", words = 2),
        TextStyle("arc_boss", "Босс", "Boss fight", "arcade", font = "lf:stalinistone", ink = c(0xFFFF5252), stroke = 0.08f, strokeColor = c(K),
            shadow = "hard", shadowColor = c(0xFF4A0000), hot = c(0xFFFFE14D), motion = "shake", words = 2),
        TextStyle("arc_combo", "Комбо", "Combo", "arcade", font = "lf:unbounded", ink = c(0xFFFFF176), ink2 = c(0xFFFF6D00), stroke = 0.1f, strokeColor = c(K),
            shadow = "drop", hot = c(0xFF00E5FF), motion = "elastic", words = 1, tilt = -4f),
        TextStyle("arc_retro", "Терминал 80-х", "80s terminal", "arcade", font = "lf:departuremono", ink = c(0xFFFFB000), shadow = "glow",
            shadowColor = c(0xAAFF8F00), hot = c(W), upper = false, motion = "type", anim = "none", words = 5),
        TextStyle("arc_pixelpop", "Пиксель-поп", "Pixel pop", "arcade", font = "lf:lumenpixel", plate = "pill", plateColor = c(0xFFC2185B), ink = c(W),
            hot = c(0xFFFFF59D), motion = "pop", words = 2),

        // ---------- secret and cipher: terminals, redacted files, whispers, codes ----------
        TextStyle("sec_terminal", "Хакерский терминал", "Hacker terminal", "secret", font = "lf:jetbrainsmono", plate = "box", plateColor = c(0xF0000000),
            ink = c(0xFF33FF66), hot = c(W), upper = false, motion = "type", anim = "none", words = 5),
        TextStyle("sec_redacted", "Засекречено", "Redacted", "secret", font = "lf:jetbrainsmono", plate = "under", plateColor = c(0xFF000000), ink = c(W),
            stroke = 0.08f, hot = c(0xFFFF1744), motion = "marker", words = 4),
        TextStyle("sec_stamp", "Совершенно секретно", "Top secret", "secret", font = "lf:underdog", plate = "outline", ink = c(0xFFFF1744), stroke = 0.06f,
            strokeColor = c(0xFF3A0000), shadow = "drop", hot = c(W), spacing = 0.08f, motion = "stamp", words = 2, tilt = -8f),
        TextStyle("sec_whisper", "Шёпот", "Whisper", "secret", font = "lf:philosopher", ink = c(0xCCFFFFFF), shadow = "halo", shadowColor = c(0xCC000000),
            hot = c(W), upper = false, motion = "focus", anim = "fade", words = 3),
        TextStyle("sec_cipher", "Шифр", "Cipher", "secret", font = "lf:departuremono", ink = c(0xFF00E5FF), shadow = "glitch", shadowColor = c(0xFFFF1744),
            hot = c(0xFFFFF59D), spacing = 0.12f, motion = "scramble", words = 3),
        TextStyle("sec_dossier", "Досье", "Dossier", "secret", font = "lf:underdog", plate = "box", plateColor = c(0xF7E6D3A3), ink = c(0xFF2B1D0E),
            hot = c(0xFFB71C1C), upper = false, motion = "underline", anim = "slide", words = 5),
        TextStyle("sec_spy", "Шпион", "Spy", "secret", font = "lf:inter", ink = c(W), stroke = 0.06f, shadow = "long", shadowColor = c(0xCC000000),
            hot = c(0xFFFFC400), spacing = 0.22f, motion = "skew", anim = "fade", words = 2),
        TextStyle("sec_uv", "Невидимые чернила", "Invisible ink", "secret", font = "lf:marckscript", ink = c(0xFFE1BEE7), shadow = "neon", shadowColor = c(0xCC7C4DFF),
            hot = c(W), upper = false, motion = "glow", anim = "fade", words = 4),
        TextStyle("sec_hollow", "Контур-тайна", "Hollow mystery", "secret", font = "lf:unbounded", stroke = 0.08f, strokeColor = c(W), hollow = true,
            shadow = "drop", hot = c(0xFFFFD60A), motion = "word", words = 2),
        TextStyle("sec_matrix", "Код матрицы", "Matrix code", "secret", font = "lf:lumenscan", ink = c(0xFF00FF66), ink2 = c(0xFF006622), shadow = "glow",
            shadowColor = c(0xAA00FF66), hot = c(W), motion = "type", anim = "none", words = 3),

        // ---------- horror: dripping, monsters, cold light, a jump scare ----------
        TextStyle("hor_drip", "Стекающая кровь", "Dripping blood", "horror", font = "lf:rubikwetpaint", ink = c(0xFFE00000), ink2 = c(0xFF6A0000),
            stroke = 0.05f, strokeColor = c(K), shadow = "drop", hot = c(W), motion = "focus", words = 2),
        TextStyle("hor_beast", "Монстр", "Monster", "horror", font = "lf:rubikbeastly", ink = c(0xFF76FF03), stroke = 0.06f, strokeColor = c(K),
            shadow = "glow", shadowColor = c(0xAA1B5E20), hot = c(0xFFFF1744), motion = "shake", words = 2),
        TextStyle("hor_scream", "Крик", "Scream", "horror", font = "lf:rubikglitch", ink = c(W), shadow = "glitch", shadowColor = c(0xFFFF1744),
            hot = c(0xFFFF1744), stroke = 0.04f, motion = "glitch", words = 1),
        TextStyle("hor_ghost", "Призрак", "Ghost", "horror", font = "lf:philosopher", ink = c(0xDDE0F7FA), shadow = "neon", shadowColor = c(0xAA80DEEA),
            hot = c(W), upper = false, motion = "blur", anim = "fade", words = 3),
        TextStyle("hor_cold", "Холодный свет", "Cold light", "horror", font = "lf:oswald", ink = c(0xFFCFD8DC), stroke = 0.08f, strokeColor = c(0xFF0B1A24),
            shadow = "halo", shadowColor = c(0xDD000000), hot = c(0xFF00B0FF), spacing = 0.15f, motion = "word", anim = "fade", words = 3),
        TextStyle("hor_note", "Записка маньяка", "Killer's note", "horror", font = "lf:caveat", plate = "box", plateColor = c(0xF5ECE6D6), ink = c(0xFF2A0000),
            hot = c(0xFFC62828), upper = false, motion = "type", words = 4, tilt = 3f),
        TextStyle("hor_tape", "Найденная плёнка", "Found footage", "horror", font = "lf:departuremono", ink = c(W), shadow = "glitch", shadowColor = c(0xFF00E5FF),
            hot = c(0xFFFF1744), stroke = 0.04f, motion = "type", anim = "none", words = 4),
        TextStyle("hor_toxic", "Токсичный", "Toxic", "horror", font = "lf:rubikwetpaint", ink = c(0xFFC6FF00), ink2 = c(0xFF33691E), stroke = 0.05f,
            strokeColor = c(K), shadow = "neon", shadowColor = c(0xAA76FF03), hot = c(W), motion = "bounce", words = 2),
        TextStyle("hor_curse", "Проклятие", "Curse", "horror", font = "lf:triodion", ink = c(0xFFB0BEC5), stroke = 0.07f, strokeColor = c(K), stroke2 = 0.06f,
            stroke2Color = c(0xFF5D0000), hot = c(0xFFFF5252), upper = false, motion = "focus", anim = "fade", words = 3),
        TextStyle("hor_jump", "Скример", "Jump scare", "horror", font = "lf:rubikbeastly", ink = c(0xFFFF1744), stroke = 0.08f, strokeColor = c(W),
            shadow = "drop", hot = c(W), motion = "stamp", anim = "zoom", words = 1),

        // ---------- 80s retro neon: chrome, sunset gradients, tubes, VHS ----------
        TextStyle("syn_chrome", "Хром", "Chrome", "synth", font = "lf:exo2", ink = c(0xFFFFFFFF), ink2 = c(0xFF5C6BC0), stroke = 0.07f, strokeColor = c(0xFF1A0B3D),
            shadow = "extrude", shadowColor = c(0xFFFF2E97), hot = c(0xFFFFF59D), motion = "pop", words = 2),
        TextStyle("syn_sunset", "Закат", "Sunset", "synth", font = "lf:unbounded", ink = c(0xFFFFE14D), ink2 = c(0xFFFF2E97), stroke = 0.08f,
            strokeColor = c(0xFF2A0845), shadow = "glow", shadowColor = c(0xAAFF2E97), hot = c(W), motion = "word", words = 2),
        TextStyle("syn_tube", "Неоновая трубка", "Neon tube", "synth", font = "lf:pacifico", ink = c(0xFFFFE6F5), shadow = "neon", shadowColor = c(0xEEFF2E97),
            hot = c(0xFF00E5FF), upper = false, motion = "flicker", anim = "fade", words = 3),
        TextStyle("syn_blue", "Голубой неон", "Blue neon", "synth", font = "lf:jura", ink = c(0xFFE0FFFF), shadow = "neon", shadowColor = c(0xEE00B8FF),
            hot = c(0xFFFF4FD8), spacing = 0.08f, motion = "glow", words = 3),
        TextStyle("syn_vhs", "VHS", "VHS", "synth", font = "lf:lumenscan", ink = c(W), shadow = "glitch", shadowColor = c(0xFF00E5FF), hot = c(0xFFFF2E97),
            stroke = 0.04f, motion = "type", anim = "none", words = 3),
        TextStyle("syn_drive", "Ночная трасса", "Night drive", "synth", font = "lf:tektur", ink = c(0xFFFF4FD8), ink2 = c(0xFF7C4DFF), stroke = 0.06f,
            strokeColor = c(0xFF0D0221), shadow = "long", shadowColor = c(0xCC0D0221), hot = c(0xFF00E5FF), motion = "slide", words = 2, tilt = -5f),
        TextStyle("syn_arcade", "Зал игровых автоматов", "Arcade hall", "synth", font = "lf:russoone", ink = c(0xFF00E5FF), hollow = true, stroke = 0.08f,
            strokeColor = c(0xFF00E5FF), shadow = "neon", shadowColor = c(0xCC00B8FF), hot = c(0xFFFF4FD8), motion = "word", words = 2),
        TextStyle("syn_cassette", "Кассета", "Cassette", "synth", font = "lf:pacifico", plate = "tag", plateColor = c(0xFF1A0B3D), ink = c(0xFFFFE14D),
            hot = c(0xFFFF4FD8), upper = false, motion = "pop", words = 3, tilt = -3f),
        TextStyle("syn_grid", "Сетка горизонта", "Horizon grid", "synth", font = "lf:exo2", ink = c(0xFFFF4FD8), stroke = 0.07f, strokeColor = c(W), stroke2 = 0.07f,
            stroke2Color = c(0xFF7C4DFF), hot = c(0xFFFFE14D), motion = "stamp", words = 2),
        TextStyle("syn_miami", "Майами", "Miami", "synth", font = "lf:greatvibes", ink = c(0xFF4DFFE6), shadow = "neon", shadowColor = c(0xEEFF2E97),
            hot = c(W), upper = false, motion = "wave", anim = "fade", words = 3),

        // ---------- street and graffiti: stencils, stickers, thick outlines, spray paint ----------
        TextStyle("str_tag", "Тег", "Tag", "street", font = "lf:rubikwetpaint", ink = c(0xFFFF4FA3), stroke = 0.08f, strokeColor = c(K), shadow = "hard",
            shadowColor = c(0xFF00E5FF), hot = c(0xFFFFE14D), motion = "bounce", words = 2, tilt = -4f),
        TextStyle("str_stencil", "Трафарет", "Stencil", "street", font = "lf:underdog", ink = c(W), stroke = 0.08f, shadow = "drop", hot = c(0xFFFF6D00),
            spacing = 0.06f, motion = "stamp", words = 3),
        TextStyle("str_sticker", "Стикер", "Sticker", "street", font = "lf:daysone", plate = "tag", plateColor = c(0xFFFFE14D), ink = c(0xFF111111),
            hot = c(0xFFE91E63), motion = "pop", words = 2, tilt = 5f),
        TextStyle("str_bubble", "Пузырь-граффити", "Bubble graffiti", "street", font = "lf:rubikbubbles", ink = c(0xFF76FF03), stroke = 0.08f, strokeColor = c(K),
            stroke2 = 0.08f, stroke2Color = c(W), hot = c(0xFFFF4FA3), motion = "bounce", words = 2),
        TextStyle("str_poster", "Агитплакат", "Agit poster", "street", font = "lf:stalinistone", plate = "band", plateColor = c(0xF5C62828), ink = c(W),
            hot = c(0xFFFFE14D), motion = "stamp", anim = "slide", words = 2),
        TextStyle("str_hiphop", "Хип-хоп", "Hip-hop", "street", font = "lf:rubikmonoone", ink = c(0xFFFFD60A), stroke = 0.1f, strokeColor = c(K),
            shadow = "extrude", shadowColor = c(0xFF3E2723), hot = c(W), motion = "bounce", words = 2),
        TextStyle("str_wall", "Кирпичная стена", "Brick wall", "street", font = "lf:oswald", plate = "box", plateColor = c(0xF2212121), ink = c(W),
            hot = c(0xFF76FF03), spacing = 0.05f, motion = "box", words = 3),
        TextStyle("str_skate", "Скейт", "Skate", "street", font = "lf:inter", ink = c(W), stroke = 0.08f, shadow = "long", shadowColor = c(0xCCE91E63),
            hot = c(0xFF00E5FF), motion = "roll", words = 2, tilt = -7f),
        TextStyle("str_spray", "Баллончик", "Spray can", "street", font = "lf:rubikwetpaint", ink = c(0xFF00E5FF), ink2 = c(0xFF7C4DFF), stroke = 0.05f,
            strokeColor = c(K), shadow = "glow", shadowColor = c(0x9900E5FF), hot = c(0xFFFFE14D), motion = "word", words = 2),
        TextStyle("str_punk", "Панк-коллаж", "Punk collage", "street", font = "lf:underdog", plate = "tag", plateColor = c(0xFFFF4FA3), ink = c(0xFF111111),
            hot = c(W), motion = "shake", words = 2, tilt = -6f),

        // ---------- luxury and fashion: thin capitals, wide spacing, gold, black and pearl ----------
        TextStyle("lux_gold", "Золото", "Gold", "luxe", font = "lf:cormorantsc", ink = c(0xFFFFF1C1), ink2 = c(0xFFC9A227), shadow = "halo",
            shadowColor = c(0xAA000000), hot = c(W), spacing = 0.2f, motion = "glow", anim = "fade", words = 3),
        TextStyle("lux_vogue", "Обложка журнала", "Magazine cover", "luxe", font = "lf:yesevaone", ink = c(W), shadow = "drop", hot = c(0xFFFF1744),
            spacing = 0.06f, motion = "focus", anim = "fade", words = 2),
        TextStyle("lux_black", "Чёрный бархат", "Black velvet", "luxe", font = "lf:cormorantsc", plate = "band", plateColor = c(0xF0000000),
            ink = c(0xFFF5E6C8), hot = c(0xFFD4AF37), spacing = 0.25f, motion = "unfold", anim = "fade", words = 3),
        TextStyle("lux_pearl", "Жемчуг", "Pearl", "luxe", font = "lf:greatvibes", ink = c(0xFFFFFDF7), shadow = "halo", shadowColor = c(0x99000000),
            hot = c(0xFFF8BBD0), upper = false, motion = "word", anim = "fade", words = 4),
        TextStyle("lux_minimal", "Минимал-люкс", "Minimal luxe", "luxe", font = "lf:inter", ink = c(W), shadow = "drop", hot = c(0xFFD4AF37), spacing = 0.35f,
            motion = "slide", anim = "fade", words = 2),
        TextStyle("lux_champagne", "Шампанское", "Champagne", "luxe", font = "lf:marckscript", plate = "pill", plateColor = c(0xF2F7E7CE), ink = c(0xFF3E2C10),
            hot = c(0xFF9C6B00), upper = false, motion = "word", anim = "fade", words = 4),
        TextStyle("lux_outline", "Тонкий контур", "Fine outline", "luxe", font = "lf:cormorantsc", stroke = 0.05f, strokeColor = c(0xFFFFE9A8), hollow = true,
            shadow = "drop", hot = c(0xFFFFE9A8), spacing = 0.2f, motion = "word", anim = "fade", words = 2),
        TextStyle("lux_rose", "Розовое золото", "Rose gold", "luxe", font = "lf:philosopher", ink = c(0xFFFFE0D6), ink2 = c(0xFFE8A598), shadow = "halo",
            shadowColor = c(0x99000000), hot = c(W), spacing = 0.1f, upper = false, motion = "glow", anim = "fade", words = 3),
        TextStyle("lux_runway", "Подиум", "Runway", "luxe", font = "lf:oswald", plate = "line", plateColor = c(0xF7FFFFFF), ink = c(0xFF111111),
            hot = c(0xFFB8860B), spacing = 0.2f, motion = "", anim = "slide", words = 3),
        TextStyle("lux_emerald", "Изумруд", "Emerald", "luxe", font = "lf:yesevaone", ink = c(0xFFE8F5E9), ink2 = c(0xFF66BB6A), stroke = 0.05f,
            strokeColor = c(0xFF0B2E13), shadow = "glow", shadowColor = c(0x8800C853), hot = c(0xFFFFE9A8), upper = false, motion = "word", anim = "fade", words = 3),

        // ---------- sci-fi and cyber: HUD, holograms, glitches, space ----------
        TextStyle("sf_hud", "Интерфейс HUD", "HUD", "scifi", font = "lf:tektur", plate = "outline", ink = c(0xFF00E5FF), stroke = 0.04f, strokeColor = c(0xFF001A24),
            shadow = "neon", shadowColor = c(0xAA00B8FF), hot = c(W), spacing = 0.1f, motion = "type", words = 3),
        TextStyle("sf_holo", "Голограмма", "Hologram", "scifi", font = "lf:jura", ink = c(0xDDB3F5FF), shadow = "neon", shadowColor = c(0xCC00E5FF),
            hot = c(0xFFFF4FD8), spacing = 0.12f, motion = "glow", anim = "fade", words = 3),
        TextStyle("sf_cyber", "Киберпанк", "Cyberpunk", "scifi", font = "lf:tektur", ink = c(0xFFFFEE00), stroke = 0.06f, strokeColor = c(K), shadow = "glitch",
            shadowColor = c(0xFF00E5FF), hot = c(0xFFFF1744), motion = "shake", words = 2, tilt = -3f),
        TextStyle("sf_space", "Космос", "Outer space", "scifi", font = "lf:exo2", ink = c(W), ink2 = c(0xFF90CAF9), shadow = "halo", shadowColor = c(0xCC000022),
            hot = c(0xFFFFD740), spacing = 0.15f, motion = "slide", anim = "fade", words = 3),
        TextStyle("sf_alert", "Тревога системы", "System alert", "scifi", font = "lf:jetbrainsmono", plate = "band", plateColor = c(0xF2B71C1C), ink = c(W),
            hot = c(0xFFFFEB3B), motion = "type", anim = "none", words = 4),
        TextStyle("sf_android", "Андроид", "Android", "scifi", font = "lf:jura", plate = "box", plateColor = c(0xE6101828), ink = c(0xFFB3E5FC),
            hot = c(0xFF76FF03), upper = false, motion = "word", anim = "fade", words = 5),
        TextStyle("sf_laser", "Лазер", "Laser", "scifi", font = "lf:russoone", ink = c(0xFFFF1744), hollow = true, stroke = 0.07f, strokeColor = c(0xFFFF8A80),
            shadow = "neon", shadowColor = c(0xEEFF1744), hot = c(W), motion = "word", words = 2),
        TextStyle("sf_planet", "Чужая планета", "Alien planet", "scifi", font = "lf:stalinistone", ink = c(0xFFB9F6CA), ink2 = c(0xFF00BFA5), stroke = 0.06f,
            strokeColor = c(0xFF00251A), shadow = "extrude", shadowColor = c(0xFF004D40), hot = c(0xFFFFEB3B), motion = "pop", words = 2),
        TextStyle("sf_ai", "Голос ИИ", "AI voice", "scifi", font = "lf:departuremono", ink = c(W), shadow = "glow", shadowColor = c(0x997C4DFF), hot = c(0xFFB388FF),
            upper = false, motion = "type", anim = "none", words = 5),
        TextStyle("sf_warp", "Варп-прыжок", "Warp jump", "scifi", font = "lf:exo2", ink = c(0xFF84FFFF), stroke = 0.06f, strokeColor = c(0xFF00121A),
            shadow = "long", shadowColor = c(0xCC2962FF), hot = c(W), motion = "slide", anim = "zoom", words = 2, tilt = -4f),

        // ---------- cute and kids: round letters, candy colours, bubbles, stickers ----------
        TextStyle("cute_candy", "Конфетка", "Candy", "cute", font = "lf:rubikbubbles", ink = c(0xFFFF80AB), stroke = 0.08f, strokeColor = c(W), stroke2 = 0.06f,
            stroke2Color = c(0xFF880E4F), hot = c(0xFFFFF59D), motion = "rise", words = 2),
        TextStyle("cute_cloud", "Облачко", "Cloud", "cute", font = "lf:comfortaa", plate = "pill", plateColor = c(0xFAFFFFFF), ink = c(0xFF3949AB),
            hot = c(0xFFE91E63), upper = false, motion = "bounce", words = 3),
        TextStyle("cute_rainbow", "Радуга", "Rainbow", "cute", font = "lf:daysone", ink = c(0xFFFFEB3B), ink2 = c(0xFFFF4081), stroke = 0.09f,
            strokeColor = c(0xFF4A148C), shadow = "drop", hot = c(0xFF00E5FF), motion = "wave", words = 3),
        TextStyle("cute_jelly", "Мармелад", "Jelly", "cute", font = "lf:rubikbubbles", ink = c(0xFF69F0AE), stroke = 0.07f, strokeColor = c(0xFF1B5E20),
            shadow = "extrude", shadowColor = c(0xFF2E7D32), hot = c(0xFFFFEB3B), motion = "pop", words = 2),
        TextStyle("cute_kawaii", "Каваи", "Kawaii", "cute", font = "lf:pacifico", plate = "tag", plateColor = c(0xFFFFC1E3), ink = c(0xFF6A1B4D),
            hot = c(0xFFD500F9), upper = false, motion = "pop", words = 3, tilt = -3f),
        TextStyle("cute_toy", "Игрушка", "Toy", "cute", font = "lf:russoone", ink = c(0xFFFFEB3B), stroke = 0.1f, strokeColor = c(0xFF0D47A1), shadow = "hard",
            shadowColor = c(0xFFE53935), hot = c(W), motion = "bounce", words = 2),
        TextStyle("cute_chalk", "Мелки", "Crayons", "cute", font = "lf:amaticsc", ink = c(W), stroke = 0.06f, strokeColor = c(0xFF263238), shadow = "drop",
            hot = c(0xFFFFEB3B), motion = "word", words = 4),
        TextStyle("cute_milk", "Молочный коктейль", "Milkshake", "cute", font = "lf:comfortaa", ink = c(0xFFFFF3E0), ink2 = c(0xFFFFCCBC), stroke = 0.08f,
            strokeColor = c(0xFF8D6E63), shadow = "drop", hot = c(0xFFFF80AB), upper = false, motion = "bounce", words = 3),
        TextStyle("cute_pixel", "Пиксель-питомец", "Pixel pet", "cute", font = "lf:lumenpixel", plate = "pill", plateColor = c(0xFFFFFFFF), ink = c(0xFF5E35B1),
            hot = c(0xFFFF4081), motion = "bounce", words = 2),
        TextStyle("cute_star", "Звёздочка", "Little star", "cute", font = "lf:daysone", ink = c(0xFFFFF59D), shadow = "neon", shadowColor = c(0xCCFFD600),
            hot = c(W), upper = false, motion = "spin", anim = "fade", words = 3),

        // ---------- fantasy and fairy tale: runes, scrolls, magic glow, enchanted gold ----------
        TextStyle("fan_rune", "Руны", "Runes", "fantasy", font = "lf:triodion", ink = c(0xFF80D8FF), shadow = "neon", shadowColor = c(0xCC2979FF), hot = c(W),
            upper = false, spacing = 0.08f, motion = "glow", anim = "fade", words = 3),
        TextStyle("fan_tale", "Сказка", "Fairy tale", "fantasy", font = "lf:kurale", ink = c(0xFFFFF8E1), stroke = 0.06f, strokeColor = c(0xFF3E2723),
            shadow = "drop", hot = c(0xFFFFB300), upper = false, motion = "word", anim = "fade", words = 5),
        TextStyle("fan_magic", "Магия", "Magic", "fantasy", font = "lf:philosopher", ink = c(0xFFEA80FC), ink2 = c(0xFF7C4DFF), shadow = "neon",
            shadowColor = c(0xCCAA00FF), hot = c(W), upper = false, motion = "wave", anim = "fade", words = 3),
        TextStyle("fan_dragon", "Драконий огонь", "Dragon fire", "fantasy", font = "lf:ruslandisplay", ink = c(0xFFFFEB3B), ink2 = c(0xFFFF3D00), stroke = 0.06f,
            strokeColor = c(0xFF3E0000), shadow = "glow", shadowColor = c(0xCCFF6D00), hot = c(W), upper = false, motion = "shake", words = 2),
        TextStyle("fan_scroll", "Пергамент", "Parchment", "fantasy", font = "lf:kurale", plate = "box", plateColor = c(0xF5EED9B0), ink = c(0xFF3B2410),
            hot = c(0xFF8B0000), upper = false, motion = "type", anim = "fade", words = 5),
        TextStyle("fan_elf", "Эльфийский", "Elvish", "fantasy", font = "lf:greatvibes", ink = c(0xFFE8F5E9), shadow = "glow", shadowColor = c(0xAA69F0AE),
            hot = c(0xFFFFF59D), upper = false, motion = "word", anim = "fade", words = 4),
        TextStyle("fan_quest", "Квест", "Quest", "fantasy", font = "lf:cormorantsc", ink = c(0xFFFFE082), stroke = 0.07f, strokeColor = c(0xFF2E1B00),
            shadow = "extrude", shadowColor = c(0xFF5D4037), hot = c(W), spacing = 0.06f, motion = "flip", words = 3),
        TextStyle("fan_ice", "Ледяное королевство", "Ice kingdom", "fantasy", font = "lf:cormorantsc", ink = c(W), ink2 = c(0xFF81D4FA), stroke = 0.05f,
            strokeColor = c(0xFF01579B), shadow = "neon", shadowColor = c(0xAA40C4FF), hot = c(0xFFE1F5FE), spacing = 0.12f, motion = "glow", anim = "fade", words = 3),
        TextStyle("fan_witch", "Ведьма", "Witch", "fantasy", font = "lf:marckscript", ink = c(0xFFB9F6CA), shadow = "glow", shadowColor = c(0xCC6200EA),
            hot = c(0xFFFFAB00), upper = false, motion = "wave", anim = "fade", words = 4),
        TextStyle("fan_epic", "Эпос", "Epic saga", "fantasy", font = "lf:ruslandisplay", ink = c(0xFFFFF3E0), stroke = 0.07f, strokeColor = c(K), stroke2 = 0.06f,
            stroke2Color = c(0xFFC9A227), hot = c(0xFFFFD54F), upper = false, motion = "stamp", anim = "zoom", words = 2),

        // ---------- Tatar fairy tale: shamail calligraphy, tulips and cartouches, gold, emerald and turquoise ----------
        TextStyle("tat_shamail", "Шамаиль", "Shamail", "tatar", font = "lf:lumenshamail", plate = "ornament", plateColor = c(0xF2063B2E), trim = c(0xFFE8C15A),
            ink = c(0xFFFFF6D6), inkMid = c(0xFFFFD978), ink2 = c(0xFFE0A93A), shadow = "drop", hot = c(W), motion = "word", anim = "fade", words = 3),
        TextStyle("tat_tulip", "Тюльпан", "Tulip", "tatar", font = "lf:lumenshamail", plate = "tulip", trim = c(0xFFFF4F79), ink = c(0xFFFFF1F4),
            inkMid = c(0xFFFF9DB5), ink2 = c(0xFFFF3D6E), stroke = 0.07f, strokeColor = c(0xFF3A0618), shadow = "glow", shadowColor = c(0xCCFF2E63),
            hot = c(0xFF7CFFB2), motion = "unfold", anim = "fade", words = 3),
        TextStyle("tat_zilant", "Зилант", "Zilant dragon", "tatar", font = "lf:lumenshamail", ink = c(0xFFFFF59D), inkMid = c(0xFFFF9800), ink2 = c(0xFFE53935),
            stroke = 0.08f, strokeColor = c(0xFF2A0500), stroke2 = 0.05f, stroke2Color = c(0xFFFFB74D), shadow = "glow", shadowColor = c(0xCCFF6D00),
            hot = c(W), motion = "shake", anim = "zoom", words = 2),
        TextStyle("tat_suanasy", "Су анасы", "Water Mother", "tatar", font = "lf:lumenshamail", ink = c(0xFFE0FFFB), inkMid = c(0xFF4DE8D8), ink2 = c(0xFF1E88E5),
            stroke = 0.05f, strokeColor = c(0xFF00202B), shadow = "neon", shadowColor = c(0xCC00BFD8), hot = c(0xFFFFF3B0), motion = "wave", anim = "fade", words = 3),
        TextStyle("tat_syuyumbike", "Сююмбике", "Suyumbike", "tatar", font = "lf:elmessiri", plate = "ornament", plateColor = c(0xF25A0F1E), trim = c(0xFFF2C879),
            ink = c(0xFFFFF3E0), hot = c(0xFFFFD166), upper = false, motion = "glow", anim = "fade", words = 4),
        TextStyle("tat_kazan", "Казань золотая", "Golden Kazan", "tatar", font = "lf:lumenshamail", ink = c(0xFFFFF8D6), inkMid = c(0xFFF3C64B), ink2 = c(0xFFA86A12),
            stroke = 0.06f, strokeColor = c(0xFF2B1600), shadow = "extrude", shadowColor = c(0xFF5A3200), hot = c(W), motion = "rise", words = 3),
        TextStyle("tat_ekiyat", "Әкият", "Ekiyat tale", "tatar", font = "lf:lumenshamail", plate = "tulip", trim = c(0xFFFFC94D), ink = c(0xFFFFFDF2), stroke = 0.06f,
            strokeColor = c(0xFF123524), shadow = "drop", hot = c(0xFFFFC94D), upper = false, motion = "word", anim = "fade", words = 5),
        TextStyle("tat_sabantuy", "Сабантуй", "Sabantuy", "tatar", font = "lf:oi", ink = c(0xFFFFE94D), inkMid = c(0xFFFF7A3D), ink2 = c(0xFFE91E63), grad = "across",
            stroke = 0.08f, strokeColor = c(0xFF1B1035), shadow = "hard", shadowColor = c(0xFF00A86B), hot = c(W), upper = false, motion = "bounce", words = 2),
        TextStyle("tat_kalfak", "Калфак", "Kalfak pearls", "tatar", font = "lf:rubikgemstones", ink = c(W), inkMid = c(0xFFFFD6F0), ink2 = c(0xFFC79BFF), stroke = 0.05f,
            strokeColor = c(0xFF4A1259), shadow = "glow", shadowColor = c(0xCCB34DFF), hot = c(0xFFFFE08A), motion = "elastic", words = 2),
        TextStyle("tat_ichigi", "Ичиги", "Ichigi mosaic", "tatar", font = "lf:lumenkufi", plate = "ornament", plateColor = c(0xF20B2A5B), trim = c(0xFFFF8A3D),
            ink = c(0xFFFFE9C7), hot = c(0xFF5CF2C0), motion = "slide", anim = "slide", words = 3),

        // ---------- oriental neon: Kufic tubes, night bazaar, crescent light, colours that run across the line ----------
        TextStyle("ori_kufi", "Неоновый куфи", "Neon Kufic", "orient", font = "lf:lumenkufi", ink = c(0xFFEFFFFB), shadow = "neon", shadowColor = c(0xEE00E5C3),
            hot = c(0xFFFFE14D), motion = "flicker", anim = "fade", words = 2),
        TextStyle("ori_night", "1001 ночь", "1001 Nights", "orient", font = "lf:lumenshamail", ink = c(0xFFFFE29A), inkMid = c(0xFFFF7AC6), ink2 = c(0xFF7C5CFF),
            grad = "diag", stroke = 0.05f, strokeColor = c(0xFF14063A), shadow = "neon", shadowColor = c(0xCC8A3DFF), hot = c(W), motion = "wave", anim = "fade", words = 3),
        TextStyle("ori_bazaar", "Ночной базар", "Night bazaar", "orient", font = "lf:lumenkufi", ink = c(0xFFFF4FA3), inkMid = c(0xFFFFB03D), ink2 = c(0xFF2DE2E6),
            grad = "across", stroke = 0.06f, strokeColor = c(0xFF12062B), shadow = "neon", shadowColor = c(0xBBFF2E97), hot = c(W), motion = "pop", words = 3),
        TextStyle("ori_moon", "Полумесяц", "Crescent", "orient", font = "lf:lumenshamail", plate = "tulip", trim = c(0xFFBFD9FF), ink = c(W), inkMid = c(0xFFCFE3FF),
            ink2 = c(0xFF7FA8FF), shadow = "neon", shadowColor = c(0xCC3D7BFF), hot = c(0xFFFFF0A8), motion = "glow", anim = "fade", words = 3),
        TextStyle("ori_genie", "Джинн", "Genie", "orient", font = "lf:lumenshamail", ink = c(0xFF8CFFF2), inkMid = c(0xFF38B6FF), ink2 = c(0xFFB24DFF), stroke = 0.06f,
            strokeColor = c(0xFF07002B), shadow = "neon", shadowColor = c(0xDD5A3DFF), hot = c(0xFFFFE14D), motion = "blur", anim = "zoom", words = 2),
        TextStyle("ori_aurora", "Северное сияние", "Aurora", "orient", font = "lf:lumenshamail", ink = c(0xFF7CFFB2), inkMid = c(0xFF38E1FF), ink2 = c(0xFFC77DFF),
            grad = "across", stroke = 0.05f, strokeColor = c(0xFF03142B), shadow = "glow", shadowColor = c(0xCC00D9A3), hot = c(W), upper = false, motion = "rise",
            anim = "fade", words = 4),
        TextStyle("ori_carpet", "Ковёр-самолёт", "Flying carpet", "orient", font = "lf:lumenkufi", ink = c(0xFFFFD166), ink2 = c(0xFFEF476F), stroke = 0.08f,
            strokeColor = c(0xFF2B0A3D), stroke2 = 0.07f, stroke2Color = c(0xFF06D6A0), hot = c(W), motion = "swing", words = 2),
        TextStyle("ori_lamp", "Волшебная лампа", "Magic lamp", "orient", font = "lf:alice", plate = "tulip", trim = c(0xFFFFB13D), ink = c(0xFFFFFBE0),
            inkMid = c(0xFFFFD54F), ink2 = c(0xFFFF8F00), shadow = "neon", shadowColor = c(0xCCFF8F00), hot = c(0xFFAEFFF0), upper = false, motion = "flicker",
            anim = "fade", words = 3),
        TextStyle("ori_glass", "Витраж", "Stained glass", "orient", font = "lf:lumenkufi", hollow = true, ink = c(0xFF7DF9FF), stroke = 0.06f, strokeColor = c(0xFF7DF9FF),
            shadow = "neon", shadowColor = c(0x5500C2FF), hot = c(0xFFFF5FA2), spacing = 0.06f, motion = "karaoke", words = 3),
        TextStyle("ori_palace", "Дворец Шахерезады", "Scheherazade's palace", "orient", font = "lf:lumenshamail", plate = "ornament", plateColor = c(0xF2170B3B),
            trim = c(0xFF35E0FF), ink = c(0xFFFFC2F2), inkMid = c(0xFFD9A8FF), ink2 = c(0xFF8FE9FF), grad = "across", shadow = "neon", shadowColor = c(0x99B026FF),
            hot = c(0xFFFFF3A0), motion = "zoom", anim = "fade", words = 3)
    )

    private val byId: Map<String, TextStyle> by lazy { (ALL + HeadStyles.ALL).associateBy { it.id } }

    fun of(id: String): TextStyle? = byId[id]

    /** The style a caption block wears ([EBlock.look] "ts:<id>"), if any. */
    fun ofLook(look: String): TextStyle? = if (look.startsWith(LOOK)) of(look.removePrefix(LOOK)) else null

    fun isStyle(look: String): Boolean = ofLook(look) != null

    fun inArea(area: String): List<TextStyle> = ALL.filter { it.area == area }

    fun name(s: TextStyle, ru: Boolean): String = if (ru) s.name else s.nameEn

    fun areaName(id: String, ru: Boolean): String = AREAS.firstOrNull { it.id == id }?.let { if (ru) it.name else it.nameEn } ?: id

    /** Search by the name in both languages, the area and the motion. */
    fun search(q: String): List<TextStyle> {
        val t = q.trim().lowercase()
        if (t.isEmpty()) return ALL
        return ALL.filter { s ->
            listOf(s.name, s.nameEn, s.id, s.motion, areaName(s.area, true), areaName(s.area, false)).any { it.lowercase().contains(t) }
        }
    }

    /** Problems of a style (a test keeps all the built-in ones clean). */
    fun problems(s: TextStyle): List<String> {
        val out = mutableListOf<String>()
        if (s.plate !in PLATES) out += "plate ${s.plate}"
        if (s.shadow !in SHADOWS) out += "shadow ${s.shadow}"
        if (s.motion !in EditCaptions.MOTIONS) out += "motion ${s.motion}"
        if (s.anim !in StudioEdit.ANIMS) out += "anim ${s.anim}"
        if (s.words !in 1..6) out += "words ${s.words}"
        if (s.area !in AREAS.map { it.id }) out += "area ${s.area}"
        if (s.font.isNotEmpty() && s.font !in SchemeStyles.FONTS && s.font.removePrefix("lf:") !in FONT_IDS) out += "font ${s.font}"
        // text on its plate must read (4.5:1); bare text on a video needs an outline, a shadow or a glow
        if (s.plate in listOf("box", "pill", "line", "band", "tag", "ornament")) {
            val surf = SchemeStyles.over(s.plateColor, 0xFF404040.toInt())
            for (i in listOfNotNull(s.ink, s.inkMid, s.ink2)) {
                if (SchemeStyles.contrast(i, surf) < 4.5) out += "contrast ink/plate ${"%.1f".format(SchemeStyles.contrast(i, surf))}"
            }
        } else if (s.stroke <= 0f && s.shadow == "none") out += "bare text without an outline or a shadow"
        if (s.hollow && s.stroke <= 0f) out += "hollow text without an outline"
        if (s.stroke2 > 0f && s.stroke <= 0f) out += "outer outline without the inner one"
        if (s.grad !in GRADS) out += "grad ${s.grad}"
        if (s.inkMid != null && s.ink2 == null) out += "middle colour without a gradient"
        if (s.plate in listOf("ornament", "tulip") && s.trim == 0) out += "ornament without a colour"
        if (s.stroke + s.stroke2 > 0.4f) out += "outlines too thick"
        return out
    }
}
