/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.json.JSONArray
import org.json.JSONObject

/**
 * HTML5 videos (protocol lumen.html v1): a whole HTML page with an animation — written by Gemini or any other AI —
 * becomes a video with a voice-over. The page runs without network on a virtual clock ([PRELUDE]), so its own
 * requestAnimationFrame, timers and CSS animations advance exactly one video frame at a time.
 * Pure logic, unit-tested in HtmlShowTest; the WebView is [HtmlHost], the screen — [HtmlActivity].
 */
object HtmlShow {
    const val MAX_HTML = 600_000

    // ---------- the number of a frame ----------

    /** Height in pixels of the strip under the picture where the page paints the number of the frame ([HtmlCam] reads it). */
    const val STRIP = 16
    /** Black and white cells of the strip: a white and a black one, 14 bits, then the same bits inverted, a black and a white one. */
    const val CELLS = 32
    const val MARKS = 0x3FFF

    /** Part of the picture (percent) that differs between two small prints of it. Pure, tested. */
    fun moved(a: IntArray, b: IntArray): Int = if (a.isEmpty() || a.size != b.size) 0 else {
        val n = a.indices.count { kotlin.math.abs(a[it] - b[it]) > 6 }
        if (n == 0) 0 else maxOf(1, n * 100 / a.size)
    }

    /** The number in the brightness of the [cells], -1 — there is none. Pure, tested. */
    fun marker(cells: IntArray): Int {
        fun on(i: Int) = cells[i] > 127
        if (cells.size < CELLS || !on(0) || on(1) || on(30) || !on(31)) return -1
        var n = 0
        for (i in 0 until 14) {
            if (on(2 + i) == on(16 + i)) return -1
            if (on(2 + i)) n = n or (1 shl i)
        }
        return n
    }
    /** Spoken words per second of a brisk Shorts voice-over. */
    const val WORDS_PER_SEC = 2.4

    val PROTOCOL = """
lumen.html v1 — анимированный ролик одним файлом HTML5. Приложение Lumen прогоняет страницу кадр за кадром, накладывает озвучку и сохраняет MP4.
• Один самодостаточный файл: весь CSS и JS внутри. Никакой сети: без CDN, внешних шрифтов, картинок по URL и библиотек. Графика — inline SVG, CSS или canvas 2D (не WebGL). Шрифты системные, эмодзи можно.
• Сцена — один элемент с атрибутом data-lumen-stage и нужными пропорциями; удобнее всего <svg data-lumen-stage viewBox="0 0 {w} {h}">. Без рамки телефона, без кнопок, плееров и подписей вне сцены.
• Паспорт ролика обязателен, внутри <head>:
<script type="application/json" id="lumen">{"title":"…","live":true,"duration":30,"heroes":[{"name":"…","look":"…","role":"…"}],"scenes":[{"id":"hook","start":0,"end":4,"say":"Текст диктора для этой сцены"}]}</script>
  duration, start и end — в секундах; сцены идут подряд без дыр; say — ровно то, что произносит диктор (числа и сокращения так, как их читают вслух, без эмодзи и ремарок).
• Тайминг: Lumen озвучит say и передаст настоящие времена в window.LUMEN = {duration, scenes:[{id,start,end,text}], words:[{w,s,e}]}. Бери их так: const show = JSON.parse(document.getElementById('lumen').textContent); const scenes = (window.LUMEN || show).scenes; const duration = (window.LUMEN || show).duration. Всё движение считай от start и end сцен, а не от вписанных чисел: сцена может стать длиннее или короче. "live":true означает, что страница так и делает.
• Кадр — чистая функция времени: function render(t) рисует момент t (секунды); requestAnimationFrame только вызывает её. Без накопления состояния (никаких x += speed). После duration держи последний кадр.
• Запуск — сам при загрузке: render(0) сразу, дальше по requestAnimationFrame. Без заставки «Tap to Play», кнопок Play/пауза, таймлайна и HUD; не жди клика, звука или скролла, не проверяй prefers-reduced-motion. Звук не нужен: озвучку делает Lumen.
• Сцена заполняет окно: html, body {margin:0; height:100%; overflow:hidden; background — цвет фона сцены}, сцена width:100vw; height:100vh (у svg — preserveAspectRatio="xMidYMid meet"). Под canvas ставь размер {w}×{h} и масштабируй CSS.
• Герои постоянно живут: дышат, моргают, жестикулируют, ходят, берут предметы, реагируют друг на друга и на графику. В каждой сцене — действие и взаимодействие, а не стоящие фигуры. Каждые 2–3 секунды в кадре что-то меняется.
• В вертикальном кадре не ставь важное в нижних 18% и правых 12% (там кнопки Shorts). Текст крупный: от 48 единиц при ширине 1080. Надписи не повторяют речь дословно — только ключевые слова и цифры. Субтитры не рисуй.
• Структура и удержание: крючок в первые 2 секунды (неожиданный факт, ставка или вопрос) и обещание, ради чего досмотреть; 3–6 сцен с одной мыслью в каждой; видимый прогресс (номер, шкала, счёт на экране); каждые 2–3 секунды — поворот, реакция или смена плана; ответ на вопрос начала — в конце; финал возвращает деталь первой сцены с новым смыслом или задаёт зрителю вопрос.
• Текст диктора: на «ты» и в настоящем времени; реплики героев короткие, как удар, у каждого своя манера речи; подтекст вместо объяснений.
• Перед ответом проверь сам: паспорт читается JSON.parse; сцены от 0 до duration без дыр; ничего не грузится из сети (src, href, url() и @import на http — нельзя; xmlns у svg можно); без нажатий страница двигается с первой секунды; в консоли нет ошибок.
• Ответ: только полный код страницы от <!DOCTYPE html> до </html> одним блоком ```html, без сокращений и «остальное без изменений».
""".trim()

    // ---------- the page ----------

    /** Runs first in the page: virtual clock for timers, frames, dates and CSS animations; no network, no controls. */
    val PRELUDE = """
(function(){
var W=window,D=document,vt=0,seq=1,timers=[],rafs=[],base=1767225600000,seed=1,seen=new WeakMap();
W.__lvErr='';
var real=W.performance.now.bind(W.performance),spent=0,steps=0,strip=null,cells=[],mark=0,again=0,talk=[],ticks=0;
var SH=16/(W.devicePixelRatio||1);
function ih(){return D.documentElement.clientHeight-SH}
try{Object.defineProperty(W,'innerHeight',{get:function(){return Math.round(ih())},configurable:true})}catch(e){}
function fail(e){if(!W.__lvErr)W.__lvErr=String(e&&e.message||e||'error')}
W.addEventListener('error',function(e){fail((e.message||'error')+(e.lineno?' ('+e.lineno+')':''))});
W.addEventListener('unhandledrejection',function(e){fail(e.reason)});
var RD=Date;
function VD(){if(!new.target)return new RD(base+vt).toString();return arguments.length?new (Function.prototype.bind.apply(RD,[null].concat([].slice.call(arguments))))():new RD(base+vt)}
VD.prototype=RD.prototype;VD.now=function(){return Math.round(base+vt)};VD.parse=RD.parse;VD.UTC=RD.UTC;W.Date=VD;
try{Object.defineProperty(W.performance,'now',{value:function(){return vt},configurable:true})}catch(e){}
try{Object.defineProperty(D.timeline,'currentTime',{get:function(){return vt},configurable:true})}catch(e){}
Math.random=function(){seed=(seed*16807)%2147483647;return (seed-1)/2147483646};
function add(f,ms,a,every){var id=seq++;timers.push({id:id,at:vt+Math.max(1,+ms||0),f:f,a:a,every:every?Math.max(4,+ms||0):0});return id}
function drop(id){timers=timers.filter(function(x){return x.id!==id})}
W.setTimeout=function(f,ms){return add(f,ms,[].slice.call(arguments,2),false)};
W.setInterval=function(f,ms){return add(f,ms,[].slice.call(arguments,2),true)};
W.clearTimeout=W.clearInterval=drop;
W.requestAnimationFrame=function(f){var id=seq++;rafs.push({id:id,f:f});return id};
W.cancelAnimationFrame=function(id){rafs=rafs.filter(function(x){return x.id!==id})};
W.requestIdleCallback=function(f){return add(function(){f({didTimeout:false,timeRemaining:function(){return 10}})},1,[],false)};
W.cancelIdleCallback=drop;
W.alert=function(){};W.confirm=function(){return true};W.prompt=function(){return null};
function box(){var m={};return{getItem:function(k){return k in m?m[k]:null},setItem:function(k,v){m[k]=String(v)},removeItem:function(k){delete m[k]},clear:function(){m={}},key:function(i){return Object.keys(m)[i]||null},get length(){return Object.keys(m).length}}}
try{Object.defineProperty((W.BaseAudioContext||W.AudioContext).prototype,'currentTime',{get:function(){return vt/1000},configurable:true})}catch(e){}
try{Object.defineProperty(D,'hidden',{value:false,configurable:true});Object.defineProperty(D,'visibilityState',{value:'visible',configurable:true})}catch(e){}
var mm=W.matchMedia&&W.matchMedia.bind(W);if(mm)W.matchMedia=function(q){return /reduced-motion/.test(q)?mm(/no-preference/.test(q)?'all':'not all'):mm(q)};
(function(){var end=0,S={speaking:false,pending:false,paused:false,onvoiceschanged:null,getVoices:function(){return []},pause:function(){},resume:function(){},cancel:function(){end=vt},addEventListener:function(){},removeEventListener:function(){},
 speak:function(u){var n=String(u&&u.text||'').split(/\s+/).length*420+200,a=Math.max(vt,end);end=a+n;function ev(k,d){add(function(){try{if(u['on'+k])u['on'+k]({type:k,utterance:u});if(u.dispatchEvent)u.dispatchEvent(new Event(k))}catch(e){fail(e)}},d,[],false)}ev('start',a-vt);ev('end',end-vt)}};
 try{Object.defineProperty(W,'speechSynthesis',{value:S,configurable:true})}catch(e){}
 if(!W.SpeechSynthesisUtterance)W.SpeechSynthesisUtterance=function(t){this.text=t||''}})();
['log','info','warn','error'].forEach(function(k){var o=console[k];console[k]=function(){if(talk.length<30)talk.push(k+': '+[].map.call(arguments,String).join(' ').slice(0,200));try{o.apply(console,arguments)}catch(e){}}});
['localStorage','sessionStorage'].forEach(function(n){try{Object.defineProperty(W,n,{value:box(),configurable:true})}catch(e){}});
if(W.HTMLMediaElement)HTMLMediaElement.prototype.play=function(){return Promise.resolve()};
var heard=new WeakMap(),tapped=[];
function note(e,k){try{if(e instanceof Element&&/^(click|pointerdown|pointerup|mousedown|mouseup|touchstart|touchend)$/.test(k)){var h=heard.get(e);if(!h){h={};heard.set(e,h);if(tapped.length<500)tapped.push(e)}h[k]=1}}catch(x){}}
(function(){var o=EventTarget.prototype.addEventListener;EventTarget.prototype.addEventListener=function(k){note(this,k);return o.apply(this,arguments)};
 try{var c=Object.getOwnPropertyDescriptor(HTMLElement.prototype,'onclick');Object.defineProperty(HTMLElement.prototype,'onclick',{get:c.get,set:function(f){note(this,'click');c.set.call(this,f)},configurable:true,enumerable:c.enumerable})}catch(x){}})();
function call(f,a){try{if(typeof f==='function')f.apply(W,a||[])}catch(e){fail(e)}}
function anims(){
 var l=[];try{l=D.getAnimations?D.getAnimations():[]}catch(e){}
 l.forEach(function(a){try{
  var r=seen.get(a);
  if(!r||(r.off&&a.playState==='running')){
   if(a.playState==='paused'){seen.set(a,{off:true});return}
   r={born:vt};seen.set(a,r)}
  if(r.off||r.done)return;
  var cur=(vt-r.born)*(a.playbackRate||1),end=a.effect?a.effect.getComputedTiming().endTime:Infinity;
  if(isFinite(end)&&cur>=end){r.done=true;a.finish()}else{a.pause();a.currentTime=cur}
 }catch(e){}});
 [].forEach.call(D.querySelectorAll('svg'),function(s){try{if(!s.ownerSVGElement&&s.pauseAnimations){s.pauseAnimations();s.setCurrentTime(vt/1000)}}catch(e){}});
}
function step(to){
 var guard=0,t0=real();
 while(guard++<5000){
  var n=null;timers.forEach(function(x){if(x.at<=to&&(!n||x.at<n.at||(x.at===n.at&&x.id<n.id)))n=x});
  if(!n)break;
  vt=Math.max(vt,n.at);
  if(n.every)n.at+=n.every;else drop(n.id);
  call(n.f,n.a);
 }
 vt=Math.max(vt,to);
 var q=rafs;rafs=[];q.forEach(function(x){ticks++;call(x.f,[vt])});
 anims();
 spent+=real()-t0;steps++;
 return W.__lvErr?'ERR:'+W.__lvErr:'OK';
}
function css(e,o){for(var k in o)e.style.setProperty(k,o[k],'important')}
function area(e){var r=e.getBoundingClientRect();return r.width*r.height}
function part(e){return !/^(SCRIPT|STYLE|LINK|META|TITLE|BR|TEMPLATE)$/.test(e.tagName)}
function name(e){return e?e.tagName.toLowerCase()+(e.id?'#'+e.id:'')+(typeof e.className==='string'&&e.className?'.'+e.className.trim().split(/\s+/).slice(0,2).join('.'):''):'-'}
function buttons(r){return [].slice.call(r.querySelectorAll('button,input,select,[role=button]'))}
function art(e){return e.tagName==='CANVAS'||e.tagName==='svg'||[].some.call(e.querySelectorAll('canvas,svg'),function(x){return area(x)>4096})}
var tale={stage:'-',crop:'-',layers:0,hidden:[],clicked:''};
var GO=/▶|►|⏵|старт|пуск|играть|начать|запус|смотреть|воспроизв|нажми|коснит|\b(play|start|begin|watch|launch|tap)\b/i,
 NO=/⏸|пауз|рестарт|сначала|заново|повтор|стоп|\b(restart|replay|stop|pause|again)\b/i,
 GOID=/(^|[^a-z])(start|play|splash|intro|launch|begin|gate|poster|cover)([^a-z]|$)/i,NOID=/(^|[^a-z])(replay|restart|pause|stop|end|speed|rate)([^a-z]|$)/i;
function begin(){
 var l=[].slice.call(D.querySelectorAll('button,[role=button],[onclick]')),va=W.innerWidth*ih(),best=null,bs=0;
 tapped.forEach(function(e){if(e.isConnected&&e!==D.body&&e!==D.documentElement&&l.indexOf(e)<0)l.push(e)});
 l.forEach(function(e){
  var a=area(e),cs=getComputedStyle(e);
  if(!a||cs.visibility==='hidden'||(e.tagName==='A'&&e.hasAttribute('href'))||/^(SELECT|TEXTAREA)$/.test(e.tagName)||(e.tagName==='INPUT'&&!/^(button|submit|image)$/.test(e.type)))return;
  for(var o=1,u=e;u&&u.nodeType===1;u=u.parentElement)o*=+getComputedStyle(u).opacity;
  if(o<0.05)return;
  var t=(e.textContent||'').trim().replace(/\s+/g,' '),lab=((e.title||'')+' '+(e.getAttribute('aria-label')||'')).trim(),
   id=((e.id||'')+' '+(typeof e.className==='string'?e.className:'')).replace(/([a-z])([A-Z])/g,'$1 $2'),s=0;
  if(t.length<160&&GO.test(t))s+=4;
  if(GO.test(lab))s+=2;
  if(GOID.test(id))s+=2;
  if(!s)return;
  if(NO.test(t)||NO.test(lab)||NOID.test(id)){if(/⏸/.test(t)||!GO.test(t+' '+lab))return;s-=3}
  if(a>va*0.15)s+=1;
  if(s>bs){bs=s;best=e}});
 best=D.querySelector('[data-lumen-start]')||best;
 if(best){tale.clicked=name(best)+' «'+(best.textContent||'').trim().replace(/\s+/g,' ').slice(0,30)+'»';try{press(best)}catch(e){fail(e)}}
}
function press(e){
 var h=heard.get(e)||{},r=e.getBoundingClientRect(),o={bubbles:true,cancelable:true,composed:true,view:W,button:0,buttons:1,clientX:r.left+r.width/2,clientY:r.top+r.height/2,pointerId:1,isPrimary:true,pointerType:'touch'};
 if(!h.click&&e.tagName!=='BUTTON'&&!e.hasAttribute('onclick')){
  var P=W.PointerEvent||MouseEvent;
  e.dispatchEvent(new P('pointerdown',o));e.dispatchEvent(new MouseEvent('mousedown',o));
  o.buttons=0;e.dispatchEvent(new P('pointerup',o));e.dispatchEvent(new MouseEvent('mouseup',o))}
 e.click();
}
function pick(vw,vh){
 var m=D.querySelector('[data-lumen-stage]');if(m)return m;
 var want=vw/vh,min=vw*vh*0.25,best=null,ba=0;
 [].forEach.call(D.body.querySelectorAll('*'),function(e){
  if(e.ownerSVGElement||!part(e)||/^(BUTTON|INPUT)$/.test(e.tagName))return;
  var r=e.getBoundingClientRect(),a=r.width*r.height;
  if(a<min||a<=ba*1.001||Math.abs(r.width/r.height/want-1)>0.03)return;
  if(r.left<-1&&r.top<-1&&r.right>vw+1&&r.bottom>vh+1)return;
  if(best&&best.contains(e))return;
  best=e;ba=a});
 while(best){
  var kids=[].filter.call(best.children,function(x){return part(x)&&x.getClientRects().length}),k=kids[0];
  if(kids.length!==1||!k.offsetWidth||Math.abs(area(k)/ba-1)>0.03||Math.abs(k.offsetWidth/k.offsetHeight/want-1)>0.03)break;
  best=k}
 while(best&&ba>=vw*vh*0.9){
  var v=[].filter.call(best.querySelectorAll('*'),function(x){if(x.ownerSVGElement||!part(x)||/^(BUTTON|INPUT)$/.test(x.tagName)||!x.offsetWidth)return false;var q=x.getBoundingClientRect(),z=q.width*q.height;return z>=ba*0.5&&z<ba*0.97&&Math.abs(q.width/q.height/want-1)<=0.03});
  if(!v.length)break;
  var top=v.filter(function(x){return !v.some(function(y){return y!==x&&y.contains(x)})});
  if(top.length!==1)break;
  best=top[0];ba=area(best)}
 if(best)return best;
 [].forEach.call(D.querySelectorAll('svg,canvas'),function(e){if(e.ownerSVGElement)return;var a=area(e);if(a>ba){ba=a;best=e}});
 if(!best||ba<vw*vh*0.08)return null;
 for(var p=best.parentElement;p&&p!==D.body;p=p.parentElement){
  var x=best.getBoundingClientRect(),y=p.getBoundingClientRect();
  if(y.width>x.width*1.1||y.height>x.height*1.1)break;
  best=p}
 return best;
}
function layer(x,R){
 if(!part(x)||/^(BUTTON|INPUT|SELECT)$/.test(x.tagName))return false;
 if(getComputedStyle(x).display==='none')return !buttons(x).length;
 var r=x.getBoundingClientRect(),a=r.width*r.height,t=[x];
 if(!a)t=[].slice.call(x.querySelectorAll('*'),0,200);
 return t.some(function(e){
  var q=e.getBoundingClientRect(),z=q.width*q.height;if(!z)return false;
  var w=Math.min(q.right,R.right)-Math.max(q.left,R.left),h=Math.min(q.bottom,R.bottom)-Math.max(q.top,R.top);
  return w>0&&h>0&&w*h>=z*0.6&&z>=R.width*R.height*0.002&&q.width<=R.width*1.3&&q.height<=R.height*1.3&&!(buttons(e).length&&!art(e)&&z<R.width*R.height*0.3)})
}
function fit(){
 var vw=W.innerWidth,vh=ih(),b=pick(vw,vh),s=b,R=b?b.getBoundingClientRect():null;
 [].forEach.call(D.querySelectorAll('*'),function(e){var c=getComputedStyle(e).willChange;if(c&&c!=='auto')css(e,{'will-change':'auto',isolation:'isolate'})});
 css(D.documentElement,{overflow:'hidden'});css(D.body,{overflow:'hidden'});
 if(s)for(var u=b;u!==D.body&&u.parentElement;u=u.parentElement){
  var n=[].filter.call(u.parentElement.children,function(x){return x!==u&&layer(x,R)}).length;
  if(n){s=u.parentElement;tale.layers+=n}}
 var root=s||D.body,RA=R?R.width*R.height:vw*vh;
 buttons(root).concat([].slice.call(root.querySelectorAll('.controls'))).forEach(function(e){
  while(e.parentElement&&e.parentElement!==root&&!e.parentElement.contains(b)&&area(e.parentElement)<RA*0.25&&!art(e.parentElement))e=e.parentElement;
  if(e.contains(b))return;css(e,{visibility:'hidden'});[].forEach.call(e.querySelectorAll('*'),function(x){css(x,{visibility:'hidden'})});if(tale.hidden.length<8&&tale.hidden.indexOf(name(e))<0)tale.hidden.push(name(e))});
 if(!s)return 'page';
 tale.stage=name(s);tale.crop=name(b)+' '+Math.round(R.width)+'x'+Math.round(R.height);
 css(s,{'flex-shrink':'0'});
 R=b.getBoundingClientRect();
 var r=s.getBoundingClientRect(),w=s.offsetWidth||r.width,h=s.offsetHeight||r.height;
 if(!w||!h||!R.width||!R.height)return 'page';
 var ox=r.width/w||1,oy=r.height/h||1;
 for(var e=s;e&&e!==D.body;e=e.parentElement){
  [].forEach.call(e.parentElement.children,function(x){if(x!==e&&part(x)){css(x,{visibility:'hidden'});if(tale.hidden.length<8)tale.hidden.push(name(x))}});
  if(e!==s)css(e,{transform:'none',filter:'none','backdrop-filter':'none',perspective:'none',contain:'none','will-change':'auto',overflow:'visible','clip-path':'none'});
 }
 var cw=R.width/ox,ch=R.height/oy,cx=(R.left-r.left)/ox,cy=(R.top-r.top)/oy,kx=vw/cw,ky=vh/ch;
 if(Math.abs(kx/ky-1)>0.03)kx=ky=Math.min(kx,ky);
 css(s,{position:'fixed',left:((vw-cw*kx)/2-cx*kx)+'px',top:((vh-ch*ky)/2-cy*ky)+'px',right:'auto',bottom:'auto',margin:'0',width:w+'px',height:h+'px','max-width':'none','max-height':'none','min-width':'0','min-height':'0',
  'box-sizing':'border-box',transform:'scale('+kx+','+ky+')','transform-origin':'0 0','border-radius':'0','box-shadow':'none',transition:'none','z-index':'2147483000'});
 return 'stage';
}
function paint(){
 if(!strip){
  strip=D.createElement('div');
  css(strip,{position:'fixed',left:'0',right:'0',bottom:'0',top:'auto',width:'auto',height:SH+'px',margin:'0',padding:'0',display:'flex',background:'#000','z-index':'2147483647',opacity:'1',visibility:'visible',transform:'none'});
  for(var i=0;i<32;i++){var c=D.createElement('i');css(c,{flex:'1 1 0',height:'100%',display:'block',margin:'0',padding:'0',border:'0',visibility:'visible'});strip.appendChild(c);cells.push(c)}
  D.documentElement.appendChild(strip)}
 cells.forEach(function(c,i){var on=i===0||i===31||(i>1&&i<16&&(mark>>(i-2)&1))||(i>15&&i<30&&!(mark>>(i-16)&1));c.style.setProperty('background',on?'#fff':again&&!on?'#010101':'#000','important')});
}
var sub=null,subs=null;
function cap(g,k){
 if(!subs)return;
 if(!sub){sub=D.createElement('div');D.documentElement.appendChild(sub)}
 var w=g<0?null:subs.g[g],vw=W.innerWidth,fs=Math.min(vw,ih())*0.068,pl=subs.style==='plate';
 css(sub,{position:'fixed',left:'5%',right:'5%',width:'90%',top:(ih()*subs.y)+'px',margin:'0',padding:'0',transform:'translateY(-50%)','text-align':'center','z-index':'2147483600','pointer-events':'none',visibility:w?'visible':'hidden',
  font:'800 '+fs+'px/1.25 sans-serif','letter-spacing':'normal','text-transform':'none',color:'#fff','text-shadow':pl?'none':'0 0 '+fs*0.12+'px #000,0 '+fs*0.05+'px '+fs*0.1+'px #000,0 0 '+fs*0.3+'px rgba(0,0,0,.7)'});
 sub.textContent='';if(!w)return;
 var b=D.createElement('span');css(b,{display:'inline-block',visibility:'visible',padding:pl?fs*0.2+'px '+fs*0.45+'px':'0',background:pl?'rgba(0,0,0,.72)':'transparent','border-radius':fs*0.35+'px'});sub.appendChild(b);
 w.forEach(function(x,i){if(i)b.appendChild(D.createTextNode(' '));var s=D.createElement('span');s.textContent=x;css(s,{visibility:'visible',color:i===k?(subs.style==='green'?'#4dff88':'#ffe135'):'#fff'});b.appendChild(s)});
}
W.__lv={step:step,subs:function(o){subs=o;return 'OK'},cost:function(){return steps?spent/steps:0},
run:function(l){spent=steps=0;for(var i=0;i<l.length;i++){var r=step(l[i]);if(r!=='OK')return r}return 'OK'},
go:function(ms,n,g,k){var r=step(ms);cap(g===undefined?-1:g,k);mark=n&16383;paint();return r},
again:function(){again=again?0:1;paint()},start:function(){var a=step(0);if(a!=='OK')return a;begin();a=step(0);if(a!=='OK')return a;return fit()},
info:function(){var l=[];try{l=D.getAnimations()}catch(e){}
 return JSON.stringify({view:W.innerWidth+'x'+Math.round(ih())+'@'+W.devicePixelRatio,stage:tale.stage,crop:tale.crop,layers:tale.layers,hidden:tale.hidden,clicked:tale.clicked,ms:Math.round(vt),steps:steps,frames:ticks,waiting:rafs.length,timers:timers.length,animations:l.length,canvases:D.querySelectorAll('canvas').length,svgs:D.querySelectorAll('svg').length,nodes:D.querySelectorAll('*').length,fonts:D.fonts&&D.fonts.status,reduced:!!(mm&&mm('(prefers-reduced-motion: reduce)').matches),error:W.__lvErr,console:talk})},ready:function(){return (!D.fonts||D.fonts.status==='loaded')?W.innerWidth+'x'+D.documentElement.clientHeight:''}};
})();
""".trim()

    private const val CSP = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
        "img-src data: blob:; font-src data:; media-src data: blob:\">"
    /**
     * The page is as wide as the picture. Without this tag (or with a width of its own) a WebView lays the page out 980 pixels
     * wide, and the strip with the number of the frame is out of sight: every frame looked as if it was never drawn.
     */
    private const val VIEW = "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,minimum-scale=1,maximum-scale=1,user-scalable=no\">"
    private val OWN_VIEW = Regex("<meta\\b[^>]*\\bname\\s*=\\s*[\"']?viewport\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val HEAD = Regex("<head(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    private val HTML = Regex("<html(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    private val DOCTYPE = Regex("<!doctype[^>]*>", RegexOption.IGNORE_CASE)

    /** The author's page with the clock and the times of the voice ([lumen], null = the page plays by its own). */
    fun page(source: String, lumen: JSONObject?): String {
        // the last tag wins: that of the author goes, its line breaks stay
        val html = OWN_VIEW.replace(source) { m -> "\n".repeat(m.value.count { it == '\n' }) }
        val data = lumen?.toString()?.replace("<", "\\u003c") ?: "null"
        // on one line and without line breaks before the author's code: the line numbers of errors stay right
        val add = CSP + VIEW + "<script>" + PRELUDE.replace('\n', ' ') + "window.LUMEN=" + data + ";</script>"
        val at = (HEAD.find(html) ?: HTML.find(html) ?: DOCTYPE.find(html))?.range?.last?.plus(1) ?: 0
        return if (at == 0) "<!DOCTYPE html>$add$html" else html.substring(0, at) + add + html.substring(at)
    }

    // ---------- an AI answer ----------

    private val FENCE = Regex("```[A-Za-z]*[^\\n]*\\n([\\s\\S]*?)(?:```|\\z)")

    /** The page of an AI answer (a fenced block, or the text from the doctype to the end); "" — there is none. */
    fun extract(answer: String): String {
        val a = answer.replace("\r\n", "\n").trim()
        fun cut(s: String): String? {
            val from = (DOCTYPE.find(s) ?: HTML.find(s))?.range?.first ?: return null
            val to = s.lastIndexOf("</html>", ignoreCase = true)
            return (if (to > from) s.substring(from, to + 7) else s.substring(from).substringBefore("\n```")).trim()
        }
        FENCE.findAll(a).mapNotNull { cut(it.groupValues[1]) }.maxByOrNull { it.length }?.let { return it }
        cut(a)?.let { return it }
        // a bare picture or fragment
        val body = FENCE.find(a)?.groupValues?.get(1) ?: a
        return body.trim().takeIf { it.startsWith("<") && Regex("<(svg|canvas|body|div|style)\\b", RegexOption.IGNORE_CASE).containsMatchIn(it) }.orEmpty()
    }

    /** The answer ended before the page did. */
    fun isCut(answer: String): Boolean = (DOCTYPE.containsMatchIn(answer) || HTML.containsMatchIn(answer)) && !answer.contains("</html>", ignoreCase = true)

    /** An answer and its continuation: without fences and without the piece repeated at the seam. */
    fun join(first: String, more: String): String {
        val a = first.trimEnd().removeSuffix("```").trimEnd('\n')
        val b = more.trimStart().replace(Regex("^```[A-Za-z]*\\s*\\n"), "")
        for (n in minOf(600, a.length, b.length) downTo 8) if (a.regionMatches(a.length - n, b, 0, n)) return a + b.substring(n)
        return a + b
    }

    fun continueBrief(got: String): String = "Твой ответ с кодом HTML оборвался. Продолжи РОВНО с того места, где он кончился: без повторов, без вступления и без ``` в начале, до самого </html>.\n" +
        "Последние символы ответа:\n" + got.takeLast(500)

    /** Clipboard text that holds a page from an AI, not our own request. */
    fun looksLikePage(s: String?): Boolean {
        val v = s?.trim().orEmpty()
        return v.length in 200..MAX_HTML * 2 && !RelayText.isOwnRequest(v) && extract(v).let { it.length > 150 && it.contains("<script", true) || it.contains("<svg", true) || it.contains("@keyframes") }
    }

    /** What may go wrong with the page in a video; empty — nothing seen. */
    fun problems(html: String): List<String> = buildList {
        if (html.isBlank()) { add(t("файл пуст", "the file is empty")); return@buildList }
        if (html.length > MAX_HTML) add(t("файл слишком большой", "the file is too large"))
        if (isCut(html)) add(t("код оборван: нет </html>", "the code is cut: no </html>"))
        if (Regex("""<(?:script|img|link|iframe|video|audio)\b[^>]*(?:src|href)\s*=\s*["'](?:https?:)?//|@import\s+(?:url\()?["']?https?:|url\(\s*["']?https?:""", RegexOption.IGNORE_CASE).containsMatchIn(html))
            add(t("файл берёт что-то из интернета (библиотеки, шрифты, картинки) — в ролике этого не будет", "the file loads something from the internet (libraries, fonts, pictures): the video will not have it"))
        if (Regex("""getContext\(\s*["'](?:webgl|experimental-webgl|webgpu)""").containsMatchIn(html))
            add(t("3D-графика WebGL в ролик не попадёт", "WebGL 3D graphics will not get into the video"))
    }

    // ---------- the passport of the page ----------

    data class Scene(val id: String, val startMs: Long, val endMs: Long, val say: String)

    /** [live] — the page takes the scene times from window.LUMEN by itself; [known] — the page has a passport. */
    data class Info(val title: String, val live: Boolean, val durationMs: Long, val scenes: List<Scene>, val heroes: List<String>, val known: Boolean)

    private val PASSPORT = Regex("<script\\b(?=[^>]*\\bid\\s*=\\s*[\"']lumen[\"'])[^>]*>([\\s\\S]*?)</script>", RegexOption.IGNORE_CASE)
    private val TITLE = Regex("<title>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
    private val LENGTH = Regex("""\b(?:duration|total|loop|length)\w*\s*[=:]\s*(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
    const val DEFAULT_MS = 10_000L

    fun info(html: String): Info {
        val title = TITLE.find(html)?.groupValues?.get(1)?.trim().orEmpty()
        val o = PASSPORT.find(html)?.let { m -> runCatching { JSONObject(m.groupValues[1].trim()) }.getOrNull() }
            ?: return Info(title, false, guessMs(html), emptyList(), emptyList(), false)
        fun ms(x: JSONObject, k: String) = Math.round(x.optDouble(k, 0.0) * 1000)
        val arr = o.optJSONArray("scenes") ?: JSONArray()
        val scenes = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapIndexed { i, s ->
            Scene(s.optString("id").ifBlank { "s${i + 1}" }, ms(s, "start"), ms(s, "end"), s.optString("say").trim())
        }
        val dur = maxOf(ms(o, "duration"), scenes.maxOfOrNull { it.endMs } ?: 0L).takeIf { it > 0 } ?: guessMs(html)
        val h = o.optJSONArray("heroes") ?: JSONArray()
        val heroes = (0 until h.length()).mapNotNull { i -> (h.optJSONObject(i)?.optString("name") ?: h.optString(i)).takeIf { it.isNotBlank() } }
        return Info(o.optString("title").trim().ifBlank { title }, o.optBoolean("live") && html.contains("LUMEN"), dur, scenes, heroes, true)
    }

    /** Length of a page without a passport by the constants in its code (DURATION = 8000 or duration: 8). */
    fun guessMs(html: String): Long = LENGTH.findAll(html).mapNotNull { it.groupValues[1].toDoubleOrNull() }
        .map { if (it >= 1000) it.toLong() else (it * 1000).toLong() }.firstOrNull { it in 2_000..600_000 } ?: DEFAULT_MS

    // ---------- the voice-over text and its times ----------

    /** Paragraphs of the text: one per scene. */
    fun paragraphs(text: String): List<String> = text.replace("\r\n", "\n").split(Regex("\n\\s*\n")).map { it.trim().replace(Regex("\\s*\n\\s*"), " ") }.filter { Studio.tokens(it).isNotEmpty() }

    fun textOf(info: Info): String = info.scenes.map { it.say }.filter { it.isNotBlank() }.joinToString("\n\n")

    fun speechMs(text: String): Long = Math.round(Studio.tokens(text).size / WORDS_PER_SEC * 1000)

    /**
     * Times of the [says] in a voice of [totalMs]: a scene starts with its first word and lasts till the next one.
     * [words] are the words of all the texts in order.
     */
    fun sceneTimes(says: List<String>, words: List<SWord>, totalMs: Long): List<Span> {
        if (says.isEmpty()) return emptyList()
        val starts = LongArray(says.size)
        var at = 0
        says.forEachIndexed { i, s ->
            starts[i] = if (i == 0) 0L else (words.getOrNull(at)?.startMs ?: totalMs).coerceIn(starts[i - 1], totalMs)
            at += Studio.tokens(s).size
        }
        return says.indices.map { Span(starts[it], if (it < says.lastIndex) starts[it + 1] else totalMs) }
    }

    /** window.LUMEN: the times of the voice for a page that follows them. */
    fun lumen(info: Info, says: List<String>, times: List<Span>, words: List<SWord>, totalMs: Long): JSONObject {
        fun s(ms: Long) = ms / 1000.0
        return JSONObject().put("duration", s(totalMs))
            .put("scenes", JSONArray().apply {
                times.forEachIndexed { i, x -> put(JSONObject().put("id", info.scenes.getOrNull(i)?.id ?: "s${i + 1}").put("start", s(x.startMs)).put("end", s(x.endMs)).put("say", says[i]).put("text", says[i])) }
            })
            .put("words", JSONArray().apply { words.forEach { put(JSONObject().put("w", it.text).put("s", s(it.startMs)).put("e", s(it.endMs))) } })
    }

    /** How the time of the page follows the time of the video. */
    enum class Fit { AUTO, STRETCH, LOOP, HOLD }

    /** Page time for every moment of a video of [totalMs]; [points] are pairs video → page, both growing. */
    class Clock(private val points: List<LongArray>, private val lastMs: Long) {
        fun at(ms: Long): Double {
            val i = points.indexOfLast { it[0] <= ms }.coerceIn(0, maxOf(0, points.size - 2))
            val a = points[i]
            val b = points.getOrNull(i + 1) ?: return minOf(ms, lastMs).toDouble()
            val x = if (b[0] <= a[0]) b[1].toDouble() else a[1] + (ms - a[0]).toDouble() * (b[1] - a[1]) / (b[0] - a[0])
            return x.coerceIn(0.0, lastMs.toDouble())
        }

        /** The slowest and the fastest speed of the page. */
        fun speeds(): Pair<Double, Double> = points.zipWithNext().filter { (a, b) -> b[0] > a[0] }.map { (a, b) -> (b[1] - a[1]).toDouble() / (b[0] - a[0]) }
            .let { l -> (l.minOrNull() ?: 1.0) to (l.maxOrNull() ?: 1.0) }
    }

    /**
     * The clock of a page of [info] under a voice with scenes [times]. A live page counts its own times; another one is
     * stretched scene by scene when the scenes match, else as a whole. [HOLD] keeps the speed and then the last frame.
     */
    fun clock(info: Info, fit: Fit, times: List<Span>, totalMs: Long, live: Boolean): Clock {
        val same = listOf(longArrayOf(0, 0), longArrayOf(maxOf(1, totalMs), maxOf(1, totalMs)))
        if (live) return Clock(same, maxOf(0, totalMs))
        // the very end of a looping page is its first frame again
        val last = maxOf(0, info.durationMs - 40)
        return when (fit) {
            Fit.LOOP -> Clock(same, Long.MAX_VALUE / 4)
            Fit.HOLD -> Clock(same, last)
            Fit.STRETCH -> Clock(listOf(longArrayOf(0, 0), longArrayOf(maxOf(1, totalMs), info.durationMs)), last)
            Fit.AUTO -> {
                val pts = if (times.size > 1 && times.size == info.scenes.size)
                    times.mapIndexed { i, s -> longArrayOf(s.startMs, if (i == 0) 0 else info.scenes[i].startMs) } + longArrayOf(totalMs, info.durationMs)
                else emptyList()
                val ok = pts.isNotEmpty() && pts.zipWithNext().all { (a, b) -> b[0] > a[0] && b[1] > a[1] }
                if (ok) Clock(pts, last) else clock(info, Fit.STRETCH, times, totalMs, false)
            }
        }
    }

    // ---------- an answer that lost the drawing ----------

    private val SKIPPED = Regex("(?:/[/*]|<!--)[^\\n]{0,40}(?:\\.\\.\\.|…)?[^\\n]{0,40}(?:остальн\\S+ (?:код|функц)|без изменений|как (?:раньше|в шаблоне|было)|rest of (?:the )?(?:code|function)|remains? (?:the same|unchanged)|same as (?:before|above|in the template)|existing code|omitted)", RegexOption.IGNORE_CASE)

    /**
     * Why the page [new] cannot take the place of [old]: weak models "shorten" the code and the drawing of the heroes is gone,
     * the picture then stands still. [share] — how much of the old size has to be left. Null — it is fine. Pure, tested.
     */
    fun lost(old: String, new: String, share: Double): String? {
        val a = HtmlScript.code(old).length
        val b = HtmlScript.code(new).length
        if (a > 8000 && b < a * share) return t("ИИ сократил код анимации: было ${a / 1000} КБ, стало ${b / 1000} КБ, движения и герои потерялись бы.", "The AI shortened the code of the animation from ${a / 1000} to ${b / 1000} KB: the moves and heroes would be lost.")
        if (SKIPPED.containsMatchIn(new) && !SKIPPED.containsMatchIn(old)) return t("ИИ пропустил часть кода анимации и оставил вместо неё пометку.", "The AI skipped a part of the code of the animation and left a note in its place.")
        return null
    }

    /** Gemini models that write a page: a light one ([smart] of the settings may be such) drops half of the code. Pure, tested. */
    fun pageModels(smart: String): List<String> =
        (listOf(smart).filter { LlmTier.of(it) > 1 } + listOf("gemini-4-helium", "gemini-3.5-flash", "gemini-3.6-flash", "gemini-3.8-flash", "gemini-flash-latest")).distinct()

    private const val WHOLE = "Код верни ЦЕЛИКОМ, от <!DOCTYPE html> до </html>: ничего не сокращай, не упрощай и не заменяй комментариями вроде «остальной код без изменений». Функции рисования и движения героев и фона перенеси дословно.\n"

    // ---------- requests to the AI ----------

    const val SYSTEM = "You are a motion designer and scriptwriter who makes animated HTML5 videos with recurring characters. Answer with one complete HTML page in a single ```html code block only."

    fun protocolFor(aspect: StudioAspect): String = protocol(aspect)

    private fun protocol(aspect: StudioAspect): String = aspect.size(1080).let { (w, h) -> PROTOCOL.replace("{w}", "$w").replace("{h}", "$h") }

    private fun task(topic: String, wish: String, seconds: Int, lang: String, aspect: StudioAspect): String = buildString {
        append("Тема: ").append(topic.trim().ifEmpty { "выбери сам интересный факт, который удивит" }).append('\n')
        append("Кадр ").append(aspect.label).append(", длина около ").append(seconds).append(" секунд, текста диктора — примерно ").append((seconds * WORDS_PER_SEC).toInt()).append(" слов.\n")
        append("Язык речи и надписей: ").append(lang).append(".\n")
        if (wish.isNotBlank()) append("Пожелания: ").append(wish.trim()).append('\n')
        append("Факты и цифры — только те, в которых уверен.\n")
    }

    /** The first page of a project: heroes, style and the first video. */
    fun newBrief(topic: String, wish: String, seconds: Int, lang: String, aspect: StudioAspect): String = protocol(aspect) +
        "\n\nЗАДАНИЕ. Придумай с нуля 2–3 запоминающихся героев (разный силуэт, цвет, характер, свой предмет в руках) и единый яркий стиль — из них вырастет серия роликов. Сделай первый ролик серии.\n" +
        "Серия будет продолжаться по этому файлу, поэтому: палитра из 4–6 цветов в CSS-переменных или константах в начале скрипта; каждый герой — отдельная функция рисования с позой и временем (например drawHero(name, pose, t)), с морганием, дыханием и жестами внутри; в паспорте у героя подробный look (форма, цвета, одежда, предмет), чтобы следующие ролики повторили его один в один.\n" +
        task(topic, wish, seconds, lang, aspect)

    /** The next video of the series; [html] null — the AI remembers the page (the same chat). */
    fun nextBrief(html: String?, topic: String, wish: String, seconds: Int, lang: String, aspect: StudioAspect): String = protocol(aspect) +
        "\n\nЗАДАНИЕ. Это следующий ролик той же серии. " +
        (if (html == null) "Шаблон — последняя HTML-страница, которую ты сделал в этом чате. " else "Шаблон серии — код в конце. ") +
        "Сохрани героев один в один (внешность, пропорции, цвета, характер, предметы), их «кости» и функции движения, палитру, шрифты, фон и стиль карточек. " +
        "Новые — тема, текст диктора, сцены, графика, надписи и действия героев: не повторяй сцены шаблона. Если шаблон сделан не по протоколу lumen.html — приведи его к протоколу.\n" + WHOLE +
        task(topic, wish, seconds, lang, aspect) +
        (if (html == null) "" else "\nШАБЛОН:\n```html\n" + html.trim() + "\n```")

    /** [nextBrief] answered with edits: the drawing of the template stays as it is. */
    fun nextEdits(html: String, topic: String, wish: String, seconds: Int, lang: String, aspect: StudioAspect, seen: Boolean): String =
        HtmlEdit.next(html, task(topic, wish, seconds, lang, aspect), protocol(aspect), seen)

    /** For a chat (Gemini, ChatGPT, Claude…), not for the API: the answer comes as a ready file to download. Pure, tested. */
    fun chatFile(name: String): String {
        val f = name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(40).ifEmpty { "lumen_video" } + ".html"
        return "\n\nКАК ОТДАТЬ (это чат, не API). Отдай результат ГОТОВЫМ ФАЙЛОМ $f, который можно скачать одним нажатием: в Gemini — через Canvas, в ChatGPT — файлом для скачивания, в Claude — HTML-артефактом. " +
            "Внутри файла — полная страница от <!DOCTYPE html> до </html>. Если создавать файлы ты не умеешь — дай тот же полный код одним блоком ```html. " +
            "Не дели код на части и не пиши «остальное без изменений». После файла — не больше двух строк: кто герои и сколько секунд ролик."
    }

    fun fixBrief(html: String, wish: String, problem: String, aspect: StudioAspect): String = protocol(aspect) +
        "\n\nЗАДАНИЕ. Исправь страницу и верни её ПОЛНЫЙ код. Чего не просят — не меняй.\n" + WHOLE +
        (if (problem.isBlank()) "" else "Ошибка: ${problem.trim()}\n") + (if (wish.isBlank()) "" else "Что изменить: ${wish.trim()}\n") +
        "\nСТРАНИЦА:\n```html\n" + html.trim() + "\n```"
}
