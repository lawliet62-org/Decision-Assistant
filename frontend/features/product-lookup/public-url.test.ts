import { describe, test } from "node:test";
import assert from "node:assert/strict";
import { parsePublicHttpUrl } from "./public-url.ts";

// 기대값의 근거: docs/business-rules.md BR-EVD-01(공개 HTTP(S) URL만, 인증 정보 불허)
describe("parsePublicHttpUrl", () => {
  const accepted: [string, string][] = [
    ["https://store.example.com/p/1", "https://store.example.com/p/1"],
    ["http://example.com", "http://example.com/"],
    ["  https://example.com/a b  ", "https://example.com/a%20b"],
    ["HTTPS://Example.COM/Path", "https://example.com/Path"],
  ];
  for (const [input, expected] of accepted) {
    test(`${JSON.stringify(input)}를 ${expected}로 받는다`, () => assert.equal(parsePublicHttpUrl(input), expected));
  }

  const rejected = [
    "", "   ", "example.com/p/1", "/relative/path", "javascript:alert(1)", "ftp://example.com/file", "file:///etc/passwd",
    "data:text/html,hi", "https://user@example.com/", "https://user:secret@example.com/", "https://:secret@example.com/", "https://",
  ];
  for (const input of rejected) {
    test(`${JSON.stringify(input)}는 거절한다`, () => assert.equal(parsePublicHttpUrl(input), undefined));
  }
});
