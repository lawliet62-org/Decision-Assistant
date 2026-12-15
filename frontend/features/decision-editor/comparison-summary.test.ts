import { describe, test } from "node:test";
import assert from "node:assert/strict";
import {
  allUnmet, checkStatusLabel, commonChecks, comparisonChangeMessages, confirmationFeature, hasConditions, money, priceDifference, pricedOptions,
  savedConditionText, toggleDeferred, visibleOptions,
  type ComparisonData, type ComparisonSettings, type OptionComparison, type OptionData, type RequirementCheck,
} from "./comparison-summary.ts";

// 기대값의 근거: docs/business-rules.md BR-CMP-01
const settings = (overrides: Partial<ComparisonSettings> = {}): ComparisonSettings => ({ focus: "가격", deferredOptionIds: [], ancRequired: false, compatibility: null, maxBudget: null, ...overrides });
const check = (id: string, status: RequirementCheck["status"], requiredValue: string | null = "필수"): RequirementCheck => ({ id, label: id.toUpperCase(), status, requiredValue });
const result = (optionId: string, checks: RequirementCheck[], price: number | null = null): OptionComparison => ({ optionId, price, checks });
const options: OptionData[] = [{ id: "a", name: "A" }, { id: "b", name: "B" }, { id: "c", name: "C" }];

describe("후보 보류와 표시", () => {
  test("보류한 후보를 비교 표시에서 뺀다", () => {
    const data: ComparisonData = { settings: settings({ deferredOptionIds: ["b"] }), options: [] };
    assert.deepEqual(visibleOptions(data, options).map(option => option.id), ["a", "c"]);
  });

  test("설정이 없거나 보류 목록이 비면 모든 후보를 표시한다", () => {
    assert.deepEqual(visibleOptions({ settings: null }, options).map(option => option.id), ["a", "b", "c"]);
    assert.deepEqual(visibleOptions({ settings: settings() }, options).map(option => option.id), ["a", "b", "c"]);
  });

  test("보류 토글은 추가와 복원을 하고 원본 배열을 바꾸지 않는다", () => {
    const ids = ["a"];
    assert.deepEqual(toggleDeferred(ids, "b"), ["a", "b"]);
    assert.deepEqual(toggleDeferred(ids, "a"), []);
    assert.deepEqual(ids, ["a"]);
    assert.deepEqual(toggleDeferred(null, "a"), ["a"]);
    assert.deepEqual(toggleDeferred(undefined, "a"), ["a"]);
  });
});

describe("공통 충족 조건", () => {
  test("비교 중 모든 후보가 MEETS인 조건만 공통으로 접는다", () => {
    const data: ComparisonData = { settings: settings(), options: [
      result("a", [check("anc", "MEETS"), check("budget", "MEETS"), check("Android", "MEETS")]),
      result("b", [check("anc", "MEETS"), check("budget", "BELOW"), check("Android", "UNKNOWN")]),
    ] };
    assert.deepEqual(commonChecks(data, options.slice(0, 2)).map(item => item.id), ["anc"]);
  });

  test("비교 중 후보가 하나뿐이면 접지 않는다", () => {
    const data: ComparisonData = { settings: settings(), options: [result("a", [check("anc", "MEETS")])] };
    assert.deepEqual(commonChecks(data, options.slice(0, 1)), []);
    assert.deepEqual(commonChecks(data, []), []);
  });

  test("보류한 후보의 미달은 공통 판정에 영향을 주지 않는다", () => {
    const data: ComparisonData = { settings: settings({ deferredOptionIds: ["c"] }), options: [
      result("a", [check("anc", "MEETS")]), result("b", [check("anc", "MEETS")]), result("c", [check("anc", "BELOW")]),
    ] };
    assert.deepEqual(commonChecks(data, visibleOptions(data, options)).map(item => item.id), ["anc"]);
  });

  test("다른 후보의 판정 결과가 없으면 공통이 아니다", () => {
    const data: ComparisonData = { settings: settings(), options: [result("a", [check("anc", "MEETS")])] };
    assert.deepEqual(commonChecks(data, options.slice(0, 2)), []);
  });
});

describe("조건 유무와 모두 미충족 안내", () => {
  test("ANC·호환성·예산 중 하나라도 있으면 조건이 있다. 예산 0원도 조건이다", () => {
    assert.equal(hasConditions(settings()), false);
    assert.equal(hasConditions(null), false);
    assert.equal(hasConditions(settings({ ancRequired: true })), true);
    assert.equal(hasConditions(settings({ compatibility: "iOS" })), true);
    assert.equal(hasConditions(settings({ maxBudget: 0 })), true);
    assert.equal(hasConditions(settings({ compatibility: "" })), false);
  });

  test("조건이 있고 모든 후보에 미달 또는 미확인이 있으면 안내한다", () => {
    const data: ComparisonData = { settings: settings({ ancRequired: true }), options: [
      result("a", [check("anc", "BELOW")]), result("b", [check("anc", "MEETS"), check("budget", "UNKNOWN")]),
    ] };
    assert.equal(allUnmet(data, options.slice(0, 2)), true);
  });

  test("한 후보라도 모든 조건을 충족하면 안내하지 않는다", () => {
    const data: ComparisonData = { settings: settings({ ancRequired: true }), options: [
      result("a", [check("anc", "BELOW")]), result("b", [check("anc", "MEETS")]),
    ] };
    assert.equal(allUnmet(data, options.slice(0, 2)), false);
  });

  test("판정 결과가 없는 후보가 있으면 안내하지 않는다", () => {
    const data: ComparisonData = { settings: settings({ ancRequired: true }), options: [result("a", [check("anc", "BELOW")])] };
    assert.equal(allUnmet(data, options.slice(0, 2)), false);
  });

  test("조건이 없거나 비교 중 후보가 없으면 안내하지 않는다", () => {
    const data: ComparisonData = { settings: settings(), options: [result("a", [check("x", "BELOW")])] };
    assert.equal(allUnmet(data, options.slice(0, 1)), false);
    assert.equal(allUnmet({ settings: settings({ ancRequired: true }), options: [] }, []), false);
  });
});

describe("가격 차이와 지원 차이", () => {
  test("가격이 확인된 비교 중 후보만 오름차순으로 계산하고 보류 후보는 빠진다", () => {
    const data: ComparisonData = { settings: settings({ deferredOptionIds: ["c"] }), options: [
      result("a", [], 90000), result("b", [], 70000), result("c", [], 10000), result("d", [], null),
    ] };
    const visible = visibleOptions(data, [...options, { id: "d", name: "D" }]);
    assert.deepEqual(pricedOptions(data, visible).map(item => [item.optionId, item.price]), [["b", 70000], ["a", 90000]]);
  });

  test("같은 가격은 응답 순서를 유지하고 0원도 가격으로 본다", () => {
    const data: ComparisonData = { settings: settings(), options: [result("a", [], 50000), result("b", [], 50000), result("c", [], 0)] };
    assert.deepEqual(pricedOptions(data, options).map(item => item.optionId), ["c", "a", "b"]);
  });

  test("더 비싼 후보의 MEETS와 기준 후보의 BELOW가 모두 확인된 조건만 지원 차이다", () => {
    const cheapest = result("b", [check("anc", "BELOW"), check("iOS", "UNKNOWN"), check("budget", "BELOW"), check("multipoint", "MEETS")], 70000);
    const item = result("a", [check("anc", "MEETS"), check("iOS", "MEETS"), check("budget", "MEETS"), check("multipoint", "MEETS")], 90000);
    const difference = priceDifference(item, cheapest);
    assert.equal(difference.extra, 20000);
    assert.equal(difference.samePrice, false);
    assert.deepEqual(difference.differences.map(item => item.id), ["anc"]);
    assert.equal(difference.uncertain, true);
  });

  test("UNKNOWN을 기능 없음으로 해석하지 않는다", () => {
    const cheapest = result("b", [check("anc", "UNKNOWN")], 70000);
    const item = result("a", [check("anc", "MEETS")], 90000);
    assert.deepEqual(priceDifference(item, cheapest).differences, []);
    assert.equal(priceDifference(item, cheapest).uncertain, true);
  });

  test("더 비싼 후보 쪽의 UNKNOWN도 불확실로 표시한다", () => {
    const cheapest = result("b", [check("anc", "BELOW")], 70000);
    const item = result("a", [check("anc", "UNKNOWN")], 90000);
    assert.deepEqual(priceDifference(item, cheapest), { extra: 20000, samePrice: false, differences: [], uncertain: true });
  });

  test("미확인이 없고 차이도 없으면 불확실하지 않다", () => {
    const cheapest = result("b", [check("anc", "MEETS")], 70000);
    const item = result("a", [check("anc", "MEETS")], 70000);
    assert.deepEqual(priceDifference(item, cheapest), { extra: 0, samePrice: true, differences: [], uncertain: false });
  });

  test("판정 목록이 없어도 차이를 계산한다", () => {
    assert.deepEqual(priceDifference({ optionId: "a", price: 3, checks: null }, { optionId: "b", price: 1, checks: null }), { extra: 2, samePrice: false, differences: [], uncertain: false });
  });
});

describe("문구", () => {
  test("판정 라벨", () => {
    assert.equal(checkStatusLabel(check("x", "MEETS")), "충족");
    assert.equal(checkStatusLabel(check("x", "BELOW")), "미달");
    assert.equal(checkStatusLabel(check("x", "UNKNOWN")), "미확인");
    assert.equal(checkStatusLabel(check("x", null)), "미확인");
    assert.equal(checkStatusLabel(undefined), "미확인");
  });

  test("금액은 원 단위 천 단위 구분이다", () => {
    assert.equal(money(0), "0원");
    assert.equal(money(1234567), "1,234,567원");
  });

  test("저장 조건 요약", () => {
    assert.equal(savedConditionText(settings()), "예산 제한 없음 · ANC 조건 없음 · 호환성 조건 없음");
    assert.equal(savedConditionText(settings({ maxBudget: 150000, ancRequired: true, compatibility: "iOS" })), "150,000원 이하 · ANC 필수 · iOS");
    assert.equal(savedConditionText(settings({ maxBudget: 0 })), "0원 이하 · ANC 조건 없음 · 호환성 조건 없음");
    assert.equal(savedConditionText(null), "예산 제한 없음 · ANC 조건 없음 · 호환성 조건 없음");
  });

  test("직접 확인 대상은 ANC면 anc, 그 밖은 현재 선택한 호환성 대상이다", () => {
    assert.equal(confirmationFeature("anc", "iOS"), "anc");
    assert.equal(confirmationFeature("compatibility", "iOS"), "iOS");
    assert.equal(confirmationFeature("compatibility", "Android"), "Android");
  });
});

describe("조건 변경 결과", () => {
  const before: ComparisonData = { settings: settings({ ancRequired: true }), options: [
    result("a", [check("anc", "MEETS"), check("budget", "BELOW", "100,000원 이하")]),
    result("b", [check("anc", "UNKNOWN")]),
  ] };

  test("판정이 바뀐 조건, 새 조건, 해제된 조건을 후보별로 알린다", () => {
    const after: ComparisonData = { settings: settings({ ancRequired: true, compatibility: "iOS" }), options: [
      result("a", [check("anc", "MEETS"), check("budget", "MEETS", "150,000원 이하")]),
      result("b", [check("ios", "BELOW", "iOS")]),
    ] };
    assert.deepEqual(comparisonChangeMessages(before, after, after.settings!, options), [
      "A · BUDGET: 미달 → 충족 (150,000원 이하)",
      "B · IOS: 조건 없음 → 미달 (iOS)",
      "B · ANC: 비교 조건에서 해제",
    ]);
  });

  test("판정은 같아도 기준값이 바뀌면 알린다", () => {
    const after: ComparisonData = { settings: before.settings, options: [
      result("a", [check("anc", "MEETS"), check("budget", "BELOW", "50,000원 이하")]), result("b", [check("anc", "UNKNOWN")]),
    ] };
    assert.deepEqual(comparisonChangeMessages(before, after, before.settings!, options), ["A · BUDGET: 미달 → 미달 (50,000원 이하)"]);
  });

  test("먼저 볼 정보 변경은 표시 순서만 바뀐다고 알린다", () => {
    const next = settings({ ancRequired: true, focus: "배터리" });
    assert.deepEqual(comparisonChangeMessages(before, before, next, options), ["먼저 볼 정보: 가격 → 배터리. 사양 표시 순서만 바뀌며 점수와 지원 판정은 바뀌지 않습니다."]);
  });

  test("보류 상태 변경은 후보와 기록이 보존된다고 알린다", () => {
    const next = settings({ ancRequired: true, deferredOptionIds: ["b"] });
    assert.deepEqual(comparisonChangeMessages(before, before, next, options), ["후보의 비교 보류 상태를 변경했습니다. 후보와 확인 기록은 보존됩니다."]);
  });

  test("판정 변화가 없으면 변화 없음 한 줄이다", () => {
    assert.deepEqual(comparisonChangeMessages(before, before, before.settings!, options), ["조건을 적용했습니다. 후보별 판정에는 변화가 없습니다."]);
    assert.deepEqual(comparisonChangeMessages(before, null, before.settings!, options), ["조건을 적용했습니다. 후보별 판정에는 변화가 없습니다."]);
  });
});
