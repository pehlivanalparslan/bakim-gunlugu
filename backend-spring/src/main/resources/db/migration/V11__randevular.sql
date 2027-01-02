-- Uzman randevuları: kiminle, ne zaman, hangi kayıtların ne kadar süre paylaşıldığı ve verilen onay.
CREATE TABLE sealed_appointment (id TEXT PRIMARY KEY, payload ${blob} NOT NULL);
INSERT INTO shared_state (subject, revision) VALUES ('appointments', 0);
