#!/usr/bin/env bash
# Creates the permanent key that signs the app, and stores it as GitHub secrets if the
# GitHub command line tool (gh) is signed in. Run it once, on your own computer.
set -euo pipefail

repo="ncrouzier/android-tv-plane-tracker-app"
out="${1:-$HOME/overhead-signing-key}"

if [ -e "$out" ]; then
  echo "$out already exists. Not replacing it: a new key could not update apps signed with the old one." >&2
  exit 1
fi
umask 077
mkdir -p "$out"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

openssl rand -hex 24 | tr -d '\n' > "$out/password.txt"
openssl req -x509 -newkey rsa:4096 -sha256 -nodes -days 10950 -subj "/CN=Overhead" \
  -keyout "$work/key.pem" -out "$work/cert.pem" 2>/dev/null
openssl pkcs12 -export -name overhead -inkey "$work/key.pem" -in "$work/cert.pem" \
  -out "$out/overhead.p12" -passout "file:$out/password.txt"
openssl base64 -A -in "$out/overhead.p12" -out "$out/overhead.p12.base64"

echo "Created the key in $out"
if command -v gh >/dev/null && gh auth status >/dev/null 2>&1; then
  gh secret set SIGNING_KEY_BASE64 --repo "$repo" < "$out/overhead.p12.base64"
  gh secret set SIGNING_KEY_PASSWORD --repo "$repo" < "$out/password.txt"
  echo "Saved both secrets to $repo."
else
  echo "Now add two secrets at https://github.com/$repo/settings/secrets/actions"
  echo "  SIGNING_KEY_BASE64    the contents of $out/overhead.p12.base64"
  echo "  SIGNING_KEY_PASSWORD  the contents of $out/password.txt"
fi
echo "Back up that folder somewhere private. If it is lost, apps already installed cannot be updated."
