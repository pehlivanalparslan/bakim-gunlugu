-- Aile akışındaki mesajlar ve "ben ilgileniyorum" haberleri. Ölçüm, öğün, doz ve görev burada tutulmaz; akış onları kendi yerinden okur.
-- day, günün anahtarlı özetidir; hangi gün kaç mesaj yazıldığı anahtarsız okunamaz.
CREATE TABLE sealed_feed (id TEXT PRIMARY KEY, day TEXT NOT NULL, payload ${blob} NOT NULL);
CREATE INDEX sealed_feed_day ON sealed_feed (day);
-- Kişinin akıştan hangi bildirimleri istediği; person kimliğin anahtarlı özetidir.
CREATE TABLE sealed_feed_choice (person TEXT PRIMARY KEY, payload ${blob} NOT NULL);
-- Öğün kaydına eklenen fotoğraflar; info şifreli boyutudur, içerik belgelerle aynı depodadır.
CREATE TABLE sealed_photo (entry TEXT NOT NULL, id TEXT NOT NULL, info ${blob} NOT NULL, PRIMARY KEY (entry, id));
