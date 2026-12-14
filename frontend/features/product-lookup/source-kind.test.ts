import { describe, test } from "node:test";
import assert from "node:assert/strict";
import { sourceKindOf, sourceKindTitle } from "./source-kind.ts";

describe("sourceKindOf", () => {
  const cases: [string, string][] = [
    ["https://www.youtube.com/watch?v=1", "VIDEO"], ["https://youtu.be/1", "VIDEO"], ["https://m.youtube.com/watch?v=1", "VIDEO"],
    ["https://vimeo.com/1", "VIDEO"], ["https://blog.naver.com/a/1", "BLOG"], ["https://m.blog.naver.com/a/1", "BLOG"],
    ["https://medium.com/@a/b", "BLOG"], ["https://someone.tistory.com/1", "BLOG"],
    ["https://tistory.com/", "WEB"], ["https://music.youtube.com/x", "WEB"], ["https://notyoutube.com/", "WEB"],
    ["https://store.example.com/p/1", "WEB"], ["not a url", "WEB"], ["", "WEB"],
  ];
  for (const [url, expected] of cases) {
    test(`${JSON.stringify(url)}는 ${expected}다`, () => assert.equal(sourceKindOf(url), expected));
  }
});

describe("sourceKindTitle", () => {
  test("종류별 표시 이름", () => {
    assert.equal(sourceKindTitle("VIDEO"), "영상");
    assert.equal(sourceKindTitle("BLOG"), "블로그");
    assert.equal(sourceKindTitle("OFFICIAL_STORE"), "공식 판매처");
    assert.equal(sourceKindTitle("WEB"), "웹페이지");
  });
});
