-- Uyarıların Apple üzerinden gönderildiği telefonlar; kimlik, telefon anahtarının özetidir.
CREATE TABLE sealed_phone (id TEXT PRIMARY KEY, payload ${blob} NOT NULL);
