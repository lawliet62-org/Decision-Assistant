# 같은 조합의 값을 새 id로 다시 저장하면 500이 나는 경우

## 증상과 기대 결과

결정 초안 저장(`PUT /api/v1/decisions/{id}/draft`)에서 같은 Option×Criterion 값(또는 같은 Option×Constraint 조건 결과)을 이전 id 없이 새 값으로 보내면 HTTP 500이 났다. 클라이언트가 값을 지웠다가 같은 조합으로 다시 만든 경우다. 이전 값은 삭제되고 새 값 하나만 남는 것이 기대 결과였다.

이 결함은 테스트 보완 중 integration test에서 발견했다. 운영 환경에서 이 500이 실제로 관측됐는지는 확인하지 않았다.

## 원인과 확인 범위

확인된 사실:

- `option_values`와 `constraint_results`에는 각각 `(option_id, criterion_id)`, `(option_id, constraint_id)` unique 제약이 있다(`V1__initial_schema.sql`).
- `DecisionService.syncValues`·`syncConstraintResults`는 요청에 없는 기존 항목을 collection에서 지우고, 같은 transaction에서 새 id의 항목을 추가했다.
- 새 행의 insert가 아직 지워지지 않은 이전 행과 unique 제약에서 충돌했고, 이 예외가 HTTP 500이 됐다. 삭제 직후 flush를 넣자 통과했다. 이 결과로 보면 flush 때 insert가 delete보다 먼저 실행된 것으로 추정한다(Hibernate 내부의 정렬 규칙을 따로 확인하지는 않았다).

판단: `DecisionServiceTest`처럼 repository를 mock으로 대체한 unit test는 SQL을 실행하지 않으므로 flush 순서와 DB 제약 위반을 드러내지 못한다.

## 조치

상태: **해결.** commit `2cd624c`에서 두 메서드가 기존 항목을 실제로 지웠을 때 바로 `decisions.flush()`를 호출해 delete를 먼저 반영하도록 바꿨다. API와 schema는 바꾸지 않았다.

검증은 `DecisionApiIntegrationTest.replacingAValueOfTheSameOptionAndCriterionWithANewIdKeepsOneValue`가 맡는다. 실제 PostgreSQL에서 값과 조건 결과를 같은 조합·새 id로 다시 저장해 200, 항목 1개, 새 값 반영, `option_values` 행 1개를 확인한다.

남은 점:

- 삭제할 항목이 있을 때마다 flush가 한 번 더 일어난다. 성능 영향은 측정하지 않았다.
- 같은 방식(collection에서 지우고 같은 unique key로 새 항목 추가)으로 동기화하는 다른 경로가 생기면 같은 문제가 다시 생길 수 있다.

## 다음 진단에서 반복할 판단

- unique 제약이 있는 자식 collection을 "지우고 다시 추가"로 동기화하는 경로는, 같은 key를 새 id로 다시 저장하는 사례를 실제 DB integration test로 둔다.
- 저장 경로에서 500이 나면 mock unit test 통과를 근거로 삼지 말고 flush 시점의 SQL 순서와 DB 제약을 먼저 확인한다.
