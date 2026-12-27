import qrcode from 'qrcode-generator';

const KEY = '#davet=';

/** Kod adresin # sonrasındadır: tarayıcı bu parçayı sunucuya göndermez, sunucu günlüklerine yazılmaz. */
export const inviteLink = (code: string) => `${location.origin}/${KEY}${encodeURIComponent(code)}`;

/** Dil değişince ekran baştan çizilir; bekleyen davet kaybolmasın. */
let pending: string | undefined;
let server: string | undefined;
export const keepInvite = (code: string | undefined) => { pending = code; };

/** Bağlantıyla gelen kodu alır; geçmişte ve paylaşılan ekranda kalmasın diye adresten siler. */
export function takeInvite(): string | undefined {
  if (location.hash.startsWith(KEY)) {
    // Telefonun gönderdiği bağlantıda evdeki sunucunun güvenlik kodu da vardır; onu yalnız uygulama kullanır.
    const [code, ...rest] = location.hash.slice(KEY.length).split('&');
    server = rest.find((part) => /^kod=[A-Z2-7]{16}$/.test(part))?.slice(4);
    try { pending = decodeURIComponent(code).trim() || undefined; } catch { /* Bozuk bağlantı, kodsuz açılır. */ }
    history.replaceState(null, '', location.pathname + location.search);
  }
  return pending;
}

/** Telefondaki uygulamayı adres ve kod dolu olarak açar. */
export const appLink = (code: string) => `bakimgunlugu://davet?sunucu=${encodeURIComponent(`${location.hostname}:${location.port || 443}`)}&davet=${encodeURIComponent(code)}${server ? `&kod=${server}` : ''}`;
/** Yalnız uygulaması olan telefonlarda sunulur. */
export const isPhone = () => /Android|iPhone|iPad/.test(navigator.userAgent);

/** Kare kodun koyu karelerini çizen SVG yolu ve kenar uzunluğu (4 birim boşluk dahil). */
export function qrPath(text: string): { size: number; path: string } {
  const qr = qrcode(0, 'M');
  qr.addData(text);
  qr.make();
  const count = qr.getModuleCount();
  let path = '';
  for (let row = 0; row < count; row++) for (let col = 0; col < count; col++) if (qr.isDark(row, col)) path += `M${col + 4} ${row + 4}h1v1h-1z`;
  return { size: count + 8, path };
}
