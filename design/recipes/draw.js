// Tarif resimlerini çizer: node design/recipes/draw.js [tarif…]
// Zemin saydamdır; kartın rengini uygulamadaki tasarım verir. Çizimler bu dosyada kodla yapılır, dışarıdan görsel kullanılmaz.
const { writeFileSync } = require('node:fs');
const { resolve } = require('node:path');
const { chromium } = require('playwright');

const W = 800, H = 600, CX = 400, CY = 300;
let seed = 1;
const rnd = () => ((seed = (seed * 16807) % 2147483647) / 2147483647);
const between = (a, b) => a + rnd() * (b - a);
const any = (list) => list[Math.floor(rnd() * list.length)];
const times = (n, f) => Array.from({ length: n }, (_, i) => f(i)).join('');
const at = (x, y, body, turn = 0, size = 1) => `<g transform="translate(${x.toFixed(1)} ${y.toFixed(1)}) rotate(${turn.toFixed(1)}) scale(${size})">${body}</g>`;
const ell = (rx, ry, fill, more = '') => `<ellipse rx="${rx}" ry="${ry}" fill="${fill}" ${more}/>`;
const dot = (x, y, r, fill, more = '') => `<circle cx="${x.toFixed(1)}" cy="${y.toFixed(1)}" r="${r}" fill="${fill}" ${more}/>`;
const path = (d, fill, more = '') => `<path d="${d}" fill="${fill}" ${more}/>`;
const line = (d, color, width, more = '') => `<path d="${d}" fill="none" stroke="${color}" stroke-width="${width}" stroke-linecap="round" stroke-linejoin="round" ${more}/>`;

/** Daire içine, birbirine `gap` kadar yaklaşmayan noktalar. */
function spots(n, r, gap, x = CX, y = CY, flat = 1) {
  const found = [];
  for (let tries = 0; found.length < n && tries < n * 60; tries++) {
    const a = rnd() * 2 * Math.PI, d = Math.sqrt(rnd()) * r, p = [x + d * Math.cos(a), y + d * Math.sin(a) * flat];
    if (found.every((q) => Math.hypot(p[0] - q[0], p[1] - q[1]) > gap)) found.push(p);
  }
  return found;
}
const scatter = (n, r, gap, piece, x, y, flat) => spots(n, r, gap, x, y, flat).map(([a, b]) => at(a, b, piece(), rnd() * 360)).join('');
/** Bir yay boyunca dizili parçalar; açı derece, parça dışa bakar. */
const arc = (n, r, from, to, piece, x = CX, y = CY) => times(n, (i) => {
  const a = ((from + ((to - from) * i) / Math.max(n - 1, 1)) * Math.PI) / 180;
  return at(x + r * Math.cos(a), y + r * Math.sin(a), piece(i), (a * 180) / Math.PI + 90);
});

// Tabak ve kaseler
const shade = (r, x = CX, y = CY) => `<ellipse cx="${x}" cy="${y + 14}" rx="${r}" ry="${r}" fill="#0B1E22" opacity=".22" filter="url(#soft)"/>`;
const plate = (r = 262, color = '#FDFBF6', rim = '#E6DFD2', x = CX, y = CY) =>
  shade(r, x, y) + dot(x, y, r, color) + dot(x, y, r - 3, 'none', `stroke="${rim}" stroke-width="5"`) + dot(x, y, r * 0.76, rim, 'opacity=".35"') + dot(x, y + 3, r * 0.74, color);
const bowl = (r, outer, food, x = CX, y = CY) =>
  shade(r, x, y) + dot(x, y, r, outer) + dot(x, y, r - 9, '#FFFFFF', 'opacity=".28"') + dot(x, y, r - 16, '#000000', 'opacity=".16"') + dot(x, y + 4, r - 20, food);
const board = (w = 620, h = 430) =>
  `<rect x="${CX - w / 2}" y="${CY - h / 2 + 14}" width="${w}" height="${h}" rx="46" fill="#0B1E22" opacity=".22" filter="url(#soft)"/><rect x="${CX - w / 2}" y="${CY - h / 2}" width="${w}" height="${h}" rx="46" fill="#D9A56B"/>` +
  times(7, (i) => line(`M${CX - w / 2 + 34} ${CY - h / 2 + 40 + i * (h - 70) / 6} q ${w / 4} ${i % 2 ? 14 : -12} ${w / 2} 0 t ${w / 2 - 68} 0`, '#C48E54', 3, 'opacity=".55"'));

// Malzemeler; hepsi (0,0) çevresinde çizilir.
const P = {
  leaf: (l = 34, c = '#4E9B47', v = '#8CCB72') => path(`M0 ${-l} C ${l * 0.75} ${-l * 0.5} ${l * 0.6} ${l * 0.7} 0 ${l} C ${-l * 0.6} ${l * 0.7} ${-l * 0.75} ${-l * 0.5} 0 ${-l}Z`, c) + line(`M0 ${-l * 0.75} L0 ${l * 0.95} M0 0 L${l * 0.3} ${-l * 0.3} M0 0 L${-l * 0.3} ${-l * 0.3}`, v, 2.4),
  spinach: () => P.leaf(between(26, 38), any(['#2F7D3B', '#3C8F45', '#27693A']), '#6DB765'),
  parsley: (s = 1) => `<g transform="scale(${s})">` + line('M0 20 L0 0', '#5FA04E', 4) + [[0, -9], [-11, 0], [11, 0], [-7, -13], [7, -13]].map(([x, y]) => dot(x, y, 8, any(['#4FA04A', '#5DB255']))).join('') + '</g>',
  dill: () => line('M0 24 Q 3 0 0 -24', '#5E9C4B', 2.5) + times(6, (i) => line(`M0 ${18 - i * 7} l${11 - i} ${-8} M0 ${18 - i * 7} l${-(11 - i)} ${-8}`, '#6DB058', 2)),
  rocket: () => path('M0 -40 C 10 -34 12 -24 6 -20 C 18 -18 18 -6 7 -4 C 18 0 14 14 4 14 L 3 40 L -3 40 L -4 14 C -14 14 -18 0 -7 -4 C -18 -6 -18 -18 -6 -20 C -12 -24 -10 -34 0 -40Z', any(['#5AA244', '#4B8F3B'])) + line('M0 -30 L0 38', '#A7D486', 2.4),
  tomato: (r = 40) => dot(0, 0, r, '#D8372B') + dot(0, 0, r * 0.88, '#F0604A') + times(6, (i) => at(0, 0, `<g transform="translate(0 ${-r * 0.5})">${ell(r * 0.2, r * 0.27, '#C92F26')}${ell(r * 0.05, r * 0.09, '#FFE08A', `cx="${-r * 0.07}"`)}${ell(r * 0.05, r * 0.09, '#FFE08A', `cx="${r * 0.08}" cy="${r * 0.05}"`)}</g>`, i * 60)) + dot(0, 0, r * 0.13, '#F9A58F'),
  cherry: (r = 26) => dot(2, 4, r, '#A81F1B', 'opacity=".5"') + dot(0, 0, r, '#E2402F') + ell(r * 0.3, r * 0.18, '#FFFFFF', `cx="${-r * 0.35}" cy="${-r * 0.4}" opacity=".7"`),
  cubeTomato: () => `<rect x="-13" y="-12" width="26" height="24" rx="7" fill="#E04A38"/><rect x="-9" y="-9" width="11" height="6" rx="3" fill="#FF9A85"/>`,
  cucumber: (r = 34) => dot(0, 0, r, '#3E8B41') + dot(0, 0, r * 0.88, '#CBE8A6') + dot(0, 0, r * 0.62, '#DFF3C2') + times(8, (i) => at(0, 0, ell(r * 0.05, r * 0.13, '#A9CF7F', `cy="${-r * 0.4}"`), i * 45)),
  cubeCucumber: () => `<rect x="-12" y="-11" width="24" height="22" rx="5" fill="#CDE8A9"/><rect x="-12" y="-11" width="24" height="6" rx="3" fill="#4C9A4B"/>`,
  onion: (r = 24) => dot(0, 0, r, 'none', 'stroke="#9C4A86" stroke-width="5"') + dot(0, 0, r - 7, 'none', 'stroke="#E9CFE2" stroke-width="5"'),
  egg: (r = 38) => ell(r, r * 1.22, '#FFFFFF', 'stroke="#E7E0D3" stroke-width="2"') + dot(0, 4, r * 0.56, '#F6A723') + dot(-4, 0, r * 0.4, '#FFC24A'),
  eggYolk: (r = 40) => path(`M${-r * 1.5} 0 C ${-r * 1.7} ${-r} ${-r * 0.6} ${-r * 1.7} ${r * 0.2} ${-r * 1.4} C ${r * 1.4} ${-r * 1.5} ${r * 1.9} ${-r * 0.2} ${r * 1.4} ${r * 0.6} C ${r} ${r * 1.7} ${-r * 0.4} ${r * 1.4} ${-r * 0.8} ${r * 1.2} C ${-r * 1.5} ${r} ${-r * 1.4} ${r * 0.4} ${-r * 1.5} 0Z`, '#FFF8E6') + dot(0, 0, r * 0.68, '#F7A41D') + ell(r * 0.2, r * 0.12, '#FFFFFF', `cx="${-r * 0.22}" cy="${-r * 0.28}" opacity=".75"`),
  bread: (c = '#C98B4B', crumb = '#E9C48F') => path('M-62 -34 C -74 -66 -30 -76 0 -70 C 30 -76 74 -66 62 -34 L 58 50 Q 56 64 40 64 L -40 64 Q -56 64 -58 50Z', c) + path('M-52 -32 C -60 -56 -26 -64 0 -59 C 26 -64 60 -56 52 -32 L 48 46 Q 47 54 36 54 L -36 54 Q -47 54 -48 46Z', crumb) + times(16, () => ell(between(1.6, 4), between(1.4, 3), c, `cx="${between(-40, 40)}" cy="${between(-46, 44)}" opacity=".45"`)),
  olive: () => ell(15, 18, '#3B2F45') + ell(5, 7, '#8E5A4A') + ell(4, 3, '#FFFFFF', 'cx="-6" cy="-9" opacity=".5"'),
  cheese: (s = 22) => `<rect x="${-s}" y="${-s + 4}" width="${2 * s}" height="${2 * s}" rx="6" fill="#DDD6C5"/><rect x="${-s}" y="${-s}" width="${2 * s}" height="${2 * s - 4}" rx="6" fill="#FFFDF6"/>`,
  crumb: () => path(`M-9 -4 Q -4 -11 4 -8 Q 12 -6 9 3 Q 5 10 -3 8 Q -11 6 -9 -4Z`, any(['#FFFDF6', '#F6F0E2'])),
  chickpea: (c = ['#E7BF77', '#DDB067', '#EFCB8A']) => dot(1, 3, 14, '#A97B36', 'opacity=".45"') + path('M-13 1 C -14 -12 0 -16 7 -12 C 16 -8 15 8 6 13 C -4 17 -13 11 -13 1Z', any(c)) + line('M4 -11 Q 0 -4 3 2', '#B98A44', 2.2, 'opacity=".7"'),
  bean: () => path('M-18 -3 C -17 -13 16 -14 18 -2 C 18 9 8 11 3 6 C -2 3 -4 6 -8 9 C -15 11 -19 5 -18 -3Z', any(['#FBF3DF', '#F1E5C8'])),
  strawberry: () => path('M0 32 C -28 16 -30 -14 -14 -24 Q 0 -30 14 -24 C 30 -14 28 16 0 32Z', '#E23A44') + path('M0 21 C -15 11 -18 -8 -9 -14 Q 0 -18 9 -14 C 18 -8 15 11 0 21Z', '#FF9C97') + path('M0 12 C -6 6 -7 -3 0 -8 C 7 -3 6 6 0 12Z', '#FFE3DE') + path('M-15 -23 L-6 -33 L0 -25 L7 -34 L15 -23 Q 0 -29 -15 -23Z', '#58A348'),
  blueberry: () => dot(1, 3, 17, '#1C2752', 'opacity=".4"') + dot(0, 0, 17, any(['#3C4C8F', '#33427F', '#465AA3'])) + path('M-6 -5 L-1 -8 L0 -13 L4 -8 L9 -8 L6 -3 L8 3 L2 1 L-4 4 L-4 -1Z', '#26326A') + ell(4, 3, '#FFFFFF', 'cx="-8" cy="-8" opacity=".35"'),
  walnut: () => path('M-20 0 C -22 -14 -8 -18 -2 -13 C 6 -20 22 -13 20 0 C 22 13 8 18 1 13 C -8 19 -22 13 -20 0Z', '#B07A44') + line('M-1 -12 Q 3 0 0 12 M-13 -8 Q -7 -2 -14 6 M13 -8 Q 6 0 13 7 M-8 -11 Q -4 -4 -7 0 M8 -11 Q 5 -4 8 1', '#7E5228', 2.6),
  almond: () => path('M0 -22 C 13 -8 13 12 0 20 C -13 12 -13 -8 0 -22Z', '#B9743A') + line('M0 -15 L0 14 M-5 -8 L-5 9 M5 -8 L5 9', '#93551F', 1.6),
  apple: (r = 60) => path(`M0 ${-r} C ${r * 0.75} ${-r * 1.05} ${r * 0.95} ${r * 0.5} 0 ${r * 0.95} C ${-r * 0.95} ${r * 0.5} ${-r * 0.75} ${-r * 1.05} 0 ${-r}Z`, '#CF3B36') + path(`M0 ${-r * 0.86} C ${r * 0.62} ${-r * 0.92} ${r * 0.8} ${r * 0.44} 0 ${r * 0.82} C ${-r * 0.8} ${r * 0.44} ${-r * 0.62} ${-r * 0.92} 0 ${-r * 0.86}Z`, '#FFF4D9') + ell(r * 0.17, r * 0.27, '#EFD9A6') + ell(r * 0.06, r * 0.12, '#6E3F1E', `cx="${-r * 0.06}"`) + ell(r * 0.06, r * 0.12, '#6E3F1E', `cx="${r * 0.08}" cy="${r * 0.04}"`),
  appleCube: () => `<rect x="-14" y="-13" width="28" height="26" rx="6" fill="#FFF1CF"/><rect x="-14" y="-13" width="28" height="7" rx="3.5" fill="#D2433B"/>`,
  carrotStick: (l = 100) => `<rect x="-9" y="${-l / 2}" width="18" height="${l}" rx="7" fill="#EE7F22"/><rect x="-5" y="${-l / 2 + 6}" width="6" height="${l - 12}" rx="3" fill="#FFAB57"/>`,
  cucumberStick: (l = 100) => `<rect x="-10" y="${-l / 2}" width="20" height="${l}" rx="7" fill="#D5EDB2"/><rect x="-10" y="${-l / 2}" width="6" height="${l}" rx="3" fill="#3F8E42"/>`,
  carrotCube: () => `<rect x="-14" y="-13" width="28" height="26" rx="7" fill="#EC7A1E"/><rect x="-10" y="-9" width="13" height="7" rx="3.5" fill="#FFB061"/>`,
  sweetPotato: () => `<rect x="-19" y="-17" width="38" height="34" rx="8" fill="#D9651B"/><rect x="-14" y="-13" width="20" height="9" rx="4.5" fill="#F79A4C"/>`,
  carrotShred: () => line(`M-16 0 Q 0 ${between(-14, 14)} 16 0`, any(['#F08A2C', '#E97818', '#F7A04A']), 5),
  lemon: (r = 36) => dot(0, 0, r, '#F2C21B') + dot(0, 0, r * 0.88, '#FFF6CF') + times(8, (i) => at(0, 0, path(`M0 ${-r * 0.1} L${-r * 0.24} ${-r * 0.7} Q 0 ${-r * 0.86} ${r * 0.24} ${-r * 0.7}Z`, '#FBDD5C'), i * 45)),
  broccoli: (s = 1) => `<g transform="scale(${s})">` + path('M-9 8 L-12 38 Q 0 44 12 38 L9 8Z', '#A9CC78') + [[-22, -2], [22, -2], [0, -18], [-13, -18], [14, -18], [0, 2]].map(([x, y]) => dot(x, y, 17, any(['#2F7A3A', '#3A8A43', '#27692F']))).join('') + times(12, () => dot(between(-26, 26), between(-28, 8), 3, '#6DB45F')) + '</g>',
  salmon: () => path('M-120 -34 C -70 -64 70 -62 122 -22 C 134 0 118 34 90 40 C 20 60 -80 56 -118 34 C -134 16 -132 -14 -120 -34Z', '#EE7B56') + [-84, -48, -12, 24, 60, 92].map((x) => line(`M${x} -44 Q ${x + 26} 0 ${x} 44`, '#FBB99C', 6, 'opacity=".9"')).join('') + line('M-104 -30 C -50 -52 60 -50 104 -18', '#C9552F', 5, 'opacity=".5"'),
  bass: () => path('M-130 0 C -100 -50 60 -58 134 -8 C 100 48 -60 56 -130 0Z', '#EADFC9') + path('M-120 0 C -90 -36 60 -44 122 -8 C 90 30 -60 38 -120 0Z', '#D8C39B') + [-80, -40, 0, 40, 80].map((x) => line(`M${x} -24 L${x + 18} 24`, '#8E6A3C', 6, 'opacity=".6"')).join(''),
  chicken: (l = 70) => path(`M${-l / 2} -9 C ${-l / 4} -22 ${l / 4} -19 ${l / 2} -7 C ${l / 2 + 10} 6 ${l / 4} 19 0 16 C ${-l / 3} 19 ${-l / 2 - 10} 8 ${-l / 2} -9Z`, '#F6D9A8', 'stroke="#B0713A" stroke-width="3"') + line(`M${-l * 0.28} -12 L${-l * 0.18} 12 M0 -15 L${l * 0.08} 13 M${l * 0.26} -12 L${l * 0.34} 8`, '#A9662B', 5, 'opacity=".75"'),
  chickenCube: () => `<rect x="-21" y="-18" width="42" height="36" rx="11" fill="#D99C55"/><rect x="-17" y="-15" width="30" height="16" rx="8" fill="#F1C88D"/>` + line('M-8 8 L10 8', '#A9662B', 4, 'opacity=".6"'),
  penne: () => `<rect x="-29" y="-10" width="58" height="20" rx="8" fill="#C99350"/><rect x="-26" y="-7" width="52" height="6" rx="3" fill="#E5BE83"/>` + ell(5, 8, '#8E6029', 'cx="26"'),
  potato: (r = 32) => ell(r, r * 0.84, '#C9983F') + ell(r * 0.89, r * 0.73, '#F5DC8E') + times(5, () => ell(3.4, 2.4, '#D6A648', `cx="${between(-r * 0.5, r * 0.5)}" cy="${between(-r * 0.4, r * 0.4)}"`)),
  ball: (r = 38, c = '#9C6430', l = '#C78B4E') => dot(2, 7, r, '#2E1B0B', 'opacity=".3"') + dot(0, 0, r, c) + dot(-r * 0.12, -r * 0.14, r * 0.78, l) + times(12, () => dot(between(-r * 0.6, r * 0.6), between(-r * 0.6, r * 0.6), between(2, 4), any(['#7C4A1E', '#E5B77E', '#5D8A3A']))),
  cookie: (r = 58) => dot(2, 8, r, '#2E1B0B', 'opacity=".28"') + dot(0, 0, r, '#C08442') + dot(-3, -4, r * 0.9, '#DDA763') + times(16, () => at(between(-r * 0.6, r * 0.6), between(-r * 0.6, r * 0.6), ell(8, 4.5, '#F0D09A'), rnd() * 180)) + times(6, () => `<rect x="${between(-r * 0.6, r * 0.4)}" y="${between(-r * 0.6, r * 0.4)}" width="13" height="11" rx="3" fill="#4A2A18"/>`),
  walnutBit: () => path('M-9 -5 L3 -10 L10 0 L4 9 L-7 7Z', '#A86F39'),
  seed: () => path('M0 -9 C 8 -4 8 6 0 9 C -8 6 -8 -4 0 -9Z', any(['#C2183F', '#D92B50', '#A8102F'])) + dot(-2, -3, 1.8, '#FFFFFF', 'opacity=".7"'),
  lentil: (c) => ell(7.5, 6, any(c)),
  grain: (c) => ell(5.6, 3.6, any(c)),
  oat: () => ell(9, 6, any(['#EBD7AE', '#DFC592', '#F3E4C3'])) + line('M-6 0 L6 0', '#C5A66C', 1.2),
  mushroom: () => path('M-24 2 C -24 -26 24 -26 24 2 Q 12 9 9 4 L9 22 Q 0 28 -9 22 L-9 4 Q -12 9 -24 2Z', '#E9DBC7', 'stroke="#A98A66" stroke-width="3"') + line('M-15 0 L15 0', '#A98A66', 3),
  greenPepper: () => dot(0, 0, 19, 'none', 'stroke="#4E9F3F" stroke-width="9"') + dot(0, 0, 14, 'none', 'stroke="#A7D77E" stroke-width="2.5"'),
  redPepper: () => path('M-32 -7 Q 0 -25 32 -7 L 29 6 Q 0 -10 -29 6Z', '#D5322A') + line('M-24 -5 Q 0 -17 24 -5', '#FF8A74', 3),
  courgette: (r = 28) => dot(0, 0, r, '#4B8D3C') + dot(0, 0, r * 0.86, '#E9F2C3') + dot(0, 0, r * 0.45, '#D8E6A5') + line(`M${-r * 0.5} ${-r * 0.2} L${r * 0.2} ${r * 0.5} M${-r * 0.1} ${-r * 0.5} L${r * 0.5} ${r * 0.1}`, '#B98B45', 4, 'opacity=".55"'),
};
const LENTIL = { red: ['#E58A3A', '#EE9D50'], green: ['#6E7434', '#828841', '#5C632A', '#959A56'] };
const GRAIN = { bulgur: ['#C9964B', '#DDB36C', '#B8823A'], quinoa: ['#EADBB2', '#F6ECCD', '#D8C28C'], buckwheat: ['#A8794A', '#C39A67', '#8E6138'] };
const swirl = (x, y, r, c) => line(`M${x - r} ${y} C ${x - r} ${y - r} ${x + r} ${y - r} ${x + r * 0.8} ${y} C ${x + r * 0.6} ${y + r * 0.7} ${x - r * 0.5} ${y + r * 0.6} ${x - r * 0.4} ${y} C ${x - r * 0.3} ${y - r * 0.4} ${x + r * 0.3} ${y - r * 0.3} ${x + r * 0.2} ${y}`, c, r * 0.24);
const flakes = (n, r, x, y) => scatter(n, r, 14, () => `<rect x="-3" y="-2" width="7" height="4" rx="1.5" fill="#B4231A"/>`, x, y);
const heap = (list, n, r, piece, gap = 6, x = CX, y = CY) => scatter(n, r, gap, () => piece(list), x, y);
const dollop = (x, y, r, c = '#FFFFFF', s = '#E4E3DA') => dot(x + 2, y + 5, r, '#0B1E22', 'opacity=".14"') + dot(x, y, r, c) + line(`M${x - r * 0.5} ${y + r * 0.1} Q ${x} ${y - r * 0.6} ${x + r * 0.45} ${y} Q ${x + r * 0.2} ${y + r * 0.5} ${x - r * 0.15} ${y + r * 0.25}`, s, 5);
const boat = (food) => path('M-150 0 C -140 -52 120 -56 156 -6 C 130 46 -130 54 -150 0Z', '#3E7E35') + path('M-138 0 C -128 -41 112 -45 142 -6 C 118 36 -120 42 -138 0Z', '#DCEBB0') + path('M-118 0 C -108 -29 96 -32 120 -5 C 100 25 -104 30 -118 0Z', food);
const crepe = (x, y, turn) => at(x, y, path('M0 -108 C 70 -104 128 -40 132 44 Q 60 70 0 62 Q -60 70 -132 44 C -128 -40 -70 -104 0 -108Z', '#D9A03F') + path('M0 -96 C 62 -92 114 -34 118 36 Q 56 58 0 51 Q -56 58 -118 36 C -114 -34 -62 -92 0 -96Z', '#F0C468') + times(26, () => ell(between(4, 9), between(3, 6), '#C98A2C', `cx="${between(-90, 90)}" cy="${between(-62, 40)}" opacity=".5"`)) + times(18, () => at(between(-86, 86), between(-58, 38), line('M-8 0 Q 0 -5 8 0', '#6FAE4E', 4))), turn);

const DISHES = {
  'lorlu-menemen': () => bowl(238, '#B8502E', '#DE5B36') + heap(['#E8714A', '#C9432A', '#F28B5E'], 60, 200, (c) => ell(24, 17, any(c)), 24) + heap(['#FFD257', '#FFE08A'], 34, 185, (c) => ell(26, 16, any(c)), 34) + scatter(10, 178, 60, P.greenPepper) + scatter(24, 180, 36, P.crumb) + scatter(9, 170, 64, () => P.parsley(0.9)) + at(655, 440, P.bread(), 18, 0.95) + at(120, 170, P.cherry(30)) + at(150, 232, P.cherry(24)),
  'cilekli-gece-yulafi': () => bowl(238, '#7FA8B8', '#F8F0DD') + heap(null, 190, 208, P.oat, 13) + scatter(26, 200, 26, () => dot(0, 0, 3, '#3A3A3A')) + arc(6, 128, 150, 330, P.strawberry) + arc(4, 58, 160, 320, P.strawberry) + arc(5, 128, 10, 118, P.walnut) + at(400, 352, P.walnut(), 40) + at(440, 330, P.leaf(20), 60) + at(690, 480, P.strawberry(), 30, 1.3) + at(122, 160, P.walnut(), 20, 1.2),
  'avokadolu-yumurtali-tost': () => plate() + [[290, 290, -8], [512, 312, 9]].map(([x, y, t]) => at(x, y, P.bread() + path('M-44 -30 C -50 -52 -20 -56 0 -52 C 24 -58 50 -50 44 -30 L 40 40 Q 38 48 26 47 L -28 47 Q -42 46 -42 34Z', '#A9C957') + path('M-34 -26 Q 0 -48 34 -28 Q 30 0 -4 4 Q -34 0 -34 -26Z', '#C3DB77') + at(-18, -14, P.tomato(21)) + at(24, 26, P.tomato(19)) + at(18, -16, P.egg(22), 14) + at(-18, 24, P.egg(20), -20) + times(16, () => dot(between(-34, 34), between(-38, 38), 1.9, '#B4231A')), t, 1.62)).join('') + at(400, 498, P.lemon(24)) + at(395, 118, P.leaf(22), 50),
  'ispanakli-omlet': () => plate() + at(395, 300, path('M-190 26 C -182 -104 182 -112 192 18 C 150 70 -150 78 -190 26Z', '#E7A92F') + path('M-174 18 C -166 -88 166 -96 176 12 C 138 54 -138 62 -174 18Z', '#FBCB55') + times(28, () => ell(between(6, 16), between(4, 9), '#DD9620', `cx="${between(-140, 140)}" cy="${between(-58, 28)}" opacity=".45"`)) + times(17, (i) => at(-162 + i * 20, 44 + Math.sin(i / 2.6) * 10 - Math.abs(i - 8) * 1.4, P.spinach(), between(-70, 70), 0.86)) + times(12, (i) => at(-140 + i * 25, 40 + between(-10, 12), P.crumb(), 0, 1.5))) + at(300, 170, P.tomato(30)) + at(362, 150, P.tomato(28)) + flakes(18, 120, 395, 280) + at(520, 165, P.spinach(), 60) + at(556, 190, P.spinach(), 110),
  'nohut-unlu-krep': () => plate() + crepe(318, 290, -26) + crepe(480, 300, 22) + dollop(402, 408, 50) + scatter(4, 30, 20, P.dill, 402, 402) + at(270, 440, P.courgette()) + at(544, 446, P.courgette()) + at(585, 408, P.courgette(24)) + at(400, 132, P.dill(), 20, 1.4),
  'elmali-karabugday': () => bowl(238, '#C77B4A', '#F6EBD6') + heap(GRAIN.buckwheat, 420, 208, P.grain, 8) + arc(5, 112, 170, 310, () => `<g transform="scale(.62)">${P.apple()}</g>`) + scatter(13, 120, 34, P.appleCube, 440, 380) + arc(7, 158, -30, 70, P.almond) + times(60, () => { const [x, y] = spots(1, 190, 0)[0]; return dot(x, y, 1.8, '#7A3E17'); }) + at(136, 452, line('M-60 0 L60 0', '#8A4B22', 20) + line('M-56 -4 L56 -4', '#B9713F', 5), -40),
  'humuslu-kahvalti-tabagi': () => plate(272) + bowl(88, '#4F8C93', '#E9CC93', 400, 296) + swirl(400, 296, 40, '#CFA964') + scatter(5, 44, 20, () => `<g transform="scale(.7)">${P.chickpea()}</g>`, 400, 296) + at(300, 170, P.egg(33), -20) + at(372, 146, P.egg(33), 6) + at(462, 152, P.tomato(35)) + at(528, 196, P.tomato(35)) + at(566, 262, P.tomato(32)) + arc(5, 176, 20, 82, () => P.cucumber(30)) + at(290, 440, P.bread('#7A4A2A', '#A9713F'), 24, 0.82) + at(226, 382, P.bread('#7A4A2A', '#A9713F'), 48, 0.82) + at(218, 262, P.cheese(), 12) + at(262, 240, P.cheese(), -14) + [[350, 470], [388, 484], [344, 424]].map(([x, y]) => at(x, y, P.olive(), 30)).join(''),

  'sebzeli-mercimek-corbasi': () => bowl(238, '#2F6F78', '#EFA046') + heap(['#F4B062', '#E8923A'], 40, 196, (c) => ell(between(10, 34), between(4, 9), any(c), 'opacity=".55"'), 22) + swirl(400, 300, 92, '#FFF1D6') + scatter(8, 170, 60, () => `<g transform="scale(.8)">${P.carrotCube()}</g>`) + flakes(30, 130) + scatter(7, 130, 50, () => P.parsley(1)) + at(672, 474, P.lemon(46)) + at(612, 520, P.lemon(38)),
  'kinoali-nohut-salatasi': () => bowl(244, '#D8A33C', '#F2E6C4') + heap(GRAIN.quinoa, 480, 214, (c) => dot(0, 0, 4.4, any(c)) + line('M-3 1 Q 0 -4 3 1', '#C8AC6C', 1), 8) + scatter(22, 200, 36, P.chickpea) + scatter(17, 200, 42, P.cubeCucumber) + scatter(17, 200, 42, P.cubeTomato) + scatter(16, 196, 40, P.crumb) + scatter(12, 190, 50, () => P.parsley(0.9)) + at(120, 456, P.lemon(44)),
  'tavuklu-bulgur-kasesi': () => bowl(244, '#5B7F4B', '#E0BB7C') + heap(GRAIN.bulgur, 440, 212, P.grain, 8) + arc(6, 130, 172, 292, () => at(0, 0, P.chicken(112), 90, 1.15)) + arc(8, 136, 40, 138, () => P.courgette(33)) + arc(7, 136, -48, 24, () => at(0, 0, P.redPepper(), 90, 1.5)) + dollop(400, 296, 58) + scatter(6, 40, 20, () => P.parsley(0.7), 400, 296),
  'ton-balikli-fasulye-salatasi': () => plate(268) + scatter(22, 178, 40, P.rocket) + scatter(40, 160, 27, P.bean) + scatter(8, 156, 56, () => P.tomato(26)) + scatter(9, 160, 50, () => P.onion(24)) + scatter(12, 92, 32, () => path('M-28 -8 C -14 -22 18 -20 28 -6 C 24 12 4 20 -14 15 C -28 12 -34 2 -28 -8Z', any(['#DDAA8B', '#E9BFA3', '#CF9877'])) + line('M-18 -6 Q 0 -12 18 -4 M-16 4 Q 0 0 16 6', '#B67E5D', 2.4)) + at(640, 490, P.lemon(42)),
  'firinda-falafel': () => plate(268) + scatter(15, 190, 44, () => P.leaf(38, '#7CB548', '#B5DD85')) + arc(9, 142, 100, 410, () => P.ball(42)) + bowl(82, '#C96F4A', '#FBF6EA', 400, 300) + swirl(400, 302, 36, '#D9B877') + flakes(9, 40, 400, 300) + at(168, 480, P.cherry(26)) + at(122, 440, P.cherry(22)),
  'narli-mercimek-salatasi': () => bowl(244, '#8C4A66', '#7A7F3B') + heap(LENTIL.green, 340, 214, P.lentil, 11) + scatter(44, 206, 26, P.carrotShred) + scatter(46, 204, 22, P.seed) + scatter(10, 190, 58, P.walnut) + scatter(13, 196, 48, () => P.parsley(0.95)) + scatter(7, 34, 16, P.seed, 668, 494),
  'tavuklu-lavas-durum': () => board() + [[290, 296, -14], [508, 312, -8]].map(([x, y, t]) => at(x, y, `<rect x="-66" y="-150" width="132" height="300" rx="52" fill="#0B1E22" opacity=".2" transform="translate(5 9)"/>` + times(5, (i) => at(-40 + i * 20, -146 + (i % 2) * 8, P.leaf(32, '#7CB548', '#C0E390'), -34 + i * 17)) + at(-24, -138, P.chicken(56), 70) + at(20, -142, P.chicken(56), 100) + at(-2, -134, P.cucumber(20)) + `<rect x="-66" y="-126" width="132" height="276" rx="46" fill="#EBCB98"/>` + path('M-66 -84 C -20 -110 40 -112 66 -84 L 66 -80 Q 0 -96 -52 150 L -66 104Z', '#F6DFB8') + times(20, () => ell(between(5, 12), between(4, 8), '#C28A48', `cx="${between(-50, 50)}" cy="${between(-88, 126)}" opacity=".5"`)) + `<rect x="-66" y="38" width="132" height="110" rx="40" fill="#F4F1E8"/><rect x="-66" y="38" width="132" height="14" rx="6" fill="#DCD5C4"/>`, t)).join('') + at(634, 166, P.cucumber(30)) + at(652, 218, P.cucumber(28)),

  'firinda-somon': () => plate(276) + arc(8, 168, 196, 338, () => P.potato(40)) + at(404, 316, P.salmon(), -6, 1.24) + times(5, (i) => at(300 + i * 46, 316 - i * 5, P.dill(), 20 + i * 40)) + at(446, 302, P.lemon(34)) + [[272, 424, -14, 1.15], [348, 454, 4, 1.25], [430, 462, 0, 1.2], [508, 440, 14, 1.15]].map(([x, y, t, s]) => at(x, y, P.broccoli(s), t)).join(''),
  'kiymali-kabak-sandal': () => plate(280) + [[400, 196, -5], [400, 306, 3], [400, 416, -3]].map(([x, y, t]) => at(x, y, boat('#8A4B2A') + times(40, () => ell(between(5, 10), between(4, 7), any(['#A8643B', '#6F3B1F', '#C2553A']), `cx="${between(-100, 100)}" cy="${between(-17, 14)}"`)) + times(9, () => at(between(-94, 94), between(-14, 11), ell(between(16, 26), between(7, 11), '#FFD777', 'opacity=".95"'), between(-20, 20))) + times(5, () => at(between(-90, 90), between(-12, 10), P.parsley(0.62), rnd() * 360)), t, 1.24)).join(''),
  'ispanakli-nohut-yemegi': () => bowl(244, '#3F5E8C', '#D5532E') + heap(['#E46C40', '#C64424'], 50, 206, (c) => ell(between(16, 30), between(8, 16), any(c)), 28) + scatter(46, 202, 29, P.chickpea) + scatter(26, 198, 38, P.spinach) + scatter(9, 190, 60, () => P.cubeTomato()) + scatter(12, 190, 40, () => dot(0, 0, 6, '#F7B04F', 'opacity=".6"')),
  'hindi-koftesi-cacik': () => plate(276) + scatter(12, 70, 30, () => P.leaf(34, '#7CB548', '#B5DD85'), 300, 408) + [[262, 224], [350, 178], [286, 308], [374, 262], [350, 356], [262, 392]].map(([x, y]) => at(x, y, P.ball(47, '#A26B3A', '#CE9A62'))).join('') + bowl(112, '#2F6F78', '#F6F8EE', 512, 312) + scatter(26, 80, 20, () => line('M-9 0 Q 0 -5 9 0', '#8CC06A', 5), 512, 314) + scatter(4, 60, 30, P.dill, 512, 312) + at(440, 460, P.cherry(26)) + at(394, 470, P.cherry(22)),
  'firinda-karniyarik': () => plate(280) + [[300, 300, -12], [404, 306, 0], [508, 300, 12]].map(([x, y, t]) => at(x, y, path('M0 -176 C 48 -150 62 40 46 124 Q 30 168 0 168 Q -30 168 -46 124 C -62 40 -48 -150 0 -176Z', '#4A2650') + line('M-34 -40 C -40 40 -36 100 -26 134', '#7A4C82', 6) + path('M0 -118 C 28 -90 34 50 24 104 Q 12 130 0 130 Q -12 130 -24 104 C -34 50 -28 -90 0 -118Z', '#8A4326') + times(42, () => ell(between(4, 8), between(3.5, 6), any(['#B0653B', '#6A3219', '#CB5433']), `cx="${between(-21, 21)}" cy="${between(-88, 112)}"`)) + at(0, -44, P.tomato(27)) + at(0, 24, P.greenPepper(), 0, 0.9) + at(0, 82, P.parsley(0.9)) + path('M-13 -168 Q 0 -200 14 -168 Q 0 -154 -13 -168Z', '#5E8C3C') + line('M0 -180 L4 -208', '#5E8C3C', 9), t)).join(''),
  'tepside-tavuk-tatli-patates': () => `<rect x="110" y="104" width="580" height="420" rx="44" fill="#0B1E22" opacity=".22" filter="url(#soft)"/><rect x="110" y="90" width="580" height="420" rx="44" fill="#59656B"/><rect x="128" y="108" width="544" height="384" rx="32" fill="#3D484D"/>` + ((list) => list.map(([x, y], i) => at(x, y, [P.sweetPotato, P.chickenCube, P.sweetPotato, P.carrotCube, P.chickenCube, P.redPepper, () => P.onion(25)][i % 7](), rnd() * 360, 1.24)).join(''))(spots(74, 1, 0).map((_, i) => [178 + (i % 10) * 50 + between(-9, 9), 152 + Math.floor(i / 10) * 45 + between(-8, 8)]).filter((p) => p[1] < 465)) + times(14, () => at(between(170, 630), between(150, 450), P.dill(), rnd() * 360, 0.8)),
  'levrek-bulgur-semizotu': () => plate(280) + heap(GRAIN.bulgur, 210, 92, P.grain, 8, 292, 226) + scatter(26, 90, 26, () => P.leaf(22, any(['#5FA64A', '#74B85B']), '#C1E59E'), 510, 224) + scatter(6, 72, 38, P.cubeTomato, 510, 224) + at(400, 372, P.bass(), -7, 1.42) + at(330, 372, P.lemon(30)) + at(392, 362, P.lemon(30)) + at(470, 356, P.dill(), 50, 1.2),
  'brokolili-tavuklu-makarna': () => bowl(248, '#B8502E', '#E9C68D') + scatter(62, 206, 31, P.penne) + scatter(14, 196, 56, () => P.broccoli(0.95)) + scatter(13, 196, 52, P.chickenCube) + scatter(13, 196, 46, P.cubeTomato) + scatter(34, 200, 20, () => line('M-9 0 Q 0 -4 9 0', '#FFF0BF', 4)),

  'sebzeli-ev-humusu': () => plate(280) + arc(9, 192, 150, 262, () => P.carrotStick(112)) + arc(9, 192, 278, 390, () => P.cucumberStick(112)) + arc(7, 196, 48, 132, () => P.cucumber(34)) + bowl(146, '#4F8C93', '#EACB92') + swirl(400, 302, 78, '#D3AE69') + dot(400, 304, 24, '#D9A92E', 'opacity=".55"') + scatter(8, 80, 34, P.chickpea) + flakes(20, 96) + scatter(5, 92, 40, () => P.parsley(0.8)),
  'yaban-mersinli-yogurt': () => bowl(238, '#6C6AA8', '#FFFFFF') + swirl(400, 304, 150, '#EEF0F2') + scatter(24, 120, 33, P.blueberry, 372, 270) + scatter(8, 74, 40, P.walnut, 492, 384) + times(70, () => { const [x, y] = spots(1, 150, 0, 440, 340)[0]; return dot(x, y, 1.8, '#9A5A2B'); }) + at(300, 214, P.leaf(24), 40) + at(338, 196, P.leaf(20), 90) + scatter(5, 40, 34, P.blueberry, 668, 486),
  'kakaolu-chia-puding': () => bowl(222, '#E7D9C4', '#5A3826') + heap(null, 260, 188, () => dot(0, 0, 3.6, any(['#33200F', '#7C553A', '#8F6A4C'])), 11) + arc(7, 106, 160, 330, () => dot(0, 0, 33, '#EBCB6D') + dot(0, 0, 28, '#FFF1BC') + times(3, (i) => at(0, 0, ell(3, 7, '#C9A24A', 'cy="-9"'), i * 120))) + times(80, () => { const [x, y] = spots(1, 176, 0)[0]; return dot(x, y, 1.6, '#2A170A'); }) + scatter(9, 58, 26, () => `<rect x="-12" y="-7" width="24" height="14" rx="4" fill="#3A2011"/>`, 440, 370) + at(460, 296, P.leaf(20), 40),
  'fistik-ezmeli-elma': () => plate(266) + [[300, 214], [452, 186], [554, 296], [482, 416], [326, 420], [236, 322]].map(([x, y], i) => at(x, y, P.apple(76) + `<g transform="translate(0 4)">` + path('M-34 -30 C -8 -48 36 -40 38 -10 C 46 20 18 44 -8 38 C -42 34 -50 -6 -34 -30Z', '#B9793A') + line('M-24 -8 Q 2 -32 24 -8 Q 14 18 -10 12', '#DDA867', 7) + times(9, () => dot(between(-26, 26), between(-26, 26), 1.8, '#6B3311')) + '</g>', i * 37)).join('') + at(400, 304, P.walnutBit(), 0, 0.01) + bowl(48, '#4F8C93', '#B9793A', 396, 304) + swirl(396, 305, 18, '#DDA867'),
  'muzlu-yulaf-kurabiyesi': () => plate(276) + [[292, 208], [428, 180], [540, 270], [252, 344], [396, 312], [520, 408], [366, 438]].map(([x, y]) => at(x, y, P.cookie(68), rnd() * 360)).join('') + [[640, 480], [686, 452], [128, 156]].map(([x, y]) => at(x, y, P.almond(), rnd() * 360, 1.2)).join(''),
  'citir-nohut': () => bowl(222, '#C6573A', '#8E5220') + scatter(150, 186, 27, () => at(0, 0, dot(1, 4, 16, '#6E3A10', 'opacity=".55"') + P.chickpea(['#E0A24E', '#D08C38', '#EBB566']), 0, 1.1)) + times(120, () => { const [x, y] = spots(1, 184, 0)[0]; return dot(x, y, between(1.4, 2.6), any(['#8E2A14', '#B94022'])); }) + scatter(7, 60, 34, () => P.chickpea(['#D3903F', '#C57E30']), 672, 480),
};

const svg = (body) => `<svg xmlns="http://www.w3.org/2000/svg" width="${W}" height="${H}" viewBox="0 0 ${W} ${H}"><defs><filter id="soft" x="-20%" y="-20%" width="140%" height="140%"><feGaussianBlur stdDeviation="14"/></filter></defs>${body}</svg>`;

(async () => {
  const wanted = process.argv.slice(2), browser = await chromium.launch(), page = await browser.newPage({ viewport: { width: W, height: H } });
  for (const [id, dish] of Object.entries(DISHES)) {
    if (wanted.length && !wanted.includes(id)) continue;
    // Her tarifin rastgele dizilişi kendi adından gelir; yeniden çizince aynı çıkar.
    seed = [...id].reduce((n, c) => (n * 31 + c.charCodeAt(0)) % 2147483647, 7) || 1;
    await page.setContent('<body></body>');
    const data = await page.evaluate(async ([source, w, h]) => {
      const image = new Image();
      image.src = 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(source);
      await image.decode();
      const canvas = document.createElement('canvas');
      [canvas.width, canvas.height] = [w, h];
      canvas.getContext('2d').drawImage(image, 0, 0);
      return canvas.toDataURL('image/webp', 0.86);
    }, [svg(dish()), W, H]);
    writeFileSync(resolve(__dirname, '../../contract/recipes', `tarif-${id}.webp`), Buffer.from(data.split(',')[1], 'base64'));
  }
  await browser.close();
})();
