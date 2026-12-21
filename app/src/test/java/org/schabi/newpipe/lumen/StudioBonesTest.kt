/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import com.openbone.runtime.OpenBoneInstance
import com.openbone.runtime.data.DocumentLoader
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class StudioBonesTest {
    private val dir = listOf("src/main/assets/lumen_bones", "app/src/main/assets/lumen_bones").map(::File).first { it.isDirectory }
    private fun stage() = JSONObject(File(dir, "stage.json").readText())

    /** The built-in text: Prompts.fill reads the user's own version from the settings, which a unit test does not have. */
    private fun filled(key: String, vars: Map<String, String>): String =
        vars.entries.fold(STUDIO_PROMPTS.getValue(key)) { s, (k, v) -> s.replace("{$k}", v) }

    @Test
    fun planKeepsOnlyTheCatalogue() {
        val p = StudioBones.parse("""Here: {"title":"T","scenes":[
            {"say":" Hello   there ","mood":"FUNNY","do":[{"act":"fly"},{"act":"walk","to":250},"wave",{"act":"walk"}],"set":"mars","cam":"close","star":"light","show":{"icon":"⚡","text":"Go"}},
            {"say":"","do":[]},
            {"say":"Star","star":"fall"},{"say":"Again","star":"fall"},{"say":"Up","star":"light"}]}""")!!
        assertEquals(4, p.scenes.size)
        val s = p.scenes[0]
        assertEquals("Hello there", s.say)
        assertEquals("calm", s.mood)
        assertEquals(listOf(BoneAct("walk", 100), BoneAct("wave")), s.acts)
        assertEquals("", s.set)
        assertEquals(BoneCard("⚡", "Go"), s.card)
        // a star that has not fallen cannot rise, one that lies cannot fall
        assertEquals(listOf("", "fall", "", "light"), p.scenes.map { it.star })
        assertNull(StudioBones.parse("no plan"))
        assertNull(StudioBones.parse("""{"scenes":[{}]}"""))
        assertEquals(p, StudioBones.parse(StudioBones.toJson(p).toString()))
    }

    @Test
    fun oneSceneIsReadFromBothForms() {
        assertEquals("Hi", StudioBones.rewritten("""{"scenes":[{"say":"Hi"}]}""")!!.say)
        assertEquals("Hi", StudioBones.rewritten("""{"say":"Hi"}""")!!.say)
        assertNull(StudioBones.rewritten("{}"))
    }

    @Test
    fun promptsAreFilledCompletely() {
        val plan = filled("studio_bones", StudioBones.vars("stars", 30, "English"))
        assertTrue(plan.contains("stars") && plan.contains("English"))
        val scene = filled("studio_bones_scene", mapOf("n" to "2", "ask" to "jump", "lang" to "English", "plan" to "{}"))
        for (text in listOf(plan, scene)) assertNull("unfilled place in the prompt", Regex("""\{[a-z]+\}""").find(text)?.value)
        for (word in StudioBones.ACTS + StudioBones.MOODS + StudioBones.SETS + StudioBones.CAMS + StudioBones.STARS) {
            assertTrue("$word is not in the prompts", plan.contains(word) && scene.contains(word))
        }
    }

    @Test
    fun trackKeepsTheVoiceAndThePictureTogether() {
        val p = StudioBones.sample(true)
        val rate = 24_000
        val voiced = p.scenes.mapIndexed { i, _ -> if (i == 1) null else ShortArray(rate * 2 + 7) { 1 } to listOf(SWord("a", 0, 900), SWord("b", 1000, 1900)) }
        val tr = BonesTrack.build(p, rate, voiced)
        assertEquals((tr.totalMs * rate / 1000).toInt(), tr.pcm.size)
        assertEquals(p.scenes.size, tr.times.size)
        tr.times.zipWithNext { a, b -> assertEquals(a.endMs, b.startMs) }
        for (t in tr.times) for (w in t.words) assertTrue(tr.words[w].startMs >= t.startMs && tr.words[w].endMs <= t.endMs)
        // the voice of a scene starts with the scene
        for ((i, t) in tr.times.withIndex()) if (voiced[i] != null) assertEquals(1, tr.pcm[(t.startMs * rate / 1000).toInt() + 1].toInt())
    }

    @Test
    fun thinKeepsTheCurve() {
        val v = DoubleArray(300) { kotlin.math.sin(it / 20.0) * 50 }
        val k = StudioBonesRig.thin(v, 1.0)
        assertTrue(k.size < 60)
        for ((a, b) in k.zipWithNext()) for (i in a..b) assertTrue(abs(v[i] - (v[a] + (v[b] - v[a]) * (i - a) / (b - a))) <= 1.0001)
        assertEquals(listOf(0, 99), StudioBonesRig.thin(DoubleArray(100) { 5.0 }, 0.1))
    }

    @Test
    fun everyActionRunsInTheRuntime() {
        val plans = listOf(StudioBones.sample(false), StudioBones.parse("""{"title":"","scenes":[
            {"say":"Привет","mood":"explain","do":["wave"],"set":"dawn"},{"say":"Туда","do":[{"act":"walk","to":45}],"star":"fall"},
            {"say":"Обратно","mood":"think","do":[{"act":"walk","to":0},"jump"],"star":"light"},{"do":["dance"],"mood":"happy"},
            {"say":"Ночь","mood":"sad","set":"night","star":"fall"},{"say":"Выше","mood":"surprise","do":["reach","look"],"star":"light"}]}""")!!)
        for (p in plans) for (portrait in listOf(false, true)) {
            val tr = BonesTrack.build(p, 8000, emptyList())
            val film = StudioBonesRig(stage(), p, tr.times, tr.words, tr.totalMs, portrait).build()
            assertTrue(film.sfx.isNotEmpty())
            val doc = DocumentLoader.load(film.doc.toByteArray())
            val body = OpenBoneInstance(doc, null)
            body.play(StudioBonesRig.ANIM, false)
            var before: Pair<Double, Double>? = null
            repeat((tr.totalMs * 30 / 1000).toInt()) { f ->
                body.advance(1 / 30.0)
                val items = body.drawList()
                assertTrue(items.size > 40)
                for (it in items) for (v in it.vertices) assertTrue("frame $f ${it.slot.data.name}", v.isFinite() && abs(v) < 20_000)
                // the head does not jump: at most 60 px between frames
                val head = items.first { it.slot.data.name == "head" }.vertices
                val c = (head[0] + head[4]) / 2 to (head[1] + head[5]) / 2
                before?.let { b -> assertTrue("frame $f: $b -> $c", abs(b.first - c.first) < 60 && abs(b.second - c.second) < 60) }
                before = c
            }
        }
    }

    @Test
    fun everyPictureOfTheStageIsInTheApp() {
        val images = stage().getJSONArray("images")
        assertTrue(images.length() > 30)
        for (i in 0 until images.length()) {
            val o = images.getJSONObject(i)
            // the painter looks pictures up by id
            assertEquals(o.getString("src"), o.getString("id") + ".webp")
            assertTrue(o.getString("src"), File(dir, o.getString("src")).isFile)
        }
        assertNotNull(stage().getJSONObject("skeleton"))
    }

    // ---- the pack: one file from any AI chat ----

    private val png = ByteArray(40) { if (it == 0) 0x89.toByte() else "xPNG".getOrElse(it) { 'a' }.code.toByte() }

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray = java.io.ByteArrayOutputStream().also { out ->
        java.util.zip.ZipOutputStream(out).use { z ->
            files.forEach { (n, b) ->
                z.putNextEntry(java.util.zip.ZipEntry(n))
                z.write(b)
                z.closeEntry()
            }
        }
    }.toByteArray()

    @Test
    fun packIsReadFromTheTextOfAChat() {
        val b64 = java.util.Base64.getEncoder().encodeToString(png)
        val text = """Готово! ```json
            {"format":"lumen.bones-pack","version":1,"title":"Кот","scenes":[{"say":"Мяу","do":["wave"]}],
            "art":{"head":"<svg viewBox='0 0 250 196'>
              <circle r='9'/></svg>","torso.png":"data:image/png;base64,$b64","wing":"<svg viewBox='0 0 1 1'></svg>","hand":"нет"}}
            ``` Приятного просмотра"""
        val p = StudioBonesPack.read(text.toByteArray())
        assertEquals("Мяу", p.plan!!.scenes.single().say)
        assertEquals(setOf("head", "torso"), p.art.keys)
        assertEquals("svg", p.art["head"]!!.ext)
        assertTrue(png.contentEquals(p.art["torso"]!!.bytes))
        assertEquals(listOf("wing", "hand"), p.skipped)
    }

    @Test
    fun packIsReadFromAZip() {
        val p = StudioBonesPack.read(zip("pack/lumen-bones.json" to """{"scenes":[{"say":"Hi"}]}""".toByteArray(), "pack/art/Head.PNG" to png,
            "__MACOSX/._head.png" to png, "../../torso.png" to png, "readme.pdf" to png))
        assertEquals(1, p.plan!!.scenes.size)
        // only the known name is used, never the path
        assertEquals(setOf("head", "torso"), p.art.keys)
        assertEquals(listOf("readme.pdf"), p.skipped)
        // pictures alone are enough
        assertNull(StudioBonesPack.read(zip("sky.png" to png)).plan)
    }

    @Test
    fun packRefusesWhatIsNotAPicture() {
        for (bad in listOf("<svg><script>x()</script></svg>", "<svg><image href='http://a/b.png'/></svg>", "<!DOCTYPE a [<!ENTITY b 'c'>]><svg>&b;</svg>", "<html><b>no</b></html>")) {
            assertNull(bad, StudioBonesPack.picture(bad))
        }
        assertNotNull(StudioBonesPack.picture("<svg><defs><linearGradient id='a'/></defs><rect fill='url(#a)'/></svg>"))
        assertTrue(runCatching { StudioBonesPack.read("просто текст".toByteArray()) }.isFailure)
        // an archive that unpacks into too much
        val bomb = zip(*(0 until 5).map { "f$it.bin" to ByteArray(9 * 1024 * 1024) }.toTypedArray())
        assertTrue(bomb.size < 200_000 && runCatching { StudioBonesPack.read(bomb) }.isFailure)
    }

    @Test
    fun ownPicturesReplaceTheHeroAndThePlace() {
        val hero = setOf("head", "eye", "m-flat")
        assertEquals("head", StudioBonesPack.pick("head", hero))
        assertEquals("eye", StudioBonesPack.pick("eye-happy", hero))
        assertEquals("m-flat", StudioBonesPack.pick("m-o", hero))
        assertEquals("", StudioBonesPack.pick("scarf", hero))
        assertNull(StudioBonesPack.pick("sky-n", hero))
        val place = setOf("sky", "mid-d")
        assertEquals("sky", StudioBonesPack.pick("sky-n", place))
        assertEquals("mid-d", StudioBonesPack.pick("mid-n", place))
        assertEquals("", StudioBonesPack.pick("far-n", place))
        assertEquals("", StudioBonesPack.pick("moon", place))
        assertNull(StudioBonesPack.pick("ground-n", place))
        assertNull(StudioBonesPack.pick("head", place))
        assertNull(StudioBonesPack.pick("glow", hero + place))
    }

    @Test
    fun packTaskNamesEveryPart() {
        val plan = filled("studio_bones", StudioBones.vars("cats", 20, "English"))
        val full = StudioBonesPack.request(plan, "", "")
        for (p in StudioBonesPack.HERO + StudioBonesPack.SCENE) assertTrue(p.name, full.contains("${p.name} ${p.w}×${p.h}"))
        assertTrue(!StudioBonesPack.request(plan, null, null).contains("SVG"))
        // the table must match the stage: the sizes there are what the runtime draws
        val sizes = HashMap<String, Set<Pair<Int, Int>>>()
        fun walk(v: Any?) {
            when (v) {
                is JSONObject -> {
                    if (v.has("image") && v.has("width")) v.getString("image").let { sizes[it] = sizes[it].orEmpty() + (v.getInt("width") to v.getInt("height")) }
                    v.keys().forEach { walk(v.get(it)) }
                }
                is org.json.JSONArray -> (0 until v.length()).forEach { walk(v.get(it)) }
            }
        }
        walk(stage().getJSONObject("skeleton").get("skins"))
        for (p in StudioBonesPack.HERO) if (p.name != "scarf") assertEquals(p.name, setOf(p.w to p.h), sizes[p.name])
        for (p in StudioBonesPack.SCENE) for (n in listOf("-n", "-d")) assertEquals(p.name + n, setOf(p.w to p.h), sizes[p.name + n])
    }
}
