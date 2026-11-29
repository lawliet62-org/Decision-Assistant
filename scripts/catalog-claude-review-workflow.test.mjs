// .github/workflows/catalog-claude-review.yml 정적 검사(ADR 0026 결정 5, 미결 결정 1·2).
// YAML 문법은 GitHub가 실행할 때 검사하므로 여기서는 trigger·권한·environment·secret 참조 범위·action 고정처럼
// 고칠 때 깨지기 쉬운 비밀 격리 약속만 본다. 이 저장소 root에는 YAML parser 의존성이 없어 줄 단위로 읽는다.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

const read = path => readFileSync(new URL(`../${path}`, import.meta.url), "utf8");
const workflow = read(".github/workflows/catalog-claude-review.yml");
const lines = workflow.split(/\r?\n/);
const code = lines.filter(line => !line.trimStart().startsWith("#"));

const topLevel = key => {
  const start = code.findIndex(line => line === `${key}:`);
  assert.ok(start >= 0, `top-level ${key}가 있어야 합니다`);
  const end = code.findIndex((line, i) => i > start && /^\S/.test(line));
  return code.slice(start + 1, end < 0 ? undefined : end);
};
const jobs = (() => {
  const result = {};
  let name = null;
  for (const line of topLevel("jobs")) {
    const header = /^ {2}([a-z-]+):$/.exec(line);
    if (header) { name = header[1]; result[name] = []; continue; }
    if (name) result[name].push(line);
  }
  return result;
})();
const text = job => jobs[job].join("\n");
const secretsIn = body => [...new Set([...body.matchAll(/secrets\.([A-Z0-9_]+)/g)].map(m => m[1]))].sort();

test("trigger는 주간 schedule과 workflow_dispatch뿐이고 동시 실행을 막는다", () => {
  const on = topLevel("on").filter(line => /^ {2}\S/.test(line)).map(line => line.trim().replace(/:$/, ""));
  assert.deepEqual(on, ["schedule", "workflow_dispatch"]);
  assert.doesNotMatch(topLevel("on").join("\n"), /pull_request|workflow_run|issue_comment|repository_dispatch|push/);
  const crons = [...workflow.matchAll(/cron: '([^']+)'/g)].map(m => m[1]);
  assert.equal(crons.length, 1);
  const [minute, hour, dom, month, dow] = crons[0].split(" ");
  assert.equal(dom, "*"); assert.equal(month, "*");
  assert.match(dow, /^[0-6]$/, "주 1회");
  assert.match(minute, /^\d+$/); assert.match(hour, /^\d+$/);
  // 03:00 backup, 03:15 purge(UTC)와 그 뒤 Neon 일시중지, 6시간마다 45분에 시작해 최대 1시간 도는 갱신 job과 겹치지 않는다.
  const start = Number(hour) * 60 + Number(minute);
  assert.ok(start < 3 * 60 || start > 3 * 60 + 30, "03:00-03:30 UTC 밖");
  for (const h of [0, 6, 12, 18]) {
    const refresh = h * 60 + 45;
    assert.ok(start < refresh - 10 || start > refresh + 70, `갱신 job(${h}:45) 실행 구간 밖`);
  }
  assert.deepEqual(topLevel("concurrency").map(l => l.trim()), ["group: catalog-claude-review", "cancel-in-progress: false"]);
});

test("기본 token 권한은 contents: read뿐이고 job은 권한을 늘리거나 id-token을 쓰지 않는다", () => {
  assert.deepEqual(topLevel("permissions").map(l => l.trim()), ["contents: read"]);
  assert.doesNotMatch(code.join("\n"), /id-token/);
  for (const [name, body] of Object.entries(jobs)) {
    assert.ok(!body.some(line => /^ {4}permissions:/.test(line)), `${name} job은 permissions를 바꾸지 않는다`);
  }
});

test("모든 job은 claude-code-scheduled environment와 시간 상한을 쓰고 production·WIF·클라우드 인증이 없다", () => {
  assert.deepEqual(Object.keys(jobs), ["preflight", "export", "claude", "pull-request"]);
  for (const [name, body] of Object.entries(jobs)) {
    assert.ok(body.includes("    environment: claude-code-scheduled"), `${name} environment`);
    assert.ok(body.some(line => /^ {4}timeout-minutes: \d+$/.test(line)), `${name} timeout-minutes`);
  }
  assert.doesNotMatch(workflow, /production|google-github-actions|workload_identity|gcloud|aws-actions|azure\//);
});

test("secret 참조는 job별로 분리된다: DB는 export, API 키는 preflight 확인과 claude, App key는 pull-request만", () => {
  assert.deepEqual(secretsIn(text("preflight")), ["ANTHROPIC_API_KEY"]);
  assert.match(text("preflight"), /\$\{\{ secrets\.ANTHROPIC_API_KEY != '' \}\}/, "preflight는 등록 여부만 본다");
  assert.deepEqual(secretsIn(text("export")), ["CATALOG_READER_DATABASE_URL"]);
  assert.deepEqual(secretsIn(text("claude")), ["ANTHROPIC_API_KEY"]);
  assert.deepEqual(secretsIn(text("pull-request")), ["CLAUDE_CODE_APP_PRIVATE_KEY"]);
  assert.equal([...workflow.matchAll(/secrets\.CATALOG_READER_DATABASE_URL/g)].length, 1);
  // DB secret은 export 단계의 env 한 곳에서만 쓰고 run 명령에 직접 넣지 않는다.
  assert.match(text("export"), / {10}CATALOG_READER_DATABASE_URL: \$\{\{ secrets\.CATALOG_READER_DATABASE_URL \}\}/);
  assert.doesNotMatch(text("claude"), /CLAUDE_CODE_APP|create-github-app-token/);
  assert.doesNotMatch(text("export") + text("claude"), /vars\.CLAUDE_CODE_APP_ID/);
});

test("action은 모두 commit SHA로 고정한다", () => {
  const uses = [...workflow.matchAll(/uses: (\S+)/g)].map(m => m[1]);
  assert.ok(uses.length >= 8);
  for (const ref of uses) assert.match(ref, /^[a-z0-9-]+\/[a-z0-9-]+@[0-9a-f]{40}$/, ref);
  assert.ok(uses.some(ref => ref.startsWith("anthropics/claude-code-action@")));
  assert.ok(uses.some(ref => ref.startsWith("actions/create-github-app-token@")));
});

test("job 순서와 skip 조건: 키가 없으면 DB 내보내기와 Claude를 실행하지 않는다", () => {
  assert.match(text("export"), /needs: preflight\n {4}if: needs\.preflight\.outputs\.enabled == 'true'/);
  assert.match(text("claude"), /needs: export/);
  assert.match(text("pull-request"), /needs: claude\n {4}if: needs\.claude\.outputs\.has_changes == 'true'/);
});

test("Claude 단계는 읽기 전용 기본 token만 받고 commit·push·PR 생성은 검사 뒤 pull-request job이 한다", () => {
  const claude = text("claude");
  assert.match(claude, /github_token: \$\{\{ github\.token \}\}/);
  assert.match(claude, /claude_args: \$\{\{ steps\.args\.outputs\.value \}\}/);
  assert.doesNotMatch(claude, /git push|gh pr|git commit/);
  for (const body of [text("export"), claude]) assert.match(body, /persist-credentials: false/);
  const pr = text("pull-request");
  const check = pr.indexOf("claude-review.mjs check-patch");
  assert.ok(check > 0 && check < pr.indexOf("git apply"), "patch 적용 전에 main의 검사 스크립트를 실행한다");
  assert.doesNotMatch(pr, /--force|-f origin|push -f|--force-with-lease|gh pr merge|--auto/);
  assert.match(pr, /permission-contents: write\n {10}permission-pull-requests: write/);
  assert.doesNotMatch(pr, /permission-workflows|owner:|repositories:/);
  // Claude가 만든 문구는 run에 직접 넣지 않고 파일·env로만 다룬다.
  assert.doesNotMatch(workflow, /run:.*\$\{\{ steps\.claude\.outputs/);
});

test("artifact는 짧게 보존한다", () => {
  const retention = [...workflow.matchAll(/retention-days: (\d+)/g)].map(m => Number(m[1]));
  assert.equal(retention.length, 2);
  for (const days of retention) assert.equal(days, 1);
});

test("ADR 0016 출처 점검 workflow는 AI·비밀을 쓰지 않는 그대로다", () => {
  const sourceCheck = read(".github/workflows/catalog-source-check.yml");
  assert.doesNotMatch(sourceCheck, /secrets\.|claude|anthropic/i);
  assert.match(sourceCheck, /^permissions:\n {2}contents: read$/m);
});
