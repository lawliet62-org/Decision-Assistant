// 추천 후보의 표시 영역 분류(BR-DISC-03, BR-DISC-04). 화면 컴포넌트는 discovery-candidates.tsx에 있다.
import type { components } from "@/shared/api/schema";

export type Candidate = components["schemas"]["CandidateSuggestionData"];
type Fact = components["schemas"]["ProductFact"];

/** 미달 영역: 서버가 미달로 분류했거나 미달 판정이 하나라도 있는 후보. */
export function isBelowCandidate(item: Candidate): boolean {
  return item.recommendationGroup === "BELOW" || !!item.requirementChecks?.some(check => check.status === "BELOW");
}

/** 근거 부족 영역: 미달이 아니고 서버가 근거 부족으로 분류한 후보. */
export function isUnknownCandidate(item: Candidate): boolean {
  return !isBelowCandidate(item) && item.recommendationGroup === "UNKNOWN";
}

export type CandidateGroups = { remaining: Candidate[]; below: Candidate[]; unknown: Candidate[]; legacy: Candidate[] };

/**
 * 후보를 기본·미달·근거 부족·이전 기준 영역으로 나눈다. 이전 기준 영역은 공식 판매처 정책의 추천에서
 * 공식 offer와 가격 상태가 없는 후보(정책 도입 전 수집)다.
 */
export function groupCandidates(candidates: Candidate[], officialPolicy?: boolean): CandidateGroups {
  const legacy = officialPolicy ? candidates.filter(item => !item.officialOffer && !item.priceStatus) : [];
  const active = candidates.filter(item => !legacy.includes(item));
  return {
    remaining: active.filter(item => !isBelowCandidate(item) && !isUnknownCandidate(item)),
    below: active.filter(isBelowCandidate),
    unknown: candidates.filter(isUnknownCandidate),
    legacy,
  };
}

/** 기본 추천 후보가 없다는 안내를 보일지. 진행 중이 아니고, 최소 조건이 있거나 공식 offer가 있는 추천에서 기본 후보가 없을 때다. */
export function showNoRecommendedNotice(groups: CandidateGroups, candidates: Candidate[], pending: boolean, hasRequirements: boolean): boolean {
  const active = candidates.filter(item => !groups.legacy.includes(item));
  return !pending && (hasRequirements || active.some(item => !!item.officialOffer)) && groups.remaining.length === 0;
}

/** 카드에 따로 표시할 사양. 공식 offer가 있으면 가격 사양을, 최소 조건 판정의 근거로 이미 보인 사양을 뺀다. */
export function displayedFacts(item: Candidate): Fact[] {
  return item.facts?.filter(fact => !(item.officialOffer && fact.name === "가격") && !item.requirementChecks?.some(check => check.facts?.some(checked => checked.name === fact.name))) ?? [];
}
