import { test } from "node:test";
import assert from "node:assert/strict";
import { summarize } from "./report.mjs";

test("실패와 미관측 구간을 정답으로 만들지 않고 느린 갱신의 가용성 손실을 센다", () => {
  const rows = Array.from({ length: 8 }, (_, day) => ({ product_id: "a", attempted_at: new Date(Date.UTC(2026, 9, day + 1)).toISOString(),
    completed_at: new Date(Date.UTC(2026, 9, day + 1, 0, 1)).toISOString(), outcome: day === 2 ? "COLLECTION_FAILED" : "VERIFIED", price: 30000 + day * 100 }));
  const result = summarize(rows);
  assert.equal(result.attempts, 8);
  assert.equal(result.outcomes.COLLECTION_FAILED, 1);
  assert.equal(result.cadence[0].references, 7);
  assert.equal(result.cadence[0].available, 7);
  assert.equal(result.cadence[1].available, 3);
  assert.equal(result.cadence[2].available, 2);
});
test("같은 날 추가 관측의 예산 오판과 사양 점검 기한을 기록한다", () => {
  const rows = [{ product_id: "a", attempted_at: "2026-10-01T00:00:00Z", completed_at: "2026-10-01T00:01:00Z", outcome: "VERIFIED", price: 29000 },
    { product_id: "a", attempted_at: "2026-10-01T12:00:00Z", completed_at: "2026-10-01T12:01:00Z", outcome: "VERIFIED", price: 31000 }];
  const products = [{ id: "a", facts: [{ cycle: "SOFTWARE", evidence: { name: "호환성", fetchedAt: "2026-09-01T00:00:00Z" } },
    { cycle: "HARDWARE", evidence: { name: "ANC", fetchedAt: "2026-09-01T00:00:00Z" } }] }];
  const result = summarize(rows, products, new Date("2026-10-01T00:00:00Z"));
  assert.equal(result.cadence[0].priceMismatches, 1);
  assert.equal(result.cadence[0].falseBudgetPasses, 1);
  assert.deepEqual(result.reviewsDue.map(r => r.field), ["호환성"]);
});

test("품절을 관측한 시점에 남은 가격을 잘못된 판매 가능 표시로 센다", () => {
  const rows = [{ product_id: "a", attempted_at: "2026-10-01T00:00:00Z", completed_at: "2026-10-01T00:01:00Z", outcome: "VERIFIED", price: 29000 },
    { product_id: "a", attempted_at: "2026-10-01T12:00:00Z", completed_at: "2026-10-01T12:01:00Z", outcome: "UNAVAILABLE", price: null }];
  const result = summarize(rows);
  assert.equal(result.cadence[0].unavailableReferences, 1);
  assert.equal(result.cadence[0].falseAvailable, 1);
  assert.equal(result.cadence[0].references, 1);
});

test("사양 보고서는 유효한 DB 확인 시각을 적용하고 미래·과거·잘못된 값은 무시한다", () => {
  const fact = name => ({ cycle: "SOFTWARE", evidence: { name, fetchedAt: "2026-09-01T00:00:00Z" } });
  const numericOriginal = { cycle: "SOFTWARE", evidence: { name: "숫자 원본", fetchedAt: Date.parse("2026-09-01T00:00:00Z") / 1000 } };
  const products = [{ id: "a", facts: [fact("숫자"), fact("문자열"), fact("미래"), fact("과거"), fact("오류"), fact("없음"), numericOriginal],
    fact_reviews: { "숫자": Date.parse("2026-09-25T00:00:00Z") / 1000, "문자열": "2026-09-25T00:00:00Z",
      "미래": "2026-10-02T00:00:00Z", "과거": "2026-08-01T00:00:00Z", "오류": "invalid" } }];
  const result = summarize([], products, new Date("2026-10-01T00:00:00Z"));
  assert.deepEqual(result.reviewsDue.map(r => r.field), ["미래", "과거", "오류", "없음", "숫자 원본"]);
  assert.throws(() => summarize([], [{ id: "a", facts: [{ cycle: "SOFTWARE", evidence: { name: "오류", fetchedAt: null } }] }]), /사양 확인 시각이 잘못/);
});

const observation = (product, attempted, completed, outcome, price) => ({ product_id: product, attempted_at: attempted, completed_at: completed, outcome, price });

test("관측 기간·예산 비교 수·생성 시각을 기록한다", () => {
  const rows = [observation("a", "2026-10-01T00:00:00Z", "2026-10-01T00:01:00Z", "VERIFIED", 29000),
    observation("a", "2026-10-01T12:00:00Z", "2026-10-01T12:01:00Z", "VERIFIED", 31000),
    observation("a", "2026-10-08T00:00:00Z", "2026-10-08T00:01:00Z", "VERIFIED", 31000)];
  const result = summarize(rows, [], new Date("2026-10-09T00:00:00Z"));
  assert.equal(result.generatedAt, "2026-10-09T00:00:00.000Z");
  assert.equal(result.observedSpanDays, 7);
  // 1일 주기: 1일 0시에 가격을 갱신하고 12시 조회는 같은 가격을 쓴다. 8일 0시에 새로 갱신한다. 가용 조회 3건 × 예산 4개.
  assert.deepEqual(result.cadence[0], { days: 1, references: 3, available: 3, priceMismatches: 1, budgetComparisons: 12,
    falseBudgetPasses: 1, unavailableReferences: 0, falseAvailable: 0 });
  assert.equal(summarize(rows.slice(0, 1)).observedSpanDays, 0);
  assert.equal(summarize([]).observedSpanDays, 0);
});

test("가격은 수집 완료 뒤 24시간 미만에만 유효하다", () => {
  const at = (hours, ms = 0) => new Date(Date.UTC(2026, 9, 1) + hours * 3600000 + ms).toISOString();
  const rows = ms => [observation("a", at(0), at(0), "VERIFIED", 10000), observation("a", at(24, ms), at(24, ms), "VERIFIED", 10000)];
  // 3일 주기에서는 두 번째 관측이 같은 창 안이므로 첫 가격을 그대로 쓴다.
  assert.equal(summarize(rows(-1)).cadence[1].available, 2, "24시간 1ms 전은 유효");
  assert.equal(summarize(rows(0)).cadence[1].available, 1, "정확히 24시간이면 만료");
  const unavailable = ms => [observation("a", at(0), at(0), "VERIFIED", 10000), observation("a", at(24, ms), at(24, ms), "UNAVAILABLE", null)];
  assert.equal(summarize(unavailable(-1)).cadence[1].falseAvailable, 1);
  assert.equal(summarize(unavailable(0)).cadence[1].falseAvailable, 0);
});

test("입력 순서와 무관하게 시간순으로, 제품별로 따로 집계한다", () => {
  const rows = [observation("a", "2026-10-01T00:00:00Z", "2026-10-01T00:01:00Z", "VERIFIED", 29000),
    observation("b", "2026-10-01T01:00:00Z", "2026-10-01T01:01:00Z", "VERIFIED", 99000),
    observation("a", "2026-10-01T12:00:00Z", "2026-10-01T12:01:00Z", "VERIFIED", 31000),
    observation("b", "2026-10-01T13:00:00Z", "2026-10-01T13:01:00Z", "UNAVAILABLE", null)];
  const ordered = summarize(rows, [], new Date("2026-10-02T00:00:00Z"));
  assert.deepEqual(summarize([...rows].reverse(), [], new Date("2026-10-02T00:00:00Z")), ordered);
  assert.equal(ordered.cadence[0].priceMismatches, 1, "b의 가격은 a와 비교하지 않는다");
  assert.equal(ordered.cadence[0].falseAvailable, 1);
  assert.deepEqual(ordered.outcomes, { VERIFIED: 3, UNAVAILABLE: 1 });
});

test("하드웨어 사양은 90일째 점검 대상이 된다", () => {
  const products = [{ id: "a", facts: [{ cycle: "HARDWARE", evidence: { name: "ANC", fetchedAt: "2026-07-03T00:00:00Z" } }] }];
  assert.deepEqual(summarize([], products, new Date("2026-10-01T00:00:00Z")).reviewsDue.map(r => [r.productId, r.field, r.cycle]), [["a", "ANC", "HARDWARE"]]);
  assert.deepEqual(summarize([], products, new Date("2026-09-30T23:59:59.999Z")).reviewsDue, []);
  assert.deepEqual(summarize([], [{ id: "b" }], new Date("2026-10-01T00:00:00Z")).reviewsDue, [], "facts 없는 제품은 건너뛴다");
});
