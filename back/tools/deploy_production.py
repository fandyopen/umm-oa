from __future__ import annotations

import argparse
import getpass
import hashlib
import json
import os
import pathlib
import re
import shutil
import shlex
import subprocess
import sys
import tarfile
import tempfile
import time
import urllib.request
import zipfile
import shutil

try:
    import paramiko
except ModuleNotFoundError as error:
    if error.name != "paramiko":
        raise
    python_cache = pathlib.Path(os.environ.get("LOCALAPPDATA", pathlib.Path.home() / "AppData/Local")) / "umm-oa" / "python-deps"
    python_cache.mkdir(parents=True, exist_ok=True)
    subprocess.run(
        [sys.executable, "-m", "pip", "install", "--disable-pip-version-check", "--target", str(python_cache), "paramiko==3.5.1"],
        check=True,
    )
    sys.path.insert(0, str(python_cache))
    import paramiko


PROJECT_DIR = pathlib.Path(__file__).resolve().parents[2]
BACK_DIR = PROJECT_DIR / "back"
DIST_DIR = PROJECT_DIR / "dist"
JAR_NAME = "umm-oa-back.jar"
HOST = os.environ.get("UMM_OA_SSH_HOST", "8.138.221.191")
PORT = int(os.environ.get("UMM_OA_SSH_PORT", "22"))
USER = os.environ.get("UMM_OA_SSH_USER", "root")
REMOTE_BASE = "/www/wwwroot/oa.ummtec.com"


def valid_jdk(path: pathlib.Path) -> bool:
    java = path / "bin" / ("java.exe" if os.name == "nt" else "java")
    javac = path / "bin" / ("javac.exe" if os.name == "nt" else "javac")
    if not java.is_file() or not javac.is_file():
        return False
    result = subprocess.run([str(java), "-version"], capture_output=True, text=True)
    return result.returncode == 0 and re.search(r'version "17(?:\.\d+)*"', result.stderr + result.stdout) is not None


def file_sha256(path: pathlib.Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        while chunk := stream.read(1024 * 1024):
            digest.update(chunk)
    return digest.hexdigest()


def ensure_java_17() -> pathlib.Path:
    configured = os.environ.get("JAVA_HOME")
    if configured and valid_jdk(pathlib.Path(configured)):
        return pathlib.Path(configured)

    java = shutil.which("java")
    if java:
        discovered = pathlib.Path(java).resolve().parent.parent
        if valid_jdk(discovered):
            return discovered

    if os.name != "nt":
        raise RuntimeError("Java 17 JDK is required; install it or make java/javac available on PATH")

    api = "https://api.adoptium.net/v3/assets/latest/17/hotspot?architecture=x64&image_type=jdk&os=windows&vendor=eclipse"
    request = urllib.request.Request(api, headers={"User-Agent": "umm-oa-deploy/1.0"})
    with urllib.request.urlopen(request, timeout=30) as response:
        package = json.load(response)[0]["binary"]["package"]

    cache = pathlib.Path(os.environ.get("LOCALAPPDATA", pathlib.Path.home() / "AppData/Local")) / "umm-oa" / "toolchain"
    cache.mkdir(parents=True, exist_ok=True)
    archive = cache / package["name"]
    expected = package["checksum"].lower()
    if not archive.is_file() or file_sha256(archive) != expected:
        partial = archive.with_suffix(archive.suffix + ".download")
        digest = hashlib.sha256()
        download = urllib.request.Request(package["link"], headers={"User-Agent": "umm-oa-deploy/1.0"})
        print("Downloading a verified Java 17 JDK for this user", flush=True)
        with urllib.request.urlopen(download, timeout=60) as response, partial.open("wb") as output:
            while chunk := response.read(1024 * 1024):
                output.write(chunk)
                digest.update(chunk)
        if digest.hexdigest().lower() != expected:
            partial.unlink(missing_ok=True)
            raise RuntimeError("Downloaded JDK checksum did not match Adoptium metadata")
        partial.replace(archive)

    archive_stem = package["name"][:-4] if package["name"].endswith(".zip") else package["name"]
    extracted = cache / archive_stem
    if not extracted.exists():
        extracted.mkdir(parents=True)
        with zipfile.ZipFile(archive) as bundle:
            bundle.extractall(extracted)
    homes = list(extracted.rglob("java.exe"))
    home = homes[0].parent.parent if homes else None
    if home is None or not valid_jdk(home):
        raise RuntimeError("Downloaded Java 17 JDK could not be validated")
    return home


def build(include_frontend: bool, include_backend: bool) -> pathlib.Path | None:
    npm = "npm.cmd" if os.name == "nt" else "npm"
    if include_frontend:
        subprocess.run([npm, "run", "build"], cwd=PROJECT_DIR, check=True)
        if not (DIST_DIR / "index.html").is_file():
            raise RuntimeError("Frontend build artifact is missing: dist/index.html")

    if not include_backend:
        return None

    java_home = ensure_java_17()
    build_env = os.environ.copy()
    build_env["JAVA_HOME"] = str(java_home)
    build_env["PATH"] = str(java_home / "bin") + os.pathsep + build_env.get("PATH", "")
    wrapper = str(BACK_DIR / "mvnw.cmd") if os.name == "nt" else "./mvnw"
    subprocess.run([wrapper, "-q", "-DskipTests", "package"], cwd=BACK_DIR, check=True, env=build_env)
    jars = [p for p in (BACK_DIR / "target").glob("umm-oa-back-*.jar") if not p.name.endswith(".original")]
    if not jars:
        raise RuntimeError("Backend build artifact is missing")
    return max(jars, key=lambda p: p.stat().st_mtime)


def connect() -> paramiko.SSHClient:
    client = paramiko.SSHClient()
    client.load_system_host_keys()
    client.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    options = {
        "hostname": HOST, "port": PORT, "username": USER,
        "timeout": 20, "banner_timeout": 20, "auth_timeout": 20,
    }
    ssh_dir = pathlib.Path.home() / ".ssh"
    configured_key = os.environ.get("UMM_OA_SSH_KEY")
    key = configured_key or next((str(path) for path in (
        ssh_dir / "umm-oa-deploy",
        ssh_dir / "id_ed25519",
        ssh_dir / "id_rsa",
    ) if path.is_file()), None)
    if key:
        options["key_filename"] = key

    password = os.environ.get("UMM_OA_SSH_PASSWORD")
    try:
        if password:
            options["password"] = password
        client.connect(**options)
    except paramiko.AuthenticationException:
        if password:
            raise
        client.connect(**options, password=getpass.getpass(f"SSH password for {USER}@{HOST}: "))
    client.get_transport().set_keepalive(20)
    return client


def configured_database_settings() -> dict[str, str]:
    config_path = BACK_DIR / ".env.database"
    if not config_path.is_file():
        raise RuntimeError("back/.env.database is required for production deployment; copy .env.database.example and select DB_TARGET")
    settings = {}
    for line in config_path.read_text(encoding="utf-8-sig").splitlines():
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            key, value = line.split("=", 1)
            settings[key.strip()] = value.strip()
    if settings.get("DB_TARGET") not in {"dev", "prod"}:
        raise RuntimeError("DB_TARGET in back/.env.database must be dev or prod")
    for required in ("DB_HOST", "DB_PORT", "DB_USERNAME", "DB_PASSWORD"):
        if required not in settings:
            raise RuntimeError("Missing " + required + " in back/.env.database")
    return settings


def remote_run(client: paramiko.SSHClient, command: str, timeout: int = 300) -> None:
    _, stdout, stderr = client.exec_command(command, timeout=timeout)
    channel = stdout.channel
    deadline = time.monotonic() + timeout
    out: list[str] = []
    err: list[str] = []
    while not channel.exit_status_ready():
        if time.monotonic() >= deadline:
            channel.close()
            raise TimeoutError("Remote deployment command timed out")
        if channel.recv_ready():
            out.append(channel.recv(65536).decode("utf-8", errors="replace"))
        if channel.recv_stderr_ready():
            err.append(channel.recv_stderr(65536).decode("utf-8", errors="replace"))
        time.sleep(0.1)
    out.append(stdout.read().decode("utf-8", errors="replace"))
    err.append(stderr.read().decode("utf-8", errors="replace"))
    if out:
        print("".join(out), end="")
    if channel.recv_exit_status():
        raise RuntimeError("Remote deployment failed: " + "".join(err).strip())


def main() -> None:
    parser = argparse.ArgumentParser(description="Build and deploy UMM OA to production")
    components = parser.add_mutually_exclusive_group()
    components.add_argument("--frontend-only", action="store_true", help="deploy only the frontend")
    components.add_argument("--backend-only", action="store_true", help="deploy only the backend")
    args = parser.parse_args()
    include_frontend = not args.backend_only
    include_backend = not args.frontend_only
    database_settings = configured_database_settings() if include_backend else None
    database_target = database_settings["DB_TARGET"] if database_settings else None

    jar = build(include_frontend, include_backend)
    release = time.strftime("%Y%m%d%H%M%S")
    remote_archive = f"/tmp/umm-oa-release-{release}.tgz"
    remote_database_config = f"/root/.umm-oa-db-config-{release}"
    with tempfile.TemporaryDirectory(prefix="umm-oa-release-") as temp:
        archive_path = pathlib.Path(temp) / "release.tgz"
        with tarfile.open(archive_path, "w:gz") as archive:
            if include_frontend:
                archive.add(DIST_DIR, arcname="dist")
            if include_backend:
                if jar is None:
                    raise RuntimeError("Backend build did not produce a JAR")
                archive.add(jar, arcname=f"back/{JAR_NAME}")
                archive.add(BACK_DIR / "tools" / "backup_mysql_database.py", arcname="tools/backup_mysql_database.py")
                archive.add(BACK_DIR / "tools" / "select_mysql_target.py", arcname="tools/select_mysql_target.py")
                archive.add(BACK_DIR / "tools" / "database_switch_worker.py", arcname="tools/database_switch_worker.py")
                archive.add(BACK_DIR / "deploy" / "oa-umm-start-db-switch", arcname="deploy/oa-umm-start-db-switch")
                archive.add(BACK_DIR / "deploy" / "oa-umm-db-switch.sudoers", arcname="deploy/oa-umm-db-switch.sudoers")
        client = connect()
        try:
            sftp = client.open_sftp()
            try:
                sftp.get_channel().settimeout(180)
                with archive_path.open("rb") as source, sftp.file(remote_archive, "wb") as destination:
                    destination.set_pipelined(True)
                    shutil.copyfileobj(source, destination, length=1024 * 1024)
                if include_backend:
                    remote_file = sftp.file(remote_database_config, "w")
                    try:
                        remote_file.write((BACK_DIR / ".env.database").read_text(encoding="utf-8-sig"))
                        remote_file.flush()
                    finally:
                        remote_file.close()
                    sftp.chmod(remote_database_config, 0o600)
            finally:
                sftp.close()

            q = shlex.quote
            script = f"""set -Eeuo pipefail
base={q(REMOTE_BASE)}
release={q(release)}
archive={q(remote_archive)}
stage="/tmp/umm-oa-stage-$release"
backup="/www/server/umm-oa-backups/$release"
service=oa-umm-back
deploy_frontend={1 if include_frontend else 0}
deploy_backend={1 if include_backend else 0}
database_target={q(database_target or '')}
database_config={q(remote_database_config)}
live_dist="$base/src/dist"
live_jar="$base/back/{JAR_NAME}"
rollback_done=0
service_stopped=0
env_file=/etc/umm-oa/back.env
env_backup="$backup/back.env.previous"
target_env="$backup/back.env.target"
umask 077
trap 'rm -f -- "$target_env" "$database_config"' EXIT
mkdir -p "$stage" "$backup" "$base/src" "$base/back"
tar -xzf "$archive" -C "$stage"
if [ "$deploy_frontend" = 1 ]; then test -s "$stage/dist/index.html"; fi
if [ "$deploy_backend" = 1 ]; then test -s "$stage/back/{JAR_NAME}"; fi
if [ "$deploy_frontend" = 1 ] && [ -d "$live_dist" ]; then cp -a "$live_dist" "$backup/dist"; fi
if [ "$deploy_backend" = 1 ] && [ -f "$live_jar" ]; then cp -a "$live_jar" "$backup/{JAR_NAME}"; fi
if [ "$deploy_backend" = 1 ]; then
  test -s "$env_file"
  test -s "$stage/tools/backup_mysql_database.py"
  test -s "$stage/tools/select_mysql_target.py"
  test -s "$database_config"
  cp -a "$env_file" "$env_backup"
  chmod 600 "$env_backup"
  cp "$env_file" "$target_env"
  python3 "$stage/tools/backup_mysql_database.py" --env-file "$env_file" --output "$backup/database-before-switch.sql.gz"
  python3 "$stage/tools/select_mysql_target.py" --env-file "$target_env" --config-file "$database_config" --target "$database_target"
  python3 "$stage/tools/backup_mysql_database.py" --env-file "$target_env" --output "$backup/database-target-before-migration.sql.gz"
fi
if [ "$deploy_backend" = 1 ]; then
  test -s "$stage/deploy/oa-umm-start-db-switch"
  test -s "$stage/deploy/oa-umm-db-switch.sudoers"
  test -s "$stage/tools/database_switch_worker.py"
  mkdir -p /usr/local/libexec/umm-oa
  install -m 0755 "$stage/tools/backup_mysql_database.py" /usr/local/libexec/umm-oa/backup_mysql_database.py
  install -m 0755 "$stage/tools/select_mysql_target.py" /usr/local/libexec/umm-oa/select_mysql_target.py
  install -m 0755 "$stage/tools/database_switch_worker.py" /usr/local/libexec/umm-oa/database_switch_worker.py
  install -m 0755 "$stage/deploy/oa-umm-start-db-switch" /usr/local/sbin/oa-umm-start-db-switch
  install -m 0440 "$stage/deploy/oa-umm-db-switch.sudoers" /etc/sudoers.d/oa-umm-db-switch.tmp
  visudo -cf /etc/sudoers.d/oa-umm-db-switch.tmp
  mv /etc/sudoers.d/oa-umm-db-switch.tmp /etc/sudoers.d/oa-umm-db-switch
fi
rollback() {{
  [ "$rollback_done" = 0 ] || return 0
  rollback_done=1
  echo 'Health check failed; restoring previous application files' >&2
  if [ "$deploy_backend" = 1 ] && [ "$service_stopped" = 1 ]; then systemctl stop "$service" || true; fi
  if [ "$deploy_frontend" = 1 ]; then
    rm -rf -- "$live_dist"
    if [ -d "$backup/dist" ]; then cp -a "$backup/dist" "$live_dist"; fi
  fi
  if [ "$deploy_backend" = 1 ]; then
    if [ -f "$env_backup" ]; then cp -a "$env_backup" "$env_file"; fi
    if [ -f "$backup/{JAR_NAME}" ]; then install -m 0644 "$backup/{JAR_NAME}" "$live_jar"; chown www:www "$live_jar"; fi
    if [ "$service_stopped" = 1 ]; then systemctl start "$service" || true; fi
  fi
}}
trap 'rc=$?; if [ "$rc" != 0 ]; then rollback; fi; rm -f -- "$target_env" "$database_config"' EXIT
if [ "$deploy_backend" = 1 ]; then
  cp "$target_env" "$env_file"
  chmod --reference="$env_backup" "$env_file"
  chown --reference="$env_backup" "$env_file"
  rm -f -- "$target_env"
  systemctl stop "$service" || true
  service_stopped=1
fi
if [ "$deploy_frontend" = 1 ]; then
  rm -rf -- "$base/src/.dist-new"
  cp -a "$stage/dist" "$base/src/.dist-new"
  rm -rf -- "$live_dist"
  mv "$base/src/.dist-new" "$live_dist"
  chown -R www:www "$live_dist"
fi
if [ "$deploy_backend" = 1 ]; then
  install -m 0644 "$stage/back/{JAR_NAME}" "$live_jar"
  chown www:www "$live_jar"
  systemctl enable "$service"
  if ! systemctl start "$service"; then rollback; exit 4; fi
  healthy=0
  for _ in $(seq 1 45); do
    if curl -fsS http://127.0.0.1:18080/captchaImage >/dev/null; then healthy=1; break; fi
    sleep 2
  done
  if [ "$healthy" != 1 ]; then rollback; exit 5; fi
  if ! curl -fk -sS --max-time 20 https://oa.ummtec.com/api-qs/captchaImage >/dev/null; then rollback; exit 6; fi
fi
if [ "$deploy_frontend" = 1 ] && ! curl -fk -sS --max-time 20 https://oa.ummtec.com/ -o /dev/null; then rollback; exit 7; fi
rm -f -- "$archive"
rm -rf -- "$stage"
rm -f -- "$database_config"
trap - EXIT
echo "Release $release is healthy. Backup: $backup"
find /www/server/umm-oa-backups -mindepth 2 -maxdepth 2 -type f -name 'database-before-deploy.sql.gz' -mtime +30 -delete
find /www/server/umm-oa-backups -mindepth 2 -maxdepth 2 -type f -name 'database-before-switch.sql.gz' -mtime +30 -delete
find /www/server/umm-oa-backups -mindepth 2 -maxdepth 2 -type f -name 'database-target-before-migration.sql.gz' -mtime +30 -delete
find /www/server/umm-oa-backups -mindepth 2 -maxdepth 2 -type f -name 'back.env.previous' -mtime +30 -delete
"""
            remote_run(client, "bash -lc " + q(script), timeout=180)
            if include_backend:
                remote_run(client, "systemctl show oa-umm-back -p ActiveState -p SubState; curl -fk -sS --max-time 20 -o /dev/null -w 'public_api_http=%{http_code}\\n' https://oa.ummtec.com/api-qs/captchaImage", timeout=45)
            if include_frontend:
                remote_run(client, "curl -fk -sS --max-time 20 -o /dev/null -w 'frontend_http=%{http_code}\\n' https://oa.ummtec.com/", timeout=45)
        finally:
            client.close()


if __name__ == "__main__":
    main()
