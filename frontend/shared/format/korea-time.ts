// 화면의 날짜·시각은 브라우저 시간대와 관계없이 한국 시간 기준으로 표시한다.
export const KOREA_TIME_ZONE = "Asia/Seoul";

const dateParts = new Intl.DateTimeFormat("en-US", {
  timeZone: KOREA_TIME_ZONE, year: "numeric", month: "2-digit", day: "2-digit",
});

/** API의 ISO-8601 시각을 한국 날짜 `YYYY-MM-DD`로 바꾼다. 값이 없거나 해석할 수 없으면 undefined. */
export function koreaDate(value?: string | null): string | undefined {
  if (!value) return undefined;
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return undefined;
  const parts = Object.fromEntries(dateParts.formatToParts(date).map(part => [part.type, part.value]));
  return `${parts.year}-${parts.month}-${parts.day}`;
}
