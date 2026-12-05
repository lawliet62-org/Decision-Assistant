import { describe, test } from "node:test";
import assert from "node:assert/strict";
import { factKindLabel, factNames, factVerificationLabel, requirementStatusLabel } from "./requirement-label.ts";

// 기대값의 근거: docs/business-rules.md BR-DISC-03(자동 사양의 MEETS는 검증 완료가 아님, UNKNOWN 사유 구분)
const confirmed = { name: "ANC", verificationStatus: "CONFIRMED" };
const unreviewed = { name: "ANC", verificationStatus: "UNREVIEWED" };

describe("requirementStatusLabel", () => {
  test("미달은 근거와 관계없이 미달이다", () => {
    assert.equal(requirementStatusLabel({ status: "BELOW", facts: [confirmed] }), "미달");
    assert.equal(requirementStatusLabel({ status: "BELOW" }), "미달");
  });

  test("모든 근거를 확인했을 때만 확인한 사양상 충족이다", () => {
    assert.equal(requirementStatusLabel({ status: "MEETS", facts: [confirmed, confirmed] }), "확인한 사양상 충족");
    assert.equal(requirementStatusLabel({ status: "MEETS", facts: [confirmed, unreviewed] }), "수집 사양상 충족");
    assert.equal(requirementStatusLabel({ status: "MEETS", facts: [unreviewed] }), "수집 사양상 충족");
  });

  test("근거가 없는 충족은 확인한 충족이 아니다", () => {
    assert.equal(requirementStatusLabel({ status: "MEETS", facts: [] }), "수집 사양상 충족");
    assert.equal(requirementStatusLabel({ status: "MEETS", facts: null }), "수집 사양상 충족");
  });

  test("미확인은 근거 상충·표현 모호·근거 없음을 구분한다", () => {
    assert.equal(requirementStatusLabel({ status: "UNKNOWN", unknownReason: "CONFLICT", facts: [unreviewed] }), "근거가 상충함");
    assert.equal(requirementStatusLabel({ status: "UNKNOWN", unknownReason: "AMBIGUOUS" }), "표현이 모호함");
    assert.equal(requirementStatusLabel({ status: "UNKNOWN", unknownReason: "MISSING" }), "근거 없음");
    assert.equal(requirementStatusLabel({ status: "UNKNOWN" }), "근거 없음");
    assert.equal(requirementStatusLabel({ status: null }), "근거 없음");
  });

  test("사유가 없어도 근거가 있는 미확인은 표현이 모호한 것으로 본다", () => {
    assert.equal(requirementStatusLabel({ status: "UNKNOWN", facts: [unreviewed] }), "표현이 모호함");
  });

  test("서버 사유가 근거 없음이어도 근거 사양이 있으면 표현이 모호한 것으로 표시한다", () => {
    assert.equal(requirementStatusLabel({ status: "UNKNOWN", unknownReason: "MISSING", facts: [unreviewed] }), "표현이 모호함");
  });
});

describe("사양 문구", () => {
  test("사양 확인 상태", () => {
    assert.equal(factVerificationLabel("CONFIRMED"), "확인됨");
    assert.equal(factVerificationLabel("DISPUTED"), "이견 있음");
    assert.equal(factVerificationLabel("UNREVIEWED"), "사용자 확인 전");
    assert.equal(factVerificationLabel(null), "사용자 확인 전");
  });

  test("확인 시각의 대상은 가격과 사양을 구분한다", () => {
    assert.equal(factKindLabel("가격"), "가격");
    assert.equal(factKindLabel("무게"), "사양");
    assert.equal(factKindLabel(null), "사양");
  });
});

describe("factNames", () => {
  const productFacts = [
    { optionId: "a", facts: [{ name: "무게" }, { name: "배터리" }] },
    { optionId: "b", facts: [{ name: "배터리" }, { name: "ANC" }] },
    { optionId: "c", facts: null },
  ];

  test("템플릿의 사양 목록을 우선한다. 빈 목록도 템플릿 값이다", () => {
    assert.deepEqual(factNames(["가격", "무게"], productFacts), ["가격", "무게"]);
    assert.deepEqual(factNames([], productFacts), []);
  });

  test("템플릿이 없으면 수집 사양 이름을 처음 나온 순서로 중복 없이 쓴다", () => {
    assert.deepEqual(factNames(undefined, productFacts), ["무게", "배터리", "ANC"]);
    assert.deepEqual(factNames(null, productFacts), ["무게", "배터리", "ANC"]);
    assert.deepEqual(factNames(undefined, null), []);
  });
});
