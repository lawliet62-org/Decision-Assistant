import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { existsSync, mkdtempSync, rmSync } from "node:fs";
import { devNull, tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import {
  buildHookMessage, decideWorktree, defaultAirRoot, hookOutput, isCloudSession, isRegenerable, main, normalizePath,
  parseStatus, parseWorktreeList, preStatusKeepReason, redact, statusKeepReason, validatePrList, worktreeLocation,
} from "./cleanup-merged-worktrees.mjs";

const MAIN = "C:/Repo/Decision-Assistant";
const AIR = "C:/Users/me/.air/worktrees/temporary";
const HEAD = "a".repeat(40);
const worktree = (overrides = {}) => ({
  path: `${MAIN}/.worktrees/feature`, head: HEAD, branch: "feat/x",
  detached: false, bare: false, locked: false, prunable: false, ...overrides,
});
const merged = { number: 10, state: "MERGED", headRefName: "feat/x", headRefOid: HEAD };
const clean = { changes: [], ignored: [] };
const input = (overrides = {}) => ({
  worktree: worktree(), mainCheckout: MAIN, currentToplevel: `${MAIN}/.worktrees/current`,
  prs: [merged], status: clean, airRoot: AIR, caseInsensitive: true, ...overrides,
});
const airInput = (overrides = {}) => input({ worktree: worktree({ path: `${AIR}/decision-assistant-fox` }), ...overrides });

test("removes a clean managed worktree whose merged PR head matches local HEAD", () => {
  const decision = decideWorktree(input());
  assert.equal(decision.remove, true);
  assert.match(decision.reason, /#10/);
  assert.equal(decideWorktree(input({ worktree: worktree({ path: `${MAIN}/.claude/worktrees/feature` }) })).remove, true);
});

test("condition 1: only direct children of managed parents qualify", () => {
  for (const path of [
    MAIN,
    "C:/Users/me/.air/worktrees/temporary/decision-assistant-fox",
    `${MAIN}/.worktrees/nested/feature`,
    `${MAIN}/other/feature`,
    "C:/Repo/Decision-Assistant-Other/.worktrees/feature",
  ]) {
    assert.equal(decideWorktree(input({ worktree: worktree({ path }) })).remove, false, path);
  }
  assert.equal(preStatusKeepReason(input({ worktree: worktree({ path: MAIN }) })), "main checkout");
  assert.equal(preStatusKeepReason(input({ worktree: worktree({ detached: true, branch: null }) })), "detached HEAD");
  assert.equal(decideWorktree(input({ worktree: worktree({ locked: true }) })).remove, false);
  assert.equal(decideWorktree(input({ worktree: worktree({ prunable: true }) })).remove, false);
});

test("condition 1: Windows paths compare case- and separator-insensitively", () => {
  const decision = decideWorktree(input({
    worktree: worktree({ path: "c:\\repo\\decision-assistant\\.WORKTREES\\feature\\" }),
    mainCheckout: "C:\\Repo\\Decision-Assistant",
  }));
  assert.equal(decision.remove, true);
  assert.equal(normalizePath("C:\\A\\b\\", false), "C:/A/b");
  assert.equal(normalizePath("C:\\A\\b\\", true), "c:/a/b");
});

test("condition 2: the worktree running the script is kept", () => {
  const reason = preStatusKeepReason(input({ currentToplevel: `${MAIN.toLowerCase()}\\.worktrees\\FEATURE` }));
  assert.equal(reason, "현재 실행 중인 worktree");
});

test("condition 3: only a MERGED PR with the exact head SHA qualifies", () => {
  const other = "b".repeat(40);
  assert.equal(decideWorktree(input({ prs: [] })).remove, false);
  assert.equal(decideWorktree(input({ prs: [{ ...merged, state: "CLOSED" }] })).remove, false);
  assert.equal(decideWorktree(input({ prs: [{ ...merged, state: "OPEN" }] })).remove, false);
  assert.equal(decideWorktree(input({ prs: [{ ...merged, headRefOid: other }] })).remove, false);
  assert.equal(decideWorktree(input({ prs: [{ ...merged, headRefName: "feat/y" }] })).remove, false);
  assert.match(preStatusKeepReason(input({ prs: [{ ...merged, headRefOid: other }] })), /head SHA/);
  const several = [
    { ...merged, number: 1, headRefOid: other },
    { ...merged, number: 2, state: "OPEN" },
    { ...merged, number: 3 },
  ];
  const decision = decideWorktree(input({ prs: several }));
  assert.equal(decision.remove, true);
  assert.match(decision.reason, /#3/);
});

test("condition 4: tracked or untracked changes keep the worktree", () => {
  assert.equal(decideWorktree(input({ status: { changes: ["README.md"], ignored: [] } })).remove, false);
  assert.equal(decideWorktree(input({ status: { changes: [], ignored: [], error: "fatal" } })).remove, false);
  assert.equal(decideWorktree(input({ status: undefined })).remove, false);
  assert.deepEqual(parseStatus(" M a.txt\0?? new/\0R  to.txt\0from.txt\0!! frontend/node_modules/\0"), {
    changes: ["a.txt", "new/", "to.txt"], ignored: ["frontend/node_modules/"],
  });
});

test("condition 5: only regenerable ignored entries are allowed", () => {
  for (const path of [
    "frontend/node_modules/", "frontend/.next/", "backend/build/", "frontend/out/", "frontend/coverage/",
    "backend/.gradle/", "frontend/test-results/", "frontend/playwright-report/", "frontend/tsconfig.tsbuildinfo",
    "frontend/next-env.d.ts", "scripts/__pycache__/", ".claude/settings.local.json", "frontend/node_modules/x/y.js",
    ".idea/", "backend/.idea/workspace.xml", "decision-assistant.iml", "backend/backend.iml",
  ]) assert.equal(isRegenerable(path), true, path);
  for (const path of ["backend/.env", "frontend/.env.local", ".env", "local-notes/", ".iml/", "build", "notes/out.txt"]) {
    assert.equal(isRegenerable(path), false, path);
  }
  const reason = statusKeepReason({ changes: [], ignored: ["frontend/node_modules/", "backend/.env"] });
  assert.match(reason, /backend\/\.env/);
  assert.equal(decideWorktree(input({ status: { changes: [], ignored: ["backend/.env"] } })).remove, false);
  assert.equal(decideWorktree(input({ status: { changes: [], ignored: ["frontend/node_modules/", "backend/build/"] } })).remove, true);
});

test("Air: only direct children of the Air root are classified as Air worktrees", () => {
  assert.equal(worktreeLocation(airInput()), "air");
  assert.equal(worktreeLocation(input({ worktree: worktree({ path: "c:\\users\\ME\\.AIR\\worktrees\\Temporary\\fox\\" }) })), "air");
  for (const path of [
    AIR,
    `${AIR}/fox/.worktrees/nested`,
    `${AIR}/fox/nested`,
    "C:/Users/me/.air/worktrees/fox",
    "C:/Users/me/.air/worktrees/temporary-other/fox",
    "C:/Users/other/.air/worktrees/temporary/fox",
  ]) {
    assert.equal(worktreeLocation(input({ worktree: worktree({ path }) })), null, path);
    const decision = decideWorktree(input({ worktree: worktree({ path }) }));
    assert.equal(decision.remove, false, path);
    assert.equal(decision.air, undefined, path);
  }
  assert.equal(worktreeLocation(airInput({ airRoot: undefined })), null);
  assert.equal(normalizePath(defaultAirRoot("C:\\Users\\me"), true), "c:/users/me/.air/worktrees/temporary");
});

test("Air: a merged clean worktree is reported as ready, a merged dirty one as dirty", () => {
  const ready = decideWorktree(airInput());
  assert.equal(ready.remove, false);
  assert.equal(ready.air, "ready");
  assert.equal(ready.pr, 10);
  const dirty = decideWorktree(airInput({ status: { changes: ["README.md"], ignored: [] } }));
  assert.equal(dirty.air, "dirty");
  assert.equal(decideWorktree(airInput({ status: { changes: [], ignored: ["backend/.env"] } })).air, "dirty");
  assert.equal(decideWorktree(airInput({ status: { changes: [], ignored: ["frontend/node_modules/"] } })).air, "ready");
});

test("Air: worktrees without an exact merged head, detached or unchecked are not reported", () => {
  for (const overrides of [
    { prs: [] },
    { prs: [{ ...merged, state: "OPEN" }] },
    { prs: [{ ...merged, headRefOid: "b".repeat(40) }] },
    { worktree: worktree({ path: `${AIR}/fox`, detached: true, branch: null }) },
    { status: undefined },
    { status: { changes: [], ignored: [], error: "fatal" } },
  ]) {
    const decision = decideWorktree(airInput(overrides));
    assert.equal(decision.remove, false);
    assert.equal(decision.air, undefined);
  }
});

test("Air: decideWorktree never removes an Air worktree", () => {
  const statuses = [clean, { changes: ["a"], ignored: [] }, { changes: [], ignored: ["x/.env"] }, { changes: [], ignored: [], error: "e" }, undefined];
  const prLists = [[merged], [], [{ ...merged, state: "CLOSED" }], [{ ...merged, headRefOid: "c".repeat(40) }]];
  for (const status of statuses) {
    for (const prs of prLists) {
      for (const flags of [{}, { locked: true }, { prunable: true }, { detached: true }]) {
        const decision = decideWorktree(airInput({ status, prs, worktree: worktree({ path: `${AIR}/fox`, ...flags }) }));
        assert.equal(decision.remove, false);
      }
    }
  }
});

test("hook message summarizes removals and Air notices, or is empty", () => {
  assert.equal(buildHookMessage({}), null);
  assert.equal(hookOutput(null), null);
  assert.equal(buildHookMessage({ removed: 2, failed: 0 }), "worktree 정리: 2개 삭제, 실패 0개.");
  const airReady = ["a", "b", "c", "d", "e", "f", "g"].map((name, index) => ({ name, pr: index + 1 }));
  const message = buildHookMessage({ airReady, airDirty: [{ name: "young-parrot", pr: 85 }] });
  assert.equal(message, "Air 세션 완료로 정리 가능: a(#1), b(#2), c(#3), d(#4), e(#5) 외 2개 / merge됐지만 로컬 변경 있음: young-parrot(#85)");
  assert.match(buildHookMessage({ removed: 1, failed: 1, logFile: "L" }), /실패 1개\. 상세: L$/);
  assert.equal(buildHookMessage({ error: "PR 조회 실패", logFile: "L" }), "worktree 정리: PR 조회 실패 상세: L");
  const line = hookOutput(message);
  assert.equal(line.includes("\n"), false);
  assert.deepEqual(JSON.parse(line), { systemMessage: message });
});

test("parses git worktree porcelain output", () => {
  const output = [
    `worktree ${MAIN}`, `HEAD ${HEAD}`, "branch refs/heads/main", "",
    `worktree ${MAIN}/.worktrees/a b`, `HEAD ${HEAD}`, "detached", "",
    `worktree ${MAIN}/.worktrees/c`, `HEAD ${HEAD}`, "branch refs/heads/feat/c", "locked reason", "",
  ].join("\n");
  const parsed = parseWorktreeList(output);
  assert.equal(parsed.length, 3);
  assert.equal(parsed[0].branch, "main");
  assert.equal(parsed[1].path, `${MAIN}/.worktrees/a b`);
  assert.equal(parsed[1].detached, true);
  assert.equal(parsed[2].branch, "feat/c");
  assert.equal(parsed[2].locked, true);
});

test("validates PR list shape and redacts secrets", () => {
  assert.equal(validatePrList([merged]), true);
  assert.equal(validatePrList({}), false);
  assert.equal(validatePrList([{ number: 1 }]), false);
  assert.equal(redact("token ghs_abc123DEF and eyJhbGci.eyJzdWIi.sig"), "token [REDACTED] and [REDACTED]");
});

test("cloud session detection requires CLAUDE_CODE_REMOTE to be exactly true", () => {
  assert.equal(isCloudSession({ CLAUDE_CODE_REMOTE: "true" }), true);
  for (const value of [undefined, "", "false", "1", "TRUE", " true"]) {
    assert.equal(isCloudSession({ CLAUDE_CODE_REMOTE: value }), false, String(value));
  }
});

test("hook mode in a cloud session exits silently before any work; --apply and dry run are unchanged", (t) => {
  const output = [];
  t.mock.method(console, "log", (...args) => output.push(args.join(" ")));
  t.mock.method(console, "error", (...args) => output.push(args.join(" ")));
  const cloud = { CLAUDE_CODE_REMOTE: "true" };
  // 알 수 없는 인자는 hook이 아니면 usage(exit 2)를 출력하므로, 인자 검사 전에 끝났는지 부작용 없이 확인할 수 있다.
  assert.equal(main(["--hook"], cloud), 0);
  assert.equal(main(["--hook", "--unknown"], cloud), 0);
  assert.deepEqual(output, []);
  assert.equal(main(["--apply", "--unknown"], cloud), 2);
  assert.equal(main(["--unknown"], cloud), 2);
  assert.equal(output.length, 2);
});

test("POSIX paths are compared case-sensitively", () => {
  const posix = { mainCheckout: "/home/me/repo", caseInsensitive: false, airRoot: "/home/me/.air/worktrees/temporary" };
  assert.equal(worktreeLocation({ ...posix, worktree: worktree({ path: "/home/me/repo/.worktrees/feature" }) }), "managed");
  assert.equal(worktreeLocation({ ...posix, worktree: worktree({ path: "/home/me/repo/.Worktrees/feature" }) }), null);
  assert.equal(worktreeLocation({ ...posix, worktree: worktree({ path: "/home/me/Repo/.worktrees/feature" }) }), null);
  assert.equal(worktreeLocation({ ...posix, worktree: worktree({ path: "/home/me/repo/" }) }), "main");
  const decision = decideWorktree(input({ ...posix, worktree: worktree({ path: "/home/me/repo/.claude/worktrees/x" }),
    currentToplevel: "/home/me/repo/.claude/worktrees/X" }));
  assert.equal(decision.remove, true, "대소문자가 다른 경로는 현재 worktree가 아니다");
});

test("keep reasons name the blocking condition in order", () => {
  assert.equal(preStatusKeepReason(input({ worktree: worktree({ bare: true, path: MAIN }) })), "bare 저장소");
  assert.equal(preStatusKeepReason(input({ worktree: worktree({ locked: true }) })), "locked worktree");
  assert.equal(preStatusKeepReason(input({ worktree: worktree({ prunable: true }) })), "디렉터리가 없는 prunable worktree");
  assert.equal(preStatusKeepReason(input({ worktree: worktree({ head: null }) })), "HEAD를 알 수 없음");
  assert.equal(preStatusKeepReason(input({ worktree: worktree({ branch: null }) })), "detached HEAD");
  assert.equal(preStatusKeepReason(input({ prs: [] })), "같은 branch 이름의 PR 없음");
  assert.match(preStatusKeepReason(input({ worktree: worktree({ path: `${MAIN}/other/x` }) })), /관리 위치/);
  const other = "b".repeat(40);
  assert.equal(preStatusKeepReason(input({ prs: [{ ...merged, number: 4, headRefOid: other }, { ...merged, number: 5, headRefOid: other }] })),
    "MERGED PR(#4, #5)의 head SHA가 로컬 HEAD와 다름");
  assert.equal(preStatusKeepReason(input({ prs: [{ ...merged, state: "OPEN" }, { ...merged, number: 11, state: "CLOSED" }, { ...merged, number: 12, state: "OPEN" }] })),
    "merge된 PR 없음(OPEN, CLOSED)");
  assert.equal(preStatusKeepReason(input()), null);
});

test("git status parsing skips the source path of renames and copies", () => {
  assert.deepEqual(parseStatus(""), { changes: [], ignored: [] });
  assert.deepEqual(parseStatus("C  copy.txt\0orig.txt\0?? a b.txt\0!! dir with space/\0 D gone.txt\0"), {
    changes: ["copy.txt", "a b.txt", "gone.txt"], ignored: ["dir with space/"],
  });
});

test("worktree porcelain parsing handles CRLF, bare and prunable entries", () => {
  const parsed = parseWorktreeList([
    "worktree C:/Repo/bare.git", "bare", "",
    `worktree ${MAIN}/.worktrees/gone`, `HEAD ${HEAD}`, "branch refs/heads/feat/gone", "prunable gitdir file points to non-existent location", "",
    "HEAD without worktree line", "",
  ].join("\r\n"));
  assert.equal(parsed.length, 2);
  assert.equal(parsed[0].bare, true);
  assert.equal(parsed[0].branch, null);
  assert.equal(parsed[1].prunable, true);
  assert.equal(parsed[1].branch, "feat/gone");
  assert.equal(parsed[1].head, HEAD);
});

test("regenerable checks accept Windows separators and previews truncate long lists", () => {
  assert.equal(isRegenerable("frontend\\node_modules\\x.js"), true);
  assert.equal(isRegenerable(".claude\\settings.local.json"), true);
  assert.equal(isRegenerable(".claude/settings.json"), false);
  assert.equal(isRegenerable("frontend/next-env.d.ts/"), false, "같은 이름의 디렉터리는 생성 파일이 아니다");
  const many = Array.from({ length: 7 }, (_, index) => `f${index}`);
  assert.equal(statusKeepReason({ changes: many, ignored: [] }), "추적 변경 또는 untracked 파일 있음: f0, f1, f2, f3, f4 외 2개");
  assert.equal(statusKeepReason({ changes: [], ignored: ["frontend/node_modules/"] }), null);
});

test("PR list validation and redaction cover every rejected shape and token prefix", () => {
  assert.equal(validatePrList([]), true);
  for (const bad of [[null], [{ ...merged, number: 1.5 }], [{ ...merged, number: "10" }], [{ ...merged, state: null }],
    [{ ...merged, headRefName: 1 }], [{ ...merged, headRefOid: undefined }], "[]"]) assert.equal(validatePrList(bad), false, JSON.stringify(bad));
  for (const token of ["ghp_A1", "gho_B2", "ghu_C3", "ghs_D4", "ghr_E5", "github_pat_11AB_cd"]) {
    assert.equal(redact(`x ${token} y`), "x [REDACTED] y", token);
  }
  assert.equal(redact("ghx_notatoken"), "ghx_notatoken");
  assert.equal(redact(42), "42");
});

test("hook messages cover failures without a log file and dirty-only Air notices", () => {
  assert.equal(buildHookMessage({ removed: 0, failed: 1 }), "worktree 정리: 0개 삭제, 실패 1개.");
  assert.equal(buildHookMessage({ removed: 1, failed: 0, logFile: "L" }), "worktree 정리: 1개 삭제, 실패 0개.", "성공만 있으면 로그 위치를 붙이지 않는다");
  assert.equal(buildHookMessage({ airDirty: [{ name: "fox", pr: 3 }] }), "merge됐지만 로컬 변경 있음: fox(#3)");
  assert.equal(buildHookMessage({ removed: 1, airReady: [{ name: "fox", pr: 3 }] }), "worktree 정리: 1개 삭제, 실패 0개. Air 세션 완료로 정리 가능: fox(#3)");
  assert.equal(buildHookMessage({ error: "실패" }), "worktree 정리: 실패");
});

test("hook mode outside the cloud reports bad arguments only on stderr and never fails the session", (t) => {
  const stdout = [];
  const stderr = [];
  t.mock.method(console, "log", (...args) => stdout.push(args.join(" ")));
  t.mock.method(console, "error", (...args) => stderr.push(args.join(" ")));
  assert.equal(main(["--hook", "--unknown"], {}), 0);
  assert.deepEqual(stdout, []);
  assert.equal(stderr.length, 1);
  assert.match(stderr[0], /Usage/);
});

test("dry run deletes nothing and exits 1 when the PR list cannot be fetched", {
  skip: process.platform === "win32" ? "Windows에서는 실제 GitHub helper를 호출할 수 있어 실행하지 않는다" : false,
}, (t) => {
  const repo = mkdtempSync(join(tmpdir(), "cleanup-worktrees-"));
  t.after(() => rmSync(repo, { recursive: true, force: true }));
  const env = { ...Object.fromEntries(Object.entries(process.env).filter(([name]) => !name.startsWith("GIT_") && name !== "CLAUDE_CODE_REMOTE")),
    GIT_CONFIG_NOSYSTEM: "1", GIT_CONFIG_GLOBAL: devNull };
  const git = (...args) => assert.equal(spawnSync("git", ["-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", ...args],
    { cwd: repo, env, encoding: "utf8" }).status, 0, args.join(" "));
  git("init", "-q");
  git("commit", "-q", "--allow-empty", "-m", "base");
  git("worktree", "add", "-q", "-b", "feat/x", join(repo, ".worktrees", "feature"));
  const script = fileURLToPath(new URL("./cleanup-merged-worktrees.mjs", import.meta.url));
  for (const args of [[], ["--apply"]]) {
    const result = spawnSync(process.execPath, [script, ...args], { cwd: repo, env, encoding: "utf8" });
    assert.equal(result.status, 1, result.stderr);
    assert.match(result.stdout, /GitHub helper를 찾을 수 없습니다/);
    assert.match(result.stdout, /PR 조회에 실패해 아무것도 삭제하지 않았습니다\./);
    assert.ok(existsSync(join(repo, ".worktrees", "feature")), args.join(" "));
  }
  assert.equal(existsSync(join(repo, ".git", "worktree-cleanup.log")), false, "hook이 아니면 로그 파일을 쓰지 않는다");
});
