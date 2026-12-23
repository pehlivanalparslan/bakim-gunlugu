import { expect, test } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const read = (path: string) => readFileSync(resolve(__dirname, path), 'utf8');

test('web renkleri ortak tasarım dosyasıyla aynı', () => {
  const [light, dark] = read('../src/styles.css').split('@media (prefers-color-scheme: dark)');
  const { color } = JSON.parse(read('../../design/tokens.json')) as { color: Record<string, { light: string; dark: string }> };
  for (const [name, value] of Object.entries(color)) {
    const variable = `--${name.replace(/[A-Z]/g, (c) => `-${c.toLowerCase()}`)}: `;
    expect(light).toContain(`${variable}${value.light};`);
    expect(dark).toContain(`${variable}${value.dark};`);
  }
});
