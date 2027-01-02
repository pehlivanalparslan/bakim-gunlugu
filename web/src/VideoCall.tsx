import type { Room, Track as RoomTrack } from 'livekit-client';
import { useEffect, useRef, useState } from 'react';
import type { Call } from './appointmentsApi';
import { formatTime } from './format';
import { tr } from './i18n';

const CAMERA = () => tr('Kamera açılamadı. Kamera iznini kontrol edin.');
const MICROPHONE = () => tr('Mikrofon açılamadı. Mikrofon iznini kontrol edin; karşı taraf sizi duyamaz.');

/** Görüntülü görüşme. Kayıt almaz. Bu ekran telefon uygulamalarının içinde de açılır (gorusme.tsx). */
export function VideoCall({ call, who, onLeft }: { call: Call; who: string; onLeft: (notice?: string) => void }) {
  const [state, setState] = useState<'connecting' | 'alone' | 'together' | 'interrupted'>(call.sample ? 'alone' : 'connecting');
  const [camera, setCamera] = useState(false);
  const [microphone, setMicrophone] = useState(false);
  const [seen, setSeen] = useState(false);
  const [silent, setSilent] = useState(false);
  const [over, setOver] = useState(false);
  const [problem, setProblem] = useState<string>();
  const room = useRef<Room>(undefined);
  const local = useRef<MediaStream>(undefined);
  const other = useRef<HTMLDivElement>(null);
  const self = useRef<HTMLVideoElement>(null);
  const left = useRef(onLeft);
  left.current = onLeft;

  useEffect(() => {
    const timer = setInterval(() => setOver(Date.now() >= Date.parse(call.endsAt)), 1000);
    return () => clearInterval(timer);
  }, [call.endsAt]);

  useEffect(() => {
    if (call.sample) return () => local.current?.getTracks().forEach((t) => t.stop());
    let alive = true;
    let current: Room | undefined;
    (async () => {
      // Görüşme kodu yalnız katılınca indirilir.
      const { Room, RoomEvent, Track } = await import('livekit-client');
      if (!alive) return;
      current = room.current = new Room({ adaptiveStream: true, dynacast: true });
      const show = () => {
        if (!alive) return;
        const people = [...current!.remoteParticipants.values()];
        setState(people.length ? 'together' : 'alone');
        setSeen(people.some((p) => p.isCameraEnabled));
        setSilent(people.length > 0 && !people.some((p) => p.isMicrophoneEnabled));
        setCamera(current!.localParticipant.isCameraEnabled);
        setMicrophone(current!.localParticipant.isMicrophoneEnabled);
      };
      for (const event of [RoomEvent.ParticipantConnected, RoomEvent.ParticipantDisconnected, RoomEvent.TrackMuted, RoomEvent.TrackUnmuted, RoomEvent.TrackPublished, RoomEvent.TrackUnpublished,
        RoomEvent.LocalTrackUnpublished, RoomEvent.Reconnected]) current.on(event, show);
      current.on(RoomEvent.TrackSubscribed, (track: RoomTrack) => { other.current?.append(track.attach()); show(); });
      current.on(RoomEvent.TrackUnsubscribed, (track: RoomTrack) => { track.detach().forEach((e) => e.remove()); show(); });
      current.on(RoomEvent.LocalTrackPublished, (publication) => {
        if (publication.source === Track.Source.Camera && self.current) publication.track?.attach(self.current);
        show();
      });
      current.on(RoomEvent.Reconnecting, () => { if (alive) setState('interrupted'); });
      current.on(RoomEvent.Disconnected, () => { if (alive) left.current(tr('Görüşmeden ayrıldınız. Bağlantınız kopmuş olabilir; süre dolmadıysa yeniden katılabilirsiniz.')); });
      await current.connect(call.url!, call.ticket!);
      if (!alive) return void current.disconnect();
      show();
      // İzin verilmeyen aygıt ötekini engellemesin.
      const me = current.localParticipant;
      await me.setMicrophoneEnabled(true).catch(() => { if (alive) setProblem(MICROPHONE()); });
      if (alive) await me.setCameraEnabled(true).catch(() => { if (alive) setProblem(CAMERA()); });
      show();
    })().catch(() => { if (alive) left.current(tr('Görüşmeye bağlanılamadı. Yeniden deneyin.')); });
    return () => { alive = false; current?.disconnect(); };
  }, [call]);

  /** Örnek görüşmede görüntü yalnız bu ekrana verilir, hiçbir yere gönderilmez. */
  const sampleDevice = async (kind: 'video' | 'audio', on: boolean) => {
    const stream = (local.current ??= new MediaStream());
    if (on) (await navigator.mediaDevices.getUserMedia({ [kind]: true })).getTracks().forEach((t) => stream.addTrack(t));
    else stream.getTracks().filter((t) => t.kind === kind).forEach((t) => { t.stop(); stream.removeTrack(t); });
    if (self.current) self.current.srcObject = stream.getVideoTracks().length ? new MediaStream(stream.getVideoTracks()) : null;
  };
  const switchDevice = (kind: 'video' | 'audio', on: boolean) => {
    setProblem(undefined);
    const me = room.current?.localParticipant;
    const work = call.sample ? sampleDevice(kind, on) : kind === 'video' ? me!.setCameraEnabled(on) : me!.setMicrophoneEnabled(on);
    work.then(() => (kind === 'video' ? setCamera(on) : setMicrophone(on)), () => setProblem(kind === 'video' ? CAMERA() : MICROPHONE()));
  };

  const status = call.sample ? tr('Örnek görüşme: karşıda kimse yok, bağlantı kurulmadı.')
    : state === 'connecting' ? tr('Bağlanıyor…') : state === 'interrupted' ? tr('Bağlantı koptu, yeniden bağlanıyor…')
    : state === 'alone' ? tr('{0} henüz katılmadı. Bekleyin.', who)
    : [tr('{0} bağlı.', who), !seen && tr('Kamerası kapalı.'), silent && tr('Mikrofonu kapalı.')].filter(Boolean).join(' ');
  const ready = state !== 'connecting';
  return (
    <section className="call" aria-label={tr('Görüntülü görüşme: {0}', who)}>
      <p className="call-status" role="status">{status}</p>
      <div className="call-view">
        <div ref={other} className="call-other" />
        {!seen && <p className="call-empty">{who}</p>}
        <video ref={self} className="call-self" hidden={!camera} muted autoPlay playsInline aria-label={tr('Kendi görüntünüz')} />
      </div>
      {over && <p role="status" className="banner">{tr('Randevunun süresi doldu ({0}). Görüşmeyi bitirebilirsiniz.', formatTime(call.endsAt))}</p>}
      {problem && <p role="alert" className="banner">{problem}</p>}
      <div className="call-buttons">
        <button aria-pressed={microphone} disabled={!ready} onClick={() => switchDevice('audio', !microphone)}>{microphone ? tr('Mikrofonu kapat') : tr('Mikrofonu aç')}</button>
        <button aria-pressed={camera} disabled={!ready} onClick={() => switchDevice('video', !camera)}>{camera ? tr('Kamerayı kapat') : tr('Kamerayı aç')}</button>
        <button className="leave" onClick={() => onLeft()}>{tr('Görüşmeden ayrıl')}</button>
      </div>
      <p className="call-note">{tr('Görüşme kaydedilmez. Acil durumda görüşmeyi bırakıp 112\'yi arayın.')} <a href="tel:112">{tr('112\'yi ara')}</a></p>
    </section>
  );
}
