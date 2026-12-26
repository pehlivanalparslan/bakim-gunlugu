import core from 'tesseract.js-core/tesseract-core-simd-lstm.wasm.js?url';
import worker from 'tesseract.js/dist/worker.min.js?url';
import turkish from '@tesseract.js-data/tur/4.0.0_best_int/tur.traineddata.gz?url';
import { createWorker, PSM, type Line } from 'tesseract.js';
import { readLabel, type LabelReading, type Word } from './label';

/** Küçük yazı büyütülünce daha iyi okunur; daha büyüğü yalnız yavaşlatır. */
const LONG_EDGE = 2400;

export interface LabelPhoto { reading?: LabelReading; picture: HTMLCanvasElement }

async function draw(file: Blob): Promise<HTMLCanvasElement> {
  const image = await createImageBitmap(file);
  const scale = Math.min(2, LONG_EDGE / Math.max(image.width, image.height));
  const canvas = document.createElement('canvas');
  canvas.width = Math.round(image.width * scale);
  canvas.height = Math.round(image.height * scale);
  const context = canvas.getContext('2d')!;
  context.imageSmoothingQuality = 'high';
  context.drawImage(image, 0, 0, canvas.width, canvas.height);
  image.close();
  return canvas;
}

/** Fotoğraftaki eğimi düzeltir; okunan konumlar bu resme göredir. */
function turned(picture: HTMLCanvasElement, angle: number): HTMLCanvasElement {
  const canvas = document.createElement('canvas');
  canvas.width = picture.width;
  canvas.height = picture.height;
  const context = canvas.getContext('2d')!;
  context.translate(canvas.width / 2, canvas.height / 2);
  context.rotate(angle);
  context.drawImage(picture, -canvas.width / 2, -canvas.height / 2);
  return canvas;
}

function wordsOf(line: Line): Word[] {
  const { x0, y0, x1, y1 } = line.baseline;
  const h = line.rowAttributes?.rowHeight || line.bbox.y1 - line.bbox.y0;
  const y = (x: number) => y0 + ((x - x0) * (y1 - y0)) / Math.max(1, x1 - x0) - h / 3;
  return line.words.map((w) => ({ text: w.text, x0: w.bbox.x0, y0: y(w.bbox.x0), x1: w.bbox.x1, y1: y(w.bbox.x1), h }));
}

/** Yazıyı tarayıcının içinde okur; fotoğraf hiçbir yere gönderilmez. Okuyucunun dosyaları da bu siteden gelir. */
export async function readLabelPhoto(file: Blob): Promise<LabelPhoto> {
  const picture = await draw(file);
  const reader = await createWorker('tur', undefined, {
    workerPath: worker, corePath: core, workerBlobURL: false, cacheMethod: 'none', langPath: new URL('.', new URL(turkish, location.href)).href,
  });
  try {
    let photo: LabelPhoto = { picture };
    // İkinci düzen, çizgili ve eğri tablolarda ilkinin bulamadığını bulabilir.
    for (const mode of [PSM.AUTO, PSM.SPARSE_TEXT]) {
      await reader.setParameters({ tessedit_pageseg_mode: mode });
      const { data: page } = await reader.recognize(picture, { rotateAuto: true }, { blocks: true, text: false });
      const reading = readLabel((page.blocks ?? []).flatMap((b) => b.paragraphs).flatMap((p) => p.lines).flatMap(wordsOf));
      const found = reading && Object.keys(reading.carbs).length > 0;
      if (reading && (found || !photo.reading)) {
        const angle = (page as { rotateRadians?: number }).rotateRadians ?? 0;
        photo = { reading, picture: angle ? turned(picture, angle) : picture };
      }
      if (found) break;
    }
    return photo;
  } finally {
    await reader.terminate();
  }
}

/** Fotoğrafın yalnız karşılaştırılacak satırları. */
export function strip({ picture, reading }: LabelPhoto): string {
  const top = Math.max(0, Math.floor(reading?.top ?? 0)), bottom = Math.min(picture.height, Math.ceil(reading?.bottom ?? picture.height));
  const left = Math.max(0, Math.floor(reading?.left ?? 0)), right = Math.min(picture.width, Math.ceil(reading?.right ?? picture.width));
  const canvas = document.createElement('canvas');
  canvas.width = Math.max(1, right - left);
  canvas.height = Math.max(1, bottom - top);
  canvas.getContext('2d')!.drawImage(picture, -left, -top);
  return canvas.toDataURL('image/jpeg', 0.85);
}
