import { useEffect, useState, type ChangeEvent } from 'react';
import { fetchFoods, readPhoto, type FoodTable } from './api';
import { formatNumber } from './format';
import { Icon } from './Icon';
import { estimate, fromList, fromPhoto, search, shrink, total, type Pick, type Total, type Unit } from './meal';

/** Fotoğraftan veya listeden karbonhidrat tahmini. Kayıt eklemez; sonucu forma yazar. */
export function MealEstimate({ onUse, onClose }: { onUse: (total: Total, names: string, test: boolean) => void; onClose: () => void }) {
  const [table, setTable] = useState<FoodTable>();
  const [picks, setPicks] = useState<(Pick & { key: number })[]>([]);
  const [query, setQuery] = useState('');
  const [preview, setPreview] = useState<string>();
  const [looking, setLooking] = useState(false);
  const [message, setMessage] = useState<string>();

  useEffect(() => { fetchFoods().then(setTable, (e: Error) => setMessage(e.message)); }, []);
  useEffect(() => () => { if (preview) URL.revokeObjectURL(preview); }, [preview]);

  const add = (added: Pick[]) => setPicks((old) => [...old, ...added.map((p, i) => ({ ...p, key: Date.now() + i }))]);
  const change = (key: number, next: Partial<Pick>) => setPicks((old) => old.map((p) => (p.key === key ? { ...p, ...next } : p)));

  const look = async (e: ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file || !table) return;
    setMessage(undefined);
    setLooking(true);
    try {
      const jpeg = await shrink(file).catch(() => { throw new Error('Fotoğraf açılamadı. JPEG veya PNG bir fotoğraf seçin.'); });
      setPreview(URL.createObjectURL(jpeg));
      const result = await readPhoto(jpeg);
      // Yeni fotoğraf öncekinin sonucunun yerine geçer; listeden eklenenler kalır.
      setPicks((old) => old.filter((p) => !p.seen));
      add(result.items.map((i) => fromPhoto(i, table, result.test)));
      if (!result.items.length) setMessage('Fotoğrafta yiyecek bulunamadı. Listeden seçebilirsiniz.');
    } catch (error) {
      setMessage((error as Error).message);
    } finally {
      setLooking(false);
    }
  };

  const test = picks.some((p) => p.seen === 'test');
  const sum = table && total(picks, table);
  return (
    <section className="panel estimate" aria-label="Karbonhidrat tahmini"
      // Enter, içinde bulunduğu kayıt formunu göndermesin.
      onKeyDown={(e) => { if (e.key === 'Enter' && e.target instanceof HTMLInputElement) e.preventDefault(); }}>
      <div className="sheet-top">
        <h3>Karbonhidrat tahmini</h3>
        <button type="button" className="square" aria-label="Tahmini kapat" onClick={onClose}><Icon name="close" /></button>
      </div>
      {table && table.photo !== 'none' && (
        <>
          <label className="photo">
            <Icon name="camera" /> {looking ? 'Fotoğraf inceleniyor…' : 'Fotoğraf çek veya seç'}
            <input type="file" accept="image/*" capture="environment" disabled={looking} onChange={look} />
          </label>
          <p className="meta">
            {table.photo === 'test' ? 'Fotoğraf tanıma servisi henüz bağlı değil; fotoğrafa bakılmaz, uydurma test sonucu gelir.'
              : "Fotoğraf incelenmek için Anthropic'in Claude servisine gönderilir; günlükte saklanmaz."}
            {' '}Tabağın tamamını, yanında çatal veya kaşıkla çekin.
          </p>
        </>
      )}
      {preview && <img className="preview" src={preview} alt="Seçilen öğün fotoğrafı" />}
      {test && <p className="banner"><strong>Test verisi.</strong> Fotoğraf sonucu uydurmadır, fotoğrafınıza bakılmadı. Bu sayıyla insülin yapmayın.</p>}
      {message && <p role="alert" className="banner">{message}</p>}
      {table && (
        <div>
          <label>Listeden yiyecek ekle<input value={query} placeholder="Örneğin pilav" autoComplete="off"
            onChange={(e) => setQuery(e.target.value)} /></label>
          {query.trim() && (
            <div className="matches" style={{ marginTop: '.75rem' }}>
              {search(table.foods, query).map((f) => (
                <button key={f.id} type="button" onClick={() => { add([fromList(f)]); setQuery(''); }}>{f.name}</button>
              ))}
              {!search(table.foods, query).length && <p className="meta">Listede yok. Karbonhidratı paketinden veya bir besin tablosundan yazabilirsiniz.</p>}
            </div>
          )}
        </div>
      )}
      {table && picks.length > 0 && (
        <div>
          {picks.map((p) => {
            const part = estimate(p, table);
            return (
              <div key={p.key} className="food" role="group" aria-label={p.name}>
                <div>
                  <strong>{p.name}</strong>
                  <button type="button" className="square" aria-label={`${p.name}: çıkar`} onClick={() => setPicks(picks.filter((o) => o.key !== p.key))}><Icon name="close" /></button>
                </div>
                <label>Miktar<input value={p.amount} inputMode="decimal" autoComplete="off" onChange={(e) => change(p.key, { amount: e.target.value })} /></label>
                <label>Birim
                  <select value={String(p.unit)} onChange={(e) => {
                    const unit: Unit = e.target.value === 'photo' || e.target.value === 'weighed' ? e.target.value : Number(e.target.value);
                    change(p.key, { unit, amount: typeof unit === 'number' ? '1' : typeof p.unit === 'number' ? '' : p.amount });
                  }}>
                    {p.unit === 'photo' && <option value="photo">gram, fotoğraftan tahmin</option>}
                    {p.portions.map((o, i) => <option key={o.label} value={i}>{o.label} ({formatNumber(o.grams)} g)</option>)}
                    <option value="weighed">gram, tartıldı</option>
                  </select>
                </label>
                <p className="meta">{part ? `${Math.round(part.carbs)} g karbonhidrat (${Math.round(part.low)}–${Math.round(part.high)} g)` : 'Miktarı sayı olarak yazın.'}</p>
              </div>
            );
          })}
        </div>
      )}
      {sum && (
        <>
          <p className="big" role="status">≈ {sum.carbs} <small>g, {sum.low}–{sum.high} g arası olabilir</small></p>
          <p className="meta">Yağ, sos ve tarif farkı fotoğrafta görünmez. Mutfak terazisiyle tartmak aralığı en çok daraltan adımdır. Buradan insülin dozu hesaplanmaz.</p>
          <button type="button" className="primary" onClick={() => onUse(sum, picks.map((p) => p.name).join(', '), test)}>Tahmini forma yaz</button>
        </>
      )}
    </section>
  );
}
