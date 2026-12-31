from __future__ import annotations

import argparse
from contextlib import closing, nullcontext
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

PROJECT_DIR = pathlib.Path(__file__).resolve().parents[2]
BACK_DIR = PROJECT_DIR / "back"
LOCAL_RUNTIME = BACK_DIR / ".runtime.local"
python_cache = (
    pathlib.Path(os.environ.get("LOCALAPPDATA", pathlib.Path.home() / "AppData/Local")) / "umm-oa" / "python-deps"
    if os.name == "nt" else LOCAL_RUNTIME / "python-deps"
)
if python_cache.is_dir():
    sys.path.insert(0, str(python_cache))

try:
    import paramiko
except ModuleNotFoundError as error:
    if error.name != "paramiko":
        raise
    python_cache.mkdir(parents=True, exist_ok=True)
    subprocess.run(
        [sys.executable, "-m", "pip", "install", "--disable-pip-version-check", "--target", str(python_cache), "paramiko==3.5.1"],
        check=True,
    )
    sys.path.insert(0, str(python_cache))
    import paramiko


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


def toolchain_cache() -> pathlib.Path:
    """Keep the downloaded JDK off a nearly-full system drive when possible."""
    configured = os.environ.get("UMM_OA_TOOLCHAIN")
    if configured:
        return pathlib.Path(configured).expanduser()
    external = pathlib.Path("E:/tool") if os.name == "nt" else None
    if external is not None and (external.is_dir() or pathlib.Path("E:/").is_dir()):
        return external
    return pathlib.Path(os.environ.get("LOCALAPPDATA", pathlib.Path.home() / "AppData/Local")) / "umm-oa" / "toolchain"


def ensure_java_17() -> pathlib.Path:
    configured = os.environ.get("JAVA_HOME")
    if configured and valid_jdk(pathlib.Path(configured)):
        return pathlib.Path(configured)

    local_jdk = LOCAL_RUNTIME / "amazon-corretto-17.jdk/Contents/Home"
    if valid_jdk(local_jdk):
        return local_jdk

    java = shutil.which("java")
    if java:
        discovered = pathlib.Path(java).resolve().parent.parent
        if valid_jdk(discovered):
            return discovered

    cache = toolchain_cache()
    if cache.is_dir():
        for java_executable in cache.rglob("java.exe"):
            discovered = java_executable.parent.parent
            if valid_jdk(discovered):
                return discovered

    if os.name != "nt":
        raise RuntimeError("Java 17 JDK is required; install it or make java/javac available on PATH")

    api = "https://api.adoptium.net/v3/assets/latest/17/hotspot?architecture=x64&image_type=jdk&os=windows&vendor=eclipse"
    request = urllib.request.Request(api, headers={"User-Agent": "umm-oa-deploy/1.0"})
    with urllib.request.urlopen(request, timeout=30) as response:
        package = json.load(response)[0]["binary"]["package"]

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


def build(include_frontend: bool, include_backend: bool) -> tuple[pathlib.Path | None, tempfile.TemporaryDirectory[str] | None]:
    npm = "npm.cmd" if os.name == "nt" else "npm"
    if include_frontend:
        subprocess.run([npm, "run", "build"], cwd=PROJECT_DIR, check=True)
        if not (DIST_DIR / "index.html").is_file():
            raise RuntimeError("Frontend build artifact is missing: dist/index.html")

    if not include_backend:
        return None, None

    java_home = ensure_java_17()
    build_env = os.environ.copy()
    build_env["JAVA_HOME"] = str(java_home)
    build_env["PATH"] = str(java_home / "bin") + os.pathsep + build_env.get("PATH", "")
    workspace = tempfile.TemporaryDirectory(prefix="umm-oa-backend-build-")
    build_dir = pathlib.Path(workspace.name) / "back"
    build_dir.mkdir()
    for name in ("pom.xml", "mvnw", "mvnw.cmd"):
        source = BACK_DIR / name
        if source.is_file():
            shutil.copy2(source, build_dir / name)
    shutil.copytree(BACK_DIR / ".mvn", build_dir / ".mvn")
    shutil.copytree(BACK_DIR / "src", build_dir / "src")

    wrapper = [str(build_dir / "mvnw.cmd")] if os.name == "nt" else ["sh", "mvnw"]
    local_maven = LOCAL_RUNTIME / "m2"
    if "MAVEN_USER_HOME" not in build_env and (local_maven / "repository").is_dir():
        build_env["MAVEN_USER_HOME"] = str(local_maven)
        wrapper.append(f"-Dmaven.repo.local={local_maven / 'repository'}")
    subprocess.run([*wrapper, "-q", "-DskipTests", "package"], cwd=build_dir, check=True, env=build_env)
    jars = [p for p in (build_dir / "target").glob("umm-oa-back-*.jar") if not p.name.endswith(".original")]
    if not jars:
        workspace.cleanup()
        raise RuntimeError("Backend build artifact is missing")
    return max(jars, key=lambda p: p.stat().st_mtime), workspace


def keychain_password() -> str | None:
    if sys.platform != "darwin":
        return None
    try:
        result = subprocess.run(
            ["/usr/bin/security", "find-generic-password", "-a", USER,
             "-s", f"local.ummoa.deploy.ssh.{HOST}:{PORT}", "-w"],
            capture_output=True, timeout=15,
        )
    except (OSError, subprocess.TimeoutExpired):
        return None
    if result.returncode != 0:
        return None
    return result.stdout.removesuffix(b"\n").decode("utf-8") or None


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
    except paramiko.SSHException as error:
        client.close()
        # Paramiko raises the base SSHException when there is no usable local key.
        no_key = str(error) == "No authentication methods available"
        if password or not (no_key or isinstance(error, paramiko.AuthenticationException)):
            raise
        options.pop("key_filename", None)
        options.update(allow_agent=False, look_for_keys=False)
        saved = keychain_password()
        if saved:
            # Discard any host keys automatically accepted during the key-only attempt.
            client = paramiko.SSHClient()
            client.load_system_host_keys()
            client.set_missing_host_key_policy(paramiko.RejectPolicy())
            try:
                client.connect(**options, password=saved)
            except paramiko.AuthenticationException:
                client.close()
                saved = None
        if not saved:
            client.connect(**options, password=getpass.getpass(f"SSH password for {USER}@{HOST}: "))
    client.get_transport().set_keepalive(20)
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


def build_mobile(platform: str) -> None:
    subprocess.run([shutil.which("node") or "node", str(PROJECT_DIR / "tools/build-mobile.cjs"), platform], cwd=PROJECT_DIR, check=True)


def deploy_h5(client: paramiko.SSHClient | None = None) -> None:
    """Publish /mobile/ with an independent backup and rollback."""
    release = time.strftime("%Y%m%d%H%M%S")
    remote_archive = f"/tmp/umm-oa-h5-{release}.tgz"
    with (closing(connect()) if client is None else nullcontext(client)) as client:
        with tempfile.TemporaryDirectory(prefix="umm-oa-h5-") as temp:
            bundle = pathlib.Path(temp) / "h5.tgz"
            with tarfile.open(bundle, "w:gz") as archive:
                archive.add(PROJECT_DIR / "mobile/dist/build/h5", arcname="h5")
            with client.open_sftp() as sftp:
                sftp.put(str(bundle), remote_archive)
                sftp.put(str(BACK_DIR / "tools/configure_mobile_routes.py"), remote_archive + ".routes.py")
        q = shlex.quote
        script = f"""set -Eeuo pipefail
base={q(REMOTE_BASE)}
release={q(release)}
archive={q(remote_archive)}
exec 9>"$base/.umm-oa-deploy.lock"
flock -w 180 9
live="$base/src/dist/mobile"
next="$base/src/.mobile-new-$release"
old="$base/src/.mobile-previous-$release"
switched=0
rollback_h5() {{
  if [ "$switched" = 1 ]; then
    if [ -d "$live" ]; then mv "$live" "$base/src/.mobile-failed-$release"; fi
    if [ -d "$old" ]; then mv "$old" "$live"; fi
  fi
}}
trap 'code=$?; if [ "$code" != 0 ]; then rollback_h5; fi; exit "$code"' EXIT
mkdir -p "$next" "$base/src/dist" "$base/backups/mobile-h5"
chmod 0750 "$base/backups/mobile-h5"
python3 "$archive.routes.py" --backup-dir "$base/backups/mobile-h5/nginx"
tar -xzf "$archive" -C "$next" --strip-components=1
test -s "$next/index.html"
if [ -d "$live" ]; then
  tar -czf "$base/backups/mobile-h5/h5-$release.tgz" -C "$live" .
  mv "$live" "$old"
fi
switched=1
mv "$next" "$live"
chown -R www:www "$live"
curl -fsS --max-time 30 https://oa.ummtec.com/mobile/ -o /dev/null
switched=0
rm -rf -- "$old"
rm -f -- "$archive"
rm -f -- "$archive.routes.py"
trap - EXIT
echo "H5 $release published: https://oa.ummtec.com/mobile/"
"""
        remote_run(client, "bash -lc " + q(script), timeout=240)


def main() -> None:
    parser = argparse.ArgumentParser(description="Build and deploy UMM OA to production")
    components = parser.add_mutually_exclusive_group()
    components.add_argument("--frontend-only", action="store_true", help="deploy only the frontend")
    components.add_argument("--backend-only", action="store_true", help="deploy only the backend")
    components.add_argument("--h5-only", action="store_true", help="build and deploy only mobile H5")
    components.add_argument("--mp-weixin-only", action="store_true", help="build WeChat locally without server upload")
    parser.add_argument("--with-h5", action="store_true", help="also build and deploy H5")
    parser.add_argument("--with-mp-weixin", action="store_true", help="also build WeChat locally")
    parser.add_argument("--database-target", choices=("dev", "prod"), help="switch the server database before deployment; defaults to the current server database")
    args = parser.parse_args()
    if args.mp_weixin_only:
        if args.database_target or args.with_h5:
            parser.error("--mp-weixin-only does not deploy H5 or change databases")
        build_mobile("mp-weixin")
        return
    if args.h5_only:
        if args.database_target:
            parser.error("--h5-only cannot change databases")
        build_mobile("h5")
        if args.with_mp_weixin:
            build_mobile("mp-weixin")
        deploy_h5()
        return
    full_deployment = not args.frontend_only and not args.backend_only
    include_h5 = full_deployment or args.with_h5
    include_wechat = full_deployment or args.with_mp_weixin
    if full_deployment:
        print("Full release: build and publish Web + backend + H5; build WeChat locally (no WeChat upload).", flush=True)
    if include_wechat:
        build_mobile("mp-weixin")
    if include_h5:
        build_mobile("h5")
    include_frontend = not args.backend_only
    include_backend = not args.frontend_only
    database_target = (args.database_target or "current") if include_backend else None

    jar, build_workspace = build(include_frontend, include_backend)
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
                archive.add(BACK_DIR / "tools" / "backup_mysql_database.py", arcname="tools/backup_mysql_database.py")
                archive.add(BACK_DIR / "tools" / "select_mysql_target.py", arcname="tools/select_mysql_target.py")
                archive.add(BACK_DIR / "tools" / "database_switch_worker.py", arcname="tools/database_switch_worker.py")
                archive.add(BACK_DIR / "deploy" / "oa-umm-start-db-switch", arcname="deploy/oa-umm-start-db-switch")
                archive.add(BACK_DIR / "deploy" / "oa-umm-db-switch.sudoers", arcname="deploy/oa-umm-db-switch.sudoers")
                archive.add(BACK_DIR / "tools" / "project_code_restore_worker.py", arcname="tools/project_code_restore_worker.py")
                archive.add(BACK_DIR / "deploy" / "oa-umm-start-code-restore", arcname="deploy/oa-umm-start-code-restore")
        if build_workspace:
            build_workspace.cleanup()
            build_workspace = None
        client = connect()
        try:
            sftp = client.open_sftp()
            try:
                sftp.get_channel().settimeout(180)
                with archive_path.open("rb") as source, sftp.file(remote_archive, "wb") as destination:
                    destination.set_pipelined(True)
                    shutil.copyfileobj(source, destination, length=1024 * 1024)
            finally:
                sftp.close()

            q = shlex.quote
            script = f"""set -Eeuo pipefail
base={q(REMOTE_BASE)}
exec 9>"$base/.umm-oa-deploy.lock"
flock -w 180 9
release={q(release)}
archive={q(remote_archive)}
stage="/tmp/umm-oa-stage-$release"
backup_root="$base/backups"
backup="$stage/rollback"
legacy_backup_root=/www/server/umm-oa-backups
service=oa-umm-back
deploy_frontend={1 if include_frontend else 0}
deploy_backend={1 if include_backend else 0}
database_target={q(database_target or '')}
live_dist="$base/src/dist"
live_jar="$base/back/{JAR_NAME}"
rollback_done=0
service_stopped=0
env_file=/etc/umm-oa/back.env
if [ -d "$legacy_backup_root" ] && [ ! -e "$backup_root" ]; then mv "$legacy_backup_root" "$backup_root"; fi
mkdir -p "$backup_root"
chown root:root "$backup_root"
chmod 0711 "$backup_root"
mkdir -p "$backup_root/project-code"
chown www:www "$backup_root/project-code"
chmod 0750 "$backup_root/project-code"
if [ "$deploy_backend" = 1 ]; then
  test -s "$env_file"
fi
env_backup="$backup/back.env.previous"
target_env="$backup/back.env.target"
umask 077
mkdir -p "$stage" "$backup" "$base/src" "$base/back"
trap 'rm -f -- "$target_env"; rm -rf -- "$stage"' EXIT
tar -xzf "$archive" -C "$stage"
if [ "$deploy_frontend" = 1 ]; then test -s "$stage/dist/index.html"; fi
if [ "$deploy_backend" = 1 ]; then test -s "$stage/back/{JAR_NAME}"; fi
if [ "$deploy_frontend" = 1 ] && [ -d "$live_dist" ]; then cp -a "$live_dist" "$backup/dist"; fi
if [ "$deploy_backend" = 1 ] && [ -f "$live_jar" ]; then cp -a "$live_jar" "$backup/{JAR_NAME}"; fi
if [ "$deploy_backend" = 1 ]; then
  test -s "$stage/tools/backup_mysql_database.py"
  test -s "$stage/tools/select_mysql_target.py"
  cp -a "$env_file" "$env_backup"
  chmod 600 "$env_backup"
  cp "$env_file" "$target_env"
  python3 "$stage/tools/select_mysql_target.py" --env-file "$target_env" --target "$database_target"
  if grep -q '^PROJECT_CODE_BACKUP_DIR=' "$target_env"; then
    sed -i 's|^PROJECT_CODE_BACKUP_DIR=.*|PROJECT_CODE_BACKUP_DIR=/www/wwwroot/oa.ummtec.com/backups/project-code|' "$target_env"
  else
    printf '%s\\n' 'PROJECT_CODE_BACKUP_DIR=/www/wwwroot/oa.ummtec.com/backups/project-code' >> "$target_env"
  fi
fi
if [ "$deploy_backend" = 1 ]; then
  test -s "$stage/deploy/oa-umm-start-db-switch"
  test -s "$stage/deploy/oa-umm-db-switch.sudoers"
  test -s "$stage/tools/database_switch_worker.py"
  test -s "$stage/tools/project_code_restore_worker.py"
  test -s "$stage/deploy/oa-umm-start-code-restore"
  mkdir -p /usr/local/libexec/umm-oa
  install -m 0755 "$stage/tools/backup_mysql_database.py" /usr/local/libexec/umm-oa/backup_mysql_database.py
  install -m 0755 "$stage/tools/select_mysql_target.py" /usr/local/libexec/umm-oa/select_mysql_target.py
  install -m 0755 "$stage/tools/database_switch_worker.py" /usr/local/libexec/umm-oa/database_switch_worker.py
  install -m 0755 "$stage/tools/project_code_restore_worker.py" /usr/local/libexec/umm-oa/project_code_restore_worker.py
  tr -d '\\r' < "$stage/deploy/oa-umm-start-db-switch" > /usr/local/sbin/oa-umm-start-db-switch
  chown root:root /usr/local/sbin/oa-umm-start-db-switch
  chmod 0755 /usr/local/sbin/oa-umm-start-db-switch
  tr -d '\\r' < "$stage/deploy/oa-umm-start-code-restore" > /usr/local/sbin/oa-umm-start-code-restore
  chown root:root /usr/local/sbin/oa-umm-start-code-restore
  chmod 0755 /usr/local/sbin/oa-umm-start-code-restore
  tr -d '\\r' < "$stage/deploy/oa-umm-db-switch.sudoers" > /etc/sudoers.d/oa-umm-db-switch.tmp
  chown root:root /etc/sudoers.d/oa-umm-db-switch.tmp
  chmod 0440 /etc/sudoers.d/oa-umm-db-switch.tmp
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
trap 'rc=$?; if [ "$rc" != 0 ]; then rollback; fi; rm -rf -- "$stage"' EXIT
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
  if [ -d "$live_dist/mobile" ] && [ ! -e "$base/src/.dist-new/mobile" ]; then cp -a "$live_dist/mobile" "$base/src/.dist-new/mobile"; fi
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
trap - EXIT
echo "Release $release is healthy. Temporary rollback files were removed."
"""
            remote_run(client, "bash -lc " + q(script), timeout=180)
            if include_backend:
                remote_run(client, "systemctl show oa-umm-back -p ActiveState -p SubState; curl -fk -sS --max-time 20 -o /dev/null -w 'public_api_http=%{http_code}\\n' https://oa.ummtec.com/api-qs/captchaImage", timeout=45)
            if include_frontend:
                remote_run(client, "curl -fk -sS --max-time 20 -o /dev/null -w 'frontend_http=%{http_code}\\n' https://oa.ummtec.com/", timeout=45)
            if include_h5:
                deploy_h5(client)
        finally:
            client.close()


if __name__ == "__main__":
    main()
