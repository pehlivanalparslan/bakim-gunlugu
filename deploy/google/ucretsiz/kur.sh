#!/bin/sh
# Google Cloud'da ortak parçaları bir kez kurar ve imajı yükler. Yeni sürümde yeniden çalıştırılır, sonra her günlük için gunluk.sh.
#   sh deploy/google/ucretsiz/kur.sh
# Google Cloud Shell'de çalıştırın: gcloud ve docker orada hazırdır. Hesap ve ödeme yöntemi önceden sizin tarafınızdan açılmış olmalıdır.
set -eu
cd "$(dirname "$0")"
[ -e ayarlar ] || { echo "Önce: cp ayarlar.ornek ayarlar ve doldurun" >&2; exit 1; }
. ./ayarlar
: "${PROJE:?ayarlar dosyasında eksik}" "${BOLGE:?}"
[ -s "$SUPABASE_SERTIFIKA" ] || { echo "Supabase sertifikası yok: $SUPABASE_SERTIFIKA" >&2; exit 1; }
g() { gcloud --project "$PROJE" --quiet "$@"; }
var() { "$@" >/dev/null 2>&1; }

g services enable run.googleapis.com artifactregistry.googleapis.com secretmanager.googleapis.com cloudscheduler.googleapis.com storage.googleapis.com

var g artifacts repositories describe gunluk --location "$BOLGE" ||
  g artifacts repositories create gunluk --location "$BOLGE" --repository-format docker
# Ücretsiz 0,5 GB aşılmasın: yalnız son iki sürüm kalır.
cat > /tmp/temizlik.json <<'JSON'
[{"name": "son-iki", "action": {"type": "Keep"}, "mostRecentVersions": {"keepCount": 2}},
 {"name": "eskiler", "action": {"type": "Delete"}, "condition": {"olderThan": "1d"}}]
JSON
g artifacts repositories set-cleanup-policies gunluk --location "$BOLGE" --policy /tmp/temizlik.json --no-dry-run

for hesap in gunluk gunluk-yedek gunluk-zamanlayici; do
  var g iam service-accounts describe "$hesap@$PROJE.iam.gserviceaccount.com" || g iam service-accounts create "$hesap"
done

# Yedekler 30 gün silinemez (çalınan bir yetkiyle de), 35 günde kendiliğinden silinir.
kova="gs://$PROJE-gunluk-yedek"
if ! var g storage buckets describe "$kova"; then
  g storage buckets create "$kova" --location "$BOLGE" --uniform-bucket-level-access --public-access-prevention --retention-period 30d --soft-delete-duration 0
  echo '{"rule": [{"action": {"type": "Delete"}, "condition": {"age": 35}}]}' > /tmp/omur.json
  g storage buckets update "$kova" --lifecycle-file /tmp/omur.json
fi
g storage buckets add-iam-policy-binding "$kova" --member "serviceAccount:gunluk-yedek@$PROJE.iam.gserviceaccount.com" --role roles/storage.objectUser >/dev/null

var g secrets describe gunluk-supabase-sertifika ||
  g secrets create gunluk-supabase-sertifika --replication-policy user-managed --locations "$BOLGE" --data-file "$SUPABASE_SERTIFIKA"
for hesap in gunluk gunluk-yedek; do
  g secrets add-iam-policy-binding gunluk-supabase-sertifika --member "serviceAccount:$hesap@$PROJE.iam.gserviceaccount.com" --role roles/secretmanager.secretAccessor >/dev/null
done

imaj="$BOLGE-docker.pkg.dev/$PROJE/gunluk/bakim-gunlugu:$(git rev-parse --short HEAD)"
g auth configure-docker "$BOLGE-docker.pkg.dev"
docker build --platform linux/amd64 -t "$imaj" ../../..
docker push "$imaj"
echo "$imaj" > .imaj
echo "Hazır. Sırada: sh deploy/google/ucretsiz/gunluk.sh AD"
