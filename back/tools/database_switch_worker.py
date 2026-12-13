import fcntl
import os
import pathlib
import pwd
import re
import shutil
import subprocess
import sys
import tempfile
import time
from datetime import datetime
import grp


BASE_DIR = pathlib.Path("/www/wwwroot/oa.ummtec.com/back")
LIBEXEC_DIR = pathlib.Path("/usr/local/libexec/umm-oa")
ENV_FILE = pathlib.Path("/etc/umm-oa/back.env")
BACKUP_DIR = BASE_DIR / "data" / "database-backups"
LOCK_FILE = pathlib.Path("/run/lock/oa-umm-db-switch.lock")
SERVICE = "oa-umm-back"
JDBC_URL = re.compile(r"^jdbc:mysql://([^/:?]+)(?::([0-9]+))?/([^?;]+)(.*)$", re.IGNORECASE)
ALLOWED_DATABASES = {"umm_oa_dev", "umm_oa_prod"}


def read_env(path):
    values = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            key, value = line.split("=", 1)
            values[key.strip()] = value.strip().strip('"').strip("'")
    return values


def next_backup_path(database_name):
    BACKUP_DIR.mkdir(parents=True, exist_ok=True)
    www = pwd.getpwnam("www")
    os.chown(str(BACKUP_DIR), www.pw_uid, grp.getgrnam("www").gr_gid)
    os.chmod(str(BACKUP_DIR), 0o750)
    stamp = datetime.now().strftime("%Y%m%d-%H%M")
    for suffix in range(100):
        tail = "" if suffix == 0 else "-{:02d}".format(suffix)
        candidate = BACKUP_DIR / ("{}-{}{}.sql.gz".format(database_name, stamp, tail))
        if not candidate.exists():
            return candidate
    raise RuntimeError("Too many database backups were created this minute")


def create_backup(environment_file):
    values = read_env(environment_file)
    match = JDBC_URL.match(values.get("DB_URL", ""))
    if not match or match.group(3) not in ALLOWED_DATABASES:
        raise RuntimeError("Backup database is outside the allowed database list")
    output = next_backup_path(match.group(3))
    command = [
        "/usr/bin/python3", str(LIBEXEC_DIR / "backup_mysql_database.py"),
        "--env-file", str(environment_file), "--output", str(output),
    ]
    subprocess.run(command, check=True, timeout=900)
    os.chown(str(output), pwd.getpwnam("www").pw_uid, grp.getgrnam("www").gr_gid)
    os.chmod(str(output), 0o640)
    return output.name


def make_target_config(values, url_match, target):
    settings = {
        "DB_TARGET": "dev" if target == "umm_oa_dev" else "prod",
        "DB_HOST": url_match.group(1),
        "DB_PORT": url_match.group(2) or "3306",
        "DB_USERNAME": values.get("DB_USERNAME", ""),
        "DB_PASSWORD": values.get("DB_PASSWORD", ""),
    }
    fd, path = tempfile.mkstemp(prefix=".db-switch-config-", dir="/run")
    os.fchmod(fd, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as stream:
        for key, value in settings.items():
            stream.write("{}={}\n".format(key, value))
    return pathlib.Path(path)


def verify_target(target):
    for _ in range(45):
        active = subprocess.run(["/bin/systemctl", "is-active", "--quiet", SERVICE]).returncode == 0
        healthy = subprocess.run(
            ["/usr/bin/curl", "-fsS", "--max-time", "3", "http://127.0.0.1:18080/captchaImage"],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0
        if active and healthy:
            result = subprocess.run([
                "/usr/bin/mysql", "--defaults-extra-file=/run/umm-oa-db-switch.cnf", target, "-NBe",
                "SELECT COUNT(*) FROM sys_schema_migration",
            ], stdout=subprocess.PIPE, stderr=subprocess.PIPE, universal_newlines=True)
            if result.returncode == 0:
                try:
                    if int(result.stdout.strip()) > 0:
                        return
                except ValueError:
                    pass
        time.sleep(2)
    raise RuntimeError("Database switch health or migration verification failed")


def switch(target):
    if target not in ALLOWED_DATABASES:
        raise RuntimeError("Target database is not allowed")
    LOCK_FILE.parent.mkdir(parents=True, exist_ok=True)
    with open(LOCK_FILE, "w") as lock:
        fcntl.flock(lock.fileno(), fcntl.LOCK_EX)
        values = read_env(ENV_FILE)
        match = JDBC_URL.match(values.get("DB_URL", ""))
        if not match or match.group(3) not in ALLOWED_DATABASES:
            raise RuntimeError("Current database is outside the allowed database list")
        current = match.group(3)
        if current == target:
            print("Requested database is already active")
            return

        previous_handle = tempfile.NamedTemporaryFile(prefix="back.env.previous-", dir="/etc/umm-oa", delete=False)
        previous = pathlib.Path(previous_handle.name)
        previous_handle.close()
        target_handle = tempfile.NamedTemporaryFile(prefix="back.env.target-", dir="/etc/umm-oa", delete=False)
        target_env = pathlib.Path(target_handle.name)
        target_handle.close()
        defaults = pathlib.Path("/run/umm-oa-db-switch.cnf")
        target_config = None
        stopped = False
        try:
            shutil.copy2(str(ENV_FILE), str(previous))
            os.chmod(str(previous), 0o600)
            create_backup(ENV_FILE)
            target_config = make_target_config(values, match, target)
            shutil.copy2(str(ENV_FILE), str(target_env))
            subprocess.run([
                "/usr/bin/python3", str(LIBEXEC_DIR / "select_mysql_target.py"),
                "--env-file", str(target_env), "--config-file", str(target_config),
                "--target", "dev" if target == "umm_oa_dev" else "prod",
            ], check=True, timeout=15)
            create_backup(target_env)
            with open(defaults, "w") as stream:
                stream.write("[client]\nhost=\"{}\"\nport={}\nuser=\"{}\"\npassword=\"{}\"\n".format(
                    match.group(1), match.group(2) or "3306", values.get("DB_USERNAME", ""),
                    values.get("DB_PASSWORD", "").replace("\\", "\\\\").replace('"', '\\"')))
            os.chmod(str(defaults), 0o600)

            subprocess.run(["/bin/systemctl", "stop", SERVICE], check=True, timeout=45)
            stopped = True
            original_stat = ENV_FILE.stat()
            os.chmod(str(target_env), original_stat.st_mode & 0o777)
            os.chown(str(target_env), original_stat.st_uid, original_stat.st_gid)
            os.replace(str(target_env), str(ENV_FILE))
            subprocess.run(["/bin/systemctl", "start", SERVICE], check=True, timeout=30)
            verify_target(target)
            stopped = False
            print("Database switch completed: {} -> {}".format(current, target))
        except Exception:
            if stopped:
                subprocess.run(["/bin/systemctl", "stop", SERVICE], check=False, timeout=45)
                shutil.copy2(str(previous), str(ENV_FILE))
                subprocess.run(["/bin/systemctl", "start", SERVICE], check=False, timeout=45)
            raise
        finally:
            for path in (previous, target_env, defaults, target_config):
                if path is not None:
                    try:
                        path.unlink()
                    except FileNotFoundError:
                        pass


def main():
    if len(sys.argv) != 2:
        raise SystemExit("Usage: database_switch_worker.py dev|prod")
    switch("umm_oa_dev" if sys.argv[1] == "dev" else "umm_oa_prod" if sys.argv[1] == "prod" else "")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print("Database switch failed: {}".format(error), file=sys.stderr)
        raise SystemExit(1)
