# ADR 0026: 운영 카탈로그 갱신 job, Claude API 전환과 Claude Code 예약 점검

- 상태: Accepted (방향·정책), 구현·운영 활성화 일부 완료(2026-11-30 운영 카탈로그 갱신 job 생성·첫 실행. Claude adapter·조사 실행기와 Claude Code 예약 점검의 실제 실행은 미완료)
- 날짜: 2026-11-29
- 승인: repository owner(human)가 2026-11-29에 결정 1-5와 아래 미결 결정 1-7을 정했다. 운영 리소스 생성(Cloud Run Job, Cloud Scheduler, Secret, IAM)과 각 후속 구현 PR의 병합·배포는 이 ADR에 포함하지 않으며 각각 별도로 human이 승인한다.

[ADR 0025](0025-cloud-run-neon-deployment.md)는 "지금 꺼져 있는 `@Scheduled` 기반 기능(검색·수집 worker, 알림, 카탈로그 가격·사양 갱신)을 켜려면 실행 방식을 다시 결정해야 한다"고 남겼다. 이 ADR은 그중 **카탈로그 가격·사양 갱신**의 실행 방식을 정한다. 검색·수집 worker와 알림은 다루지 않으며 계속 꺼져 있다. 함께 AI provider 구성과 GitHub Actions에서 실행하는 Claude Code의 권한 경계를 정한다.

## 배경

확인한 현재 상태(코드·문서 기준, 2026-11-29):

- 가격 갱신은 `CatalogRefreshWorker`가 `@Scheduled`(기본 1시간)로 기한이 된 활성 제품을 최대 30개 순차 처리한다. 제품을 고른 뒤 외부 요청 전에 월 시도 예약(`catalog_monthly_usage`, UTC 달)과 `ATTEMPTED` 관측을 commit하고 다음 시도를 48시간 뒤로 정한다(`CatalogProduct.attempted`). 실패도 예약과 48시간 간격을 소비한다. 판정은 `OfficialProductParser`의 결정적 검증이며 LLM을 쓰지 않는다.
- 사양 확인 시각 갱신은 제품별 `*SpecificationRefreshWorker` 24개가 각자 `@Scheduled`로 `SpecificationRefreshRunner`를 호출한다. 각 worker의 source가 공식 페이지를 직접 읽으며 worker·source 파일에는 Firecrawl 참조가 없다(grep 기준). 7일 사전 예약 뒤 모델별 Java 검증기로 대조한다. Sony용 Java 사양 worker는 없다.
- job mode(`DECISION_ASSISTANT_JOB`)는 지금 `purge-expired-decisions` 하나만 지원한다. job mode에서는 모든 `@Scheduled` 작업, `CatalogImporter`(manifest 등록), `CatalogStartupRefresh`, Flyway가 등록되지 않는다.
- 운영 Cloud Run 서비스와 purge job 정의는 `DECISION_ASSISTANT_CATALOG_REFRESH_ENABLED`·`DECISION_ASSISTANT_CATALOG_SPEC_REFRESH_ENABLED`·`DECISION_ASSISTANT_WEB_ENABLED`·`DECISION_ASSISTANT_AI_ENABLED`를 모두 `false`로 둔다. 운영 Prod Secret은 `auth0-client-secret`, `db-password` 두 개다(ADR 0025 관찰).
- Cloud Scheduler는 결제 계정당 월 3개 job이 무료이고 purge·backup이 2개를 쓴다(`0 3 * * *` backup, `15 3 * * *` purge, UTC).
- manifest의 활성 제품은 25개다. 2026-11-17 개발 실측은 25회 시도 중 Firecrawl 24회, CT06 직접 HTTP 1회였고 21회가 VERIFIED, 4회가 검증 실패(`PRICE_CONTEXT_MISSING` 2, `UNAVAILABLE` 1, `PRODUCT_MISSING` 1)였다([실측](../evaluations/catalog-refresh-2026-11-17/README.md)).
- AI provider: `decision-assistant.ai.provider` 기본값은 `gemini`이고, Secret bootstrap(`SecretEnvironmentPostProcessor`)은 `gemini`와 `openai`만 받으며 다른 값은 기동을 거부한다. `AiDataPolicy`의 민감정보 확인은 Gemini를 쓸 때만 요구한다. `GeminiDecisionAdapter`와 `OpenAiDecisionAdapter`는 같은 contract(`DecisionStructurer`, `DecisionAssessor`, `ProductDiscoverer`, `MemoryInsightContracts.Interpreter`)를 구현한다. 기본 Gemini 모델은 `application.yaml`에서 `gemini-3.5-flash-lite`이며 [ADR 0004](0004-gemini-dogfooding-provider.md) 본문의 `gemini-2.5-flash-lite`와 다르다(관찰만 기록하며 이 ADR은 바꾸지 않는다).
- 카탈로그 조사 실행기(`CatalogResearchRunner`)는 `local` profile 전용이며 OpenAI Responses API의 web search(`OpenAiCatalogResearch`)를 호출한다. 운영에는 이 실행기가 없다.
- 비용 자원: OpenAI 경로가 쓰던 월 $100 API 크레딧은 ChatGPT 구독 해지로 더 이상 제공되지 않는다. 대신 Claude API(Anthropic) 월 $100 크레딧을 2026-12-03 KST부터 쓸 수 있을 예정이다. Firecrawl은 개발과 운영이 같은 무료 계정(월 1,000크레딧)을 공유한다(human 제공 정보).

## 결정

1. **운영 카탈로그 가격·사양 갱신을 자동화한다.** 기존 job mode에 카탈로그 갱신 job을 추가하고, 같은 backend image를 Cloud Run Job으로 실행하며 Cloud Scheduler가 주기적으로 실행한다(purge·backup job과 같은 패턴). 새 공개 HTTP endpoint나 배포 단위는 추가하지 않는다. 기존 `CatalogRefreshWorker`와 Java 사양 검증기, 48시간 시도 간격, 72시간 가격 유효, 외부 요청 전 예약, 실패도 예약을 소비하는 규칙을 그대로 쓴다. 가격 판정에 LLM을 쓰지 않는다. 이 결정은 ADR 0019의 "가격 갱신은 별도 호출 예산 승인 후 활성화"에 대한 승인이며, 결정 2의 상한이 그 호출 예산이다.
2. **운영에서 Firecrawl 사용을 허용한다.** 운영 job의 앱 월 시도 상한은 500회(`DECISION_ASSISTANT_CATALOG_MONTHLY_LIMIT=500`)다. 개발과 운영이 같은 Firecrawl 무료 계정을 공유하므로 운영 job을 활성화한 뒤에는 개발 DB의 정기 가격 갱신을 중단한다. 진단용 단발 실행은 사용량 원장에 기록한다(아래 미결 항목의 결정 7). Firecrawl 추가 구매는 하지 않는다. 운영 Web 서비스의 `DECISION_ASSISTANT_WEB_ENABLED`는 계속 `false`이며, 사용자 URL 수집은 이 결정으로 켜지지 않는다. Firecrawl에는 운영자가 등록한 공개 판매 URL만 전달하고 사용자 조건·메모는 보내지 않는다([ADR 0016](0016-curated-catalog.md) 경계 유지).
3. **가격 검증에 실패한 제품은 원인을 고친 뒤 다시 조회한다.** 현재 가격 검증에 실패한 제품은 원인을 진단해, 고칠 수 있는 것은 수용 조건을 약화하지 않는 범위에서 parser나 등록 정보를 수정한 뒤 정상 예약 시점에 다시 조회한다. 판매처 측 구조 때문에 조회가 불가능한 제품은 재조회하지 않으며 필요하면 비활성화(`active:false`와 revision 증가)를 제안한다. worker는 활성 제품을 48시간마다 다시 고르므로 비활성화가 병합·배포되기 전까지는 해당 제품도 예약을 소비한다. 실패 직후의 단기 재시도는 도입하지 않고 48시간 간격과 실패도 예약을 소비하는 규칙을 유지한다. 2026-11-29 개발 DB 실측(미병합 PR #126)의 실패 대상은 앤커 5개, 젠하이저, 삼성, Marshall MOTIF II A.N.C., MINOR IV의 9개이고, QCY HT10은 같은 미병합 PR에서 비활성화가 제안됐다. 이 수치는 main에 반영되지 않은 PR의 기록이다.
4. **OpenAI 경로를 비활성화하고 Claude API로 대체한다.** 대상은 카탈로그 조사 실행기(`OpenAiCatalogResearch`, 개발 `local` 전용)와 결정 보조 AI adapter(`OpenAiDecisionAdapter`)다. Claude adapter는 기존 adapter와 같은 contract를 구현하고, 실제 Claude API 호출은 크레딧을 쓸 수 있는 2026-12-03 KST 이후에 한다. ADR 0004의 "OpenAI는 환경 설정으로 선택할 수 있는 대안 provider로 유지한다"는 문장은 이 결정이 대체한다. Gemini의 위치(AI 기본 비활성, 활성화할 때의 기본 provider, 무료 티어 저민감 제한, provider fallback 없음)는 바꾸지 않는다. 운영 AI는 계속 비활성이다.
5. **GitHub Actions에서 Claude Code를 예약 실행하되 PR만 올린다.** 범위는 출처 점검 결과 진단, 만료 사양 재검토, 판매 종료 제품의 비활성화 제안, 검증 실패 원인 조사다. Claude Code 단계에는 운영 클라우드 자격 증명(WIF)과 DB 자격 증명을 주지 않으며 merge·배포 권한도 없다. 같은 workflow의 읽기 전용 내보내기 단계는 미결 결정 1을 따른다. PR merge와 `production` environment 승인 배포는 지금처럼 human이 한다. 반복 가격·사양 갱신은 결정 1의 코드 경로가 맡고 Claude Code는 맡지 않는다.

## 운영 job 설계

결정 1의 구현 수준 설계다. "확정"으로 적은 항목은 후속 구현 순서 1의 PR에서 코드·template으로 정했고, 나머지는 운영자 작업에서 확정한다. 운영 절차는 [Cloud Run 배포 문서](../../deploy/cloudrun/README.md#카탈로그-갱신-job)에 있다.

| 항목 | 제안 | 근거와 상태 |
| --- | --- | --- |
| job mode 값 | `refresh-catalog` | 확정. `JobMode.SUPPORTED`에 추가했고 알 수 없는 값의 기동 거부는 유지한다 |
| Cloud Run Job 이름 | `decision-assistant-catalog-refresh` | 확정(template과 배포 workflow의 job image 갱신 대상). 기존 `decision-assistant-purge`·`-backup`과 같은 형식 |
| 하는 일 | 기한이 된 가격 갱신을 최대 30개 처리한 뒤, 기한이 된 Java 사양 확인을 한 번씩 실행하고 종료 | 확정. job mode에서는 `@Scheduled`가 없으므로 job runner(`CatalogRefreshJob`)가 기존 가격 처리와 각 사양 worker를 직접 호출한다. 사양 worker 24개는 공통 interface(`CatalogSpecificationRefresh`)를 구현하고 runner가 목록으로 주입받아 순서대로 호출한다. worker 하나의 예외는 나머지 실행을 막지 않는다 |
| 실행 주기 | 6시간마다, 예: `45 */6 * * *`(UTC, 00:45·06:45·12:45·18:45) | 아래 "주기 근거" |
| Scheduler | 무료 3개 중 마지막 1개를 쓴다 | 가격과 사양을 Scheduler job 둘로 나누면 무료 범위를 넘는다. 그래서 한 job이 둘 다 처리한다. 이후 다른 예약 기능을 추가하려면 job 통합이나 비용을 다시 결정해야 한다 |
| env | `DECISION_ASSISTANT_CATALOG_ENABLED=true`, `DECISION_ASSISTANT_CATALOG_REFRESH_ENABLED=true`, `DECISION_ASSISTANT_CATALOG_SPEC_REFRESH_ENABLED=true`, `DECISION_ASSISTANT_WEB_ENABLED=true`, `FIRECRAWL_SECRET_VERSION=<숫자>`, `DECISION_ASSISTANT_CATALOG_MONTHLY_LIMIT=500`, AI·search·reminders는 `false` | purge job과 같은 DB·Auth0·Secret 구성을 쓴다. Hikari pool은 작게(예: 2) 둔다. CT06 직접 HTTP(`DECISION_ASSISTANT_CATALOG_QCY_DIRECT_ENABLED`)는 운영에서 켜지 않는다(미결 결정 3) |
| Firecrawl 키 | Prod Secret Manager에 `firecrawl-api-key`를 새로 만들고 job 실행 계정에 그 secret 하나에 대한 접근만 준다 | Secret 생성과 IAM 변경은 운영자(human 승인) 작업이다. 실행 계정은 기존 runtime 계정 재사용이 기본안이고 Firecrawl 결제 수단이 등록돼 있으면 전용 계정을 쓴다(미결 결정 4). 2026-11-30 결제 수단이 등록돼 있어 전용 계정을 쓴다 |
| 재시도·시간 상한 | `maxRetries: 1`, `timeoutSeconds: 3600` | 확정. 최악의 경우 가격 30개 × (Firecrawl 응답 대기 50초 + 연결 3초) = 1,590초, 사양 24개 × 15초 = 360초, 기동 약 60초로 합계 약 2,010초다(설정값 기준 계산). 재시도는 `claimNext`로 아직 기한인 제품만 고르고, 사양은 7일 예약을 외부 요청 전에 commit하므로 이미 시도한 제품을 다시 호출하지 않는다(코드 기준). 중단된 제품은 `ATTEMPTED` 관측과 예약 1회를 남기며 48시간 뒤 다시 시도된다 |
| 종료 코드 | 실행 자체가 끝나면 0(개별 제품의 검증 실패 포함), DB·Secret·기동 실패는 1 | 확정. 검증 실패는 정상 결과로 관측에 남는다. 가격 단계나 사양 worker 밖으로 나온 예외(source 예외는 worker 안에서 흡수되므로 DB 오류 등), 월 사용량 조회 실패가 있으면 나머지 단계를 실행한 뒤 1이다 |
| manifest | job은 manifest를 등록하지 않고 Web 서비스가 등록한 DB 상태를 쓴다 | job mode에서 `CatalogImporter`가 꺼져 있다. 배포 workflow는 공개 주소 smoke 통과 뒤 job image를 바꾸므로 그때는 새 revision이 이미 기동해 manifest를 등록했다고 본다(추론, 확인 필요) |

### 주기 근거

- 제품별 다음 시도가 48시간 뒤이므로 job이 6시간마다 돌면 실제 시도 간격은 48-54시간이다. 성공한 가격은 다음 시도 때 54시간 이하이므로 72시간 유효 안에서 갱신된다. 예약 실행이 한두 번 연속 빠져도(60·66시간) 72시간 전에 다음 기회가 있다(계산).
- 하루 한 번이면 실제 간격이 48-72시간이 되어 갱신 전에 가격이 72시간을 넘는 구간이 생긴다. 1시간마다면 Neon compute를 하루 24번 깨운다.
- 기한이 된 제품이 없으면 외부 호출 없이 끝나므로 Firecrawl 사용량은 주기가 아니라 제품 수와 48시간 간격으로 정해진다(코드 기준).
- 시각을 매시 45분으로 둔 것은 03:00 backup과 03:15 purge, 그리고 backup이 깨운 Neon compute의 5분 유휴 일시중지(03:05 무렵) 및 purge 이후의 일시중지와 겹치지 않게 하려는 것이다([사례](../troubleshooting/cloud-run-purge-neon-autosuspend.md)). 겹침을 피하면 실패가 줄어든다는 것은 한 번의 관찰에서 나온 추론이다.
- Neon 사용량: 실행마다 compute를 깨우고 실행 뒤 5분 유휴까지 compute가 켜져 있으므로 하루 4회면 대략 하루 30-40분이 더 켜진다(추정). 운영 compute 크기에 따른 CU-시간 환산과 월 100 CU-시간 대비 여유는 확인하지 않았다.

### 관측과 실패 확인

- 제품별 결과는 기존 `catalog_refresh product_id=… outcome=…`, 큰 가격 변동은 `catalog_price_change`, 사양은 `catalog_spec_refresh … outcome=…` 로그로 Cloud Logging에 남는다. 실행 요약 한 줄 `product_event=catalog_refresh_run`(가격 시도·검증 성공·실패 수, 사양 worker 수·실패 수, 월 예약 수와 상한)을 추가했다. 로그에는 제품 ID와 결과 코드만 남기고 원문·비밀을 남기지 않는다.
- 운영자는 `gcloud run jobs executions list`와 task 시도 수(첫 시도 실패 뒤 재시도 성공은 execution 성공으로 보인다), `gcloud logging read`로 위 로그를 확인한다. 최종 결과의 기준은 DB의 `catalog_observations`다.
- 별도 알림 시스템은 추가하지 않는다. execution 실패 알림이 필요하면 후속으로 정한다.

### 배포와 비활성화(롤백)

- 배포 workflow의 `update-job-images.sh` 호출에 새 job을 추가해 서비스와 같은 backend digest로 image를 갱신한다. 배포용 계정의 job 수준 `roles/run.developer`는 기존 두 job처럼 운영자가 job 생성 뒤 부여한다. job template과 정적 검사(`scripts/cloudrun-templates.test.mjs`)도 추가한다.
- 중단: Scheduler job을 일시정지(`gcloud scheduler jobs pause`)하거나 job 정의에서 `DECISION_ASSISTANT_CATALOG_REFRESH_ENABLED=false`로 둔다. 가격은 72시간 뒤 자연 만료되어 확인 필요로 표시되고 DB 이력은 지우지 않는다([카탈로그 운영](../catalog-operations.md#성능과-장애-대응)의 기존 중단 절차와 같다). 완전히 되돌리려면 Scheduler job과 Cloud Run Job을 삭제한다.

### 운영 job 범위 밖

- Cloud Run에서 나가는 직접 조회(사양 source)가 판매처·제조사에서 막힐 수 있다. 저장소에는 환경별 403 사례(Sony Java 조회, GitHub 출처 점검)가 있으며 Cloud Run 환경에서는 확인하지 않았다.
- Sony WF-C710N의 **사양** 확인은 Java HTTP가 403을 받아 개발 Node helper가 필요하므로 이번 운영 job 범위에서 제외한다(운영 Node runtime 이식 비용은 재평가하지 않았다). Sony **가격**은 기존 worker 경로라 운영 job 범위 안이다.
- 검색·수집 worker(`DiscoveryWorker`, `EvidenceWorkflowWorker`), 알림, 휴지통 purge의 실행 방식은 바꾸지 않는다.

## 비용

- 앱 시도 수: 48시간 간격이면 31일에 제품당 최대 16회다. 활성 25개는 최대 400회, 상한 30개는 최대 480회로 월 상한 500 안이다(계산). 2026-11-17 실측처럼 CT06을 직접 HTTP로 수집하면 Firecrawl 호출은 24개 × 16 = 384회다. CT06 직접 수집은 켜지 않으므로 활성 제품 모두 Firecrawl을 쓴다(미결 결정 3).
- 결정 3은 단기 재시도를 추가하지 않으므로 시도 수는 위 계산과 같다. 비활성화한 제품만큼 시도가 줄어든다.
- Firecrawl 크레딧: 기본 Scrape가 페이지당 1크레딧이라는 2026-10-30 공개 요금표 기준으로 월 약 384-480크레딧이다(가정). 남는 크레딧은 개발 진단에 쓴다. 앱 월 상한은 Firecrawl 계정 전체의 상한이 아니다.
- 확인 필요: (1) Firecrawl 무료 플랜의 이용 조건이 운영(서비스 제공) 사용을 허용하는지, (2) 2026-11-29 회차에 출처를 모르는 13크레딧 사용이 있었다는 보고(human·리드 제공 정보이며 저장소에는 근거가 없다)의 원인.
- Cloud Run Job 실행 시간은 무료 범위 안으로 예상하지만 측정하지 않았다. Scheduler는 무료 3개를 모두 쓴다.
- Claude API 월 $100 크레딧은 결정 보조 AI, 조사 실행기, Claude Code 예약 실행이 함께 쓴다. 아래 Claude Code 절의 상한을 둔다.

## AI provider

- Claude adapter는 기존 provider와 같은 contract, 같은 timeout·provider/model/prompt·schema version·token metadata 기록, AI 실패가 deterministic 결과를 무효화하지 않는 규칙(BR-AI-04)을 따른다. provider fallback은 도입하지 않는다(ADR 0004 유지).
- Secret bootstrap이 받는 provider 값, Secret 이름(예: `anthropic-api-key`), Spring AI 사용 여부, 모델 ID, 가격, web search 도구의 허용 도메인 제한 기능은 후속 PR에서 Anthropic 공식 문서로 확인해 정한다. 이 ADR은 모델과 가격을 정하지 않는다.
- 조사 실행기를 바꿔도 기존 경계(공개 공식 출처만, 사용자 조건·메모 미전송, 결과는 `PROPOSAL_UNREVIEWED`, 허용 도메인 밖의 출처는 실패, raw 응답·키·원문 미저장, 월 5개 실행 슬롯, 실패도 슬롯 소비)를 유지한다. 슬롯 수는 유지하고 과제당 예산은 Claude 기준으로 다시 정했다(미결 결정 5).
- 운영에서 AI provider를 켜면 데이터 이용 안내(`frontend/app/privacy/page.tsx`)의 외부 전송 고지를 먼저 갱신해야 한다. 현재 안내는 AI를 켤 때 실행 화면에서 제공자와 전송 항목을 안내하고 동의를 받는다고만 적는다. 현재 운영 AI는 비활성이라 이번 결정으로 안내를 바꿀 필요는 없다. 운영 Firecrawl은 등록된 공개 URL만 보내므로 "기본 등록 카탈로그 추천과 직접 비교는 구매 조건을 AI·검색·수집 서비스에 보내지 않는다"는 현재 문장과 맞는다(문구 대조 기준 판단).
- Claude를 쓸 때 `AiDataPolicy`의 민감정보 확인(지금은 Gemini 전용)을 적용할지, Anthropic API의 데이터 보존·학습 이용 조건을 어떻게 고지할지는 Claude adapter 구현 PR 전에 human 결정을 받는다. 데이터 이용 안내 갱신은 정해졌다(미결 결정 6).

## Claude Code 예약 실행

- 실행 위치: GitHub Actions의 `schedule`(기본 branch) workflow. 기존 `catalog-source-check.yml`은 그대로 두며 ADR 0016의 "출처 점검에 AI 사용은 추가하지 않는다"는 그 workflow에 계속 적용된다. Claude Code는 별도 workflow에서 실행하고 결과를 PR로만 남긴다.
- 권한: workflow token은 저장소 내용과 PR 생성에 필요한 최소 권한만 갖는다. `id-token: write`(WIF)와 `production` environment를 쓰지 않는다. 비밀은 Anthropic API 키, 전용 GitHub App private key, 카탈로그 읽기 role 자격 증명(내보내기 단계 전용)으로 한정한다(미결 결정 1·7-2). Claude Code 단계는 Anthropic API 키와 App token만 쓴다(구현은 더 좁혀 Claude Code 단계에는 App token도 주지 않고 읽기 전용 기본 token만 준다. App token은 PR 생성 job만 쓴다). `pull_request_target`처럼 외부 입력으로 비밀이 있는 job을 실행하는 trigger는 쓰지 않는다.
- prompt injection: Claude Code는 외부 판매처·제조사 페이지를 읽으므로 페이지 내용이 지시처럼 동작할 위험이 있다. 완화는 (1) 최소 권한 token, (2) Claude Code 단계에는 Anthropic API 키와 App token만 두고(구현은 App token도 PR 생성 job으로 분리) 운영·DB 자격 증명은 두지 않음(결정 5, 미결 결정 1·2), (3) 결과는 PR이며 human 검토와 merge가 필수, (4) PR의 변경도 기존 CI `validate`와 manifest revision·검증 규칙을 통과해야 함이다. 그래도 PR 본문·변경에 조작된 내용이 들어갈 수 있으므로 검토자는 출처를 직접 확인한다. 사양 확인 시각은 PR 문구가 아니라 기존 검증 경로나 사람의 재검토로만 연장한다([카탈로그 운영](../catalog-operations.md#제품사양-관리)의 절차).
- 비용 통제: 회당 상한(모델 선택, max turns, 실행 시간, 회당 약 $8), Anthropic Console의 용도별 workspace와 월 지출 한도(미결 결정 5). 모델·turn 수 같은 구체 값은 후속 PR에서 정한다.
- 구현(후속 구현 순서 3, 확정): [`catalog-claude-review.yml`](../../.github/workflows/catalog-claude-review.yml), 절차는 [Claude Code 예약 점검](../catalog-claude-review.md). 화요일 09:23 UTC 예약과 `workflow_dispatch`, environment `claude-code-scheduled`. job을 preflight(키 등록 확인, 없으면 skip)·export(DB 읽기 secret만)·claude(Anthropic 키와 읽기 전용 기본 token만)·pull-request(App token만)로 나눴다. Claude Code는 commit·push하지 않고, pull-request job이 main의 검사 스크립트로 변경 경로·형식을 확인한 뒤 PR을 만든다. 모델 `claude-opus-5-5`(effort medium), `--max-turns 40`, `--max-budget-usd 6`, `timeout-minutes: 30`, 도구는 Read·Glob·Grep·Edit·Write·WebFetch(manifest 등록 host만)이고 Bash·웹 검색은 없다. 수정은 manifest와 카탈로그 문서로 한정하고 Java 코드는 진단만 한다. 근거와 비용 추정은 절차 문서에 있다. 실제 실행은 아직 하지 않았다.
- 기본 `GITHUB_TOKEN`으로 만든 PR은 다른 workflow를 트리거하지 않으므로 CI `validate`가 돌지 않을 수 있다. PR 생성 주체는 전용 GitHub App token으로 정했다(미결 결정 2). App token으로 만든 PR은 CI를 실행한다.

## ADR 0016·0019·0025와의 관계

- ADR 0016: 가격 48시간 간격·72시간 유효, 외부 요청 전 예약, 사용자 조건 미전송, 코드 우선 반복 갱신을 유지한다. 실패 시 같은 제품을 즉시 재시도하지 않는 현재 규칙도 결정 3으로 유지한다. 앱 기본 월 상한 700은 코드 기본값으로 남고 운영 job은 500을 쓴다. OpenAI 웹 검색 조사는 결정 4로 Claude API 조사로 바뀐다. 출처 점검 workflow의 AI 미사용은 유지하며 Claude Code는 별도 workflow다. Sony 개발 경로의 "운영 설계 때 이식 비용을 재평가"는 이번 범위에서 제외했으며 재평가는 실시하지 않았다.
- ADR 0019·0025의 "비활성 기능" 중 가격·사양 갱신은 운영 job으로만 켠다. 운영 Web 서비스의 AI·실시간 검색/수집·메일은 계속 비활성이다. 추가 지출 최소화 원칙(ADR 0025, 2026-11-29 명확화)을 유지한다.
- ADR 0025 결정 4의 job mode와 Cloud Run Job·Scheduler 구성을 그대로 확장하며 신뢰 경계(배포용 계정은 image만 갱신, Scheduler 호출 계정은 job 수준 `roles/run.invoker`만)를 새 job에도 적용한다.

## 검토한 대안

- **Firecrawl을 Claude API(web search·fetch)로 대체**: 채택하지 않았다. 가격 검증에는 렌더링된 구매 영역(JBL 8초 대기, Samsung 대기 후 snapshot, Sony 색상 선택 후 snapshot)과 원문 HTML 구조(JSON-LD, 구매 영역·SKU·수량·버튼)를 결정적으로 대조해야 하는데, LLM 요약이나 검색 결과로는 같은 검증을 재현할 수 없다. LLM 출력과 결정적 결과를 하나로 합치지 않는다는 원칙(AGENTS.md)과도 맞지 않고, 실행마다 토큰 비용이 든다.
- **Web 서비스의 `@Scheduled`를 켜고 최소 인스턴스 1 유지**: 인스턴스가 0으로 줄면 실행되지 않는 문제(ADR 0025)를 피하지만 상시 인스턴스 비용이 생겨 지출 최소화 원칙과 맞지 않는다.
- **GitHub Actions가 운영 DB에 직접 접속해 갱신**: Actions에 DB·클라우드 자격 증명을 두게 되어 ADR 0016의 "GitHub DB 쓰기 미도입"과 결정 5의 권한 경계와 충돌한다.
- **Claude Code가 가격·사양을 직접 갱신**: 실행마다 토큰을 쓰고 판정 근거가 코드·테스트로 재현되지 않는다. 진단·제안만 맡긴다.
- **OpenAI 경로 유지**: 크레딧이 더 이상 제공되지 않아 유지할 근거가 없다.

## 미결 항목의 결정 (2026-11-29)

2026-11-29 repository owner가 아래와 같이 결정했다. 처음 ADR에 적은 미결 1-7을 대체하며, 본문에서는 "미결 결정 n"으로 가리킨다.

1. **Claude Code가 운영 job 결과를 아는 방법.** 운영 자격 증명 제한은 쓰기·실행 권한에 적용하며 읽기 권한은 허용한다. 다만 Claude Code 단계에는 자격 증명을 주지 않는다. 같은 workflow의 앞 단계(고정 스크립트)가 카탈로그 table(`catalog_products`, `catalog_observations`, `catalog_monthly_usage`, `catalog_spec_attempts`)만 `SELECT`할 수 있는 Neon 전용 읽기 role로(`catalog_spec_attempts`는 사양 다음 시도 시각 확인용으로 운영자가 role 권한에 더했다, human 확인) 공개 카탈로그 결과를 JSON으로 내보내고, Claude Code 단계는 그 파일만 받는다. 사용자·결정 table은 role 권한 밖이다. 이 role의 자격 증명은 GitHub environment secret에 두고 내보내기 단계에서만 참조한다. GCP 읽기 권한(Cloud Logging 등)은 요청 정보가 섞일 수 있어 주지 않는다.
2. **Claude Code PR 생성 주체와 CI 트리거.** Claude Code 전용 GitHub App을 새로 만든다. 권한은 `contents`·`pull_requests` 쓰기만이며 `workflows` 권한은 주지 않는다. private key는 GitHub environment secret에 두고 `actions/create-github-app-token`으로 실행마다 짧은 수명의 token을 발급한다. App token으로 만든 PR은 CI `validate`를 실행한다. 기존 dev agent App(KMS 서명) 재사용은 Actions에서 dev 프로젝트로의 WIF가 새로 필요해 채택하지 않는다.
3. **운영 CT06 직접 HTTP 수집.** 켜지 않는다. 월 16회 감소는 크지 않다. CT06도 Firecrawl 경로로 조회하며, 이 경로의 통과 여부는 확인되지 않았으므로 운영 job 첫 실행 결과로 다시 판단한다.
4. **job 실행 서비스 계정.** 기존 runtime 서비스 계정을 재사용한다. 같은 계정의 Web 서비스는 이미 더 민감한 `db-password`·`auth0-client-secret`을 읽으며, 휴지통 삭제·백업 job도 같은 선례(2026-11-28)를 따른다. 단, Firecrawl 계정에 결제 수단이 등록돼 있으면 키 유출 시 과금 위험이 있으므로 운영자가 이를 확인하고, 등록돼 있으면 전용 계정으로 바꾼다.
   - 2026-11-30 human 결정: 운영자가 Firecrawl 계정에 결제 수단을 등록했으므로(human 제공 정보) 위 조건에 따라 전용 서비스 계정 `decision-assistant-catalog@decision-assistant-prod.iam.gserviceaccount.com`으로 실행한다. 이 계정에는 project 수준 역할 없이 `db-password`·`auth0-client-secret`·`firecrawl-api-key` 각각의 secret 수준 `roles/secretmanager.secretAccessor`만 주고, 배포용 계정에는 job image 갱신을 위해 이 계정 하나에 대한 `roles/iam.serviceAccountUser`를 준다. 기존 runtime 계정에는 Firecrawl 키 권한을 주지 않는다. 승인된 배포 workflow는 이 계정으로 code를 실행할 수 있어 결과적으로 Firecrawl 키에 접근할 수 있으며, 이는 기존 runtime 계정과 같은 수준이다. 배포용 계정의 `actAs`를 빼는 방식은 배포마다 job image 갱신이 실패하고 운영자가 수동으로 맞추지 않으면 schema 변경 뒤 job이 오래된 code로 실행될 위험이 있어 채택하지 않았다. 같은 날 운영자가 이 구성으로 job을 만들었다([Cloud Run 배포 문서](../../deploy/cloudrun/README.md#카탈로그-갱신-job)).
5. **Claude 조사 실행기의 실행 상한.** Claude 단가 기준으로 다시 정한다. 과제당 예약 $0.5, 월 5개 슬롯, 조사 실행기 전체 월 $5. 월 $100의 배분 기준은 조사 실행기 $5, Claude Code 예약 실행 $40(주 1회, 회당 상한 약 $8), 결정 보조 AI $40, 여유 $15다. 용도별 Anthropic Console workspace와 월 지출 한도를 둔다. 금액은 2026-11-29 추정이며 웹 검색 단가 등은 구현 PR에서 공식 가격표로 확인한다.
6. **Claude 사용 시 데이터 고지.** 데이터 이용 안내를 갱신한다. Claude adapter 구현 PR에서 Anthropic API의 보존 조건을 공식 문서로 확인해 반영하며, 운영 AI 활성화 전에 완료한다. `AiDataPolicy` 민감정보 확인의 적용 범위와 보존 조건 고지 방식은 개인정보·외부 전송 경계이므로 그 PR 전에 human 결정을 받는다(아직 미결).
7. **개발 Firecrawl 사용 기록 위치.** 사용량 원장 `docs/evaluations/firecrawl-dev-usage.md`를 두고 실행마다 일시·목적·제품·호출 수·크레딧 전후·관련 PR을 한 줄씩 추가한다. 회차별 평가 문서는 서술과 분석을 담고 원장 항목을 링크한다. 원장은 Firecrawl `/team/credit-usage` 잔여량과 대조해 출처 미상 사용을 찾는 데 쓴다.

## 후속 구현 순서

1. 카탈로그 갱신 job mode(`refresh-catalog` 제안)와 Cloud Run Job template, 배포 workflow의 job image 갱신 추가, 운영 절차 문서. 결정 3의 실패 원인 수정은 제품별로 별도 PR에서 할 수 있다. 실제 job·Scheduler·Secret·IAM 생성은 그 뒤 운영자가 human 승인 아래 한다. 2026-11-30 human 운영자가 전용 실행 계정과 IAM, Cloud Run Job, Cloud Scheduler job을 만들고 첫 수동 실행을 마쳤다(Secret은 이미 있었다. 결과는 [Cloud Run 배포 문서](../../deploy/cloudrun/README.md#카탈로그-갱신-job)).
2. OpenAI 경로 비활성화와 Claude adapter·조사 실행기. 실제 Claude API 호출 검증은 2026-12-03 KST 이후.
3. Claude Code 예약 workflow(미결 결정 1·7-2 반영). 전용 GitHub App, Neon 읽기 role, environment secret 생성은 운영자(human 승인) 작업이다. workflow와 절차는 구현했고([Claude Code 예약 점검](../catalog-claude-review.md)), environment `claude-code-scheduled`·App·읽기 role과 그 secret은 운영자가 만들었다. `ANTHROPIC_API_KEY` 등록과 첫 수동 실행은 2026-12-03 KST 이후다.
