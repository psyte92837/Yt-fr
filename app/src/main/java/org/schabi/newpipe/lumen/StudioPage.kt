/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import kotlin.math.max

/** A phrase of the voice-over: [say] starts when the page is at [atMs]. */
data class PageCue(val atMs: Long, val say: String)

/** Size of the picture of a page in CSS pixels; [found] = a stage inside the page, false = the whole page. */
data class PageStage(val w: Int, val h: Int, val found: Boolean)

/**
 * "🎓 Lesson" of the Studio: an ordinary HTML5 page (CSS transitions, timers, canvas, SVG) written by any AI becomes a video.
 * The page does not run in real time: [CLOCK] replaces its clock, timers and requestAnimationFrame and holds every CSS and
 * Web animation, so [StudioPageActivity] sets the time of each frame and takes the picture when it is ready. Pure text and
 * time helpers here (StudioPageTest).
 */
object StudioPage {
    /** Bytes of a page file: pictures may be inside it as data. */
    const val MAX_PAGE = 8_000_000
    /** Longer pages are not sent to an AI to be changed. */
    const val MAX_EDIT = 60_000
    const val MIN_MS = 2_000L
    const val MAX_MS = 180_000L
    const val MAX_CUES = 40
    const val MAX_SAY = 400
    /** Silence after a phrase before the next one. */
    const val GAP_MS = 250L
    /** Length choices, seconds. */
    val SECONDS = listOf(15, 30, 45, 60, 90)

    /** Page size the author draws for, CSS pixels. */
    fun design(a: StudioAspect): Pair<Int, Int> = a.size(720)

    const val SYSTEM = "You are a motion designer and a teacher. You write one self-contained HTML5 page that plays as a short educational video. Answer with one ```html code block only."

    /** The task for an AI; [old] and [wish] = change the present page. */
    fun brief(topic: String, aspect: StudioAspect, seconds: Int, voice: Boolean, lang: String, old: String = "", wish: String = ""): String = buildString {
        val (w, h) = design(aspect)
        if (old.isBlank()) append("Сделай обучающий ролик-анимацию на HTML5. Тема: ").append(topic.trim()).append("\n")
        else append("Измени HTML5-ролик (код ниже). Что изменить: ").append(wish.trim()).append("\n")
        append("Язык текста и речи: ").append(lang).append(". Длина: ").append(seconds).append(" с. Кадр: ").append(w).append("×").append(h).append(".\n\n")
        append("Приложение Lumen само прокрутит страницу по кадрам и соберёт MP4. Требования:\n")
        append("• Один файл: полный документ <!DOCTYPE html>, стили и скрипты внутри. Никаких внешних адресов: ни CDN, ни шрифтов, ни картинок по URL. Рисуй CSS, inline SVG, canvas 2D и эмодзи. Без WebGL и <video>.\n")
        append("• Весь ролик внутри <div id=\"stage\"> размером ровно ").append(w).append("×").append(h).append(" px, overflow:hidden, фон непрозрачный. Без кнопок, таймеров и панелей управления.\n")
        append("• В <head>: <meta name=\"lumen-duration\" content=\"").append(seconds).append("\"> — длина в секундах.\n")
        append("• Анимация стартует сама при загрузке и идёт один раз. Можно CSS transition и @keyframes, setTimeout, requestAnimationFrame. Не жди кликов и прокрутки.\n")
        append("• Структура урока: вопрос-крючок → объяснение по шагам → пример → вывод. Новая сцена или заметное движение каждые 3–6 с, старая сцена уходит полностью.\n")
        append("• Наглядность вместо текста: схемы, стрелки, графики, движение по шагам. На экране до 12 слов сразу, шрифт от ").append(if (aspect == StudioAspect.LANDSCAPE) 24 else 30).append(" px, поля от 48 px, ничего не перекрывается и не выходит за кадр.\n")
        if (aspect == StudioAspect.PORTRAIT) append("• Нижние 18% и правые 12% кадра оставь без важного: там кнопки Shorts и TikTok.\n")
        if (voice) append("• Озвучка: добавь <script type=\"application/json\" id=\"lumen-voice\">[{\"at\":0.5,\"say\":\"…\"}]</script>, где at — секунда начала фразы. Около 2 слов на секунду, фразы не накладываются. Сцена появляется вместе со своей фразой; на экране ключевые слова, а не вся фраза.\n")
        append("• Только проверенные факты.\n\nОтвет: один блок ```html без пояснений.")
        if (old.isNotBlank()) append("\n\nНынешний код:\n```html\n").append(old).append("\n```")
    }

    private val FENCE = Regex("```[ \\t]*([A-Za-z0-9]*)[^\\n]*\\n([\\s\\S]*?)```")

    /** The page out of an AI answer: the ```html block, or from <!DOCTYPE to </html>. */
    fun extract(answer: String): String {
        val a = answer.replace("\r\n", "\n").trim()
        val blocks = FENCE.findAll(a).map { it.groupValues[1].lowercase() to it.groupValues[2] }.toList()
        val body = (blocks.firstOrNull { it.first == "html" } ?: blocks.firstOrNull { it.second.contains("<html", true) })?.second ?: a
        val from = Regex("<!doctype html|<html", RegexOption.IGNORE_CASE).find(body)?.range?.first ?: return body.trim()
        val to = body.lastIndexOf("</html>", ignoreCase = true)
        return (if (to > from) body.substring(from, to + 7) else body.substring(from)).trim()
    }

    /** A page rather than some text (and not our own request, which names the same tags). */
    fun looksLikePage(s: String): Boolean {
        if (s.trimStart().startsWith(RelayText.HEAD)) return false
        val p = extract(s)
        return Regex("<html|<body|<style|<svg|<canvas", RegexOption.IGNORE_CASE).containsMatchIn(p) && Regex("</[a-z]+>", RegexOption.IGNORE_CASE).containsMatchIn(p)
    }

    fun title(page: String): String =
        Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE).find(page)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.trim()?.take(80).orEmpty()

    /** What will not work in the video; the page is still allowed. */
    fun problems(page: String): List<String> {
        val out = ArrayList<String>()
        if (Regex("(?:<script[^>]*\\ssrc|<link[^>]*\\shref|<img[^>]*\\ssrc)\\s*=\\s*[\"']?(?:https?:)?//|@import|url\\(\\s*[\"']?(?:https?:)?//", RegexOption.IGNORE_CASE).containsMatchIn(page))
            out += t("страница берёт файлы из сети — в ролик они не попадут", "the page loads files from the network — they will be missing in the video")
        if (Regex("<video|<iframe", RegexOption.IGNORE_CASE).containsMatchIn(page)) out += t("видео и iframe внутри страницы не снимаются", "a video or iframe inside the page is not captured")
        if (Regex("[\"']webgl2?[\"']|three\\.", RegexOption.IGNORE_CASE).containsMatchIn(page)) out += t("WebGL (3D) не снимается", "WebGL (3D) is not captured")
        if (Regex("<html", RegexOption.IGNORE_CASE).containsMatchIn(page) && !page.contains("</html>", true)) out += t("код обрезан: нет </html>", "the code is cut: no </html>")
        return out
    }

    /** Length the page names itself: the lumen-duration meta (seconds) or a constant like DURATION_MS = 9000; 0 = not known. */
    fun durationMs(page: String): Long {
        val meta = Regex("<meta[^>]*name\\s*=\\s*[\"']lumen-duration[\"'][^>]*>", RegexOption.IGNORE_CASE).find(page)?.value
            ?.let { Regex("content\\s*=\\s*[\"']\\s*([\\d.]+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)?.toDoubleOrNull() }
        val ms = if (meta != null) meta * 1000 else {
            val m = Regex("\\b(?:const|let|var)\\s+(?:total|video|full)?_?duration(?:_?(?:ms|sec|seconds|s))?\\s*=\\s*([\\d_.]+)(\\s*\\*\\s*1000)?", RegexOption.IGNORE_CASE).find(page) ?: return 0
            val v = m.groupValues[1].replace("_", "").toDoubleOrNull() ?: return 0
            // 9 = seconds, 9000 = milliseconds
            if (m.groupValues[2].isNotEmpty() || v < 500) v * 1000 else v
        }
        return if (ms <= 0) 0 else ms.toLong().coerceIn(MIN_MS, MAX_MS)
    }

    /** The voice-over written in the page (script #lumen-voice), in order of time. */
    fun cues(page: String): List<PageCue> {
        val m = Regex("<script[^>]*id\\s*=\\s*[\"']lumen-voice[\"'][^>]*>([\\s\\S]*?)</script>", RegexOption.IGNORE_CASE).find(page) ?: return emptyList()
        val arr = runCatching { JSONArray(m.groupValues[1].trim()) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val say = o.optString("say").replace(Regex("\\s+"), " ").trim().take(MAX_SAY)
            val at = o.optDouble("at", 0.0).takeIf { !it.isNaN() } ?: 0.0
            if (say.isEmpty()) null else PageCue((at * 1000).toLong().coerceIn(0, MAX_MS), say)
        }.sortedBy { it.atMs }.take(MAX_CUES)
    }

    /**
     * The page ready for the WebView: no network, the clock of Lumen first, and a viewport of [viewW] CSS pixels scaled to
     * the view ([scale] = density-independent pixels of the view per CSS pixel).
     */
    fun prepare(page: String, viewW: Int, scale: Double): String {
        val clean = page
            .replace(Regex("<meta[^>]*name\\s*=\\s*[\"']?viewport[^>]*>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<meta[^>]*http-equiv[^>]*>", RegexOption.IGNORE_CASE), "")
        val s = String.format(java.util.Locale.US, "%.5f", scale)
        val head = "<meta charset=\"utf-8\"><meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src 'unsafe-inline' 'unsafe-eval'; " +
            "style-src 'unsafe-inline'; img-src data: blob:; font-src data:\">" +
            "<meta name=\"viewport\" content=\"width=$viewW,initial-scale=$s,minimum-scale=$s\"><script>$CLOCK</script>"
        val at = Regex("<head(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE).find(clean) ?: Regex("<html(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE).find(clean)
            ?: Regex("<!doctype[^>]*>", RegexOption.IGNORE_CASE).find(clean)
        val i = at?.range?.last?.plus(1) ?: 0
        return (if (i == 0) "<!DOCTYPE html>" else "") + clean.substring(0, i) + head + clean.substring(i)
    }

    /** Size of the video for a stage: its own proportions, [short] pixels on the short side, both sides even. */
    fun outSize(stageW: Int, stageH: Int, short: Int): Pair<Int, Int> {
        val r = (stageW.toDouble() / max(1, stageH)).coerceIn(0.4, 2.5)
        val s = short / 2 * 2
        return if (r >= 1) Math.round(s * r / 2).toInt() * 2 to s else s to Math.round(s / r / 2).toInt() * 2
    }

    /** A lesson that works without AI. */
    fun sample(): String {
        val a = t("Почему небо голубое?", "Why is the sky blue?")
        val b = t("Солнечный свет — смесь всех цветов", "Sunlight is a mix of all colours")
        val c = t("Воздух рассеивает синий сильнее красного", "Air scatters blue more than red")
        val v = JSONArray()
        listOf(0.3 to a, 3.5 to b, 7.5 to c).forEach { (at, say) -> v.put(org.json.JSONObject().put("at", at).put("say", say)) }
        return SAMPLE.replace("{a}", a).replace("{b}", b).replace("{c}", c).replace("{voice}", v.toString())
    }

    private val SAMPLE = """
<!DOCTYPE html><html><head><meta charset="utf-8"><title>{a}</title><meta name="lumen-duration" content="12">
<style>
#stage{position:relative;width:1280px;height:720px;overflow:hidden;background:linear-gradient(#0b1e4b,#3b82f6);color:#fff;font-family:sans-serif}
h1{position:absolute;left:64px;right:64px;top:56px;margin:0;font-size:60px;opacity:0;transform:translateY(24px);transition:all .7s}
h1.on{opacity:1;transform:none}
.sun{position:absolute;left:90px;top:300px;width:170px;height:170px;border-radius:50%;background:#fde047;animation:glow 2s ease-in-out infinite alternate}
@keyframes glow{from{box-shadow:0 0 30px #fde047}to{box-shadow:0 0 90px #fde047}}
canvas{position:absolute;left:0;top:0}
</style></head><body><div id="stage"><canvas id="c" width="1280" height="720"></canvas><div class="sun"></div>
<h1 id="h1">{a}</h1><h1 id="h2">{b}</h1><h1 id="h3">{c}</h1></div>
<script type="application/json" id="lumen-voice">{voice}</script>
<script>
var H=[1,2,3].map(function(i){return document.getElementById('h'+i)});
function show(k){H.forEach(function(h,i){h.classList.toggle('on',i===k)})}
setTimeout(function(){show(0)},200);setTimeout(function(){show(1)},3300);setTimeout(function(){show(2)},7300);
var x=document.getElementById('c').getContext('2d'),C=['#ef4444','#f97316','#fde047','#22c55e','#38bdf8','#6366f1'],t0=performance.now();
function draw(now){
  var t=(now-t0)/1000;x.clearRect(0,0,1280,720);
  if(t>3.5)C.forEach(function(c,i){var e=Math.min(1,(t-3.5)/1.5);x.strokeStyle=c;x.lineWidth=9;x.beginPath();x.moveTo(270,340+i*18);x.lineTo(270+470*e,340+i*18);x.stroke()});
  if(t>5){x.fillStyle='rgba(255,255,255,.85)';x.beginPath();x.arc(780,385,44*Math.min(1,(t-5)*2),0,7);x.fill()}
  if(t>7.5)for(var k=0;k<44;k++){var red=k%11===0,d=((t-7.5)*0.45+k*0.137)%1,a=k*2.399;x.globalAlpha=1-d;x.fillStyle=red?'#ef4444':'#7dd3fc';x.beginPath();x.arc(780+Math.cos(a)*(50+d*380),385+Math.sin(a)*(50+d*250),9,0,7);x.fill();x.globalAlpha=1}
  requestAnimationFrame(draw)}
requestAnimationFrame(draw);
</script></body></html>
""".trim()

    /**
     * Runs before the scripts of the page. Real timers, frames and clock are taken away; __lumen.to(ms) moves the page
     * forward to ms: due timers in order, one round of requestAnimationFrame, then every animation gets its own time.
     */
    val CLOCK = """
(function(){
var W=window,now=0,BASE=1000,EPOCH=1767225600000,id=1,timers=[],rafs=[],seen=new WeakMap(),err='';
function fail(m){if(!err)err=String(m||'error').slice(0,300)}
W.addEventListener('error',function(e){if(e.message)fail(e.message+(e.lineno?' ('+e.lineno+')':''))});
W.addEventListener('unhandledrejection',function(e){fail(e.reason&&e.reason.message||e.reason)});
function call(f,a){try{if(typeof f==='function')f.apply(W,a||[]);else (0,eval)(String(f))}catch(e){fail(e&&e.message||e)}}
function add(f,ms,a,rep){ms=Math.max(+ms||0,rep?4:0);timers.push({id:id,f:f,at:now+ms,a:a,every:rep?ms:0});return id++}
function drop(k){timers=timers.filter(function(x){return x.id!==k})}
W.setTimeout=function(f,ms){return add(f,ms,[].slice.call(arguments,2),false)};
W.setInterval=function(f,ms){return add(f,ms,[].slice.call(arguments,2),true)};
W.clearTimeout=W.clearInterval=drop;
W.requestAnimationFrame=function(f){rafs.push({id:id,f:f});return id++};
W.cancelAnimationFrame=function(k){rafs=rafs.filter(function(x){return x.id!==k})};
W.requestIdleCallback=function(f){return add(function(){f({didTimeout:false,timeRemaining:function(){return 10}})},1,[],false)};W.cancelIdleCallback=drop;
var RD=Date;
function LD(){var a=[].slice.call(arguments);if(!(this instanceof LD))return new RD(EPOCH+now).toString();return a.length?new (Function.prototype.bind.apply(RD,[null].concat(a)))():new RD(EPOCH+now)}
LD.prototype=RD.prototype;LD.now=function(){return Math.round(EPOCH+now)};LD.parse=RD.parse;LD.UTC=RD.UTC;W.Date=LD;
try{performance.now=function(){return BASE+now}}catch(e){}
var seed=20260101;Math.random=function(){seed=(seed*16807)%2147483647;return (seed-1)/2147483646};
W.alert=W.confirm=W.prompt=W.open=W.print=function(){return null};
W.fetch=function(){return Promise.reject(new Error('no network'))};
var mem={};try{Object.defineProperty(W,'localStorage',{configurable:true,value:{getItem:function(k){return k in mem?mem[k]:null},setItem:function(k,v){mem[k]=String(v)},removeItem:function(k){delete mem[k]},clear:function(){mem={}}}})}catch(e){}
var gc=HTMLCanvasElement.prototype.getContext;
HTMLCanvasElement.prototype.getContext=function(k,o){return k==='2d'?gc.call(this,k,Object.assign({},o||{},{willReadFrequently:true})):gc.call(this,k,o)};
function hold(){
 var list=document.getAnimations?document.getAnimations():[];
 for(var i=0;i<list.length;i++){var a=list[i],s=seen.get(a);
  try{
   if(!s){if(a.playState!=='running'||(a.timeline&&a.timeline!==document.timeline))continue;s={from:now,rate:a.playbackRate||1,done:false};seen.set(a,s);a.pause()}
   if(s.done)continue;
   var at=(now-s.from)*Math.abs(s.rate),end=a.effect?a.effect.getComputedTiming().endTime:0;
   if(end!==Infinity&&at>=end){s.done=true;a.finish()}else a.currentTime=s.rate<0&&end!==Infinity?end-at:at;
  }catch(e){}}
 var svg=document.querySelectorAll('svg');
 for(var j=0;j<svg.length;j++)try{svg[j].pauseAnimations();svg[j].setCurrentTime(now/1000)}catch(e){}
}
function to(ms){
 var guard=0;ms=Math.max(ms,now);
 while(guard++<5000){var n=null;for(var i=0;i<timers.length;i++)if(timers[i].at<=ms&&(!n||timers[i].at<n.at||(timers[i].at===n.at&&timers[i].id<n.id)))n=timers[i];
  if(!n)break;now=Math.max(now,n.at);if(n.every)n.at=now+n.every;else drop(n.id);call(n.f,n.a)}
 now=ms;var r=rafs;rafs=[];for(var k=0;k<r.length;k++)call(r[k].f,[BASE+now]);
 hold();return err?'ERR:'+err:'OK'
}
function size(e){return [e.offsetWidth||e.clientWidth||0,e.offsetHeight||e.clientHeight||0]}
function stage(){
 var named=document.querySelector('#stage,[data-stage],.stage');if(named&&size(named)[0]>=200&&size(named)[1]>=200)return named;
 var all=document.body?document.body.querySelectorAll('*'):[],best=null,area=0,vw=W.innerWidth,known=[16/9,9/16,1,4/3,4/5];
 for(var i=0;i<all.length&&i<4000;i++){var e=all[i],s=size(e);if(s[0]<vw*0.3||s[1]<200||s[0]*s[1]<=area)continue;
  var r=s[0]/s[1];if(!known.some(function(k){return Math.abs(r/k-1)<0.02}))continue;
  var c=getComputedStyle(e);if(c.overflowX==='visible'&&e.tagName!=='CANVAS'&&e.tagName!=='svg')continue;best=e;area=s[0]*s[1]}
 return best}
function measure(){var e=stage(),s=e?size(e):[W.innerWidth,W.innerHeight];return JSON.stringify({w:Math.round(s[0]),h:Math.round(s[1]),found:!!e,err:err})}
function only(){
 var e=stage(),css='html,body{margin:0!important;padding:0!important;overflow:hidden!important}';
 if(e){css+='[data-lumen-off]{display:none!important}[data-lumen-up]{transform:none!important;filter:none!important;backdrop-filter:none!important;perspective:none!important;contain:none!important;will-change:auto!important;overflow:visible!important;opacity:1!important}'+
  '[data-lumen-stage]{position:fixed!important;left:0!important;top:0!important;right:auto!important;bottom:auto!important;width:100vw!important;height:100vh!important;min-width:0!important;min-height:0!important;max-width:none!important;max-height:none!important;margin:0!important;border:0!important;border-radius:0!important;box-shadow:none!important;transform:none!important;zoom:1!important}';
  e.setAttribute('data-lumen-stage','');
  for(var n=e;n&&n!==document.body;n=n.parentElement){var p=n.parentElement;if(!p)break;for(var i=0;i<p.children.length;i++){var c=p.children[i];if(c!==n&&!/^(SCRIPT|STYLE)/.test(c.tagName))c.setAttribute('data-lumen-off','')}if(p!==document.body)p.setAttribute('data-lumen-up','')}}
 var st=document.createElement('style');st.textContent=css;document.head.appendChild(st);W.dispatchEvent(new Event('resize'));return 'OK'}
W.__lumen={to:to,measure:measure,only:only};
})();
""".trim().replace("\n", " ")
}

/**
 * Time of the page inside the video. A phrase that is read longer than the page expected would run into the next one:
 * the page then goes slower between these two phrases, so that the picture still comes with its words.
 */
class PageTime(private val pageMs: Long, cues: List<PageCue>, voiceMs: List<Long>) {
    private val page = ArrayList<Long>()
    private val video = ArrayList<Long>()

    /** Where every phrase starts in the video. */
    val starts: List<Long>
    val totalMs: Long

    init {
        page += 0L
        video += 0L
        val at = cues.map { it.atMs.coerceIn(0, pageMs) }
        val out = ArrayList<Long>()
        at.forEachIndexed { i, a ->
            // the part before the phrase, or the length of the phrase before it
            val need = if (i == 0) 0 else (voiceMs.getOrElse(i - 1) { 0 }).let { if (it > 0) it + StudioPage.GAP_MS else 0 }
            add(a, max(a - page.last(), need))
            out += video.last()
        }
        val last = voiceMs.getOrElse(at.size - 1) { 0 }
        add(pageMs, max(pageMs - page.last(), if (at.isNotEmpty() && last > 0) last + StudioPage.GAP_MS else 0))
        starts = out
        totalMs = video.last()
    }

    private fun add(p: Long, len: Long) {
        video += video.last() + len
        page += p
    }

    /** Time of the page at [ms] of the video. */
    fun pageAt(ms: Long): Double {
        if (ms >= totalMs) return pageMs.toDouble()
        val i = video.indexOfLast { it <= ms }.coerceIn(0, video.size - 2)
        val len = video[i + 1] - video[i]
        return if (len <= 0) page[i + 1].toDouble() else page[i] + (ms - video[i]).toDouble() * (page[i + 1] - page[i]) / len
    }

    /** The phrases put at their places; the length is that of the video. */
    fun mix(voices: List<ShortArray>, rate: Int): ShortArray {
        val out = ShortArray((totalMs * rate / 1000).toInt())
        voices.forEachIndexed { i, v ->
            val from = ((starts.getOrNull(i) ?: return@forEachIndexed) * rate / 1000).toInt()
            for (k in v.indices) {
                if (from + k >= out.size) break
                out[from + k] = (out[from + k] + v[k]).coerceIn(-32768, 32767).toShort()
            }
        }
        return out
    }
}
