import { describe, test } from "node:test";
import assert from "node:assert/strict";
import { DEFAULT_PROBLEM_MESSAGE, problemMessage } from "./problem.ts";

describe("problemMessage", () => {
  test("검증 위반이 있으면 detail보다 우선해 ' · '로 잇는다", () => {
    assert.equal(problemMessage({ detail: "요청 오류", violations: ["제목이 깁니다", "후보는 5개까지입니다"] }), "제목이 깁니다 · 후보는 5개까지입니다");
    assert.equal(problemMessage({ violations: ["하나"] }), "하나");
  });

  test("위반 목록이 없으면 detail을 쓴다", () => {
    assert.equal(problemMessage({ detail: "다른 곳에서 변경되었습니다." }), "다른 곳에서 변경되었습니다.");
    assert.equal(problemMessage({ detail: "충돌", violations: null }), "충돌");
  });

  for (const error of [undefined, null, {}, { detail: null, violations: null }, "network"]) {
    test(`해석할 내용이 없는 ${JSON.stringify(error)}는 기본 문구다`, () => {
      assert.equal(problemMessage(error), DEFAULT_PROBLEM_MESSAGE);
      assert.equal(DEFAULT_PROBLEM_MESSAGE, "요청을 처리하지 못했습니다.");
    });
  }
});
