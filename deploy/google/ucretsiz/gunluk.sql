-- Bir kişinin veya ailenin günlüğü için ayrı kullanıcı ve ayrı şema. gunluk.sh, AD ve SIFRE yerlerini doldurup ekrana yazar;
-- Supabase'de SQL Editor'a yapıştırılır. Şema "public" olmadığı için Supabase'in kendi web arayüzü (Data API) tabloları görmez.
CREATE ROLE "AD" LOGIN PASSWORD 'SIFRE' CONNECTION LIMIT 8;
GRANT "AD" TO CURRENT_USER;
CREATE SCHEMA "AD" AUTHORIZATION "AD";
ALTER ROLE "AD" SET search_path = "AD";
-- Yalnız COK=true: her günlük için ayrı şema açabilsin.
GRANT CREATE ON DATABASE postgres TO "AD";
REVOKE ALL ON SCHEMA "AD" FROM PUBLIC;
