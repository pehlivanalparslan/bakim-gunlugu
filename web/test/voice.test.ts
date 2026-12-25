import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, describe, expect, test } from 'vitest';
import { setLanguage } from '../src/i18n';
import { understand } from '../src/voice';

const read = (name: string) => JSON.parse(readFileSync(resolve(__dirname, '../../contract', name), 'utf8')) as { text: string }[];
afterEach(() => setLanguage('tr'));

describe.each([['tr', 'voice-cases.json'], ['en', 'voice-cases-en.json']])('%s', (code, file) => {
  test.each(read(file).map(({ text, ...expected }) => [text, expected] as const))('"%s"', async (text, expected) => {
    await setLanguage(code);
    expect(understand(text)).toEqual(expected);
  });
});
