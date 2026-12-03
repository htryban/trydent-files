#!/usr/bin/env bash
# Set up an Android SDK that Gradle/AGP can use on an arm64 Linux box (the phone's Debian chroot).
#
# Google only ships x86_64 SDK binaries, so:
#   - aapt2 comes from Debian (apt install aapt), wired in via android.aapt2FromMavenOverride
#   - the platform android.jar gets its resources.arsc rewritten (tools/patch_arsc.py) so that
#     Debian's older aapt2 can read API 35+ resource tables. Java classes are untouched.
#   - build-tools are only needed for AGP's version check and the jar-based tools inside them.
# Every download is checked against the sha1 in Google's repository manifest.
#
# usage: tools/setup-sdk.sh [sdk_dir] [platform e.g. 37.2] [build-tools e.g. 37.0.0]
set -euo pipefail

SDK=${1:-/opt/android-sdk}
PLATFORM=${2:-37.2}
BT=${3:-37.0.0}
HERE=$(cd "$(dirname "$0")" && pwd)
REPO_URL=https://dl.google.com/android/repository
DL="$SDK/dl"
mkdir -p "$DL" "$SDK/platforms" "$SDK/build-tools"

manifest="$DL/repository2-3.xml"
curl -sSfL "$REPO_URL/repository2-3.xml" -o "$manifest"

# install <package path> <dest dir> <host-os filter or "">
install_pkg() {
  local path=$1 dest=$2 host=$3
  if [ -f "$dest/package.xml" ]; then echo "have $path"; return; fi
  read -r url sha < <(python3 -I - "$manifest" "$path" "$host" <<'EOF'
import re, sys
s = open(sys.argv[1]).read(); path = sys.argv[2]; host = sys.argv[3]
pkg = re.search(r'<remotePackage path="%s">(.*?)</remotePackage>' % re.escape(path), s, re.S).group(1)
for a in re.findall(r'<archive>(.*?)</archive>', pkg, re.S):
    if host and '<host-os>%s</host-os>' % host not in a: continue
    print(re.search(r'<url>(.*?)</url>', a).group(1), re.search(r'<checksum type="sha1">(.*?)</checksum>', a).group(1)); break
EOF
)
  echo "download $url"
  curl -sSfL "$REPO_URL/$url" -o "$DL/$url"
  echo "$sha  $DL/$url" | sha1sum -c -
  local tmp; tmp=$(mktemp -d)
  unzip -q "$DL/$url" -d "$tmp"
  rm -rf "$dest"; mv "$tmp"/* "$dest"; rmdir "$tmp"
  # package.xml, as sdkmanager would write it
  python3 -I - "$manifest" "$path" "$dest/package.xml" <<'EOF'
import re, sys
s = open(sys.argv[1]).read(); path = sys.argv[2]
head = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n<common:repository '
        'xmlns:common="http://schemas.android.com/repository/android/common/02" '
        'xmlns:generic="http://schemas.android.com/repository/android/generic/02" '
        'xmlns:sdk="http://schemas.android.com/sdk/android/repo/repository2/03" '
        'xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">\n')
lic = re.search(r'<license id="android-sdk-license".*?</license>', s, re.S).group(0)
m = re.search(r'<remotePackage path="%s">(.*?)</remotePackage>' % re.escape(path), s, re.S).group(1)
m = re.sub(r'\s*<channelRef[^>]*/>', '', m)
m = re.sub(r'\s*<archives>.*?</archives>', '', m, flags=re.S)
open(sys.argv[3], 'w').write(head + lic + '\n<localPackage path="%s" obsolete="false">%s</localPackage>\n</common:repository>\n' % (path, m))
EOF
}

install_pkg "platforms;android-$PLATFORM" "$SDK/platforms/android-$PLATFORM" ""
install_pkg "build-tools;$BT" "$SDK/build-tools/$BT" linux

jar="$SDK/platforms/android-$PLATFORM/android.jar"
if [ ! -f "$jar.orig" ]; then
  cp "$jar" "$jar.orig"
  python3 -I "$HERE/patch_arsc.py" "$jar.orig" "$jar"
fi
echo "SDK ready at $SDK (platform $PLATFORM, build-tools $BT)"
