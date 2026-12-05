import { describe, test } from "node:test";
import assert from "node:assert/strict";
import { displayedFacts, groupCandidates, isBelowCandidate, isUnknownCandidate, showNoRecommendedNotice, type Candidate } from "./discovery-groups.ts";

// 기대값의 근거: docs/business-rules.md BR-DISC-03(미달·근거 부족 영역 분리), BR-DISC-04(공식 offer), BR-DISC-02(주요 정보)
const offer = { price: 100000, purchaseUrl: "https://store.example/p" };
const candidate = (id: string, overrides: Partial<Candidate> = {}): Candidate => ({ id, name: id, officialOffer: offer, priceStatus: "VERIFIED", recommendationGroup: "RECOMMENDED", ...overrides });
const ids = (items: Candidate[]) => items.map(item => item.id);

describe("후보 영역 판정", () => {
  test("서버가 미달로 분류했거나 미달 판정이 하나라도 있으면 미달이다", () => {
    assert.equal(isBelowCandidate(candidate("a", { recommendationGroup: "BELOW" })), true);
    assert.equal(isBelowCandidate(candidate("a", { requirementChecks: [{ id: "anc", status: "MEETS" }, { id: "battery", status: "BELOW" }] })), true);
    assert.equal(isBelowCandidate(candidate("a", { requirementChecks: [{ id: "anc", status: "UNKNOWN" }] })), false);
    assert.equal(isBelowCandidate(candidate("a", { requirementChecks: null })), false);
  });

  test("미달 판정이 있으면 근거 부족 그룹이어도 미달 영역에만 둔다", () => {
    const item = candidate("a", { recommendationGroup: "UNKNOWN", requirementChecks: [{ id: "anc", status: "BELOW" }] });
    assert.equal(isBelowCandidate(item), true);
    assert.equal(isUnknownCandidate(item), false);
  });

  test("근거 부족 영역은 서버의 UNKNOWN 분류를 따른다. 판정의 UNKNOWN만으로 옮기지 않는다", () => {
    assert.equal(isUnknownCandidate(candidate("a", { recommendationGroup: "UNKNOWN" })), true);
    assert.equal(isUnknownCandidate(candidate("a", { requirementChecks: [{ id: "anc", status: "UNKNOWN" }] })), false);
  });
});

describe("groupCandidates", () => {
  test("기본·미달·근거 부족 영역으로 나누고 응답 순서를 유지한다", () => {
    const items = [
      candidate("a"), candidate("b", { recommendationGroup: "BELOW" }), candidate("c", { recommendationGroup: "UNKNOWN" }),
      candidate("d"), candidate("e", { requirementChecks: [{ id: "budget", status: "BELOW" }] }),
    ];
    const groups = groupCandidates(items, true);
    assert.deepEqual(ids(groups.remaining), ["a", "d"]);
    assert.deepEqual(ids(groups.below), ["b", "e"]);
    assert.deepEqual(ids(groups.unknown), ["c"]);
    assert.deepEqual(groups.legacy, []);
  });

  test("공식 판매처 정책에서 offer와 가격 상태가 모두 없는 후보는 이전 기준 영역이다", () => {
    const items = [candidate("a"), candidate("old", { officialOffer: null, priceStatus: null }), candidate("priced", { officialOffer: null, priceStatus: "STALE" })];
    const groups = groupCandidates(items, true);
    assert.deepEqual(ids(groups.legacy), ["old"]);
    assert.deepEqual(ids(groups.remaining), ["a", "priced"]);
  });

  test("공식 판매처 정책이 아니면 이전 기준 영역을 만들지 않는다", () => {
    const items = [candidate("old", { officialOffer: null, priceStatus: null })];
    for (const policy of [false, undefined]) {
      const groups = groupCandidates(items, policy);
      assert.deepEqual(groups.legacy, []);
      assert.deepEqual(ids(groups.remaining), ["old"]);
    }
  });

  test("이전 기준의 미달 후보는 이전 기준 영역에만 둔다", () => {
    const groups = groupCandidates([candidate("old", { officialOffer: null, priceStatus: null, recommendationGroup: "BELOW" })], true);
    assert.deepEqual(ids(groups.legacy), ["old"]);
    assert.deepEqual(groups.below, []);
  });

  test("빈 목록", () => {
    assert.deepEqual(groupCandidates([], true), { remaining: [], below: [], unknown: [], legacy: [] });
  });
});

describe("기본 후보 없음 안내", () => {
  test("진행 중이 아니고 공식 offer가 있는 추천에서 기본 후보가 없으면 안내한다", () => {
    const items = [candidate("b", { recommendationGroup: "BELOW" })];
    assert.equal(showNoRecommendedNotice(groupCandidates(items, true), items, false, false), true);
  });

  test("최소 조건이 있으면 후보가 하나도 없어도 안내한다", () => {
    assert.equal(showNoRecommendedNotice(groupCandidates([], true), [], false, true), true);
  });

  test("진행 중이거나 기본 후보가 있으면 안내하지 않는다", () => {
    const below = [candidate("b", { recommendationGroup: "BELOW" })];
    assert.equal(showNoRecommendedNotice(groupCandidates(below, true), below, true, true), false);
    const ok = [candidate("a")];
    assert.equal(showNoRecommendedNotice(groupCandidates(ok, true), ok, false, true), false);
  });

  test("조건도 공식 offer도 없는 이전 방식의 추천에는 안내하지 않는다", () => {
    const items = [candidate("x", { officialOffer: null, priceStatus: null, recommendationGroup: "UNKNOWN" })];
    assert.equal(showNoRecommendedNotice(groupCandidates(items, false), items, false, false), false);
  });

  test("공식 판매처 정책에서 이전 기준 후보만 있고 최소 조건이 없으면 안내하지 않는다", () => {
    const items = [candidate("old", { officialOffer: null, priceStatus: null })];
    assert.equal(showNoRecommendedNotice(groupCandidates(items, true), items, false, false), false);
  });
});

describe("displayedFacts", () => {
  const facts = [{ name: "가격", value: "100,000원" }, { name: "무게", value: "5g" }, { name: "ANC", value: "지원" }];

  test("공식 offer가 있으면 가격 사양을 따로 보이지 않는다", () => {
    assert.deepEqual(displayedFacts(candidate("a", { facts })).map(fact => fact.name), ["무게", "ANC"]);
    assert.deepEqual(displayedFacts(candidate("a", { facts, officialOffer: null })).map(fact => fact.name), ["가격", "무게", "ANC"]);
  });

  test("최소 조건 판정의 근거로 보인 사양은 다시 보이지 않는다", () => {
    const item = candidate("a", { facts, requirementChecks: [{ id: "anc", status: "MEETS", facts: [{ name: "ANC", value: "지원" }] }] });
    assert.deepEqual(displayedFacts(item).map(fact => fact.name), ["무게"]);
  });

  test("사양이 없으면 빈 목록이다", () => {
    assert.deepEqual(displayedFacts(candidate("a", { facts: null })), []);
  });
});
