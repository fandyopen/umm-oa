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
                h5.assert_called_once_with(client)
                client.close.assert_called_once_with()
                script=remote.call_args_list[0].args[1]
                self.assertIn('deploy_frontend=1',script)
                self.assertIn('deploy_backend=1',script)
                self.assertNotIn('mp-weixin',script)

    def test_missing_or_rejected_key_prompts_once_and_retries_only_with_password(self):
        for error in (deploy.paramiko.SSHException("No authentication methods available"),
                      deploy.paramiko.AuthenticationException("Authentication failed")):
            with self.subTest(error=error), patch.dict(deploy.os.environ, {"UMM_OA_SSH_PASSWORD": ""}), \
                    patch.object(deploy.paramiko, "SSHClient") as factory, \
                    patch.object(deploy, "keychain_password", return_value=None), \
                    patch.object(deploy.getpass, "getpass", return_value="test-value") as prompt:
                client = factory.return_value
                client.connect.side_effect = [error, None]
                self.assertIs(deploy.connect(), client)
                prompt.assert_called_once()
                self.assertEqual(client.connect.call_count, 2)
                retry = client.connect.call_args.kwargs
                self.assertEqual(retry["password"], "test-value")
                self.assertFalse(retry["allow_agent"])
                self.assertFalse(retry["look_for_keys"])
                self.assertNotIn("key_filename", retry)

    def test_keychain_lookup_is_scoped_to_the_deployment_destination(self):
        with patch.object(deploy.sys, "platform", "darwin"), patch.object(deploy.subprocess, "run") as run, \
                patch.object(deploy, "HOST", "example.org"), patch.object(deploy, "PORT", 2222), \
                patch.object(deploy, "USER", "deploy"):
            run.return_value = MagicMock(returncode=0, stdout=b"test-value \n")
            self.assertEqual(deploy.keychain_password(), "test-value ")
            self.assertEqual(run.call_args.args[0], [
                "/usr/bin/security", "find-generic-password", "-a", "deploy",
                "-s", "local.ummoa.deploy.ssh.example.org:2222", "-w",
            ])
            run.return_value.returncode = 44
            self.assertIsNone(deploy.keychain_password())

    def test_keychain_retry_requires_a_known_host_and_prompts_only_if_rejected(self):
        for rejected in (False, True):
            initial, retry = MagicMock(), MagicMock()
            initial.connect.side_effect = deploy.paramiko.SSHException("No authentication methods available")
            if rejected:
                retry.connect.side_effect = [deploy.paramiko.AuthenticationException("Rejected"), None]
            with self.subTest(rejected=rejected), patch.dict(deploy.os.environ, {"UMM_OA_SSH_PASSWORD": ""}), \
                    patch.object(deploy.paramiko, "SSHClient", side_effect=[initial, retry]), \
                    patch.object(deploy, "keychain_password", return_value="saved-value"), \
                    patch.object(deploy.getpass, "getpass", return_value="manual-value") as prompt:
                self.assertIs(deploy.connect(), retry)
                retry.load_system_host_keys.assert_called_once()
                self.assertIsInstance(retry.set_missing_host_key_policy.call_args.args[0], deploy.paramiko.RejectPolicy)
                self.assertEqual(retry.connect.call_args_list[0].kwargs["password"], "saved-value")
                self.assertEqual(prompt.call_count, int(rejected))
                self.assertEqual(retry.connect.call_args.kwargs["password"], "manual-value" if rejected else "saved-value")

    def test_transport_errors_do_not_trigger_password_prompt(self):
        with patch.object(deploy.paramiko, "SSHClient") as factory, patch.object(deploy.getpass, "getpass") as prompt:
            factory.return_value.connect.side_effect = deploy.paramiko.SSHException("Host key mismatch")
            with self.assertRaisesRegex(deploy.paramiko.SSHException, "Host key mismatch"):
                deploy.connect()
            prompt.assert_not_called()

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
