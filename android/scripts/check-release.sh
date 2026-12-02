#!/usr/bin/env bash
# Checks what a release build actually contains (run after `./gradlew assembleRelease bundleRelease`, from anywhere).
#
#   android/scripts/check-release.sh [versionCode versionName]
#
# Needs only the Android SDK's aapt2 (ANDROID_HOME or ~/Android/Sdk) and python3. A check whose tool is missing is
# reported "NOT RUN", never passed; when CI is set (or CHECK_RELEASE_STRICT=1) a NOT RUN is a failure, because a gate that did not
# look must not be green. Nothing is downloaded and no secret is read. Exit status is 1 when any check fails.
# The checks that read files live in check_release.py, which a unit test runs on made-up input (CheckReleaseScriptTest).
#
# What it cannot prove (needs a device): that the minified build RUNS (a keep rule missing for a name read by reflection only
# fails at run time), that Credential Manager and Play services paths survive R8, push delivery, App Links verification.
set -uo pipefail
strict=0
{ [ -n "${CI:-}" ] && [ "${CHECK_RELEASE_STRICT:-}" != 0 ]; } && strict=1
[ "${CHECK_RELEASE_STRICT:-}" = 1 ] && strict=1

here="$(cd "$(dirname "$0")/.." && pwd)"
out="$here/app/build/outputs"
src="$here/app/src/main"
want_code="${1:-}"; want_name="${2:-}"
fails=0
pass() { echo "PASS     $*"; }
bad() { echo "FAIL     $*"; fails=$((fails + 1)); }
skip() { if [ "$strict" = 1 ]; then echo "FAIL     $* (strict: a check that did not look is a failure)"; fails=$((fails + 1)); else echo "NOT RUN  $*"; fi; }

tmp_tree="$(mktemp)"; trap 'rm -f "$tmp_tree"' EXIT
apk="$(ls "$out"/apk/release/*.apk 2>/dev/null | head -n 1 || true)"
aab="$(ls "$out"/bundle/release/*.aab 2>/dev/null | head -n 1 || true)"
mapping="$out/mapping/release/mapping.txt"
config="$out/mapping/release/configuration.txt"

[ -n "$apk" ] && pass "release APK: $(basename "$apk") $(stat -c %s "$apk") bytes" || bad "no release APK under $out/apk/release"
[ -n "$aab" ] && pass "release bundle: $(basename "$aab") $(stat -c %s "$aab") bytes" || bad "no release bundle under $out/bundle/release"
[ -s "$mapping" ] && pass "mapping.txt present ($(stat -c %s "$mapping") bytes)" || bad "no mapping.txt (the release was not minified)"

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
aapt2="$(ls -d "$sdk"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -n 1 || true)"

# Every kept model keeps its generated serializer (enums, objects, sealed parents and generics need none), the models the demo's seed and the
# app decode must survive, and the names the manifest loads are kept as they are.
python3 "$here/scripts/check_release.py" serializers "$src" "$mapping" "$config" "$strict" \
  de.swovo.opendesk.core.model.Ticket \
  de.swovo.opendesk.core.model.Message \
  de.swovo.opendesk.core.model.Activity \
  de.swovo.opendesk.core.model.Contact \
  de.swovo.opendesk.core.model.Company \
  de.swovo.opendesk.core.model.Workspace \
  de.swovo.opendesk.core.model.Membership \
  de.swovo.opendesk.core.model.AuthResult \
  de.swovo.opendesk.core.model.WikiPage \
  de.swovo.opendesk.core.model.KbArticle \
  de.swovo.opendesk.core.model.AppNotification \
  de.swovo.opendesk.core.model.SavedReply \
  de.swovo.opendesk.core.model.Member \
  de.swovo.opendesk.core.model.Team \
  de.swovo.opendesk.core.model.SideThread \
  de.swovo.opendesk.core.model.SharedDraft \
  de.swovo.opendesk.core.model.ReportOverview || fails=$((fails + 1))

if [ -z "$apk" ]; then :; elif [ -z "$aapt2" ]; then
  skip "aapt2 not found under $sdk/build-tools: version, SDK levels, permissions and manifest flags were not inspected"
else
  badging="$("$aapt2" dump badging "$apk" 2>&1)"
  tree="$("$aapt2" dump xmltree --file AndroidManifest.xml "$apk" 2>&1)"
  code="$(printf '%s\n' "$badging" | sed -n "s/.*versionCode='\([^']*\)'.*/\1/p" | head -n 1)"
  name="$(printf '%s\n' "$badging" | sed -n "s/.*versionName='\([^']*\)'.*/\1/p" | head -n 1)"
  pass "version $name ($code), package $(printf '%s\n' "$badging" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")"
  [ -z "$want_code" ] || { [ "$code" = "$want_code" ] && pass "versionCode is $want_code" || bad "versionCode is $code, expected $want_code"; }
  [ -z "$want_name" ] || { [ "$name" = "$want_name" ] && pass "versionName is $want_name" || bad "versionName is $name, expected $want_name"; }
  printf '%s\n' "$badging" | grep -q "^minSdkVersion:'28'" && pass "minSdk 28" || bad "minSdk is not 28"
  printf '%s\n' "$badging" | grep -q "^targetSdkVersion:'36'" && pass "targetSdk 36" || bad "targetSdk is not 36"
  printf '%s\n' "$badging" | grep -q "application-debuggable" && bad "the release is debuggable" || pass "not debuggable"
  printf '%s\n' "$tree" | grep -q "testOnly" && bad "the release is testOnly" || pass "not testOnly"
  allowed="android.permission.INTERNET android.permission.POST_NOTIFICATIONS android.permission.USE_BIOMETRIC android.permission.USE_FINGERPRINT android.permission.ACCESS_NETWORK_STATE android.permission.WAKE_LOCK com.google.android.c2dm.permission.RECEIVE de.swovo.opendesk.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
  perms="$(printf '%s\n' "$badging" | sed -n "s/^uses-permission: name='\([^']*\)'.*/\1/p")"
  extra=""
  for p in $perms; do case " $allowed " in *" $p "*) ;; *) extra="$extra $p";; esac; done
  [ -z "$extra" ] && pass "permissions are the listed ones: $(echo $perms)" || bad "permissions outside the list (android/play/permissions.md):$extra"
  for flag in "allowBackup(0x01010280)=false" "usesCleartextTraffic(0x010104ec)=false"; do
    printf '%s\n' "$tree" | grep -q "$flag" && pass "manifest: ${flag%%(*} is false" || bad "manifest: ${flag%%(*} is not false"
  done
  printf '%s\n' "$tree" | grep -q "networkSecurityConfig" && pass "manifest names a network security config" || bad "no network security config"
  printf '%s\n' "$tree" > "$tmp_tree"
  python3 "$here/scripts/check_release.py" components "$tmp_tree" || fails=$((fails + 1))
fi

# The bundle is what is uploaded: its own manifest carries the version, no debuggable or testOnly flag, no backup and no cleartext.
if [ -n "$aab" ]; then
  python3 "$here/scripts/check_release.py" bundle "$aab" "${want_code:--}" "${want_name:--}" || fails=$((fails + 1))
fi

[ "$fails" -eq 0 ] && { echo "RESULT   every check that ran passed"; exit 0; } || { echo "RESULT   $fails check(s) failed"; exit 1; }
