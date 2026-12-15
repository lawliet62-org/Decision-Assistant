// 결정 목록의 URL 탐색 상태, 상태 그룹, 선택·삭제 결과 판정(BR-LIST-01, BR-DELETE-01).
import type { components } from "@/shared/api/schema";

export type Summary = components["schemas"]["DecisionSummary"];
export type Count = components["schemas"]["StatusCount"];
export type Status = NonNullable<Summary["status"]>;
export type Sort = "UPDATED_AT" | "CREATED_AT" | "TITLE" | "TEMPLATE_KEY";
export type Direction = "ASC" | "DESC";

/** 화면의 상태 그룹. 보류·구매하지 않음은 결정 완료(CHOSEN) 그룹에 포함한다. */
export const STATUSES: Status[] = ["DRAFT", "CHOSEN", "ARCHIVED"];
export const SORTS: Record<Sort, string> = { UPDATED_AT: "수정일", CREATED_AT: "생성일", TITLE: "제목", TEMPLATE_KEY: "제품군" };
export const MAX_PAGE = 1000000;

export function groupStatus(status?: Status | null): Status | null | undefined {
  return (status === "ABANDONED" || status === "DEFERRED") ? "CHOSEN" : status;
}

/** URL·이전 링크의 상태 값을 그룹 값으로 바꾼다. 알 수 없는 값은 그대로 둔다. */
function groupValue(value: string): string {
  return (value === "ABANDONED" || value === "DEFERRED") ? "CHOSEN" : value;
}

/** 그룹 범위를 API 상태 목록으로 펼친다. */
export function apiStatuses(scope: Status[]): Status[] {
  return scope.flatMap(s => s === "CHOSEN" ? ["CHOSEN", "ABANDONED", "DEFERRED"] as Status[] : [s]);
}

/** API의 상태별 건수를 화면 그룹별 건수로 합친다. */
export function groupCounts(items: Count[]): Count[] {
  return STATUSES.map(status => ({ status, count: items.filter(item => groupStatus(item.status) === status).reduce((sum, item) => sum + (item.count ?? 0), 0) }));
}

function countOf(counts: Count[] | undefined, status: Status): number {
  return counts?.find(item => item.status === status)?.count ?? 0;
}

/** 기존 호환 ARCHIVED 상태는 해당 결정이 있을 때만 그룹·필터 선택지로 표시한다. */
export function shownStatuses(counts?: Count[]): Status[] {
  return STATUSES.filter(s => s !== "ARCHIVED" || countOf(counts, s) > 0);
}

/** URL이 지정한 상태. 지정이 없으면 표시하는 상태 전체다. 결과 없음 안내에 사용한다. */
export function requestedStatuses(params: URLSearchParams, shown: Status[]): Status[] {
  if (!params.has("statuses")) return shown;
  const values = params.get("statuses")!.split(",").map(groupValue);
  return STATUSES.filter(s => values.includes(s));
}

/** 화면의 선택·그룹·일괄 선택은 표시하는 상태로 제한한다. */
export function selectedStatuses(requested: Status[], shown: Status[]): Status[] {
  return requested.filter(s => shown.includes(s));
}

export function openedStatuses(params: URLSearchParams): string[] {
  return (params.get("open") ?? "").split(",").map(groupValue);
}

/** 그룹을 열거나 닫은 뒤의 open 파라미터 값. */
export function toggleOpened(opened: string[], status: Status, open: boolean): string {
  return (open ? opened.filter(item => item !== status) : [...opened.filter(Boolean), status]).join(",");
}

export function parseSort(params: URLSearchParams): Sort {
  const raw = params.get("sort");
  return raw && Object.hasOwn(SORTS, raw) ? raw as Sort : "UPDATED_AT";
}

export function parseDirection(params: URLSearchParams): Direction {
  return params.get("direction") === "ASC" ? "ASC" : "DESC";
}

/** 그룹별 페이지. 0 이상 MAX_PAGE 이하의 정수가 아니면 첫 페이지다. */
export function parsePage(params: URLSearchParams, status: Status): number {
  const value = Number(params.get(`page.${status}`) ?? 0);
  return Number.isInteger(value) && value >= 0 && value <= MAX_PAGE ? value : 0;
}

/** 필터·정렬 변경은 모든 그룹의 페이지를 초기화한다. */
export function resetPages(params: URLSearchParams): void {
  STATUSES.forEach(s => params.delete(`page.${s}`));
}

/**
 * 범위의 결정이 모두 선택됐는지. 건수가 있는 상태마다 전체 선택 시점의 snapshot이 현재 건수와 같고
 * snapshot의 모든 결정이 선택돼 있어야 한다. 건수가 있는 상태가 없으면 false다.
 */
export function isScopeSelected(scope: Status[], counts: Count[] | undefined, snapshots: Partial<Record<Status, Summary[]>>, chosen: Record<string, Summary>): boolean {
  const populated = scope.filter(s => countOf(counts, s) > 0);
  return populated.length > 0 && populated.every(s => {
    const snapshot = snapshots[s];
    return !!snapshot && snapshot.length === counts?.find(item => item.status === s)?.count && snapshot.every(item => !!item.id && !!chosen[item.id]);
  });
}

/** 전체 선택 응답을 범위의 그룹별 snapshot으로 나눈다. */
export function snapshotsByGroup(scope: Status[], items: Summary[]): Partial<Record<Status, Summary[]>> {
  const next: Partial<Record<Status, Summary[]>> = {};
  scope.forEach(s => { next[s] = items.filter(item => groupStatus(item.status) === s); });
  return next;
}

/** 선택한 결정 중 현재 펼친 그룹 페이지에 보이지 않는 결정의 수. */
export function hiddenSelectionCount(chosen: Record<string, Summary>, visibleGroups: Partial<Record<Status, string[]>>): number {
  return Object.keys(chosen).filter(id => !Object.values(visibleGroups).some(ids => ids?.includes(id))).length;
}

export function selectionErrorMessage(status: number): string {
  return status === 403 || status === 404
    ? "선택 요청이 거부되었습니다. 로그인과 앱 서버 버전을 확인하고, 서버를 최신 버전으로 다시 시작한 뒤 시도해 주세요."
    : "결정 목록을 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.";
}

export type DeleteOutcome = "DELETED" | "CONFLICT" | "FAILED";

/** 삭제 응답 분류. 이미 삭제된 결정(404)은 성공으로 본다. */
export function deleteOutcome(response: { ok: boolean; status: number }): DeleteOutcome {
  if (response.ok || response.status === 404) return "DELETED";
  return response.status === 409 ? "CONFLICT" : "FAILED";
}

/** 결정은 있지만 URL이 지정한 상태에는 결정이 없는 경우. */
export function requestedHasNoResults(counts: Count[], requested: Status[]): boolean {
  return requested.length > 0 && counts.some(item => (item.count ?? 0) > 0)
    && !counts.some(item => !!item.status && requested.includes(item.status) && (item.count ?? 0) > 0);
}
