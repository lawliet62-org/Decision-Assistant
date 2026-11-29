// deploy/cloudrun의 Cloud Run 정의 template 정적 검사. YAML 문법과 Cloud Run schema는 gcloud가 적용할 때 검사하므로
// 여기서는 placeholder·image 고정·env 일관성처럼 template을 고칠 때 깨지기 쉬운 약속만 본다. backup script의 dump 범위도 함께 본다.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

const read = name => readFileSync(new URL(`../deploy/cloudrun/${name}`, import.meta.url), "utf8");
const service = read("service.template.yaml");
const purge = read("purge-job.template.yaml");
const backup = read("backup-job.template.yaml");
const catalogRefresh = read("catalog-refresh-job.template.yaml");

const body = text => text.split(/\r?\n/).filter(line => !line.trimStart().startsWith("#"));
const placeholders = text => [...new Set(body(text).join("\n").match(/\$\{[A-Z0-9_]+\}/g) ?? [])].map(p => p.slice(2, -1)).sort();
const render = text => text.replace(/\$\{([A-Z0-9_]+)\}/g, (_, name) => `fake-${name.toLowerCase()}`);
// `- { name: X, value: Y }` 형식의 env만 모은다. valueFrom env는 따로 검사한다.
const env = text => Object.fromEntries(body(text)
  .map(line => /^\s*- \{ name: ([A-Z0-9_]+), value: (.+) \}\s*$/.exec(line))
  .filter(Boolean)
  .map(([, name, value]) => [name, value.replace(/^'(.*)'$/, "$1")]));
const backendEnv = () => {
  const start = service.indexOf("- name: backend");
  assert.ok(start > 0, "service template에 backend container가 있어야 합니다");
  return env(service.slice(start));
};

test("job template의 placeholder는 정해진 목록뿐이고 주석에는 쓰지 않는다", () => {
  assert.deepEqual(placeholders(purge), ["ALLOWED_EMAILS", "AUTH0_CLIENT_ID", "AUTH0_ISSUER_URI", "AUTH0_SECRET_VERSION",
    "BACKEND_IMAGE", "DB_SECRET_VERSION", "DB_USERNAME", "DEV_PROJECT_ID", "NEON_HOST", "PROD_PROJECT_ID", "RUNTIME_SERVICE_ACCOUNT"]);
  assert.deepEqual(placeholders(catalogRefresh), [...placeholders(purge), "FIRECRAWL_SECRET_VERSION"].sort());
  assert.deepEqual(placeholders(backup), ["BACKUP_BUCKET", "BACKUP_IMAGE", "DB_SECRET_VERSION", "DB_USERNAME", "NEON_HOST",
    "RUNTIME_SERVICE_ACCOUNT"]);
  for (const text of [purge, backup, catalogRefresh]) {
    for (const line of text.split(/\r?\n/).filter(l => l.trimStart().startsWith("#"))) assert.doesNotMatch(line, /\$\{/, line);
    assert.doesNotMatch(render(text), /\$\{/);
  }
});

test("job template은 Cloud Run Job 형식이고 image는 운영자가 넣는 digest placeholder다", () => {
  for (const [text, name, image] of [[purge, "decision-assistant-purge", "BACKEND_IMAGE"], [backup, "decision-assistant-backup", "BACKUP_IMAGE"],
    [catalogRefresh, "decision-assistant-catalog-refresh", "BACKEND_IMAGE"]]) {
    assert.match(text, /^apiVersion: run\.googleapis\.com\/v1\nkind: Job\nmetadata:\n {2}name: (\S+)$/m);
    assert.match(text, new RegExp(`^ {2}name: ${name}$`, "m"));
    assert.equal(body(text).filter(line => /^\s+image:/.test(line)).join(), `              image: '\${${image}}'`);
    assert.match(text, /serviceAccountName: '\$\{RUNTIME_SERVICE_ACCOUNT\}'/);
    assert.match(text, /maxRetries: \d+/);
    assert.match(text, /timeoutSeconds: \d+/);
  }
});

test("purge job env는 서비스 backend env에서 공개 주소만 빼고 job mode와 비활성 기능을 둔다", () => {
  const serviceEnv = backendEnv();
  const jobEnv = env(purge);
  assert.equal(jobEnv.DECISION_ASSISTANT_JOB, "purge-expired-decisions");
  assert.deepEqual(Object.keys(serviceEnv).filter(name => !(name in jobEnv)), ["DECISION_ASSISTANT_PUBLIC_BASE_URL"]);
  assert.deepEqual(Object.keys(jobEnv).filter(name => !(name in serviceEnv)), ["DECISION_ASSISTANT_JOB"]);
  const differs = Object.keys(jobEnv).filter(name => name in serviceEnv && serviceEnv[name] !== jobEnv[name]).sort();
  assert.deepEqual(differs, ["DECISION_ASSISTANT_CATALOG_ENABLED", "SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE"]);
  for (const flag of ["CATALOG_ENABLED", "CATALOG_REFRESH_ENABLED", "CATALOG_SPEC_REFRESH_ENABLED", "AI_ENABLED", "SEARCH_ENABLED",
    "WEB_ENABLED", "REMINDERS_ENABLED"]) assert.equal(jobEnv[`DECISION_ASSISTANT_${flag}`], "false", flag);
});

test("카탈로그 갱신 job env는 purge와 같은 구성에 갱신 switch·Firecrawl·월 상한만 더하고 다른 외부 기능은 끈다", () => {
  const serviceEnv = backendEnv();
  const jobEnv = env(catalogRefresh);
  assert.equal(jobEnv.DECISION_ASSISTANT_JOB, "refresh-catalog");
  assert.deepEqual(Object.keys(serviceEnv).filter(name => !(name in jobEnv)), ["DECISION_ASSISTANT_PUBLIC_BASE_URL"]);
  assert.deepEqual(Object.keys(jobEnv).filter(name => !(name in serviceEnv)).sort(),
    ["DECISION_ASSISTANT_CATALOG_MONTHLY_LIMIT", "DECISION_ASSISTANT_JOB", "FIRECRAWL_SECRET_VERSION"]);
  const differs = Object.keys(jobEnv).filter(name => name in serviceEnv && serviceEnv[name] !== jobEnv[name]).sort();
  assert.deepEqual(differs, ["DECISION_ASSISTANT_CATALOG_REFRESH_ENABLED", "DECISION_ASSISTANT_CATALOG_SPEC_REFRESH_ENABLED",
    "DECISION_ASSISTANT_WEB_ENABLED", "SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE"]);
  for (const flag of ["CATALOG_ENABLED", "CATALOG_REFRESH_ENABLED", "CATALOG_SPEC_REFRESH_ENABLED", "WEB_ENABLED"])
    assert.equal(jobEnv[`DECISION_ASSISTANT_${flag}`], "true", flag);
  for (const flag of ["AI_ENABLED", "SEARCH_ENABLED", "REMINDERS_ENABLED"]) assert.equal(jobEnv[`DECISION_ASSISTANT_${flag}`], "false", flag);
  assert.equal(jobEnv.DECISION_ASSISTANT_CATALOG_MONTHLY_LIMIT, "500");
  assert.equal(jobEnv.FIRECRAWL_SECRET_VERSION, "${FIRECRAWL_SECRET_VERSION}");
  assert.equal(jobEnv.SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE, "2");
  assert.equal(jobEnv.DB_URL, env(purge).DB_URL);
  // 운영 CT06 직접 HTTP 수집은 켜지 않는다(ADR 0026 미결 결정 3). 다른 provider 키 version도 두지 않는다.
  assert.doesNotMatch(body(catalogRefresh).join("\n"), /QCY_DIRECT|GEMINI_SECRET_VERSION|OPENAI_SECRET_VERSION|SERPER_SECRET_VERSION|RESEND_SECRET_VERSION|latest/);
  assert.match(catalogRefresh, /^\s+maxRetries: 1$/m);
  assert.match(catalogRefresh, /^\s+timeoutSeconds: 3600$/m);
});

test("backup job은 libpq env와 숫자 version으로 고정한 secret 참조만 쓰고 시험용 endpoint를 두지 않는다", () => {
  assert.deepEqual(env(backup), {
    PGHOST: "${NEON_HOST}", PGDATABASE: "decision_assistant", PGUSER: "${DB_USERNAME}", PGSSLMODE: "require",
    BACKUP_BUCKET: "${BACKUP_BUCKET}",
  });
  assert.match(backup, /- name: PGPASSWORD\n\s+valueFrom:\n\s+secretKeyRef: \{ name: db-password, key: '\$\{DB_SECRET_VERSION\}' \}/);
  assert.equal((body(backup).join("\n").match(/secretKeyRef/g) ?? []).length, 1);
  assert.doesNotMatch(body(backup).join("\n"), /latest|BACKUP_TEST_ENDPOINTS|BASE_URL/);
  assert.match(env(purge).DB_URL, /sslmode=require$/);
});

test("backup script의 pg_dump는 세션 두 table의 데이터만 빼고 구조는 남긴다", () => {
  const script = body(read("backup/backup.sh")).join("\n").replace(/\\\n\s*/g, " ");
  const dumps = script.split("\n").filter(line => /^\s*pg_dump\s/.test(line));
  assert.equal(dumps.length, 1, "pg_dump 호출은 하나여야 합니다");
  const excluded = [...dumps[0].matchAll(/--exclude-table-data=(\S+)/g)].map(([, name]) => name).sort();
  assert.deepEqual(excluded, ["public.spring_session", "public.spring_session_attributes"]);
  assert.doesNotMatch(dumps[0], /\s(?:-[tTnNsa]|--table|--schema|--exclude-table(?!-data)|--exclude-schema|--data-only|--schema-only)\b/);
});
