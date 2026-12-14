import { describe, test } from "node:test";
import assert from "node:assert/strict";
import { editedInsightNote, insightNote, memoryOutcomeLabel, pastDecisionNote, reasonLabels, reasonSummary, toggleReason } from "./decision-reasons-state.ts";

// 기대값의 근거: docs/business-rules.md BR-REASON-01('이번에도 참고'는 출처를 포함해 현재 메모에만 적용), BR-MEM-01
const templates = [{ id: "price", label: "가격", kind: "CHOSEN" as const }, { id: "fit", label: "착용감", kind: "CHOSEN" as const }];

describe("이유 선택", () => {
  test("이유를 추가하고 다시 누르면 해제한다", () => {
    assert.deepEqual(toggleReason([], "", "price"), { ids: ["price"], primary: "" });
    assert.deepEqual(toggleReason(["price", "fit"], "fit", "price"), { ids: ["fit"], primary: "fit" });
  });

  test("대표 이유를 해제하면 대표 이유도 비운다", () => {
    assert.deepEqual(toggleReason(["price", "fit"], "price", "price"), { ids: ["fit"], primary: "" });
  });

  test("템플릿에 없는 id는 그대로 표시하고 이유가 없으면 그렇게 안내한다", () => {
    assert.deepEqual(reasonLabels(["price", "retired"], templates), ["가격", "retired"]);
    assert.equal(reasonSummary(["price", "fit"], templates), "가격 · 착용감");
    assert.equal(reasonSummary([], templates), "선택한 이유 없음");
    assert.equal(reasonSummary(null, templates), "선택한 이유 없음");
  });

  test("과거 결정의 결과 표시", () => {
    assert.equal(memoryOutcomeLabel("CHOSEN", "Buds"), "Buds 선택");
    assert.equal(memoryOutcomeLabel("CHOSEN", null), "제품 선택");
    assert.equal(memoryOutcomeLabel("DEFERRED"), "보류");
    assert.equal(memoryOutcomeLabel("ABANDONED"), "포기");
  });
});

describe("과거 기록 참고 메모", () => {
  test("출처 결정·기록 id와 이유·메모 원문을 담는다", () => {
    assert.equal(pastDecisionNote({ decisionId: "d1", resolutionId: "r1", reasonIds: ["price", "fit"], rationale: "오래 써도 편함" }, templates),
      "과거 기록 참고 (d1/r1): 가격 · 착용감 오래 써도 편함");
  });

  test("이유와 메모가 없으면 null을 글자로 남기지 않는다", () => {
    assert.equal(pastDecisionNote({ decisionId: "d1", resolutionId: "r1", reasonIds: null, rationale: null }, templates), "과거 기록 참고 (d1/r1):  ");
  });

  test("AI 해석을 참고하면 출처와 해석·확인 조건을 남긴다", () => {
    assert.equal(insightNote("d1", "r1", "가격 기준이 같습니다.", ["예산 15만원", "iOS"]), "과거 기록 참고 (d1/r1) · AI 해석을 이번 결정에서 확인함: 가격 기준이 같습니다. 확인 조건: 예산 15만원 · iOS");
  });

  test("수정한 해석은 앞뒤 공백을 지워 남긴다", () => {
    assert.equal(editedInsightNote("d1", "r1", "  착용감 우선  "), "과거 기록 참고 (d1/r1) · 사용자가 수정한 해석: 착용감 우선");
  });
});
