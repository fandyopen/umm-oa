import argparse
import os
import pathlib
import re
import tempfile


JDBC_URL = re.compile(r"^(jdbc:mysql://[^/:?]+(?::[0-9]+)?/)([^?;]+)(.*)$", re.IGNORECASE)


def read_database_config(path):
    settings = {}
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            key, value = line.split("=", 1)
            settings[key.strip()] = value.strip()
    for required in ("DB_HOST", "DB_PORT", "DB_USERNAME", "DB_PASSWORD"):
        if required not in settings:
            raise ValueError("Missing " + required + " from the local database configuration")
    return settings


def select_target(environment_file, config_file, target):
    if target not in {"dev", "prod"}:
        raise ValueError("DB_TARGET must be dev or prod")
    settings = read_database_config(config_file)
    port = int(settings["DB_PORT"])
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
            content = "DB_URL=jdbc:mysql://{}:{}/{}{}".format(settings["DB_HOST"], port, database, suffix)
            url_updated = True
        elif content.startswith("DB_USERNAME="):
            content = "DB_USERNAME=" + settings["DB_USERNAME"]
        elif content.startswith("DB_PASSWORD="):
            content = "DB_PASSWORD=" + settings["DB_PASSWORD"]
        elif content.startswith("DB_TARGET="):
            content = "DB_TARGET=" + target
            target_updated = True
        elif content.startswith("APP_DATABASE_MIGRATIONS_ENABLED="):
            content = "APP_DATABASE_MIGRATIONS_ENABLED=true"
        updated.append(content + ending)

    if not url_updated:
        raise ValueError("DB_URL is missing from the server environment file")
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
    parser.add_argument("--config-file", required=True, type=pathlib.Path)
    parser.add_argument("--target", required=True, choices=("dev", "prod"))
    args = parser.parse_args()
    select_target(args.env_file, args.config_file, args.target)


if __name__ == "__main__":
    main()
