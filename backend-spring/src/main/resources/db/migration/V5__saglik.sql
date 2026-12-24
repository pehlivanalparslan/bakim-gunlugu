-- Tıbbi belgelerin bilgileri ve sağlık verileri. Kimlik yalnız "document/" veya "measure/" ile rastgele bir sayıdır.
CREATE TABLE sealed_health (id TEXT PRIMARY KEY, payload ${blob} NOT NULL);
-- Belgelerin dosya listesi; info dosyanın şifreli türü ve boyutudur.
CREATE TABLE sealed_health_file (document TEXT NOT NULL, id TEXT NOT NULL, info ${blob} NOT NULL, PRIMARY KEY (document, id));
-- Şifreli fotoğraf ve PDF içerikleri (DatabaseDocumentStore).
CREATE TABLE sealed_document (id TEXT PRIMARY KEY, payload ${blob} NOT NULL);
INSERT INTO shared_state (subject, revision) VALUES ('health', 0);
