#!/bin/sh
# Builds the APK, the source archive and the Sailfish RPM into dist/.
set -e
cd "$(dirname "$0")"
# The version is read from the spec file; the three other places that carry
# it must agree. RELEASE=0.ci12 marks a test build (set by the CI).
V=$(awk '/^Version:/ {print $2}' rpm/callbridge.spec)
R=${RELEASE:-1}
grep -q "^VERSION = \"$V\"" sailfish/callbridge-daemon || { echo "version mismatch: callbridge-daemon"; exit 1; }
grep -q "android:versionName=\"$V\"" android/AndroidManifest.xml || { echo "version mismatch: AndroidManifest.xml"; exit 1; }
grep -q "^## $V " CHANGELOG.md || { echo "version mismatch: CHANGELOG.md"; exit 1; }
TOP=$(pwd)

sh android/build.sh

rm -rf dist rpmbuild
mkdir -p dist rpmbuild/SOURCES rpmbuild/SPECS

# Source archive (without the signing key or built files)
tar --transform "s,^\.,callbridge-$V," \
    --exclude=./.git --exclude=./dist --exclude=./rpmbuild --exclude=./android/build \
    --exclude='*.keystore' --exclude='*.idsig' --exclude='__pycache__' \
    -czf "rpmbuild/SOURCES/callbridge-$V.tar.gz" .
cp "rpmbuild/SOURCES/callbridge-$V.tar.gz" dist/

rpmbuild -bb --define "_topdir $TOP/rpmbuild" --define "relnum $R" rpm/callbridge.spec
cp "rpmbuild/RPMS/noarch/callbridge-$V-$R.noarch.rpm" dist/
cp android/Callbridge.apk "dist/Callbridge-$V.apk"
rm -rf rpmbuild
ls -l dist
