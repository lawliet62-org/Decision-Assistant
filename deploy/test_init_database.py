"""실제 GCP 호출 없이 DB 초기화의 비밀값 전달 경계를 검증한다."""
import base64
import importlib.util
import os
from pathlib import Path
import subprocess
import sys
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("database_init", Path(__file__).with_name("init-database.py"))
database_init = importlib.util.module_from_spec(spec)
spec.loader.exec_module(database_init)


class DatabaseInitTest(unittest.TestCase):
    def test_only_explicit_local_mode_uses_disposable_password(self):
        with patch.dict(os.environ, {"DB_BOOTSTRAP_MODE": "local-smoke"}, clear=True):
            self.assertEqual(database_init.password(), "decision_assistant")
        with patch.dict(os.environ, {}, clear=True):
            with self.assertRaises(ValueError):
                database_init.password()

    def test_numeric_version_and_fixed_project_path_are_validated_before_network(self):
        with patch.dict(os.environ, {"DB_BOOTSTRAP_MODE": "gcp", "PROD_PROJECT_ID": "example-prod", "DB_SECRET_VERSION": "latest"}, clear=True), patch.object(database_init, "get_json") as request:
            with self.assertRaises(ValueError):
                database_init.password()
            request.assert_not_called()

    def test_secret_is_used_only_as_sql_stdin_and_quotes_are_escaped(self):
        value = "fixture'password\\value"
        with patch.object(database_init, "password", return_value=value), patch.object(database_init.subprocess, "run") as execute:
            execute.return_value.returncode = 0
            database_init.main()
            args, kwargs = execute.call_args
            self.assertNotIn(value, " ".join(args[0]))
            self.assertNotIn("env", kwargs)
            self.assertIn("fixture''password\\value", kwargs["input"])
            self.assertIn("standard_conforming_strings = on", kwargs["input"])
            self.assertTrue(kwargs["capture_output"])

    def test_invalid_configuration_does_not_print_exception_or_secrets(self):
        result = subprocess.run([sys.executable, str(Path(__file__).with_name("init-database.py"))],
                                env={**os.environ, "DB_BOOTSTRAP_MODE": "invalid", "PROD_PROJECT_ID": "fixture-private-content"},
                                capture_output=True, text=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(result.stdout, "")
        self.assertEqual(result.stderr.strip(), "DATABASE_INITIALIZATION_FAILED")


    def gcp_env(self, **overrides):
        return {"DB_BOOTSTRAP_MODE": "gcp", "PROD_PROJECT_ID": "example-prod", "DB_SECRET_VERSION": "3", **overrides}

    def test_project_id_and_version_formats_are_rejected_before_network(self):
        for overrides in ({"PROD_PROJECT_ID": "Example-Prod"}, {"PROD_PROJECT_ID": "abc"}, {"PROD_PROJECT_ID": "example-prod-"},
                          {"PROD_PROJECT_ID": "1example"}, {"PROD_PROJECT_ID": "example/prod"}, {"DB_SECRET_VERSION": "0"},
                          {"DB_SECRET_VERSION": "01"}, {"DB_SECRET_VERSION": "1 "}, {"DB_SECRET_VERSION": ""}):
            with self.subTest(overrides=overrides), patch.dict(os.environ, self.gcp_env(**overrides), clear=True), \
                    patch.object(database_init, "get_json") as request:
                with self.assertRaisesRegex(ValueError, "INVALID_SECRET_REFERENCE"):
                    database_init.password()
                request.assert_not_called()

    def test_gcp_mode_reads_the_pinned_secret_version_with_the_metadata_token(self):
        payload = base64.b64encode("pa'ss".encode("utf-8")).decode("ascii")
        responses = [{"access_token": "fixture-token"}, {"payload": {"data": payload}}]
        with patch.dict(os.environ, self.gcp_env(), clear=True), \
                patch.object(database_init, "get_json", side_effect=responses) as request:
            self.assertEqual(database_init.password(), "pa'ss")
        (metadata_url, metadata_headers), _ = request.call_args_list[0]
        self.assertEqual(metadata_url, "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token")
        self.assertEqual(metadata_headers, {"Metadata-Flavor": "Google"})
        (secret_url, secret_headers), _ = request.call_args_list[1]
        self.assertEqual(secret_url, "https://secretmanager.googleapis.com/v1/projects/example-prod/secrets/db-password/versions/3:access")
        self.assertEqual(secret_headers, {"Authorization": "Bearer fixture-token"})

    def test_invalid_secret_payloads_are_rejected(self):
        for data in ("not base64!", base64.b64encode(b"").decode(), base64.b64encode(b"a\x00b").decode(),
                     base64.b64encode(b"\xff").decode()):
            with self.subTest(data=data), patch.dict(os.environ, self.gcp_env(), clear=True), \
                    patch.object(database_init, "get_json", side_effect=[{"access_token": "t"}, {"payload": {"data": data}}]):
                with self.assertRaises(ValueError):
                    database_init.password()

    def test_psql_failure_is_reported_without_details(self):
        with patch.object(database_init, "password", return_value="secret"), patch.object(database_init.subprocess, "run") as execute:
            execute.return_value.returncode = 2
            with self.assertRaisesRegex(RuntimeError, "^DATABASE_INITIALIZATION_FAILED$"):
                database_init.main()
            args, kwargs = execute.call_args
            self.assertEqual(args[0], ["psql", "-U", "postgres", "-d", "postgres", "-v", "ON_ERROR_STOP=1", "-q"])
            self.assertEqual(kwargs["timeout"], 20)
            self.assertIn("CREATE ROLE decision_assistant LOGIN PASSWORD 'secret';", kwargs["input"])
            self.assertIn("ALTER DATABASE decision_assistant OWNER TO decision_assistant;", kwargs["input"])


if __name__ == "__main__":
    unittest.main()
