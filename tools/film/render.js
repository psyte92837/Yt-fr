// SPDX-FileCopyrightText: 2026 Lumen contributors
// SPDX-License-Identifier: GPL-3.0-or-later
// node render.js DIR: film.json + voice.wav of DIR -> film.mp4 and sheet.jpg (one picture per second, for checking).
const { chromium } = require('playwright'), fs = require('fs'), { spawn, execFileSync } = require('child_process');
const D = process.argv[2], film = JSON.parse(fs.readFileSync(D + '/film.json')), FPS = 30, N = Math.round(film.dur * FPS);
(async () => {
  const ff = spawn('ffmpeg', ['-loglevel', 'error', '-y', '-f', 'image2pipe', '-framerate', FPS, '-c:v', 'mjpeg', '-i', '-', '-i', D + '/voice.wav',
    '-af', 'loudnorm=I=-14:TP=-1.5', '-ar', '48000', '-c:v', 'libx264', '-crf', '18', '-preset', 'veryfast', '-pix_fmt', 'yuv420p',
    '-c:a', 'aac', '-b:a', '160k', '-t', film.dur, '-movflags', '+faststart', D + '/film.mp4'], { stdio: ['pipe', 'inherit', 'inherit'] });
  const done = new Promise((ok, no) => ff.on('close', c => c ? no(new Error('ffmpeg ' + c)) : ok()));
  const b = await chromium.launch(), ready = new Map(); let next = 0, out = 0;
  await Promise.all([0, 1, 2, 3].map(async () => {
    const p = await b.newPage({ viewport: { width: 1080, height: 1920 } });
    // the pictures come from an AI: nothing in them may reach the network
    await p.route('**', r => r.request().url().startsWith('file://' + __dirname) ? r.continue() : r.abort());
    p.on('pageerror', e => { console.error(e.message); process.exit(1); });
    await p.goto('file://' + __dirname + '/templates.html');
    await p.evaluate(f => init(f), film);
    while (next < N) {
      const i = next++;
      await p.evaluate(t => seek(t), i / FPS);
      ready.set(i, await p.screenshot({ type: 'jpeg', quality: 92 }));
      while (ready.has(out)) { ff.stdin.write(ready.get(out)); ready.delete(out++); }
    }
  }));
  await b.close(); ff.stdin.end(); await done;
  execFileSync('ffmpeg', ['-loglevel', 'error', '-y', '-i', D + '/film.mp4', '-vf', 'fps=1,scale=216:-1,tile=10x2', '-frames:v', '1', D + '/sheet.jpg']);
  console.log(D + '/film.mp4');
})();
