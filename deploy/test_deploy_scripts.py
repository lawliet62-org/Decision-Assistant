"""deploy 셸 스크립트를 가짜 gcloud·curl·pg_dump로 실행해 분기와 출력 경계를 확인한다. 외부 호출과 실제 배포는 하지 않는다.

기대 동작의 근거는 deploy/cloudrun/README.md(update-job-images.sh 결과 기록, backup.sh 실패 경로, 시험용 endpoint)와 각 스크립트 머리 주석이다.
"""
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import unittest

DEPLOY = Path(__file__).resolve().parent
BASH = shutil.which("bash")
JQ = shutil.which("jq")
# backup image는 busybox ash(postgres:17-alpine)로 실행한다. 없으면 pipefail을 지원하는 bash로 대신한다(dash는 지원하지 않는다).
BUSYBOX = shutil.which("busybox")


def executable(path, text):
    path.write_text(text, encoding="utf-8")
    path.chmod(0o755)


class ScriptTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.bin = self.root / "bin"
        self.bin.mkdir()
        self.log = self.root / "calls.log"
        self.log.touch()

    def run_script(self, script, *args, env=None, shell=None):
        base = {"PATH": f"{self.bin}{os.pathsep}{os.environ.get('PATH', '')}", "FAKE_LOG": str(self.log), "LC_ALL": "C.UTF-8"}
        shell = shell or [BASH]
        command = [*shell, str(DEPLOY / script), *args]
        return subprocess.run(command, env={**base, **(env or {})}, capture_output=True, text=True, timeout=30, cwd=self.root)

    def calls(self):
        return [json.loads(line) for line in self.log.read_text(encoding="utf-8").splitlines()]


# 받은 인자를 JSON 한 줄로 기록하는 Python 기반 가짜 명령의 공통 머리.
FAKE_HEADER = """#!/usr/bin/env python3
import json, os, sys
args = sys.argv[1:]
with open(os.environ["FAKE_LOG"], "a", encoding="utf-8") as log:
    log.write(json.dumps([os.path.basename(sys.argv[0]), *args]) + "\\n")
def option(name):
    return args[args.index(name) + 1] if name in args else None
"""

FAKE_GCLOUD = FAKE_HEADER + """
action, job = args[2], args[3]
state = os.path.join(os.environ["FAKE_STATE"], job)
if action == "describe" and job == "missing":
    sys.stderr.write("ERROR: (gcloud.run.jobs.describe) Cannot find job [missing].\\n"); sys.exit(1)
if action == "describe" and job == "denied":
    sys.stderr.write("ERROR: (gcloud.run.jobs.describe) PERMISSION_DENIED: Permission 'run.jobs.get' denied\\n"); sys.exit(1)
if action == "update" and job == "rejected":
    sys.stderr.write("ERROR: (gcloud.run.jobs.update) INVALID_ARGUMENT: bad image\\n"); sys.exit(1)
if action == "update":
    open(state, "w").write(option("--image")); sys.exit(0)
if "--format=json" in args:
    image = open(state).read() if os.path.exists(state) else "old"
    images = {"drift": ["registry/other@sha256:" + "0" * 64], "sidecar": [image, "proxy"]}.get(job, [image])
    containers = [{"image": value, "env": [{"name": "DB_PASSWORD", "value": "do-not-print"}]} for value in images]
    print(json.dumps({"spec": {"template": {"spec": {"template": {"spec": {"containers": containers}}}}}}))
else:
    print(job)
"""


@unittest.skipUnless(BASH and JQ, "bash와 jq가 필요하다")
class UpdateJobImagesTest(ScriptTest):
    def setUp(self):
        super().setUp()
        executable(self.bin / "gcloud", FAKE_GCLOUD)
        self.state = self.root / "state"
        self.state.mkdir()
        self.output = self.root / "github-output"
        self.env = {"PROJECT_ID": "proj", "REGION": "asia-southeast1", "FAKE_STATE": str(self.state), "GITHUB_OUTPUT": str(self.output)}

    def test_each_job_outcome_is_recorded_and_the_script_always_succeeds(self):
        image = "registry/backend@sha256:" + "a" * 64
        jobs = ["purge", "missing", "denied", "rejected", "drift", "sidecar"]
        args = [value for index, job in enumerate(jobs) for value in (f"key{index}", job, image)]
        result = self.run_script("cloudrun/update-job-images.sh", *args, env=self.env)
        self.assertEqual(result.returncode, 0, result.stderr)
        recorded = dict(line.split("=", 1) for line in self.output.read_text(encoding="utf-8").splitlines())
        self.assertEqual(recorded, {
            "key0": "갱신함(purge)",
            "key1": "건너뜀(job 없음)",
            "key2": "건너뜀(job 조회 실패: job이 없거나 조회 권한이 없음)",
            "key3": "실패(image 갱신 명령 거부. 운영자가 job image 확인 필요)",
            "key4": f"실패(갱신 뒤 job image가 이번 digest와 다름: registry/other@sha256:{'0' * 64})",
            "key5": "실패(갱신 뒤 job image가 이번 digest와 다름: container 2개)",
        })
        self.assertNotIn("do-not-print", result.stdout + result.stderr)
        self.assertIn("::warning::missing: 건너뜀(job 없음). ERROR: (gcloud.run.jobs.describe) Cannot find job [missing].", result.stdout)
        updates = [call for call in self.calls() if call[3] == "update"]
        self.assertEqual([call[4] for call in updates], ["purge", "rejected", "drift", "sidecar"], "조회에 실패한 job은 갱신하지 않는다")
        for call in updates:
            self.assertEqual(call[5:], ["--project", "proj", "--region", "asia-southeast1", "--quiet", "--image", image],
                             "image 외의 job 설정은 바꾸지 않는다")

    def test_without_github_output_results_are_only_printed(self):
        env = {key: value for key, value in self.env.items() if key != "GITHUB_OUTPUT"}
        result = self.run_script("cloudrun/update-job-images.sh", "k", "purge", "img@sha256:1", env=env)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout, "k: 갱신함(purge)\n")
        self.assertFalse(self.output.exists())

    def test_invalid_usage_fails_before_calling_gcloud(self):
        for args in ([], ["k", "job"], ["k", "job", "img", "extra"]):
            with self.subTest(args=args):
                result = self.run_script("cloudrun/update-job-images.sh", *args, env=self.env)
                self.assertEqual(result.returncode, 2)
                self.assertIn("사용법", result.stderr)
        for name in ("PROJECT_ID", "REGION"):
            with self.subTest(missing=name):
                env = {key: value for key, value in self.env.items() if key != name}
                self.assertNotEqual(self.run_script("cloudrun/update-job-images.sh", "k", "purge", "img", env=env).returncode, 0)
        self.assertEqual(self.calls(), [])


FAKE_CURL = FAKE_HEADER + """
url = args[-1]
code = os.environ["FAKE_LOGIN"] if url.endswith("/login") else os.environ["FAKE_ME"]
if code == "fail":
    sys.exit(7)
sys.stdout.write(code)
"""


@unittest.skipUnless(BASH, "bash가 필요하다")
class SmokeTest(ScriptTest):
    def setUp(self):
        super().setUp()
        executable(self.bin / "curl", FAKE_CURL)

    def smoke(self, *args, login="200", me="401"):
        return self.run_script("cloudrun/smoke.sh", *args, env={"FAKE_LOGIN": login, "FAKE_ME": me})

    def test_login_200_and_unauthenticated_401_pass(self):
        result = self.smoke("https://decision.example/")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertRegex(result.stdout.splitlines()[-1],
                         r"^smoke 통과: https://decision\.example \(/login=200, /api/v1/me=401, 시도 1회, \d+초\)$")
        urls = [call[-1] for call in self.calls()]
        self.assertEqual(urls, ["https://decision.example/login", "https://decision.example/api/v1/me"])
        for call in self.calls():
            self.assertIn("=https", call, "https 외 protocol로의 redirect를 막는다")
            self.assertNotIn("--cookie", call)
            self.assertNotIn("--header", call)
            self.assertIn("/dev/null", call, "응답 본문을 출력하지 않는다")

    def test_unexpected_status_fails_at_the_deadline_without_waiting(self):
        for login, me, shown in (("200", "200", "/login=200 /api/v1/me=200"), ("302", "401", "/login=302 /api/v1/me=401"),
                                 ("fail", "fail", "/login=000 /api/v1/me=000")):
            with self.subTest(login=login, me=me):
                result = self.smoke("https://decision.example", "0", login=login, me=me)
                self.assertEqual(result.returncode, 1)
                self.assertEqual(result.stdout, f"시도 1: {shown}\n")
                self.assertIn("smoke 실패: 0초 안에", result.stderr)

    def test_only_https_origins_and_integer_limits_are_accepted(self):
        for base in ("http://decision.example", "https://decision.example/path", "https://decision.example?x=1",
                     "ftp://decision.example"):
            with self.subTest(base=base):
                result = self.smoke(base)
                self.assertEqual(result.returncode, 2)
                self.assertIn("path 없는 https 주소만 허용합니다", result.stderr)
        for limit in ("abc", "-1", "1.5"):
            with self.subTest(limit=limit):
                result = self.smoke("https://decision.example", limit)
                self.assertEqual(result.returncode, 2)
                self.assertIn("제한 시간은 초 단위 정수", result.stderr)
        self.assertNotEqual(self.smoke().returncode, 0)
        self.assertEqual(self.calls(), [])


FAKE_PG_DUMP = FAKE_HEADER + """
target = next(arg.split("=", 1)[1] for arg in args if arg.startswith("--file="))
if os.environ.get("FAKE_DUMP_FAIL"):
    sys.exit(1)
open(target, "wb").write(b"" if os.environ.get("FAKE_EMPTY_DUMP") else b"PGDMP fixture archive")
"""

FAKE_PG_RESTORE = FAKE_HEADER + """
sys.exit(1 if os.environ.get("FAKE_RESTORE_FAIL") else 0)
"""

FAKE_UPLOAD_CURL = FAKE_HEADER + """
import urllib.parse
url = args[-1]
target = option("--output")
if url.startswith(os.environ["BACKUP_METADATA_BASE_URL"]):
    open(target, "w").write(json.dumps({"access_token": os.environ.get("FAKE_TOKEN", "fixture-token")}))
    sys.exit(0)
headers = [args[i + 1] for i, arg in enumerate(args) if arg == "--header"]
auth = next(value for value in headers if value.startswith("@"))
with open(os.environ["FAKE_LOG"], "a", encoding="utf-8") as log:
    log.write(json.dumps(["auth-header", open(auth[1:]).read()]) + "\\n")
name = urllib.parse.parse_qs(urllib.parse.urlparse(url).query)["name"][0]
size = os.path.getsize(option("--upload-file")) + int(os.environ.get("FAKE_SIZE_DELTA", "0"))
status = os.environ.get("FAKE_STATUS", "200")
body = {"name": name, "size": str(size)} if status == "200" else {"error": {"message": "precondition failed"}}
open(target, "w").write(json.dumps(body))
sys.stdout.write(status)
"""


@unittest.skipUnless(JQ and (BUSYBOX or BASH), "jq와 busybox 또는 bash가 필요하다")
class CloudRunBackupTest(ScriptTest):
    def setUp(self):
        super().setUp()
        executable(self.bin / "pg_dump", FAKE_PG_DUMP)
        executable(self.bin / "pg_restore", FAKE_PG_RESTORE)
        executable(self.bin / "curl", FAKE_UPLOAD_CURL)
        self.tmp = self.root / "tmp"
        self.tmp.mkdir()
        self.env = {
            "BACKUP_BUCKET": "private-bucket", "PGHOST": "db.example", "PGDATABASE": "decision_assistant", "PGUSER": "reader",
            "PGPASSWORD": "fixture-db-password", "PGSSLMODE": "require", "TMPDIR": str(self.tmp),
            "BACKUP_TEST_ENDPOINTS": "1", "BACKUP_METADATA_BASE_URL": "http://metadata.test", "BACKUP_STORAGE_BASE_URL": "https://storage.test",
        }

    def backup(self, **overrides):
        env = {key: value for key, value in {**self.env, **overrides}.items() if value is not None}
        return self.run_script("cloudrun/backup/backup.sh", env=env, shell=[BUSYBOX, "sh"] if BUSYBOX else [BASH])

    def test_successful_backup_uploads_a_new_object_without_exposing_credentials(self):
        result = self.backup()
        self.assertEqual(result.returncode, 0, result.stderr)
        match = re.fullmatch(r"backup_completed object=gs://private-bucket/(backups/neon/\d{8}T\d{6}Z\.dump) bytes=21\n", result.stdout)
        self.assertIsNotNone(match, result.stdout)
        dump, metadata, upload = [call for call in self.calls() if call[0] in ("pg_dump", "curl")]
        self.assertIn("--exclude-table-data=public.spring_session", dump)
        self.assertIn("--exclude-table-data=public.spring_session_attributes", dump)
        self.assertIn("--no-password", dump)
        self.assertEqual(metadata[-1], "http://metadata.test/computeMetadata/v1/instance/service-accounts/default/token")
        self.assertIn("Metadata-Flavor: Google", metadata)
        encoded = match.group(1).replace("/", "%2F")
        self.assertEqual(upload[-1], f"https://storage.test/upload/storage/v1/b/private-bucket/o?uploadType=media&ifGenerationMatch=0&name={encoded}")
        self.assertNotIn("--retry", upload, "upload 재시도는 412를 실패로 오인할 수 있어 하지 않는다")
        self.assertEqual([call for call in self.calls() if call[0] == "auth-header"], [["auth-header", "Authorization: Bearer fixture-token\n"]])
        for call in self.calls():
            if call[0] != "auth-header":
                self.assertFalse(any("fixture-token" in arg or "fixture-db-password" in arg for arg in call), call)
        self.assertNotIn("fixture-token", result.stdout + result.stderr)
        self.assertNotIn("fixture-db-password", result.stdout + result.stderr)
        self.assertEqual(list(self.tmp.iterdir()), [], "작업 디렉터리를 지운다")

    def test_missing_configuration_fails_before_dumping(self):
        for name in ("BACKUP_BUCKET", "PGHOST", "PGDATABASE", "PGUSER", "PGPASSWORD"):
            with self.subTest(missing=name):
                result = self.backup(**{name: None})
                self.assertEqual((result.returncode, result.stderr), (1, f"backup_failed reason=missing_env:{name}\n"))
        for mode in (None, "disable", "prefer", "allow", "REQUIRE"):
            with self.subTest(sslmode=mode):
                self.assertEqual(self.backup(PGSSLMODE=mode).stderr, "backup_failed reason=pgsslmode_must_require_tls\n")
        for overrides in ({"BACKUP_TEST_ENDPOINTS": None}, {"BACKUP_TEST_ENDPOINTS": "true"},
                          {"BACKUP_TEST_ENDPOINTS": None, "BACKUP_METADATA_BASE_URL": None}):
            with self.subTest(overrides=overrides):
                self.assertEqual(self.backup(**overrides).stderr, "backup_failed reason=test_endpoints_not_allowed\n")
        self.assertEqual(self.calls(), [])

    def test_dump_and_token_failures_stop_before_upload(self):
        cases = [({"FAKE_DUMP_FAIL": "1"}, "pg_dump"), ({"FAKE_EMPTY_DUMP": "1"}, "empty_dump"),
                 ({"FAKE_RESTORE_FAIL": "1"}, "unreadable_archive"), ({"FAKE_TOKEN": ""}, "metadata_token_empty")]
        for overrides, reason in cases:
            with self.subTest(reason=reason):
                self.log.write_text("", encoding="utf-8")
                result = self.backup(**overrides)
                self.assertEqual((result.returncode, result.stderr), (1, f"backup_failed reason={reason}\n"))
                self.assertFalse(any(call[0] == "auth-header" for call in self.calls()))
                self.assertEqual(list(self.tmp.iterdir()), [])

    def test_rejected_or_inconsistent_uploads_fail(self):
        conflict = self.backup(FAKE_STATUS="412")
        self.assertEqual(conflict.returncode, 1)
        self.assertRegex(conflict.stderr, r"^backup_failed reason=upload_status status=412 object=backups/neon/\d{8}T\d{6}Z\.dump "
                                          r"message=precondition failed\n$")
        mismatch = self.backup(FAKE_SIZE_DELTA="1")
        self.assertEqual(mismatch.returncode, 1)
        self.assertRegex(mismatch.stderr, r"reason=size_mismatch object=backups/neon/\S+ local=21 uploaded=22\n$")


@unittest.skipUnless(shutil.which("sh"), "sh가 필요하다")
class VmBackupTest(ScriptTest):
    def test_required_settings_are_checked_before_touching_the_deployment(self):
        executable(self.bin / "docker", FAKE_HEADER)
        executable(self.bin / "gcloud", FAKE_HEADER)
        for env, name in (({"DEPLOY_ENV_FILE": "x"}, "BACKUP_BUCKET"), ({"BACKUP_BUCKET": "b"}, "DEPLOY_ENV_FILE")):
            with self.subTest(missing=name):
                result = self.run_script("backup.sh", env=env, shell=["sh"])
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(name, result.stderr)
        self.assertEqual(self.calls(), [])


if __name__ == "__main__":
    unittest.main()
