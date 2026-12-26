import { useEffect, useState } from 'react';
import { formatDateTime } from '../format';
import { Icon } from '../Icon';
import { tr } from '../i18n';
import { SettingsButton } from '../Settings';
import { Account } from './Account';
import { fetchState, type Space, type State } from './api';
import { Chat } from './Chat';
import { Consent } from './Consent';
import { Join } from './Join';
import { Meetings } from './Meetings';
import { Moderation } from './Moderation';
import { EmergencySteps } from './parts';
import { Questions } from './Questions';

type Tab = 'questions' | 'chat' | 'meetings' | 'moderation' | 'account';

/** Topluluk sayfası. Günlük uygulamasından yalnız bağlantıyla açılır; günlükten hiçbir bilgi almaz. */
export function Community() {
  const [state, setState] = useState<State>();
  const [error, setError] = useState<string>();
  const [tab, setTab] = useState<Tab>('questions');
  const [space, setSpace] = useState<Space>('adult');
  const load = () => { setError(undefined); fetchState().then((next) => { setState(next); setSpace(next.me?.space ?? 'adult'); }, (e: Error) => setError(e.message)); };
  useEffect(load, []);
  const signedOut = () => { setTab('questions'); load(); };
  const me = state?.me;
  const tabs: [Tab, string][] = [['questions', tr('Sorular')], ['chat', tr('Sohbet')]];
  if (me?.space === 'adult') tabs.push(['meetings', tr('Toplantı')]);
  if (me?.moderator) tabs.push(['moderation', tr('Denetim')]);
  tabs.push(['account', tr('Hesabım')]);

  return (
    <>
      <div className="tools"><SettingsButton /></div>
      {me && (
        <nav className="sections" aria-label={tr('Bölümler')}><div className="segments">
          {tabs.map(([key, label]) => <button key={key} aria-current={tab === key ? 'page' : undefined} onClick={() => setTab(key)}>{label}</button>)}
        </div></nav>
      )}
      <main className="community">
        <div className="top"><h1>{tr('Topluluk')}</h1>{me && <span className="meta">{me.name}</span>}</div>
        <p className="meta context">{tr('Deneme sürümü. Kişiler ve yazılar uydurmadır; gerçek sağlık bilgisi yazmayın.')}</p>
        <details className="panel emergency-help"><summary><span>{tr("Acil durumda buraya yazmayın, 112'yi arayın")}</span><Icon name="next" size={18} /></summary><EmergencySteps /></details>
        {error && <div role="alert" className="banner">{error} <button onClick={load}>{tr('Yeniden dene')}</button></div>}
        {!state && !error && <p role="status">{tr('Yükleniyor…')}</p>}
        {state && !me && <Join state={state} onSignedIn={load} />}
        {state && me && (
          <>
            {me.suspendedUntil && <p role="status" className="banner">{tr('Hesabınız {0} zamanına kadar askıda; okuyabilir ama yazamazsınız. Neden: {1}', formatDateTime(me.suspendedUntil), me.suspendedReason ?? '')}</p>}
            {me.consentNeeded && <Consent contact={state.contact} onDone={load} />}
            {me.moderator && state.youth && (tab === 'questions' || tab === 'chat') && (
              <div className="segments" role="group" aria-label={tr('Yaş alanı')}>
                <button aria-pressed={space === 'adult'} onClick={() => setSpace('adult')}>{tr('Yetişkin')}</button>
                <button aria-pressed={space === 'youth'} onClick={() => setSpace('youth')}>{tr('15–17 yaş')}</button>
              </div>
            )}
            {tab === 'questions' && <Questions key={space} me={me} space={space} onSignedOut={signedOut} />}
            {tab === 'chat' && <Chat key={space} me={me} space={space} onSignedOut={signedOut} />}
            {tab === 'meetings' && <Meetings me={me} ready={state.meetings} onSignedOut={signedOut} />}
            {tab === 'moderation' && <Moderation onSignedOut={signedOut} />}
            {tab === 'account' && <Account me={me} contact={state.contact} sample={state.samples.some((s) => s.id === me.id)} onSignedOut={signedOut} />}
          </>
        )}
      </main>
    </>
  );
}
