import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { devNull, tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { changeEntry, collectHistory, formatRange, latestVersion, migrationSummary, nextVersion, renderNotes, schemaVersion } from "./notes.mjs";

// 검사 대상 함수는 git을 이 process의 환경으로 실행한다. git hook 안에서 테스트를 돌리면 상속된 GIT_DIR 등이
// 임시 저장소 대신 다른 저장소를 가리키므로 이 test process에서만 지운다.
for (const name of Object.keys(process.env)) if (name.startsWith("GIT_")) delete process.env[name];

const dir = "backend/src/main/resources/db/migration/";
const files = numbers => numbers.map(n => `${dir}V${n}__step_${n}.sql`);
// git hook 안에서 실행돼도 임시 저장소를 쓰도록 GIT_* 상속과 사용자 전역 설정을 끊는다.
const gitEnv = { ...Object.fromEntries(Object.entries(process.env).filter(([name]) => !name.startsWith("GIT_"))),
  GIT_CONFIG_NOSYSTEM: "1", GIT_CONFIG_GLOBAL: devNull };
const SCRIPT = fileURLToPath(new URL("./notes.mjs", import.meta.url));
function tempRepo() {
  const repo = mkdtempSync(join(tmpdir(), "release-notes-"));
  const git = (...args) => execFileSync("git", ["-c", "user.name=test", "-c", "user.email=test@example.invalid",
    "-c", "commit.gpgsign=false", "-c", "tag.gpgsign=false", ...args], { cwd: repo, encoding: "utf8", env: gitEnv }).trim();
  const commit = (message, file) => {
    if (file) {
      mkdirSync(join(repo, dir), { recursive: true });
      writeFileSync(join(repo, dir, file), "select 1;\n");
    } else writeFileSync(join(repo, "README.md"), message);
    git("add", "-A");
    git("commit", "-q", "-m", message);
  };
  git("init", "-q");
  return { repo, git, commit };
}

test("version 입력이 비면 가장 높은 semver tag의 patch를 올린다", () => {
  assert.equal(nextVersion(["v0.2.0", "v0.1.9", "v0.10.0-rc", "release"], ""), "v0.2.1");
  assert.equal(nextVersion(["v0.9.0", "v0.10.0"]), "v0.10.1");
  assert.equal(nextVersion(["v1.2.9"], "  "), "v1.2.10");
  assert.equal(latestVersion(["v2.0.0", "v10.0.0", "v9.9.9"]), "v10.0.0");
});

test("입력한 version은 형식과 중복을 검사한다", () => {
  assert.equal(nextVersion(["v0.2.0"], "v0.3.0"), "v0.3.0");
  assert.equal(nextVersion(["v0.2.0"], " v1.0.0 "), "v1.0.0");
  for (const bad of ["0.3.0", "v0.3", "v0.3.0-rc.1", "v01.2.3", "V0.3.0", "v0.3.0 x"]) {
    assert.throws(() => nextVersion(["v0.2.0"], bad), /형식/, bad);
  }
  assert.throws(() => nextVersion(["v0.2.0"], "v0.2.0"), /이미 있는 tag/);
});

// 자동으로 정한 tag는 항상 가장 높은 semver tag보다 커서 이미 있을 수 없다. 그 방어 분기는 테스트로 만들 수 없어 없음만 검사한다.
test("자동 증가할 semver tag가 없으면 실패한다", () => {
  assert.throws(() => nextVersion([], ""), /semver tag가 없어/);
  assert.throws(() => nextVersion(["notes"], ""), /semver tag가 없어/);
});

test("migration이 없으면 미포함과 스키마 유지를 표시한다", () => {
  assert.deepEqual(migrationSummary({ added: [], before: files([1, 2, 30]), after: files([1, 2, 30]) }), {
    included: false, files: [], schema: "스키마 30 유지",
  });
});

test("추가된 migration을 번호 순으로 나열하고 스키마 변경을 표시한다", () => {
  const result = migrationSummary({
    added: [`${dir}V32__b.sql`, `${dir}V31__a.sql`, "backend/src/main/java/Other.java"],
    before: files([2, 10, 30]),
    after: [...files([2, 10, 30]), `${dir}V31__a.sql`, `${dir}V32__b.sql`],
  });
  assert.equal(result.included, true);
  assert.deepEqual(result.files, [`${dir}V31__a.sql`, `${dir}V32__b.sql`]);
  assert.equal(result.schema, "스키마 30 → 32");
});

test("스키마 번호는 문자열이 아니라 숫자로 비교한다", () => {
  assert.equal(schemaVersion(files([9, 30, 4])), 30);
  assert.equal(schemaVersion(["README.md"]), null);
  assert.equal(migrationSummary({ added: files([1]), before: null, after: files([1]) }).schema, "스키마 1");
});

test("squash commit과 GitHub 기본 제목 commit을 PR 번호와 제목으로 바꾼다", () => {
  const sha = "90c5688aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
  assert.equal(changeEntry({ sha, subject: "fix: 로그인 성공 뒤 이동 (Cloud Run) (#103)" }), "#103 fix: 로그인 성공 뒤 이동 (Cloud Run)");
  assert.equal(changeEntry({ sha, subject: "풀 리퀘스트 병합 #101", body: "* fix: 문제 해소\n" }), "#101 fix: 문제 해소");
  assert.equal(changeEntry({ sha, subject: "풀 리퀘스트 병합 #102", body: "* docs: 하나\n\n* chore: 둘\r\n* docs: 셋" }), "#102 docs: 하나 외 2건");
  assert.equal(changeEntry({ sha, subject: "풀 리퀘스트 병합 #9", body: "" }), "#9 (본문에 변경 항목 없음)");
  assert.equal(changeEntry({ sha, subject: "chore: 직접 commit" }), "90c5688 chore: 직접 commit");
});

test("배포 시각은 UTC 범위를 하이픈으로 표시한다", () => {
  assert.equal(formatRange("2026-11-28T13:35:10Z", "2026-11-28T13:38:59Z"), "2026-11-28 13:35-13:38 UTC");
  assert.equal(formatRange("2026-11-28T23:58:00+00:00", "2026-11-29T00:03:00Z"), "2026-11-28 23:58 UTC - 2026-11-29 00:03 UTC");
  assert.throws(() => formatRange("어제", "오늘"), /ISO 8601/);
});

test("릴리스 노트는 실행 결과가 없는 항목을 성공으로 채우지 않는다", () => {
  const notes = renderNotes({
    version: "v0.2.1", commit: "c".repeat(40), previousTag: "v0.2.0",
    migration: { included: false, files: [], schema: "스키마 30 유지" },
    changes: ["#103 fix: 예시"],
    deployment: { window: "", service: "decision-assistant", region: "asia-southeast1" },
    checks: { candidateSmoke: "smoke 통과: https://candidate.example (시도 1회)" },
  });
  assert.match(notes, /배포 커밋 해시: `c{40}`/);
  assert.match(notes, /마이그레이션: 미포함/);
  assert.match(notes, /배포 시각: 기록 없음/);
  assert.match(notes, /후보 주소 smoke.*: smoke 통과: https:\/\/candidate\.example/);
  assert.match(notes, /공개 주소 smoke: 기록 없음/);
  assert.match(notes, /## 포함된 변경 \(v0\.2\.0 이후\)\n\n- #103 fix: 예시/);
  assert.match(notes, /미검증 항목/);
});

test("job image 갱신 결과를 확인한 항목에 그대로 적고, 없으면 성공으로 채우지 않는다", () => {
  const base = {
    version: "v0.3.0", commit: "e".repeat(40), previousTag: "v0.2.1",
    migration: { included: false, files: [], schema: "스키마 30 유지" }, changes: [],
    deployment: { backupImage: "r/backup@sha256:abc" },
  };
  const notes = renderNotes({ ...base, checks: { purgeJob: "갱신함(decision-assistant-purge)", backupJob: "건너뜀(job 없음)",
    catalogRefreshJob: "갱신함(decision-assistant-catalog-refresh)" } });
  assert.match(notes, /- backup image: `r\/backup@sha256:abc`/);
  assert.match(notes, /휴지통 만료 삭제 job image 갱신\(backend image\): 갱신함\(decision-assistant-purge\)/);
  assert.match(notes, /백업 job image 갱신\(backup image\): 건너뜀\(job 없음\)/);
  assert.match(notes, /카탈로그 갱신 job image 갱신\(backend image\): 갱신함\(decision-assistant-catalog-refresh\)/);
  assert.match(notes, /카탈로그 갱신 job의 실제 실행 결과/);
  assert.match(notes, /백업 job과 휴지통 만료 삭제 job의 실제 실행 결과, 백업 복원/);
  assert.doesNotMatch(notes, /실행 경로 미구현/);

  const missing = renderNotes({ ...base, checks: {} });
  assert.match(missing, /휴지통 만료 삭제 job image 갱신\(backend image\): 기록 없음/);
  assert.match(missing, /백업 job image 갱신\(backup image\): 기록 없음/);
  assert.match(missing, /카탈로그 갱신 job image 갱신\(backend image\): 기록 없음/);
  assert.match(renderNotes({ ...base, checks: {}, preview: true }), /백업 job image 갱신\(backup image\): 배포 후 기록/);
});

test("Git 기록에서 직전 릴리스 뒤 추가된 migration과 변경 목록을 모은다", () => {
  const { repo, git, commit } = tempRepo();
  try {
    commit("base", "V9__a.sql");
    commit("second", "V10__b.sql");
    git("tag", "v0.1.0");
    git("tag", "v0.0.9");
    commit("docs: 문서만 (#4)");
    const unchanged = collectHistory("HEAD", repo);
    assert.equal(unchanged.previousTag, "v0.1.0");
    assert.deepEqual(unchanged.changes, ["#4 docs: 문서만"]);
    assert.deepEqual(unchanged.migration, { included: false, files: [], schema: "스키마 10 유지" });

    commit("feat: 새 표 (#5)", "V11__c.sql");
    commit("풀 리퀘스트 병합 #6\n\n* fix: 하나\n\n* docs: 둘", "V12__d.sql");
    const head = git("rev-parse", "HEAD");
    git("tag", "v0.1.1");
    const changed = collectHistory("HEAD", repo);
    assert.equal(changed.commit, head);
    assert.equal(changed.previousTag, "v0.1.0", "배포 commit 자체의 tag는 직전 릴리스가 아니다");
    assert.deepEqual(changed.changes, ["#6 fix: 하나 외 1건", "#5 feat: 새 표", "#4 docs: 문서만"]);
    assert.deepEqual(changed.migration, { included: true, files: [`${dir}V11__c.sql`, `${dir}V12__d.sql`], schema: "스키마 10 → 12" });
  } finally {
    rmSync(repo, { recursive: true, force: true });
  }
});

test("생성 영역을 marker로 감싸고, 미리보기는 배포 결과를 성공으로 채우지 않는다", () => {
  const input = {
    version: "v0.2.1", commit: "d".repeat(40), previousTag: "v0.2.0",
    migration: { included: true, files: [`${dir}V31__a.sql`], schema: "스키마 30 → 31" },
    changes: [], deployment: {}, checks: {},
  };
  const notes = renderNotes(input);
  assert.ok(notes.startsWith("<!-- generated:start -->\n# v0.2.1"));
  assert.ok(notes.trimEnd().endsWith("<!-- generated:end -->"));
  assert.equal(notes.split("<!-- generated:start -->").length, 2);
  assert.match(notes, /마이그레이션: 포함, 스키마 30 → 31\n {2}- `backend\/src\/main\/resources\/db\/migration\/V31__a\.sql`/);
  assert.match(notes, /- 변경 없음/);

  const preview = renderNotes({ ...input, preview: true });
  assert.match(preview, /공개 주소 smoke: 배포 후 기록/);
  assert.match(preview, /배포 시각: 배포 후 기록/);
  assert.doesNotMatch(preview, /통과|기록 없음/);
});

test("semver 비교는 각 자리를 숫자로 비교하고 형식이 어긋난 tag는 무시한다", () => {
  assert.equal(latestVersion(["v1.2.9", "v1.2.10", "v1.10.0-rc"]), "v1.2.10");
  assert.equal(latestVersion(["v1.9.0", "v1.10.0"]), "v1.10.0");
  assert.equal(latestVersion([]), null);
  assert.equal(latestVersion(["v1.2.03", "v1.02.3", "1.2.3"]), null);
  assert.equal(nextVersion(["v1.2.9", "v1.2.10"]), "v1.2.11");
  assert.throws(() => nextVersion([], "v1.2.03"), /형식/);
});

test("직전 릴리스에 migration이 없던 경우와 첫 릴리스를 구분한다", () => {
  assert.equal(migrationSummary({ added: files([1]), before: [], after: files([1]) }).schema, "스키마 없음 → 1");
  assert.equal(migrationSummary({ added: [], before: null, after: [] }).schema, "스키마 없음");
  assert.equal(migrationSummary({ added: [], before: [], after: [] }).schema, "스키마 없음 유지");
  assert.equal(schemaVersion([`${dir}V3.1__dotted.sql`, `${dir}R__repeatable.sql`, `${dir}V7__x.sql.bak`, `${dir}V2_x.sql`]), null);
  assert.equal(schemaVersion(["V12__root.sql", `${dir}V3__a.sql`]), 12);
});

test("PR 번호 형식이 아닌 제목은 commit 해시로 표시하고 * 외 bullet은 무시한다", () => {
  const sha = "1234567abcdef";
  assert.equal(changeEntry({ sha, subject: "fix: 공백 없음(#12)" }), "1234567 fix: 공백 없음(#12)");
  assert.equal(changeEntry({ sha, subject: "(#12)" }), "1234567 (#12)");
  assert.equal(changeEntry({ sha, subject: "풀 리퀘스트 병합 #7", body: "- dash item\n+ plus item" }), "#7 (본문에 변경 항목 없음)");
  assert.equal(changeEntry({ sha, subject: "풀 리퀘스트 병합 #7 추가 문구" }), "1234567 풀 리퀘스트 병합 #7 추가 문구");
});

test("배포 시각의 시간대 offset은 UTC로 바꿔 표시한다", () => {
  assert.equal(formatRange("2026-11-29T08:30:00+09:00", "2026-11-29T09:15:00+09:00"), "2026-11-28 23:30 UTC - 2026-11-29 00:15 UTC");
  assert.throws(() => formatRange("2026-11-28T13:35:10Z", ""), /ISO 8601/);
});

test("CLI는 Git tag로 version을 정하고 잘못된 명령과 누락된 인자는 exit 1로 거절한다", () => {
  const { repo, git, commit } = tempRepo();
  try {
    const cli = (...args) => spawnSync(process.execPath, [SCRIPT, ...args], { cwd: repo, encoding: "utf8", env: gitEnv });
    commit("base", "V1__a.sql");
    const none = cli("version");
    assert.equal(none.status, 1);
    assert.match(none.stderr, /semver tag가 없어/);
    git("tag", "v0.1.9");
    git("tag", "v0.1.10");
    git("tag", "draft");
    assert.equal(cli("version").stdout.trim(), "v0.1.11");
    assert.equal(cli("version", "--input", "v1.0.0").stdout.trim(), "v1.0.0");
    const duplicate = cli("version", "--input", "v0.1.10");
    assert.equal(duplicate.status, 1);
    assert.match(duplicate.stderr, /이미 있는 tag입니다: v0\.1\.10/);
    for (const args of [[], ["deploy"], ["notes", "--version", "v0.2.0"], ["notes", "--commit", "HEAD"]]) {
      const result = cli(...args);
      assert.equal(result.status, 1, args.join(" "));
      assert.equal(result.stdout, "", args.join(" "));
    }

    commit("feat: 표 추가 (#8)", "V2__b.sql");
    const head = git("rev-parse", "HEAD");
    const preview = cli("notes", "--commit", "HEAD", "--version", "v0.1.11", "--preview", "--service", "svc", "--region", "asia-southeast1");
    assert.equal(preview.status, 0, preview.stderr);
    assert.match(preview.stdout, new RegExp(`배포 커밋 해시: \`${head}\``));
    assert.match(preview.stdout, /마이그레이션: 포함, 스키마 1 → 2\n {2}- `backend\/src\/main\/resources\/db\/migration\/V2__b\.sql`/);
    assert.match(preview.stdout, /## 포함된 변경 \(v0\.1\.10 이후\)\n\n- #8 feat: 표 추가\n/);
    assert.match(preview.stdout, /Cloud Run 서비스: `svc` \(asia-southeast1\)/);
    assert.match(preview.stdout, /후보 revision: 배포 후 기록/);
    assert.match(preview.stdout, /배포 시각: 배포 후 기록/);

    const recorded = cli("notes", "--commit", head, "--version", "v0.1.11", "--revision", "svc-00003",
      "--started", "2026-11-28T13:35:10Z", "--finished", "2026-11-28T13:38:59Z", "--traffic", "전환 완료");
    assert.equal(recorded.status, 0, recorded.stderr);
    assert.match(recorded.stdout, /배포 시각: 2026-11-28 13:35-13:38 UTC/);
    assert.match(recorded.stdout, /후보 revision: svc-00003 생성·준비 완료, 서비스 template image가 이번 build digest와 일치/);
    assert.match(recorded.stdout, /traffic 전환: 전환 완료/);
    assert.match(recorded.stdout, /공개 주소 smoke: 기록 없음/);
    // 시작 시각만 있으면 범위를 만들지 않는다.
    assert.match(cli("notes", "--commit", head, "--version", "v0.1.11", "--started", "2026-11-28T13:35:10Z").stdout, /배포 시각: 기록 없음/);
    const badTime = cli("notes", "--commit", head, "--version", "v0.1.11", "--started", "어제", "--finished", "오늘");
    assert.equal(badTime.status, 1);
    assert.match(badTime.stderr, /ISO 8601/);
  } finally {
    rmSync(repo, { recursive: true, force: true });
  }
});
