#!/bin/sh
# iPhone sürümünü derleyip App Store Connect'e yükler. Mac'te, Xcode'da ücretli üyeliğin hesabıyla giriş yapılmışken çalışır:
#   APPLE_TAKIM=ABCDE12345 sh ios/testflight.sh            derler ve yükler
#   APPLE_TAKIM=ABCDE12345 YUKLE=hayir sh ios/testflight.sh  yalnız derler
set -eu
cd "$(dirname "$0")"
: "${APPLE_TAKIM:?developer.apple.com > Membership bölümündeki Team ID}"
# Her yüklemede artmalıdır.
surum=${SURUM:-$(date -u +%Y%m%d%H%M)}
cikti=$(mktemp -d)
xcodegen generate --spec project-testflight.yml
xcodebuild archive -project BakimGunlugu.xcodeproj -scheme BakimGunlugu -destination 'generic/platform=iOS' -archivePath "$cikti/gunluk.xcarchive" \
  -allowProvisioningUpdates DEVELOPMENT_TEAM="$APPLE_TAKIM" CODE_SIGN_STYLE=Automatic CURRENT_PROJECT_VERSION="$surum"
[ "${YUKLE:-evet}" = evet ] || { echo "Derlendi: $cikti/gunluk.xcarchive"; exit 0; }
cat > "$cikti/ayar.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>method</key><string>app-store-connect</string>
  <key>destination</key><string>upload</string>
  <key>teamID</key><string>$APPLE_TAKIM</string>
</dict></plist>
PLIST
xcodebuild -exportArchive -archivePath "$cikti/gunluk.xcarchive" -exportOptionsPlist "$cikti/ayar.plist" -allowProvisioningUpdates
echo "Yüklendi ($surum). Apple birkaç dakika işler; sonra App Store Connect > TestFlight."
