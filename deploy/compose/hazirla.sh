#!/bin/sh
# Deneme ortamının gizli değerlerini bir kez üretir. Gerçek kurulumda bu değerler bulutun gizli bilgi kasasında durur.
set -eu
cd "$(dirname "$0")"
[ -e .env ] && { echo ".env zaten var"; exit 0; }
umask 077
cat > .env <<EOF
DIARY_KEY=$(openssl rand -base64 32)
DIARY_SETUP_CODE=$(openssl rand -hex 10)
DATABASE_PASSWORD=$(openssl rand -hex 20)
EOF
echo ".env yazıldı. Kurulum kodu: $(sed -n 's/^DIARY_SETUP_CODE=//p' .env)"
