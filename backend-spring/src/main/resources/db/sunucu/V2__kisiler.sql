-- Sunucuya giren kişiler, hangi günlüklere katıldıkları ve henüz kullanılmamış davetler. Adlar şifreli, kodlar ve kullanıcı adları özet olarak durur.
ALTER TABLE server_diary ADD COLUMN sealed_name ${blob};
CREATE TABLE server_person (id TEXT PRIMARY KEY, login TEXT NOT NULL UNIQUE, password_hash TEXT NOT NULL, recovery TEXT NOT NULL, epoch INTEGER NOT NULL,
    failures INTEGER NOT NULL, blocked_until BIGINT NOT NULL, payload ${blob} NOT NULL);
-- member: günlüğün kendi tablosundaki kişi; günlük sahibi için "owner".
CREATE TABLE server_membership (person TEXT NOT NULL, diary TEXT NOT NULL, member TEXT NOT NULL, PRIMARY KEY (person, diary), UNIQUE (diary, member));
-- diary boşsa kod yeni bir ailenin kaydı içindir.
CREATE TABLE server_invite (code TEXT PRIMARY KEY, diary TEXT, expires BIGINT NOT NULL, payload ${blob} NOT NULL);
