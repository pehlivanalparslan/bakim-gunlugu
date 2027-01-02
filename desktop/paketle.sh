#!/usr/bin/env bash
# Masaüstü göstergesini Java kurmadan açılan pakete çevirir. jpackage yalnız çalıştığı sistem için paket yapar; burada aynı
# düzen jlink ve jpackage'ın kendi başlatıcısıyla kurulur, bu yüzden üç paket de Mac'te veya Linux'ta hazırlanır.
#   desktop/paketle.sh [mac-aarch64] [mac-x64] [windows-x64]
# Çıktı: desktop/build/paket/*.zip. İndirilen JDK'lar desktop/build/jdk altında kalır.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
version=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' "$here/../android/app/build.gradle.kts")
base=https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2
modules=java.base,java.desktop,java.logging,jdk.crypto.ec,jdk.unsupported
name=BakimGunlugu
jdks=$here/build/jdk
out=$here/build/paket

case "$(uname -s)-$(uname -m)" in
  Darwin-arm64) host=mac-aarch64 ;;
  Darwin-*) host=mac-x64 ;;
  Linux-aarch64) host=linux-aarch64 ;;
  *) host=linux-x64 ;;
esac

# JDK'yı indirir, özetini denetler, açar ve yolunu yazar.
jdk() {
  local file sum home
  case $1 in
    mac-aarch64) file=aarch64_mac_hotspot_21.0.13.1_2.tar.gz sum=48067f2b7c958ed104a9d8a5749be7d25220b0a356b4d2d1bcfaab3e16ad0b14 ;;
    mac-x64) file=x64_mac_hotspot_21.0.13.1_2.tar.gz sum=1b5eff1741bb83d32e2e19aade71452bb42e40f047c01d3e178d438304c9a26d ;;
    windows-x64) file=x64_windows_hotspot_21.0.13.1_2.zip sum=bbebea1469996b276683c9299c227b294f85c847039c82633218186a4ad4fbf2 ;;
    linux-x64) file=x64_linux_hotspot_21.0.13.1_2.tar.gz sum=bb8a93f9ae6e7a693b2b721e85dbeff26ae1a77447985a8d7afcdd9c7cf6222e ;;
    linux-aarch64) file=aarch64_linux_hotspot_21.0.13.1_2.tar.gz sum=8c72816a6b308842d5ed1f13e5826b69c567da4784f7238d7e800efa71fe54b1 ;;
    *) echo "Bilinmeyen hedef: $1 (mac-aarch64, mac-x64, windows-x64)" >&2; return 1 ;;
  esac
  if [ ! -d "$jdks/$1" ]; then
    mkdir -p "$jdks"
    curl -fsSL -o "$jdks/$file" "$base/OpenJDK21U-jdk_$file"
    (cd "$jdks" && echo "$sum  $file" | if command -v sha256sum >/dev/null; then sha256sum -c -; else shasum -a 256 -c -; fi) >&2
    rm -rf "$jdks/$1.yeni" && mkdir "$jdks/$1.yeni"
    case $file in *.zip) unzip -q "$jdks/$file" -d "$jdks/$1.yeni" ;; *) tar xzf "$jdks/$file" -C "$jdks/$1.yeni" ;; esac
    rm "$jdks/$file"
    mv "$jdks/$1.yeni" "$jdks/$1"
  fi
  home=$(echo "$jdks/$1"/jdk-*)
  case $1 in mac-*) home=$home/Contents/Home ;; esac
  echo "$home"
}

# Uygulamanın jar'ları ve başlatıcının okuduğu ayar: $1 klasör.
app() {
  mkdir -p "$1"
  cp "$here"/build/install/bakim-gunlugu-gosterge/lib/*.jar "$1/"
  {
    echo "[Application]"
    for jar in "$1"/*.jar; do echo "app.classpath=\$APPDIR/$(basename "$jar")"; done
    echo "app.mainclass=org.bakimgunlugu.desktop.MainKt"
    echo
    echo "[JavaOptions]"
    echo "java-options=-Djpackage.app-version=$version"
    echo "java-options=-Xmx128m"
  } > "$1/$name.cfg"
}

runtime() { # hedef JDK, çıktı, modüller
  "$tools/bin/jlink" --module-path "$1/jmods" --add-modules "$3" --strip-java-debug-attributes --no-header-files --no-man-pages --compress zip-6 --output "$2"
}

launcher() { # hedef JDK, başlatıcının adı, çıktı
  local parts=$out/parca
  rm -rf "$parts"
  "$tools/bin/jmod" extract --dir "$parts" "$1/jmods/jdk.jpackage.jmod"
  cp "$parts/classes/jdk/jpackage/internal/resources/$2" "$3"
  chmod 755 "$3"
  rm -rf "$parts"
}

mac() {
  local home=$1 root=$2/$name.app/Contents
  mkdir -p "$root/MacOS" "$root/Resources" "$root/runtime/Contents/MacOS"
  app "$root/app"
  runtime "$home" "$root/runtime/Contents/Home" "$modules"
  cp "$root/runtime/Contents/Home/lib/libjli.dylib" "$root/runtime/Contents/MacOS/"
  launcher "$home" jpackageapplauncher "$root/MacOS/$name"
  printf 'APPL????' > "$root/PkgInfo"
  plist "$name" org.bakimgunlugu.gosterge APPL "Bakım Günlüğü" > "$root/Info.plist"
  plist libjli.dylib org.bakimgunlugu.gosterge.java BNDL "Java" > "$root/runtime/Contents/Info.plist"
  # Apple işlemcili Mac imzasız uygulama açmaz. Geliştirici hesabı yokken yerel (ad hoc) imza yeter; Linux'ta hazırlanan paket Mac'te imzalanır.
  if command -v codesign >/dev/null; then codesign --force --deep --sign - "$2/$name.app"; fi
}

plist() {
  cat <<XML
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleExecutable</key><string>$1</string>
<key>CFBundleIdentifier</key><string>$2</string>
<key>CFBundlePackageType</key><string>$3</string>
<key>CFBundleName</key><string>$4</string>
<key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
<key>CFBundleShortVersionString</key><string>$version</string>
<key>CFBundleVersion</key><string>$version</string>
<key>LSMinimumSystemVersion</key><string>11.0</string>
<key>LSUIElement</key><true/>
<key>NSHighResolutionCapable</key><true/>
</dict></plist>
XML
}

windows() {
  local home=$1 root=$2/$name
  mkdir -p "$root"
  app "$root/app"
  runtime "$home" "$root/runtime" "$modules,jdk.accessibility"
  launcher "$home" jpackageapplauncherw.exe "$root/$name.exe"
}

[ $# -gt 0 ] || set -- mac-aarch64 windows-x64
(cd "$here/../android" && ./gradlew -q :desktop:installDist)
tools=$(jdk $host)
mkdir -p "$out"
for target in "$@"; do
  home=$(jdk "$target")
  work=$out/$target
  rm -rf "$work" && mkdir "$work"
  case $target in mac-*) mac "$home" "$work" ;; windows-*) windows "$home" "$work" ;; esac
  zip=$out/$name-$version-$target.zip
  rm -f "$zip"
  (cd "$work" && zip -qry "$zip" .)
  echo "$zip"
done
