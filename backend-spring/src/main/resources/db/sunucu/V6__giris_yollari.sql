-- Kişinin sahibi olduğunu kanıtladığı giriş yolları: google, apple, email. subject özet, adres şifreli durur.
CREATE TABLE server_identity (provider TEXT NOT NULL, subject TEXT NOT NULL, person TEXT NOT NULL, payload ${blob} NOT NULL,
    PRIMARY KEY (provider, subject), UNIQUE (person, provider));
-- Sürmekte olan veya bitmiş ama henüz kullanılmamış doğrulamalar; 15 dakika durur. id: biletin özeti.
CREATE TABLE server_proof (id TEXT PRIMARY KEY, expires BIGINT NOT NULL, failures INTEGER NOT NULL, payload ${blob} NOT NULL);
-- Kod istekleri; bir adrese veya bir yerden çok istek gelmesin diye bir gün tutulur. Adresler özet olarak durur.
CREATE TABLE server_mail (address TEXT NOT NULL, source TEXT NOT NULL, asked_at BIGINT NOT NULL, sent INTEGER NOT NULL);
-- Şifresi olmayan hesapla girilen telefonların anahtarları, özet olarak.
CREATE TABLE server_device (id TEXT PRIMARY KEY, person TEXT NOT NULL, epoch INTEGER NOT NULL, used_at BIGINT NOT NULL);
