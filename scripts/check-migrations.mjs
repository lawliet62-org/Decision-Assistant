// base에 있던 Flyway versioned migration(V*__*.sql)이 HEAD에서 수정·삭제·rename되었는지 검사한다. 새 파일 추가는 허용한다.
// `--base <ref>`는 그 ref와 HEAD를 비교하고 ref를 해석할 수 없으면 실패한다.
// 인자가 없으면 `git merge-base HEAD origin/main`을 base로 쓰고, origin/main이 없으면 안내만 출력하고 통과한다(로컬 편의용).
// 작업 트리와 index의 미커밋 변경은 검사하지 않는다.
import { spawnSync } from "node:child_process";
import { resolve } from "node:path";
import process from "node:process";
import { fileURLToPath } from "node:url";

export const MIGRATION_DIRECTORY = "backend/src/main/resources/db/migration";
const MIGRATION_FILE = /^V[^/]*__[^/]*\.sql$/;

export function isMigrationPath(path) {
  if (!path.startsWith(`${MIGRATION_DIRECTORY}/`)) return false;
  return MIGRATION_FILE.test(path.slice(path.lastIndexOf("/") + 1));
}

// `git ls-tree -r -z <rev>` 출력을 path→blob id 맵으로 바꾼다.
export function parseLsTree(output) {
  const entries = new Map();
  for (const record of output.split("\0")) {
    if (!record) continue;
    const tab = record.indexOf("\t");
    if (tab < 0) continue;
    const [, type, object] = record.slice(0, tab).split(" ");
    if (type === "blob") entries.set(record.slice(tab + 1), object);
  }
  return entries;
}

// base·head의 path→blob id 맵을 받아 base에 있던 migration의 위반을 path 순으로 반환한다.
// 같은 blob이 head의 새 migration 경로에 있으면 rename, 없으면 삭제로 분류한다. 추가와 migration 밖 파일은 무시한다.
export function findMigrationViolations(base, head) {
  const added = new Map();
  for (const [path, blob] of head) {
    if (isMigrationPath(path) && !base.has(path) && !added.has(blob)) added.set(blob, path);
  }
  const violations = [];
  for (const [path, blob] of base) {
    if (!isMigrationPath(path)) continue;
    if (!head.has(path)) {
      const to = added.get(blob);
      violations.push(to ? { kind: "renamed", path, to } : { kind: "deleted", path });
    } else if (head.get(path) !== blob) {
      violations.push({ kind: "modified", path });
    }
  }
  return violations.sort((a, b) => (a.path < b.path ? -1 : a.path > b.path ? 1 : 0));
}

export function formatViolation(violation) {
  if (violation.kind === "renamed") return `rename: ${violation.path} -> ${violation.to}`;
  return `${violation.kind === "deleted" ? "삭제" : "수정"}: ${violation.path}`;
}

function git(args, cwd) {
  const result = spawnSync("git", args, { cwd, encoding: "utf8", maxBuffer: 64 * 1024 * 1024 });
  if (result.error) return { ok: false, stdout: "", error: result.error.message };
  return { ok: result.status === 0, stdout: result.stdout, error: (result.stderr || "").trim() };
}

function resolveCommit(ref, cwd) {
  const result = git(["rev-parse", "--verify", "--quiet", `${ref}^{commit}`], cwd);
  return result.ok ? result.stdout.trim() : null;
}

function listMigrations(commit, cwd) {
  const result = git(["ls-tree", "-r", "-z", "--full-tree", commit, "--", MIGRATION_DIRECTORY], cwd);
  if (!result.ok) return { error: result.error.split(/\r?\n/)[0] || "알 수 없는 오류" };
  return { entries: parseLsTree(result.stdout) };
}

export function parseArgs(argv) {
  if (argv.length === 0) return { base: null };
  if (argv.length === 2 && argv[0] === "--base" && argv[1] && !argv[1].startsWith("-")) return { base: argv[1] };
  return { error: true };
}

export function main(argv = process.argv.slice(2), { cwd = process.cwd() } = {}) {
  const args = parseArgs(argv);
  if (args.error) {
    console.error("Usage: node scripts/check-migrations.mjs [--base <ref>]");
    return 2;
  }
  const toplevel = git(["rev-parse", "--show-toplevel"], cwd);
  if (!toplevel.ok) {
    console.error("migration 검사: Git 저장소를 확인할 수 없습니다.");
    return 1;
  }
  const root = toplevel.stdout.trim();

  let baseCommit;
  let baseLabel;
  if (args.base) {
    baseCommit = resolveCommit(args.base, root);
    if (!baseCommit) {
      console.error(`migration 검사: base ref를 해석할 수 없습니다: ${args.base}`);
      return 1;
    }
    baseLabel = args.base;
  } else {
    if (!resolveCommit("origin/main", root)) {
      console.log("migration 검사: origin/main이 없어 건너뜁니다. 비교하려면 --base <ref>를 지정하세요.");
      return 0;
    }
    const mergeBase = git(["merge-base", "HEAD", "origin/main"], root);
    if (!mergeBase.ok) {
      console.log("migration 검사: HEAD와 origin/main의 merge-base를 찾지 못해 건너뜁니다. 비교하려면 --base <ref>를 지정하세요.");
      return 0;
    }
    baseCommit = mergeBase.stdout.trim();
    baseLabel = "merge-base(HEAD, origin/main)";
  }

  const headCommit = resolveCommit("HEAD", root);
  if (!headCommit) {
    console.error("migration 검사: HEAD를 해석할 수 없습니다.");
    return 1;
  }
  const base = listMigrations(baseCommit, root);
  const head = listMigrations(headCommit, root);
  if (base.error || head.error) {
    console.error(`migration 검사: tree를 읽지 못했습니다: ${base.error ?? head.error}`);
    return 1;
  }

  const violations = findMigrationViolations(base.entries, head.entries);
  const range = `${baseLabel} (${baseCommit.slice(0, 12)})..HEAD (${headCommit.slice(0, 12)})`;
  if (violations.length === 0) {
    console.log(`migration 검사: 기존 migration 변경 없음, ${range}`);
    return 0;
  }
  console.error(`migration 검사: 기존 Flyway migration ${violations.length}개가 변경되었습니다, ${range}`);
  for (const violation of violations) console.error(`  ${formatViolation(violation)}`);
  console.error("기존 migration은 수정·삭제·rename하지 말고 새 V<번호>__<설명>.sql migration을 추가하세요.");
  return 1;
}

const samePath = (a, b) => (process.platform === "win32" ? a.toLowerCase() === b.toLowerCase() : a === b);
if (process.argv[1] && samePath(fileURLToPath(import.meta.url), resolve(process.argv[1]))) {
  process.exitCode = main();
}
