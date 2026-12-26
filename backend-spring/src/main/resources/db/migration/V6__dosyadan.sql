-- Clarity, LibreView ve CareLink dosyalarından alınan öğün, parmak ucu ve insülin kayıtları; satır, kaynağın bir günüdür. Kimlik anahtarla üretilir.
CREATE TABLE sealed_import_day (id TEXT PRIMARY KEY, payload ${blob} NOT NULL);
