import { describe, test } from "node:test";
import assert from "node:assert/strict";
import { adjustBudget, budgetAmount, budgetSummary, canDecreaseBudget, canIncreaseBudget, parseBudgetText, toggleBudgetLimit } from "./budget.ts";

// 기대값의 근거: docs/business-rules.md '예산 입력 UI'
describe("budgetAmount", () => {
  test("원 단위 값을 만원 값으로 바꾸고 null·undefined는 제한 없음이다", () => {
    assert.equal(budgetAmount(50000), 5);
    assert.equal(budgetAmount(100000000), 10000);
    assert.equal(budgetAmount(null), undefined);
    assert.equal(budgetAmount(undefined), undefined);
  });

  test("만원 단위가 아닌 저장 금액은 열기만 해서는 반올림하지 않는다", () => {
    assert.equal(budgetAmount(12345), 1.2345);
    assert.equal(budgetAmount(0), 0);
  });
});

describe("adjustBudget", () => {
  const cases: [string, number | null | undefined, number, number][] = [
    ["5만원에서 +1", 50000, 1, 60000],
    ["5만원에서 +5", 50000, 5, 100000],
    ["5만원에서 −1", 50000, -1, 40000],
    ["5만원에서 −5는 하한 1만원에서 멈춘다", 50000, -5, 10000],
    ["1만원에서 −1은 1만원에 머문다", 10000, -1, 10000],
    ["2만원에서 −5는 1만원에서 멈춘다", 20000, -5, 10000],
    ["10,000만원에서 +1은 상한에 머문다", 100000000, 1, 100000000],
    ["9,998만원에서 +5는 10,000만원에서 멈춘다", 99980000, 5, 100000000],
    ["값이 없으면 5만원을 기준으로 +1", undefined, 1, 60000],
    ["값이 null이면 5만원을 기준으로 −5", null, -5, 10000],
    ["12,345원은 1만원으로 반올림한 뒤 +1", 12345, 1, 20000],
    ["15,000원은 2만원으로 반올림한 뒤 −1", 15000, -1, 10000],
    ["25,000원은 3만원으로 반올림한 뒤 +1", 25000, 1, 40000],
    ["5,000원은 1만원으로 반올림한 뒤 −1이어도 하한에 머문다", 5000, -1, 10000],
  ];
  for (const [name, value, delta, expected] of cases) {
    test(name, () => assert.equal(adjustBudget(value, delta), expected));
  }
});

describe("parseBudgetText", () => {
  test("빈칸은 제한 없음으로 받아들인다", () => {
    assert.deepEqual(parseBudgetText(""), { accepted: true, value: undefined });
  });

  for (const [text, expected] of [["1", 10000], ["5", 50000], ["10000", 100000000], ["9999", 99990000]] as const) {
    test(`범위 안의 정수 "${text}"를 원 단위 ${expected}로 바꾼다`, () => {
      assert.deepEqual(parseBudgetText(text), { accepted: true, value: expected });
    });
  }

  for (const text of ["0", "10001", "-1", "1.5", "1e3", " 5", "5 ", "abc", "５", "+5"]) {
    test(`범위 밖이거나 정수가 아닌 "${text}"는 무시한다`, () => {
      assert.deepEqual(parseBudgetText(text), { accepted: false });
    });
  }
});

describe("증감 버튼 활성 상태", () => {
  test("하한에서는 줄일 수 없고 상한에서는 늘릴 수 없다", () => {
    assert.equal(canDecreaseBudget(10000), false);
    assert.equal(canIncreaseBudget(10000), true);
    assert.equal(canDecreaseBudget(100000000), true);
    assert.equal(canIncreaseBudget(100000000), false);
  });

  test("하한 바로 위와 상한 바로 아래에서는 양쪽 모두 가능하다", () => {
    assert.equal(canDecreaseBudget(20000), true);
    assert.equal(canIncreaseBudget(99990000), true);
  });

  test("하한보다 작은 저장 금액은 줄일 수 없다", () => {
    assert.equal(canDecreaseBudget(5000), false);
  });

  test("제한 없음에서는 양쪽 모두 가능하다", () => {
    for (const value of [undefined, null]) {
      assert.equal(canDecreaseBudget(value), true);
      assert.equal(canIncreaseBudget(value), true);
    }
  });
});

describe("제한 없음 전환과 안내", () => {
  test("제한 없음에서 다시 설정하면 기본값 5만원이고, 금액이 있으면 제한 없음으로 바꾼다", () => {
    assert.equal(toggleBudgetLimit(undefined), 50000);
    assert.equal(toggleBudgetLimit(null), 50000);
    assert.equal(toggleBudgetLimit(70000), undefined);
    assert.equal(toggleBudgetLimit(0), undefined);
  });

  test("요약은 원 단위 천 단위 구분으로 표시한다", () => {
    assert.equal(budgetSummary(50000), "최대 50,000원");
    assert.equal(budgetSummary(100000000), "최대 100,000,000원");
    assert.equal(budgetSummary(12345), "최대 12,345원");
    assert.equal(budgetSummary(null), "예산 제한 없음");
    assert.equal(budgetSummary(undefined), "예산 제한 없음");
  });
});
