/**
 * Yanıtlar istek sırasıyla gelmeyebilir. Her istekte çağrılır; dönen işlev, daha sonra başlayan bir isteğin yanıtı
 * çoktan geldiyse false verir. Sonraki istek hâlâ bekliyorsa yanıt kullanılır ki yavaş ağda ekran boş kalmasın.
 */
export function newest() {
  let asked = 0;
  let shown = 0;
  return () => {
    const turn = ++asked;
    return () => {
      if (turn < shown) return false;
      shown = turn;
      return true;
    };
  };
}
