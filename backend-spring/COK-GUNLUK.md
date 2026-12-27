# Bir sunucuda birden çok günlük

Bir günlük, diyabeti olan **bir kişinindir**. Ona destek olanlar davetle katılır; bir kişi birden çok günlüğe katılabilir (iki çocuk gibi).
`diary.many=true` ile açılır. Varsayılan kapalıdır: evdeki tek günlüklü sunucu eskisi gibi çalışır.

## Ayırma

Her günlüğün kendi tabloları vardır: PostgreSQL'de ayrı şema (`public_<kimlik>`), evde ayrı SQLite dosyası (`gunlukler/<kimlik>.db`).

| Seçenek | Neden seçildi veya seçilmedi |
|---|---|
| **Günlük başına şema** | Sorgular değişmez. Unutulan bir süzgeç başkasının kaydını gösteremez. Bir günlük tek başına yedeklenir, taşınır, silinir. Şifreli biçim eskisiyle aynıdır, geri dönülebilir |
| Her tabloda günlük sütunu | Veritabanına dokunan 22 sınıfın her sorgusuna süzgeç gerekir; birini unutmak sağlık verisini sızdırır. SQLite'ta satır düzeyinde koruma yoktur |
| Günlük başına ayrı sunucu (PR 90) | Her aile için elle kurulum ister |

Bedeli: tablo sayısı günlükle artar. Yüzlerce aile için uygundur; binlerce ailede günlükler birkaç veritabanına bölünmelidir.

Koruma üç kattır:

1. **Seçim** (`CurrentDiary`): günlük seçmeden veritabanına ve anahtara ulaşan kod hata alır. Seçim yeni iş parçacığına geçmez, açık işlemin ortasında değişmez.
2. **Bağlantı** (`DiaryDataSource`): bağlantı yalnız seçili şemayı görür ve havuza kendi şemasına dönmüş olarak verilir; dönemezse kapatılır.
3. **Anahtar** (`Diaries`): her günlüğün rastgele bir anahtarı vardır; başka günlüğün satırı bir yolla okunsa bile açılmaz. Anahtarlar `server_diary` tablosunda, `DIARY_KEY`'den türetilen bir anahtarla şifrelidir.

Silinen günlüğün tabloları ve anahtarı gider. Daha önce alınmış yedeklerdeki kopya, yedeğin süresi dolana kadar durur.

## Yeni kod yazarken

- Bellekte günlüğe ait bir şey tutan bileşen `@DiaryScoped` ile işaretlenir; her günlük için ayrı nesne kurulur. İşaretlenmezse kayıtlar karışır.
- Yeni iş parçacığı ve zamanlanmış iş, günlüğü `Diaries.run(kimlik, ...)` ile kendisi seçer.
- Günlüğün tabloları `db/migration`'da, sunucunun ortak tabloları `db/sunucu`'dadır; ikisi ayrı numaralanır.
- `synchronized (diary)` yazılmaz: bileşen bir aracıdır ve kilit bütün günlükler için ortak olur. `Diary.locked` kullanılır.
