import { useEffect, useRef, useState } from 'react';
import { signOut, SignedOut } from './api';
import { Icon } from './Icon';
import { tr } from './i18n';
import { allergens, amount, difficulty, fetchRecipes, filters, meals, minutes, ofMeal, picture, range, suggestion, type Recipe, type RecipeFilter, type RecipeMeal } from './recipeBook';

/** Tip 1 diyabete uygun tarifler bölümü. */
export function Recipes({ personal = false, onSignedOut = () => {}, onAdd }: { personal?: boolean; onSignedOut?: () => void; onAdd?: (recipe: Recipe) => void }) {
  const [leaveFailed, setLeaveFailed] = useState(false);
  return (
    <main className="recipes">
      <div className="top">
        <h1>{tr('Tarifler')}</h1>
        {personal && <button onClick={() => signOut().then(onSignedOut, () => setLeaveFailed(true))}>{tr('Çıkış yap')}</button>}
      </div>
      {leaveFailed && <p role="alert" className="banner">{tr('Çıkış yapılamadı, oturum hâlâ açık. Yeniden deneyin.')}</p>}
      <RecipeBook onAdd={onAdd} onSignedOut={onSignedOut} />
    </main>
  );
}

/** Öğünlere göre tarifler ve seçilen tarif. Kayıt eklemez; `onAdd` yoksa kişi öğün ekleyemez ve düğme görünmez. */
export function RecipeBook({ onAdd, onSignedOut }: { onAdd?: (recipe: Recipe) => void; onSignedOut?: () => void }) {
  const [recipes, setRecipes] = useState<Recipe[]>();
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const [filter, setFilter] = useState<RecipeFilter>();
  const [whole, setWhole] = useState<RecipeMeal>();
  const [shown, setShown] = useState<Recipe>();
  const [now] = useState(() => new Date().toISOString());
  /** Tariften dönünce odak ve kaydırma açılan karta geri gelir. */
  const opener = useRef<HTMLElement>(null);
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;

  useEffect(() => {
    const abort = new AbortController();
    setFailed(false);
    fetchRecipes(abort.signal).then((list) => { if (!abort.signal.aborted) setRecipes(list); }, (e) => {
      if (abort.signal.aborted) return;
      if (e instanceof SignedOut && signedOut.current) signedOut.current();
      else setFailed(true);
    });
    return () => abort.abort();
  }, [attempt]);
  useEffect(() => { if (!shown) opener.current?.focus(); }, [shown]);

  if (failed) return <div role="alert" className="banner">{tr('Tarifler alınamadı.')} <button type="button" onClick={() => setAttempt(attempt + 1)}>{tr('Yeniden dene')}</button></div>;
  if (!recipes) return <p role="status">{tr('Yükleniyor…')}</p>;

  const card = (r: Recipe) => (
    <button key={r.id} type="button" className="recipe-card" onClick={(e) => { opener.current = e.currentTarget; setShown(r); }}>
      <Picture recipe={r} />
      <strong>{r.name}</strong>
      <span className="recipe-carbs">{tr('{0} g karbonhidrat', Math.round(r.perServing.carbs))}</span>
      <span className="meta">{tr('{0} dk · {1} kcal', minutes(r), Math.round(r.perServing.kcal))}</span>
    </button>
  );
  const names = Object.fromEntries(meals()), next = filter ? undefined : suggestion(recipes, now);
  return (
    <>
      <div className="recipe-list" hidden={!!shown}>
        {next && <section aria-label={tr('Sıradaki öğün için: {0}', names[next.meal])}><h2>{tr('Sıradaki öğün için: {0}', names[next.meal])}</h2>{card(next)}</section>}
        <div className="chips" role="group" aria-label={tr('Süz')}>
          {filters().map(([key, label]) => <button key={key} type="button" aria-pressed={filter === key} onClick={() => setFilter(filter === key ? undefined : key)}>{label}</button>)}
        </div>
        {filter === 'noGluten' && <p className="meta">{tr('Paketli ürünlere gluten bulaşmış olabilir; etiketini yine kontrol edin.')}</p>}
        {meals().map(([meal, name]) => {
          const found = ofMeal(recipes, meal, filter), open = whole === meal;
          const more = open ? tr('Daha az göster') : tr('Tümünü gör ({0})', found.length);
          return found.length > 0 && (
            <section key={meal} aria-label={name}>
              <div className="panel-top">
                <h2>{name}</h2>
                {found.length > 2 && <button type="button" aria-label={`${name}, ${more}`} onClick={() => setWhole(open ? undefined : meal)}>{more}</button>}
              </div>
              <div className={open ? 'recipe-grid' : 'recipe-strip'}>{found.map(card)}</div>
            </section>
          );
        })}
        <p className="meta">{tr('Karbonhidrat, malzemelerin gramından hesaplanır; lif hariçtir. Tarifler tedavi önerisi değildir.')}</p>
      </div>
      {shown && <RecipePage key={shown.id} recipe={shown} onAdd={onAdd} onBack={() => setShown(undefined)} />}
    </>
  );
}

/** Çizimin zemini saydamdır; rengi görünüm verir. */
const Picture = ({ recipe }: { recipe: Recipe }) => <span className={`recipe-picture ${recipe.meal}`}><img src={picture(recipe)} alt="" width={800} height={600} loading="lazy" /></span>;

function RecipePage({ recipe: r, onAdd, onBack }: { recipe: Recipe; onAdd?: (recipe: Recipe) => void; onBack: () => void }) {
  const [part, setPart] = useState<'recipe' | 'nutrition'>('recipe');
  const [servings, setServings] = useState(r.servings);
  const heading = useRef<HTMLHeadingElement>(null);
  const top = useRef<HTMLElement>(null);
  useEffect(() => { heading.current?.focus({ preventScroll: true }); top.current?.scrollIntoView?.({ block: 'start' }); }, []);
  const one = r.perServing, grams = (n: number) => tr('{0} g', Math.round(n));
  return (
    <article className="recipe-page" ref={top}>
      <div className="sheet-top">
        <button type="button" className="square" aria-label={tr('Tariflere dön')} onClick={onBack}><Icon name="back" /></button>
        <h2 ref={heading} tabIndex={-1}>{r.name}</h2>
      </div>
      <div className="recipe-main">
        <div>
          <Picture recipe={r} />
          <p>{r.about}</p>
          <div className="panel">
            <p className="big recipe-total">{tr('{0} g', Math.round(one.carbs))}</p>
            <p><strong>{r.serving ? tr('karbonhidrat, 1 porsiyonda ({0})', r.serving) : tr('karbonhidrat, 1 porsiyonda')}</strong></p>
            <p className="meta">{tr('{0} g arası olabilir. Malzemeleri tartmak ve yemeği eşit porsiyonlara bölmek aralığı daraltır.', range(r))}</p>
          </div>
          <dl className="recipe-facts">
            <div><dt className="meta">{tr('Hazırlama')}</dt><dd>{tr('{0} dakika', r.prepMinutes)}</dd></div>
            <div><dt className="meta">{tr('Pişirme')}</dt><dd>{r.cookMinutes ? tr('{0} dakika', r.cookMinutes) : tr('Pişmez')}</dd></div>
            <div><dt className="meta">{tr('Zorluk')}</dt><dd>{difficulty(r)}</dd></div>
            <div><dt className="meta">{tr('Enerji')}</dt><dd>{tr('{0} kcal', Math.round(one.kcal))}</dd></div>
          </dl>
          {onAdd && <button type="button" className="primary" onClick={() => onAdd(r)}>{tr('Öğüne ekle')}</button>}
        </div>
        <div>
          <div className="segments" role="group" aria-label={tr('Bölüm')}>
            <button type="button" aria-pressed={part === 'recipe'} onClick={() => setPart('recipe')}>{tr('Tarif')}</button>
            <button type="button" aria-pressed={part === 'nutrition'} onClick={() => setPart('nutrition')}>{tr('Besin değerleri')}</button>
          </div>
          {part === 'recipe' ? (
            <>
              <section className="panel" aria-label={tr('Malzemeler')}>
                <h3>{tr('Malzemeler')}</h3>
                <div className="recipe-servings">
                  <strong role="status">{tr('{0} porsiyon', servings)}</strong>
                  <button type="button" className="square" aria-label={tr('Porsiyonu azalt')} disabled={servings <= 1} onClick={() => setServings(servings - 1)}>−</button>
                  <button type="button" className="square" aria-label={tr('Porsiyonu artır')} disabled={servings >= 12} onClick={() => setServings(servings + 1)}><Icon name="plus" /></button>
                </div>
                <p className="meta">{tr('Porsiyon sayısı malzemeleri değiştirir; bir porsiyonun karbonhidratı aynı kalır.')}</p>
                <ul className="care-rows recipe-rows">
                  {r.ingredients.map((i) => (
                    <li key={i.name}><span><strong>{i.name}</strong> <span className="meta">{tr('{0} g karbonhidrat', Math.round((i.carbs * servings) / r.servings))}</span></span><span>{amount(r, i, servings)}</span></li>
                  ))}
                </ul>
              </section>
              <section className="panel" aria-label={tr('Yapılışı')}><h3>{tr('Yapılışı')}</h3><ol className="recipe-steps">{r.steps.map((s) => <li key={s}>{s}</li>)}</ol></section>
            </>
          ) : (
            <>
              <section className="panel" aria-label={tr('1 porsiyonda')}>
                <h3>{tr('1 porsiyonda')}</h3>
                <ul className="care-rows recipe-rows">
                  {([[tr('Karbonhidrat (lif hariç)'), grams(one.carbs)], [tr('Lif'), grams(one.fiber)], [tr('Protein'), grams(one.protein)], [tr('Yağ'), grams(one.fat)], [tr('Enerji'), tr('{0} kcal', Math.round(one.kcal))]])
                    .map(([name, value]) => <li key={name}><span>{name}</span><strong>{value}</strong></li>)}
                </ul>
              </section>
              {r.contains.length > 0 && <section className="panel"><p><strong>{tr('İçinde var: {0}', allergens(r))}</strong></p><p className="meta">{tr('Alerjiniz varsa paketli ürünlerin etiketini de kontrol edin.')}</p></section>}
              <p className="banner">{tr('Yağı veya proteini yüksek öğünler şekeri birkaç saat sonra da yükseltebilir; sonraki saatlerde ölçüme bakın.')}</p>
              <p className="banner">{tr('Tarifler düşük şekeri düzeltmek için uygun değildir. Düşük şekerde hızlı etkili şeker alın.')}</p>
              <p className="meta">{tr("Karbonhidrat uygulamanın yiyecek listesinden ve ABD Tarım Bakanlığı'nın FoodData Central verisinden, diğer değerler FoodData Central'dan hesaplanmıştır.")}</p>
            </>
          )}
        </div>
      </div>
    </article>
  );
}
