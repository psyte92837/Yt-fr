// SPDX-FileCopyrightText: 2026 Lumen contributors
// SPDX-License-Identifier: GPL-3.0-or-later
// Art of the Studio "Bones" screen: every part is drawn here as SVG and saved as PNG (needs Playwright + Chromium).
// node tools/bones/art.mjs <out dir>   then   python3 tools/bones/pack.py <out dir>   and   node tools/bones/rig.mjs
import { createRequire } from 'module'; import fs from 'fs';
const require=createRequire(import.meta.url); let pw; try{pw=require('playwright')}catch{pw=createRequire('/opt/node22/lib/node_modules/')('playwright')}
let s=7; const R=(a=1,b)=>{s=(s*1664525+1013904223)>>>0;const r=s/4294967296;return b===undefined?r*a:a+r*(b-a)};
const OUT=process.argv[2]||'art';fs.mkdirSync(OUT,{recursive:true});
const parts={}; const P=(n,w,h,body,res=1)=>parts[n]={w,h,res,svg:`<svg xmlns="http://www.w3.org/2000/svg" width="${w}" height="${h}" viewBox="0 0 ${w} ${h}">${body}</svg>`};
const lg=(id,stops,x2=0,y2=1)=>`<linearGradient id="${id}" x1="0" y1="0" x2="${x2}" y2="${y2}">${stops.map(([o,c,a=1])=>`<stop offset="${o}" stop-color="${c}" stop-opacity="${a}"/>`).join('')}</linearGradient>`;
const rg=(id,stops)=>`<radialGradient id="${id}">${stops.map(([o,c,a=1])=>`<stop offset="${o}" stop-color="${c}" stop-opacity="${a}"/>`).join('')}</radialGradient>`;
// --- sky
{const W=2400,H=1400;let st='';for(let i=0;i<420;i++){const y=R(H*.75);st+=`<circle cx="${R(W)}" cy="${y}" r="${R(.6,2.3)}" fill="#dfe8ff" opacity="${R(.25,.95)*(1-y/H)}"/>`}
P('sky-n',W,H,`<defs>${lg('g',[[0,'#070b24'],[.45,'#16204d'],[.75,'#33407c'],[1,'#50589a']])}</defs><rect width="${W}" height="${H}" fill="url(#g)"/>${st}`);
let cl='';for(let i=0;i<9;i++){const x=R(W),y=R(330,760),w=R(180,420);for(let j=0;j<7;j++)cl+=`<ellipse cx="${x+R(-w/2,w/2)}" cy="${y+R(-9,9)}" rx="${R(w*.2,w*.45)}" ry="${R(7,20)}" fill="#fff1dc" opacity=".3"/>`}
P('sky-d',W,H,`<defs>${lg('g',[[0,'#4f7fd0'],[.35,'#93b4ea'],[.55,'#ffc9a8'],[.72,'#ffdf9e'],[1,'#fff0c4']])}</defs><rect width="${W}" height="${H}" fill="url(#g)"/>${cl}`)}
P('moon',260,260,`<defs>${rg('g',[[0,'#cdd9ff',.55],[.5,'#9fb3ff',.18],[1,'#9fb3ff',0]])}<mask id="m"><rect width="260" height="260" fill="#fff"/><circle cx="152" cy="114" r="48" fill="#000"/></mask></defs><circle cx="130" cy="130" r="130" fill="url(#g)"/><circle cx="130" cy="130" r="54" fill="#f3f5ff" mask="url(#m)"/>`);
P('sun',900,900,`<defs>${rg('g',[[0,'#fffbe6'],[.13,'#fff3bf'],[.16,'#ffe08a',.75],[.45,'#ffc26e',.28],[1,'#ffb45e',0]])}</defs><circle cx="450" cy="450" r="450" fill="url(#g)"/>`);
P('glow',512,512,`<defs>${rg('g',[[0,'#fff6cf',1],[.12,'#ffe48f',.75],[.4,'#ffc04a',.25],[1,'#ff9d2a',0]])}</defs><circle cx="256" cy="256" r="256" fill="url(#g)"/>`);
P('pool',900,160,`<defs>${rg('g',[[0,'#ffe79a',.8],[.5,'#ffc65a',.3],[1,'#ff9d2a',0]])}</defs><ellipse cx="450" cy="80" rx="450" ry="80" fill="url(#g)"/>`);
P('shadow',260,50,`<defs>${rg('g',[[0,'#05081c',.6],[.6,'#05081c',.3],[1,'#05081c',0]])}</defs><ellipse cx="130" cy="25" rx="130" ry="25" fill="url(#g)"/>`);
P('vignette',1920,1080,`<defs><radialGradient id="g" r=".75"><stop offset=".55" stop-color="#03051a" stop-opacity="0"/><stop offset="1" stop-color="#03051a" stop-opacity=".62"/></radialGradient></defs><rect width="1920" height="1080" fill="url(#g)"/>`);
// --- landscape layers, night + dawn share the same shapes
const ridge=(W,H,base,amps)=>{const ph=amps.map(()=>R(6.28));return x=>base+amps.reduce((a,[A,L],i)=>a+A*Math.sin(x/L+ph[i]),0)};
const area=(f,W,H,step=8)=>{let d=`M0 ${H}`;for(let x=0;x<=W;x+=step)d+=`L${x} ${f(x).toFixed(1)}`;return d+`L${W} ${H}Z`};
const pine=(x,y,h,c,c2)=>{let d='';for(let k=0;k<4;k++){const w=h*(.13+.075*k),t=y-h+h*.2*k,b=t+h*.36;d+=`<path d="M${x} ${t}Q${x+w*.35} ${(t+b)/2+h*.04} ${x+w} ${b}Q${x} ${b+h*.05} ${x-w} ${b}Q${x-w*.35} ${(t+b)/2+h*.04} ${x} ${t}" fill="${c}"/><path d="M${x} ${t}Q${x+w*.35} ${(t+b)/2+h*.04} ${x+w} ${b}Q${x+w*.5} ${b+h*.03} ${x+w*.2} ${b+h*.03}Z" fill="${c2}" opacity=".55"/>`}return `<rect x="${x-h*.025}" y="${y-h*.12}" width="${h*.05}" height="${h*.16}" fill="${c}"/>`+d};
const both=(n,W,H,fn)=>{const s0=s;s=s0;P(n+'-n',W,H,fn(0));s=s0;P(n+'-d',W,H,fn(1))};
both('far',2700,620,d=>{let o='';const cs=d?[['#b7a8d6','#f5c6b8'],['#8f93cc','#e2b7bd']]:[['#2b3570','#3f4a88'],['#212a60','#333e7b']];
 [[210,[[90,210],[45,83],[14,31]]],[330,[[60,160],[34,67],[10,23]]]].forEach(([b,a],i)=>{const f=ridge(0,0,b,a);o+=`<defs>${lg('g'+i,[[0,cs[i][0]],[1,cs[i][1]]])}</defs><path d="${area(f,2700,620)}" fill="url(#g${i})"/>`});return o});
both('mid',3300,620,d=>{let o='';const f=ridge(0,0,250,[[38,330],[16,120]]),g=ridge(0,0,350,[[30,260],[12,90]]);
 const A=d?['#6f9a86','#a9c08c']:['#17235a','#26346f'],B=d?['#4f8a68','#86b36c']:['#101a47','#1c2a60'];
 o+=`<defs>${lg('a',[[.3,A[0]],[1,A[1]]])}${lg('b',[[.4,B[0]],[1,B[1]]])}</defs>`;
 for(let x=20;x<3300;x+=R(24,85))o+=pine(x,f(x)+8,R(80,170),d?'#5d8a7c':'#141f52',d?'#c7c88c':'#2a3878');
 o+=`<path d="${area(f,3300,620)}" fill="url(#a)"/>`;
 // houses with lit windows
 for(const x of [900,1010,2150,2290,2380]){const y=g(x)+6,w=62,h=48;o+=`<path d="M${x-w/2-9} ${y-h}L${x} ${y-h-38}L${x+w/2+9} ${y-h}Z" fill="${d?'#c4604e':'#1a1f4c'}"/><rect x="${x-w/2}" y="${y-h}" width="${w}" height="${h+20}" fill="${d?'#f6e3c0':'#242c62'}"/><rect x="${x-18}" y="${y-h+13}" width="14" height="16" rx="2" fill="${d?'#8bb4d8':'#ffd37a'}"/><rect x="${x+5}" y="${y-h+13}" width="14" height="16" rx="2" fill="${d?'#8bb4d8':'#ffd37a'}"/>`}
 for(let x=60;x<3300;x+=R(70,260))if(![900,1010,2150,2290,2380].some(h=>Math.abs(h-x)<75))o+=pine(x,g(x)+10,R(120,235),d?'#3f7a63':'#0d1640',d?'#a6bf6e':'#202e68');
 return o+`<path d="${area(g,3300,620)}" fill="url(#b)"/>`});
const blade=(x,y,h,l,c,w=5)=>`<path d="M${x-w/2} ${y}Q${x+l*.2} ${y-h*.6} ${x+l} ${y-h}Q${x+l*.45} ${y-h*.5} ${x+w/2} ${y}Z" fill="${c}"/>`;
both('ground',4400,440,d=>{const T=70;const c=d?['#8fc25a','#4c8a48','#2f6440']:['#22336d','#142052','#0b1238'];
 let o=`<defs>${lg('a',[[0,c[0]],[.25,c[1]],[1,c[2]]])}</defs>`;
 const bc=d?['#79b34e','#9ccb5e','#5f9f49']:['#1b2b61','#28397a','#16244f'];
 for(let x=0;x<4400;x+=R(5,15))o+=blade(x,T+6,R(9,34),R(-9,11),bc[Math.floor(R(3))]);
 o+=`<rect y="${T}" width="4400" height="${440-T}" fill="url(#a)"/><rect y="${T+6}" width="4400" height="66" fill="${d?'#f1d9a0':'#3b4a8c'}" opacity="${d?.75:.55}"/><path d="M0 ${T+6}H4400v7H0Z" fill="${d?'#fff0c4':'#5666a8'}" opacity=".6"/>`;
 for(let i=0;i<220;i++){o+=`<ellipse cx="${R(4400)}" cy="${R(T+18,T+66)}" rx="${R(4,15)}" ry="${R(2,5)}" fill="${d?'#d3b277':'#2c3a78'}" opacity=".7"/>`}
 for(let i=0;i<650;i++){const y=R(T+92,430);o+=blade(R(4400),y,R(14,44),R(-13,13),bc[Math.floor(R(3))],6)}
 for(let x=0;x<4400;x+=R(5,14))o+=blade(x,T+84,R(9,24),R(-8,8),bc[Math.floor(R(3))]);
 return o});
both('fore',5600,300,d=>{let o='';const c=d?['#1f5a3a','#2b6b41','#184a33']:['#050922','#080d2c','#04071b'];for(let i=0;i<17;i++){const cx=R(5600);for(let j=0;j<26;j++)o+=blade(cx+R(-130,130),300,R(70,235),R(-65,65),c[Math.floor(R(3))],15)}return `<g filter="url(#f)"><defs><filter id="f"><feGaussianBlur stdDeviation="3"/></filter></defs>${o}</g>`});
// --- flowers
[['f1','#ff7f8f','#ffd36a'],['f2','#ffffff','#ffc13d'],['f3','#b58cff','#ffe58a']].forEach(([n,c,m])=>{let p='';for(let i=0;i<7;i++)p+=`<ellipse cx="50" cy="27" rx="12.5" ry="22" fill="${c}" stroke="#00000018" stroke-width="1.5" transform="rotate(${i*360/7} 50 50)"/>`;P(n,100,100,p+`<circle cx="50" cy="50" r="13" fill="${m}"/><circle cx="46" cy="46" r="5" fill="#fff" opacity=".5"/>`)});
P('stem',50,100,`<path d="M25 100Q20 50 25 0" stroke="#3d8a48" stroke-width="6" fill="none"/><path d="M24 66Q2 58 4 38Q24 42 24 66M24 80Q46 72 45 52Q26 58 24 80" fill="#55a556"/>`);
// --- robot (drawn at 2x)
const O='#1d2348', body=lg('b',[[0,'#fffaf0'],[.55,'#f1e4d2'],[1,'#cdb8b4']],.35,1), teal=lg('t',[[0,'#6fe0d2'],[1,'#2e9aa8']],.3,1);
P('head',250,196,`<defs>${body}${lg('v',[[0,'#1b2350'],[1,'#0d1233']])}${teal}</defs><rect x="4" y="72" width="26" height="62" rx="12" fill="url(#t)" stroke="${O}" stroke-width="5"/><rect x="220" y="72" width="26" height="62" rx="12" fill="url(#t)" stroke="${O}" stroke-width="5"/><rect x="18" y="8" width="214" height="180" rx="72" fill="url(#b)" stroke="${O}" stroke-width="6"/><path d="M44 58Q60 24 104 20" stroke="#fff" stroke-width="9" stroke-linecap="round" fill="none" opacity=".9"/><path d="M36 140Q58 178 125 180Q192 178 214 140Q196 166 125 167Q56 166 36 140" fill="#a88f9c" opacity=".35"/>`,2);
P('visor',186,118,`<defs>${lg('v',[[0,'#232d66'],[1,'#0c1130']])}</defs><rect x="3" y="3" width="180" height="112" rx="50" fill="url(#v)" stroke="${O}" stroke-width="5"/><path d="M28 40Q36 16 66 13" stroke="#8fa2ff" stroke-width="6" stroke-linecap="round" fill="none" opacity=".55"/>`,2);
const eye=(n,b)=>P(n,60,60,`<defs><filter id="f" x="-50%" y="-50%" width="200%" height="200%"><feGaussianBlur stdDeviation="4"/></filter></defs><g filter="url(#f)" opacity=".7">${b}</g>${b}`,2);
eye('eye','<ellipse cx="30" cy="30" rx="12" ry="17" fill="#7ff5ff"/><circle cx="34" cy="23" r="4" fill="#fff"/>');
eye('eye-wide','<circle cx="30" cy="30" r="19" fill="#7ff5ff"/><circle cx="30" cy="30" r="9" fill="#14306a"/><circle cx="35" cy="24" r="5" fill="#fff"/>');
eye('eye-happy','<path d="M13 38Q30 10 47 38" stroke="#ffe48a" stroke-width="8" stroke-linecap="round" fill="none"/>');
eye('m-flat','<path d="M21 30H39" stroke="#7ff5ff" stroke-width="5" stroke-linecap="round"/>');
eye('m-o','<ellipse cx="30" cy="30" rx="7" ry="9" fill="none" stroke="#7ff5ff" stroke-width="5"/>');
eye('m-smile','<path d="M15 22Q30 46 45 22Z" fill="#ffe48a" stroke="#ffe48a" stroke-width="5" stroke-linejoin="round"/>');
P('torso',160,160,`<defs>${body}${teal}</defs><path d="M34 14H126Q150 16 148 58L142 116Q138 154 80 154Q22 154 18 116L12 58Q10 16 34 14Z" fill="url(#b)" stroke="${O}" stroke-width="6"/><path d="M17 108Q80 128 143 108L141 122Q134 152 80 152Q26 152 19 122Z" fill="url(#t)"/><circle cx="92" cy="72" r="21" fill="#232d66" stroke="${O}" stroke-width="5"/><path d="M36 30Q30 44 31 64" stroke="#fff" stroke-width="7" stroke-linecap="round" fill="none"/>`,2);
P('core',60,60,`<defs>${rg('g',[[0,'#fff'],[.4,'#8ff7ff'],[1,'#2aa7c8']])}</defs><circle cx="30" cy="30" r="14" fill="url(#g)"/>`,2);
P('pack',80,116,`<defs>${teal}</defs><rect x="4" y="4" width="72" height="108" rx="24" fill="url(#t)" stroke="${O}" stroke-width="6"/><path d="M12 44H70M12 74H70" stroke="${O}" stroke-width="4" opacity=".5"/>`,2);
const limb=(n,L,w,g)=>P(n,L+w,w,`<defs>${lg('l',g)}</defs><rect x="3" y="3" width="${L+w-6}" height="${w-6}" rx="${w/2-3}" fill="url(#l)" stroke="${O}" stroke-width="5"/>`,2);
limb('upper',56,30,[[0,'#59608f'],[1,'#3a4070']]);limb('fore',52,36,[[0,'#fffaf0'],[1,'#d8c5bd']]);
limb('thigh',62,34,[[0,'#59608f'],[1,'#3a4070']]);limb('shin',62,44,[[0,'#fffaf0'],[1,'#d8c5bd']]);
P('hand',58,58,`<defs>${teal}</defs><circle cx="29" cy="29" r="22" fill="url(#t)" stroke="${O}" stroke-width="5"/><path d="M40 14Q56 8 53 24" fill="url(#t)" stroke="${O}" stroke-width="5" stroke-linecap="round"/>`,2);
P('foot',104,56,`<defs>${teal}</defs><path d="M10 50Q4 8 44 8Q92 10 98 42Q99 50 90 51H18Q11 51 10 50Z" fill="url(#t)" stroke="${O}" stroke-width="5"/><path d="M9 44H98" stroke="${O}" stroke-width="5" opacity=".6"/><path d="M26 22Q34 14 48 16" stroke="#d8fff8" stroke-width="5" stroke-linecap="round" fill="none"/>`,2);
P('scarf',220,56,`<defs>${lg('g',[[0,'#ff6b5e'],[1,'#c9304d']])}</defs><path d="M4 12Q60 2 120 8T214 6L206 20L217 28L206 37L214 50Q170 46 120 50T4 42Z" fill="url(#g)" stroke="${O}" stroke-width="5" stroke-linejoin="round"/><path d="M160 9L156 47M180 8L177 47" stroke="#ffd7a0" stroke-width="7"/>`,2);
P('collar',150,48,`<defs>${lg('g',[[0,'#ff7d6b'],[1,'#c9304d']])}</defs><rect x="4" y="4" width="142" height="40" rx="20" fill="url(#g)" stroke="${O}" stroke-width="5"/><path d="M22 16H100" stroke="#ffc0ae" stroke-width="5" stroke-linecap="round" opacity=".8"/>`,2);
P('ant',34,14,`<rect x="1" y="2" width="32" height="10" rx="5" fill="#59608f" stroke="${O}" stroke-width="3"/>`,2);
const bulb=(n,a,b)=>P(n,64,64,`<defs>${rg('g',[[0,a],[1,b]])}</defs><circle cx="32" cy="32" r="25" fill="url(#g)" stroke="${O}" stroke-width="5"/><path d="M18 27Q22 16 32 15" stroke="#fff" stroke-width="5" stroke-linecap="round" fill="none" opacity=".75"/>`,2);
bulb('bulb-off','#66709f','#39416f');bulb('bulb-on','#fffbe0','#ffc637');
{const p=[];for(let i=0;i<10;i++){const r=i%2?23:48,a=-Math.PI/2+i*Math.PI/5;p.push(`${60+r*Math.cos(a)},${60+r*Math.sin(a)}`)}
P('star',120,120,`<defs>${rg('g',[[0,'#fffde8'],[.6,'#ffe270'],[1,'#ffb92e']])}</defs><polygon points="${p.join(' ')}" fill="url(#g)" stroke="#ffb92e" stroke-width="15" stroke-linejoin="round"/><polygon points="${p.join(' ')}" fill="url(#g)" stroke="#ffe270" stroke-width="7" stroke-linejoin="round"/><ellipse cx="51" cy="60" rx="4.5" ry="7" fill="#7a4310"/><ellipse cx="70" cy="60" rx="4.5" ry="7" fill="#7a4310"/><path d="M54 72Q60 79 67 72" stroke="#7a4310" stroke-width="3.5" fill="none" stroke-linecap="round"/>`,2)}
const b=await pw.chromium.launch();const meta={};
for(const res of [1,2]){const pg=await b.newPage({viewport:{width:5600,height:1400},deviceScaleFactor:res});
 for(const [n,p] of Object.entries(parts)){if(p.res!==res)continue;await pg.setContent(`<body style="margin:0;background:transparent">${p.svg.replace('<svg','<svg style="display:block"')}`);await pg.screenshot({path:`${OUT}/${n}.png`,omitBackground:true,clip:{x:0,y:0,width:p.w,height:p.h}});meta[n]=[p.w,p.h]}}
fs.writeFileSync(OUT+'/meta.json',JSON.stringify(meta));
await b.close();
