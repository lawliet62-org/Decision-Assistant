import assert from "node:assert/strict";
import test from "node:test";
import { buildSql, connectionEnv, runExport, shapeExport } from "./export-catalog-status.mjs";

const url = "postgresql://catalog_reader:s3cr%40t@ep-example-pooler.region.aws.neon.tech/neondb?sslmode=require&channel_binding=require";
const raw = JSON.stringify({
  exportedAt: "2026-12-08T09:23:00Z",
  products: [{ id: "qcy-ct06", revision: 1, active: true, brand_status: "KNOWN", brand_name: "QCY", price_status: "VERIFIED",
    last_attempt_at: "2026-12-07T00:45:10.123+00:00", next_attempt_at: "2026-12-09T00:45:10.123+00:00",
    fact_reviews: { "오픈형": "2026-12-01T00:45:11Z" }, price_quote: "원문", offer: { price: 1 }, purchase_url: "https://x" }],
  specAttempts: [{ product_id: "qcy-ct06", next_attempt_at: "2026-12-08T00:45:11Z" }],
  observations: [{ id: "u", product_id: "qcy-ct06", attempted_at: "2026-12-07T00:45:10Z", completed_at: "2026-12-07T00:45:30Z",
    outcome: "VERIFIED", price: 46900, currency: "KRW" },
  { product_id: "qcy-ct06", attempted_at: "2026-12-05T00:45:10Z", completed_at: null, outcome: "ATTEMPTED", price: null, currency: null }],
  monthlyUsage: [{ month: "2026-12", calls: 120 }],
});

test("SQL은 읽기 전용 transaction·statement timeout 안에서 네 카탈로그 table만 읽고 원문 열은 고르지 않는다", () => {
  const sql = buildSql();
  assert.match(sql, /^BEGIN READ ONLY;\nSET LOCAL statement_timeout = '20s';/);
  assert.match(sql, /COMMIT;\n$/);
  const tables = [...sql.matchAll(/FROM (\w+)/g)].map(m => m[1]).filter(name => name.startsWith("catalog_"));
  assert.deepEqual([...new Set(tables)].sort(), ["catalog_monthly_usage", "catalog_observations", "catalog_products", "catalog_spec_attempts"]);
  assert.doesNotMatch(sql, /price_quote|offer|purchase_url|facts,|expected_identity|INSERT|UPDATE|DELETE/i);
  assert.match(sql, /LIMIT 2000/);
});

test("접속 문자열은 PG 환경 변수로 나누고 TLS를 요구하며 오류에 값을 넣지 않는다", () => {
  const env = connectionEnv(url);
  assert.equal(env.PGHOST, "ep-example-pooler.region.aws.neon.tech");
  assert.equal(env.PGUSER, "catalog_reader");
  assert.equal(env.PGPASSWORD, "s3cr@t");
  assert.equal(env.PGDATABASE, "neondb");
  assert.equal(env.PGSSLMODE, "require");
  assert.equal(env.PGCHANNELBINDING, "require");
  assert.equal(connectionEnv("postgres://u:p@h/db").PGSSLMODE, "require");
  for (const bad of ["mysql://u:p@h/db", "postgres://h/db", "postgres://u:p@h/", "not a url s3cr3t", "postgres://u:p@h/db?sslmode=disable"]) {
    assert.throws(() => connectionEnv(bad), error => !error.message.includes("s3cr3t") && !error.message.includes("u:p"));
  }
});

test("출력은 정해진 필드만 남기고 원문·식별 외 열을 버린다", () => {
  const shaped = shapeExport(raw, "schedule");
  assert.equal(shaped.schemaVersion, 1);
  assert.equal(shaped.exportedBy, "schedule");
  assert.deepEqual(Object.keys(shaped.products[0]), ["id", "revision", "active", "brandStatus", "brandName", "priceStatus",
    "lastAttemptAt", "nextAttemptAt", "factReviews"]);
  assert.deepEqual(Object.keys(shaped.observations[0]), ["productId", "attemptedAt", "completedAt", "outcome", "price", "currency"]);
  assert.equal(shaped.observations[1].outcome, "ATTEMPTED");
  assert.deepEqual(shaped.specAttempts, [{ productId: "qcy-ct06", nextAttemptAt: "2026-12-08T00:45:11Z" }]);
  assert.deepEqual(shaped.monthlyUsage, [{ month: "2026-12", calls: 120 }]);
  assert.doesNotMatch(JSON.stringify(shaped), /원문|purchase_url|https:\/\/x/);
});

test("예상 밖 형태는 내보내지 않는다", () => {
  assert.throws(() => shapeExport("ERROR: x"), /JSON이 아닙니다/);
  const broken = JSON.parse(raw);
  broken.products[0].fact_reviews = { ANC: "not-a-date" };
  assert.throws(() => shapeExport(JSON.stringify(broken)), /fact_reviews/);
  const missing = JSON.parse(raw);
  delete missing.monthlyUsage;
  assert.throws(() => shapeExport(JSON.stringify(missing)), /monthlyUsage/);
});

test("psql에는 접속 정보를 인자가 아닌 환경 변수로 넘기고 실패 원문을 노출하지 않는다", () => {
  let call;
  const run = (command, args, options) => { call = { command, args, options }; return { status: 0, stdout: raw }; };
  assert.equal(runExport({ url, run, baseEnv: { PATH: "/usr/bin", CATALOG_READER_DATABASE_URL: url } }), raw);
  assert.equal(call.command, "psql");
  assert.doesNotMatch(call.args.join(" "), /neon|catalog_reader|s3cr/);
  assert.equal(call.options.input, buildSql());
  assert.equal(call.options.env.CATALOG_READER_DATABASE_URL, undefined);
  assert.equal(call.options.env.PGPASSWORD, "s3cr@t");
  const failed = () => ({ status: 2, stdout: "", stderr: "FATAL: password authentication failed for user catalog_reader at ep-example" });
  assert.throws(() => runExport({ url, run: failed, baseEnv: {} }), error => /exit 2/.test(error.message)
    && !/catalog_reader|ep-example/.test(error.message));
  assert.throws(() => runExport({ url: "", run }), /없습니다/);
});
