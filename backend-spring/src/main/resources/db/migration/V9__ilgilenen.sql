-- Düşük şekerle ilgilenen veya yardım isteyen son kişi; yalnız en son bildirim tutulur. expires dolunca gösterilmez.
CREATE TABLE sealed_attention (id INTEGER PRIMARY KEY CHECK (id = 1), expires BIGINT NOT NULL, payload ${blob} NOT NULL);
