#!/bin/sh
# Deneme ortamı çalışırken kurulumu uçtan uca sınar: web, giriş, kayıt, iki kopya, izleme. Boş bir ortam ister.
set -eu
cd "$(dirname "$0")"
site=https://localhost:8443
folder=$(mktemp -d)
trap 'rm -rf "$folder"' EXIT
code=$(sed -n 's/^DIARY_SETUP_CODE=//p' .env)
call() { curl --noproxy '*' -sk -b "$folder/cookies" -c "$folder/cookies" "$@"; }
# send YÖNTEM YOL BEKLENEN [GÖVDE]
send() {
  token=$(awk '$6 == "XSRF-TOKEN" { print $7 }' "$folder/cookies")
  got=$(call -o "$folder/answer" -w '%{http_code}' -X "$1" -H "X-XSRF-TOKEN: $token" -H 'Content-Type: application/json' ${4:+-d "$4"} "$site/api/v1/$2")
  [ "$got" = "$3" ] || { echo "HATA: $1 $2 -> $got (beklenen $3)"; exit 1; }
}
# until_found AÇIKLAMA METİN KOMUT...
until_found() {
  what=$1 text=$2; shift 2
  for i in $(seq 60); do
    if "$@" 2>/dev/null | grep -q "$text"; then echo "tamam: $what"; return; fi
    sleep 2
  done
  echo "HATA: $what bulunamadı"; exit 1
}
grafana() { curl --noproxy '*' -sfG -u admin:admin "http://localhost:3000/api/datasources/proxy/uid/$1" --data-urlencode "$2" --data-urlencode limit=1000; }

until_found "sunucu" '"accountExists":false' call "$site/api/v1/session"
until_found "web uygulaması" '<div id="root">' call "$site/"
send GET days/today 401
send POST account 204 "{\"setupCode\":\"$code\",\"password\":\"deneme ortami sifresi\"}"
send PUT entries/0b9f7c1e-6d2a-4f0e-9a53-3c1d2e4f5a6b 204 "{\"type\":\"meal\",\"effectiveAt\":\"$(date -u -d '-10 min' +%FT%TZ)\",\"mealName\":\"Gizli mercimek\"}"
# İstekler iki kopyaya dağılır; ikisi de oturumu ve kaydı görmelidir.
for i in $(seq 10); do send GET days/today 200; done
copies=$(docker compose ps -q api | wc -l)
[ "$copies" -eq 2 ] || { echo "HATA: $copies API kopyası var"; exit 1; }
echo "tamam: giriş ve kayıt iki kopyada"
until_found "izler" 'http get /api/v1/days/{day}' grafana 'tempo/api/search' 'q={}'
until_found "günlük satırları" 'bakim-gunlugu' grafana 'loki/loki/api/v1/query_range' 'query={service_name="bakim-gunlugu"}'
until_found "metrikler" '/api/v1/days/{day}' grafana 'prometheus/api/v1/query' 'query=http_server_requests_milliseconds_count'
if docker compose logs api worker | grep -qiE 'mercimek|deneme ortami'; then echo "HATA: günlükte kayıt içeriği var"; exit 1; fi
echo "tamam: günlükte kayıt içeriği yok"
