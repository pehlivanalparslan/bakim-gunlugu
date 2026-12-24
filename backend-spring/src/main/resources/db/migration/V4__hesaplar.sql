-- Günlüğü paylaşan kişiler. Ad, rol ve izinler payload içinde şifrelidir; login ve invite anahtarla üretilmiş özetlerdir.
CREATE TABLE sealed_member (id TEXT PRIMARY KEY, login TEXT UNIQUE, password_hash TEXT, invite TEXT UNIQUE, payload ${blob} NOT NULL);
-- Bu kişilerin yanlış girişleri; günlük sahibinin sayacından ayrıdır ki birinin yanlışı ötekini kilitlemesin.
CREATE TABLE member_attempts (id INTEGER PRIMARY KEY CHECK (id = 1), failures INTEGER NOT NULL, blocked_until BIGINT NOT NULL);
INSERT INTO member_attempts (id, failures, blocked_until) VALUES (1, 0, 0);
-- Erişim geçmişi: kim, hangi bölüme baktı. expires dolunca satır silinir.
CREATE TABLE sealed_access (id TEXT PRIMARY KEY, expires BIGINT NOT NULL, payload ${blob} NOT NULL);
-- Bakım devri: görev, bütün işlemleriyle birlikte tek satırdır. Okuma ayrı durur; okumak görevi değiştirmez.
CREATE TABLE sealed_task (id TEXT PRIMARY KEY, payload ${blob} NOT NULL);
CREATE TABLE sealed_task_read (task TEXT NOT NULL, person TEXT NOT NULL, payload ${blob} NOT NULL, PRIMARY KEY (task, person));
INSERT INTO shared_state (subject, revision) VALUES ('members', 0), ('tasks', 0);
