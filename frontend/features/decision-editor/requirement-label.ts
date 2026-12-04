// 최소 사양·호환성 판정과 사양 값의 표시 문구(BR-DISC-02, BR-DISC-03). 화면 컴포넌트는 product-facts.tsx에 있다.
import type { components } from "@/shared/api/schema";

type Check = components["schemas"]["RequirementCheck"];
type Fact = components["schemas"]["ProductFact"];
type ProductFactsData = components["schemas"]["ProductFactsData"];

/**
 * 판정 문구. 자동 수집 사양의 충족은 검증 완료가 아니므로, 모든 근거를 사용자가 확인했을 때만 '확인한 사양상 충족'이다.
 * 미확인은 근거 상충·표현 모호·근거 없음을 구분한다.
 */
export function requirementStatusLabel(check: Check): string {
  const confirmed = !!check.facts?.length && check.facts.every(fact => fact.verificationStatus === "CONFIRMED");
  const unknown = check.unknownReason === "CONFLICT" ? "근거가 상충함" : check.unknownReason === "AMBIGUOUS" || check.facts?.length ? "표현이 모호함" : "근거 없음";
  return check.status === "BELOW" ? "미달" : check.status === "MEETS" ? confirmed ? "확인한 사양상 충족" : "수집 사양상 충족" : unknown;
}

export function factVerificationLabel(status?: string | null): string {
  return status === "CONFIRMED" ? "확인됨" : status === "DISPUTED" ? "이견 있음" : "사용자 확인 전";
}

/** 확인 시각 문구의 종류. 가격과 그 밖의 사양을 구분한다. */
export function factKindLabel(name?: string | null): string {
  return name === "가격" ? "가격" : "사양";
}

/** 비교표의 사양 행. 템플릿의 사양 목록을 우선하고, 없으면 수집한 사양 이름을 처음 나온 순서로 중복 없이 쓴다. */
export function factNames(templateFacts: string[] | null | undefined, productFacts: ProductFactsData[] | null | undefined): string[] {
  return templateFacts ?? [...new Set(productFacts?.flatMap(item => item.facts?.map((fact: Fact) => fact.name!) ?? []) ?? [])];
}
