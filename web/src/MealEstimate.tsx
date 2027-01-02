import { useEffect, useRef, useState, type ChangeEvent } from 'react';
import { deleteFood, fetchFoods, readPhoto, type Food, type FoodTable, type FrequentMeal } from './api';
import { formatNumber } from './format';
import { Icon } from './Icon';
import { RecipeBook } from './Recipes';
import { fromRecipe } from './recipeBook';
import { LabelForm } from './LabelForm';
import { eaten, estimate, fromList, fromPhoto, groups, hint, put, search, shrink, staples, stepped, total, type Pick, type Total, type Unit } from './meal';
import { tr } from './i18n';

/** Fotoğraftan veya listeden karbonhidrat tahmini. Kayıt eklemez; sonucu forma yazar. */
export function MealEstimate({ chosen, frequent, onUse, onClose }: {
  chosen: Pick[]; frequent: FrequentMeal[]; onUse: (total: Total, picks: Pick[], test: boolean) => void; onClose: () => void;
}) {
  const [table, setTable] = useState<FoodTable>();
  const [picks, setPicks] = useState(() => chosen.map((p, key) => ({ ...p, key })));
  const [query, setQuery] = useState('');
  const [preview, setPreview] = useState<string>();
  const [looking, setLooking] = useState(false);
  const [message, setMessage] = useState<string>();
  const [label, setLabel] = useState(false);
  const [cooking, setCooking] = useState(false);
  const [removing, setRemoving] = useState<Food>();

  useEffect(() => { fetchFoods().then(setTable, (e: Error) => setMessage(e.message)); }, []);
  useEffect(() => () => { if (preview) URL.revokeObjectURL(preview); }, [preview]);

  // Tariften gelen yiyeceğin miktarı, küçük ekranda da hemen görünsün.
  const chosenList = useRef<HTMLDivElement>(null);
  useEffect(() => { if (table && !cooking && picks.at(-1)?.recipe) chosenList.current?.scrollIntoView?.({ block: 'start' }); }, [table, cooking]);

  const nextKey = useRef(chosen.length);
  const add = (added: Pick[]) => {
    const keyed = added.map((p) => ({ ...p, key: nextKey.current++ }));
    setPicks((old) => keyed.reduce(put, old));
  };
  const change = (key: number, next: Partial<Pick>) => setPicks((old) => old.map((p) => (p.key === key ? { ...p, ...next } : p)));

  const look = async (e: ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file || !table) return;
    setMessage(undefined);
    setLooking(true);
    try {
      const jpeg = await shrink(file).catch(() => { throw new Error(tr('Fotoğraf açılamadı. JPEG veya PNG bir fotoğraf seçin.')); });
      setPreview(URL.createObjectURL(jpeg));
      const result = await readPhoto(jpeg);
      // Yeni fotoğraf öncekinin sonucunun yerine geçer; listeden eklenenler kalır.
      setPicks((old) => old.filter((p) => !p.seen));
      add(result.items.map((i) => fromPhoto(i, table, result.test)));
      if (!result.items.length) setMessage(tr('Fotoğrafta yiyecek bulunamadı. Listeden seçebilirsiniz.'));
    } catch (error) {
      setMessage((error as Error).message);
    } finally {
      setLooking(false);
    }
  };

  /** Etiketten eklenen besin; kaydedildiyse listede de görünür, aynı adlı eskisinin yerine geçer. */
  const addLabel = (food: Food) => {
    if (food.own) setTable((old) => old && { ...old, foods: [food, ...old.foods.filter((f) => !f.own || f.name.toLocaleLowerCase('tr') !== food.name.toLocaleLowerCase('tr'))] });
    add([fromList(food)]);
    setLabel(false);
  };
  const remove = async (food: Food) => {
    setMessage(undefined);
    try {
      await deleteFood(food.id);
      setTable((old) => old && { ...old, foods: old.foods.filter((f) => f.id !== food.id) });
    } catch (error) {
      setMessage((error as Error).message);
    }
    setRemoving(undefined);
  };

  const own = table?.foods.filter((f) => f.own) ?? [];
  const test = picks.some((p) => p.seen === 'test');
  const sum = table && total(picks, table);
  const often = table ? eaten(table.foods, frequent) : [];
  const basic = table ? staples(table.foods, often) : [];
  const found = table ? search(table.foods, query) : [];
  const row = (f: Food) => (
    <button key={f.id} type="button" className="pick" onClick={() => { add([fromList(f)]); setQuery(''); }}>
      <span><span>{f.name}</span> <span className="meta">{hint(f)}</span></span><Icon name="plus" />
    </button>
  );
  if (cooking) return (
    <section className="panel estimate" aria-label={tr('Tariflerden seç')}>
      <div className="sheet-top">
        <h3>{tr('Tarifler')}</h3>
        <button type="button" className="square" aria-label={tr('Kapat')} onClick={() => setCooking(false)}><Icon name="close" /></button>
      </div>
      <RecipeBook onAdd={(recipe) => { add([fromRecipe(recipe)]); setCooking(false); }} />
    </section>
  );
  return (
    <section className="panel estimate" aria-label={tr('Karbonhidrat tahmini')}
      // Enter, içinde bulunduğu kayıt formunu göndermesin.
      onKeyDown={(e) => { if (e.key === 'Enter' && e.target instanceof HTMLInputElement) e.preventDefault(); }}>
      <div className="sheet-top">
        <h3>{tr('Karbonhidrat tahmini')}</h3>
        <button type="button" className="square" aria-label={tr('Tahmini kapat')} onClick={onClose}><Icon name="close" /></button>
      </div>
      {table && (
        <div>
          <label>{tr('Listeden yiyecek ekle')}<input value={query} placeholder={tr('Örneğin pilav')} autoComplete="off"
            onChange={(e) => setQuery(e.target.value)} /></label>
          {query.trim() && (
            <div className="matches" style={{ marginTop: '.75rem' }}>
              {found.map(row)}
              {!found.length && <p className="meta">{tr('Listede yok. Karbonhidratı paketinden veya bir besin tablosundan yazabilirsiniz.')}</p>}
            </div>
          )}
        </div>
      )}
      {!query.trim() && <>
      {table && table.photo !== 'none' && (
        <>
          <label className="photo">
            <Icon name="camera" /> {looking ? tr('Fotoğraf inceleniyor…') : tr('Fotoğraf çek veya seç')}
            <input type="file" accept="image/*" capture="environment" disabled={looking} onChange={look} />
          </label>
          <p className="meta">
            {tr('{0} Tabağın tamamını, yanında çatal veya kaşıkla çekin.', table.photo === 'test' ? tr('Fotoğraf tanıma servisi henüz bağlı değil; fotoğrafa bakılmaz, uydurma test sonucu gelir.')
              : tr('Fotoğraf incelenmek için Anthropic\'in Claude servisine gönderilir; günlükte saklanmaz.'))}
          </p>
        </>
      )}
      {table && (label ? <LabelForm margin={table.labelMargin ?? 0.2} onAdd={addLabel} onClose={() => setLabel(false)} />
        : <button type="button" className="with-icon" onClick={() => setLabel(true)}><Icon name="camera" />{' '}{tr('Paketli besinin etiketini oku')}</button>)}
      {table && !label && <button type="button" onClick={() => setCooking(true)}>{tr('Tariflerden seç')}</button>}
      {preview && <img className="preview" src={preview} alt={tr('Seçilen öğün fotoğrafı')} />}
      {test && <p className="banner"><strong>{tr('Test verisi.')}</strong>{' '}{tr('Fotoğraf sonucu uydurmadır, fotoğrafınıza bakılmadı. Bu sayıyla insülin yapmayın.')}</p>}
      {message && <p role="alert" className="banner">{message}</p>}
      {table && picks.length > 0 && (
        <div role="group" aria-label={tr('Öğündekiler')} ref={chosenList}>
          <h3>{tr('Öğündekiler')}</h3>
          {picks.map((p) => {
            const part = estimate(p, table);
            return (
              <div key={p.key} className="food" role="group" aria-label={p.name}>
                <div>
                  <strong>{p.name}</strong>
                  <button type="button" className="square" aria-label={tr('{0}: çıkar', p.name)} onClick={() => setPicks(picks.filter((o) => o.key !== p.key))}><Icon name="close" /></button>
                </div>
                <button type="button" className="square" aria-label={tr('Azalt')} disabled={!stepped(p, false)} onClick={() => change(p.key, { amount: stepped(p, false) })}>−</button>
                <label>{tr('Miktar')}<input value={p.amount} inputMode="decimal" autoComplete="off" onChange={(e) => change(p.key, { amount: e.target.value })} /></label>
                <button type="button" className="square" aria-label={tr('Artır')} onClick={() => change(p.key, { amount: stepped(p, true) })}><Icon name="plus" /></button>
                <label>{tr('Birim')}
                  <select value={String(p.unit)} onChange={(e) => {
                    const unit: Unit = e.target.value === 'photo' || e.target.value === 'weighed' ? e.target.value : Number(e.target.value);
                    change(p.key, { unit, amount: typeof unit === 'number' ? '1' : typeof p.unit === 'number' ? '' : p.amount });
                  }}>
                    {p.unit === 'photo' && <option value="photo">{tr('gram, fotoğraftan tahmin')}</option>}
                    {p.portions.map((o, i) => <option key={o.label} value={i}>{p.recipe ? o.label : `${o.label} (${formatNumber(o.grams)} ${p.measure ?? 'g'})`}</option>)}
                    {!p.recipe && <option value="weighed">{p.measure === 'ml' ? tr('ml, ölçüldü') : tr('gram, tartıldı')}</option>}
                  </select>
                </label>
                <p className="meta">{part ? tr('{0} g karbonhidrat ({1}–{2} g)', Math.round(part.carbs), Math.round(part.low), Math.round(part.high)) : tr('Miktarı sayı olarak yazın.')}</p>
              </div>
            );
          })}
        </div>
      )}
      {own.length > 0 && (
        <div role="group" aria-label={tr('Besinlerim')}>
          <h3>{tr('Besinlerim')}</h3>
          {own.map((f) => (
            <div key={f.id} className="own">
              {row(f)}
              <button type="button" className="square" aria-label={tr('{0}: listeden sil', f.name)} onClick={() => setRemoving(f)}><Icon name="close" /></button>
            </div>
          ))}
          {removing && (
            <div role="alert" className="banner">
              <p>{tr('{0} besinlerinizden silinsin mi? Eklenmiş öğünler değişmez.', removing.name)}</p>
              <button type="button" onClick={() => remove(removing)}>{tr('Evet, sil')}</button>
              <button type="button" onClick={() => setRemoving(undefined)}>{tr('Vazgeç')}</button>
            </div>
          )}
        </div>
      )}
      {often.length > 0 && <div role="group" aria-label={tr('Sık yenenler')}><h3>{tr('Sık yenenler')}</h3>{often.map(row)}</div>}
      {table && basic.length > 0 && <div role="group" aria-label={tr('Temel yiyecekler')}><h3>{tr('Temel yiyecekler')}</h3>{basic.map(row)}</div>}
      {table && (
        <div role="group" aria-label={tr('Bütün yiyecekler')}>
          <h3>{tr('Bütün yiyecekler')}</h3>
          {groups(table.foods).map((g) => (
            <details key={g}><summary>{g}</summary>{table.foods.filter((f) => f.group === g).map(row)}</details>
          ))}
        </div>
      )}
      {sum && (
        <>
          <p className="big" role="status">≈ {sum.carbs} <small>{tr('g, {0}–{1} g arası olabilir', sum.low, sum.high)}</small></p>
          <p className="meta">{tr('Yağ, sos ve tarif farkı fotoğrafta görünmez. Mutfak terazisiyle tartmak aralığı en çok daraltan adımdır. Buradan insülin dozu hesaplanmaz.')}</p>
          <button type="button" className="primary" onClick={() => onUse(sum, picks.map(({ key, ...p }) => p), test)}>{tr('Tahmini forma yaz')}</button>
        </>
      )}
      </>}
    </section>
  );
}
