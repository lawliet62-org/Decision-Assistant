import { describe, test } from "node:test";
import assert from "node:assert/strict";
import { confirmationTime } from "./confirmation-time.ts";

describe("confirmationTime", () => {
  test("한국 시각을 24시간 표기와 '(한국 시간)'으로 표시한다", () => {
    assert.equal(confirmationTime("2026-12-03T05:07:00Z"), "2026. 12. 03. 14:07 (한국 시간)");
    assert.equal(confirmationTime("2026-12-03T14:59:00Z"), "2026. 12. 03. 23:59 (한국 시간)");
  });

  test("UTC 15:00은 한국 날짜의 다음 날 자정이다", () => {
    assert.equal(confirmationTime("2026-12-31T15:00:00Z"), "2027. 01. 01. 00:00 (한국 시간)");
  });

  for (const value of [null, undefined, "", "invalid"]) {
    test(`값이 없거나 해석할 수 없는 ${JSON.stringify(value)}는 null이다`, () => assert.equal(confirmationTime(value), null));
  }
});
