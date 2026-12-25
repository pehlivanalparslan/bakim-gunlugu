import { useEffect, useRef, useState } from 'react';
import { signOut, SignedOut } from './api';
import { formatDateTime, formatShortDay, turkeyDay } from './format';
import { language, tr } from './i18n';
import { fetchNews, type Creator, type LinkKind, type NewsItem, type NewsKind, type NewsView, type Topic } from './newsApi';

type Tab = 'world' | 'research' | 'people';
const tabs = (): [Tab, string][] => [['world', tr('Haberler')], ['research', tr('Araştırmalar')], ['people', tr('Hesaplar')]];
const topicNames = (): Record<Topic, string> => ({
  daily: tr('günlük yaşam'), technology: tr('teknoloji'), sport: tr('spor'), food: tr('beslenme'), advocacy: tr('hak savunuculuğu'), podcast: tr('podcast'),
});
const LINKS: Record<LinkKind, string> = { blog: 'Blog', youtube: 'YouTube', instagram: 'Instagram', tiktok: 'TikTok', facebook: 'Facebook' };
const failedText = (kind: NewsKind) =>
  kind === 'world' ? tr('Bazı haber siteleri yanıt vermedi. Liste eksik veya eski olabilir; daha sonra yeniden bakın.')
    : kind === 'research' ? tr('PubMed yanıt vermedi. Liste eksik veya eski olabilir; daha sonra yeniden bakın.')
      : tr('Bazı hesaplar yanıt vermedi. Liste eksik veya eski olabilir; daha sonra yeniden bakın.');

const languageName = (code: string) => new Intl.DisplayNames([language()], { type: 'language' }).of(code)!;

/** Haberler, bilimsel yayınlar ve tip 1 diyabetli kişilerin hesapları. Günlükteki kayıtlardan ayrıdır, dışarıya kayıt göndermez. */
export function News({ personal = false, onSignedOut = () => {} }: { personal?: boolean; onSignedOut?: () => void }) {
  const [view, setView] = useState<NewsView>();
  const [failed, setFailed] = useState(false);
  const [leaveFailed, setLeaveFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const [tab, setTab] = useState<Tab>('world');
  const [lang, setLang] = useState('');
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;

  useEffect(() => {
    const abort = new AbortController();
    setFailed(false);
    fetchNews(abort.signal).then(setView, (e) => {
      if (abort.signal.aborted) return;
      if (e instanceof SignedOut) signedOut.current();
      else setFailed(true);
    });
    return () => abort.abort();
  }, [attempt]);

  return (
    <main className="news">
      <div className="top">
        <h1>{tr('Haberler')}</h1>
        {personal && <button onClick={() => signOut().then(onSignedOut, () => setLeaveFailed(true))}>{tr('Çıkış yap')}</button>}
      </div>
      {leaveFailed && <p role="alert" className="banner">{tr('Çıkış yapılamadı, oturum hâlâ açık. Yeniden deneyin.')}</p>}
      <p className="banner">{tr('Haberler ve paylaşımlar tıbbi öneri değildir. Dozunuzu ve tedavinizi bunlara göre değiştirmeyin.')}</p>
      {view?.service === 'test' && <p className="meta">{tr('Test verisi: başlıklar uydurmadır. Hesap listesi gerçektir.')}</p>}
      {failed && <div role="alert" className="banner">{tr('Haberler alınamadı.')} <button onClick={() => setAttempt(attempt + 1)}>{tr('Yeniden dene')}</button></div>}
      {!view && !failed && <p role="status">{tr('Yükleniyor…')}</p>}
      {view && (
        <>
          <div className="segments" role="group" aria-label={tr('Haber türü')}>
            {tabs().map(([key, label]) => <button key={key} aria-pressed={tab === key} onClick={() => { setTab(key); setLang(''); }}>{label}</button>)}
          </div>
          {tab === 'people' ? <People view={view} /> : <Headlines view={view} kind={tab} lang={lang} setLang={setLang} />}
        </>
      )}
    </main>
  );
}

function Headlines({ view, kind, lang, setLang }: { view: NewsView; kind: 'world' | 'research'; lang: string; setLang: (lang: string) => void }) {
  const items = view.items.filter((i) => i.kind === kind);
  const known = [...new Set(items.flatMap((i) => i.lang ?? []))].sort((a, b) => Number(b === language()) - Number(a === language()) || languageName(a).localeCompare(languageName(b), language()));
  const shown = items.filter((i) => !lang || i.lang === lang);
  return (
    <>
      {known.length > 1 && (
        <label>{tr('Haberin dili')}
          <select value={lang} onChange={(e) => setLang(e.target.value)}>
            <option value="">{tr('Bütün diller')}</option>
            {known.map((code) => <option key={code} value={code}>{languageName(code)}</option>)}
          </select>
        </label>
      )}
      <Failed view={view} kind={kind} />
      <section className="panel" aria-label={kind === 'world' ? tr('Haber başlıkları') : tr('Bilimsel yayınlar')}>
        {shown.length ? <List items={shown} /> : <p className="meta">{view.service === 'none' ? tr('Haber alma bu sunucuda kapalı.') : view.failed.includes(kind) ? tr('Gösterilecek başlık yok.')
          : kind === 'world' ? tr('Yeni haber bulunamadı.') : tr('Yeni yayın bulunamadı.')}</p>}
      </section>
      {kind === 'world'
        ? <p className="meta">{tr("Başlıklar üç haber sitesinden ve dünyadaki siteleri tarayan GDELT Project'ten gelir; tarih, haberin yayımlandığı veya ilk görüldüğü zamandır. Haberlerin doğruluğu denetlenmez, siteye bakıp siz değerlendirin.")} <Out url="https://theconversation.com/">The Conversation</Out>{' · '}<Out url="https://medicalxpress.com/">Medical Xpress</Out>{' · '}<Out url="https://www.sciencedaily.com/">Science Daily</Out>{' · '}<Out url="https://www.gdeltproject.org/">GDELT Project</Out></p>
        : <p className="meta">{tr('Kaynak: PubMed, ABD Ulusal Tıp Kütüphanesi. Karşılaştırmalı çalışmalar ve derlemeler; tarih, listeye eklendiği gündür. Tek bir çalışma kesin sonuç sayılmaz.')} <Out url="https://pubmed.ncbi.nlm.nih.gov/">PubMed</Out></p>}
    </>
  );
}

function People({ view }: { view: NewsView }) {
  const posts = view.items.filter((i) => i.kind === 'post');
  return (
    <>
      <p className="meta">{tr('Kendi tip 1 diyabetini herkese açık anlatan kişiler. Bu uygulamayla bağları yoktur, uygulamayı önermezler. Yazdıkları kendi deneyimleridir.')}</p>
      <Failed view={view} kind="post" />
      {!!posts.length && <section className="panel" aria-label={tr('Son paylaşımlar')}><h2>{tr('Son paylaşımlar')}</h2><List items={posts} /></section>}
      <section className="panel" aria-label={tr('Kişiler')}>
        <h2>{tr('Kişiler')}</h2>
        <ul className="care-rows">{view.creators.map((c) => <Person key={c.id} creator={c} />)}</ul>
      </section>
      <p className="meta">
        {tr('Bağlantılar o servisin kendi sitesinde veya uygulamasında açılır; orada o servisin gizlilik kuralları geçerlidir.')}{' '}
        {view.youtube
          ? <>{tr('Video başlıkları YouTube API Hizmetleri ile alınır.')} <Out url="https://www.youtube.com/t/terms">{tr('YouTube Hizmet Şartları')}</Out>{' · '}<Out url="https://policies.google.com/privacy">{tr('Google Gizlilik Politikası')}</Out></>
          : tr('Son paylaşımlar yalnız blog yazılarını gösterir; videolar ve sosyal medya paylaşımları için hesaba gidin.')}
      </p>
    </>
  );
}

const Person = ({ creator: { name, lang, topics, links } }: { creator: Creator }) => (
  <li className="person">
    <h3>{name}</h3>
    <p className="meta">{[languageName(lang), ...topics.map((t) => topicNames()[t])].join(' · ')}</p>
    <div className="buttons">{links.map((l) => <Out key={l.url} url={l.url} label={`${name}, ${LINKS[l.kind]}`} button>{LINKS[l.kind]}</Out>)}</div>
  </li>
);

const Failed = ({ view, kind }: { view: NewsView; kind: NewsKind }) =>
  view.failed.includes(kind) ? <p role="status" className="banner">{failedText(kind)}</p> : null;

const List = ({ items }: { items: NewsItem[] }) => (
  <ul className="care-rows">
    {items.map((i) => (
      <li key={i.url} className="headline">
        <Out url={i.url} lang={i.lang}>{i.title}</Out>
        <p className="meta">{[i.source, i.kind === 'world' ? formatDateTime(i.at) : formatShortDay(turkeyDay(i.at)), i.kind !== 'research' && i.lang && languageName(i.lang), i.video && tr('video')].filter(Boolean).join(' · ')}</p>
      </li>
    ))}
  </ul>
);

/** Dış siteye, günlüğün adresini bildirmeden yeni sekmede. */
const Out = ({ url, label, lang, button, children }: { url: string; label?: string; lang?: string; button?: boolean; children: string }) => (
  <a className={button ? 'out button' : 'out'} href={url} target="_blank" rel="noopener noreferrer" aria-label={label} lang={lang}>{children}</a>
);
