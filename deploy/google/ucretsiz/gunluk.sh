#!/bin/sh
# Sunucu kurar ya da yeni sürüme geçirir. AD, adresin ve gizli değerlerin adıdır.
#   sh gunluk.sh ortak                             bütün aileler tek sunucuda; herkes davetle hesap açar
#   ONAY=false sh gunluk.sh AD                     yalnız kendi aileniz: aydınlatma ve açık rıza ekranı çıkmaz
#   COK=false sh gunluk.sh AD                      tek günlük için ayrı sunucu: ayrı adres, anahtar, şema ve yedek
#   COK=false ANAHTAR=/yol/gunluk.key sh gunluk.sh AD   evdeki günlük kendi sunucusuna taşınacaksa onun anahtarıyla
set -eu
cd "$(dirname "$0")"
[ -e ayarlar ] && [ -e .imaj ] || { echo "Önce kur.sh" >&2; exit 1; }
. ./ayarlar
AD=${1:-}
echo "$AD" | grep -Eq '^[a-z][a-z0-9]{2,19}$' || { echo "AD 3-20 küçük harf veya rakam olmalı (ç, ğ, ı, ö, ş, ü olmadan)" >&2; exit 1; }
: "${PROJE:?ayarlar dosyasında eksik}" "${SUPABASE_KOD:?}" "${SUPABASE_SUNUCU:?}"
ONAY=${ONAY:-true}
case "$ONAY" in true | false) ;; *) echo "ONAY true veya false olmalı" >&2; exit 1 ;; esac
# Kurulu bir sunucuda seçim değişirse kayıtlar görünmez olur; ilk kurulumdaki seçim .cok-AD dosyasında durur.
SECIM=".cok-$AD"
KURULU=$(cat "$SECIM" 2>/dev/null || true)
if [ -n "$KURULU" ] && [ "${COK:-$KURULU}" != "$KURULU" ]; then echo "$AD, COK=$KURULU ile kuruldu; değiştirilemez" >&2; exit 1; fi
COK=${COK:-$KURULU}
case "$COK" in true | false | "") ;; *) echo "COK true veya false olmalı" >&2; exit 1 ;; esac
[ "$ONAY" = false ] || : "${VERI_SORUMLUSU:?Aydınlatma metni için ad ve başvuru adresi gerekir}"
case "$VERI_SORUMLUSU$VERININ_YERI" in *\"* | *\\*) echo "VERI_SORUMLUSU ve VERININ_YERI içinde \" veya \\ olamaz" >&2; exit 1 ;; esac
g() { gcloud --project "$PROJE" --quiet "$@"; }
var() { "$@" >/dev/null 2>&1; }
# Değer komut satırında görünmez; boru ile gider.
sakla() { g secrets create "$1" --replication-policy user-managed --locations "$BOLGE" --data-file -; }
okusun() { g secrets add-iam-policy-binding "$1" --member "serviceAccount:$2@$PROJE.iam.gserviceaccount.com" --role roles/secretmanager.secretAccessor >/dev/null; }

if [ -z "$COK" ]; then
  mevcut=$(g secrets list --filter "name~/gunluk-$AD-anahtar$" --format 'value(name)')
  if [ -n "$mevcut" ]; then echo "$AD zaten kurulu. Nasıl kurulduğunu COK=true veya COK=false ile yazın" >&2; exit 1; fi
  COK=true
fi
echo "$COK" > "$SECIM"
IMAJ=$(cat .imaj)
DATABASE_USER="gunluk_$AD.$SUPABASE_KOD"
DATABASE_URL="jdbc:postgresql://$SUPABASE_SUNUCU:5432/postgres?sslmode=verify-full&sslrootcert=/sertifika/supabase.crt"
export AD PROJE IMAJ DATABASE_URL DATABASE_USER ONAY COK VERI_SORUMLUSU VERININ_YERI

if ! var g secrets describe "gunluk-$AD-anahtar"; then
  if [ -n "${ANAHTAR:-}" ]; then tr -d '\r\n' < "$ANAHTAR" | sakla "gunluk-$AD-anahtar"
  else openssl rand -base64 32 | tr -d '\n' | sakla "gunluk-$AD-anahtar"; fi
elif [ -n "${ANAHTAR:-}" ]; then
  echo "Bu günlüğün anahtarı zaten var; ANAHTAR kullanılmadı." >&2
fi
var g secrets describe "gunluk-$AD-kurulum" || openssl rand -hex 10 | tr -d '\n' | sakla "gunluk-$AD-kurulum"
if ! var g secrets describe "gunluk-$AD-veritabani"; then
  sifre=$(openssl rand -hex 24)
  printf %s "$sifre" | sakla "gunluk-$AD-veritabani"
  echo; echo "Aşağıdakini Supabase > SQL Editor'a yapıştırıp çalıştırın. Şifre içerir; kaydetmeyin ve paylaşmayın."; echo
  [ "$COK" = true ] && yalniz= || yalniz='/^GRANT CREATE ON DATABASE/d;'
  sed "/^--/d; $yalniz s/AD\b/gunluk_$AD/g; s/SIFRE/$sifre/" gunluk.sql
  echo; printf "Çalıştırdıysanız Enter'a basın. "; read -r _
fi
okusun "gunluk-$AD-anahtar" gunluk
okusun "gunluk-$AD-kurulum" gunluk
okusun "gunluk-$AD-veritabani" gunluk
okusun "gunluk-$AD-veritabani" gunluk-yedek

gecici=$(mktemp -d)
trap 'rm -rf "$gecici"' EXIT
for dosya in hizmet.yaml yedek.yaml; do
  python3 -c 'import os, string, sys; sys.stdout.write(string.Template(open(sys.argv[1], encoding="utf-8").read()).substitute(os.environ))' "$dosya" > "$gecici/$dosya"
done

if [ -n "${ANAHTAR:-}" ]; then
  echo; echo "Kayıtları şimdi taşıyın (README, \"Evdeki günlüğü taşıma\"). Bitince Enter'a basın."; read -r _
fi
g run services replace "$gecici/hizmet.yaml" --region "$BOLGE"
if [ -n "${APPLE_ANAHTAR:-}" ]; then
  : "${APPLE_ANAHTAR_KIMLIGI:?}" "${APPLE_TAKIM:?}"
  var g secrets describe gunluk-apple || sakla gunluk-apple < "$APPLE_ANAHTAR"
  var g secrets describe "gunluk-$AD-uyandirma" || openssl rand -hex 24 | tr -d '\n' | sakla "gunluk-$AD-uyandirma"
  okusun gunluk-apple gunluk
  okusun "gunluk-$AD-uyandirma" gunluk
  g run services update "gunluk-$AD" --region "$BOLGE" --update-env-vars "PUSH_WORKER=true,PUSH_APPLE_KEY_FILE=/apple/anahtar.p8,PUSH_APPLE_KEY_ID=$APPLE_ANAHTAR_KIMLIGI,PUSH_APPLE_TEAM_ID=$APPLE_TAKIM" \
    --update-secrets "/apple/anahtar.p8=gunluk-apple:latest,PUSH_TICK_CODE=gunluk-$AD-uyandirma:latest"
  adres=$(g run services describe "gunluk-$AD" --region "$BOLGE" --format 'value(status.url)')
  # Kod zamanlayıcının ayarında durur ve yalnız sırası gelen güncellemeyi başlatır; hiçbir kaydı açmaz.
  var g scheduler jobs describe "gunluk-$AD-uyandir" --location "$BOLGE" ||
    g scheduler jobs create http "gunluk-$AD-uyandir" --location "$BOLGE" --schedule "* * * * *" --http-method POST --attempt-deadline 60s --max-retry-attempts 0 \
      --uri "$adres/api/v1/push-tick" --headers "Push-Tick-Code=$(g secrets versions access latest --secret "gunluk-$AD-uyandirma")"
fi
# Girişi günlüğün kendi şifresi korur.
g run services add-iam-policy-binding "gunluk-$AD" --region "$BOLGE" --member allUsers --role roles/run.invoker >/dev/null

g run jobs replace "$gecici/yedek.yaml" --region "$BOLGE"
g run jobs add-iam-policy-binding "gunluk-$AD-yedek" --region "$BOLGE" --member "serviceAccount:gunluk-zamanlayici@$PROJE.iam.gserviceaccount.com" --role roles/run.invoker >/dev/null
var g scheduler jobs describe "gunluk-$AD-yedek" --location "$BOLGE" ||
  g scheduler jobs create http "gunluk-$AD-yedek" --location "$BOLGE" --schedule "30 4 * * *" --time-zone Europe/Istanbul --http-method POST \
    --uri "https://run.googleapis.com/v2/projects/$PROJE/locations/$BOLGE/jobs/gunluk-$AD-yedek:run" \
    --oauth-service-account-email "gunluk-zamanlayici@$PROJE.iam.gserviceaccount.com"

echo
echo "Adres: $(g run services describe "gunluk-$AD" --region "$BOLGE" --format 'value(status.url)')"
echo "Kurulum kodu: gcloud --project $PROJE secrets versions access latest --secret gunluk-$AD-kurulum"
echo "Anahtarın kopyasını şifre yöneticinize alın: gcloud --project $PROJE secrets versions access latest --secret gunluk-$AD-anahtar"
echo "İlk yedeği deneyin: gcloud --project $PROJE run jobs execute gunluk-$AD-yedek --region $BOLGE --wait"
