import { describe, test } from "node:test";
import assert from "node:assert/strict";
import {
  activateConstraintResults, addCriterionValues, addOptionCells, emptyConstraintResult, emptyValue, ensureCellValue, needsManualResult, newOption,
  removeConstraintResults, removeCriterionReferences, removeOptionCells, type LegacyConstraint, type LegacyConstraintResult, type LegacyValue,
} from "./legacy-draft.ts";

const ids = (...values: string[]) => { const queue = [...values]; return () => queue.shift() ?? assert.fail("예상보다 많은 id를 만들었습니다."); };
const noId = () => assert.fail("id를 만들면 안 됩니다.");
const criterion = (id: string, active = true) => ({ id, name: id, kind: "RATING_1_TO_5" as const, direction: "NOT_APPLICABLE" as const, weight: 1, active });
const option = (id: string) => ({ id, name: id });
const constraint = (id: string, kind: LegacyConstraint["kind"], active: boolean, criterionId?: string): LegacyConstraint => ({ id, name: id, kind, active, criterionId });
const value = (optionId: string, criterionId: string, extra: Partial<LegacyValue> = {}): LegacyValue => ({ id: `${optionId}-${criterionId}`, optionId, criterionId, certainty: "CONFIRMED", ...extra });
const result = (optionId: string, constraintId: string, status: LegacyConstraintResult["status"] = "PASS"): LegacyConstraintResult => ({ id: `${optionId}-${constraintId}`, optionId, constraintId, status });

describe("빈 칸과 빈 조건 결과", () => {
  test("새 칸은 확정 값 자리이고 새 조건 결과는 확인 전(UNKNOWN)이다", () => {
    assert.deepEqual(emptyValue("o", "c", ids("v1")), { id: "v1", optionId: "o", criterionId: "c", certainty: "CONFIRMED" });
    assert.deepEqual(emptyConstraintResult("o", "k", ids("r1")), { id: "r1", optionId: "o", constraintId: "k", status: "UNKNOWN", note: "" });
  });

  for (const [kind, manual] of [["NUMERIC_MIN", false], ["NUMERIC_MAX", false], ["BOOLEAN_REQUIRED", true], ["MANUAL", true]] as const) {
    test(`${kind} 조건은 후보별 결과를 ${manual ? "직접 고른다" : "값으로 판정해 고르지 않는다"}`, () => {
      assert.equal(needsManualResult({ kind }), manual);
    });
  }

  test("새 후보 이름은 현재 후보 수 다음 번호이고 나머지 입력은 빈 문자열이다", () => {
    assert.deepEqual(newOption("o3", 2), { id: "o3", name: "Option 3", description: "", sourceUrl: "", sourceText: "" });
    assert.equal(newOption("o1", 0).name, "Option 1");
  });
});

describe("후보 추가·삭제", () => {
  test("후보를 추가하면 비활성 기준을 포함한 모든 기준에 빈 값을, 활성 비수치 조건에만 UNKNOWN 결과를 붙인다", () => {
    const values = [value("a", "c1", { rating: 4 })];
    const results = [result("a", "manual")];
    const next = addOptionCells(values, results, [criterion("c1"), criterion("c2", false)], [
      constraint("manual", "MANUAL", true), constraint("bool", "BOOLEAN_REQUIRED", true),
      constraint("off", "MANUAL", false), constraint("budget", "NUMERIC_MAX", true),
    ], "b", ids("v1", "v2", "r1", "r2"));
    assert.deepEqual(next.values, [values[0],
      { id: "v1", optionId: "b", criterionId: "c1", certainty: "CONFIRMED" },
      { id: "v2", optionId: "b", criterionId: "c2", certainty: "CONFIRMED" }]);
    assert.deepEqual(next.constraintResults, [results[0],
      { id: "r1", optionId: "b", constraintId: "manual", status: "UNKNOWN", note: "" },
      { id: "r2", optionId: "b", constraintId: "bool", status: "UNKNOWN", note: "" }]);
    assert.equal(values.length, 1, "원본 값 배열을 바꾸지 않는다");
    assert.equal(results.length, 1, "원본 결과 배열을 바꾸지 않는다");
  });

  test("기준과 조건이 없으면 후보만 추가하고 값·결과는 그대로다", () => {
    assert.deepEqual(addOptionCells([], [], [], [], "a", noId), { values: [], constraintResults: [] });
  });

  test("후보를 삭제하면 그 후보의 값과 조건 결과만 지우고 다른 후보의 입력은 남긴다", () => {
    const values = [value("a", "c1"), value("b", "c1"), value("a", "c2"), value("b", "c2")];
    const results = [result("a", "k"), result("b", "k", "FAIL")];
    const next = removeOptionCells(values, results, "a");
    assert.deepEqual(next.values, [values[1], values[3]]);
    assert.deepEqual(next.constraintResults, [results[1]]);
    assert.equal(values.length, 4, "원본 값 배열을 바꾸지 않는다");
  });

  test("id가 없는 후보를 삭제해도 id가 있는 다른 후보의 입력은 지우지 않는다", () => {
    const values = [value("a", "c1")];
    assert.deepEqual(removeOptionCells(values, [result("a", "k")], undefined), { values, constraintResults: [result("a", "k")] });
  });
});

describe("기준 추가·삭제", () => {
  test("기준을 추가하면 기존 후보마다 빈 값을 붙인다", () => {
    const values = [value("a", "c1", { rating: 3 })];
    assert.deepEqual(addCriterionValues(values, [option("a"), option("b")], "c2", ids("v1", "v2")), [values[0],
      { id: "v1", optionId: "a", criterionId: "c2", certainty: "CONFIRMED" },
      { id: "v2", optionId: "b", criterionId: "c2", certainty: "CONFIRMED" }]);
  });

  test("후보가 없으면 기준을 추가해도 값은 늘지 않는다", () => {
    assert.deepEqual(addCriterionValues([], [], "c1", noId), []);
  });

  test("기준을 삭제하면 그 기준의 값을 지우고, 그 기준을 쓰던 조건은 연결을 끊고 끄며 다른 조건은 그대로 둔다", () => {
    const values = [value("a", "price", { numericValue: 100 }), value("a", "sound", { rating: 4 })];
    const constraints = [constraint("max", "NUMERIC_MAX", true, "price"), constraint("min", "NUMERIC_MIN", true, "weight"), constraint("manual", "MANUAL", true)];
    const next = removeCriterionReferences(values, constraints, "price");
    assert.deepEqual(next.values, [values[1]]);
    assert.deepEqual(next.constraints, [
      { id: "max", name: "max", kind: "NUMERIC_MAX", active: false, criterionId: undefined },
      constraints[1], constraints[2]]);
    assert.equal(constraints[0].active, true, "원본 조건을 바꾸지 않는다");
  });
});

describe("조건 삭제·활성화와 값 추가", () => {
  test("조건을 삭제하면 그 조건의 결과만 지운다", () => {
    const results = [result("a", "k1"), result("a", "k2"), result("b", "k1")];
    assert.deepEqual(removeConstraintResults(results, "k1"), [results[1]]);
  });

  test("비수치 조건을 켜면 결과가 없는 후보에만 UNKNOWN 결과를 붙이고 이미 고른 결과는 유지한다", () => {
    const results = [result("a", "manual", "FAIL"), result("b", "other")];
    const next = activateConstraintResults(results, [option("a"), option("b"), option("c")], constraint("manual", "MANUAL", true), true, ids("r1", "r2"));
    assert.deepEqual(next, [...results,
      { id: "r1", optionId: "b", constraintId: "manual", status: "UNKNOWN", note: "" },
      { id: "r2", optionId: "c", constraintId: "manual", status: "UNKNOWN", note: "" }]);
  });

  test("모든 후보에 결과가 있으면 다시 켜도 결과를 중복으로 만들지 않는다", () => {
    const results = [result("a", "manual"), result("b", "manual")];
    assert.deepEqual(activateConstraintResults(results, [option("a"), option("b")], constraint("manual", "BOOLEAN_REQUIRED", true), true, noId), results);
  });

  test("조건을 끄거나 수치 조건을 켜면 결과를 바꾸지 않는다", () => {
    const results = [result("a", "x")];
    assert.equal(activateConstraintResults(results, [option("b")], constraint("manual", "MANUAL", false), false, noId), results);
    assert.equal(activateConstraintResults(results, [option("b")], constraint("max", "NUMERIC_MAX", true), true, noId), results);
    assert.equal(activateConstraintResults(results, [option("b")], constraint("min", "NUMERIC_MIN", true), true, noId), results);
  });

  test("값 추가는 같은 칸이 없을 때만 빈 값을 붙이고, 있으면 같은 배열을 돌려준다", () => {
    const values = [value("a", "c1", { rating: 2 })];
    assert.equal(ensureCellValue(values, "a", "c1", noId), values);
    assert.deepEqual(ensureCellValue(values, "a", "c2", ids("v1")), [values[0], { id: "v1", optionId: "a", criterionId: "c2", certainty: "CONFIRMED" }]);
    assert.deepEqual(ensureCellValue(values, "b", "c1", ids("v2")), [values[0], { id: "v2", optionId: "b", criterionId: "c1", certainty: "CONFIRMED" }]);
  });
});
