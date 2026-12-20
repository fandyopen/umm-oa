"""Add the mobile API alias using the site's existing OA upstream; validate and roll back."""
import argparse
import datetime
import json
import os
import pathlib
import re
import shutil
import subprocess
import tempfile
import time
import urllib.request


def with_mobile_alias(source: str) -> str:
    if re.search(r"location\s+(?:\^~\s+)?/back/\s*\{", source):
        return source
    start = re.search(r"location\s+\^~\s+/api-qs/\s*\{", source)
    if not start:
        raise RuntimeError("Cannot locate the existing /api-qs/ proxy; no Nginx configuration was changed")
    depth = 1
    end = start.end()
    while end < len(source) and depth:
        depth += (source[end] == "{") - (source[end] == "}")
        end += 1
    if depth:
        raise RuntimeError("Unbalanced existing Nginx proxy block")
    existing = source[start.start():end]
    if "proxy_pass" not in existing:
        raise RuntimeError("Existing OA location is not a reverse proxy")
    return source[:start.start()] + existing.replace("/api-qs/", "/back/") + "\n\n    " + source[start.start():]


def check_api(url: str) -> None:
    for attempt in range(4):
        try:
            with urllib.request.urlopen(url.rstrip("/") + "/captchaImage", timeout=10) as response:
                result = json.loads(response.read(2 * 1024 * 1024).decode("utf-8"))
            if result.get("code") != 200:
                raise RuntimeError("The mobile API alias is not returning the backend captcha response")
            return
        except Exception:
            if attempt == 3:
                raise
            time.sleep(0.3)


def atomic_write(file: pathlib.Path, data: bytes, mode: int) -> None:
    with tempfile.NamedTemporaryFile(dir=file.parent, prefix=".umm-mobile-", delete=False) as temporary:
        temporary.write(data)
        name = pathlib.Path(temporary.name)
    try:
        name.chmod(mode)
        os.replace(name, file)
    finally:
        try:
            name.unlink()
        except FileNotFoundError:
            pass


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--config", default="/www/server/panel/vhost/nginx/oa.ummtec.com.conf")
    parser.add_argument("--backup-dir", required=True)
    args = parser.parse_args()
    file = pathlib.Path(args.config).resolve(strict=True)
    original = file.read_bytes()
    source = original.decode("utf-8")
    if "oa.ummtec.com" not in source:
        raise RuntimeError("Unexpected Nginx virtual host")
    updated = with_mobile_alias(source)
    if updated == source:
        check_api("https://oa.ummtec.com/back")
        return
    backup = pathlib.Path(args.backup_dir)
    backup.mkdir(parents=True, exist_ok=True)
    backup.chmod(0o700)
    shutil.copy2(file, backup / ("oa.ummtec.com-" + datetime.datetime.now().strftime("%Y%m%d-%H%M%S") + ".conf"))
    nginx = "/www/server/nginx/sbin/nginx" if pathlib.Path("/www/server/nginx/sbin/nginx").is_file() else shutil.which("nginx")
    if not nginx:
        raise RuntimeError("Nginx binary not found")
    mode = file.stat().st_mode & 0o777
    try:
        atomic_write(file, updated.encode("utf-8"), mode)
        subprocess.run([nginx, "-t"], check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE, universal_newlines=True)
        subprocess.run([nginx, "-s", "reload"], check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE, universal_newlines=True)
        check_api("https://oa.ummtec.com/back")
    except Exception:
        atomic_write(file, original, mode)
        subprocess.run([nginx, "-s", "reload"], check=False, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        raise
    print("Mobile API proxy is ready: /back/")


if __name__ == "__main__":
    main()
