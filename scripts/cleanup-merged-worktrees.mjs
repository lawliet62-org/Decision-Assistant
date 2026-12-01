// PR이 merge된 로컬 worktree를 정리한다. 기본은 dry run이며 `--apply`일 때만 삭제한다.
// `--hook`은 `--apply`와 같지만 보고할 것이 있을 때만 `{"systemMessage": ...}` JSON 한 줄을 출력하고
// 상세 결과를 공통 Git 디렉터리의 로그에 남긴다. JetBrains Air worktree는 지우지 않고 알리기만 한다.
// Claude Code cloud 세션(`CLAUDE_CODE_REMOTE=true`)의 `--hook`은 일회성 container라 정리할 것이 없으므로 아무것도 하지 않고 끝낸다.
import { spawnSync } from "node:child_process";
import { appendFileSync, existsSync } from "node:fs";
import { homedir } from "node:os";
import { basename, dirname, join, resolve } from "node:path";
import process from "node:process";
import { fileURLToPath } from "node:url";

export const REPOSITORY = "lawliet62-org/Decision-Assistant";
export const AGENT_HELPER = "C:\\Users\\dlwld\\Tools\\github-agent\\agent.ps1";
export const MANAGED_PARENTS = [".worktrees", ".claude/worktrees"];
const REGENERABLE_DIRECTORIES = new Set(["node_modules", ".next", "build", "out", "coverage", ".gradle", "test-results", "playwright-report", "__pycache__", ".idea"]);

export function normalizePath(path, caseInsensitive = process.platform === "win32") {
  const normalized = String(path).replace(/\\/g, "/").replace(/\/+/g, "/").replace(/\/$/, "");
  return caseInsensitive ? normalized.toLowerCase() : normalized;
}

export function parseWorktreeList(porcelain) {
  const worktrees = [];
  for (const block of porcelain.split(/\r?\n\r?\n/)) {
    const lines = block.split(/\r?\n/).filter(Boolean);
    if (lines.length === 0) continue;
    const entry = { path: null, head: null, branch: null, detached: false, bare: false, locked: false, prunable: false };
    for (const line of lines) {
      const [key, ...rest] = line.split(" ");
      const value = rest.join(" ");
      if (key === "worktree") entry.path = value;
      else if (key === "HEAD") entry.head = value;
      else if (key === "branch") entry.branch = value.replace(/^refs\/heads\//, "");
      else if (key === "detached") entry.detached = true;
      else if (key === "bare") entry.bare = true;
      else if (key === "locked") entry.locked = true;
      else if (key === "prunable") entry.prunable = true;
    }
    if (entry.path) worktrees.push(entry);
  }
  return worktrees;
}

// `git status --porcelain -z --ignored` 출력을 추적·untracked 변경과 ignored 항목으로 나눈다.
export function parseStatus(output) {
  const changes = [];
  const ignored = [];
  const records = output.split("\0");
  for (let index = 0; index < records.length; index += 1) {
    const record = records[index];
    if (!record) continue;
    const code = record.slice(0, 2);
    const path = record.slice(3);
    if (code === "!!") ignored.push(path);
    else {
      changes.push(path);
      if (code[0] === "R" || code[0] === "C") index += 1;
    }
  }
  return { changes, ignored };
}

export function isRegenerable(path) {
  const normalized = String(path).replace(/\\/g, "/");
  if (normalized === ".claude/settings.local.json") return true;
  const isDirectory = normalized.endsWith("/");
  const segments = normalized.replace(/\/$/, "").split("/");
  const name = segments.at(-1);
  if (!isDirectory && (name.endsWith(".tsbuildinfo") || name.endsWith(".iml") || name === "next-env.d.ts")) return true;
  const directories = isDirectory ? segments : segments.slice(0, -1);
  return directories.some((segment) => REGENERABLE_DIRECTORIES.has(segment));
}

// JetBrains Air가 관리하는 worktree의 부모 디렉터리. Air는 자체 기록으로 worktree를 관리하므로 지우지 않고 알리기만 한다.
export function defaultAirRoot(home = process.env.USERPROFILE || homedir()) {
  return join(home, ".air", "worktrees", "temporary");
}

// worktree 위치를 "main", "managed", "air", null(판정 대상 밖) 중 하나로 분류한다.
export function worktreeLocation({ worktree, mainCheckout, airRoot, caseInsensitive }) {
  const normalize = (path) => normalizePath(path, caseInsensitive);
  const path = normalize(worktree.path);
  const main = normalize(mainCheckout);
  if (path === main) return "main";
  const parent = path.slice(0, path.lastIndexOf("/"));
  if (MANAGED_PARENTS.some((managed) => parent === `${main}/${normalize(managed)}`)) return "managed";
  if (airRoot && parent === normalize(airRoot)) return "air";
  return null;
}

// 위치·branch·PR 조건만 판정한다. 통과하면 null, 아니면 유지 이유를 반환한다.
export function preStatusKeepReason({ worktree, mainCheckout, currentToplevel, prs, airRoot, caseInsensitive }) {
  const normalize = (path) => normalizePath(path, caseInsensitive);
  if (worktree.bare) return "bare 저장소";
  const location = worktreeLocation({ worktree, mainCheckout, airRoot, caseInsensitive });
  if (location === "main") return "main checkout";
  if (!location) return "관리 위치(.worktrees/, .claude/worktrees/)나 Air worktree 위치 바로 아래가 아님";
  if (normalize(worktree.path) === normalize(currentToplevel)) return "현재 실행 중인 worktree";
  if (worktree.detached || !worktree.branch) return "detached HEAD";
  if (worktree.locked) return "locked worktree";
  if (worktree.prunable) return "디렉터리가 없는 prunable worktree";
  if (!worktree.head) return "HEAD를 알 수 없음";
  const sameBranch = prs.filter((pr) => pr.headRefName === worktree.branch);
  if (sameBranch.length === 0) return "같은 branch 이름의 PR 없음";
  if (matchingMergedPr(worktree, prs)) return null;
  const states = [...new Set(sameBranch.map((pr) => pr.state))].join(", ");
  const mergedNumbers = sameBranch.filter((pr) => pr.state === "MERGED").map((pr) => `#${pr.number}`);
  if (mergedNumbers.length > 0) return `MERGED PR(${mergedNumbers.join(", ")})의 head SHA가 로컬 HEAD와 다름`;
  return `merge된 PR 없음(${states})`;
}

export function matchingMergedPr(worktree, prs) {
  return prs.find((pr) => pr.headRefName === worktree.branch && pr.state === "MERGED" && pr.headRefOid === worktree.head) ?? null;
}

// 작업 트리 상태 조건만 판정한다. 통과하면 null, 아니면 유지 이유를 반환한다.
export function statusKeepReason(status) {
  if (status.error) return `git status 실패: ${status.error}`;
  if (status.changes.length > 0) return `추적 변경 또는 untracked 파일 있음: ${preview(status.changes)}`;
  const kept = status.ignored.filter((path) => !isRegenerable(path));
  if (kept.length > 0) return `재생성할 수 없는 ignored 항목 있음: ${preview(kept)}`;
  return null;
}

// 수집한 데이터만으로 삭제 여부를 결정한다. status는 사전 조건을 통과했을 때만 필요하다.
// Air worktree는 remove가 항상 false이고, 알림 대상이면 air에 "ready"(정리 가능) 또는 "dirty"(로컬 변경 있음)를 담는다.
export function decideWorktree(input) {
  const pre = preStatusKeepReason(input);
  if (pre) return { remove: false, reason: pre };
  if (!input.status) return { remove: false, reason: "작업 트리 상태를 확인하지 않음" };
  const pr = matchingMergedPr(input.worktree, input.prs);
  const reason = statusKeepReason(input.status);
  if (worktreeLocation(input) === "air") {
    if (input.status.error) return { remove: false, reason };
    if (reason) return { remove: false, air: "dirty", pr: pr.number, reason: `Air worktree, PR #${pr.number} MERGED이지만 ${reason}` };
    return { remove: false, air: "ready", pr: pr.number, reason: `Air worktree, PR #${pr.number} MERGED, head SHA 일치, 작업 트리 깨끗함. Air에서 세션을 완료해 정리` };
  }
  if (reason) return { remove: false, reason };
  return { remove: true, pr: pr.number, reason: `PR #${pr.number} MERGED, head SHA 일치, 작업 트리 깨끗함` };
}

// `--hook` 모드에서 세션에 전달할 한국어 요약. 보고할 것이 없으면 null.
export function buildHookMessage({ removed = 0, failed = 0, airReady = [], airDirty = [], error = null, logFile = null }) {
  const detail = logFile ? ` 상세: ${logFile}` : "";
  if (error) return `worktree 정리: ${error}${detail}`;
  const parts = [];
  if (removed > 0 || failed > 0) parts.push(`worktree 정리: ${removed}개 삭제, 실패 ${failed}개.${failed > 0 ? detail : ""}`);
  const list = (items) => {
    const shown = items.slice(0, 5).map(({ name, pr }) => `${name}(#${pr})`).join(", ");
    return items.length > 5 ? `${shown} 외 ${items.length - 5}개` : shown;
  };
  const air = [];
  if (airReady.length > 0) air.push(`Air 세션 완료로 정리 가능: ${list(airReady)}`);
  if (airDirty.length > 0) air.push(`merge됐지만 로컬 변경 있음: ${list(airDirty)}`);
  if (air.length > 0) parts.push(air.join(" / "));
  return parts.length > 0 ? parts.join(" ") : null;
}

// Claude Code cloud 세션인지 판정한다. cloud container에는 GitHub helper가 없고 정리할 로컬 worktree도 없다.
export function isCloudSession(env = process.env) {
  return env.CLAUDE_CODE_REMOTE === "true";
}

export function hookOutput(message) {
  return message ? JSON.stringify({ systemMessage: message }) : null;
}

export function validatePrList(value) {
  if (!Array.isArray(value)) return false;
  return value.every((pr) => pr && typeof pr === "object" && Number.isInteger(pr.number)
    && typeof pr.state === "string" && typeof pr.headRefName === "string" && typeof pr.headRefOid === "string");
}

export function redact(text) {
  return String(text)
    .replace(/\b(gh[pousr]_|github_pat_)[A-Za-z0-9_]+/g, "[REDACTED]")
    .replace(/\beyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]*/g, "[REDACTED]");
}

function preview(paths) {
  const shown = paths.slice(0, 5).join(", ");
  return paths.length > 5 ? `${shown} 외 ${paths.length - 5}개` : shown;
}

function git(args, cwd) {
  const result = spawnSync("git", args, { cwd, encoding: "utf8", maxBuffer: 64 * 1024 * 1024 });
  if (result.error) return { ok: false, stdout: "", error: result.error.message };
  return { ok: result.status === 0, stdout: result.stdout, error: (result.stderr || "").trim() };
}

function fetchPrs() {
  if (process.platform !== "win32" || !existsSync(AGENT_HELPER)) {
    return { error: `GitHub helper를 찾을 수 없습니다: ${AGENT_HELPER}` };
  }
  const result = spawnSync("powershell.exe", [
    "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", AGENT_HELPER,
    "exec", "gh", "pr", "list", "--repo", REPOSITORY, "--state", "all", "--limit", "300",
    "--json", "number,state,headRefName,headRefOid",
  ], { encoding: "utf8", timeout: 90_000, maxBuffer: 16 * 1024 * 1024 });
  if (result.error) return { error: `GitHub helper 실행 실패: ${redact(result.error.message)}` };
  if (result.status !== 0) {
    const detail = redact((result.stderr || "").trim().split(/\r?\n/)[0] ?? "").slice(0, 200);
    return { error: `GitHub helper가 exit ${result.status}로 실패했습니다${detail ? `: ${detail}` : ""}` };
  }
  let parsed;
  try { parsed = JSON.parse(result.stdout.trim()); } catch { return { error: "GitHub helper 출력이 JSON이 아닙니다." }; }
  if (!validatePrList(parsed)) return { error: "GitHub helper 출력이 예상한 PR 목록 형식이 아닙니다." };
  return { prs: parsed };
}

function collectStatus(path) {
  const result = git(["-C", path, "status", "--porcelain", "-z", "--ignored"]);
  if (!result.ok) return { error: redact(result.error.split(/\r?\n/)[0] ?? "").slice(0, 200) || "알 수 없는 오류", changes: [], ignored: [] };
  return parseStatus(result.stdout);
}

export function main(argv = process.argv.slice(2), env = process.env) {
  const hook = argv.includes("--hook");
  // cloud 세션의 hook은 git·helper 호출, 로그 기록, 출력 없이 끝낸다. `--apply`와 dry run은 그대로 동작한다.
  if (hook && isCloudSession(env)) return 0;
  const apply = hook || argv.includes("--apply");
  const unknown = argv.filter((arg) => arg !== "--hook" && arg !== "--apply");
  const lines = [];
  const log = (line) => { lines.push(line); if (!hook) console.log(line); };
  let logFile = null;

  // summary는 사람이 읽는 마지막 줄, message는 hook이 세션에 전달할 요약(null이면 출력 없음)이다.
  const finish = (summary, exitCode, message = summary) => {
    if (hook) {
      const output = hookOutput(message);
      if (output) console.log(output);
      if (logFile) {
        try { appendFileSync(logFile, `== ${new Date().toISOString()} ==\n${lines.join("\n")}\n${summary}\n\n`); } catch { /* 로그 실패는 무시한다 */ }
      }
      return 0;
    }
    if (summary) console.log(summary);
    return exitCode;
  };
  const fail = (text) => finish(text, 1, buildHookMessage({ error: text, logFile }));

  if (unknown.length > 0) {
    console.error("Usage: node scripts/cleanup-merged-worktrees.mjs [--apply | --hook]");
    return hook ? 0 : 2;
  }

  const common = git(["rev-parse", "--path-format=absolute", "--git-common-dir"]);
  const toplevel = git(["rev-parse", "--show-toplevel"]);
  if (!common.ok || !toplevel.ok) return fail("Git 저장소를 확인할 수 없어 아무것도 삭제하지 않았습니다.");
  const commonDir = common.stdout.trim();
  const mainCheckout = dirname(commonDir);
  const currentToplevel = toplevel.stdout.trim();
  const airRoot = defaultAirRoot();
  logFile = join(commonDir, "worktree-cleanup.log");

  const listed = git(["worktree", "list", "--porcelain"]);
  if (!listed.ok) return fail("worktree 목록을 읽지 못해 아무것도 삭제하지 않았습니다.");
  const worktrees = parseWorktreeList(listed.stdout);

  const fetched = fetchPrs();
  if (fetched.error) {
    log(fetched.error);
    return fail("PR 조회에 실패해 아무것도 삭제하지 않았습니다.");
  }
  const prs = fetched.prs;
  log(`${apply ? "적용" : "dry run"}: main checkout ${mainCheckout}, Air ${airRoot}, worktree ${worktrees.length}개, PR ${prs.length}건 조회`);

  const targets = [];
  const airReady = [];
  const airDirty = [];
  for (const worktree of worktrees) {
    const input = { worktree, mainCheckout, currentToplevel, prs, airRoot };
    const label = `${worktree.path}${worktree.branch ? ` (${worktree.branch})` : ""}`;
    const pre = preStatusKeepReason(input);
    if (pre) {
      log(`[유지] ${label} - ${pre}`);
      continue;
    }
    const decision = decideWorktree({ ...input, status: collectStatus(worktree.path) });
    if (decision.air) {
      const entry = { name: basename(worktree.path), pr: decision.pr };
      (decision.air === "ready" ? airReady : airDirty).push(entry);
      log(`[${decision.air === "ready" ? "Air 정리 가능" : "Air 로컬 변경"}] ${label} - ${decision.reason}`);
      continue;
    }
    if (!decision.remove) {
      log(`[유지] ${label} - ${decision.reason}`);
      continue;
    }
    log(`[삭제 대상] ${label} - ${decision.reason}`);
    targets.push(worktree);
  }

  const airSummary = `Air 정리 가능 ${airReady.length}개, Air 로컬 변경 ${airDirty.length}개`;
  if (!apply) return finish(`삭제 대상 ${targets.length}개, ${airSummary}. 실제로 삭제하려면 --apply를 붙여 실행하세요.`, 0);

  let removed = 0;
  let failed = 0;
  for (const worktree of targets) {
    const removal = git(["worktree", "remove", worktree.path], mainCheckout);
    if (!removal.ok) {
      failed += 1;
      log(`[실패] ${worktree.path} - worktree remove: ${redact(removal.error.split(/\r?\n/)[0] ?? "")}`);
      continue;
    }
    const branch = git(["branch", "-D", worktree.branch], mainCheckout);
    if (!branch.ok) {
      failed += 1;
      log(`[실패] ${worktree.path} - worktree는 삭제했으나 branch ${worktree.branch} 삭제 실패: ${redact(branch.error.split(/\r?\n/)[0] ?? "")}`);
      continue;
    }
    removed += 1;
    log(`[삭제] ${worktree.path} (${worktree.branch})`);
  }
  const summary = `merge된 worktree ${removed}개 삭제, 실패 ${failed}개, ${airSummary}`;
  return finish(summary, failed > 0 ? 1 : 0, buildHookMessage({ removed, failed, airReady, airDirty, logFile }));
}

if (process.argv[1] && normalizePath(fileURLToPath(import.meta.url)) === normalizePath(resolve(process.argv[1]))) {
  try {
    process.exitCode = main();
  } catch (error) {
    if (process.argv.includes("--hook")) {
      // 오류 내용은 길거나 민감할 수 있으므로 세션에는 짧은 알림만 보낸다.
      console.log(hookOutput("worktree 정리: 예기치 않은 오류로 중단했습니다. `npm run worktrees:clean`으로 확인하세요."));
      process.exitCode = 0;
    } else {
      console.log(`예기치 않은 오류로 중단했습니다: ${redact(error?.message ?? error)}`);
      process.exitCode = 1;
    }
  }
}
