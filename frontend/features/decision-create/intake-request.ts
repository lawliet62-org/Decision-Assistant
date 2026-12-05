// 추천 시작과 제품 직접 추가의 입력 상태 변환과 결정 생성 요청 구성(BR-DISC-01, BR-CAT-01, BR-AI-01, BR-EVD-01).
import type { components } from "@/shared/api/schema";

type CreateDecisionRequest = components["schemas"]["CreateDecisionRequest"];
type Template = components["schemas"]["IntakeTemplate"];
type LookupCapabilities = components["schemas"]["LookupCapabilities"];
type AiCapabilities = components["schemas"]["AiCapabilitiesResponse"];
type SelectedSource = components["schemas"]["AddSourceRequest"];
export type MinimumRequirements = Record<string, string>;
export type IntakeConsents = { search: boolean; collection: boolean; ai: boolean; sensitive: boolean };

export const MAX_SOURCES = 5;

/** 용도 선택. undefined('아직 모르겠어요')는 선택을 비우고, 같은 용도를 다시 누르면 해제한다. */
export function toggleUse(current: string[], value?: string): string[] {
  return value === undefined ? [] : current.includes(value) ? current.filter(item => item !== value) : [...current, value];
}

/** 최소 사양 선택. '상관없음'(undefined)이나 같은 선택지를 다시 누르면 조건을 지운다. 원본을 바꾸지 않는다. */
export function toggleRequirement(current: MinimumRequirements, id: string, value?: string): MinimumRequirements {
  const next = { ...current };
  if (value === undefined || current[id] === value) delete next[id]; else next[id] = value;
  return next;
}

/** 추천 시작 요청. 용도는 템플릿 순서로 보내고 템플릿에 없는 값은 버린다. 빈 제목·메모는 생략한다. */
export function discoveryCreateRequest(input: {
  template: Template; uses: string[]; budget?: number; compatibility?: string; minimumRequirements: MinimumRequirements;
  title: string; note: string; consents: IntakeConsents;
}): CreateDecisionRequest {
  const { template, consents } = input;
  return {
    templateKey: template.key, intentText: input.note || undefined, title: input.title.trim() || undefined,
    discovery: { templateVersion: template.version!, uses: (template.uses ?? []).filter(value => input.uses.includes(value)), maxBudget: input.budget,
      compatibility: input.compatibility, minimumRequirements: input.minimumRequirements,
      searchConsent: consents.search, collectionConsent: consents.collection, aiConsent: consents.ai, sensitiveDataAcknowledged: consents.sensitive },
  };
}

/** 외부 검색·수집·AI 추천 경로가 모두 켜져 있는지. 등록 제품 추천(catalog)에는 필요 없다. */
export function externalDiscoveryEnabled(web: LookupCapabilities, ai?: AiCapabilities): boolean {
  return !!web.searchEnabled && !!web.importEnabled && !!ai?.enabled;
}

/** 추천 시작 버튼 활성 조건. 등록 제품 추천은 외부 전송 동의 없이, 외부 추천은 네 가지 확인이 모두 있어야 한다. */
export function canSubmitDiscovery({ template, web, ai, consents }: { template?: Template; web?: LookupCapabilities; ai?: AiCapabilities; consents: IntakeConsents }): boolean {
  if (!template || !web) return false;
  if (web.catalogEnabled === true) return true;
  return externalDiscoveryEnabled(web, ai) && Object.values(consents).every(Boolean);
}

/** 추천 서비스가 꺼져 있다는 안내를 보일지. 설정을 모두 불러온 뒤 외부 추천 경로가 꺼져 있을 때만 보인다. */
export function discoveryUnavailable(web?: LookupCapabilities, ai?: AiCapabilities): boolean {
  return !!web && web.catalogEnabled !== true && !!ai && !externalDiscoveryEnabled(web, ai);
}

/** 직접 추가 후보 검증. 같은 URL은 한 번만, 최대 5개다. 거절 사유를 Error로 던진다. */
export function validateNewSource(sources: SelectedSource[], source: SelectedSource): void {
  if (sources.some((item) => item.url === source.url)) throw new Error("이미 추가한 페이지입니다.");
  if (sources.length >= MAX_SOURCES) throw new Error("후보는 최대 5개까지 추가할 수 있습니다.");
}

/**
 * 제품 직접 추가 요청. 동의는 해당 기능이 켜져 있을 때만 true로 보내고,
 * 민감정보 확인은 AI 동의가 있을 때만 보낸다.
 */
export function manualCreateRequest(input: {
  intentText: string; title: string; sources: SelectedSource[]; templateKey: NonNullable<CreateDecisionRequest["templateKey"]>;
  aiConsent: boolean; webConsent: boolean; acknowledged: boolean; ai?: AiCapabilities; web?: LookupCapabilities;
}): CreateDecisionRequest {
  return {
    intentText: input.intentText, title: input.title.trim() || undefined, selectedSources: input.sources, templateKey: input.templateKey,
    aiConsent: input.aiConsent && Boolean(input.ai?.enabled), webConsent: input.webConsent && Boolean(input.web?.importEnabled),
    sensitiveDataAcknowledged: input.aiConsent && input.acknowledged,
  };
}
