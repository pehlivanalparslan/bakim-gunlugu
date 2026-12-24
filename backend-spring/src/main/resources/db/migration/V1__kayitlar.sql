-- Bu dosya yayımlandıktan sonra değiştirilmez; yeni tablo yeni bir dosyaya (V3__..., V4__...) yazılır.
-- Aynı dosyalar SQLite ve PostgreSQL'de çalışır; ikili alan türü "blob" yer tutucusuyla yazılır.
-- IF NOT EXISTS: Flyway'den önce kurulmuş günlüklerde bu tablolar zaten vardır.
-- payload şifrelidir: kaydın türü, zamanı ve değerleri dosyadan okunamaz.
CREATE TABLE IF NOT EXISTS sealed_entry (id TEXT PRIMARY KEY, payload ${blob} NOT NULL);
CREATE TABLE IF NOT EXISTS sealed_insulin_day (id TEXT PRIMARY KEY, payload ${blob} NOT NULL);
CREATE TABLE IF NOT EXISTS account (id INTEGER PRIMARY KEY CHECK (id = 1), password_hash TEXT NOT NULL);
-- Uzaktaki iPhone'un kilit ekranı güncellemesi: kaynağın girişi ve telefonun bildirim anahtarı, şifreli.
CREATE TABLE IF NOT EXISTS live_push (id INTEGER PRIMARY KEY CHECK (id = 1), payload ${blob} NOT NULL);
-- Bir günün sensör ölçümleri. Kimlik de anahtarla üretilir: hangi günlerin verisi olduğu dosyadan okunamaz.
CREATE TABLE IF NOT EXISTS sealed_glucose_day (id TEXT PRIMARY KEY, payload ${blob} NOT NULL);
-- Kullanıcının ayarları (hedef aralık).
CREATE TABLE IF NOT EXISTS sealed_setting (id TEXT PRIMARY KEY, payload ${blob} NOT NULL);
-- Bakım bölümü (cihaz değişimi, malzeme, keton, egzersiz, kontrol, acil durum kartı); payload aynı biçimde şifrelidir.
CREATE TABLE IF NOT EXISTS sealed_care (id TEXT PRIMARY KEY, payload ${blob} NOT NULL);
