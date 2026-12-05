// 목록과 보관 관리의 날짜·시각은 브라우저 시간대와 관계없이 한국 시간으로 표시한다.
import { KOREA_TIME_ZONE } from "../../shared/format/korea-time.ts";

const listDateFormat = new Intl.DateTimeFormat("ko-KR", { dateStyle: "medium", timeZone: KOREA_TIME_ZONE });

/** 목록의 생성·수정일. 값이 없으면 "확인 필요". */
export function listDate(value?: string | null): string {
  return value ? listDateFormat.format(new Date(value)) : "확인 필요";
}

/** 복구 기한·복원 기준 시각. */
export function retentionTime(value: string): string {
  return new Date(value).toLocaleString("ko-KR", { timeZone: KOREA_TIME_ZONE }) + " (KST)";
}
