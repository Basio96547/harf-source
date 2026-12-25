#!/bin/sh
# يضع ملف التسريع حيث يقرؤه أندرويد 15 وقت التثبيت (assets/art-profile)، فيعمل حرف مترجَمًا من أول فتح.
# Gradle يضعه في مكان آخر لا يُقرأ إلا بعد ليلة على الشاحن.
# الاستعمال: tools/embed-profile.sh الناتج.apk   (بعد gradle assembleRelease)
set -e
cd "$(dirname "$0")/.."
tools="$ANDROID_HOME/build-tools/36.0.0"
built=app/build/outputs/apk/release
work=$(mktemp -d)
trap 'rm -r "$work"' EXIT
mkdir -p "$work/assets/art-profile"
unzip -p "$built/baselineProfiles/0/app-release.dm" primary.prof > "$work/assets/art-profile/baseline.prof"
cp "$built/app-release.apk" "$work/a.apk"
(cd "$work" && zip -q a.apk assets/art-profile/baseline.prof)
"$tools/zipalign" -f -P 16 4 "$work/a.apk" "$work/b.apk"
# المفتاح من keystore.properties كما في app/build.gradle.kts، والكلمتان من البيئة حتى لا تظهرا في قائمة العمليات.
value() { sed -n "s/^$1=//p" keystore.properties; }
if [ -f keystore.properties ]; then
    store=$(value storeFile) alias=$(value keyAlias) STORE=$(value storePassword) KEY=$(value keyPassword)
else
    store=$HOME/.android/debug.keystore alias=androiddebugkey STORE=android KEY=android
fi
export STORE KEY
"$tools/apksigner" sign --ks "$store" --ks-key-alias "$alias" --ks-pass env:STORE --key-pass env:KEY --out "$1" "$work/b.apk"
rm -f "$1.idsig"
