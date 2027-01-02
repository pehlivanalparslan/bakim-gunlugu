// Google, Apple ve e-postayla giriş. Doğrulama bir bilet verir; bilet yalnız bu sekmede tutulan gizli değerle birlikte geçer.
import { send } from './api';
import { tr } from './i18n';
import { keepInvite } from './invite';

/** Sunucuda ayarı yapılmış yollar. open: davetsiz hesap açılabilir. */
export interface SignInWays { google: boolean; apple: boolean; email: boolean; open: boolean }
export type Provider = 'google' | 'apple';
/** email yoksa sağlayıcı vermemiştir. */
export interface LinkedWay { provider: Provider | 'email'; email?: string; addedAt: string }
export interface Ticket { ticket: string; verifier: string }
/** enter: giriş veya kayıt. link: hesaba ekleme. confirm: geri alınamayan işten önce yeniden tanınma. */
export type Purpose = 'enter' | 'link' | 'confirm';
export interface Returned { proof?: Ticket; purpose: Purpose; provider?: Provider; error?: string }
/** signedIn false ise hesap yoktur. account: e-postanın hesabı vardır. emailInUse: aynı adresle başka bir hesap vardır. */
export interface ProofResult { signedIn: boolean; account?: boolean; name?: string; email?: string; emailInUse?: boolean }

const KEY = 'giris';
const OFFLINE = () => tr('Sunucuya ulaşılamadı. Çalıştığını kontrol edip yeniden deneyin.');
const post = (path: string, body: unknown) => send(path, 'POST', body, OFFLINE());

const base64url = (bytes: Uint8Array) => btoa(String.fromCharCode(...bytes)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
const newVerifier = () => base64url(crypto.getRandomValues(new Uint8Array(32)));
const challengeOf = async (verifier: string) => base64url(new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier))));

interface Waiting { verifier: string; purpose: Purpose; provider: Provider; invite?: string }

/** Kişiyi sağlayıcının sayfasına götürür; davet kodu orada kaybolmasın diye sekmede bekler, adrese yazılmaz. */
export async function startWith(provider: Provider, purpose: Purpose, invite?: string, go = (url: string) => location.assign(url)) {
  const verifier = newVerifier();
  const { url } = await (await post(`people/with/${provider}`, { challenge: await challengeOf(verifier), app: false })).json();
  sessionStorage.setItem(KEY, JSON.stringify({ verifier, purpose, provider, invite } satisfies Waiting));
  go(url);
}

const ERRORS: Record<string, () => string> = {
  iptal: () => tr('Girişten vazgeçtiniz.'),
  sure: () => tr('Doğrulamanın süresi doldu. Baştan başlayın.'),
};

/** Dil değişince ekran baştan çizilir; kullanılmamış sonuç kaybolmasın. */
let pending: Returned | undefined;
export const keepReturned = (value: Returned | undefined) => { pending = value; };

/** Sağlayıcıdan dönüşte adresteki sonucu alır ve adresten siler. */
export function takeReturned(): Returned | undefined {
  const found = /^#giris-(bilet|hata)=([\w-]+)$/.exec(location.hash);
  if (!found) return pending;
  history.replaceState(null, '', location.pathname + location.search);
  const stored = sessionStorage.getItem(KEY);
  sessionStorage.removeItem(KEY);
  const waiting: Waiting | undefined = stored ? JSON.parse(stored) : undefined;
  if (waiting?.invite) keepInvite(waiting.invite);
  const purpose = waiting?.purpose ?? 'enter';
  if (found[1] === 'hata') pending = { purpose, provider: waiting?.provider, error: (ERRORS[found[2]] ?? (() => tr('Giriş doğrulanamadı. Yeniden deneyin.')))() };
  else if (!waiting) pending = { purpose, error: tr('Giriş bu sekmede başlamadı. Baştan başlayın.') };
  else pending = { purpose, provider: waiting.provider, proof: { ticket: found[2], verifier: waiting.verifier } };
  return pending;
}

/** Kod, adres kayıtlı değilse gitmez; yanıttan anlaşılmaz. */
export async function askCode(email: string, invite?: string): Promise<Ticket> {
  const verifier = newVerifier();
  const { ticket } = await (await post('people/email', { email, invite, challenge: await challengeOf(verifier) })).json();
  return { ticket, verifier };
}
export const enterCode = (proof: Ticket, code: string) => post('people/email/code', { ...proof, code });
export const useProof = async (proof: Ticket): Promise<ProofResult> => (await post('people/proof', proof)).json();
export const signUpWith = (proof: Ticket, person: { code?: string; name: string; password?: string; notice?: string }) => post('people/sign-up', { ...proof, ...person });
export const resetPassword = async (proof: Ticket, password: string): Promise<string> => (await (await post('people/password', { ...proof, password })).json()).recoveryCode;

export const confirmWith = (proof: Ticket) => post('account/confirm', proof);
export const confirmPassword = (password: string) => post('account/confirm', { password });
export const addWay = (proof: Ticket) => post('account/sign-ins', proof);
export const removeWay = (provider: string) => send(`account/sign-ins/${provider}`, 'DELETE', undefined, tr('Kaldırıldığı doğrulanamadı. Yeniden deneyin.'));
export const signOutOthers = () => post('account/sign-out-others', undefined);

export const wayName = (provider: LinkedWay['provider']) => (provider === 'google' ? 'Google' : provider === 'apple' ? 'Apple' : tr('E-posta'));
