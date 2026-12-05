// 예산 입력의 순수 계산. 화면은 만원 단위, API는 원 단위다(docs/business-rules.md '예산 입력 UI').
export const BUDGET_UNIT = 10000;
export const BUDGET_MIN_MANWON = 1;
export const BUDGET_MAX_MANWON = 10000;
/** 값이 없을 때 증감과 '제한 없음 해제'의 기준 금액(만원). */
export const BUDGET_DEFAULT_MANWON = 5;

/** 원 단위 값을 화면의 만원 값으로 바꾼다. API는 예산 없음을 null로 보내므로 null도 제한 없음이다. 저장 금액은 반올림하지 않는다. */
export function budgetAmount(value?: number | null): number | undefined {
  return value == null ? undefined : value / BUDGET_UNIT;
}

/** 증감 버튼 결과(원 단위). 현재 만원 값을 반올림한 뒤 더하고 1~10,000만원 범위에서 멈춘다. */
export function adjustBudget(value: number | null | undefined, delta: number): number {
  const amount = budgetAmount(value);
  return Math.max(BUDGET_MIN_MANWON, Math.min(BUDGET_MAX_MANWON, Math.round(amount ?? BUDGET_DEFAULT_MANWON) + delta)) * BUDGET_UNIT;
}

export type BudgetTextResult = { accepted: true; value?: number } | { accepted: false };

/** 직접 입력 문자열을 해석한다. 빈칸은 제한 없음, 1~10,000 정수만 받고 그 밖의 입력은 무시한다. */
export function parseBudgetText(text: string): BudgetTextResult {
  if (text === "") return { accepted: true, value: undefined };
  if (/^\d+$/.test(text) && Number(text) >= BUDGET_MIN_MANWON && Number(text) <= BUDGET_MAX_MANWON) return { accepted: true, value: Number(text) * BUDGET_UNIT };
  return { accepted: false };
}

export function canDecreaseBudget(value?: number | null): boolean {
  const amount = budgetAmount(value);
  return !(amount !== undefined && amount <= BUDGET_MIN_MANWON);
}

export function canIncreaseBudget(value?: number | null): boolean {
  const amount = budgetAmount(value);
  return !(amount !== undefined && amount >= BUDGET_MAX_MANWON);
}

/** '5만원부터 설정'과 '제한 없음으로 변경' 버튼의 결과. */
export function toggleBudgetLimit(value?: number | null): number | undefined {
  return value == null ? BUDGET_DEFAULT_MANWON * BUDGET_UNIT : undefined;
}

export function budgetSummary(value?: number | null): string {
  return value == null ? "예산 제한 없음" : `최대 ${value.toLocaleString("ko-KR")}원`;
}
