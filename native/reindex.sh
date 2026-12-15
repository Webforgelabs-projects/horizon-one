#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
for list in ads tracking; do
    gzip -dc "lists/$list.txt.gz" > "$tmp/$list"
done
cargo run --release --locked --bin pack -- "$tmp/ads" "$tmp/tracking"
cp "$tmp/ads.idx" ../app/src/main/assets/easylist.idx
cp "$tmp/tracking.idx" ../app/src/main/assets/easyprivacy.idx
{ cat "$tmp/ads" "$tmp/tracking"; gzip -dc ../app/src/main/assets/notices.bin; } |
    openssl dgst -sha256 -binary > ../app/src/main/assets/lists.sha256
