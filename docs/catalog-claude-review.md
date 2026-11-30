# Claude Code 예약 카탈로그 점검

[ADR 0026](decisions/0026-catalog-refresh-job-and-claude-provider.md) 결정 5와 미결 결정 1·2·5의 구현이다. GitHub Actions가 주 1회 Claude Code를 실행해 운영 카탈로그 점검 결과를 PR로만 남긴다. 반복 가격·사양 갱신은 운영 job(`refresh-catalog`)이 맡고 이 점검은 진단·제안만 한다. ADR 0016의 [사양 출처 점검](../.github/workflows/catalog-source-check.yml)은 별도 workflow로 그대로 두며 AI를 쓰지 않는다.

| 항목 | 값 |
|---|---|
| workflow | [`catalog-claude-review.yml`](../.github/workflows/catalog-claude-review.yml), 지침 [`.github/claude/catalog-review.md`](../.github/claude/catalog-review.md) |
| 실행 | `schedule` 화요일 09:23 UTC(18:23 KST)와 `workflow_dispatch`. 같은 workflow는 동시에 하나만 실행한다 |
| GitHub environment | `claude-code-scheduled`(main branch만, reviewer 없음). 모든 job이 이 environment를 선언한다 |
| 비밀 | `CATALOG_READER_DATABASE_URL`(export job만), `ANTHROPIC_API_KEY`(claude job, preflight는 등록 여부만 확인), `CLAUDE_CODE_APP_PRIVATE_KEY`와 variable `CLAUDE_CODE_APP_ID`(pull-request job만) |
| 모델·상한 | `claude-opus-5-5`, effort `medium`, `--max-turns 40`, `--max-budget-usd 6`, claude job `timeout-minutes: 30` |
| 결과 | 변경이 있을 때만 `ops/catalog-review-<날짜>-<run 번호>` branch와 PR 1개. 열린 점검 PR이 있으면 새 PR을 만들지 않는다 |

실행 시각은 운영 갱신 job(`45 */6 * * *`, 최대 1시간), 03:00 backup, 03:15 purge와 그 뒤 Neon 자동 일시중지 시각을 피했다. 내보내기 한 번이 Neon compute를 깨우지만 주 1회다.

## job 구성과 신뢰 경계

1. **preflight**: main branch인지, `ANTHROPIC_API_KEY`가 등록됐는지만 본다. 키가 없으면 `enabled=false`와 notice를 남기고 나머지 job은 skip된다(workflow는 성공). DB도 깨우지 않는다.
2. **export**: [`scripts/catalog/export-catalog-status.mjs`](../scripts/catalog/export-catalog-status.mjs)가 runner의 `psql`로 `BEGIN READ ONLY`·`statement_timeout 20s` 안에서 `catalog_products`(id, revision, active, 브랜드 상태, 가격 상태, 시도 시각, `fact_reviews`), `catalog_spec_attempts`, 최근 35일 `catalog_observations`(최대 2,000행, 결과·시각·가격), 최근 3개월 `catalog_monthly_usage`만 읽는다. 외부 페이지 원문인 `price_quote`·`offer`와 manifest에 이미 있는 `purchase_url`·`facts`는 내보내지 않는다. 접속 문자열은 `PG*` 환경 변수로만 넘기고 psql 오류 원문(host·사용자 포함 가능)은 출력하지 않는다. 결과는 보존 1일 artifact로 넘긴다.
3. **claude**: `anthropics/claude-code-action`을 agent mode로 실행한다. 받는 비밀은 `ANTHROPIC_API_KEY`뿐이고 GitHub token은 기본 `GITHUB_TOKEN`(contents: read)이다. `github_token`을 생략하면 action이 OIDC(`id-token: write`)로 token을 받으려 하므로 명시한다. Claude Code 도구는 `Read, Glob, Grep, Edit, Write, WebFetch`뿐이고(Bash·웹 검색·subagent 없음) `--permission-mode dontAsk`로 허용 규칙 밖의 호출은 거부된다. 쓰기는 manifest(`earbuds.json`)와 카탈로그 문서(`docs/catalog-operations.md`, `docs/evaluations/`, `docs/troubleshooting/`)만, WebFetch는 manifest에 등록된 공식 판매처·제조사 host만 허용한다(규칙은 [`claude-review.mjs`](../scripts/catalog/claude-review.mjs)가 manifest에서 만든다). 작업 디렉터리 밖 읽기와 `.git` 읽기도 막는다. parser·테스트 같은 Java 코드는 Claude가 컴파일·테스트할 수 없고 ADR 0026 결정 5의 범위도 진단·제안이므로 수정 대상에서 뺐다. 원인 진단은 문서와 PR 본문에 남기고 코드 수정은 사람이 별도 작업으로 한다. Claude는 commit·push하지 않으며, job은 작업 트리 변경을 patch로 만들어 보존 1일 artifact로 넘긴다.
4. **pull-request**: 변경이 있을 때만 `actions/create-github-app-token`으로 이 저장소 범위의 App token(contents·pull_requests 쓰기)을 받는다. patch를 적용하기 **전에** main의 `claude-review.mjs check-patch`가 허용 경로 밖·binary·symlink·실행 mode 변경과 PR 제목·본문 형식(출처 URL 필수)을 검사하고, 통과하면 새 branch에 commit·push(force 없음)하고 PR을 만든다. App에 `workflows` 권한이 없고 `.github/`는 허용 경로 밖이다. merge는 human만 한다.

prompt injection 완화는 ADR 0026의 네 가지(최소 권한, Claude 단계에 운영·DB 자격 증명 없음, PR과 human 검토, 기존 CI `validate`) 위에 위 도구·경로·host 제한과 patch 검사를 더한 것이다. 그래도 PR 본문과 변경에 조작된 내용이 들어갈 수 있으므로 검토자는 본문의 출처를 직접 열어 확인한다. 사양 확인 시각은 PR 문구로 연장되지 않는다([카탈로그 운영](catalog-operations.md#제품사양-관리)).

## 비용

- 모델은 `claude-opus-5-5`다. [Anthropic 공식 가격표](https://platform.claude.com/docs/en/about-claude/pricing)(2026-11-30 확인)는 100만 token당 입력 $4, 5분 cache write $5, cache read $0.20, 출력 $20이다. 40 turn, 평균 문맥 8만 token(대부분 cache read), 누적 cache write 40만 token, 출력 8만 token으로 가정하면 약 $0.6 + $2 + $1.6 ≈ $4다(추정, 실측 아님). WebFetch의 페이지 요약 호출이 조금 더한다.
- 회당 상한은 `--max-budget-usd 6`이다. Claude Code의 client 측 추정치로 멈추므로 실제 청구와 다를 수 있고 조금 넘을 수 있다(공식 CLI 문서). 회당 약 $8(미결 결정 5) 안에 여유를 두려고 6으로 정했다. 실제 상한은 운영자가 Anthropic Console에서 이 용도 workspace에 거는 월 지출 한도(배분 $40)다.
- `max-turns`나 비용 상한에 걸리면 action이 실패로 끝나고 변경은 PR로 올라가지 않는다. 그런 실행이 반복되면 지침 범위를 줄이거나 상한을 다시 정한다.

## 운영 절차

1. 운영자가 `ANTHROPIC_API_KEY`(2026-12-03 KST 이후)를 `claude-code-scheduled` environment secret으로 등록한다. 키는 Console에서 이 용도 전용 workspace에 만들고 그 workspace의 월 지출 한도를 먼저 건다.
2. 첫 실행은 예약을 기다리지 않고 human이 Actions의 **카탈로그 Claude Code 점검**에서 branch `main`으로 **Run workflow**를 누른다. action은 실행 주체가 사람(`User`)인지 확인하므로 bot 계정이 dispatch하면 실패한다.
3. 실행 뒤 확인한다: export job 로그의 `catalog_status_export products=… observations=…` 한 줄, claude job의 요약(Step Summary), 변경이 있었다면 PR 본문의 출처 URL과 CI `validate`. Console의 workspace 사용량에서 회당 비용을 확인하고 위 추정과 다르면 이 문서를 고친다.
4. action은 예약 실행에서도 actor가 사람(`User`)인지 확인한다. 이 저장소의 기존 예약 workflow(Stacked PR restack)는 main의 workflow 변경 commit이 bot 작성 squash merge인데도 최근 10회 예약 실행의 actor가 모두 `lawliet62`(`User`)였다(2026-11-30 Actions API 조회). 같은 방식으로 병합되는 이 workflow도 같을 것으로 보지만 실제 실행으로는 확인하지 않았다. bot으로 잡혀 실패하면 `allowed_bots`를 추가하지 말고 human 결정을 받는다.
5. 중단: Actions 화면이나 `gh workflow disable catalog-claude-review.yml`로 workflow를 끈다. 키를 지우면 다음 실행부터 Claude 단계가 skip된다. 완전히 되돌리려면 workflow 파일을 지우는 PR을 만들고 App·읽기 role·secret을 정리한다.

## 확인하지 않은 것

- 실제 workflow 실행, 운영 Neon 접속, Anthropic API 호출, App token 발급은 이 변경에서 하지 않았다. 내보내기 SQL은 migration을 적용한 로컬 PostgreSQL 17에서만 실행해 봤다.
- action(v1.0.290)의 `parse-sdk-options.ts`는 `--model`·`--max-turns`·`--allowedTools`·`--disallowedTools`를 SDK 옵션으로 옮기고 나머지 인자(`--tools`, `--effort`, `--max-budget-usd`, `--permission-mode`, `--append-system-prompt-file`, `--json-schema`)를 CLI에 그대로 넘긴다(코드 기준). 실제로 적용되는지, `dontAsk` 모드에서 workspace의 Write가 경로 규칙대로 허용되는지는 첫 실행에서 확인한다.
- 열린 점검 PR이 있는지는 Claude 실행 뒤 pull-request job에서 확인한다. 그래서 열린 PR이 남아 있는 주에도 Claude 비용은 든다. 앞당기려면 기본 token에 `pull-requests: read`가 필요해 최소 권한(`contents: read`)을 바꾸게 되므로 이번에는 두지 않았다.
- `CLAUDE_CODE_APP_ID`에는 App ID를 넣는다고 보고 `app-id` 입력(v3.4.0에서 deprecated, 계속 허용)을 쓴다. Client ID라면 `client-id`로 바꾼다.
