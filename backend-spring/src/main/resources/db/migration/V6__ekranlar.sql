-- Yalnız şekeri gösteren televizyon ve gece ekranları. code ve token anahtarla üretilmiş özetlerdir; expires dolunca satır silinir.
CREATE TABLE sealed_screen (id TEXT PRIMARY KEY, code TEXT UNIQUE, token TEXT UNIQUE, expires BIGINT NOT NULL, payload ${blob} NOT NULL);
-- Yanlış eşleme kodları; ayrı durur ki televizyondaki yanlış yazım kimsenin girişini kilitlemesin.
CREATE TABLE screen_attempts (id INTEGER PRIMARY KEY CHECK (id = 1), failures INTEGER NOT NULL, blocked_until BIGINT NOT NULL);
INSERT INTO screen_attempts (id, failures, blocked_until) VALUES (1, 0, 0);
INSERT INTO shared_state (subject, revision) VALUES ('screens', 0), ('screen-attempts', 0);
