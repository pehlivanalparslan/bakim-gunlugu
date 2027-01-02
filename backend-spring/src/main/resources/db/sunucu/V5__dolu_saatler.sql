-- Uzmanların dolu saatleri. Bir saat bir kez alınır; hangi ailenin aldığı başka ailelere gösterilmez. Randevunun kendisi günlükte şifrelidir.
CREATE TABLE server_slot (professional TEXT NOT NULL, starts BIGINT NOT NULL, diary TEXT NOT NULL, appointment TEXT NOT NULL, PRIMARY KEY (professional, starts));
