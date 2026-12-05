// 이전 형식 결정 편집기(legacy-decision-editor.tsx)의 후보·기준·조건 추가·삭제에 따른 값 정리.
// react-hook-form 호출은 화면 컴포넌트에 두고, 배열 계산만 여기서 한다. 원본 배열을 바꾸지 않는다.
import type { components } from "@/shared/api/schema";

type Criterion = components["schemas"]["CriterionData"];
type Option = components["schemas"]["OptionData"];
export type LegacyValue = components["schemas"]["OptionValueData"];
export type LegacyConstraint = components["schemas"]["ConstraintData"];
export type LegacyConstraintResult = components["schemas"]["ConstraintResultData"];

/** 새 칸의 값. 사용자가 입력할 확정 값 자리다. */
export function emptyValue(optionId: string, criterionId: string, newId: () => string): LegacyValue {
  return { id: newId(), optionId, criterionId, certainty: "CONFIRMED" };
}

/** 새 후보·조건 조합의 결과. 사용자가 확인하기 전에는 UNKNOWN이다. */
export function emptyConstraintResult(optionId: string, constraintId: string, newId: () => string): LegacyConstraintResult {
  return { id: newId(), optionId, constraintId, status: "UNKNOWN", note: "" };
}

/** 후보별로 결과를 직접 고르는 조건인지. 수치 조건은 값으로 판정하므로 결과 행이 없다. */
export function needsManualResult(constraint: Pick<LegacyConstraint, "kind">): boolean {
  return !constraint.kind.startsWith("NUMERIC");
}

/** 새 후보의 기본값. 이름은 현재 후보 수 다음 번호다. */
export function newOption(id: string, currentCount: number): Option {
  return { id, name: `Option ${currentCount + 1}`, description: "", sourceUrl: "", sourceText: "" };
}

/** 후보 추가: 모든 기준(비활성 포함)에 빈 값을, 활성인 비수치 조건에 UNKNOWN 결과를 붙인다. */
export function addOptionCells(values: LegacyValue[], results: LegacyConstraintResult[], criteria: Criterion[], constraints: LegacyConstraint[], optionId: string, newId: () => string) {
  return {
    values: [...values, ...criteria.map((criterion) => emptyValue(optionId, criterion.id!, newId))],
    constraintResults: [...results, ...constraints.filter((item) => item.active && needsManualResult(item)).map((item) => emptyConstraintResult(optionId, item.id!, newId))],
  };
}

/** 후보 삭제: 그 후보의 값과 조건 결과만 지운다. */
export function removeOptionCells(values: LegacyValue[], results: LegacyConstraintResult[], optionId: string | null | undefined) {
  return {
    values: values.filter((value) => value.optionId !== optionId),
    constraintResults: results.filter((result) => result.optionId !== optionId),
  };
}

/** 기준 추가: 기존 후보마다 빈 값을 붙인다. */
export function addCriterionValues(values: LegacyValue[], options: Option[], criterionId: string, newId: () => string): LegacyValue[] {
  return [...values, ...options.map((option) => emptyValue(option.id!, criterionId, newId))];
}

/** 기준 삭제: 그 기준의 값을 지우고, 그 기준을 쓰던 조건은 연결을 끊고 끈다. */
export function removeCriterionReferences(values: LegacyValue[], constraints: LegacyConstraint[], criterionId: string | null | undefined) {
  return {
    values: values.filter((value) => value.criterionId !== criterionId),
    constraints: constraints.map((constraint) => constraint.criterionId === criterionId ? { ...constraint, criterionId: undefined, active: false } : constraint),
  };
}

/** 조건 삭제: 그 조건의 결과만 지운다. */
export function removeConstraintResults(results: LegacyConstraintResult[], constraintId: string | null | undefined): LegacyConstraintResult[] {
  return results.filter((result) => result.constraintId !== constraintId);
}

/** 조건 활성화: 비수치 조건이면 결과가 없는 후보에만 UNKNOWN 결과를 붙인다. 끄거나 수치 조건이면 그대로다. */
export function activateConstraintResults(results: LegacyConstraintResult[], options: Option[], constraint: LegacyConstraint, active: boolean, newId: () => string): LegacyConstraintResult[] {
  if (!active || !needsManualResult(constraint)) return results;
  const additions = options
    .filter((option) => !results.some((result) => result.optionId === option.id && result.constraintId === constraint.id))
    .map((option) => emptyConstraintResult(option.id!, constraint.id!, newId));
  return [...results, ...additions];
}

/** 값 추가 버튼: 같은 칸이 없을 때만 빈 값을 붙인다. 이미 있으면 같은 배열을 돌려준다. */
export function ensureCellValue(values: LegacyValue[], optionId: string, criterionId: string, newId: () => string): LegacyValue[] {
  if (values.some((value) => value.optionId === optionId && value.criterionId === criterionId)) return values;
  return [...values, emptyValue(optionId, criterionId, newId)];
}
