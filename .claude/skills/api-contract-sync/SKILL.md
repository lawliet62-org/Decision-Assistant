---
name: api-contract-sync
description: backend API(controller·DTO)를 바꾼 뒤 generated OpenAPI, docs/api/openapi.json, frontend 생성 타입을 순서대로 갱신하고 계약 drift를 검증한다. API 변경 작업의 마무리 단계에서 사용한다.
---

# API 계약 동기화

source of truth는 [API contract](../../../docs/api-contract.md)다. 이 skill은 그 변경 순서를 실행 가능한 절차로 옮긴 것이며, 문서와 다르면 문서를 따른다.

## 전제

- backend controller·DTO 변경과 그 integration test가 이미 있다. 계약을 바꾸려고 test를 고치지 않는다.
- integration test는 Testcontainers PostgreSQL을 쓰므로 Docker가 필요하다. Docker가 없으면 3단계 이후를 진행하지 말고 실행하지 못했다고 보고한다.
- 같은 worktree에서 다른 Gradle 검증이 돌고 있지 않은지 확인한다([사례](../../../docs/troubleshooting/parallel-gradle-test-output.md)).

## 절차

1. `npm run backend:integration`을 실행한다. 성공하면 `backend/build/generated/openapi.json`이 생성된다.
2. 생성물과 저장된 계약의 차이를 먼저 읽는다.

   ```bash
   git diff --no-index docs/api/openapi.json backend/build/generated/openapi.json
   ```

   - 의도한 변경만 있는지 확인한다. 의도하지 않은 schema·path 변경이 있으면 멈추고 원인을 보고한다.
   - 값·타입 변경 없이 객체 키 순서만 바뀌었으면 [OpenAPI 속성 순서 drift](../../../docs/troubleshooting/openapi-property-order.md)를 따른다. 검사를 통과시키려고 무조건 덮어쓰지 않는다.
3. 확인한 생성물을 `docs/api/openapi.json`에 반영한다.
4. `npm --prefix frontend run api:generate`로 `frontend/shared/api/schema.d.ts`를 재생성한다. 이 파일을 손으로 고치지 않는다.
5. `npm run check`로 drift 검사와 frontend production build를 확인한다.

## 보고

- 계약 diff 요약(추가·변경·삭제된 path와 schema)
- breaking change 여부와 frontend 영향 범위
- 실행한 명령과 결과, 실행하지 못한 단계와 이유
