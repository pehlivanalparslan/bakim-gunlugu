-- Televizyona yazılan kodun hangi günlüğe ait olduğu. Kod özet olarak durur; ekranın kendisi günlüğün kendi tablosundadır.
CREATE TABLE server_screen_code (code TEXT PRIMARY KEY, diary TEXT NOT NULL, expires BIGINT NOT NULL);
