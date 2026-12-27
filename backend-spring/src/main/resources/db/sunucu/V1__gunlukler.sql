-- Sunucudaki günlüklerin listesi. Günlüklerin kendi tabloları db/migration'dadır ve ayrı numaralanır.
CREATE TABLE server_diary (id TEXT PRIMARY KEY, created BIGINT NOT NULL, sealed_key ${blob} NOT NULL);
