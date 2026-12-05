// 평가 결과의 정렬과 표시 문구(BR-EVAL-02, BR-EVAL-03, BR-AI-03, BR-AI-04). Algorithm 점수와 LLM 결과는 합치지 않는다.
import type { components } from "@/shared/api/schema";

type OptionResult = components["schemas"]["OptionResult"];
type LlmAssessment = components["schemas"]["LlmAssessment"];

/** 점수 내림차순. 점수가 없으면 0으로 보고, 같은 점수는 응답 순서를 유지한다. 원본을 바꾸지 않는다. */
export function sortByScore(options: OptionResult[] | null | undefined): OptionResult[] {
  return [...(options ?? [])].sort((left, right) => (right.score ?? 0) - (left.score ?? 0));
}

/** 점수 표시. 필수 조건을 통과하지 못한 후보는 점수와 관계없이 '제외'다. */
export function scoreText(option: OptionResult): string | undefined {
  return option.feasible ? option.score?.toFixed(2) : "제외";
}

/** LLM 결론. 보류하면 추천 Option을 표시하지 않는다. */
export function llmConclusion(assessment: LlmAssessment): string {
  return assessment.abstained ? "결론 보류" : `추천 Option: ${assessment.recommendedOptionId}`;
}

/** LLM 결과가 없을 때의 안내. 실패 사유가 있으면 그것을, 없으면 미요청 안내다. */
export function llmMissingText(llmError?: string | null): string {
  return llmError ?? "LLM 평가를 요청하지 않았습니다.";
}
