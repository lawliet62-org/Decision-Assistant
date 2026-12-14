// 결정 이유 선택과 과거 기록 참고 문구(BR-REASON-01, BR-MEM-01). 화면 컴포넌트는 decision-reasons.tsx·memory-insight.tsx에 있다.
import type { components } from "@/shared/api/schema";

type Reason = components["schemas"]["Reason"];
type Memory = components["schemas"]["Memory"];
type Kind = NonNullable<Memory["kind"]>;

/** 이유 선택 토글. 해제한 이유가 대표 이유였다면 대표 이유를 비운다. */
export function toggleReason(ids: string[], primary: string, id: string): { ids: string[]; primary: string } {
  return { ids: ids.includes(id) ? ids.filter(item => item !== id) : [...ids, id], primary: primary === id ? "" : primary };
}

/** 이유 id를 템플릿 라벨로 바꾼다. 템플릿에 없는 id는 그대로 둔다. */
export function reasonLabels(ids: string[] | null | undefined, templates: Reason[]): string[] | undefined {
  return ids?.map(id => templates.find(r => r.id === id)?.label ?? id);
}

/** 과거 기록 카드의 이유 줄. 선택한 이유가 없으면 그렇게 표시한다. */
export function reasonSummary(ids: string[] | null | undefined, templates: Reason[]): string {
  return reasonLabels(ids, templates)?.join(" · ") || "선택한 이유 없음";
}

/** 과거 결정의 결과 표시. */
export function memoryOutcomeLabel(kind: Kind | null | undefined, selectedName?: string | null): string {
  return kind === "CHOSEN" ? `${selectedName ?? "제품"} 선택` : kind === "DEFERRED" ? "보류" : "포기";
}

/** '이번에도 참고'로 현재 메모에 붙일 원문. 출처(결정/기록 id)를 포함한다. */
export function pastDecisionNote(memory: Pick<Memory, "decisionId" | "resolutionId" | "reasonIds" | "rationale">, templates: Reason[]): string {
  return `과거 기록 참고 (${memory.decisionId}/${memory.resolutionId}): ${reasonLabels(memory.reasonIds, templates)?.join(" · ") ?? ""} ${memory.rationale ?? ""}`;
}

/** AI 해석을 그대로 참고할 때의 메모. */
export function insightNote(sourceDecisionId: string | null | undefined, resolutionId: string, relevance: string | null | undefined, conditions: string[] | null | undefined): string {
  return `과거 기록 참고 (${sourceDecisionId}/${resolutionId}) · AI 해석을 이번 결정에서 확인함: ${relevance} 확인 조건: ${conditions?.join(" · ")}`;
}

/** 사용자가 수정한 해석을 참고할 때의 메모. 앞뒤 공백을 지운다. */
export function editedInsightNote(sourceDecisionId: string | null | undefined, resolutionId: string, note: string): string {
  return `과거 기록 참고 (${sourceDecisionId}/${resolutionId}) · 사용자가 수정한 해석: ${note.trim()}`;
}
