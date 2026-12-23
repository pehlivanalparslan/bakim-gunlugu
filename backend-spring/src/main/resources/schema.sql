-- payload şifrelidir: kaydın türü, zamanı ve değerleri dosyadan okunamaz.
CREATE TABLE IF NOT EXISTS sealed_entry (id TEXT PRIMARY KEY, payload BLOB NOT NULL);
CREATE TABLE IF NOT EXISTS account (id INTEGER PRIMARY KEY CHECK (id = 1), password_hash TEXT NOT NULL);
-- Uzaktaki iPhone'un kilit ekranı güncellemesi: kaynağın girişi ve telefonun bildirim anahtarı, şifreli.
CREATE TABLE IF NOT EXISTS live_push (id INTEGER PRIMARY KEY CHECK (id = 1), payload BLOB NOT NULL);
