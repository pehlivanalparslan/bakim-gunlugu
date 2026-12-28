import { expect, test } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const read = (path: string) => readFileSync(resolve(__dirname, path), 'utf8');

type Colors = Record<string, { light: string; dark: string }>;
const { color, highContrast } = JSON.parse(read('../../design/tokens.json')) as { color: Colors; highContrast: Colors };

test('web renkleri ortak tasarım dosyasıyla aynı', () => {
  const [light, dark, highLight, highDark] = read('../src/styles.css').split(/^\s*:root(?:\[data-contrast\])? \{$/m).slice(1).map((b) => b.split('}')[0]);
  for (const [colors, l, d] of [[color, light, dark], [highContrast, highLight, highDark]] as const) {
    for (const [name, value] of Object.entries(colors)) {
      const variable = `--${name.replace(/[A-Z]/g, (c) => `-${c.toLowerCase()}`)}: `;
      expect(l).toContain(`${variable}${value.light};`);
      expect(d).toContain(`${variable}${value.dark};`);
    }
  }
});

/** WCAG 2.2 karşıtlık oranı. */
function ratio(a: string, b: string) {
  const light = (hex: string) => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255)
    .map((c) => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4)).reduce((sum, c, i) => sum + c * [0.2126, 0.7152, 0.0722][i], 0);
  const [x, y] = [light(a), light(b)].sort((p, q) => q - p);
  return (x + 0.05) / (y + 0.05);
}

test.each([['olağan', color, 4.5], ['yüksek karşıtlık', highContrast, 7]] as const)('%s renklerde yazı okunur', (_, colors, least) => {
  const pairs = [['text', 'background'], ['text', 'surface'], ['textMuted', 'background'], ['textMuted', 'surface'], ['onAccent', 'accent'],
    ['accent', 'surface'], ['noticeText', 'noticeBackground'], ['text', 'segmentTrack'], ['text', 'segmentSelected'], ['text', 'accentSoft']];
  for (const theme of ['light', 'dark'] as const) {
    for (const [front, back] of pairs) expect(ratio(colors[front][theme], colors[back][theme]), `${theme} ${front}/${back}`).toBeGreaterThanOrEqual(least);
  }
});

test('iPhone renkleri ortak dosyadaki üç tasarımla aynı', () => {
  const { designs } = JSON.parse(read('../../design/designs.json')) as { designs: Record<string, { color: Colors; highContrast: Colors }> };
  const parts = read('../../ios/BakimCore/Sources/BakimCore/DesignColors.swift').split(/^ {8}\.(\w+): \[$/m).slice(1);
  expect(parts.filter((_, i) => i % 2 === 0)).toEqual(Object.keys(designs));
  Object.values(designs).forEach((look, i) => {
    const found = Object.fromEntries([...parts[i * 2 + 1].matchAll(/\.(\w+): Shade\(0x(\w+), 0x(\w+), high: 0x(\w+), 0x(\w+)\)/g)].map(([, name, ...hex]) => [name, hex]));
    const wanted = Object.fromEntries(Object.keys(look.color).map((k) => [k, [look.color[k], look.highContrast[k]].flatMap((c) => [c.light.slice(1), c.dark.slice(1)])]));
    expect(found).toEqual(wanted);
  });
});
