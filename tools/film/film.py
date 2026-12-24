#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Lumen contributors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Prototype of the lumen.film protocol (doc/lumen-film-protocol.md): a 20-second narrated infographic.

    GEMINI_API_KEY=… python3 tools/film/film.py "topic" OUT_DIR        Gemini writes the plan
    GEMINI_API_KEY=… python3 tools/film/film.py plan.json OUT_DIR      your own plan
Needs ffmpeg, node and playwright. Gemini fills the templates and draws small SVG pictures; layout, motion and
timing are ours. OUT_DIR gets plan.json (editable), film.json and film.mp4.
"""
import base64, io, json, os, re, subprocess, sys, time, urllib.error, urllib.request, wave
from concurrent.futures import ThreadPoolExecutor, as_completed

HERE = os.path.dirname(os.path.abspath(__file__))
API = 'https://generativelanguage.googleapis.com/v1beta/models/'
SECONDS = 20.0
# Length is counted in syllables (words are too uneven: 51 short ones took 21 s, 46 long ones 24 s)
SYLLABLES, SPREAD = 100, 8
TEXT = ['gemini-3.6-flash', 'gemini-3.5-flash-lite', 'gemini-3.5-flash', 'gemini-3.1-flash-lite', 'gemini-3-flash-preview']
ART = ['gemini-3.6-flash', 'gemini-3.5-flash', 'gemini-3-flash-preview', 'gemini-3.8-flash', 'gemini-3.5-flash-lite', 'gemini-3.1-flash-lite']
VOICE = ['gemini-3.8-flash-tts', 'gemini-3.1-flash-tts-preview']
TPL = {
    'hero': (1, 'один главный образ: вопрос в начале или вывод в конце'),
    'steps': (3, 'три этапа или три факта по порядку'),
    'flow': (3, 'А превращается в Б, затем в В; причина и следствие'),
    'compare': (2, 'два явления рядом; value — сравниваемая величина обоих в одних единицах'),
    'number': (1, 'одно точное число; value — само число, unit — единица'),
}
STR = {'type': 'STRING'}
def obj(req, **p): return {'type': 'OBJECT', 'required': req.split(), 'properties': p}
def arr(items, lo, hi): return {'type': 'ARRAY', 'minItems': lo, 'maxItems': hi, 'items': items}
PLAN = obj('title palette scenes', title=STR, palette=obj('bg1 bg2 accent accent2', bg1=STR, bg2=STR, accent=STR, accent2=STR),
           scenes=arr(obj('say tpl headline items', say=STR, tpl={'type': 'STRING', 'enum': list(TPL)}, headline=STR,
                          items=arr(obj('label word art', label=STR, word=STR, art=STR, value={'type': 'NUMBER'}, unit=STR, color=STR), 1, 3)), 4, 6))


def post(model, body, timeout):
    r = urllib.request.Request(API + model + ':generateContent', json.dumps(body).encode(),
                               {'Content-Type': 'application/json', 'x-goog-api-key': os.environ['GEMINI_API_KEY']})
    t0 = time.time()
    try:
        parts = json.load(urllib.request.urlopen(r, timeout=timeout))['candidates'][0]['content']['parts']
        print(f'  {model}: {time.time() - t0:.1f} s', flush=True)
        return parts
    except urllib.error.HTTPError as e: why = e.code
    except Exception as e: why = type(e).__name__
    print(f'  {model}: failed, {why}', flush=True)


def ask(models, prompt, schema, timeout=45):
    """Two models at a time, the first valid JSON wins: the free ones are often overloaded (503) or out of quota (429)."""
    body = {'contents': [{'parts': [{'text': prompt}]}], 'generationConfig': {
        'responseMimeType': 'application/json', 'responseSchema': schema, 'thinkingConfig': {'thinkingLevel': 'low'}}}
    for k in range(0, len(models), 2):
        pool = ThreadPoolExecutor(2)
        for f in as_completed([pool.submit(post, m, body, timeout) for m in models[k:k + 2]]):
            try:
                got = json.loads(''.join(p.get('text', '') for p in f.result() or []))
                pool.shutdown(wait=False)
                return got
            except ValueError: pass
    sys.exit('Gemini: no model answered, try later')


def norm(w): return re.sub(r'[^\w]|_', '', w.lower().replace('ё', 'е'))


def syllables(d): return sum(len(re.findall('[аеёиоуыэюяaeiouy]', s['say'].lower())) for s in d['scenes'])


def problems(d, target=None):
    e, n = [], syllables(d)
    if target and abs(n - target) > SPREAD:
        e.append(f'во всех say вместе {n} слогов, нужно около {target}: ' + (f'убери примерно {round((n - target) / 2.3)} слов' if n > target else f'добавь примерно {round((target - n) / 2.3)} слов'))
    for i, s in enumerate(d['scenes'], 1):
        need, ws, pos = TPL[s['tpl']][0], [norm(w) for w in s['say'].split()], []
        if len(s['items']) != need: e.append(f"сцена {i}: у шаблона {s['tpl']} должно быть items: {need}")
        if not re.search(r'[.!?]$', s['say'].strip()): e.append(f'сцена {i}: say должен кончаться точкой, ! или ?')
        for it in s['items']:
            if norm(it['word']) in ws: pos.append(ws.index(norm(it['word'])))
            else: e.append(f"сцена {i}: слова «{it['word']}» нет в say, скопируй слово в той же форме")
            if s['tpl'] in ('compare', 'number') and 'value' not in it: e.append(f"сцена {i}: у «{it['label']}» нет value")
        if pos != sorted(set(pos)): e.append(f'сцена {i}: слова items должны быть разными и идти в порядке речи')
    return e


def write_plan(topic, target=SYLLABLES, old=None):
    base = f'''Ты сценарист и моушн-дизайнер информационного ролика 9:16 на русском, 20 секунд. Тема: {topic}.
say — закадровый текст, вместе на все сцены около {target} слогов, это примерно {round(target / 2.3)} слов (сцена — одно предложение, 6-12 слов). Первая фраза цепляет, последняя даёт вывод. Только общеизвестные проверенные факты; в числе не уверен — обойдись без него. Числа словами.
tpl — шаблон сцены:
''' + '\n'.join(f'{k} (items: {n}): {use}' for k, (n, use) in TPL.items()) + '''
Соседние сцены с разными шаблонами. headline: 1-4 слова, не повторяет say.
items: label 1-2 слова на экран; word — ОДНО слово, скопированное из say этой сцены буква в букву: на нём элемент появится; items идут в порядке речи; art — что нарисовать, по-английски: один простой узнаваемый предмет, без текста; color — #RRGGBB, если у предмета есть свой цвет.
palette: #RRGGBB, bg1 и bg2 тёмные, accent и accent2 яркие и разные.'''
    d, best = old, None
    for _ in range(5):
        bad = problems(d, target) if d else []
        d = ask(TEXT, base + (f'\n\nТвой прошлый ответ:\n{json.dumps(d, ensure_ascii=False)}\nИсправь ошибки, остальное сохрани:\n- ' + '\n- '.join(bad) if d else ''), PLAN)
        bad = problems(d, target)
        print('plan:', bad or 'ok')
        if not bad: return d
        # good but for the length: the voice has the last word on that
        if not problems(d) and (not best or abs(syllables(d) - target) < abs(syllables(best) - target)): best = d
    return best or d


def clean(svg):
    svg = re.sub(r'<(script|foreignObject|style|image|text|a)\b.*?(</\1>|/>)', '', svg, flags=re.S | re.I)
    return re.sub(r'''\s(on\w+|(xlink:)?href)=("(?!#)[^"]*"|'(?!#)[^']*')''', '', svg, flags=re.I)


def draw(d):
    items = [it for s in d['scenes'] for it in s['items'] if not it.get('svg')]
    p = d['palette']
    def part(k):
        some = items[k:k + 4]
        got = ask(ART, f'''Draw {len(some)} separate illustrations in ONE style: polished flat vector, soft gradients, highlight and shadow shapes, for a dark background {p['bg1']}; accents {p['accent']} and {p['accent2']} plus the natural colours of the object. Instantly recognisable, 8-25 shapes each, compact, about as wide as tall, filling the box.
Each is SVG inner markup for viewBox 0 0 400 400 (no <svg> tag). A landscape goes inside one big circle (use clipPath). No text, filters, images, styles or background rectangle. Ids prefixed a{k}_N_.
''' + '\n'.join(f"{i}: {it['art']}" for i, it in enumerate(some)), arr(STR, len(some), len(some)), 55)
        for it, svg in zip(some, got): it['svg'] = clean(svg)
    with ThreadPoolExecutor(4) as pool: list(pool.map(part, range(0, len(items), 4)))


def speak(d, out):
    # only the words: a direction written before the text gets read aloud
    body = {'contents': [{'parts': [{'text': '\n'.join(s['say'] for s in d['scenes'])}]}], 'generationConfig': {
        'responseModalities': ['AUDIO'], 'speechConfig': {'voiceConfig': {'prebuiltVoiceConfig': {'voiceName': d.get('voice', 'Charon')}}}}}
    for m in VOICE:
        parts = post(m, body, 50)
        if not parts: continue
        b = base64.b64decode(parts[0]['inlineData']['data'])
        if b[:4] != b'RIFF':
            f = io.BytesIO()
            with wave.open(f, 'wb') as w: w.setparams((1, 2, 24000, 0, 'NONE', '')); w.writeframes(b)
            b = f.getvalue()
        with wave.open(io.BytesIO(b)) as w: sec = w.getnframes() / w.getframerate()
        # half a second of the last picture after the voice; a change of tempo over 12 % would be heard
        tempo = sec / (SECONDS - 0.5)
        print(f'voice: {sec:.2f} s, tempo x{tempo:.3f}')
        if not 0.88 <= tempo <= 1.12: return tempo
        open(out + '/raw.wav', 'wb').write(b)
        subprocess.check_call(['ffmpeg', '-loglevel', 'error', '-y', '-i', out + '/raw.wav', '-af', f'atempo={tempo},apad', '-t', str(SECONDS), out + '/voice.wav'])
        return None
    sys.exit('Gemini: no voice, try later')


def weight(w): return len(re.findall('[аеёиоуыэюяaeiouy]', w.lower())) + 0.5


def align(d, wav):
    """Word times from the sound itself: sentences meet the pauses, syllables share the rest. (Times given by an LLM drift.)"""
    log = subprocess.run(['ffmpeg', '-hide_banner', '-i', wav, '-af', 'silencedetect=n=-38dB:d=0.09', '-f', 'null', '-'], capture_output=True, text=True).stderr
    a = [max(0, float(x)) for x in re.findall(r'silence_start: (-?[\d.]+)', log)]
    b = [float(x) for x in re.findall(r'silence_end: ([\d.]+)', log)]
    sil = list(zip(a, b + [SECONDS] * (len(a) - len(b))))
    lo = sil[0][1] if sil and sil[0][0] < .05 else 0
    hi = sil[-1][0] if sil and sil[-1][1] > SECONDS - .1 else SECONDS
    P = [q for q in sil if q[0] > lo + .05 and q[1] < hi - .05]
    words = [w for s in d['scenes'] for w in s['say'].split()]
    seg, cur = [], []
    for k, w in enumerate(words):
        cur.append(k)
        if re.search(r'[.!?]$', w) or k == len(words) - 1: seg.append(cur); cur = []
    talk = lambda x, y: y - x - sum(e - s for s, e in P if s >= x and e <= y)
    wt = [sum(weight(words[k]) for k in c) for c in seg]
    rate = talk(lo, hi) / sum(wt)
    dev = lambda j, x, y: 3 * ((talk(x, y) - wt[j] * rate) / (wt[j] * rate)) ** 2
    best = {-1: (0, [])}
    for j in range(len(seg) - 1):
        nxt = {}
        for p, (cost, path) in best.items():
            for q in range(p + 1, len(P)):
                c = cost + dev(j, lo if p < 0 else P[p][1], P[q][0]) - 1.2 * min(P[q][1] - P[q][0], .7)
                if q not in nxt or c < nxt[q][0]: nxt[q] = (c, path + [q])
        best = nxt
    if not best: sys.exit('Fewer pauses in the voice than sentences: run again')
    cut = min(((c + dev(len(seg) - 1, P[p][1] if p >= 0 else lo, hi), path) for p, (c, path) in best.items()))[1]
    def lay(c, x, y):
        inner, rate = [q for q in P if q[0] >= x + .02 and q[1] <= y - .02], talk(x, y) / sum(weight(words[k]) for k in c)
        for j, k in enumerate(c[:-1]):
            if words[k][-1] in ',:;' and inner:
                at = x + sum(weight(words[z]) for z in c[:j + 1]) * rate
                q = min(inner, key=lambda q: min(abs(q[0] - at), abs(q[1] - at)))
                if min(abs(q[0] - at), abs(q[1] - at)) < .6: return lay(c[:j + 1], x, q[0]) + lay(c[j + 1:], q[1], y)
        res = []
        for k in c:
            e = x + weight(words[k]) * rate
            for q in inner:
                if x <= q[0] < e: e += q[1] - q[0]
            res.append([words[k], round(x, 3), round(min(e, y), 3)]); x = e
        return res
    timed = []
    for j, c in enumerate(seg): timed += lay(c, lo if j == 0 else P[cut[j - 1]][1], hi if j == len(seg) - 1 else P[cut[j]][0])
    k = 0
    for s in d['scenes']:
        n = len(s['say'].split()); s['words'] = timed[k:k + n]; k += n
        for it in s['items']: it['t'] = next(w[1] for w in s['words'] if norm(w[0]) == norm(it['word']))
    for i, s in enumerate(d['scenes']):
        s['from'] = d['scenes'][i - 1]['to'] if i else 0
        s['to'] = round(d['scenes'][i + 1]['words'][0][1] - .12, 3) if i + 1 < len(d['scenes']) else SECONDS
    d['dur'] = SECONDS


def main():
    if len(sys.argv) != 3: sys.exit(__doc__)
    src, out = sys.argv[1], os.path.abspath(sys.argv[2])
    os.makedirs(out, exist_ok=True)
    save = lambda d, f: open(f'{out}/{f}', 'w').write(json.dumps(d, ensure_ascii=False, indent=1))
    own = src.endswith('.json')
    d = json.load(open(src)) if own else write_plan(src)
    for k in range(3):
        save(d, 'plan.json')
        if problems(d): sys.exit('Fix plan.json: ' + '; '.join(problems(d)))
        for s in d['scenes']: print(f"  {s['tpl']:8} {s['say']}")
        tempo = speak(d, out)
        if not tempo: break
        if own or k == 2: sys.exit(f'The voice does not fit {SECONDS:.0f} s: about {round(syllables(d) / tempo)} syllables are needed, now {syllables(d)}. Edit {out}/plan.json and run it')
        d = write_plan(src, round(syllables(d) / tempo), d)
    draw(d)
    align(d, out + '/voice.wav')
    save(d, 'film.json')
    subprocess.check_call(['node', HERE + '/render.js', out])


if __name__ == '__main__': main()
