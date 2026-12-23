-- payload şifrelidir: kaydın türü, zamanı ve değerleri dosyadan okunamaz.
CREATE TABLE IF NOT EXISTS sealed_entry (id TEXT PRIMARY KEY, payload BLOB NOT NULL);
CREATE TABLE IF NOT EXISTS account (id INTEGER PRIMARY KEY CHECK (id = 1), password_hash TEXT NOT NULL);

-- Bakım bölümü (cihaz değişimi, malzeme, keton, egzersiz, kontrol, acil durum kartı); payload aynı biçimde şifrelidir.
CREATE TABLE IF NOT EXISTS sealed_care (id TEXT PRIMARY KEY, payload BLOB NOT NULL);
