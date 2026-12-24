import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { expect, test } from 'vitest';
import { understand } from '../src/voice';

const cases = JSON.parse(readFileSync(resolve(__dirname, '../../contract/voice-cases.json'), 'utf8')) as { text: string }[];

test.each(cases.map(({ text, ...expected }) => [text, expected] as const))('"%s"', (text, expected) => {
  expect(understand(text)).toEqual(expected);
});
