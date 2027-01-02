import { Fragment, useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { fetchDay, fetchSession, setSeparate, SignedOut, signOut, type CareEvent, type DayView, type EntryType, type Session } from './api';
import { addDays, describe, detailFields, formatAge, formatDateTime, formatDay, formatNumber, formatTime, formatUnits, gapText, glucoseText, isGlucose, itemRow, separateChoice, toItems, turkeyDay, type Filter, type Item } from './format';
import { AttentionCard } from './Attention';
import { AddMenu, useAddable } from './AddMenu';
import { Care } from './Care';
import { DayOverview } from './DayOverview';
import { EntryForm } from './EntryForm';
import { GlucoseChart } from './GlucoseChart';
import { Icon, type IconName } from './Icon';
import { may, MeContext, useMay, type Me } from './me';
import { HelpButton } from './Help';
import type { Pick } from './meal';
import { News } from './News';
import { Recipes } from './Recipes';
import { fromRecipe } from './recipeBook';
import { NightScreen } from './NightScreen';
import { NowDialog } from './Now';
import { ConsentPanel, ConsentScreen, PrivacyNotice, type ConsentInfo } from './Privacy';
import { ReportView } from './Report';
import { Settings, SettingsButton } from './Settings';
import { Sharing } from './Sharing';
import { People } from './People';
import { PeopleSignIn } from './PeopleSignIn';
import { SignIn } from './SignIn';
import { isPhone, keepInvite, takeInvite } from './invite';
import { OpenInApp } from './InviteCard';
import { Whose } from './Whose';
import { Tasks } from './Tasks';
import { newest } from './newest';
import { useAutoRefresh } from './useAutoRefresh';
import { language, onLanguageChange, tr } from './i18n';
import type { Addable, Command, SpokenEntry } from './voice';
import { VoiceSheet, type Spoken } from './VoiceSheet';


const FILTERS = (): [Filter, string][] => [['all', tr('Tümü')], ['glucose', tr('Şeker')], ['meal', tr('Öğün')], ['insulin', tr('İnsülin')]];

/** Dil değişince ekranlar ve sunucunun yazdığı metinler baştan alınır. */
export function LocalizedApp() {
  const code = useSyncExternalStore(onLanguageChange, language);
  return <App key={code} />;
}

/** Oturum durumuna göre giriş ekranını veya günlüğü gösterir. */
export function App() {
  const [session, setSession] = useState<Session | 'error'>();
  const [attempt, setAttempt] = useState(0);
  const check = () => setAttempt((n) => n + 1);

  useEffect(() => {
    const abort = new AbortController();
    fetchSession(abort.signal).then(setSession, () => { if (!abort.signal.aborted) setSession('error'); });
    return () => abort.abort();
  }, [attempt]);

  // Açık sekmede de davet bağlantısı açılabilir; o zaman sayfa yenilenmez.
  const [invite, showInvite] = useState(takeInvite);
  const setInvite = (code: string | undefined) => { keepInvite(code); showInvite(code); };
  useEffect(() => {
    const arrived = () => showInvite(takeInvite());
    window.addEventListener('hashchange', arrived);
    return () => window.removeEventListener('hashchange', arrived);
  }, []);

  if (session && session !== 'error' && session.signedIn) {
    return session.manyDiaries ? <People invite={invite} setInvite={setInvite} onSignedOut={check}>{(opened, reload) => <Opened session={opened} onSignedOut={reload} />}</People>
      : <Opened session={session} onSignedOut={check} />;
  }
  if (session && session !== 'error' && session.screen) return <NightScreen onLeft={check} />;
  return (
    <main className="signin">
      <div className="tools"><HelpButton /><SettingsButton /></div>
      <h1>{tr('Bakım Günlüğü')}</h1>
      {!session && <p role="status">{tr('Yükleniyor…')}</p>}
      {session === 'error' && (
        <div role="alert" className="banner">
          {tr('Sunucuya ulaşılamadı. Arka ucun çalıştığını kontrol edin.')}{' '}<button onClick={check}>{tr('Yeniden dene')}</button>
        </div>
      )}
      {invite && isPhone() && <OpenInApp code={invite} />}
      {session && session !== 'error' && (session.manyDiaries ? <PeopleSignIn accountExists={session.accountExists} consent={session.consent} invite={invite} setInvite={setInvite} onSignedIn={check} />
        : <SignIn key={invite} accountExists={session.accountExists} invite={invite} onSignedIn={() => { setInvite(undefined); check(); }} />)}
      {session && session !== 'error' && session.consent && <PrivacyNotice info={session.consent} />}
    </main>
  );
}

/** Günlüğün ekranları; açık rıza isteniyorsa ondan önce hiçbiri açılmaz. */
function Opened({ session: { personal, me, communityUrl, consent }, onSignedOut }: { session: Session; onSignedOut: () => void }) {
  if (consent && !consent.givenAt) return <ConsentScreen info={consent} owner={!!me?.owner} onDone={onSignedOut} />;
  return <MeContext value={me}><Sections personal={personal} me={me} communityUrl={communityUrl} consent={consent} onSignedOut={onSignedOut} /></MeContext>;
}

const SECTIONS = () => ([['diary', tr('Günlük')], ['report', tr('Rapor')], ['care', tr('Bakım')], ['tasks', tr('Görevler')], ['recipes', tr('Tarifler')], ['news', tr('Haberler')], ['sharing', tr('Paylaşım')]] as const);
type Section = ReturnType<typeof SECTIONS>[number][0];

function visible(section: Section, personal: boolean, me?: Me): boolean {
  switch (section) {
    case 'diary': return may(me, 'glucose') || may(me, 'insulin') || may(me, 'meals');
    case 'report': return may(me, 'glucose', 'insulin', 'meals', 'history');
    case 'care': return may(me, 'care') || may(me, 'card') || may(me, 'health');
    case 'tasks': return may(me, 'tasks');
    // Hiçbir şey paylaşılmayan kişiye yalnız haberler değil, bunun nedeni gösterilir.
    case 'recipes':
    case 'news': return !me || me.permissions.length > 0;
    case 'sharing': return personal && !!me && may(me, 'sharing');
  }
}

function Sections({ personal, me, communityUrl, consent, onSignedOut }: { personal: boolean; me?: Me; communityUrl?: string; consent?: ConsentInfo; onSignedOut: () => void }) {
  const shown = SECTIONS().filter(([key]) => visible(key, personal, me));
  const [chosen, setSection] = useState<Section>('diary');
  // İzin daraldıysa kişi göremediği bölümde kalmaz.
  const section = shown.some(([key]) => key === chosen) ? chosen : shown[0]?.[0];
  const [listening, setListening] = useState(false);
  const [settings, setSettings] = useState(false);
  const [spoken, setSpoken] = useState<Spoken>();
  const [pick, setPick] = useState<Pick>();
  const addable = useAddable();
  const allowed = useMay();

  /** Komutu yerine getirir; getiremiyorsa nedenini döndürür. */
  const obey = (next: Spoken): string | undefined => {
    const { command } = next;
    const place = placeOf(command);
    if (command.kind === 'add' && !addable(command.what)) return tr('Bu kayıt türünü ekleme izniniz yok.');
    if (command.kind === 'entry' && !allowed('write', NEEDS[command.type])) return tr('Bu kayıt türünü ekleme izniniz yok.');
    if (command.kind === 'ask' && !allowed('dose')) return tr('"Şimdi ne yapmalı?" sizinle paylaşılmadı.');
    if (place === 'settings') setSettings(true);
    else if (!shown.some(([key]) => key === place)) return tr('Bu bölüm sizinle paylaşılmadı.');
    else {
      setSection(place);
      setSpoken(place === 'diary' ? next : undefined);
    }
    setListening(false);
  };
  return (
    <>
      <a className="skip" href="#icerik">{tr('İçeriğe geç')}</a>
      <div className="tools">
        <HelpButton canSearch />
        <button className="with-icon" onClick={() => setListening(true)}><Icon name="mic" />{tr('Sesli komut')}</button>
        <button className="with-icon" onClick={() => setSettings(true)}><Icon name="settings" />{tr('Ayarlar')}</button>
      </div>
      {listening && <VoiceSheet onCommand={obey} onClose={() => setListening(false)} />}
      {settings && <Settings onClose={() => setSettings(false)} />}
      <nav className="sections" aria-label={tr('Bölümler')}>
        <div className="segments">
          {shown.map(([key, label]) => (
            <button key={key} aria-current={section === key ? 'page' : undefined} onClick={() => setSection(key)}>{label}</button>
          ))}
          {/* Ayrı adres ve ayrı sekme: topluluk sayfası günlüğe ulaşamaz, günlüğün adresini de öğrenmez. */}
          {communityUrl && <a href={communityUrl} target="_blank" rel="noopener noreferrer">{tr('Topluluk')}<span className="hidden-text"> {tr('(yeni sekmede açılır)')}</span></a>}
        </div>
      </nav>
      <div id="icerik" tabIndex={-1} />
      {me && !me.owner && <p className="meta context">{tr('{0} olarak girdiniz. Erişiminiz {1} zamanına kadar.', me.name, formatDateTime(me.until!))}</p>}
      {!section ? <main><p>{tr('Sizinle henüz bir bölüm paylaşılmadı.')}</p><button onClick={() => signOut().then(onSignedOut, () => {})}>{tr('Çıkış yap')}</button></main>
        : section === 'tasks' ? <Tasks personal={personal} onSignedOut={onSignedOut} />
        : section === 'news' ? <News personal={personal} onSignedOut={onSignedOut} />
        : section === 'recipes' ? <Recipes personal={personal} onSignedOut={onSignedOut} onAdd={allowed('write', 'meals') ? (recipe) => { setPick(fromRecipe(recipe)); setSection('diary'); } : undefined} />
        : section === 'sharing' ? <><Sharing me={me} onSignedOut={onSignedOut} />{consent && me?.owner && <ConsentPanel info={consent} onWithdrawn={onSignedOut} />}</>
        : section === 'care' ? <Care personal={personal} onSignedOut={onSignedOut} /> : <Diary tab={section} personal={personal} onSignedOut={onSignedOut} spoken={spoken} onSpokenTaken={() => setSpoken(undefined)}
            pick={pick} onPickTaken={() => setPick(undefined)} />}
    </>
  );
}

const NEEDS = { meal: 'meals', fingerstick: 'glucose', insulin: 'insulin' } as const;

/** Komutun açtığı yer. Web'de canlı ekran yoktur; son şeker günlüktedir. */
function placeOf(command: Command): Section | 'settings' {
  if (command.kind !== 'go') return 'diary';
  switch (command.to) {
    case 'live': case 'today': case 'previous': case 'next': return 'diary';
    default: return command.to;
  }
}

export function Diary({ tab = 'diary', personal = false, onSignedOut = () => {}, spoken, onSpokenTaken = () => {}, pick, onPickTaken = () => {} }: {
  tab?: 'diary' | 'report'; personal?: boolean; onSignedOut?: () => void; spoken?: Spoken; onSpokenTaken?: () => void; pick?: Pick; onPickTaken?: () => void;
}) {
  const [requested, setRequested] = useState('today');
  const [result, setResult] = useState<{ requested: string; view?: DayView; error?: boolean }>();
  const [attempt, setAttempt] = useState(0);
  const [filter, setFilter] = useState<Filter>('all');
  const [open, setOpen] = useState<Item>();
  const [form, setForm] = useState<{ event?: CareEvent; type?: EntryType; spoken?: { entry: SpokenEntry; text: string }; pick?: Pick }>();
  const [adding, setAdding] = useState<boolean | Addable>(false);
  const [asking, setAsking] = useState(false);
  const [notice, setNotice] = useState<{ savedId?: string; text?: string }>();

  const allowed = useMay();
  const [leaveFailed, setLeaveFailed] = useState(false);
  // Geri çağrı her çizimde değişse de gün yeniden yüklenmesin.
  const signedOut = useRef(onSignedOut);
  signedOut.current = onSignedOut;
  const load = useRef(() => {});

  useEffect(() => {
    const abort = new AbortController();
    const start = newest();
    load.current = () => {
      const fresh = start();
      return fetchDay(requested, abort.signal).then(
        (view) => { if (!abort.signal.aborted && fresh()) setResult({ requested, view }); },
        (e) => {
          if (abort.signal.aborted || !fresh()) return;
          if (e instanceof SignedOut) signedOut.current();
          else setResult({ requested, error: true });
        },
      );
    };
    setResult(undefined);
    load.current();
    return () => abort.abort();
  }, [requested, attempt]);

  useAutoRefresh(personal, !!open || !!form || !!adding || asking, () => load.current(), onSignedOut);

  // Yalnız istenen güne ait yanıt gösterilir; başka günün verisi yeni tarih altında görünmez.
  const current = result?.requested === requested ? result : undefined;

  const go = (day: string) => { setNotice(undefined); setRequested(day); };
  const reload = () => setAttempt((n) => n + 1);

  // Sesli komut gün yüklenince uygulanır; yüklenemezse sonradan beklenmedik anda açılmasın diye bırakılır.
  useEffect(() => {
    if (!spoken || !current) return;
    const { command, text } = spoken;
    const { view } = current;
    if (view && command.kind !== 'go' && view.day !== view.today) return go('today');
    onSpokenTaken();
    if (!view) return;
    if (command.kind === 'go') {
      if (command.to === 'today') go('today');
      if (command.to === 'previous' && allowed('history')) go(addDays(view.day, -1));
      if (command.to === 'next' && view.day !== view.today) go(addDays(view.day, 1) === view.today ? 'today' : addDays(view.day, 1));
      return;
    }
    setNotice(undefined);
    if (command.kind === 'entry') setForm({ spoken: { entry: command, text } });
    if (command.kind === 'add') setAdding(command.what);
    if (command.kind === 'ask') setAsking(true);
  }, [spoken, current]);

  // Tariflerden gelen yiyecek; kayıt, miktar onaylanınca formdan eklenir.
  useEffect(() => {
    if (!pick || !current) return;
    onPickTaken();
    if (current.view) setForm({ type: 'meal', pick });
  }, [pick, current]);

  return (
    <main className={personal ? 'diary personal' : 'diary'}>
      <div className="top">
        <h1>{tr('Bakım Günlüğü')}</h1>
        {personal && <button onClick={() => signOut().then(onSignedOut, () => setLeaveFailed(true))}>{tr('Çıkış yap')}</button>}
      </div>
      {leaveFailed && <p role="alert" className="banner">{tr('Çıkış yapılamadı, oturum hâlâ açık. Yeniden deneyin.')}</p>}
      {tab === 'report' ? <ReportView personal={personal} onSignedOut={onSignedOut} /> : <>
      {!current && <p role="status">{tr('Yükleniyor…')}</p>}
      {current?.error && (
        <div role="alert" className="banner">
          {tr('Veri alınamadı. Bu, kayıt olmadığı anlamına gelmez. Arka ucun çalıştığını kontrol edin.')}{' '}
          <button onClick={() => setAttempt(attempt + 1)}>{tr('Yeniden dene')}</button>
          {requested !== 'today' && <button onClick={() => setRequested('today')}>{tr('Bugüne dön')}</button>}
        </div>
      )}
      {current?.view && notice && <Notice saved={current.view.events.find((e) => e.id === notice.savedId)} text={notice.text} />}
      {current?.view && (
        <Day personal={personal} view={current.view} filter={filter} setFilter={setFilter} go={go} open={setOpen}
          add={() => { setNotice(undefined); setAdding(true); }} ask={() => setAsking(true)} />
      )}
      </>}
      {open && current?.view && (
        <Details item={open} events={current.view.events} onClose={() => setOpen(undefined)}
          onChanged={() => { setOpen(undefined); setNotice(undefined); reload(); }}
          onEdit={(event) => { setOpen(undefined); setNotice(undefined); setForm({ event }); }} />
      )}
      {asking && <NowDialog personal={personal} onClose={() => { setAsking(false); reload(); }} />}
      {adding && (
        <AddMenu personal={personal} start={adding === true ? undefined : adding} onClose={() => { setAdding(false); reload(); }} onEntry={(type) => { setAdding(false); setForm({ type }); }}
          onDone={(text) => { setAdding(false); setNotice({ text }); reload(); }} />
      )}
      {form && current?.view && (
        <EntryForm personal={personal} event={form.event} type={form.type} spoken={form.spoken} pick={form.pick} day={current.view.day} today={current.view.today} now={current.view.now}
          onClose={() => setForm(undefined)}
          onSaved={(savedId, day) => {
            setForm(undefined);
            setNotice({ savedId });
            setRequested(day === current.view!.today ? 'today' : day);
            reload();
          }}
          onDeleted={() => { setForm(undefined); setNotice({ text: tr('Kayıt silindi.') }); reload(); }} />
      )}
    </main>
  );
}

function Notice({ saved, text }: { saved?: CareEvent; text?: string }) {
  if (text) return <p role="status" className="banner">{text}</p>;
  if (!saved) return null;
  return (
    <p role="status" className="banner">
      {tr('Kaydedildi: {0}, {1}, {2}.', formatDateTime(saved.effectiveAt), describe(saved).title, describe(saved).value)}
      {saved.possibleDuplicateOf && tr(' Başka bir dozun kopyası olabileceği için toplama katılmadı. Ayrı bir dozsa listeden kaydı açıp onaylayın.')}
    </p>
  );
}

const HIDDEN = () => ({ glucose: tr('şeker değerleri'), insulin: tr('insülin kayıtları'), meals: tr('öğünler') });

function Day({ personal, view, filter, setFilter, go, open, add, ask }: {
  personal: boolean; view: DayView; filter: Filter; setFilter: (f: Filter) => void; go: (day: string) => void; open: (item: Item) => void; add: () => void; ask: () => void;
}) {
  const { day, today, now, summary, events, hidden = [] } = view;
  const may = useMay();
  const isToday = day === today;
  const readings = events.filter(isGlucose);
  const last = readings[readings.length - 1];
  const age = last ? Math.floor((Date.parse(now) - Date.parse(last.effectiveAt)) / 60_000) : 0;
  const lastBolus = events.find((e) => e.id === summary.lastBolusId);
  const age15 = isToday && age > 15;
  const parts = ([['bolus', tr('Bolus'), summary.bolus], ['microbolus', tr('Mikrobolus'), summary.microbolus], ['basal', tr('Bazal'), summary.basal], ['longActing', tr('Uzun etkili'), summary.longActing]] as const)
    // Bazalı kalemle alan kişide pompa bazalı "bilinmiyor" değildir, yoktur.
    .filter(([key, , units]) => units !== undefined || (key === 'basal' ? summary.longActing === undefined : key !== 'longActing'));
  // Ayrı doz olarak onaylanabilecek kayıt, uyarıdan doğrudan açılır.
  const duplicate = events.find((e) => e.possibleDuplicateOf && e.separateConfirmable);

  return (
    <>
      <nav className="days" aria-label={tr('Gün')}>
        {may('history') && <button className="square" aria-label={tr('Önceki gün')} onClick={() => go(addDays(day, -1))}><Icon name="back" /></button>}
        <h2>{isToday && tr('Bugün ')}<span>{formatDay(day)}</span></h2>
        {may('history') && <button className="square" aria-label={tr('Sonraki gün')} disabled={isToday} onClick={() => go(addDays(day, 1) === today ? 'today' : addDays(day, 1))}><Icon name="next" /></button>}
      </nav>
      <p className="meta context">
        {personal ? tr('Kişisel günlük. Saat: {0} (Türkiye).', formatDateTime(now))
          : tr('Sentetik örnek veri. Örnek saat: {0} (Türkiye). Gerçek sağlık verisi girmeyin.', formatDateTime(now))}
      </p>
      {!!hidden.length && <p className="meta">{tr('Sizinle paylaşılmayanlar:')}{' '}{hidden.map((h) => HIDDEN()[h]).join(', ')}.</p>}
      {(isToday && may('dose') || may('write')) && <div className="add">
        {isToday && may('dose') && <button className="primary now" onClick={ask}>{tr('Şimdi ne yapmalı?')}</button>}
        {may('write') && <button className="primary" onClick={add}><Icon name="plus" />{tr('Kayıt ekle')}</button>}
      </div>}

      {personal && isToday && may('glucose') && <AttentionCard />}
      {view.overview && <DayOverview overview={view.overview} />}
      <div className="columns">
        {!hidden.includes('glucose') && <section className="panel" aria-label={tr('Şeker özeti')}>
          <h2>{isToday ? tr('Son şeker') : tr('Günün son şekeri')}</h2>
          {last ? (
            <div className="reading">
              <p className={age15 ? 'big stale' : 'big'}>{glucoseText(last).replace(' mg/dL', '')} <small>mg/dL</small></p>
              <p className="meta">
                {last.type === 'sensor' ? tr('Sensör') : tr('Parmak ucu')} · {formatTime(last.effectiveAt)} · {isToday ? formatAge(age) : tr('Geçmiş ölçüm')}
                {age15 && <strong>{' '}{tr('· Güncel değil')}</strong>}<br />{last.source.name}
              </p>
            </div>
          ) : <p className="meta">{tr('Veri yok')}</p>}
          <GlucoseChart key={day} readings={readings} events={events} day={day} hidden={hidden} target={view.target} />
        </section>}

        {!hidden.includes('insulin') && <section className="panel side" aria-label={tr('İnsülin özeti')}>
          <h2>{tr('Teyitli insülin')}</h2>
          <p className="big" data-testid="total">
            {summary.total === undefined ? tr('Veri yok') : <>{formatNumber(summary.total)} <small>{tr('ünite')}</small></>}
          </p>
          {summary.total !== undefined && (
            <p className="meta">{summary.gaps.length ? tr('Kısmi toplam') : tr('Kaynaklarda bilinen eksik yok')}{isToday ? tr(' · {0} itibarıyla', formatTime(now)) : ''}</p>
          )}
          {summary.estimated && <p className="meta">{tr('Toplamın bir kısmı gece yarısını aşan bazaldan süreye göre tahmin edildi')}</p>}
          {!!summary.total && (
            <div className="split" aria-hidden="true">
              {parts.map(([key, , units]) => !!units && <span key={key} className={key} style={{ flexGrow: units, flexBasis: 0 }} />)}
            </div>
          )}
          <dl className="parts">
            {parts.map(([key, label, units]) => (
              <div key={key}><dt className={`meta ${key}`}>{label}</dt><dd>{units === undefined && key === 'microbolus' ? tr('kayıt yok') : formatUnits(units)}</dd></div>
            ))}
          </dl>
          {lastBolus && <p className="meta last">{tr('Son teyitli bolus: {0}, {1}, {2}', formatTime(lastBolus.effectiveAt), formatUnits(lastBolus.countedUnits), lastBolus.source.name)}</p>}
          {!!summary.gaps.length && (
            <div className="banner">
              <strong>{tr('Toplamda eksik var')}</strong>
              <ul>{summary.gaps.map((g) => <li key={g.code}>{gapText(g)}</li>)}</ul>
              {duplicate && <button onClick={() => open({ key: duplicate.id, time: duplicate.effectiveAt, events: [duplicate] })}>{tr('Olası kopyayı incele')}</button>}
            </div>
          )}
        </section>}

        <Records events={events} hidden={hidden} filter={filter} setFilter={setFilter} open={open} />
      </div>
    </>
  );
}

const isBasal = (item: Item) => item.events[0].delivery === 'basal';
const isSensor = (item: Item) => item.events[0].type === 'sensor';

/** Kayıt listesi. Sık tekrar eden sensör ve bazal satırları sondaki iki grupta toplanır. */
function Records({ events, hidden, filter, setFilter, open }: {
  events: CareEvent[]; hidden: NonNullable<DayView['hidden']>; filter: Filter; setFilter: (f: Filter) => void; open: (item: Item) => void;
}) {
  const items = toItems(events, filter);
  const sensor = items.filter(isSensor);
  const basal = items.filter(isBasal);
  const single = items.filter((i) => !isSensor(i) && !isBasal(i));
  const values = sensor.flatMap((i) => i.events.map((e) => e.value!));
  const counted = basal.flatMap((i) => i.events[0].countedUnits ?? []);
  const missing = basal.length - counted.length;
  const rows = (list: Item[]) => <ul>{list.map((item) => <li key={item.key}><Record item={item} open={open} /></li>)}</ul>;
  return (
    <section className="records" aria-label={tr('Kayıtlar')}>
      <h2>{tr('Kayıtlar')}</h2>
      <div className="filters" role="group" aria-label={tr('Kayıt türü')}>
        {FILTERS().filter(([key]) => !hidden.includes(key === 'meal' ? 'meals' : key as 'glucose')).map(([key, label]) => <button key={key} aria-pressed={filter === key} onClick={() => setFilter(key)}>{label}</button>)}
      </div>
      {!items.length && <p className="meta">{tr('Bu gün ve filtre için kayıt yok. {0}', hidden.includes('insulin') || hidden.includes('meals') ? tr('Paylaşılmayan kayıtlar burada görünmez.') : tr('Kayıt olmaması, insülin verilmediği veya öğün yenmediği anlamına gelmez.'))}</p>}
      <div className="list">
        {!!single.length && rows(single)}
        {!!sensor.length && (
          <details key={`sensor-${filter}`} open={filter === 'glucose'}>
            <summary>
              <Kind name="sensor" />
              <span><strong>{tr('Sensör ölçümleri')}</strong><span className="meta">{tr('{0} ölçüm, saatlere göre', values.length)}</span></span>
              <span className="value"><strong>{Math.min(...values)}–{Math.max(...values)}</strong><span className="meta">mg/dL</span></span>
              <Icon name="next" size={18} />
            </summary>
            {rows(sensor)}
          </details>
        )}
        {!!basal.length && (
          <details key="basal">
            <summary>
              <Kind name="insulin" />
              <span><strong>{tr('Bazal')}</strong><span className="meta">{tr('{0} dilim', basal.length)}{missing ? tr(', {0} dilim toplama katılmadı', missing) : ''}</span></span>
              <span className="value"><strong>{counted.length ? formatUnits(counted.reduce((a, b) => a + b, 0)) : tr('bilinmiyor')}</strong></span>
              <Icon name="next" size={18} />
            </summary>
            {rows(basal)}
          </details>
        )}
      </div>
    </section>
  );
}

const Kind = ({ name }: { name: IconName }) => <span className={`kind ${name}`}><Icon name={name} size={19} /></span>;

function Record({ item, open }: { item: Item; open: (item: Item) => void }) {
  const row = itemRow(item);
  const [first] = item.events;
  // "3 ünite istendi" gibi değerde miktar öne çıkar, açıklaması altına yazılır.
  const [, amount, note] = /^([\d.,–]+ \S+)(?: (?:· )?(.*))?$/.exec(row.value) ?? [];
  return (
    <button className={first.type === 'insulin' && first.countedUnits === undefined ? 'row uncounted' : 'row'} onClick={() => open(item)}>
      <Kind name={first.type} />
      <strong className="name">{row.time} · {row.title}</strong>{' '}
      <span className="value">{amount ? <><strong>{amount}</strong> {note && <span className="meta">{note}</span>}</> : <span className="meta">{row.value}</span>}</span>{' '}
      <span className="meta about">{row.status?.split(/(?<=\.) /).map((part) => <Fragment key={part}>{part} <br /></Fragment>)}{row.source}</span>
    </button>
  );
}

function Details({ item, events, onClose, onChanged, onEdit }: {
  item: Item; events: CareEvent[]; onClose: () => void; onChanged: () => void; onEdit: (event: CareEvent) => void;
}) {
  const write = useMay()('write');
  const ref = useRef<HTMLDialogElement>(null);
  // showModal odağı içeride tutar ve Esc ile kapanır; jsdom desteklemediği için yedek var.
  useEffect(() => {
    const dialog = ref.current!;
    if (dialog.showModal) dialog.showModal();
    else dialog.setAttribute('open', '');
  }, []);
  return (
    <dialog ref={ref} onClose={onClose} aria-labelledby="detail-title">
      <div className="sheet-top">
        <button className="square" aria-label={tr('Kapat')} onClick={onClose}><Icon name="close" /></button>
        <h2 id="detail-title">{itemRow(item).title}</h2>
        {write && item.events[0].editable && <button onClick={() => onEdit(item.events[0])}>{tr('Düzelt veya sil')}</button>}
      </div>
      <Whose />
      {item.events.map((e) => <Separate key={e.id} event={e} events={events} onChanged={onChanged} />)}
      {item.events.map((e) => (
        <dl key={e.id} className="panel fields">
          {detailFields(e).map(([label, value], i) => (
            <div key={i}><dt className="meta">{label}</dt><dd>{value}</dd></div>
          ))}
        </dl>
      ))}
    </dialog>
  );
}

/** Olası kopyayı ayrı doz olarak onaylama veya onayı geri alma. */
function Separate({ event, events, onChanged }: { event: CareEvent; events: CareEvent[]; onChanged: () => void }) {
  const [state, setState] = useState<'idle' | 'saving' | 'failed'>('idle');
  const write = useMay()('write');
  const choice = separateChoice(event, events);
  if (!choice || !write) return null;
  const save = () => {
    setState('saving');
    setSeparate(event.id, choice.otherId, choice.separate).then(onChanged, () => setState('failed'));
  };
  return (
    <section className="separate" aria-label={tr('Ayrı doz onayı')}>
      {choice.separate && <h3>{tr('Bu iki kayıt aynı doz mu, yoksa ikisi de verildi mi?')}</h3>}
      {choice.other ? <><Dose event={choice.other} /><Dose event={event} /></> : <p>{tr('Eşleşen kayıt: {0} (bu günün listesinde değil)', choice.otherId)}</p>}
      <p className="meta">{choice.text}</p>
      <button className={choice.separate ? 'primary' : undefined} disabled={state === 'saving'} onClick={save}>{choice.button}</button>
      {state === 'failed' && <p role="alert" className="banner">{tr('İşlem tamamlanamadı. Kapatıp günü yenileyin ve kaydın durumunu kontrol edin.')}</p>}
    </section>
  );
}

const Dose = ({ event }: { event: CareEvent }) => (
  <div className="dose">
    <Kind name="insulin" />
    <span>
      <strong>{formatTime(event.effectiveAt)} · {describe(event).title}</strong>
      <span className="meta">{formatDay(turkeyDay(event.effectiveAt))}</span>
      <span className="meta">{event.source.name}</span>
      <span className="meta">{event.countedUnits === undefined ? tr('Toplama katılmadı') : tr('Toplama katıldı')}</span>
    </span>
    <strong>{formatUnits(event.deliveredUnits)}</strong>
  </div>
);
