// 사용자가 직접 입력한 후보 URL의 1차 검증(BR-EVD-01). 공개 HTTP(S)이고 인증 정보가 없는 URL만 받는다.
// private/local host 차단은 서버 provider adapter가 맡는다.

/** 받을 수 있으면 정규화한 href, 아니면 undefined. */
export function parsePublicHttpUrl(text: string): string | undefined {
  let parsed: URL;
  try { parsed = new URL(text.trim()); } catch { return undefined; }
  if (!["https:", "http:"].includes(parsed.protocol) || parsed.username || parsed.password) return undefined;
  return parsed.href;
}
