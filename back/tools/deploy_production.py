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
    return client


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

    jar = build(include_frontend, include_backend)
    release = time.strftime("%Y%m%d%H%M%S")
    remote_archive = f"/tmp/umm-oa-release-{release}.tgz"
    with tempfile.TemporaryDirectory(prefix="umm-oa-release-") as temp:
        archive_path = pathlib.Path(temp) / "release.tgz"
        with tarfile.open(archive_path, "w:gz") as archive:
            if include_frontend:
                archive.add(DIST_DIR, arcname="dist")
            if include_backend:
                if jar is None:
                    raise RuntimeError("Backend build did not produce a JAR")
                archive.add(jar, arcname=f"back/{JAR_NAME}")
        client = connect()
        try:
            sftp = client.open_sftp()
            try:
                sftp.put(str(archive_path), remote_archive)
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
live_dist="$base/src/dist"
live_jar="$base/back/{JAR_NAME}"
rollback_done=0
mkdir -p "$stage" "$backup" "$base/src" "$base/back"
tar -xzf "$archive" -C "$stage"
if [ "$deploy_frontend" = 1 ]; then test -s "$stage/dist/index.html"; fi
if [ "$deploy_backend" = 1 ]; then test -s "$stage/back/{JAR_NAME}"; fi
if [ "$deploy_frontend" = 1 ] && [ -d "$live_dist" ]; then cp -a "$live_dist" "$backup/dist"; fi
if [ "$deploy_backend" = 1 ] && [ -f "$live_jar" ]; then cp -a "$live_jar" "$backup/{JAR_NAME}"; fi
rollback() {{
  [ "$rollback_done" = 0 ] || return 0
  rollback_done=1
  echo 'Health check failed; restoring previous application files' >&2
  if [ "$deploy_backend" = 1 ]; then systemctl stop "$service" || true; fi
  if [ "$deploy_frontend" = 1 ]; then
    rm -rf -- "$live_dist"
    if [ -d "$backup/dist" ]; then cp -a "$backup/dist" "$live_dist"; fi
  fi
  if [ "$deploy_backend" = 1 ]; then
    if [ -f "$backup/{JAR_NAME}" ]; then install -m 0644 "$backup/{JAR_NAME}" "$live_jar"; chown www:www "$live_jar"; fi
    systemctl start "$service" || true
  fi
}}
trap 'rc=$?; if [ "$rc" != 0 ]; then rollback; fi' EXIT
if [ "$deploy_backend" = 1 ]; then systemctl stop "$service" || true; fi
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
trap - EXIT
echo "Release $release is healthy. Backup: $backup"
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
