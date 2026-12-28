/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

/**
 * 100 background tunes for [RetellMusic], 10 in each of 10 moods: written here as chords, patterns and instruments and
 * composed on the phone. The first of a mood has its id. Pure, no Android.
 */
object RetellTunes {
    class Group(val id: String, val ru: String, val en: String)

    val GROUPS = listOf(
        Group("news", "📰 Новостные", "📰 News"),
        Group("energy", "🔥 Энергичные и спорт", "🔥 Energy & sport"),
        Group("inspire", "🌟 Вдохновляющие", "🌟 Inspiring"),
        Group("calm", "🧘 Спокойные", "🧘 Calm"),
        Group("mystery", "🕯 Загадочные", "🕯 Mysterious"),
        Group("drama", "🎭 Драма и кино", "🎭 Drama & film"),
        Group("sad", "🕊 Грустные", "🕊 Sad"),
        Group("fun", "😄 Весёлые", "😄 Funny"),
        Group("tech", "💻 Технологии", "💻 Technology"),
        Group("lounge", "🎧 Лаунж и ретро", "🎧 Lounge & retro")
    )

    val ALL: List<RetellMusic.Mood> = listOf(
        // ---------- news ----------
        RetellMusic.Mood("news", "news", "📰", "Новостная", "News", 112, "57,60,64 53,57,60 55,59,62 52,55,59", "x.xxx.xx", "light", "xxxxxxxx", 0.7f, 0.5f),
        RetellMusic.Mood("news_2", "news", "📡", "Прямой эфир", "Live on air", 118, "50,53,57 58,62,65 53,57,60 60,64,67", "x.xx.xx.", "four", "x.xxx.xx", 0.6f, 0.6f, "piano", "zig", lead = "strings", melody = "0.......2...1..."),
        RetellMusic.Mood("news_3", "news", "🗞", "Утренний выпуск", "Morning edition", 108, "60,64,67 57,60,64 53,57,60 55,59,62", "x.xxx.x.", "clap", "x..x..x.", 0.7f, 0.6f, "marimba", "updown"),
        RetellMusic.Mood("news_4", "news", "⏱", "Тиканье часов", "Ticking clock", 120, "52,55,59 60,64,67 57,60,64 59,63,66", "xxxxxxxx", "shaker", "x...x...", 0.6f, 0.4f, "marimba", "zig"),
        RetellMusic.Mood("news_5", "news", "🌍", "Мировые новости", "World news", 104, "55,58,62 51,55,58 58,62,65 53,57,60", "x.x.x.xx", "half", "xx.xxx.x", 0.9f, 0.5f, "strings", "up", lead = "piano", melody = "0...2.1.3...2..."),
        RetellMusic.Mood("news_6", "news", "🚨", "Срочно в номер", "Breaking", 132, "57,60,64 53,57,60 50,53,57 52,56,59", "xxxxxxxx", "four", "xxxxxxxx", 0.5f, 0.6f, "synth", "down"),
        RetellMusic.Mood("news_7", "news", "📊", "Цифры и факты", "Facts and figures", 110, "50,52,57 59,62,66 55,59,62 57,61,64", "x.x.xxx.", "light", "x.x.x.x.", 0.6f, 0.6f, "pluck", "zig", lead = "bell", melody = "....3.......2..."),
        RetellMusic.Mood("news_8", "news", "🎙", "Из студии", "From the studio", 96, "53,57,60 50,53,57 58,62,65 60,64,67", "x.xx.x.x", "clap", "x..x..x.", 0.6f, 0.5f, "guitar", "updown"),
        RetellMusic.Mood("news_9", "news", "🏛", "Официально", "Official", 92, "60,63,67 56,60,63 51,55,58 58,62,65", "x...x.x.", "march", "x...x...", 1f, 0.4f, "strings", "chord", lead = "organ", melody = "0...1...2...1..."),
        RetellMusic.Mood("news_10", "news", "🌆", "Вечерние новости", "Evening news", 100, "59,62,66 55,59,62 50,54,57 57,61,64", "x..x..x.", "half", "x...x.x.", 0.8f, 0.4f, "piano", "chord", lead = "flute", melody = "2.....1.0......."),
        // ---------- energy ----------
        RetellMusic.Mood("energy", "energy", "🔥", "Энергичная", "Energetic", 126, "57,60,64 60,64,67 55,59,62 53,57,60", "xxxxxxxx", "full", ".x.x.x.x", 0.6f, 0.8f),
        RetellMusic.Mood("energy_2", "energy", "🏋️", "Тренировка", "Workout", 128, "52,55,59 55,59,62 50,54,57 60,64,67", "x.xx.xx.", "four", ".x.x.x.x", 0.4f, 0.7f, "synth", "up"),
        RetellMusic.Mood("energy_3", "energy", "🏁", "Гонка", "Race", 140, "57,60,64 55,59,62 53,57,60 55,59,62", "xxxxxxxx", "break", "xxxxxxxx", 0.4f, 0.8f, "synth", "zig"),
        RetellMusic.Mood("energy_4", "energy", "🥊", "Ринг", "The ring", 96, "50,53,57 58,62,65 55,58,62 57,61,64", "x..x..x.", "trap", "x..x..x.", 0.5f, 0.6f, "organ", "chord", lead = "synth", melody = "0.0.3...2.2.1..."),
        RetellMusic.Mood("energy_5", "energy", "🎸", "Рок-драйв", "Rock drive", 132, "52,59,64 55,62,67 57,64,69 60,67,72", "xxxxxxxx", "rock", "xxxxxxxx", 0.3f, 0.9f, "guitar", "chord"),
        RetellMusic.Mood("energy_6", "energy", "⚽", "Стадион", "Stadium", 124, "60,64,67 55,59,62 57,60,64 53,57,60", "x.x.x.x.", "four", "x.x.x.x.", 0.6f, 0.7f, "piano", "chord", lead = "synth", melody = "4.3.2...4.3.2.1."),
        RetellMusic.Mood("energy_7", "energy", "🚀", "Старт", "Lift-off", 130, "53,57,60 55,59,62 57,60,64 60,64,67", "xxxxxxxx", "full", ".x.x.x.x", 0.6f, 0.9f, "pluck", "up", lead = "synth", melody = "0...1...2...3.4."),
        RetellMusic.Mood("energy_8", "energy", "🥁", "Барабаны", "Drums", 116, "50,53,57 50,53,57 60,64,67 60,64,67", "x..x.xx.", "toms", "x..x..x.", 0.3f, 0.7f, "marimba", "down"),
        RetellMusic.Mood("energy_9", "energy", "🕺", "Танцпол", "Dance floor", 122, "55,58,62 58,62,65 51,55,58 53,57,60", ".x.x.x.x", "four", "x.xxx.xx", 0.4f, 0.7f, "organ", "chord", lead = "chip", melody = "..3...2...3.1..."),
        RetellMusic.Mood("energy_10", "energy", "⚡", "Разряд", "Discharge", 138, "59,62,66 57,61,64 55,59,62 54,57,61", "x.xxx.xx", "break", "x.x.x.x.", 0.4f, 0.6f, "chip", "zig"),
        // ---------- inspire ----------
        RetellMusic.Mood("inspire", "inspire", "🌟", "Вдохновляющая", "Inspiring", 104, "60,64,67 55,59,62 57,60,64 53,57,60", "x.x.x.xx", "light", "x...x...", 1f, 0.6f),
        RetellMusic.Mood("inspire_2", "inspire", "🌅", "Рассвет", "Sunrise", 92, "50,54,57 57,61,64 59,62,66 55,59,62", "x.x.x.x.", "none", "x.......", 1f, 0.5f, "piano", "up", lead = "strings", melody = "2.......4...3..."),
        RetellMusic.Mood("inspire_3", "inspire", "🏔", "Вершина", "Summit", 108, "53,57,60 60,64,67 50,53,57 58,62,65", "x.xxx.xx", "half", "x...x...", 1f, 0.6f, "strings", "updown", lead = "bell", melody = "4.......3......."),
        RetellMusic.Mood("inspire_4", "inspire", "💡", "Идея", "An idea", 112, "55,59,62 50,54,57 52,55,59 60,64,67", "x.xx.x.x", "clap", "x..x..x.", 0.7f, 0.7f, "marimba", "zig"),
        RetellMusic.Mood("inspire_5", "inspire", "🌱", "Новое начало", "New beginning", 96, "60,64,67 55,59,62 53,57,60 55,59,62", "x.xxx.xx", "shaker", "x...x...", 0.7f, 0.6f, "guitar", "updown"),
        RetellMusic.Mood("inspire_6", "inspire", "🏆", "Победа", "Victory", 116, "58,62,65 53,57,60 55,58,62 51,55,58", "x.x.xxx.", "march", "x.x.x.x.", 0.9f, 0.7f, "piano", "chord", lead = "strings", melody = "0...2...3...4..."),
        RetellMusic.Mood("inspire_7", "inspire", "🎈", "Мечта", "A dream", 88, "53,57,60,64 55,59,62 52,55,59 57,60,64", "x...x.x.", "none", "x.......", 1f, 0.4f, "bell", "up", lead = "piano", melody = "2...3...1...2..."),
        RetellMusic.Mood("inspire_8", "inspire", "🛤", "Дорога вперёд", "The road ahead", 120, "57,61,64 52,56,59 54,57,61 50,54,57", "xxxxxxxx", "rock", "x.x.x.x.", 0.6f, 0.6f, "guitar", "zig"),
        RetellMusic.Mood("inspire_9", "inspire", "🤝", "Вместе", "Together", 104, "51,55,58 58,62,65 60,63,67 56,60,63", "x...x...", "clap", "x..x..x.", 0.8f, 0.6f, "organ", "chord", lead = "marimba", melody = "0.2.3.2.0.2.4.2."),
        RetellMusic.Mood("inspire_10", "inspire", "🌈", "Светлый день", "Bright day", 114, "52,56,59 59,63,66 61,64,68 57,61,64", "x.xxx.x.", "light", "x...x...", 0.8f, 0.8f, "pluck", "down", lead = "flute", melody = "4...3.2.3......."),
        // ---------- calm ----------
        RetellMusic.Mood("calm", "calm", "🧘", "Спокойная", "Calm", 76, "60,64,67,71 57,60,64,67 53,57,60,64 55,59,62,65", "x..x..x.", "none", "x.......", 1f, 0.3f),
        RetellMusic.Mood("calm_2", "calm", "🌊", "Волны", "Waves", 66, "50,54,57,61 59,62,66,69 55,59,62,66 57,61,64,67", "x...x...", "none", "x.......", 1f, 0.3f, "piano", "up"),
        RetellMusic.Mood("calm_3", "calm", "☁️", "Облака", "Clouds", 72, "53,57,60,64 52,55,59,62 50,53,57,60 60,64,67,71", "x.....x.", "none", "x.......", 1f, 0.3f, "bell", "zig"),
        RetellMusic.Mood("calm_4", "calm", "🍃", "Лёгкий ветер", "Light breeze", 84, "55,59,62 52,55,59 60,64,67 50,54,57", "x..x..x.", "none", "x...x...", 0.7f, 0.4f, "guitar", "updown", lead = "flute", melody = "2.....3.1......."),
        RetellMusic.Mood("calm_5", "calm", "🍵", "Чай", "Tea", 80, "60,64,67 57,60,64,67 50,53,57,60 55,59,62,65", "x..x.x..", "shaker", "x.......", 0.8f, 0.3f, "marimba", "down", swing = 0.2f),
        RetellMusic.Mood("calm_6", "calm", "🌙", "Ночь", "Night", 62, "57,60,64,67 53,57,60,64 60,64,67,71 55,59,62", "x.....x.", "none", "x.......", 1f, 0.25f, "piano", "chord", lead = "bell", melody = "....2.......1..."),
        RetellMusic.Mood("calm_7", "calm", "📖", "Книга", "A book", 78, "58,62,65 55,58,62 51,55,58 53,57,60", "x.x.x...", "none", "x...x...", 0.8f, 0.35f, "piano", "updown"),
        RetellMusic.Mood("calm_8", "calm", "🌲", "Лес", "Forest", 74, "52,55,59 50,54,57 60,64,67 50,54,57", "x...x...", "none", "x.......", 0.9f, 0.3f, "flute", "zig", lead = "box", melody = "0..2..3.....1..."),
        RetellMusic.Mood("calm_9", "calm", "🕊", "Тишина", "Silence", 60, "60,62,67 53,57,60,64 57,60,64,67 55,60,62", "x.......", "none", "x.......", 1f, 0.3f, "bell", "up"),
        RetellMusic.Mood("calm_10", "calm", "🏡", "Дома", "At home", 88, "57,61,64 54,57,61 50,54,57 52,56,59", "x.x..x.x", "light", "x...x...", 0.6f, 0.35f, "guitar", "zig"),
        // ---------- mystery ----------
        RetellMusic.Mood("mystery", "mystery", "🕯", "Загадочная", "Mysterious", 84, "50,53,57 50,54,57 46,50,53 49,52,55", "x....x..", "none", "x...x...", 1f, 0.35f),
        RetellMusic.Mood("mystery_2", "mystery", "🔍", "Расследование", "Investigation", 92, "50,53,57 55,58,62 57,61,64 50,53,57", "x..xx.x.", "heart", "x...x...", 0.8f, 0.4f, "marimba", "zig"),
        RetellMusic.Mood("mystery_3", "mystery", "🌫", "Туман", "Fog", 70, "52,55,59 51,55,58 52,55,59 53,57,60", "x.......", "none", "x.......", 1f, 0.3f, "strings", "up", lead = "bell", melody = "....3.....2....."),
        RetellMusic.Mood("mystery_4", "mystery", "👣", "Шаги", "Footsteps", 88, "57,60,64 56,59,62 57,60,64 53,57,60", "x...x...", "heart", "x...x...", 0.7f, 0.3f, "pluck", "down"),
        RetellMusic.Mood("mystery_5", "mystery", "🗝", "Тайная дверь", "Secret door", 78, "60,63,67 56,60,63 53,56,60 55,59,62", "x.x.x.x.", "none", "x.......", 0.9f, 0.4f, "box", "zig"),
        RetellMusic.Mood("mystery_6", "mystery", "🌑", "Затмение", "Eclipse", 66, "54,57,61 50,54,57 59,62,66 61,65,68", "x.......", "heart", "x...x...", 1f, 0.3f, "organ", "chord", lead = "flute", melody = "0.....1.0......."),
        RetellMusic.Mood("mystery_7", "mystery", "🧩", "Загадка", "Riddle", 104, "50,53,57 52,56,59 50,53,57 61,64,67", "x.xx.x..", "shaker", "x..x..x.", 0.6f, 0.5f, "marimba", "updown"),
        RetellMusic.Mood("mystery_8", "mystery", "🕸", "Паутина", "Web", 96, "59,62,66 60,64,67 59,62,66 58,61,64", "xxxxxxxx", "none", "x.......", 0.9f, 0.3f, "pluck", "zig"),
        RetellMusic.Mood("mystery_9", "mystery", "🛸", "Неизвестное", "The unknown", 82, "60,62,67 56,60,63 60,62,67 54,58,61", "x...x.x.", "heart", "x.......", 1f, 0.25f, "synth", "up", lead = "bell", melody = "3.......2...4..."),
        RetellMusic.Mood("mystery_10", "mystery", "📼", "Архивная плёнка", "Archive tape", 76, "55,58,62 60,63,67 50,54,57 55,58,62", "x..x....", "none", "x...x...", 0.8f, 0.3f, "piano", "down", swing = 0.2f),
        // ---------- drama ----------
        RetellMusic.Mood("drama", "drama", "🎭", "Драматичная", "Dramatic", 96, "50,53,57 46,50,53 53,57,60 48,52,55", "xxxxxxxx", "light", "xx.xxx.x", 1f, 0.45f),
        RetellMusic.Mood("drama_2", "drama", "⚔️", "Битва", "Battle", 138, "50,53,57 60,64,67 58,62,65 57,61,64", "xxxxxxxx", "toms", "xxxxxxxx", 0.8f, 0.6f, "strings", "zig"),
        RetellMusic.Mood("drama_3", "drama", "🎬", "Трейлер", "Trailer", 84, "60,63,67 56,60,63 51,55,58 55,59,62", "x...x...", "toms", "x...x...", 1f, 0.6f, "strings", "chord", lead = "organ", melody = "0.......2...3..."),
        RetellMusic.Mood("drama_4", "drama", "⏳", "Обратный отсчёт", "Countdown", 120, "52,55,59 60,64,67 50,54,57 59,63,66", "xxxxxxxx", "heart", "x.x.x.x.", 0.9f, 0.4f, "pluck", "up", lead = "strings", melody = "0..............."),
        RetellMusic.Mood("drama_5", "drama", "🌩", "Гроза", "Thunderstorm", 100, "55,58,62 51,55,58 60,63,67 50,54,57", "xx.xxx.x", "toms", "x..x..x.", 0.9f, 0.5f, "piano", "down"),
        RetellMusic.Mood("drama_6", "drama", "🏰", "Эпопея", "Epic", 90, "57,60,64 53,57,60 60,64,67 55,59,62", "x.xx.xx.", "march", "x...x...", 1f, 0.6f, "strings", "updown", lead = "strings", melody = "4...3...2......."),
        RetellMusic.Mood("drama_7", "drama", "🎻", "Струнные", "Strings", 110, "53,56,60 61,65,68 56,60,63 51,55,58", "x.xxx.xx", "none", "x.x.x.x.", 0.8f, 0.5f, "strings", "zig"),
        RetellMusic.Mood("drama_8", "drama", "🔥", "Пепелище", "Ashes", 72, "59,62,66 55,59,62 52,55,59 54,58,61", "x...x.x.", "heart", "x.......", 1f, 0.35f, "piano", "chord"),
        RetellMusic.Mood("drama_9", "drama", "🚓", "Погоня", "Chase", 146, "57,60,64 57,60,64 53,57,60 52,56,59", "x.xxx.xx", "break", "xxxxxxxx", 0.5f, 0.5f, "synth", "down"),
        RetellMusic.Mood("drama_10", "drama", "⚖️", "Приговор", "The verdict", 80, "50,53,57 55,58,62 58,62,65 57,61,64", "x.......", "half", "x...x...", 1f, 0.4f, "organ", "chord", lead = "piano", melody = "3...2...1...0..."),
        // ---------- sad ----------
        RetellMusic.Mood("sad", "sad", "🕊", "Грустная", "Sad", 70, "57,60,64 53,57,60 60,64,67 55,59,62", "x...x.x.", "none", "x.......", 0.9f, 0.25f),
        RetellMusic.Mood("sad_2", "sad", "🌧", "Дождь", "Rain", 74, "50,53,57 58,62,65 53,57,60 60,64,67", "x.x.x.x.", "none", "x.......", 0.8f, 0.3f, "piano", "zig"),
        RetellMusic.Mood("sad_3", "sad", "🍂", "Осень", "Autumn", 78, "52,55,59 60,64,67 55,59,62 50,54,57", "x..x..x.", "none", "x...x...", 0.7f, 0.35f, "guitar", "updown"),
        RetellMusic.Mood("sad_4", "sad", "🕯", "Память", "Memory", 60, "60,63,67 56,60,63 51,55,58 58,62,65", "x.......", "none", "x.......", 1f, 0.25f, "piano", "chord", lead = "strings", melody = "2.......1......."),
        RetellMusic.Mood("sad_5", "sad", "💌", "Письмо", "A letter", 68, "53,57,60 60,64,67 50,53,57 57,60,64", "x...x.x.", "none", "x.......", 0.9f, 0.3f, "box", "up"),
        RetellMusic.Mood("sad_6", "sad", "🚉", "Прощание", "Farewell", 72, "59,62,66 55,59,62 57,61,64 54,57,61", "x...x...", "none", "x.......", 1f, 0.3f, "strings", "down", lead = "piano", melody = "4...3...2...1..."),
        RetellMusic.Mood("sad_7", "sad", "🌨", "Первый снег", "First snow", 66, "57,60,64,67 52,55,59,62 53,57,60,64 60,64,67", "x..x....", "none", "x.......", 1f, 0.3f, "bell", "zig"),
        RetellMusic.Mood("sad_8", "sad", "🎻", "Одинокая скрипка", "Lonely violin", 64, "55,58,62 51,55,58 60,63,67 50,54,57", "x.......", "none", "x.......", 0.8f, 0.3f, "piano", "chord", lead = "strings", melody = "0...2...3.....1."),
        RetellMusic.Mood("sad_9", "sad", "🌌", "Пустота", "Emptiness", 58, "54,57,61 50,54,57 57,61,64 52,56,59", "x.......", "none", "x.......", 1f, 0.2f, "organ", "chord"),
        RetellMusic.Mood("sad_10", "sad", "🚶", "Идти дальше", "Moving on", 84, "60,64,67 52,55,59 57,60,64 53,57,60", "x.xx.x..", "half", "x...x...", 0.8f, 0.35f, "piano", "updown"),
        // ---------- fun ----------
        RetellMusic.Mood("fun", "fun", "😄", "Весёлая", "Funny", 120, "60,64,67 57,60,64 62,65,69 55,59,62", "x.xx.xx.", "full", "x..xx.x.", 0.3f, 0.9f),
        RetellMusic.Mood("fun_2", "fun", "🐒", "Проказы", "Mischief", 116, "60,64,67 53,57,60 55,59,62 60,64,67", "x..x..x.", "clap", "x...x...", 0.2f, 0.7f, "marimba", "zig", swing = 0.25f),
        RetellMusic.Mood("fun_3", "fun", "🎪", "Цирк", "Circus", 132, "53,57,60 60,64,67,70 53,57,60 58,62,65", ".x.x.x.x", "march", "x...x...", 0.2f, 0.8f, "organ", "chord", lead = "flute", melody = "4.3.2.3.4.3.1..."),
        RetellMusic.Mood("fun_4", "fun", "🐱", "Кот крадётся", "Sneaky cat", 100, "50,53,57 57,61,64,67 50,53,57 55,58,62", "x...x.x.", "none", "x.x.x.x.", 0.3f, 0.5f, "pluck", "down", lead = "marimba", melody = "0.1.2.....2.1...", swing = 0.3f),
        RetellMusic.Mood("fun_5", "fun", "🍭", "Леденец", "Lollipop", 124, "55,59,62 52,55,59 60,64,67 50,54,57", "xxxxxxxx", "clap", "x..x..x.", 0.3f, 0.7f, "box", "updown"),
        RetellMusic.Mood("fun_6", "fun", "🎉", "Вечеринка", "Party", 128, "57,61,64 50,54,57 52,56,59 50,54,57", ".x.x.x.x", "four", "x.xxx.xx", 0.4f, 0.8f, "piano", "chord", lead = "chip", melody = "0.2.3.2.4...3..."),
        RetellMusic.Mood("fun_7", "fun", "🤠", "Ковбой", "Cowboy", 120, "55,59,62 60,64,67 50,54,57 55,59,62", "x.xxx.xx", "shaker", "x...x...", 0.2f, 0.7f, "guitar", "zig", swing = 0.2f),
        RetellMusic.Mood("fun_8", "fun", "🪕", "На крыльце", "On the porch", 136, "50,54,57 55,59,62 57,61,64 50,54,57", "xxxxxxxx", "clap", "x...x...", 0.2f, 0.9f, "guitar", "updown"),
        RetellMusic.Mood("fun_9", "fun", "🐧", "Вразвалочку", "Waddle", 92, "58,62,65 51,55,58 53,57,60 58,62,65", "x.x.x.x.", "half", "x...x...", 0.3f, 0.6f, "marimba", "down", swing = 0.33f),
        RetellMusic.Mood("fun_10", "fun", "🎠", "Карусель", "Merry-go-round", 112, "51,55,58 60,63,67 56,60,63 58,62,65", "x.xx.xx.", "light", "x..x..x.", 0.5f, 0.6f, "box", "up"),
        // ---------- tech ----------
        RetellMusic.Mood("tech", "tech", "🔬", "Технологичная", "Technological", 108, "57,60,64,71 53,57,60,67 60,64,67,71 55,59,62,69", "x.xx.xxx", "light", "x..x..x.", 0.8f, 0.5f),
        RetellMusic.Mood("tech_2", "tech", "💻", "Код", "Code", 110, "57,60,64 52,55,59 53,57,60 55,59,62", "xxxxxxxx", "four", "x...x...", 0.6f, 0.5f, "pluck", "updown"),
        RetellMusic.Mood("tech_3", "tech", "🤖", "Робот", "Robot", 118, "50,53,57 50,53,57 53,57,60 55,59,62", "x.xx.x.x", "clap", "x.xxx.xx", 0.4f, 0.4f, "chip", "zig"),
        RetellMusic.Mood("tech_4", "tech", "🛰", "Орбита", "Orbit", 94, "60,64,67,71 52,55,59,62 57,60,64,67 53,57,60,64", "x..x..x.", "half", "x.......", 1f, 0.5f, "bell", "up"),
        RetellMusic.Mood("tech_5", "tech", "🧬", "Лаборатория", "Laboratory", 106, "52,55,59 59,62,66 60,64,67 50,54,57", "xxxxxxxx", "light", "x..x..x.", 0.7f, 0.5f, "marimba", "zig"),
        RetellMusic.Mood("tech_6", "tech", "🌃", "Киберпанк", "Cyberpunk", 100, "53,56,60 61,65,68 51,55,58 60,63,67", "xxxxxxxx", "trap", "xxxxxxxx", 0.7f, 0.5f, "synth", "down"),
        RetellMusic.Mood("tech_7", "tech", "📱", "Новый гаджет", "New gadget", 122, "60,64,67 52,55,59 53,57,60 55,59,62", "x.xxx.x.", "four", ".x.x.x.x", 0.5f, 0.8f, "marimba", "up", lead = "bell", melody = "3.......2......."),
        RetellMusic.Mood("tech_8", "tech", "🔋", "Заряд", "Charge", 128, "55,58,62 53,57,60 51,55,58 53,57,60", "x.x.x.xx", "full", ".x.x.x.x", 0.5f, 0.6f, "synth", "up"),
        RetellMusic.Mood("tech_9", "tech", "🧠", "Нейросеть", "Neural net", 90, "59,62,66,69 55,59,62,66 50,54,57,61 57,61,64", "x.xx.xx.", "trap", "x..x..x.", 0.9f, 0.4f, "pluck", "zig"),
        RetellMusic.Mood("tech_10", "tech", "🌐", "Сеть", "Network", 114, "54,57,61 57,61,64 52,56,59 50,54,57", "x.xxx.xx", "clap", "x...x.x.", 0.7f, 0.5f, "piano", "zig", lead = "synth", melody = "0.......1...2..."),
        // ---------- lounge ----------
        RetellMusic.Mood("lounge", "lounge", "🛋", "Лаунж", "Lounge", 88, "62,65,69,72 55,59,62,65 60,64,67,71 57,60,64,67", "x..x.x..", "lofi", "x..x..x.", 0.8f, 0.35f),
        RetellMusic.Mood("lounge_2", "lounge", "☕", "Лофай", "Lo-fi", 82, "53,57,60,64 52,55,59,62 50,53,57,60 60,64,67,71", "x..x..x.", "lofi", "x..x..x.", 0.6f, 0.3f, "piano", "chord", lead = "bell", melody = "....3.....2.....", swing = 0.25f),
        RetellMusic.Mood("lounge_3", "lounge", "🎷", "Джаз-кафе", "Jazz café", 96, "50,53,57,60 55,59,62,65 60,64,67,71 57,60,64,67", "x.x..x.x", "shaker", "x.x.x.x.", 0.4f, 0.4f, "guitar", "chord", lead = "piano", melody = "3.2.1...2.3.4...", swing = 0.33f),
        RetellMusic.Mood("lounge_4", "lounge", "🌴", "Пляж", "Beach", 100, "60,64,67 57,60,64 53,57,60 55,59,62", ".x.x.x.x", "light", "x..x..x.", 0.4f, 0.6f, "guitar", "chord", lead = "marimba", melody = "0..2..3...2.1..."),
        RetellMusic.Mood("lounge_5", "lounge", "📻", "Старое радио", "Old radio", 108, "55,59,62 52,55,59 57,60,64 50,54,57,60", "x..x..x.", "clap", "x.x.x.x.", 0.3f, 0.5f, "organ", "chord", swing = 0.3f),
        RetellMusic.Mood("lounge_6", "lounge", "🕹", "8 бит", "8-bit", 126, "60,64,67 55,59,62 57,60,64 53,57,60", "xxxxxxxx", "four", "x.x.x.x.", 0.2f, 0.5f, "chip", "up"),
        RetellMusic.Mood("lounge_7", "lounge", "🌇", "Синтвейв", "Synthwave", 104, "57,60,64 53,57,60 60,64,67 55,59,62", "x.xx.xx.", "rock", "xxxxxxxx", 1f, 0.5f, "synth", "updown"),
        RetellMusic.Mood("lounge_8", "lounge", "🍸", "Коктейль", "Cocktail", 90, "51,55,58,62 60,63,67,70 53,56,60,63 58,62,65,68", "x.xx..x.", "lofi", "x..x..x.", 0.5f, 0.4f, "piano", "zig", swing = 0.2f),
        RetellMusic.Mood("lounge_9", "lounge", "🚗", "Ночная трасса", "Night drive", 98, "52,55,59,62 57,60,64,67 60,64,67,71 50,54,57", "x.xxx.xx", "half", "xxxxxxxx", 0.9f, 0.4f, "pluck", "zig"),
        RetellMusic.Mood("lounge_10", "lounge", "💿", "Диско", "Disco", 118, "57,60,64,67 50,53,57,60 55,59,62 60,64,67", ".x.x.x.x", "four", "x.xxx.xx", 0.5f, 0.7f, "guitar", "chord", lead = "strings", melody = "0.......3...2...")
    )

    fun inGroup(id: String): List<RetellMusic.Mood> = ALL.filter { it.group == id }

    /** The instrument that plays the tune, for the list and the search. */
    fun sound(m: RetellMusic.Mood, ru: Boolean): String = listOf(m.inst, m.lead).filter { it.isNotEmpty() }.distinct().joinToString(" + ") { k ->
        NAMES[k]?.let { if (ru) it.first else it.second } ?: k
    }

    private val NAMES = mapOf(
        "pluck" to ("щипковые" to "plucks"), "piano" to ("пианино" to "piano"), "guitar" to ("гитара" to "guitar"), "marimba" to ("маримба" to "marimba"),
        "bell" to ("колокольчики" to "bells"), "box" to ("музыкальная шкатулка" to "music box"), "organ" to ("орган" to "organ"), "synth" to ("синтезатор" to "synth"),
        "strings" to ("струнные" to "strings"), "flute" to ("флейта" to "flute"), "chip" to ("8-битный звук" to "8-bit sound")
    )

    fun search(q: String): List<RetellMusic.Mood> {
        val words = q.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return ALL.filter { m ->
            val g = GROUPS.first { it.id == m.group }
            "${m.ru} ${m.en} ${g.ru} ${g.en} ${sound(m, true)} ${sound(m, false)}".lowercase().let { x -> words.all { it in x } }
        }
    }
}
