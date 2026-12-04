#!/usr/bin/env bash
# Makes sure android/signing.env exists (the file `task` loads for release signing).
# Usage: signing-env.sh <keystore> <alias> [--create]
#   keystore exists  -> asks its password, checks it, writes signing.env
#   keystore missing -> offers to create it (always with --create), then writes signing.env
# Nothing to do when signing.env exists or ANDROID_KEYSTORE_FILE is already set.
# An empty answer, or no terminal, leaves the release unsigned.
set -euo pipefail
cd "$(dirname "$0")/.."

ks=$1
alias=$2
create=${3:-}

[ -f signing.env ] && exit 0
[ -n "${ANDROID_KEYSTORE_FILE:-}" ] && exit 0
if [ ! -t 0 ]; then
  echo "signing.env is missing and there is no terminal to ask: the release is unsigned" >&2
  exit 0
fi

ask() { # ask <prompt> -> $REPLY, hidden
  read -rsp "$1" REPLY
  echo
}

if [ -f "$ks" ]; then
  ask "Password of $ks (Enter to build unsigned): "
  pw=$REPLY
  [ -n "$pw" ] || exit 0
  keytool -list -keystore "$ks" -storepass "$pw" -alias "$alias" >/dev/null 2>&1 ||
    { echo "wrong password, or no key named '$alias' in $ks" >&2; exit 1; }
else
  if [ "$create" != --create ]; then
    read -rp "No $ks yet. Create an upload keystore? [y/N] " answer
    [[ $answer =~ ^[Yy] ]] || exit 0
  fi
  ask "New keystore password (12+ chars): "
  pw=$REPLY
  [ "${#pw}" -ge 12 ] || { echo "password too short" >&2; exit 1; }
  ask "Again: "
  [ "$REPLY" = "$pw" ] || { echo "passwords differ" >&2; exit 1; }
  case $pw in *"'"*) echo "password may not contain a single quote" >&2; exit 1 ;; esac
  keytool -genkeypair -keystore "$ks" -alias "$alias" -keyalg RSA -keysize 4096 -validity 10000 \
    -storepass "$pw" -keypass "$pw" -dname "CN=opendesk upload key"
  echo "Created $ks. Back it up: losing the key locks you out of Play updates."
fi

case $pw in *"'"*) echo "password may not contain a single quote" >&2; exit 1 ;; esac
umask 077
cat > signing.env <<EOF
ANDROID_KEYSTORE_FILE='$PWD/$ks'
ANDROID_KEYSTORE_PASSWORD='$pw'
ANDROID_KEY_ALIAS='$alias'
ANDROID_KEY_PASSWORD='$pw'
EOF
echo "Wrote signing.env (gitignored)."
