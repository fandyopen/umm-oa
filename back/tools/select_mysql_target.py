import argparse
import os
import pathlib
import re
import tempfile


JDBC_URL = re.compile(r"^(jdbc:mysql://[^/:?]+(?::[0-9]+)?/)([^?;]+)(.*)$", re.IGNORECASE)
MYSQL_SERVER = re.compile(r"^jdbc:mysql://([^/:?]+)(?::([0-9]+))?/", re.IGNORECASE)


def read_environment(path):
    settings = {}
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            key, value = line.split("=", 1)
            settings[key.strip()] = value.strip()
    return settings


def select_target(environment_file, target, config_file=None):
    if target not in {"current", "dev", "prod"}:
        raise ValueError("DB_TARGET must be dev or prod")
    environment = read_environment(environment_file)
    current_url = JDBC_URL.match(environment.get("DB_URL", ""))
    if not current_url:
        raise ValueError("Server DB_URL is not a valid MySQL JDBC URL")
    if target == "current":
        current_database = current_url.group(2)
        if current_database not in {"umm_oa_dev", "umm_oa_prod"}:
            raise ValueError("Current server database is outside the allowed database list")
        target = "dev" if current_database == "umm_oa_dev" else "prod"
    if config_file:
        settings = read_environment(config_file)
        for required in ("DB_HOST", "DB_PORT", "DB_USERNAME", "DB_PASSWORD"):
            if required not in settings:
                raise ValueError("Missing " + required + " from the database configuration")
        host = settings["DB_HOST"]
        port = int(settings["DB_PORT"])
        username = settings["DB_USERNAME"]
        password = settings["DB_PASSWORD"]
    else:
        server = MYSQL_SERVER.match(environment.get("DB_URL", ""))
        if not server:
            raise ValueError("Server DB_URL is not a valid MySQL JDBC URL")
        host = server.group(1)
        port = int(server.group(2) or "3306")
        username = environment.get("DB_USERNAME", "")
        password = environment.get("DB_PASSWORD", "")
        if not username:
            raise ValueError("DB_USERNAME is missing from the server environment file")
    if port < 1 or port > 65535:
        raise ValueError("DB_PORT must be between 1 and 65535")
    database = "umm_oa_dev" if target == "dev" else "umm_oa_prod"
    original = environment_file.read_text(encoding="utf-8")
    lines = original.splitlines(keepends=True)
    url_updated = False
    target_updated = False
    updated = []
    for line in lines:
        ending = "\r\n" if line.endswith("\r\n") else "\n" if line.endswith("\n") else ""
        content = line[:-len(ending)] if ending else line
        if content.startswith("DB_URL="):
            match = JDBC_URL.match(content[len("DB_URL="):])
            if not match:
                raise ValueError("Server DB_URL is not a valid MySQL JDBC URL")
            suffix = match.group(3)
            content = "DB_URL=jdbc:mysql://{}:{}/{}{}".format(host, port, database, suffix)
            url_updated = True
        elif content.startswith("DB_USERNAME="):
            content = "DB_USERNAME=" + username
        elif content.startswith("DB_PASSWORD="):
            content = "DB_PASSWORD=" + password
        elif content.startswith("DB_TARGET="):
            content = "DB_TARGET=" + target
            target_updated = True
        elif content.startswith("APP_DATABASE_MIGRATIONS_ENABLED="):
            content = "APP_DATABASE_MIGRATIONS_ENABLED=true"
        updated.append(content + ending)

    if not url_updated:
        raise ValueError("DB_URL is missing from the server environment file")
    if updated and not updated[-1].endswith("\n"):
        updated[-1] += "\n"
    if not target_updated:
        updated.append("DB_TARGET=" + target + "\n")
    if not any(line.startswith("APP_DATABASE_MIGRATIONS_ENABLED=") for line in updated):
        updated.append("APP_DATABASE_MIGRATIONS_ENABLED=true\n")

    mode = environment_file.stat().st_mode & 0o777
    with tempfile.NamedTemporaryFile("w", encoding="utf-8", dir=environment_file.parent, delete=False) as stream:
        temporary = pathlib.Path(stream.name)
        stream.writelines(updated)
    os.chmod(temporary, mode)
    os.replace(temporary, environment_file)
    print("Production database target configured: {}".format(database))


def main() -> None:
    parser = argparse.ArgumentParser(description="Select the MySQL database used by the deployed backend")
    parser.add_argument("--env-file", required=True, type=pathlib.Path)
    parser.add_argument("--config-file", type=pathlib.Path, help=argparse.SUPPRESS)
    parser.add_argument("--target", required=True, choices=("current", "dev", "prod"))
    args = parser.parse_args()
    select_target(args.env_file, args.target, args.config_file)


if __name__ == "__main__":
    main()
