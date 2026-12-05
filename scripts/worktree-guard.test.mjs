import { test } from "node:test";
import assert from "node:assert/strict";
import { existsSync, mkdtempSync, rmSync, mkdirSync, writeFileSync, readFileSync } from "node:fs";
import { devNull, tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { spawn, spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { acquire, release, response, run, worktree, recordPath } from "./worktree-guard.mjs";
import { commonDirectory, dispatch } from "./worktree-guard-dispatch.mjs";

// 검사 대상 함수는 git을 이 process의 환경으로 실행한다. git hook 안에서 테스트를 돌리면 상속된 GIT_DIR 등이
// 임시 저장소 대신 다른 저장소를 가리키므로 이 test process에서만 지운다.
for (const name of Object.keys(process.env)) if (name.startsWith("GIT_")) delete process.env[name];

test("worktree ownership persists across events and only its owner can release it", () => {
  const dir = mkdtempSync(join(tmpdir(), "guard-"));
  try {
    const root = worktree(process.cwd());
    const first = { cwd: root, session_id: "first", hook_event_name: "SessionStart" };
    assert.deepEqual(run(first, dir), {});
    assert.deepEqual(run({ ...first, hook_event_name: "PreToolUse" }, dir), {});
    assert.equal(run({ ...first, session_id: "other", hook_event_name: "UserPromptSubmit" }, dir).decision, "block");
    assert.equal(run({ ...first, session_id: "other", hook_event_name: "PreToolUse" }, dir).hookSpecificOutput.permissionDecision, "deny");
    run({ ...first, session_id: "other", hook_event_name: "SessionEnd" }, dir);
    assert.equal(acquire(root, "other", dir), false);
    run({ ...first, hook_event_name: "SessionEnd" }, dir);
    assert.equal(acquire(root, "other", dir), true);
    assert.equal(release(root, "other", dir), true);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test("distinct worktrees and subdirectories resolve correctly", () => {
  const dir = mkdtempSync(join(tmpdir(), "guard-git-"));
  try {
    const repo = join(dir, "repo");
    mkdirSync(repo);
    assert.equal(spawnSync("git", ["init", repo], { env: isolatedEnv() }).status, 0);
    assert.equal(spawnSync("git", ["-C", repo, "-c", "user.name=Test", "-c", "user.email=test@example.invalid", "commit", "--allow-empty", "-m", "test"], { env: isolatedEnv() }).status, 0);
    const linked = join(dir, "linked");
    assert.equal(spawnSync("git", ["-C", repo, "worktree", "add", "-b", "other", linked], { env: isolatedEnv() }).status, 0);
    mkdirSync(join(repo, "sub"));
    assert.equal(worktree(repo), worktree(join(repo, "sub")));
    const state = join(dir, "state");
    assert.equal(acquire(worktree(repo), "a", state), true);
    assert.equal(acquire(worktree(linked), "b", state), true);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test("damaged records fail closed and decision shapes match hook events", () => {
  const dir = mkdtempSync(join(tmpdir(), "guard-broken-"));
  try {
    writeFileSync(recordPath("root", dir), "");
    assert.throws(() => acquire("root", "a", dir));
    assert.equal(response("SessionStart", false, "blocked").continue, false);
    assert.equal(response("UserPromptSubmit", false, "blocked").decision, "block");
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test("concurrent processes cannot both acquire the same worktree", async () => {
  const dir = mkdtempSync(join(tmpdir(), "guard-race-"));
  try {
    const moduleUrl = new URL("./worktree-guard.mjs", import.meta.url).href;
    const code = `import { acquire } from ${JSON.stringify(moduleUrl)}; try { console.log(acquire('root', process.argv[1], process.argv[2]) ? 'yes' : 'no'); } catch { console.log('no'); }`;
    const launch = (id) => new Promise((resolve, reject) => {
      const child = spawn(process.execPath, ["--input-type=module", "-e", code, id, dir]);
      let output = "";
      child.stdout.on("data", chunk => { output += chunk; });
      child.on("error", reject);
      child.on("close", () => resolve(output.trim()));
    });
    assert.deepEqual((await Promise.all([launch("a"), launch("b")])).sort(), ["no", "yes"]);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test("configured command passes hook input to Node", () => {
  const dir = mkdtempSync(join(tmpdir(), "guard-command-"));
  try {
    const env = { ...process.env, HOME: dir, USERPROFILE: dir };
    const install = spawnSync(process.execPath, [fileURLToPath(new URL("./install-worktree-guard.mjs", import.meta.url))], { cwd: process.cwd(), env, encoding: "utf8" });
    assert.equal(install.status, 0, install.stderr);
    const config = JSON.parse(readFileSync(join(dir, ".codex", "hooks.json"), "utf8"));
    const handler = config.hooks.SessionStart[0].hooks[0];
    const command = handler.command;
    const result = spawnSync(command, { cwd: process.cwd(), shell: true, env, input: JSON.stringify({ cwd: process.cwd(), session_id: "command-test", hook_event_name: "SessionStart" }), encoding: "utf8" });
    assert.equal(result.status, 0, result.stderr);
    assert.deepEqual(JSON.parse(result.stdout), {});
    assert.equal(acquire(worktree(process.cwd()), "other", join(dir, ".codex", "worktree-guard")), false);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test("installer refuses to overwrite existing user hooks", () => {
  const dir = mkdtempSync(join(tmpdir(), "guard-existing-"));
  try {
    const configDir = join(dir, ".codex"); mkdirSync(configDir);
    const existing = '{"hooks":{}}';
    writeFileSync(join(configDir, "hooks.json"), existing);
    const result = spawnSync(process.execPath, [fileURLToPath(new URL("./install-worktree-guard.mjs", import.meta.url))], { cwd: process.cwd(), env: { ...process.env, HOME: dir, USERPROFILE: dir }, encoding: "utf8" });
    assert.notEqual(result.status, 0);
    assert.equal(readFileSync(join(configDir, "hooks.json"), "utf8"), existing);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test("dispatcher ignores unrelated repositories and preserves linked-worktree identity", () => {
  const dir = mkdtempSync(join(tmpdir(), "guard-dispatch-"));
  try {
    const repo = join(dir, "repo"), unrelated = join(dir, "other"), linked = join(dir, "linked");
    mkdirSync(repo); mkdirSync(unrelated);
    assert.equal(spawnSync("git", ["init", repo], { env: isolatedEnv() }).status, 0);
    assert.equal(spawnSync("git", ["init", unrelated], { env: isolatedEnv() }).status, 0);
    assert.equal(spawnSync("git", ["-C", repo, "-c", "user.name=Test", "-c", "user.email=test@example.invalid", "commit", "--allow-empty", "-m", "test"], { env: isolatedEnv() }).status, 0);
    assert.equal(spawnSync("git", ["-C", repo, "worktree", "add", "-b", "linked", linked], { env: isolatedEnv() }).status, 0);
    const config = join(dir, "repos.json"), state = join(dir, "state");
    writeFileSync(config, JSON.stringify({ commonDirectories: [commonDirectory(repo)] }));
    const input = { cwd: linked, session_id: "a", hook_event_name: "SessionStart" };
    assert.deepEqual(dispatch(input, config, state), {});
    assert.equal(dispatch({ ...input, session_id: "b" }, config, state).continue, false);
    assert.deepEqual(dispatch({ ...input, cwd: unrelated, session_id: "b" }, config, state), {});
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

const guardScript = fileURLToPath(new URL("./worktree-guard.mjs", import.meta.url));
const dispatchScript = fileURLToPath(new URL("./worktree-guard-dispatch.mjs", import.meta.url));
const installScript = fileURLToPath(new URL("./install-worktree-guard.mjs", import.meta.url));
// git hook 안에서 실행돼도 임시 저장소를 쓰도록 GIT_* 상속과 사용자 전역 설정을 끊는다.
const isolatedEnv = (home) => ({
  ...Object.fromEntries(Object.entries(process.env).filter(([name]) => !name.startsWith("GIT_"))),
  GIT_CONFIG_NOSYSTEM: "1", GIT_CONFIG_GLOBAL: devNull, ...(home ? { HOME: home, USERPROFILE: home } : {}),
});
function tempRepo(dir, name = "repo") {
  const repo = join(dir, name);
  mkdirSync(repo);
  assert.equal(spawnSync("git", ["init", "-q", repo], { env: isolatedEnv() }).status, 0);
  return repo;
}

test("release only removes the owner's record and reports a missing record", () => {
  const dir = mkdtempSync(join(tmpdir(), "guard-release-"));
  try {
    assert.equal(release("root", "a", dir), false, "기록이 없으면 false");
    assert.equal(acquire("root", "a", dir), true);
    assert.equal(acquire("root", "a", dir), true, "같은 세션은 다시 획득할 수 있다");
    assert.equal(release("root", "b", dir), false);
    assert.equal(existsSync(recordPath("root", dir)), true, "다른 세션의 해제 시도는 기록을 지우지 않는다");
    const owner = JSON.parse(readFileSync(recordPath("root", dir), "utf8"));
    assert.equal(owner.root, "root");
    assert.equal(owner.session, "a");
    assert.ok(!Number.isNaN(Date.parse(owner.createdAt)));
    // 같은 hash 파일에 다른 root가 기록돼 있으면 소유자로 보지 않는다.
    writeFileSync(recordPath("other-root", dir), JSON.stringify({ root: "root", session: "a" }));
    assert.equal(acquire("other-root", "a", dir), false);
    assert.equal(release("other-root", "a", dir), false);
    assert.equal(release("root", "a", dir), true);
    assert.equal(existsSync(recordPath("root", dir)), false);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test("record paths are stable per root and responses follow each hook event's schema", () => {
  assert.equal(recordPath("/a", "/state"), recordPath("/a", "/state"));
  assert.notEqual(recordPath("/a", "/state"), recordPath("/b", "/state"));
  assert.match(recordPath("/a", "/state"), /[0-9a-f]{64}\.json$/);
  for (const event of ["SessionStart", "PreToolUse", "UserPromptSubmit", "SessionEnd"]) assert.deepEqual(response(event, true, "x"), {});
  assert.deepEqual(response("PreToolUse", false, "busy"),
    { hookSpecificOutput: { hookEventName: "PreToolUse", permissionDecision: "deny", permissionDecisionReason: "busy" } });
  assert.deepEqual(response("UserPromptSubmit", false, "busy"), { decision: "block", reason: "busy" });
  assert.deepEqual(response("SessionStart", false, "busy"), { continue: false, stopReason: "busy", systemMessage: "busy" });
});

test("run requires the hook fields and a Git worktree", () => {
  const dir = mkdtempSync(join(tmpdir(), "guard-input-"));
  try {
    const complete = { cwd: process.cwd(), session_id: "s", hook_event_name: "SessionStart" };
    for (const field of Object.keys(complete)) {
      assert.throws(() => run({ ...complete, [field]: "" }, join(dir, "state")), /필수 Hook 입력/, field);
    }
    // 임시 디렉터리가 다른 Git 작업 트리 안에 있어도 그 저장소를 찾지 않도록 탐색 상한을 둔다.
    const ceiling = process.env.GIT_CEILING_DIRECTORIES;
    process.env.GIT_CEILING_DIRECTORIES = dirname(dir);
    try {
      assert.throws(() => worktree(dir), /Git worktree를 확인할 수 없습니다/);
    } finally {
      if (ceiling === undefined) delete process.env.GIT_CEILING_DIRECTORIES;
      else process.env.GIT_CEILING_DIRECTORIES = ceiling;
    }
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test("CLI inspect and release act only on the matching session", () => {
  const dir = mkdtempSync(join(tmpdir(), "guard-cli-"));
  try {
    const repo = tempRepo(dir);
    const env = isolatedEnv(dir);
    const cli = (...args) => spawnSync(process.execPath, [guardScript, ...args], { cwd: repo, env, encoding: "utf8" });
    const missing = cli("inspect");
    assert.equal(missing.status, 1, "기록이 없으면 inspect도 실패한다");
    const state = join(dir, ".codex", "worktree-guard");
    assert.equal(acquire(worktree(repo), "owner", state), true);
    const inspected = cli("inspect");
    assert.equal(inspected.status, 0, inspected.stderr);
    assert.equal(JSON.parse(inspected.stdout).session, "owner");
    for (const args of [["release"], ["release", "intruder"]]) {
      const refused = cli(...args);
      assert.equal(refused.status, 1);
      assert.match(refused.stderr, /세션 ID가 점유 기록과 일치하지 않습니다/);
    }
    assert.equal(acquire(worktree(repo), "intruder", state), false);
    const released = cli("release", "owner");
    assert.equal(released.status, 0, released.stderr);
    assert.equal(acquire(worktree(repo), "intruder", state), true);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test("hook CLIs fail closed on unreadable input or configuration", () => {
  const dir = mkdtempSync(join(tmpdir(), "guard-fail-"));
  try {
    const repo = tempRepo(dir);
    const env = isolatedEnv(dir);
    const hook = (script, input) => {
      const result = spawnSync(process.execPath, [script], { cwd: repo, env, input, encoding: "utf8" });
      assert.equal(result.status, 0, result.stderr);
      return JSON.parse(result.stdout);
    };
    const invalid = hook(guardScript, "not json");
    assert.equal(invalid.continue, false);
    assert.match(invalid.stopReason, /워크트리 점유를 확인하지 못했습니다/);
    const missingField = hook(guardScript, JSON.stringify({ cwd: repo, hook_event_name: "PreToolUse" }));
    assert.equal(missingField.hookSpecificOutput.permissionDecision, "deny");
    // 설정 파일이 없거나 손상되면 적용 대상을 판단할 수 없으므로 막는다(docs/development.md Codex CLI worktree guard).
    const input = JSON.stringify({ cwd: repo, session_id: "s", hook_event_name: "UserPromptSubmit" });
    const noConfig = hook(dispatchScript, input);
    assert.equal(noConfig.decision, "block");
    assert.match(noConfig.reason, /워크트리 보호 설정 오류/);
    mkdirSync(join(dir, ".codex"));
    writeFileSync(join(dir, ".codex", "worktree-guard-repos.json"), JSON.stringify({ commonDirectories: "not-array" }));
    assert.match(hook(dispatchScript, input).reason, /저장소 설정이 올바르지 않습니다/);
    assert.throws(() => dispatch(JSON.parse(input), join(dir, ".codex", "worktree-guard-repos.json"), join(dir, "state")), /저장소 설정/);
    assert.throws(() => dispatch(JSON.parse(input), join(dir, "missing.json"), join(dir, "state")), /ENOENT/);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test("installer keeps registered repositories without duplicates and rejects damaged settings", () => {
  const dir = mkdtempSync(join(tmpdir(), "guard-reinstall-"));
  try {
    const first = tempRepo(dir, "first");
    const second = tempRepo(dir, "second");
    const outside = join(dir, "outside");
    mkdirSync(outside);
    const env = { ...isolatedEnv(dir), GIT_CEILING_DIRECTORIES: dir };
    const install = (cwd) => spawnSync(process.execPath, [installScript], { cwd, env, encoding: "utf8" });
    for (const cwd of [first, first, second]) assert.equal(install(cwd).status, 0);
    const config = JSON.parse(readFileSync(join(dir, ".codex", "worktree-guard-repos.json"), "utf8"));
    assert.deepEqual(config.commonDirectories, [commonDirectory(first), commonDirectory(second)]);
    const hooks = JSON.parse(readFileSync(join(dir, ".codex", "hooks.json"), "utf8"));
    assert.equal(hooks.description, "worktree-guard managed hooks");
    assert.deepEqual(Object.keys(hooks.hooks), ["SessionStart", "UserPromptSubmit", "PreToolUse", "SessionEnd"]);
    assert.equal(hooks.hooks.SessionEnd[0].hooks[0].timeout, 3);
    assert.equal(hooks.hooks.PreToolUse[0].hooks[0].timeout, undefined);
    for (const file of ["worktree-guard.mjs", "worktree-guard-dispatch.mjs"]) {
      assert.equal(readFileSync(join(dir, ".codex", "worktree-guard-runtime", file), "utf8"), readFileSync(new URL(`./${file}`, import.meta.url), "utf8"));
    }
    const notGit = install(outside);
    assert.notEqual(notGit.status, 0);
    assert.match(notGit.stderr, /Git 저장소에서 실행해야 합니다/);
    writeFileSync(join(dir, ".codex", "worktree-guard-repos.json"), JSON.stringify({ commonDirectories: {} }));
    const damaged = install(first);
    assert.notEqual(damaged.status, 0);
    assert.match(damaged.stderr, /저장소 설정이 올바르지 않습니다/);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});
