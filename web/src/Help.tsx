import { useEffect, useRef, useState } from 'react';
import { SignedOut } from './api';
import { Sheet } from './careParts';
import { formatDateTime } from './format';
import { countries, countryName, dial, directions, emergencyNumber, FALLBACK, findPlaces, formatDistance, keepCountry, locate, mapSearch, savedCountry, type Place, type PlaceKind, type PlacesView } from './help';
import { Icon } from './Icon';
import { tr } from './i18n';

const OTHER = '';

/** Her ekrandan, giriş yapmadan da açılır. canSearch: giriş yapılmışsa yakındakiler listelenir; yoksa yalnız harita bağlantısı vardır. */
export function HelpButton({ canSearch = false }: { canSearch?: boolean }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <button className="with-icon" onClick={() => setOpen(true)}><Icon name="phone" />{tr('Acil yardım')}</button>
      {open && <Help canSearch={canSearch} onClose={() => setOpen(false)} />}
    </>
  );
}

/** Acil numara, yakındaki hastane ve eczane, randevu yolları. country: seyahat rehberinden seçili ülkeyle açmak için. */
export function Help({ canSearch = false, country: asked, onClose }: { canSearch?: boolean; country?: string; onClose: () => void }) {
  const [country, setCountry] = useState(asked ?? savedCountry);
  const [found, setFound] = useState<string>();
  const number = emergencyNumber(country);
  return (
    <Sheet title={tr('Acil yardım')} onClose={onClose}>
      <section className="panel help" aria-label={tr('Acil numara')}>
        <a className="call" href={dial(number ?? FALLBACK)}><span><Icon name="phone" /> {tr("Acil çağrı: {0}", number ?? FALLBACK)}</span></a>
        <p>{tr('Bayılma, nöbet, yutamama, hızlı ve derin soluma, uyku hâli, durmayan kusma: yer aramayın, önce acil numarayı arayın. Yutamayan kişinin ağzına hiçbir şey vermeyin.')}</p>
        <label>{tr('Bulunduğunuz ülke')}
          <select value={country} onChange={(e) => { setCountry(e.target.value); setFound(undefined); keepCountry(e.target.value); }}>
            {countries().map((c) => <option key={c.code} value={c.code}>{c.name}</option>)}
            {/* Konumdan veya seyahatten gelen ülke listede olmayabilir; o zaman yanlışlıkla Türkiye seçili görünmesin. */}
            {country && !number && <option value={country}>{countryName(country)}</option>}
            <option value={OTHER}>{tr('Listede yok')}</option>
          </select>
        </label>
        {found && <p role="status" className="meta">{tr('Ülke konumunuza göre seçildi: {0}.', countryName(found))}</p>}
        {!number ? <p className="banner">{tr("Bu ülkenin numarasını doğrulayamadık. Çoğu ülkede cep telefonundan 112 acil hattı arar; açılmazsa yanınızdakilere yerel numarayı sorun.")}</p>
          : country !== 'TR' && <p className="meta">{tr("Numaralar Aralık 2026'da kontrol edildi, değişmiş olabilir. Açılmazsa 112'yi deneyin.")}</p>}
      </section>
      <Nearby country={country} canSearch={canSearch} onCountry={(code) => { if (code !== country) { setCountry(code); setFound(code); } }} />
      <Appointment country={country} />
    </Sheet>
  );
}

const TITLES = () => ({ hospital: tr('En yakın hastane'), pharmacy: tr('En yakın eczane') });

function Nearby({ country, canSearch, onCountry }: { country: string; canSearch: boolean; onCountry: (code: string) => void }) {
  const [kind, setKind] = useState<PlaceKind>();
  const [view, setView] = useState<PlacesView>();
  const [error, setError] = useState<string>();
  const abort = useRef<AbortController>(undefined);
  useEffect(() => () => abort.current?.abort(), []);

  const search = async (next: PlaceKind) => {
    abort.current?.abort();
    const mine = abort.current = new AbortController();
    setKind(next);
    setView(undefined);
    setError(undefined);
    try {
      const result = await findPlaces(next, await locate(), mine.signal);
      if (mine.signal.aborted) return;
      setView(result);
      if (result.country && !result.test) onCountry(result.country);
    } catch (e) {
      if (!mine.signal.aborted) setError(e instanceof SignedOut ? tr('Oturumunuz kapanmış; aramak için yeniden giriş yapın.') : (e as Error).message);
    }
  };
  return (
    <section className="panel help" aria-label={tr('Yakındakiler')}>
      <h3>{tr('Yakındakiler')}</h3>
      {canSearch ? (
        <>
          <div className="buttons">
            {(['hospital', 'pharmacy'] as const).map((k) => <button key={k} aria-pressed={kind === k} onClick={() => search(k)}>{TITLES()[k]}</button>)}
          </div>
          <p className="meta">{tr('Konumunuz yalnız düğmeye basınca sorulur. Yaklaşık 100 metreye yuvarlanır, adınız ve sağlık verileriniz olmadan arama servisine gönderilir ve saklanmaz.')}</p>
        </>
      ) : <p className="meta">{tr('Uygulamanın içinde aramak için giriş yapın. Harita girişsiz de açılır; konumunuzu harita uygulaması kullanır.')}</p>}
      {kind && !view && !error && <p role="status">{tr('Aranıyor…')}</p>}
      {error && <p role="alert" className="banner">{error} {tr('Haritada arayabilirsiniz.')}</p>}
      {view && kind && <Results view={view} kind={kind} />}
      <div className="buttons">{(['hospital', 'pharmacy'] as const).map((k) => <a key={k} className="out button" href={mapSearch(k, country)} target="_blank" rel="noopener noreferrer">{k === 'hospital' ? tr('Haritada hastane ara') : tr('Haritada eczane ara')}</a>)}</div>
      {country === 'TR' && <p className="meta">{tr("Resmî nöbetçi eczane listesi e-Devlet'tedir: \"TİTCK Nöbetçi Eczane Sorgulama\" diye arayın.")} <a className="out" href="https://www.turkiye.gov.tr/" target="_blank" rel="noopener noreferrer">e-Devlet</a></p>}
    </section>
  );
}

function Results({ view, kind }: { view: PlacesView; kind: PlaceKind }) {
  return (
    <div role="region" aria-label={TITLES()[kind]}>
      {view.test && <p className="meta">{tr('Test verisi: yerler uydurmadır.')}</p>}
      {view.duty === 'listed' ? <p>{tr('Şu an nöbetçi olduğu yazan eczaneler. Liste resmî değildir; gitmeden önce arayın.')}</p>
        : kind === 'pharmacy' ? <p className="banner">{view.duty === 'failed' && tr('Nöbetçi listesi alınamadı.')} {tr('Bu eczanelerin şu an açık veya nöbetçi olduğu bilinmiyor. Gitmeden önce arayın.')}</p>
          : <p className="banner">{tr('Hastanenin şu an açık olduğu ve diyabet aciline baktığı bilinmiyor. Durum acilse önce acil numarayı arayın.')}</p>}
      {!view.places.length && <p>{tr('Kaynakta yakın bir yer bulunamadı. Bu, yakında olmadığı anlamına gelmez.')}</p>}
      <ul className="care-rows">{view.places.map((p) => <Found key={`${p.latitude},${p.longitude}`} place={p} kind={kind} />)}</ul>
      {view.duty !== 'listed' && !view.test && <p className="meta">{tr('Kaynak:')} <a className="out" href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener noreferrer">© OpenStreetMap</a>. {tr('Gönüllülerin yazdığı veridir; eksik veya eski olabilir. Uzaklık kuş uçuşudur.')}</p>}
    </div>
  );
}

function Found({ place, kind }: { place: Place; kind: PlaceKind }) {
  const name = place.name ?? (kind === 'hospital' ? tr('Adı yazılmamış hastane') : tr('Adı yazılmamış eczane'));
  return (
    <li className="person">
      <h4>{name}</h4>
      <p className="meta">{[formatDistance(place.distanceM), place.address].filter(Boolean).join(' · ')}</p>
      {kind === 'hospital' && <p>{place.emergency === true ? tr('Kaynakta acil servisi var yazıyor') : place.emergency === false ? tr('Kaynakta acil servisi yok yazıyor') : tr('Acil servisi olup olmadığı yazmıyor')}</p>}
      {place.dutyUntil && <p>{tr('Nöbet bitişi: {0}', formatDateTime(place.dutyUntil))}</p>}
      {place.hours && <p className="meta">{tr('Kaynakta yazan saatler: {0}', place.hours)}</p>}
      <div className="buttons">
        {place.phone && <a className="out button" href={dial(place.phone)} aria-label={tr('{0}, ara', name)}>{place.phone}</a>}
        <a className="out button" href={directions(place)} target="_blank" rel="noopener noreferrer" aria-label={tr('{0}, yol tarifi', name)}>{tr('Yol tarifi')}</a>
      </div>
    </li>
  );
}

function Appointment({ country }: { country: string }) {
  return (
    <section className="panel help" aria-label={tr('Randevu')}>
      <h3>{tr('Randevu')}</h3>
      {country === 'TR' ? (
        <>
          <p>{tr("Devlet hastanesinde doktor ve saat MHRS'de seçilir. MHRS'nin başka uygulamalara açık bir randevu servisi bulunamadığı için buradan yalnız oraya geçilir.")}</p>
          <div className="buttons">
            <a className="out button" href="https://www.mhrs.gov.tr/" target="_blank" rel="noopener noreferrer">{tr("MHRS'yi aç")}</a>
            <a className="out button" href="tel:182">{tr('Alo 182')}</a>
          </div>
          <p>{tr('Özel hastanede randevu, hastanenin kendi sitesinden veya telefonundan alınır.')}</p>
        </>
      ) : <p>{tr('Seyahat sağlık sigortanızın yardım hattı anlaşmalı hastaneyi söyler ve çoğu zaman randevuyu da alır. Sigortanız yoksa hastaneyi doğrudan arayın.')}</p>}
    </section>
  );
}
