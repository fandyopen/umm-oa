#!/usr/bin/env bash
set -Eeuo pipefail

release_id="${1:-}"
if [[ ! "$release_id" =~ ^[0-9a-f]{40}$ ]]; then
  echo "Invalid release identifier" >&2
  exit 2
fi

base=/www/wwwroot/oa.ummtec.com
incoming="/home/ummdeploy/incoming-${release_id}.tgz"
backup_root="${base}/backups"
legacy_backup_root=/www/server/umm-oa-backups
service=oa-umm-back
stage="${base}/.stage-${release_id}"
stamp="$(date +%Y%m%d%H%M%S)"
backup="${backup_root}/${stamp}-${release_id}"

[[ -d "$base" && -f "$incoming" ]] || { echo "Target site or release bundle missing" >&2; exit 3; }
if [[ -d "$legacy_backup_root" && ! -e "$backup_root" ]]; then mv "$legacy_backup_root" "$backup_root"; fi
mkdir -p "$backup_root" "$stage"
chown root:root "$backup_root"
chmod 0711 "$backup_root"
trap 'rm -rf -- "$stage"' EXIT
tar -tzf "$incoming" | grep -Eq '^\./dist/index\.html$'
tar -tzf "$incoming" | grep -Eq '^\./back/umm-oa-back\.jar$'
tar -xzf "$incoming" -C "$stage"
test -s "$stage/dist/index.html"
test -s "$stage/back/umm-oa-back.jar"

mkdir -p "$backup" "$base/src" "$base/back"
if [[ -d "$base/src/dist" ]]; then cp -a "$base/src/dist" "$backup/dist"; fi
if [[ -f "$base/back/umm-oa-back.jar" ]]; then cp -a "$base/back/umm-oa-back.jar" "$backup/umm-oa-back.jar"; fi

mkdir -p "$base/src/.dist-${release_id}"
cp -a "$stage/dist/." "$base/src/.dist-${release_id}/"
rm -rf -- "$base/src/.dist-previous"
if [[ -d "$base/src/dist" ]]; then mv "$base/src/dist" "$base/src/.dist-previous"; fi
mv "$base/src/.dist-${release_id}" "$base/src/dist"
install -m 0644 "$stage/back/umm-oa-back.jar" "$base/back/.umm-oa-back-${release_id}.jar"
mv -f "$base/back/.umm-oa-back-${release_id}.jar" "$base/back/umm-oa-back.jar"
chown -R www:www "$base/src/dist"
chown www:www "$base/back/umm-oa-back.jar"

rollback() {
  echo "Health check failed; restoring previous application files" >&2
  rm -rf -- "$base/src/dist"
  if [[ -d "$backup/dist" ]]; then mv "$backup/dist" "$base/src/dist"; fi
  if [[ -f "$backup/umm-oa-back.jar" ]]; then install -m 0644 "$backup/umm-oa-back.jar" "$base/back/umm-oa-back.jar"; chown www:www "$base/back/umm-oa-back.jar"; fi
  systemctl restart "$service" || true
}

if ! systemctl restart "$service"; then
  rollback
  exit 4
fi
for _ in $(seq 1 45); do
  if curl -fsS http://127.0.0.1:18080/captchaImage >/dev/null; then
    rm -f -- "$incoming"
    echo "Deployed ${release_id}; backup: ${backup}"
    exit 0
  fi
  sleep 2
done
rollback
exit 5
