import argparse
import gzip
import os
import pathlib
import re
import shutil
import subprocess
import tempfile


JDBC_MYSQL_URL = re.compile(r"^jdbc:mysql://([^/:?]+)(?::([0-9]+))?/([^?;]+)", re.IGNORECASE)


def read_environment(path):
    values = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        value = value.strip()
        if len(value) >= 2 and value[0] == value[-1] and value[0] in {"'", '"'}:
            value = value[1:-1]
        values[key.strip()] = value
    return values


def option_value(value: str) -> str:
    return '"' + value.replace("\\", "\\\\").replace('"', '\\"').replace("\n", "") + '"'


def backup(environment_file: pathlib.Path, output_file: pathlib.Path) -> None:
    environment = read_environment(environment_file)
    match = JDBC_MYSQL_URL.match(environment.get("DB_URL", ""))
    if not match:
        raise RuntimeError("Production DB_URL is not a MySQL connection")
    host, port, database = match.groups()
    username = environment.get("DB_USERNAME", "")
    password = environment.get("DB_PASSWORD", "")
    if not username:
        raise RuntimeError("DB_USERNAME is missing from the production environment file")

    output_file.parent.mkdir(parents=True, exist_ok=True)
    output_file = output_file.resolve()
    with tempfile.NamedTemporaryFile("w", encoding="utf-8", delete=False) as options:
        os.chmod(options.name, 0o600)
        options.write("[client]\n")
        options.write(f"host={option_value(host)}\n")
        options.write(f"port={port or '3306'}\n")
        options.write(f"user={option_value(username)}\n")
        options.write(f"password={option_value(password)}\n")
        options.write("default-character-set=utf8mb4\n")
        option_path = pathlib.Path(options.name)

    try:
        command = [
            "mysqldump", f"--defaults-extra-file={option_path}", "--single-transaction", "--quick",
            "--hex-blob", "--routines", "--events", "--triggers", "--no-tablespaces", "--databases", database,
        ]
        with tempfile.TemporaryFile() as error_output:
            process = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=error_output)
            try:
                with gzip.open(output_file, "wb", compresslevel=6) as compressed:
                    if process.stdout is None:
                        raise RuntimeError("mysqldump did not provide an output stream")
                    shutil.copyfileobj(process.stdout, compressed, length=1024 * 1024)
                result = process.wait()
                error_output.seek(0)
                error = error_output.read().decode("utf-8", errors="replace")
                if result != 0:
                    raise RuntimeError("mysqldump failed: " + error.strip())
                if not output_file.is_file() or output_file.stat().st_size == 0:
                    raise RuntimeError("mysqldump created an empty database backup")
                os.chmod(output_file, 0o600)
                print(f"Database backup created: {output_file} ({output_file.stat().st_size} bytes)")
            except Exception:
                process.kill()
                process.wait()
                try:
                    output_file.unlink()
                except FileNotFoundError:
                    pass
                raise
    finally:
        try:
            option_path.unlink()
        except FileNotFoundError:
            pass


def main() -> None:
    parser = argparse.ArgumentParser(description="Create a compressed MySQL logical backup")
    parser.add_argument("--env-file", required=True, type=pathlib.Path)
    parser.add_argument("--output", required=True, type=pathlib.Path)
    arguments = parser.parse_args()
    backup(arguments.env_file, arguments.output)


if __name__ == "__main__":
    main()
