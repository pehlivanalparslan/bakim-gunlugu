import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { expect, test } from 'vitest';
import { doubts, draftOf, per100, readLabel, withBasis, type Basis, type Doubt, type LabelDraft, type Word } from '../src/label';

interface Case { note: string; words: [string, number, number, number, number, number][]; expected: { per100?: number; portion?: number; loose?: number; weight?: number; measure: string; doubts?: Doubt[] } | null }
const cases: Case[] = JSON.parse(readFileSync(resolve(__dirname, '../../contract/label-cases.json'), 'utf8'));
const words = (c: Case): Word[] => c.words.map(([text, x0, y0, x1, y1, h]) => ({ text, x0, y0, x1, y1, h }));

test.each(cases)('$note', (c) => {
  const read = readLabel(words(c));
  if (!c.expected) return expect(read).toBeUndefined();
  const { doubts: wanted = [], ...expected } = c.expected;
  const { per100: hundred, portion, loose } = read!.carbs;
  expect(JSON.parse(JSON.stringify({ per100: hundred?.value, portion: portion?.value, loose: loose?.value, weight: read!.portion, measure: read!.measure }))).toEqual(expected);
  expect(doubts(draftOf(read!, String), read)).toEqual(wanted);
});

const draft = (carbs: string, basis?: Basis, portion = '', measure: 'g' | 'ml' = 'g'): LabelDraft => ({ name: 'x', carbs, basis, portion, measure });

test("100 g'daki değer yalnız eksiksiz ve olanaklı girişten çıkar", () => {
  expect(per100(draft('62,5', 'per100'))).toBe(62.5);
  expect(per100(draft('15', 'portion', '30'))).toBe(50);
  expect(per100(draft('130', 'per100', '', 'ml'))).toBe(130);
  for (const wrong of [draft('62,5'), draft('', 'per100'), draft('625', 'per100'), draft('15', 'portion'), draft('15', 'portion', '10'), draft('15', 'per100', '0'), draft('15', 'per100', 'x')]) {
    expect(per100(wrong)).toBeUndefined();
  }
});

test('sütun değişince o sütunun sayısı gelir; düzeltilen sayının uyarısı kalkar', () => {
  const read = readLabel(words(cases[0]))!;
  expect(withBasis(draftOf(read, String), 'portion', read, String).carbs).toBe('18.7');
  const lost = readLabel(words(cases.find((c) => c.note.startsWith('virgül'))!))!;
  expect(doubts({ ...draftOf(lost, String), carbs: '74,8' }, lost)).toEqual([]);
});
