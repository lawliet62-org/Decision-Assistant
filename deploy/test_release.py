"""Docker·Git·네트워크 없이 deploy/release.py의 릴리스 기록 검증 규칙을 확인한다."""
import contextlib
import importlib.util
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("release_bundle", Path(__file__).with_name("release.py"))
release = importlib.util.module_from_spec(spec)
spec.loader.exec_module(release)

REPO = Path(__file__).resolve().parent.parent
COMMIT = "a" * 40


def digest(char):
    return "sha256:" + char * 64


def valid_record():
    images = {service: {"tag": release.image_tag(service, COMMIT), "id": digest(str(index))}
              for index, service in enumerate(release.SERVICES)}
    return {
        "commit": COMMIT, "platform": release.PLATFORM, "archive_sha256": "",
        "deploy_files": {name: release.sha256(REPO / name) for name in release.DEPLOY_FILES},
        "images": images,
    }


class ReleaseBundle:
    """임시 bundle 디렉터리와 docker·compose 출력을 흉내 내는 fake."""

    def __init__(self, test, record=None):
        self.directory = tempfile.TemporaryDirectory()
        test.addCleanup(self.directory.cleanup)
        self.path = Path(self.directory.name)
        self.record = record or valid_record()
        self.write()
        self.config = {service: {"image": item["tag"], "pull_policy": "never"} for service, item in self.record["images"].items()}
        self.images = {item["tag"]: {"Id": item["id"], "Os": "linux", "Architecture": "amd64",
                                     "Config": {"Labels": {"org.opencontainers.image.revision": COMMIT}}}
                       for item in self.record["images"].values()}
        self.containers = {service: item["id"] for service, item in self.record["images"].items()}
        self.calls = []

    def write(self):
        (self.path / "release.json").write_text(json.dumps(self.record), encoding="utf-8")

    def output(self, *args, cwd=None):
        self.calls.append(args)
        if args[:2] == ("docker", "compose") and "config" in args:
            return json.dumps({"services": self.config})
        if args[:2] == ("docker", "compose") and "ps" in args:
            return f"container-{args[-1]}" if self.containers.get(args[-1]) else ""
        if args[:3] == ("docker", "container", "inspect"):
            return self.containers[args[-1].removeprefix("container-")]
        if args[:3] == ("docker", "image", "inspect"):
            return json.dumps([self.images[args[3]]])
        raise AssertionError(f"예상하지 못한 명령: {args}")


class LoadReleaseTest(unittest.TestCase):
    def test_image_tags_are_derived_from_service_and_commit(self):
        self.assertEqual(release.image_tag("backend", COMMIT), f"decision-assistant-release/backend:{COMMIT}")
        self.assertEqual(release.SERVICES, ("frontend", "backend", "postgres", "proxy"))

    def test_a_consistent_record_is_accepted(self):
        bundle = ReleaseBundle(self)
        self.assertEqual(release.load_release(bundle.path)["commit"], COMMIT)

    def test_inconsistent_records_are_rejected(self):
        def change(mutate):
            record = valid_record()
            mutate(record)
            return record

        cases = {
            "짧은 commit": lambda r: r.update(commit="a" * 39),
            "대문자 commit": lambda r: r.update(commit="A" * 40),
            "다른 플랫폼": lambda r: r.update(platform="linux/arm64"),
            "서비스 누락": lambda r: r["images"].pop("proxy"),
            "서비스 추가": lambda r: r["images"].update(extra={"tag": release.image_tag("extra", COMMIT), "id": digest("e")}),
            "다른 commit tag": lambda r: r["images"]["backend"].update(tag=release.image_tag("backend", "b" * 40)),
            "다른 서비스 tag": lambda r: r["images"]["backend"].update(tag=release.image_tag("frontend", COMMIT)),
            "digest 형식": lambda r: r["images"]["postgres"].update(id="sha256:" + "A" * 64),
            "digest 길이": lambda r: r["images"]["postgres"].update(id="sha256:" + "a" * 63),
        }
        for name, mutate in cases.items():
            with self.subTest(name):
                bundle = ReleaseBundle(self, change(mutate))
                with self.assertRaises(ValueError):
                    release.load_release(bundle.path)


class InspectTest(unittest.TestCase):
    def test_only_a_single_linux_amd64_image_is_accepted(self):
        image = {"Os": "linux", "Architecture": "amd64", "Id": digest("1")}
        with patch.object(release, "output", return_value=json.dumps([image])):
            self.assertEqual(release.inspect("ref"), image)
        for images in ([{**image, "Architecture": "arm64"}], [{**image, "Os": "windows"}], [], [image, image]):
            with self.subTest(images=images), patch.object(release, "output", return_value=json.dumps(images)):
                with self.assertRaises(ValueError):
                    release.inspect("ref")


class VerifyTest(unittest.TestCase):
    def verify(self, bundle, local_smoke=False, running=False):
        with patch.object(release, "output", side_effect=bundle.output), contextlib.redirect_stdout(io.StringIO()) as printed:
            release.verify(bundle.path, Path("/runtime.env"), local_smoke, running)
        return printed.getvalue()

    def assert_rejected(self, bundle, message, running=False):
        with self.assertRaisesRegex(ValueError, message):
            self.verify(bundle, running=running)

    def test_matching_release_passes_and_uses_the_release_compose_files(self):
        bundle = ReleaseBundle(self)
        self.assertEqual(self.verify(bundle, running=True), f"릴리스 이미지 검증 완료: {COMMIT}\n")
        config = next(call for call in bundle.calls if "config" in call)
        self.assertEqual(config[:8], ("docker", "compose", "--env-file", str(Path("/runtime.env")), "--env-file",
                                      str(bundle.path / "images.env"), "-f", "deploy/compose.yaml"))
        self.assertIn("deploy/compose.release.yaml", config)
        self.assertNotIn("deploy/compose.local.yaml", config)
        self.verify(bundle, local_smoke=True)
        local = [call for call in bundle.calls if "config" in call][-1]
        self.assertEqual(local[local.index("deploy/compose.local.yaml") + 1:local.index("config")], ("-p", "decision-mvp-smoke"))

    def test_running_check_is_skipped_unless_requested(self):
        bundle = ReleaseBundle(self)
        bundle.containers = {}
        self.verify(bundle)
        self.assertFalse(any("ps" in call for call in bundle.calls))
        self.assert_rejected(bundle, "실행 컨테이너의 이미지 ID 불일치: frontend", running=True)

    def test_changed_deploy_files_are_rejected(self):
        bundle = ReleaseBundle(self)
        bundle.record["deploy_files"]["deploy/Caddyfile"] = "0" * 64
        bundle.write()
        self.assert_rejected(bundle, "릴리스 배포 파일 불일치: deploy/Caddyfile")

    def test_compose_and_image_mismatches_are_rejected(self):
        cases = [
            ("서비스 목록", lambda b: b.config.pop("proxy"), "Compose 서비스 목록"),
            ("build 설정", lambda b: b.config["backend"].update(build={"context": "."}), "Compose 이미지·빌드·pull 설정 불일치: backend"),
            ("pull 정책", lambda b: b.config["postgres"].update(pull_policy="missing"), "Compose 이미지·빌드·pull 설정 불일치: postgres"),
            ("다른 image", lambda b: b.config["proxy"].update(image="caddy:latest"), "Compose 이미지·빌드·pull 설정 불일치: proxy"),
            ("image ID", lambda b: b.images[b.record["images"]["backend"]["tag"]].update(Id=digest("f")), "릴리스 이미지 ID 불일치: backend"),
            ("revision label", lambda b: b.images[b.record["images"]["frontend"]["tag"]]["Config"].update(Labels=None), "릴리스 이미지 Git SHA 불일치: frontend"),
        ]
        for name, mutate, message in cases:
            with self.subTest(name):
                bundle = ReleaseBundle(self)
                mutate(bundle)
                self.assert_rejected(bundle, message)

    def test_running_container_image_mismatch_is_rejected(self):
        bundle = ReleaseBundle(self)
        bundle.containers["postgres"] = digest("f")
        self.assert_rejected(bundle, "실행 컨테이너의 이미지 ID 불일치: postgres", running=True)

    def test_proxy_image_is_not_required_to_carry_the_revision_label(self):
        # proxy는 고정 digest의 공개 Caddy image를 tag만 바꿔 쓰므로 이 저장소의 revision label이 없다.
        bundle = ReleaseBundle(self)
        bundle.images[bundle.record["images"]["proxy"]["tag"]]["Config"] = {}
        self.verify(bundle)


class BuildAndLoadTest(unittest.TestCase):
    def test_build_requires_the_full_sha_of_the_current_checkout_before_creating_the_bundle(self):
        with tempfile.TemporaryDirectory() as directory:
            bundle = Path(directory) / "bundle"
            with patch.object(release, "output", return_value=COMMIT) as head, patch.object(release, "run") as run:
                for commit in ("a" * 39, "A" * 40, "b" * 40):
                    with self.subTest(commit=commit), self.assertRaisesRegex(ValueError, "전체 Git SHA"):
                        release.build(bundle, commit)
                self.assertFalse(bundle.exists())
                run.assert_not_called()
                head.assert_called_with("git", "rev-parse", "HEAD", cwd=REPO)

    def run_main(self, *argv):
        stderr = io.StringIO()
        with patch.object(sys, "argv", ["release.py", *argv]), contextlib.redirect_stderr(stderr):
            try:
                release.main()
                code = 0
            except SystemExit as exit:
                code = exit.code
        return code, stderr.getvalue()

    def test_load_checks_the_archive_digest_before_loading(self):
        bundle = ReleaseBundle(self)
        (bundle.path / "images.tar").write_bytes(b"archive")
        bundle.record["archive_sha256"] = "0" * 64
        bundle.write()
        with patch.object(release, "run") as run:
            code, stderr = self.run_main("load", str(bundle.path))
            self.assertEqual(code, 1)
            self.assertIn("릴리스 load 실패: 릴리스 이미지 아카이브 SHA-256 불일치", stderr)
            run.assert_not_called()
            bundle.record["archive_sha256"] = release.sha256(bundle.path / "images.tar")
            bundle.write()
            self.assertEqual(self.run_main("load", str(bundle.path))[0], 0)
            run.assert_called_once_with("docker", "image", "load", "-i", str((bundle.path / "images.tar").resolve()))

    def test_missing_files_and_fields_fail_with_exit_1(self):
        with tempfile.TemporaryDirectory() as directory:
            code, stderr = self.run_main("load", directory)
            self.assertEqual(code, 1)
            self.assertIn("릴리스 load 실패", stderr)
            Path(directory, "release.json").write_text(json.dumps({"platform": release.PLATFORM}), encoding="utf-8")
            code, stderr = self.run_main("load", directory)
            self.assertEqual(code, 1)
            self.assertIn("'commit'", stderr)


if __name__ == "__main__":
    unittest.main()
