import { describe, test } from "node:test";
import assert from "node:assert/strict";
import { KOREA_TIME_ZONE, koreaDate } from "./korea-time.ts";

describe("koreaDate", () => {
  test("한국 시간대를 사용한다", () => assert.equal(KOREA_TIME_ZONE, "Asia/Seoul"));

  const cases: [string, string][] = [
    ["2026-12-03T14:59:59.999Z", "2026-12-03"],
    ["2026-12-03T15:00:00Z", "2026-12-04"],
    ["2026-12-31T15:00:00Z", "2027-01-01"],
    ["2026-12-31T14:59:59Z", "2026-12-31"],
    ["2028-02-28T15:00:00Z", "2028-02-29"],
    ["2026-12-04T00:00:00+09:00", "2026-12-04"],
    ["2026-12-03T23:59:59-09:00", "2026-12-04"],
    ["2026-01-05T09:00:00Z", "2026-01-05"],
  ];
  for (const [value, expected] of cases) {
    test(`${value}는 한국 날짜 ${expected}다`, () => assert.equal(koreaDate(value), expected));
  }

  for (const value of [null, undefined, "", "not-a-date", "2026-13-45T00:00:00Z"]) {
    test(`값이 없거나 해석할 수 없는 ${JSON.stringify(value)}는 undefined다`, () => assert.equal(koreaDate(value), undefined));
  }
});
