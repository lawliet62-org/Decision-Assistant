// 비교 조건 화면의 파생 상태와 문구(BR-CMP-01). 화면 컴포넌트는 comparison-workspace.tsx에 있다.
import type { components } from "@/shared/api/schema";

export type ComparisonData = components["schemas"]["Data"];
export type ComparisonSettings = components["schemas"]["Settings"];
export type RequirementCheck = components["schemas"]["RequirementCheck"];
export type OptionComparison = components["schemas"]["OptionComparison"];
export type OptionData = components["schemas"]["OptionData"];

export function checkStatusLabel(check?: RequirementCheck): string {
  return check?.status === "MEETS" ? "충족" : check?.status === "BELOW" ? "미달" : "미확인";
}

export function money(value: number): string {
  return `${value.toLocaleString("ko-KR")}원`;
}

function resultOf(data: ComparisonData, optionId?: string | null): OptionComparison | undefined {
  return data.options?.find(item => item.optionId === optionId);
}

/** 비교 보류하지 않은 후보. */
export function visibleOptions(data: ComparisonData, options: OptionData[]): OptionData[] {
  return options.filter(option => !data.settings?.deferredOptionIds?.includes(option.id!));
}

/** 비교 중 후보가 둘 이상이고 모두 MEETS인 조건. 첫 후보의 조건 순서를 따른다. */
export function commonChecks(data: ComparisonData, visible: OptionData[]): RequirementCheck[] {
  return (resultOf(data, visible[0]?.id)?.checks ?? []).filter(check => visible.length > 1
    && visible.every(option => resultOf(data, option.id)?.checks?.some(other => other.id === check.id && other.status === "MEETS")));
}

/** 예산·ANC·호환성 중 하나라도 필수 조건으로 정했는지. 예산 0원도 조건이다. */
export function hasConditions(settings?: ComparisonSettings | null): boolean {
  return !!settings?.ancRequired || !!settings?.compatibility || settings?.maxBudget != null;
}

/** 조건이 있고, 비교 중 모든 후보에 충족(MEETS)이 아닌 조건이 하나 이상 있는지. */
export function allUnmet(data: ComparisonData, visible: OptionData[]): boolean {
  return visible.length > 0 && hasConditions(data.settings)
    && visible.every(option => !!resultOf(data, option.id)?.checks?.some(check => check.status !== "MEETS"));
}

/** 가격이 확인된 비교 중 후보를 가격 오름차순으로. 같은 가격은 응답 순서를 유지한다. */
export function pricedOptions(data: ComparisonData, visible: OptionData[]): OptionComparison[] {
  return (data.options ?? []).filter(item => visible.some(option => option.id === item.optionId) && item.price != null).sort((a, b) => a.price! - b.price!);
}

export type PriceDifference = { extra: number; samePrice: boolean; differences: RequirementCheck[]; uncertain: boolean };

/**
 * 가장 싼 후보 대비 추가 비용과 확인된 지원 차이. 예산 조건은 제외하고,
 * 이 후보가 MEETS이고 기준 후보가 BELOW인 조건만 차이로 본다. 어느 쪽이든 UNKNOWN이 있으면 불확실하다.
 */
export function priceDifference(item: OptionComparison, cheapest: OptionComparison): PriceDifference {
  const differences = item.checks?.filter(check => check.id !== "budget" && check.status === "MEETS"
    && !!cheapest.checks?.some(other => other.id === check.id && other.status === "BELOW")) ?? [];
  const uncertain = [...(item.checks ?? []), ...(cheapest.checks ?? [])].some(check => check.status === "UNKNOWN");
  return { extra: item.price! - cheapest.price!, samePrice: item.price === cheapest.price, differences, uncertain };
}

/** 저장 조건 요약 문구. */
export function savedConditionText(settings?: ComparisonSettings | null): string {
  return `${settings?.maxBudget == null ? "예산 제한 없음" : money(settings.maxBudget) + " 이하"} · ${settings?.ancRequired ? "ANC 필수" : "ANC 조건 없음"} · ${settings?.compatibility ?? "호환성 조건 없음"}`;
}

/** 후보 보류·복원. 원본 배열을 바꾸지 않는다. */
export function toggleDeferred(ids: string[] | null | undefined, optionId: string): string[] {
  const current = ids ?? [];
  return current.includes(optionId) ? current.filter(id => id !== optionId) : [...current, optionId];
}

/** 직접 확인 대상 기능. ANC 외의 조건은 현재 선택한 호환성 대상별로 확인한다(Android 확인을 iOS에 적용하지 않는다). */
export function confirmationFeature(checkId: string | null | undefined, compatibility: string): string {
  return checkId === "anc" ? "anc" : compatibility;
}

/** 조건 저장 후 사용자에게 보여 줄 변경 결과. 변화가 없으면 변화 없음 안내 한 줄이다. */
export function comparisonChangeMessages(before: ComparisonData, after: ComparisonData | null | undefined, next: ComparisonSettings, options: OptionData[] | null | undefined): string[] {
  const nameOf = (optionId?: string | null) => options?.find(item => item.id === optionId)?.name;
  const messages: string[] = [];
  for (const option of after?.options ?? []) {
    const previous = before.options?.find(item => item.optionId === option.optionId);
    for (const check of option.checks ?? []) {
      const old = previous?.checks?.find(item => item.id === check.id);
      if (!old || old.status !== check.status || old.requiredValue !== check.requiredValue)
        messages.push(`${nameOf(option.optionId)} · ${check.label}: ${old ? checkStatusLabel(old) : "조건 없음"} → ${checkStatusLabel(check)} (${check.requiredValue})`);
    }
    for (const check of previous?.checks ?? []) if (!option.checks?.some(item => item.id === check.id))
      messages.push(`${nameOf(option.optionId)} · ${check.label}: 비교 조건에서 해제`);
  }
  if (before.settings?.focus !== next.focus) messages.push(`먼저 볼 정보: ${before.settings?.focus} → ${next.focus}. 사양 표시 순서만 바뀌며 점수와 지원 판정은 바뀌지 않습니다.`);
  if (JSON.stringify(before.settings?.deferredOptionIds) !== JSON.stringify(next.deferredOptionIds)) messages.push("후보의 비교 보류 상태를 변경했습니다. 후보와 확인 기록은 보존됩니다.");
  return messages.length ? messages : ["조건을 적용했습니다. 후보별 판정에는 변화가 없습니다."];
}
