import { describe, test } from "node:test";
import assert from "node:assert/strict";
import { listDate, retentionTime } from "./list-format.ts";

describe("listDate", () => {
  test("값이 없으면 확인 필요로 표시한다", () => {
    assert.equal(listDate(null), "확인 필요");
    assert.equal(listDate(undefined), "확인 필요");
    assert.equal(listDate(""), "확인 필요");
  });

  test("UTC 15:00은 한국 날짜로 다음 날이다", () => {
    assert.equal(listDate("2026-12-03T14:59:59Z"), "2026. 12. 3.");
    assert.equal(listDate("2026-12-03T15:00:00Z"), "2026. 12. 4.");
  });
});

describe("retentionTime", () => {
  test("한국 시각과 KST 표시를 붙인다", () => {
    assert.equal(retentionTime("2026-12-03T15:00:00Z"), "2026. 12. 4. 오전 12:00:00 (KST)");
    assert.equal(retentionTime("2026-12-31T05:30:00Z"), "2026. 12. 31. 오후 2:30:00 (KST)");
  });
});
