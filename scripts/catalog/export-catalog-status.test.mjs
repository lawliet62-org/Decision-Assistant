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

test("TLS 검증 단계·port·options·인코딩된 이름을 해석하고 TLS를 끄는 mode는 거절한다", () => {
  const full = connectionEnv("postgres://u%40x:p%2Fw@db.example:6543/my%20db?sslmode=verify-full&options=-c%20search_path%3Dpublic");
  assert.equal(full.PGPORT, "6543");
  assert.equal(full.PGUSER, "u@x");
  assert.equal(full.PGPASSWORD, "p/w");
  assert.equal(full.PGDATABASE, "my db");
  assert.equal(full.PGSSLMODE, "verify-full");
  assert.equal(full.PGOPTIONS, "-c search_path=public");
  assert.equal(full.PGCHANNELBINDING, undefined);
  assert.equal(full.PGCONNECT_TIMEOUT, "15");
  assert.equal(full.PGAPPNAME, "catalog-claude-review-export");
  assert.equal(connectionEnv("postgres://u:p@h/db").PGPORT, "5432");
  assert.equal(connectionEnv("postgres://u:p@h/db?sslmode=verify-ca").PGSSLMODE, "verify-ca");
  for (const mode of ["prefer", "allow", "disable", "REQUIRE", ""]) {
    assert.throws(() => connectionEnv(`postgres://u:secretpw@h/db?sslmode=${mode}`), error => /TLS/.test(error.message) && !error.message.includes("secretpw"), mode);
  }
  assert.throws(() => connectionEnv("postgres://u@h/db"), /형식/, "비밀번호 없는 URL");
});

test("행 단위 형식 오류는 어느 항목인지 알리고 값은 내보내지 않는다", () => {
  const mutate = change => { const data = JSON.parse(raw); change(data); return JSON.stringify(data); };
  const cases = [
    [data => { data.exportedAt = "어제"; }, /exportedAt/],
    [data => { data.products = {}; }, /products/],
    [data => { data.products[0].revision = 1.5; }, /product qcy-ct06/],
    [data => { data.products[0].active = "true"; }, /product qcy-ct06/],
    [data => { data.products[0].next_attempt_at = null; }, /product qcy-ct06/],
    [data => { data.products[0].id = 7; }, /product \?/],
    [data => { data.products[0].fact_reviews = ["2026-12-01T00:00:00Z"]; }, /fact_reviews qcy-ct06/],
    [data => { data.specAttempts[0].next_attempt_at = null; }, /specAttempts/],
    [data => { data.observations[0].price = "46900"; }, /observations/],
    [data => { data.observations[0].completed_at = "invalid"; }, /observations/],
    [data => { data.observations[0].currency = 1; }, /observations/],
    [data => { data.monthlyUsage[0].month = "2026-1"; }, /monthlyUsage/],
    [data => { data.monthlyUsage[0].calls = "120"; }, /monthlyUsage/],
  ];
  for (const [change, pattern] of cases) assert.throws(() => shapeExport(mutate(change)), pattern, String(change));
  assert.throws(() => shapeExport("null"), /exportedAt/);
});

test("선택 필드의 빈 값은 null·빈 객체로 정규화하고 기본 출처는 scheduled다", () => {
  const shaped = shapeExport(JSON.stringify({ exportedAt: "2026-12-08T09:23:00Z",
    products: [{ id: "p", revision: 2, active: false, price_status: "UNKNOWN", last_attempt_at: null, next_attempt_at: "2026-12-09T00:00:00Z" }],
    specAttempts: [], observations: [], monthlyUsage: [] }));
  assert.equal(shaped.exportedBy, "scheduled");
  assert.equal(shaped.observationWindowDays, 35);
  assert.equal(shaped.observationLimit, 2000);
  assert.deepEqual(shaped.products, [{ id: "p", revision: 2, active: false, brandStatus: null, brandName: null, priceStatus: "UNKNOWN",
    lastAttemptAt: null, nextAttemptAt: "2026-12-09T00:00:00Z", factReviews: {} }]);
});

test("psql 실행 실패는 오류 code만 알리고 접속 정보와 기본 환경을 섞지 않는다", () => {
  const error = Object.assign(new Error("spawn psql ENOENT at /home/user with PGPASSWORD=s3cr@t"), { code: "ENOENT" });
  assert.throws(() => runExport({ url, run: () => ({ error }), baseEnv: {} }), e => e.message === "psql을 실행하지 못했습니다(ENOENT)");
  let env;
  runExport({ url, run: (command, args, options) => { env = options.env; return { status: 0, stdout: raw }; },
    baseEnv: { PATH: "/bin", PGHOST: "other-host", PGPASSWORD: "old" } });
  assert.equal(env.PATH, "/bin");
  assert.equal(env.PGHOST, "ep-example-pooler.region.aws.neon.tech", "상속된 PG 환경 변수보다 URL 값을 쓴다");
  assert.equal(env.PGPASSWORD, "s3cr@t");
});
