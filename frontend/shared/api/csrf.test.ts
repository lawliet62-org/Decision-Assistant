import { describe, test } from "node:test";
import assert from "node:assert/strict";
import { csrfTokenFromCookie, requiresCsrfToken } from "./csrf.ts";

describe("csrfTokenFromCookie", () => {
  test("XSRF-TOKEN 값을 URL 디코딩해 꺼낸다", () => {
    assert.equal(csrfTokenFromCookie("XSRF-TOKEN=abc"), "abc");
    assert.equal(csrfTokenFromCookie("SESSION=s1; XSRF-TOKEN=a%2Bb%3D%3D; theme=dark"), "a+b==");
  });

  test("이름이 비슷한 다른 쿠키를 토큰으로 오인하지 않는다", () => {
    assert.equal(csrfTokenFromCookie("X-XSRF-TOKEN=wrong"), undefined);
    assert.equal(csrfTokenFromCookie("XSRF-TOKEN2=wrong; MY_XSRF-TOKEN=wrong"), undefined);
    assert.equal(csrfTokenFromCookie("X-XSRF-TOKEN=wrong; XSRF-TOKEN=right"), "right");
  });

  test("쿠키가 없으면 undefined다", () => {
    assert.equal(csrfTokenFromCookie(""), undefined);
    assert.equal(csrfTokenFromCookie("SESSION=s1"), undefined);
  });

  test("값이 빈 토큰 쿠키는 빈 문자열이며 호출부에서 토큰 없음으로 다룬다", () => {
    assert.equal(csrfTokenFromCookie("XSRF-TOKEN="), "");
  });
});

describe("requiresCsrfToken", () => {
  for (const method of ["GET", "HEAD", "OPTIONS", "TRACE", "get", "Head"]) {
    test(`안전한 메서드 ${method}에는 토큰을 붙이지 않는다`, () => assert.equal(requiresCsrfToken(method), false));
  }
  for (const method of ["POST", "PUT", "PATCH", "DELETE", "post", "delete"]) {
    test(`상태를 바꾸는 ${method}에는 토큰을 붙인다`, () => assert.equal(requiresCsrfToken(method), true));
  }
});
