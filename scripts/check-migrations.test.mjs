import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, renameSync, rmSync, unlinkSync, writeFileSync } from "node:fs";
import { devNull, tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import {
  MIGRATION_DIRECTORY, findMigrationViolations, formatViolation, isMigrationPath, parseArgs, parseLsTree,
} from "./check-migrations.mjs";

const SCRIPT = join(dirname(fileURLToPath(import.meta.url)), "check-migrations.mjs");
// git hook 안에서 실행되면 GIT_DIR 등이 상속돼 임시 저장소가 아닌 저장소를 가리킬 수 있다. 사용자 전역 설정(hooksPath, gpgsign 등)도 끊는다.
const gitEnv = () => ({
  ...Object.fromEntries(Object.entries(process.env).filter(([name]) => !name.startsWith("GIT_"))),
  GIT_CONFIG_NOSYSTEM: "1", GIT_CONFIG_GLOBAL: devNull,
});
function tempRepo(t) {
  const repo = mkdtempSync(join(tmpdir(), "check-migrations-"));
  t.after(() => rmSync(repo, { recursive: true, force: true }));
  const env = gitEnv();
  const git = (...args) => {
    const identity = ["-c", "user.name=test", "-c", "user.email=test@example.com", "-c", "commit.gpgsign=false"];
    const result = spawnSync("git", [...identity, ...args], { cwd: repo, encoding: "utf8", env });
    assert.equal(result.status, 0, result.stderr);
    return result.stdout.trim();
  };
  const cli = (...args) => spawnSync(process.execPath, [SCRIPT, ...args], { cwd: repo, encoding: "utf8", env });
  const write = (path, content) => { mkdirSync(dirname(join(repo, path)), { recursive: true }); writeFileSync(join(repo, path), content); };
  const commit = (message) => { git("add", "-A"); git("commit", "-q", "-m", message); return git("rev-parse", "HEAD"); };
  git("init", "-q");
  return { repo, git, cli, write, commit };
}
const m = (name) => `${MIGRATION_DIRECTORY}/${name}`;
const V1 = m("V1__initial_schema.sql");
const V2 = m("V2__structure_runs.sql");
const base = () => new Map([[V1, "a1"], [V2, "b2"], ["backend/build.gradle", "c3"], [m("README.md"), "d4"]]);
const withHead = (change) => { const head = base(); change(head); return head; };

test("recognizes only versioned migration files under the migration directory", () => {
  assert.equal(isMigrationPath(V1), true);
  assert.equal(isMigrationPath(m("V30__memory_insight_input_snapshots.sql")), true);
  assert.equal(isMigrationPath(m("nested/V2_1__x.sql")), true);
  for (const path of [m("R__views.sql"), m("README.md"), m("V1_initial.sql"), m("V1__x.sql.bak"), "backend/V1__x.sql", "db/migration/V1__x.sql"]) {
    assert.equal(isMigrationPath(path), false, path);
  }
});

test("an unchanged tree or added migrations pass", () => {
  assert.deepEqual(findMigrationViolations(base(), base()), []);
  assert.deepEqual(findMigrationViolations(base(), withHead((head) => head.set(m("V3__new.sql"), "e5"))), []);
  // 기존 migration과 내용이 같은 새 파일도 추가일 뿐이다.
  assert.deepEqual(findMigrationViolations(base(), withHead((head) => head.set(m("V3__copy.sql"), "a1"))), []);
});

test("a modified migration is a violation", () => {
  assert.deepEqual(findMigrationViolations(base(), withHead((head) => head.set(V1, "zz"))), [{ kind: "modified", path: V1 }]);
});

test("a deleted migration is a violation", () => {
  assert.deepEqual(findMigrationViolations(base(), withHead((head) => head.delete(V2))), [{ kind: "deleted", path: V2 }]);
});

test("a renamed migration is reported with its new path", () => {
  const renamed = withHead((head) => { head.delete(V2); head.set(m("V3__structure_runs.sql"), "b2"); });
  assert.deepEqual(findMigrationViolations(base(), renamed), [{ kind: "renamed", path: V2, to: m("V3__structure_runs.sql") }]);
  // migration이 아닌 이름으로 옮기면 migration 목록에서 사라진 것이므로 삭제로 본다.
  const hidden = withHead((head) => { head.delete(V2); head.set(m("V2__structure_runs.sql.bak"), "b2"); });
  assert.deepEqual(findMigrationViolations(base(), hidden), [{ kind: "deleted", path: V2 }]);
});

test("changes outside versioned migrations are ignored", () => {
  const head = withHead((entries) => {
    entries.set("backend/build.gradle", "changed");
    entries.delete(m("README.md"));
    entries.set(m("R__views.sql"), "f6");
  });
  assert.deepEqual(findMigrationViolations(base(), head), []);
  const baseWithRepeatable = new Map([...base(), [m("R__views.sql"), "f6"]]);
  assert.deepEqual(findMigrationViolations(baseWithRepeatable, base()), []);
});

test("reports several violations in path order and formats them", () => {
  const head = withHead((entries) => { entries.set(V2, "zz"); entries.delete(V1); });
  const violations = findMigrationViolations(base(), head);
  assert.deepEqual(violations.map((violation) => violation.kind), ["deleted", "modified"]);
  assert.equal(formatViolation(violations[0]), `삭제: ${V1}`);
  assert.equal(formatViolation(violations[1]), `수정: ${V2}`);
  assert.equal(formatViolation({ kind: "renamed", path: V1, to: V2 }), `rename: ${V1} -> ${V2}`);
});

test("parses ls-tree output and parses arguments", () => {
  const output = [
    `100644 blob ${"a".repeat(40)}\t${V1}`,
    `100755 blob ${"b".repeat(40)}\t${m("V2__a b.sql")}`,
    `160000 commit ${"c".repeat(40)}\tsub`,
    "",
  ].join("\0");
  assert.deepEqual([...parseLsTree(output)], [[V1, "a".repeat(40)], [m("V2__a b.sql"), "b".repeat(40)]]);
  assert.deepEqual(parseArgs([]), { base: null });
  assert.deepEqual(parseArgs(["--base", "abc"]), { base: "abc" });
  for (const argv of [["--base"], ["--base", "--x"], ["abc"], ["--base", "a", "b"]]) assert.equal(parseArgs(argv).error, true, argv.join(" "));
});

test("CLI compares a base ref with HEAD in a real repository", (t) => {
  const { repo, cli, write, commit } = tempRepo(t);
  write(V1, "create table a();\n");
  const baseSha = commit("base");

  const skipped = cli();
  assert.equal(skipped.status, 0);
  assert.match(skipped.stdout, /origin\/main이 없어 건너뜁니다/);
  assert.equal(cli("--base", "missing-ref").status, 1);

  write(m("V2__b.sql"), "create table b();\n");
  commit("add migration");
  const added = cli("--base", baseSha);
  assert.equal(added.status, 0, added.stderr);

  write(V1, "create table a(id int);\n");
  commit("modify migration");
  const modified = cli("--base", baseSha);
  assert.equal(modified.status, 1);
  assert.match(modified.stderr, new RegExp(`수정: ${V1}`));

  unlinkSync(join(repo, V1));
  commit("delete migration");
  const deleted = cli("--base", baseSha);
  assert.equal(deleted.status, 1);
  assert.match(deleted.stderr, new RegExp(`삭제: ${V1}`));
});

test("isMigrationPath accepts only git-style paths with the exact directory and upper-case V prefix", () => {
  for (const path of [
    m("v1__lower.sql"),
    "backend/src/main/resources/db/migration-old/V1__x.sql",
    MIGRATION_DIRECTORY.replaceAll("/", "\\") + "\\V1__x.sql",
    `${MIGRATION_DIRECTORY}/V1__x.SQL`,
    `${MIGRATION_DIRECTORY}/V1__x.sql/`,
  ]) assert.equal(isMigrationPath(path), false, path);
});

test("parseLsTree ignores malformed records and non-blob entries", () => {
  assert.deepEqual([...parseLsTree("")], []);
  const output = [`040000 tree ${"d".repeat(40)}\t${m("nested")}`, "garbage-without-tab", `100644 blob ${"e".repeat(40)}\t${V1}`].join("\0");
  assert.deepEqual([...parseLsTree(output)], [[V1, "e".repeat(40)]]);
});

test("renames into a subdirectory and duplicate contents are still violations", () => {
  const moved = withHead((head) => { head.delete(V1); head.set(m("archive/V1__initial_schema.sql"), "a1"); });
  assert.deepEqual(findMigrationViolations(base(), moved), [{ kind: "renamed", path: V1, to: m("archive/V1__initial_schema.sql") }]);
  // 내용이 같은 두 migration을 지우고 한 파일만 남기면 둘 다 위반이다. 어느 경로가 rename 대상인지는 정보일 뿐이다.
  const twins = new Map([[V1, "same"], [V2, "same"]]);
  const merged = new Map([[m("V3__merged.sql"), "same"]]);
  assert.deepEqual(findMigrationViolations(twins, merged).map((violation) => [violation.kind, violation.path]),
    [["renamed", V1], ["renamed", V2]]);
});

test("CLI rejects bad arguments and directories outside Git", (t) => {
  const outside = mkdtempSync(join(tmpdir(), "check-migrations-outside-"));
  t.after(() => rmSync(outside, { recursive: true, force: true }));
  const env = { ...gitEnv(), GIT_CEILING_DIRECTORIES: dirname(outside) };
  const usage = spawnSync(process.execPath, [SCRIPT, "--base"], { cwd: outside, encoding: "utf8", env });
  assert.equal(usage.status, 2);
  assert.match(usage.stderr, /Usage: node scripts\/check-migrations\.mjs/);
  const notGit = spawnSync(process.execPath, [SCRIPT], { cwd: outside, encoding: "utf8", env });
  assert.equal(notGit.status, 1);
  assert.match(notGit.stderr, /Git 저장소를 확인할 수 없습니다/);
});

test("CLI without --base compares HEAD with its merge-base on origin/main", (t) => {
  const { git, cli, write, commit } = tempRepo(t);
  write(V1, "create table a();\n");
  const mainSha = commit("base");
  git("update-ref", "refs/remotes/origin/main", mainSha);
  write(m("V2__b.sql"), "create table b();\n");
  commit("add migration");
  const added = cli();
  assert.equal(added.status, 0, added.stderr);
  assert.match(added.stdout, new RegExp(`merge-base\\(HEAD, origin/main\\) \\(${mainSha.slice(0, 12)}\\)`));

  // origin/main이 앞서 나가도 비교 기준은 merge-base라서 main 쪽의 새 migration은 이 branch의 삭제로 보이지 않는다.
  git("checkout", "-q", "-b", "upstream", mainSha);
  write(m("V3__main_only.sql"), "create table c();\n");
  git("update-ref", "refs/remotes/origin/main", commit("main moves on"));
  git("checkout", "-q", "-");
  assert.equal(cli().status, 0);

  write(V1, "create table a(id int);\n");
  commit("modify");
  const modified = cli();
  assert.equal(modified.status, 1);
  assert.match(modified.stderr, new RegExp(`수정: ${V1}`));
  assert.match(modified.stderr, /새 V<번호>__<설명>\.sql migration을 추가하세요/);
});

test("CLI reports a rename with its target and ignores uncommitted changes", (t) => {
  const { repo, cli, write, commit } = tempRepo(t);
  write(V1, "create table a();\n");
  const baseSha = commit("base");
  // 미커밋 변경은 검사하지 않는다(스크립트 머리 주석). CI가 commit 기준으로 다시 검사한다.
  write(V1, "create table a(changed int);\n");
  assert.equal(cli("--base", baseSha).status, 0);
  write(V1, "create table a();\n");
  renameSync(join(repo, V1), join(repo, m("V9__initial_schema.sql")));
  commit("rename");
  const renamed = cli("--base", baseSha);
  assert.equal(renamed.status, 1);
  assert.match(renamed.stderr, new RegExp(`rename: ${V1} -> ${m("V9__initial_schema.sql")}`));
  assert.match(renamed.stderr, /기존 Flyway migration 1개가 변경되었습니다/);
});
