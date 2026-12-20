import importlib.util
import pathlib
import sys
import tempfile
import unittest
from unittest.mock import patch, MagicMock

spec = importlib.util.spec_from_file_location("deploy_mobile_test_subject", pathlib.Path(__file__).with_name("deploy_production.py"))
deploy = importlib.util.module_from_spec(spec)
spec.loader.exec_module(deploy)
route_spec = importlib.util.spec_from_file_location("mobile_routes_test_subject", pathlib.Path(__file__).with_name("configure_mobile_routes.py"))
routes = importlib.util.module_from_spec(route_spec)
route_spec.loader.exec_module(routes)


class MobileDeploymentTest(unittest.TestCase):
    def test_default_deployment_builds_all_four_targets_and_uploads_only_web_backend_and_h5(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = pathlib.Path(temporary)
            dist = root / 'dist'
            dist.mkdir()
            (dist / 'index.html').write_text('web', encoding='utf-8')
            jar = root / 'test.jar'
            jar.write_bytes(b'jar')
            client = MagicMock()
            with patch.object(sys,'argv',['deploy']), patch.object(deploy,'DIST_DIR',dist), patch.object(deploy,'build_mobile') as mobile, patch.object(deploy,'build',return_value=(jar,None)) as build, patch.object(deploy,'connect',return_value=client), patch.object(deploy,'remote_run') as remote, patch.object(deploy,'deploy_h5') as h5:
                deploy.main()
                self.assertEqual([call.args[0] for call in mobile.call_args_list],['mp-weixin','h5'])
                build.assert_called_once_with(True,True)
                h5.assert_called_once_with()
                script=remote.call_args_list[0].args[1]
                self.assertIn('deploy_frontend=1',script)
                self.assertIn('deploy_backend=1',script)
                self.assertNotIn('mp-weixin',script)

    def test_proxy_alias_preserves_the_existing_backend_port_headers_and_other_routes(self):
        original = "server { server_name oa.ummtec.com; location ^~ /api-qs/ { proxy_pass http://127.0.0.1:18080/; proxy_set_header Host $host; } location / { try_files $uri /index.html; } }"
        result = routes.with_mobile_alias(original)
        self.assertIn("location ^~ /back/ { proxy_pass http://127.0.0.1:18080/;", result)
        self.assertIn("location ^~ /api-qs/ { proxy_pass http://127.0.0.1:18080/;", result)
        self.assertIn("location / { try_files $uri /index.html; }", result)
        self.assertEqual(result, routes.with_mobile_alias(result))

    def test_unknown_nginx_layout_is_not_rewritten(self):
        with self.assertRaises(RuntimeError):
            routes.with_mobile_alias("server { location / { try_files $uri /index.html; } }")

    def test_nginx_validation_failure_restores_the_original_configuration(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = pathlib.Path(temporary)
            file = root / "oa.ummtec.com.conf"
            original = "server { server_name oa.ummtec.com; location ^~ /api-qs/ { proxy_pass http://127.0.0.1:18080/; } }"
            file.write_text(original, encoding="utf-8")
            failure = RuntimeError("nginx validation failed")
            with patch.object(sys, "argv", ["routes", "--config", str(file), "--backup-dir", str(root / "backup")]), patch.object(routes.shutil, "which", return_value="nginx"), patch.object(routes.subprocess, "run", side_effect=[failure, None]):
                with self.assertRaises(RuntimeError):
                    routes.main()
            self.assertEqual(file.read_text(encoding="utf-8"), original)

    def test_wechat_only_never_connects_to_a_server_or_builds_web_backend(self):
        with patch.object(sys, "argv", ["deploy", "--mp-weixin-only"]), patch.object(deploy, "build_mobile") as mobile, patch.object(deploy, "connect") as connect, patch.object(deploy, "build") as regular:
            deploy.main()
            mobile.assert_called_once_with("mp-weixin")
            connect.assert_not_called()
            regular.assert_not_called()

    def test_h5_only_uses_its_own_publisher(self):
        with patch.object(sys, "argv", ["deploy", "--h5-only"]), patch.object(deploy, "build_mobile") as mobile, patch.object(deploy, "deploy_h5") as publish, patch.object(deploy, "build") as regular:
            deploy.main()
            mobile.assert_called_once_with("h5")
            publish.assert_called_once_with()
            regular.assert_not_called()

    def test_mobile_only_cannot_change_database(self):
        for option in ("--h5-only", "--mp-weixin-only"):
            with patch.object(sys, "argv", ["deploy", option, "--database-target", "prod"]), patch.object(deploy, "build_mobile") as mobile, patch.object(deploy, "connect") as connect:
                with self.assertRaises(SystemExit) as failure:
                    deploy.main()
                self.assertEqual(failure.exception.code, 2)
                mobile.assert_not_called()
                connect.assert_not_called()

    def test_h5_archive_contains_only_mobile_and_remote_publisher_leaves_backend_alone(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = pathlib.Path(temporary)
            output = root / "mobile/dist/build/h5"
            output.mkdir(parents=True)
            (output / "index.html").write_text("mobile", encoding="utf-8")
            client = MagicMock()
            with patch.object(deploy, "PROJECT_DIR", root), patch.object(deploy, "connect", return_value=client), patch.object(deploy, "remote_run") as run:
                deploy.deploy_h5()
                script = run.call_args.args[1]
                self.assertIn("/src/dist/mobile", script)
                self.assertIn("/backups/mobile-h5", script)
                self.assertNotIn("systemctl", script)
                self.assertNotIn("select_mysql_target", script)
                client.close.assert_called_once()


if __name__ == "__main__":
    unittest.main()
