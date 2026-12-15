// CSRF 토큰 쿠키 해석과 토큰이 필요한 요청 판정. Spring Security의 XSRF-TOKEN 쿠키와 X-XSRF-TOKEN 헤더를 쓴다.
const COOKIE_PREFIX = "XSRF-TOKEN=";
const SAFE_METHODS = ["GET", "HEAD", "OPTIONS", "TRACE"];

/** document.cookie 문자열에서 XSRF-TOKEN 값을 꺼낸다. 없으면 undefined. */
export function csrfTokenFromCookie(cookie: string): string | undefined {
  const value = cookie.split("; ").find((item) => item.startsWith(COOKIE_PREFIX));
  return value ? decodeURIComponent(value.slice(COOKIE_PREFIX.length)) : undefined;
}

/** 상태를 바꾸는 요청에만 CSRF 헤더를 붙인다. */
export function requiresCsrfToken(method: string): boolean {
  return !SAFE_METHODS.includes(method.toUpperCase());
}
