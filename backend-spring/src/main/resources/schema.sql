-- payload şifrelidir: kaydın türü, zamanı ve değerleri dosyadan okunamaz.
CREATE TABLE IF NOT EXISTS sealed_entry (id TEXT PRIMARY KEY, payload BLOB NOT NULL);
CREATE TABLE IF NOT EXISTS sealed_insulin_day (id TEXT PRIMARY KEY, payload BLOB NOT NULL);
CREATE TABLE IF NOT EXISTS account (id INTEGER PRIMARY KEY CHECK (id = 1), password_hash TEXT NOT NULL);
-- Uzaktaki iPhone'un kilit ekranı güncellemesi: kaynağın girişi ve telefonun bildirim anahtarı, şifreli.
CREATE TABLE IF NOT EXISTS live_push (id INTEGER PRIMARY KEY CHECK (id = 1), payload BLOB NOT NULL);
-- Bir günün sensör ölçümleri. Kimlik de anahtarla üretilir: hangi günlerin verisi olduğu dosyadan okunamaz.
CREATE TABLE IF NOT EXISTS sealed_glucose_day (id TEXT PRIMARY KEY, payload BLOB NOT NULL);
-- Kullanıcının ayarları (hedef aralık).
CREATE TABLE IF NOT EXISTS sealed_setting (id TEXT PRIMARY KEY, payload BLOB NOT NULL);
-- Bakım bölümü (cihaz değişimi, malzeme, keton, egzersiz, kontrol, acil durum kartı); payload aynı biçimde şifrelidir.
CREATE TABLE IF NOT EXISTS sealed_care (id TEXT PRIMARY KEY, payload BLOB NOT NULL);
-- Tıbbi belgelerin bilgileri ve sağlık verileri. Kimlik yalnız "document/" veya "measure/" ile rastgele bir sayıdır.
CREATE TABLE IF NOT EXISTS sealed_health (id TEXT PRIMARY KEY, payload BLOB NOT NULL);
-- Belgelerin dosya listesi; info dosyanın şifreli türü ve boyutudur.
CREATE TABLE IF NOT EXISTS sealed_health_file (document TEXT NOT NULL, id TEXT NOT NULL, info BLOB NOT NULL, PRIMARY KEY (document, id));
-- Şifreli fotoğraf ve PDF içerikleri (DatabaseDocumentStore).
CREATE TABLE IF NOT EXISTS sealed_document (id TEXT PRIMARY KEY, payload BLOB NOT NULL);
