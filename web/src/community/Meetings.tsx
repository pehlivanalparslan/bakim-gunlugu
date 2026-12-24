import type { Participant, Room } from 'livekit-client';
import { useEffect, useRef, useState } from 'react';
import { Sheet } from '../careParts';
import { newId } from '../EntryForm';
import { formatDateTime, turkeyDay } from '../format';
import { tr } from '../i18n';
import { endMeeting, fetchMeetings, joinMeeting, openMeeting, planMeeting, removeFromMeeting, reportMember, type Me, type Meeting } from './api';
import { Confirm, Failed, Report, useLoad } from './parts';

const REFRESH_MS = 10_000;

export function Meetings({ me, ready, onSignedOut }: { me: Me; ready: boolean; onSignedOut: () => void }) {
  const { data, error, reload } = useLoad(fetchMeetings, 'meetings', onSignedOut, REFRESH_MS);
  const [joining, setJoining] = useState<Meeting>();
  const [inside, setInside] = useState<Meeting>();
  const [planning, setPlanning] = useState(false);
  const [problem, setProblem] = useState<string>();
  const [notice, setNotice] = useState<string>();
  const run = (action: Promise<unknown>) => { setProblem(undefined); action.then(reload, (e: Error) => setProblem(e.message)); };

  if (inside) return <InMeeting me={me} meeting={inside} onLeft={(text) => { setInside(undefined); setNotice(text); reload(); }} />;
  return (
    <>
      {!ready && <p className="banner">{tr('Toplantı sunucusu kurulmadığı için toplantı başlatılamaz.')}</p>}
      {notice && <p role="status" className="banner">{notice}</p>}
      <Failed error={error} retry={reload} />
      {problem && <p role="alert" className="banner">{problem}</p>}
      {!data && !error && <p role="status">{tr('Yükleniyor…')}</p>}
      {data && !data.length && <p className="panel">{tr('Planlanmış toplantı yok.')}</p>}
      {data?.map((m) => (
        <section key={m.id} className="panel meeting" aria-label={m.title}>
          <div className="panel-top"><h2>{m.title}</h2>{m.state === 'open' && <span className="tag">{tr('Şu an açık')}</span>}</div>
          <p>{m.about}</p>
          <p className="meta">{formatDateTime(m.startsAt)}</p>
          <div className="buttons">
            {m.state === 'open' && !me.suspendedUntil && <button className="primary" onClick={() => { setNotice(undefined); setJoining(m); }}>{tr('Katıl')}</button>}
            {m.state === 'planned' && me.moderator && <button disabled={!ready} onClick={() => run(openMeeting(m.id))}>{tr('Başlat')}</button>}
            {me.moderator && <button onClick={() => run(endMeeting(m.id))}>{m.state === 'open' ? tr('Bitir') : tr('İptal et')}</button>}
          </div>
          {m.state === 'planned' && !me.moderator && <p className="meta">{tr('Denetçi başlatınca buradan katılabilirsiniz.')}</p>}
        </section>
      ))}
      {me.moderator && <button onClick={() => setPlanning(true)}>{tr('Toplantı planla')}</button>}
      {planning && <Plan onClose={() => setPlanning(false)} onDone={() => { setPlanning(false); reload(); }} />}
      {joining && (
        <Sheet title={tr('Toplantıya katılmadan önce')} onClose={() => setJoining(undefined)}>
          <ul className="notes">
            <li>{tr('Takma adınızı ve konuşursanız sesinizi herkes duyar. Görüntü yoktur.')}</li>
            <li>{tr('Mikrofonunuz kapalı başlar. Konuşmadan yalnız dinleyebilirsiniz.')}</li>
            <li>{tr('Uygulama kayıt almaz; ama biri kendi cihazıyla kaydedebilir. Gerçek ad, okul ve adres söylemeyin.')}</li>
            <li>{tr('Söylenenler kişisel deneyimdir, tıbbi tavsiye değildir. Yanınızda çocuk varsa sesinin duyulmamasına dikkat edin.')}</li>
          </ul>
          <button className="primary" onClick={() => { setInside(joining); setJoining(undefined); }}>{tr('Anladım, katıl')}</button>
        </Sheet>
      )}
    </>
  );
}

function Plan({ onClose, onDone }: { onClose: () => void; onDone: () => void }) {
  const [id] = useState(newId);
  const [title, setTitle] = useState('');
  const [about, setAbout] = useState('');
  const [date, setDate] = useState(turkeyDay(new Date().toISOString()));
  const [time, setTime] = useState('');
  const [error, setError] = useState<string>();
  return (
    <Sheet title={tr('Toplantı planla')} onClose={onClose}>
      <form onSubmit={(e) => { e.preventDefault(); planMeeting(id, { title, about, startsAt: `${date}T${time}:00+03:00` }).then(onDone, (e: Error) => setError(e.message)); }}>
        <label>{tr('Başlık')}<input value={title} required maxLength={80} onChange={(e) => setTitle(e.target.value)} /></label>
        <label>{tr('Ne konuşulacak?')}<textarea value={about} required rows={3} maxLength={300} onChange={(e) => setAbout(e.target.value)} /></label>
        <div className="when">
          <label>{tr('Tarih')}<input type="date" value={date} required onChange={(e) => setDate(e.target.value)} /></label>
          <label>{tr('Saat')}<input type="time" value={time} required onChange={(e) => setTime(e.target.value)} /></label>
        </div>
        {error && <p role="alert" className="banner">{error}</p>}
        <button type="submit" className="primary">{tr('Kaydet')}</button>
      </form>
    </Sheet>
  );
}

interface Person { id: string; name: string; moderator: boolean; speaking: boolean; muted: boolean }

function InMeeting({ me, meeting, onLeft }: { me: Me; meeting: Meeting; onLeft: (notice?: string) => void }) {
  const [people, setPeople] = useState<Person[]>();
  const [silenced, setSilenced] = useState<string[]>([]);
  const [microphone, setMicrophone] = useState(false);
  const [problem, setProblem] = useState<string>();
  const [asking, setAsking] = useState<{ kind: 'report' | 'remove'; person: Person }>();
  const room = useRef<Room>(undefined);
  const sound = useRef<HTMLDivElement>(null);
  const left = useRef(onLeft);
  left.current = onLeft;

  useEffect(() => {
    let alive = true;
    let current: Room | undefined;
    (async () => {
      // Toplantı kodu yalnız katılınca indirilir.
      const [{ Room, RoomEvent, Track }, ticket] = await Promise.all([import('livekit-client'), joinMeeting(meeting.id)]);
      if (!alive) return;
      setSilenced(ticket.silenced);
      current = room.current = new Room({ adaptiveStream: false, dynacast: false });
      const show = () => {
        if (!alive) return;
        const list: Participant[] = [current!.localParticipant, ...current!.remoteParticipants.values()];
        setPeople(list.map((p) => ({ id: p.identity, name: p.name ?? '', moderator: p.metadata === 'moderator', speaking: p.isSpeaking, muted: !p.isMicrophoneEnabled })));
      };
      for (const event of [RoomEvent.ParticipantConnected, RoomEvent.ParticipantDisconnected, RoomEvent.ActiveSpeakersChanged, RoomEvent.TrackMuted, RoomEvent.TrackUnmuted,
        RoomEvent.TrackPublished, RoomEvent.TrackUnpublished, RoomEvent.LocalTrackPublished, RoomEvent.Reconnected]) current.on(event, show);
      current.on(RoomEvent.TrackSubscribed, (track, _, person) => {
        // Engellenen kişinin sesi hiç çalınmaz.
        if (track.kind === Track.Kind.Audio && !ticket.silenced.includes(person.identity)) sound.current?.append(track.attach());
      });
      current.on(RoomEvent.TrackUnsubscribed, (track) => track.detach().forEach((e) => e.remove()));
      current.on(RoomEvent.Disconnected, () => { if (alive) left.current(tr('Toplantıdan ayrıldınız. Toplantı bitmiş, denetçi ayrılmış veya bağlantınız kopmuş olabilir.')); });
      await current.connect(ticket.url, ticket.token);
      if (!alive) return void current.disconnect();
      show();
    })().catch((e: Error & { code?: unknown }) => { if (alive) left.current(typeof e.code === 'string' ? e.message : tr('Toplantıya bağlanılamadı. Yeniden deneyin.')); });
    return () => { alive = false; current?.disconnect(); };
  }, [meeting.id]);

  const toggle = () => {
    setProblem(undefined);
    room.current!.localParticipant.setMicrophoneEnabled(!microphone).then(() => setMicrophone(!microphone), () => setProblem(tr('Mikrofon açılamadı. Tarayıcının mikrofon iznini kontrol edin; dinlemeye devam edebilirsiniz.')));
  };
  const close = () => setAsking(undefined);
  return (
    <section className="panel meeting" aria-label={meeting.title}>
      <h2>{meeting.title}</h2>
      {!people && <p role="status">{tr('Bağlanıyor…')}</p>}
      {people && (
        <>
          <p role="status" className="meta">{microphone ? tr('{0} kişi bağlı. Mikrofonunuz açık.', people.length) : tr('{0} kişi bağlı. Mikrofonunuz kapalı.', people.length)}</p>
          <ul className="care-rows">
            {people.map((p) => (
              <li key={p.id} className="care-row">
                <span><span><strong>{p.id === me.id ? tr('{0} (siz)', p.name) : p.name}</strong>{p.moderator && <span className="tag">{tr('Denetçi')}</span>}</span>
                  <span className="meta">{silenced.includes(p.id) ? tr('Engelli, sesi size kapalı') : p.muted ? tr('Mikrofonu kapalı') : p.speaking ? tr('Konuşuyor') : tr('Mikrofonu açık')}</span></span>
                {p.id !== me.id && <span className="post-actions">
                  <button onClick={() => setAsking({ kind: 'report', person: p })}>{tr('Bildir')}</button>
                  {me.moderator && !p.moderator && <button onClick={() => setAsking({ kind: 'remove', person: p })}>{tr('Çıkar')}</button>}
                </span>}
              </li>
            ))}
          </ul>
          {problem && <p role="alert" className="banner">{problem}</p>}
          <div className="buttons">
            <button className="primary" aria-pressed={microphone} onClick={toggle}>{microphone ? tr('Mikrofonu kapat') : tr('Mikrofonu aç')}</button>
            <button onClick={() => onLeft()}>{tr('Ayrıl')}</button>
            {me.moderator && <button onClick={() => endMeeting(meeting.id).catch((e: Error) => setProblem(e.message))}>{tr('Herkes için bitir')}</button>}
          </div>
          {me.moderator && <p className="meta">{tr('Siz ayrılırsanız ve başka denetçi yoksa toplantı 2 dakika sonra kapanır.')}</p>}
        </>
      )}
      <div ref={sound} hidden />
      {asking?.kind === 'report' && <Report title={tr('{0} adlı üyeyi bildir', asking.person.name)} send={(id, reason, note) => reportMember(asking.person.id, id, reason, note)} onClose={close} onDone={close} />}
      {asking?.kind === 'remove' && <Confirm title={tr('{0} adlı üyeyi çıkar', asking.person.name)} text={tr('Üye bu toplantıya yeniden katılamaz.')} button={tr('Çıkar')} act={() => removeFromMeeting(meeting.id, asking.person.id)} onClose={close} onDone={close} />}
    </section>
  );
}
