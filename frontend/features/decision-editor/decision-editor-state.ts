// 결정 편집 화면의 파생 상태, 입력 변환, 요청 payload 구성. 화면 컴포넌트는 decision-editor.tsx에 있다.
import type { components } from "@/shared/api/schema";

type DecisionResponse = components["schemas"]["DecisionResponse"];
type Guidance = components["schemas"]["GuidanceData"];
type AiCapabilities = components["schemas"]["AiCapabilitiesResponse"];
type Criterion = components["schemas"]["CriterionData"];
type ConstraintResult = components["schemas"]["ConstraintResultData"];
type EvaluationRequest = components["schemas"]["CreateEvaluationRequest"];
export type DraftValue = components["schemas"]["OptionValueData"];
export type ConstraintStatus = ConstraintResult["status"];

/** 제품 선택·보류·포기는 모두 결정 완료다(BR-REASON-01). */
export function isCompletedStatus(status?: DecisionResponse["status"]): boolean {
  return ["CHOSEN", "DEFERRED", "ABANDONED"].includes(status ?? "");
}

/** 완료한 결정은 선택 기록 단계(2)에서, 그 밖은 비교 준비(0)에서 연다. */
export function initialStage(status?: DecisionResponse["status"]): number {
  return isCompletedStatus(status) ? 2 : 0;
}

/** 수집·추천이 진행 중이라 화면을 자동 갱신해야 하는지. 편집 가능한 DRAFT에서만 갱신한다. */
export function isPending(decision: Pick<DecisionResponse, "guidance" | "discovery" | "status">): boolean {
  return (decision.guidance?.processingStatus === "IMPORTING" || ["PENDING", "RUNNING"].includes(decision.discovery?.status ?? "")) && decision.status === "DRAFT";
}

/** AI 관점 평가를 고를 수 있는지. AI가 켜져 있고, 생성 시 AI 처리 동의가 있는 결정이어야 한다(guidance가 없는 이전 결정은 동의 기록이 없다). */
export function isLlmAvailable(capabilities: AiCapabilities | undefined, guidance: Guidance | null | undefined): boolean {
  return Boolean(capabilities?.enabled) && (!guidance || guidance.aiConsent === true);
}

/** 평가 요청 본문. AI 전송 동의와 민감정보 확인은 AI 관점을 실제로 포함할 때만 true다(BR-AI-01). */
export function evaluationRequest(expectedVersion: number, includeLlm: boolean, llmAvailable: boolean, acknowledged: boolean): EvaluationRequest {
  const include = includeLlm && llmAvailable;
  return { expectedVersion, includeLlm: include, aiConsent: include, sensitiveDataAcknowledged: include && acknowledged };
}

/** 평가 실행 버튼 비활성 조건: 저장 전 변경, AI 포함인데 전송 확인 전, 검증 준비가 안 된 비교. */
export function isEvaluateDisabled({ dirty, includeLlm, acknowledged, guidance }: { dirty: boolean; includeLlm: boolean; acknowledged: boolean; guidance?: Guidance | null }): boolean {
  return dirty || (includeLlm && !acknowledged) || (guidance ? guidance.readiness !== "VERIFIED_READY" : false);
}

/** 숫자 입력칸 값. 빈칸은 값 없음이다. */
export function optionalNumber(raw: string): number | undefined {
  return raw === "" ? undefined : Number(raw);
}

/**
 * 비교표 칸 편집 결과. 사용자가 입력한 값은 확인한 사실(USER·CONFIRMED)이다.
 * 수치와 1~5점 중 편집한 종류만 남긴다. 원본 배열을 바꾸지 않는다.
 */
export function upsertCellValue(current: DraftValue[], optionId: string, criterionId: string, field: "numericValue" | "rating", raw: string, newId: () => string): DraftValue[] {
  const parsed = optionalNumber(raw);
  const index = current.findIndex((item) => item.optionId === optionId && item.criterionId === criterionId);
  const next = [...current];
  const base: DraftValue = index >= 0 ? next[index] : { id: newId(), optionId, criterionId, certainty: "CONFIRMED", origin: "USER", verificationStatus: "CONFIRMED" };
  const updated = { ...base, [field]: parsed, certainty: "CONFIRMED" as const, origin: "USER" as const, verificationStatus: "CONFIRMED" as const };
  if (field === "numericValue") delete updated.rating; else delete updated.numericValue;
  if (index >= 0) next[index] = updated; else next.push(updated);
  return next;
}

/** 후보 카드의 값 표시. 값이 없으면 undefined(화면은 '미확인'). 수치에만 단위를 붙인다. */
export function formatDraftValue(value: DraftValue | undefined, unit?: string | null): string | undefined {
  if (!value || (value.numericValue == null && value.rating == null)) return undefined;
  return `${value.numericValue ?? `${value.rating}/5`}${value.numericValue != null && unit ? ` ${unit}` : ""}`;
}

/** 중요도 선택지: 1·2·3과 현재 중요도. 중복 없이 오름차순. */
export function weightChoices(weight?: number | null): number[] {
  return [...new Set([1, 2, 3, weight ?? 1])].sort((a, b) => a - b);
}

/** 점수 기준 설명 한 줄. 기준값이 없으면 '미입력'이다. */
export function criterionSummary(criterion: Pick<Criterion, "name" | "weight" | "kind" | "bestAnchor" | "worstAnchor" | "unit">): string {
  return `${criterion.name}: 중요도 ${criterion.weight}${criterion.kind === "NUMERIC_UTILITY" ? ` · 최선 ${criterion.bestAnchor ?? "미입력"}, 최악 ${criterion.worstAnchor ?? "미입력"} ${criterion.unit ?? ""}` : " · 1~5점"}`;
}

/** 후보별 필수 조건 확인 결과 갱신. 같은 조합의 기존 id를 유지하고 목록 끝으로 옮긴다. */
export function upsertConstraintResult(results: ConstraintResult[], optionId: string, constraintId: string, status: ConstraintStatus, newId: () => string): ConstraintResult[] {
  const existing = results.find((item) => item.optionId === optionId && item.constraintId === constraintId);
  return [...results.filter((item) => item !== existing), { id: existing?.id ?? newId(), optionId, constraintId, status }];
}

/** 과거 기록 참고를 현재 메모 끝에 줄을 바꿔 붙인다. 빈 메모는 건너뛴다. */
export function appendNote(notes: string | null | undefined, note: string): string {
  return [notes, note].filter(Boolean).join("\n");
}

const discoveryEmptyReasons: Record<string, string> = {
  NO_OFFICIAL_RESULTS: "이번 검색에서 공식 판매처의 제품 페이지를 찾지 못했습니다. 조건을 바꾸거나 제품을 직접 추가할 수 있습니다.",
  CATALOG_EMPTY: "등록된 제품을 준비 중입니다. 잠시 후 다시 확인하세요.",
  NO_VERIFIED_OFFERS: "찾은 공식 판매처 페이지에서 제품과 비교 가능한 가격을 확인하지 못했습니다. 제품을 직접 추가할 수 있습니다.",
  NO_NEW_PRODUCTS: "이번 검색에서는 이전 추천을 제외한 새 제품을 찾지 못했습니다. 이전 추천을 비교하거나 제품을 직접 추가할 수 있습니다.",
};
const discoveryStages: Record<string, string> = {
  QUEUED: "추천을 준비하고 있습니다…", CONFIGURATION: "추천 조건을 확인하고 있습니다…", SEARCH: "공식 판매처에서 제품을 찾고 있습니다…",
  COLLECTION: "제품의 가격과 사양을 가져오고 있습니다…", AI: "수집한 제품 정보를 정리하고 있습니다…", VALIDATION: "조건과 근거를 확인하고 있습니다…", PERSISTENCE: "추천 결과를 저장하고 있습니다…",
};

/** 빈 추천 결과의 원인 안내(BR-DISC-05). */
export function discoveryEmptyText(reason: string): string {
  return discoveryEmptyReasons[reason] ?? "이번 검색에서 추천할 제품을 확인하지 못했습니다. 제품을 직접 추가할 수 있습니다.";
}

/** 추천 진행 단계 안내. */
export function discoveryStageText(stage?: string | null): string {
  return discoveryStages[stage ?? ""] ?? "제품 정보를 찾고 있습니다…";
}

const templateLabels = { LAPTOP: "노트북", PHONE: "휴대폰", TABLET: "태블릿", MONITOR: "모니터", EARBUDS: "무선 이어폰", CUSTOM: "직접 비교" };
const statusLabels = { DRAFT: "비교 중", DEFERRED: "결정 완료 · 보류", CHOSEN: "결정 완료 · 후보 선택", ABANDONED: "결정 완료 · 구매하지 않음", ARCHIVED: "보관됨" };

/** 머리글의 제품군·상태 문구. 값이 없으면 직접 비교·비교 중으로 표시한다. */
export function decisionHeading(templateKey?: DecisionResponse["templateKey"], status?: DecisionResponse["status"]): string {
  return `${templateLabels[templateKey ?? "CUSTOM"]} · ${statusLabels[status ?? "DRAFT"]}`;
}

/** 머리글 배지. 검증 준비(VERIFIED_READY)일 때만 검증 준비됨이고, 그 밖과 guidance 없는 결정은 잠정 비교다. */
export function readinessBadge(guidance: Pick<Guidance, "readiness"> | null | undefined): { verified: boolean; label: string } {
  const verified = guidance?.readiness === "VERIFIED_READY";
  return { verified, label: verified ? "검증 준비됨" : "잠정 비교" };
}
