-- payload şifrelidir: kaydın türü, zamanı ve değerleri dosyadan okunamaz.
CREATE TABLE IF NOT EXISTS sealed_entry (id TEXT PRIMARY KEY, payload BLOB NOT NULL);
CREATE TABLE IF NOT EXISTS sealed_insulin_day (id TEXT PRIMARY KEY, payload BLOB NOT NULL);
CREATE TABLE IF NOT EXISTS account (id INTEGER PRIMARY KEY CHECK (id = 1), password_hash TEXT NOT NULL);
