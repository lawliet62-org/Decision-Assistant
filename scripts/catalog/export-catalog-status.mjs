// 운영 카탈로그 점검 결과를 Claude Code 예약 점검용 JSON으로 내보낸다(ADR 0026 미결 결정 1).
// 카탈로그 읽기 role의 접속 문자열은 CATALOG_READER_DATABASE_URL 환경 변수로만 받고, psql 자식 프로세스의 PG* 환경 변수로 넘긴다.
// 접속 문자열·host·사용자·psql 오류 원문은 출력하지 않는다. 새 npm 의존성 없이 runner의 psql을 쓴다.
import { spawnSync } from "node:child_process";
import fs from "node:fs";
import process from "node:process";
import { pathToFileURL } from "node:url";

export const SCHEMA_VERSION = 1;
export const OBSERVATION_DAYS = 35;
export const OBSERVATION_LIMIT = 2000;
export const STATEMENT_TIMEOUT = "20s";

// 가격 원문(price_quote)·offer JSON·purchase_url·facts는 내보내지 않는다. 원문은 외부 페이지에서 온 텍스트라
// Claude에게 지시처럼 읽힐 수 있고, 등록 정보는 저장소 manifest에 이미 있다.
export function buildSql() {
  return `BEGIN READ ONLY;
SET LOCAL statement_timeout = '${STATEMENT_TIMEOUT}';
SET LOCAL idle_in_transaction_session_timeout = '30s';
SELECT json_build_object(
  'exportedAt', to_char(now() AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
  'products', (SELECT coalesce(json_agg(p ORDER BY p.id), '[]'::json) FROM (
    SELECT id, revision, active, brand_status, brand_name, price_status, last_attempt_at, next_attempt_at, fact_reviews
    FROM catalog_products) p),
  'specAttempts', (SELECT coalesce(json_agg(s ORDER BY s.product_id), '[]'::json) FROM (
    SELECT product_id, next_attempt_at FROM catalog_spec_attempts) s),
  'observations', (SELECT coalesce(json_agg(o ORDER BY o.attempted_at DESC, o.product_id), '[]'::json) FROM (
    SELECT product_id, attempted_at, completed_at, outcome, price, currency
    FROM catalog_observations
    WHERE attempted_at >= now() - interval '${OBSERVATION_DAYS} days'
    ORDER BY attempted_at DESC
    LIMIT ${OBSERVATION_LIMIT}) o),
  'monthlyUsage', (SELECT coalesce(json_agg(u ORDER BY u.month DESC), '[]'::json) FROM (
    SELECT month, calls FROM catalog_monthly_usage ORDER BY month DESC LIMIT 3) u)
);
COMMIT;
`;
}

// postgres://user:password@host[:port]/db?sslmode=... 형식만 받는다. 오류 메시지에 값을 넣지 않는다.
export function connectionEnv(url) {
  let parsed;
  try {
    parsed = new URL(url);
  } catch {
    throw new Error("CATALOG_READER_DATABASE_URL 형식이 올바르지 않습니다(postgres://user:password@host/db)");
  }
  if (!["postgres:", "postgresql:"].includes(parsed.protocol) || !parsed.hostname || !parsed.username || !parsed.password
    || parsed.pathname.length < 2) {
    throw new Error("CATALOG_READER_DATABASE_URL 형식이 올바르지 않습니다(postgres://user:password@host/db)");
  }
  const params = parsed.searchParams;
  const sslmode = params.get("sslmode") ?? "require";
  if (!["require", "verify-ca", "verify-full"].includes(sslmode)) throw new Error("CATALOG_READER_DATABASE_URL은 TLS(sslmode=require 이상)를 써야 합니다");
  const env = {
    PGHOST: parsed.hostname,
    PGPORT: parsed.port || "5432",
    PGDATABASE: decodeURIComponent(parsed.pathname.slice(1)),
    PGUSER: decodeURIComponent(parsed.username),
    PGPASSWORD: decodeURIComponent(parsed.password),
    PGSSLMODE: sslmode,
    PGCONNECT_TIMEOUT: "15",
    PGAPPNAME: "catalog-claude-review-export",
  };
  if (params.get("channel_binding")) env.PGCHANNELBINDING = params.get("channel_binding");
  if (params.get("options")) env.PGOPTIONS = params.get("options");
  return env;
}

const isIso = value => typeof value === "string" && !Number.isNaN(Date.parse(value));
const isIsoOrNull = value => value === null || isIso(value);

// psql 출력(JSON 한 줄)을 검증하고 정해진 필드만 남긴다. 예상 밖 형태는 내보내지 않고 실패한다.
export function shapeExport(raw, exportedBy = "scheduled") {
  let data;
  try {
    data = JSON.parse(String(raw).trim());
  } catch {
    throw new Error("내보내기 결과가 JSON이 아닙니다");
  }
  const fail = what => { throw new Error(`내보내기 결과 형식 오류: ${what}`); };
  if (!data || typeof data !== "object" || !isIso(data.exportedAt)) fail("exportedAt");
  for (const key of ["products", "specAttempts", "observations", "monthlyUsage"]) if (!Array.isArray(data[key])) fail(key);
  const products = data.products.map(p => {
    if (typeof p.id !== "string" || !Number.isInteger(p.revision) || typeof p.active !== "boolean" || typeof p.price_status !== "string"
      || !isIsoOrNull(p.last_attempt_at) || !isIso(p.next_attempt_at)) fail(`product ${typeof p.id === "string" ? p.id : "?"}`);
    const reviews = p.fact_reviews ?? {};
    if (typeof reviews !== "object" || Array.isArray(reviews) || !Object.values(reviews).every(isIso)) fail(`fact_reviews ${p.id}`);
    return { id: p.id, revision: p.revision, active: p.active, brandStatus: p.brand_status ?? null, brandName: p.brand_name ?? null,
      priceStatus: p.price_status, lastAttemptAt: p.last_attempt_at, nextAttemptAt: p.next_attempt_at, factReviews: reviews };
  });
  const specAttempts = data.specAttempts.map(s => {
    if (typeof s.product_id !== "string" || !isIso(s.next_attempt_at)) fail("specAttempts");
    return { productId: s.product_id, nextAttemptAt: s.next_attempt_at };
  });
  const observations = data.observations.map(o => {
    if (typeof o.product_id !== "string" || !isIso(o.attempted_at) || !isIsoOrNull(o.completed_at) || typeof o.outcome !== "string"
      || !(o.price === null || typeof o.price === "number") || !(o.currency === null || typeof o.currency === "string")) fail("observations");
    return { productId: o.product_id, attemptedAt: o.attempted_at, completedAt: o.completed_at, outcome: o.outcome, price: o.price,
      currency: o.currency };
  });
  const monthlyUsage = data.monthlyUsage.map(u => {
    if (typeof u.month !== "string" || !/^\d{4}-\d{2}$/.test(u.month) || !Number.isInteger(u.calls)) fail("monthlyUsage");
    return { month: u.month, calls: u.calls };
  });
  return { schemaVersion: SCHEMA_VERSION, exportedAt: data.exportedAt, exportedBy, observationWindowDays: OBSERVATION_DAYS,
    observationLimit: OBSERVATION_LIMIT, products, specAttempts, observations, monthlyUsage };
}

export function runExport({ url, run = spawnSync, baseEnv = process.env } = {}) {
  if (!url) throw new Error("CATALOG_READER_DATABASE_URL이 없습니다");
  const env = { ...baseEnv, ...connectionEnv(url) };
  delete env.CATALOG_READER_DATABASE_URL;
  const result = run("psql", ["-X", "-q", "-A", "-t", "-v", "ON_ERROR_STOP=1", "-f", "-"], {
    input: buildSql(), env, encoding: "utf8", timeout: 60_000, maxBuffer: 20 * 1024 * 1024, stdio: ["pipe", "pipe", "pipe"] });
  // psql stderr에는 host·사용자 이름이 들어갈 수 있으므로 출력하지 않는다.
  if (result.error) throw new Error(`psql을 실행하지 못했습니다(${result.error.code ?? "unknown"})`);
  if (result.status !== 0) throw new Error(`psql이 실패했습니다(exit ${result.status}). 원인은 로컬에서 같은 읽기 role로 재현해 확인합니다`);
  return result.stdout;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const output = process.argv[2];
  if (!output) {
    console.error("Usage: node scripts/catalog/export-catalog-status.mjs <output.json>");
    process.exit(2);
  }
  try {
    const shaped = shapeExport(runExport({ url: process.env.CATALOG_READER_DATABASE_URL }), process.env.GITHUB_EVENT_NAME ?? "manual");
    fs.writeFileSync(output, `${JSON.stringify(shaped, null, 2)}\n`);
    console.log(`catalog_status_export products=${shaped.products.length} active=${shaped.products.filter(p => p.active).length} `
      + `observations=${shaped.observations.length} spec_attempts=${shaped.specAttempts.length}`);
  } catch (error) {
    console.error(`catalog_status_export failed: ${error.message}`);
    process.exit(1);
  }
}
