// SPDX-FileCopyrightText: 2026 Lumen contributors
// SPDX-License-Identifier: GPL-3.0-or-later
// Builds app/src/main/assets/lumen_bones/stage.json: the robot rig, the star, the flowers and the scenery as one OpenBone
// document without animations (BonesRig.kt adds them on the phone). Ids equal names, so Kotlin addresses things by name.
// npm i --prefix <dir> openbone@0.4.21 ; node tools/bones/rig.mjs <dir> <art dir with meta.json>
import fs from 'fs'; import path from 'path'; import { fileURLToPath, pathToFileURL } from 'url';
const [, , npm, art] = process.argv;
const assets = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../app/src/main/assets/lumen_bones');
const { DocumentStore, createDocument } = await import(pathToFileURL(path.resolve(npm, 'node_modules/@openbone/core/dist/index.js')));
const S = new DocumentStore(createDocument('Lumen Bones'));
const A = (o, a) => S.apply(o, a);
A('setDocument', { width: 1920, height: 1080, originX: 960, originY: 880, background: '#070b24', fps: 30 });
const meta = JSON.parse(fs.readFileSync(path.join(art, 'meta.json')));
// an image is declared with its real pixels, a region with its size on the stage
const pixels = JSON.parse(fs.readFileSync(path.join(art, 'pixels.json')));
for (const n in meta) A('addImage', { name: n, src: `${n}.webp`, width: pixels[n][0], height: pixels[n][1] });
const size = n => ({ width: meta[n][0], height: meta[n][1] });
const bone = (name, parent, x = 0, y = 0, rotation = 0, length = 0) => A('addBone', { name, ...(parent ? { parent } : {}), x, y, rotation, length });
const slot = (name, b, att, { color, blend, ...p } = {}) => {
  A('addSlot', { name, bone: b, ...(color ? { color } : {}), ...(blend ? { blend } : {}) });
  if (att) A('addRegion', { slot: name, image: att, ...size(att), ...p });
};
const more = (s, ...imgs) => { for (const image of imgs) A('addRegion', { slot: s, image, ...size(image), activate: false }); };
const OFF = '#ffffff00';
// ---- scenery (x of a layer = -camera × its depth, set by the animation)
const PY = 250;
bone('sky', null, 0, 340); slot('sky-n', 'sky', 'sky-n'); slot('sky-d', 'sky', 'sky-d', { color: OFF });
bone('moon', null, 560, 690); slot('moon', 'moon', 'moon', { scaleX: 1.25, scaleY: 1.25 });
bone('sun', null, -690, 120); slot('sun', 'sun', 'sun', { color: OFF });
bone('cam', null, 0, PY);
for (const [n, x, y] of [['far', 165, 330], ['mid', 440, 190], ['ground', 1100, -105]]) {
  bone('L-' + n, 'cam', 0, -PY); slot(n + '-n', 'L-' + n, n + '-n', { x, y }); slot(n + '-d', 'L-' + n, n + '-d', { x, y, color: OFF });
}
const particles = (name, b, o) => { A('addSlot', { name, bone: b }); A('addParticles', { slot: name, name, bursts: [], prewarm: false, startRotation: [0, 0], endRotation: [0, 0], angularVelocity: [0, 0], ...o }); };
particles('fireflies', 'L-ground', { emitting: true, rate: 9, maxParticles: 60, duration: 5, loop: true, prewarm: true, shape: 'box', x: 1100, y: 170, rotation: 90, angle: 360, width: 3600, height: 300, space: 'local', lifetime: [2.5, 5], speed: [8, 30], gravity: -4, drag: .1, startSize: [7, 12], endSize: [4, 8], colors: [{ t: 0, color: '#d8ff9a00' }, { t: .25, color: '#d8ff9aff' }, { t: .5, color: '#d8ff9a55' }, { t: .75, color: '#d8ff9aff' }, { t: 1, color: '#d8ff9a00' }], blend: 'additive', look: 'circle', seed: 4 });
let seed = 11; const rnd = (a, b) => { seed = (seed * 1664525 + 1013904223) >>> 0; return a + (b - a) * seed / 4294967296; };
let fi = 0;
const flower = (x, y, k) => { const b = 'flower' + fi; bone(b, 'L-ground', x, y); bone(b + '-h', b, 0, 92 * k); slot(b + '-stem', b, 'stem', { y: 46 * k, scaleX: k, scaleY: k }); slot(b + '-head', b + '-h', 'f' + (1 + fi++ % 3), { scaleX: k, scaleY: k }); };
for (let x = -500; x < 2700; x += rnd(150, 230)) flower(Math.round(x), rnd(42, 54), rnd(.55, .75));
const back = fi;
// ---- robot
bone('bot', 'L-ground');
slot('pool', 'bot', 'pool', { y: -6, blend: 'additive', color: OFF }); slot('shadow', 'bot', 'shadow', { y: -4 });
bone('hip', 'bot', 0, 136, 0, 10); bone('torso', 'hip', 0, 0, 0, 20); bone('head', 'torso', 4, 138); bone('face', 'head', 16, 82); bone('neck', 'torso', 0, 136);
const arm = (s, x) => { bone(s + '-upper', 'torso', x, 112, -90, 56); bone(s + '-fore', s + '-upper', 56, 0, 0, 52); bone(s + '-hand', s + '-fore', 52); bone(s + '-reach', 'torso', x, 14); };
const leg = (s, x) => { bone(s + '-thigh', 'hip', x, 0, -90, 62); bone(s + '-shin', s + '-thigh', 62, 0, 0, 62); bone(s + '-foot', 'bot', x, 24); };
arm('back', 64); leg('back', 22); arm('front', -60); leg('front', -20);
bone('sc1', 'torso', -34, 134, 196, 50); for (let i = 2; i < 5; i++) bone('sc' + i, 'sc' + (i - 1), 50, 0, 0, 50);
bone('ant1', 'head', 0, 172, 90, 28); bone('ant2', 'ant1', 28, 0, 0, 28); bone('ant3', 'ant2', 28, 0, 0, 28); bone('bulb', 'ant3', 40);
const drawArm = s => { slot(s + '-upper', s + '-upper', 'upper', { x: 28 }); slot(s + '-fore', s + '-fore', 'fore', { x: 26 }); slot(s + '-hand', s + '-hand', 'hand', { x: 10 }); };
const drawLeg = s => { slot(s + '-thigh', s + '-thigh', 'thigh', { x: 31 }); slot(s + '-foot', s + '-foot', 'foot', { x: 14, y: 2 }); slot(s + '-shin', s + '-shin', 'shin', { x: 31 }); };
slot('pack', 'torso', 'pack', { x: -74, y: 78, rotation: 4 });
drawArm('back'); drawLeg('back');
A('addSlot', { name: 'scarf', bone: 'sc1' }); A('addMesh', { slot: 'scarf', name: 'scarf', image: 'scarf', x: 104, width: 220, height: 56, cols: 12, rows: 2 });
A('autoWeights', { slot: 'scarf', attachment: 'scarf', bones: ['sc1', 'sc2', 'sc3', 'sc4'], maxInfluences: 2 });
drawLeg('front'); slot('torso', 'torso', 'torso', { y: 66 }); slot('core', 'torso', 'core', { x: 12, y: 74 });
for (let i = 1; i < 4; i++) slot('ant' + i, 'ant' + i, 'ant', { x: 14 });
slot('bulb', 'bulb', 'bulb-off'); more('bulb', 'bulb-on');
slot('head', 'head', 'head', { y: 82 }); slot('collar', 'neck', 'collar'); slot('visor', 'face', 'visor');
bone('eyeL', 'face', -32, 8); bone('eyeR', 'face', 34, 8); bone('mouth', 'face', 2, -26);
for (const e of ['eyeL', 'eyeR']) { slot(e, e, 'eye'); more(e, 'eye-wide', 'eye-happy'); }
slot('mouth', 'mouth', 'm-flat'); more('mouth', 'm-o', 'm-smile');
drawArm('front');
for (const s of ['front', 'back']) {
  A('addIkConstraint', { name: s + '-leg', bones: [s + '-thigh', s + '-shin'], target: s + '-foot', bendPositive: false });
  A('addIkConstraint', { name: s + '-arm', bones: [s + '-upper', s + '-fore'], target: s + '-reach', bendPositive: s !== 'back', softness: 4 });
}
for (let i = 1; i < 4; i++) A('addPhysicsConstraint', { name: 'ant' + i + '-phys', bone: 'ant' + i, strength: 430 - i * 50, damping: 8, inertia: .35, rotate: 1 });
for (let i = 1; i < 5; i++) A('addPhysicsConstraint', { name: 'sc' + i + '-phys', bone: 'sc' + i, strength: 46, damping: 4, inertia: .6, gravity: 260, wind: -130, rotate: 1 });
bone('gl', 'bulb'); slot('bulb-glow', 'gl', 'glow', { blend: 'additive', color: OFF });
// ---- star
bone('star', 'L-ground', 0, 1500); bone('star-spin', 'star'); bone('star-gl', 'star');
particles('trail', 'star', { emitting: false, rate: 110, maxParticles: 300, duration: 2, loop: true, shape: 'circle', x: 0, y: 0, rotation: 90, angle: 360, radius: 14, space: 'world', lifetime: [.35, .9], speed: [8, 60], gravity: 60, drag: 1, startSize: [12, 26], endSize: [0, 3], colors: [{ t: 0, color: '#fffbe0ff' }, { t: .4, color: '#ffd45ccc' }, { t: 1, color: '#ff8a3c00' }], blend: 'additive', look: 'circle', seed: 8 });
slot('star-glow', 'star-gl', 'glow', { blend: 'additive', color: OFF }); slot('star', 'star-spin', 'star', { color: OFF });
bone('burst', 'L-ground');
const burst = (n, o) => particles(n, 'burst', { emitting: false, rate: 0, maxParticles: 400, duration: 600, loop: false, shape: 'circle', x: 0, y: 0, radius: 12, rotation: 90, angle: 360, space: 'local', blend: 'additive', look: 'spark', stretch: .05, ...o });
burst('b1', { lifetime: [.4, 1.1], speed: [150, 620], gravity: 900, drag: 1.2, startSize: [6, 13], endSize: [1, 3], colors: [{ t: 0, color: '#fff8d0ff' }, { t: 1, color: '#ff9a3c00' }], seed: 2 });
burst('b2', { lifetime: [.7, 2], speed: [200, 1100], gravity: 260, drag: 1.7, startSize: [7, 16], endSize: [1, 4], colors: [{ t: 0, color: '#fffbe0ff' }, { t: .5, color: '#ffd45cff' }, { t: 1, color: '#ff9a3c00' }], seed: 5 });
for (let x = -480; x < 2700; x += rnd(160, 260)) flower(Math.round(x), rnd(-165, -85), rnd(.8, 1.15));
particles('petals', 'sky', { emitting: false, rate: 14, maxParticles: 140, duration: 5, loop: true, shape: 'box', x: 300, y: 500, width: 2300, height: 260, rotation: -120, angle: 30, space: 'world', lifetime: [5, 8], speed: [60, 130], gravity: 14, drag: .05, startSize: [16, 30], endSize: [14, 24], startRotation: [0, 360], endRotation: [200, 600], angularVelocity: [-60, 60], colors: [{ t: 0, color: OFF }, { t: .12, color: '#ffffffff' }, { t: .85, color: '#ffffffff' }, { t: 1, color: OFF }], blend: 'normal', look: 'image', image: 'f1', seed: 9 });
bone('L-fore', 'cam', 0, -PY); slot('fore-n', 'L-fore', 'fore-n', { x: 1650, y: -120 }); slot('fore-d', 'L-fore', 'fore-d', { x: 1650, y: -120, color: OFF });
bone('vig', null, 0, 340); slot('vignette', 'vig', 'vignette');
A('addSlot', { name: 'flash', bone: 'sky', color: OFF }); A('addShape', { slot: 'flash', shape: 'rect', width: 2400, height: 1400, fill: '#fff6d8' });
// ---- ids = names
const doc = S.doc ?? S.document; let js = JSON.stringify(doc);
const k = doc.skeleton;
for (const list of [doc.images, k.bones, k.slots, k.ik, k.physics]) for (const it of list) if (it.id !== it.name) js = js.replaceAll(`"${it.id}"`, JSON.stringify(it.name));
const d = JSON.parse(js); const round = v => typeof v === 'number' ? Math.round(v * 1e4) / 1e4 : Array.isArray(v) ? v.map(round) : v && typeof v === 'object' ? Object.fromEntries(Object.entries(v).map(([a, b]) => [a, round(b)])) : v;
fs.writeFileSync(path.join(assets, 'stage.json'), JSON.stringify(round(d)));
console.log('bones', k.bones.length, 'slots', k.slots.length, 'flowers', fi, 'back', back, fs.statSync(path.join(assets, 'stage.json')).size, 'bytes');
