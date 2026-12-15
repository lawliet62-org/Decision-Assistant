// API 오류 응답(Problem Details)을 화면 문구로 바꾼다. 검증 위반 목록을 detail보다 우선한다.
type Problem = { detail?: string | null; violations?: string[] | null };

export const DEFAULT_PROBLEM_MESSAGE = "요청을 처리하지 못했습니다.";

export function problemMessage(error: unknown): string {
  const problem = error as Problem | undefined;
  return problem?.violations?.join(" · ") ?? problem?.detail ?? DEFAULT_PROBLEM_MESSAGE;
}
