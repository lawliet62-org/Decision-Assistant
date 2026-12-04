# 질문의 자유 입력 답변이 500으로 실패하는 경우

## 증상과 기대 결과

guided 결정의 보강 질문에 "1,500,000"(예산), 선택지 "음질"(중요한 기준), 자유 입력(피할 점)으로 답하면 `POST /api/v1/decisions/{id}/questions/{question}/answer`가 HTTP 500으로 실패했다. 답변이 대상 입력(예산·weight·메모)에 반영되고 질문이 열린 목록에서 빠지는 것이 기대 결과였다.

이 결함은 테스트 보완 중 integration test에서 발견했다. 운영 환경에서 이 500이 실제로 관측됐는지는 확인하지 않았다.

## 원인과 확인 범위

확인된 사실:

- `decision_questions.answer_json`은 `jsonb` 컬럼이고(`V4__guided_decision_workspace.sql`), entity 필드 `DecisionQuestion.answer`는 `@JdbcTypeCode(SqlTypes.JSON)`인 `String`이다. JSON이 아닌 문자열이 PostgreSQL에서 거절된 재현 결과로 보면 이 문자열은 JSON 문서로 취급돼 그대로 전달된다(Hibernate 내부 동작을 따로 확인하지는 않았다).
- `DecisionService.answerQuestion`이 답변 원문을 그대로 넣었다. JSON으로 해석되지 않는 값("1,500,000", "음질", 자유 입력)은 PostgreSQL이 `invalid input syntax for type json`으로 거절하고, 이 예외가 HTTP 500이 됐다.
- 기존 integration test는 숫자 답변 `"1500000"`만 썼다. 숫자는 그 자체로 유효한 JSON이므로 통과했다.
- frontend e2e는 mock backend(`frontend/e2e/mock-backend.mjs`)가 답변 요청을 처리하므로 실제 저장 경로를 지나지 않는다.

## 조치

상태: **해결(호출부).** commit `07ff7e3`에서 답변을 JSON 문자열 값으로 직렬화해 저장한다. API와 schema는 바꾸지 않았다. 검증은 다음 테스트가 맡는다.

- `DecisionApiIntegrationTest.questionAnswersAreScopedToTheOwnersOpenDecisionAndLeaveTheOpenList`: "1,500,000"과 선택지 "음질", 따옴표가 든 자유 입력을 실제 PostgreSQL에 저장하고, "음질"의 `answer_json`이 JSON 문자열로 저장됐는지 확인한다.
- `DecisionServiceTest`의 `AnswerQuestion`: 예산·선택지·자유 입력 답변이 JSON 문자열로 직렬화되는지와 숫자가 아닌 예산의 거절을 확인한다.

남은 점:

- 수정 전에 저장된 숫자 답변은 JSON number로 남는다. 현재 API 응답은 열린(`OPEN`) 질문만 내보내므로 답변한 질문의 `answer`는 응답에 나가지 않는다(코드로 확인). 나중에 답변을 읽는 경로를 만들면 number와 string이 섞여 있음을 고려해야 한다.
- 근본 위치는 `String`을 `jsonb`에 매핑한 entity지만, 이번에는 호출부에서 직렬화해 고쳤다. 같은 필드에 값을 쓰는 다른 경로가 생기면 같은 문제가 다시 생길 수 있다.

## 다음 진단에서 반복할 판단

- `jsonb` 컬럼에 `String`을 매핑한 필드는 값이 우연히 유효한 JSON(숫자, `true`, 따옴표로 감싼 문자열)인 입력만 테스트하면 통과한다. 자유 입력 값을 저장하는 경로는 JSON이 아닌 입력으로 integration test를 둔다.
- mock backend를 쓰는 e2e는 저장 계층의 결함을 잡지 못한다. 화면 흐름이 통과해도 DB 제약·타입 변환은 실제 DB를 쓰는 integration test로 확인한다.
