import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, unlinkSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import {
  MIGRATION_DIRECTORY, findMigrationViolations, formatViolation, isMigrationPath, parseArgs, parseLsTree,
} from "./check-migrations.mjs";

const SCRIPT = join(dirname(fileURLToPath(import.meta.url)), "check-migrations.mjs");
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
  const repo = mkdtempSync(join(tmpdir(), "check-migrations-"));
  t.after(() => rmSync(repo, { recursive: true, force: true }));
  const git = (...args) => {
    const identity = ["-c", "user.name=test", "-c", "user.email=test@example.com", "-c", "commit.gpgsign=false"];
    const result = spawnSync("git", [...identity, ...args], { cwd: repo, encoding: "utf8" });
    assert.equal(result.status, 0, result.stderr);
    return result.stdout.trim();
  };
  const cli = (...args) => spawnSync(process.execPath, [SCRIPT, ...args], { cwd: repo, encoding: "utf8" });
  const write = (path, content) => { mkdirSync(dirname(join(repo, path)), { recursive: true }); writeFileSync(join(repo, path), content); };
  const commit = (message) => { git("add", "-A"); git("commit", "-q", "-m", message); return git("rev-parse", "HEAD"); };

  git("init", "-q");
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
