import pathlib
import tempfile
import unittest

from select_mysql_target import select_target


class SelectMysqlTargetTest(unittest.TestCase):
    def test_selects_target_from_server_config_without_local_credentials(self):
        with tempfile.TemporaryDirectory() as directory:
            env_file = pathlib.Path(directory) / "back.env"
            env_file.write_text(
                "DB_URL=jdbc:mysql://db.example:3307/umm_oa_prod?useUnicode=true&serverTimezone=Asia/Shanghai\n"
                "DB_USERNAME=server_user\nDB_PASSWORD=server_secret\n",
                encoding="utf-8",
            )

            select_target(env_file, "dev")

            content = env_file.read_text(encoding="utf-8")
            self.assertIn("DB_URL=jdbc:mysql://db.example:3307/umm_oa_dev?useUnicode=true&serverTimezone=Asia/Shanghai", content)
            self.assertIn("DB_USERNAME=server_user", content)
            self.assertIn("DB_PASSWORD=server_secret", content)
            self.assertIn("DB_TARGET=dev", content)
            self.assertIn("APP_DATABASE_MIGRATIONS_ENABLED=true", content)

    def test_rejects_non_mysql_server_config(self):
        with tempfile.TemporaryDirectory() as directory:
            env_file = pathlib.Path(directory) / "back.env"
            env_file.write_text("DB_URL=jdbc:h2:file:/data/umm_oa\n", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "valid MySQL JDBC URL"):
                select_target(env_file, "prod")

    def test_current_target_keeps_database_but_enables_migrations(self):
        with tempfile.TemporaryDirectory() as directory:
            env_file = pathlib.Path(directory) / "back.env"
            original = "DB_URL=jdbc:mysql://db.example:3307/umm_oa_prod?useSSL=false\nDB_USERNAME=svc\nDB_PASSWORD=secret\n"
            env_file.write_text(original, encoding="utf-8")

            select_target(env_file, "current")

            content = env_file.read_text(encoding="utf-8")
            self.assertIn("DB_URL=jdbc:mysql://db.example:3307/umm_oa_prod?useSSL=false", content)
            self.assertIn("DB_TARGET=prod", content)
            self.assertIn("APP_DATABASE_MIGRATIONS_ENABLED=true", content)


if __name__ == "__main__":
    unittest.main()
