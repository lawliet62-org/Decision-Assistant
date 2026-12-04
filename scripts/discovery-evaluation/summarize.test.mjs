import { test } from "node:test";
import assert from "node:assert/strict";
import { summarize } from "./summarize.mjs";

const row = (overrides = {}) => ({ caseId: "fixture", decisionId: "fixture", discovery: { status: "FAILED" }, candidates: [],
  metrics: { events: [], searchCalls: 1, collectionCalls: 0, aiCalls: 0, inputTokens: 0, outputTokens: 0,
    usageKnown: true, executionMs: 2000, queueMs: 100 }, ...overrides });

test("검색 오류의 미측정 결과와 실제 빈 검색을 구분한다", () => {
  const failed = row();
  const empty = row({ discovery: { status: "SUCCEEDED", emptyReason: "NO_OFFICIAL_RESULTS" } });
  empty.metrics.events.push({ product_event: "product_lookup_results", returned: "0", unique: "0" });
  const result = summarize([failed, empty]);
  assert.equal(result.funnel[0].returned, null);
  assert.equal(result.funnel[0].official, null);
  assert.equal(result.funnel[1].returned, 0);
  assert.equal(result.funnel[1].official, 0);
  assert.equal(result.withCandidates, 0);
  assert.equal(result.withTwoAppRecommended, 0);
});

test("AI 실패의 미확인 사용량과 앱 추천 수를 과대 해석하지 않는다", () => {
  const failed = row();
  Object.assign(failed.metrics, { aiCalls: 1, usageKnown: false, inputTokens: null, outputTokens: null, executionMs: 130000 });
  const success = row({ candidates: [{ recommendationGroup: "RECOMMENDED" }, { recommendationGroup: "UNKNOWN" }] });
  const result = summarize([failed, success]);
  assert.equal(result.unknownUsageRuns, 1);
  assert.equal(result.knownInputTokens, 0);
  assert.equal(result.withCandidates, 1);
  assert.equal(result.withTwoAppRecommended, 0);
  assert.equal(result.executionMs.median, 66000);
  assert.equal(result.executionMs.over120Seconds, 1);
});

test("실행하지 않은 표본은 0초나 성공으로 집계하지 않는다", () => {
  const result = summarize([]);
  assert.equal(result.completed, 0);
  assert.equal(result.executionMs.median, null);
  assert.equal(result.executionMs.max, null);
});

test("worker 계측이 누락되면 호출 수를 0으로 합산하지 않는다", () => {
  const missing = row();
  Object.assign(missing.metrics, { coverageComplete: false, searchCalls: null, collectionCalls: null, aiCalls: null,
    usageKnown: false, inputTokens: null, outputTokens: null });
  const result = summarize([row(), missing]);
  assert.equal(result.searchCalls, null);
  assert.equal(result.collectionCalls, null);
  assert.equal(result.aiCalls, null);
  assert.equal(result.incompleteInstrumentationRuns, 1);
});

test("이벤트를 종류별로 집계하고 깔때기 단계를 이벤트에서 읽는다", () => {
  const first = row({ caseId: "a", discovery: { status: "SUCCEEDED" }, candidates: [{ recommendationGroup: "RECOMMENDED" }, { recommendationGroup: "RECOMMENDED" }] });
  first.metrics.collectionCalls = 2;
  first.metrics.events.push(
    { product_event: "product_lookup_results", returned: "10", unique: "8" },
    { product_event: "discovery_search_filter", official: "3" },
    { product_event: "discovery_collection_results", collected: "2" },
    { product_event: "discovery_offer_validation", eligible: "1" },
    { product_event: "discovery_offer_inspection", outcome: "ELIGIBLE" },
    { product_event: "discovery_offer_inspection", outcome: "PRICE_MISSING" },
    { product_event: "discovery_offer_inspection" },
    { product_event: "discovery_page_failed", code: "HTTP_403" },
    { product_event: "discovery_field_evidence", field: "anc", outcome: "FOUND" },
    { product_event: "discovery_field_validation", field: "anc", outcome: "VALID" },
    { product_event: "discovery_requirement_check", field: "anc", status: "MET", reason: "VALUE" });
  const second = row({ caseId: "b", discovery: { status: "SUCCEEDED", emptyReason: "NO_OFFERS" } });
  second.metrics.events.push({ product_event: "discovery_failed", code: "TIMEOUT" });
  second.metrics.executionMs = 5000;
  const third = row({ caseId: "c", discovery: { status: "FAILED" } });
  third.metrics.executionMs = null;
  const result = summarize([first, second, third]);
  assert.deepEqual(result.funnel[0], { caseId: "a", decisionId: "fixture", status: "SUCCEEDED", emptyReason: undefined, returned: 10, public: 8,
    official: 3, collected: 2, verifiedOffers: 1, candidates: 2, appRecommended: 2, executionMs: 2000, queueMs: 100, searchCalls: 1,
    collectionCalls: 2, aiCalls: 0, inputTokens: 0, outputTokens: 0 });
  assert.equal(result.funnel[1].collected, 0, "수집 호출이 0이면 수집 결과도 0");
  assert.equal(result.funnel[1].verifiedOffers, 0);
  assert.equal(result.funnel[1].official, null, "검색 결과 이벤트가 없으면 공식 결과 수를 모른다");
  assert.equal(result.withTwoAppRecommended, 1);
  assert.deepEqual(result.statuses, { SUCCEEDED: 2, FAILED: 1 });
  assert.deepEqual(result.emptyReasons, { NO_OFFERS: 1 });
  assert.deepEqual(result.offerInspections, { ELIGIBLE: 1, PRICE_MISSING: 1, UNKNOWN: 1 });
  assert.deepEqual(result.failures, { HTTP_403: 1, TIMEOUT: 1 });
  assert.deepEqual(result.fieldEvidence, { "anc:FOUND": 1 });
  assert.deepEqual(result.fieldValidation, { "anc:VALID": 1 });
  assert.deepEqual(result.requirementResults, { "anc:MET:VALUE": 1 });
  assert.equal(result.searchCalls, 3);
  assert.equal(result.collectionCalls, 2);
  // 측정된 두 값(2000, 5000)만 중앙값과 최댓값에 쓴다.
  assert.deepEqual(result.executionMs, { measured: 2, median: 3500, max: 5000, over120Seconds: 0 });
  assert.deepEqual(summarize([first, second, row()]).executionMs, { measured: 3, median: 2000, max: 5000, over120Seconds: 0 });
});
