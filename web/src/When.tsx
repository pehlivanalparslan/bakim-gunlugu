import { formatDateTime, formatTime, turkeyDay } from './format';

const STEP = 5;

/** Kaydın tarihi ve saati. Oklar saati beşer dakika kaydırır; gece yarısını geçince gün de değişir. Gelecek seçilemez. */
export function When({ date, time, now, label = 'Saat', onChange }: { date: string; time: string; now: string; label?: string; onChange: (date: string, time: string) => void }) {
  const moved = (minutes: number) => new Date(Date.parse(`${date}T${time}:00+03:00`) + minutes * 60_000).toISOString();
  const ready = !!date && !!time;
  const shift = (minutes: number) => { const next = moved(minutes); onChange(turkeyDay(next), formatTime(next)); };
  return (
    <div className="when">
      <label>Tarih<input type="date" value={date} max={turkeyDay(now)} required onChange={(e) => onChange(e.target.value, time)} /></label>
      <div className="clock">
        <label>{label}<input type="time" value={time} required onChange={(e) => onChange(date, e.target.value)} /></label>
        <button type="button" aria-label={`${STEP} dakika geri`} disabled={!ready} onClick={() => shift(-STEP)}>−{STEP}</button>
        <button type="button" aria-label={`${STEP} dakika ileri`} disabled={!ready || Date.parse(moved(STEP)) > Date.parse(now)} onClick={() => shift(STEP)}>+{STEP}</button>
      </div>
      {ready && turkeyDay(now) !== date && <p className="meta">{formatDateTime(moved(0))} olarak kaydedilir.</p>}
    </div>
  );
}
