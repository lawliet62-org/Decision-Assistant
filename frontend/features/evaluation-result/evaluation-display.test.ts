import { describe, test } from "node:test";
import assert from "node:assert/strict";
import { llmConclusion, llmMissingText, scoreText, sortByScore } from "./evaluation-display.ts";

// 기대값의 근거: docs/business-rules.md BR-EVAL-02(FAIL이면 점수가 높아도 제외), BR-EVAL-03, BR-AI-04(보류 시 추천 없음)
describe("sortByScore", () => {
  test("점수 내림차순이며 원본 순서를 바꾸지 않는다", () => {
    const options = [{ optionId: "a", score: 0.5 }, { optionId: "b", score: 0.9 }, { optionId: "c", score: 0.7 }];
    assert.deepEqual(sortByScore(options).map(option => option.optionId), ["b", "c", "a"]);
    assert.deepEqual(options.map(option => option.optionId), ["a", "b", "c"]);
  });

  test("같은 점수는 응답 순서를 유지하고 점수가 없으면 0으로 본다", () => {
    const options = [{ optionId: "a", score: null }, { optionId: "b", score: 0.4 }, { optionId: "c", score: 0.4 }, { optionId: "d", score: 0 }];
    assert.deepEqual(sortByScore(options).map(option => option.optionId), ["b", "c", "a", "d"]);
  });

  test("결과가 없으면 빈 목록이다", () => {
    assert.deepEqual(sortByScore(null), []);
    assert.deepEqual(sortByScore(undefined), []);
  });
});

describe("scoreText", () => {
  test("필수 조건을 통과하지 못한 후보는 점수가 높아도 제외로 표시한다", () => {
    assert.equal(scoreText({ feasible: false, score: 0.99 }), "제외");
    assert.equal(scoreText({ score: 0.99 }), "제외");
  });

  test("통과한 후보의 점수는 소수 둘째 자리로 표시한다", () => {
    assert.equal(scoreText({ feasible: true, score: 0.756 }), "0.76");
    assert.equal(scoreText({ feasible: true, score: 0.5 }), "0.50");
    assert.equal(scoreText({ feasible: true, score: 1 }), "1.00");
    assert.equal(scoreText({ feasible: true, score: 0 }), "0.00");
  });

  test("통과했지만 점수가 없으면 표시할 값이 없다", () => {
    assert.equal(scoreText({ feasible: true, score: null }), undefined);
  });
});

describe("LLM 표시", () => {
  test("보류하면 추천 Option을 표시하지 않는다", () => {
    assert.equal(llmConclusion({ abstained: true, recommendedOptionId: "o1" }), "결론 보류");
  });

  test("보류하지 않으면 추천 Option을 표시한다", () => {
    assert.equal(llmConclusion({ abstained: false, recommendedOptionId: "o1" }), "추천 Option: o1");
  });

  test("LLM 결과가 없으면 실패 사유를, 사유도 없으면 미요청 안내를 표시한다", () => {
    assert.equal(llmMissingText("provider 응답 시간이 초과되었습니다."), "provider 응답 시간이 초과되었습니다.");
    assert.equal(llmMissingText(null), "LLM 평가를 요청하지 않았습니다.");
    assert.equal(llmMissingText(undefined), "LLM 평가를 요청하지 않았습니다.");
  });
});
