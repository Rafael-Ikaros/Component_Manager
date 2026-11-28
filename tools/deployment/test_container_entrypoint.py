import json
import os
import subprocess
import unittest


APP_IMAGE = os.getenv("COMPONENT_VAULT_API_TEST_IMAGE", "component-vault-server:ci")
LEGACY_WEB_IMAGE = os.getenv("COMPONENT_VAULT_LEGACY_WEB_TEST_IMAGE", "component-vault-management:ci")


class ContainerEntrypointTest(unittest.TestCase):
    def run_once(self, image, command):
        container = subprocess.check_output(
            ["docker", "create", "--pull=never", image, *command], text=True, timeout=30,
        ).strip()
        self.addCleanup(subprocess.run, ["docker", "rm", "--force", container],
                        stdout=subprocess.DEVNULL, check=True, timeout=30)
        return subprocess.run(["docker", "start", "--attach", container],
                              stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                              text=True, timeout=30)

    def test_app_image_is_single_container_default_and_exposes_both_ports(self):
        app, legacy_web = json.loads(subprocess.check_output(
            ["docker", "image", "inspect", APP_IMAGE, LEGACY_WEB_IMAGE], text=True, timeout=30,
        ))
        self.assertEqual(app["RootFS"]["Layers"], legacy_web["RootFS"]["Layers"])
        config = app["Config"]
        self.assertEqual(config["Entrypoint"], ["/usr/local/bin/componentvault-entrypoint"])
        self.assertEqual(config["Cmd"], ["all"])
        self.assertEqual(set(config["ExposedPorts"]), {"80/tcp", "8787/tcp"})
        self.assertEqual(config["Labels"]["io.componentvault.image-layout"], "single")
        self.assertNotEqual(legacy_web["Config"]["Labels"].get("io.componentvault.image-layout"), "single")
        self.assertEqual(legacy_web["Config"]["Cmd"], ["web"])

    def test_explicit_service_roles_remain_available_for_compatibility(self):
        for command, expected in (
            (["uvicorn", "--version"], "Running uvicorn"),
            (["nginx", "-v"], "nginx version:"),
            (["api", "--version"], "Running uvicorn"),
            (["web", "-v"], "nginx version:"),
            (["updater", "--version"], "Running uvicorn"),
        ):
            with self.subTest(command=command):
                result = self.run_once(APP_IMAGE, command)
                self.assertEqual(result.returncode, 0, result.stdout)
                self.assertIn(expected, result.stdout)

    def test_help_and_unknown_role_do_not_start_a_service(self):
        help_result = self.run_once(APP_IMAGE, ["--help"])
        self.assertEqual(help_result.returncode, 0, help_result.stdout)
        self.assertIn("all|api|web|updater", help_result.stdout)
        invalid = self.run_once(APP_IMAGE, ["not-a-role"])
        self.assertNotEqual(invalid.returncode, 0, invalid.stdout)
        self.assertIn("Unknown container role: not-a-role", invalid.stdout)
        self.assertIn("--help", invalid.stdout)


if __name__ == "__main__":
    unittest.main()
