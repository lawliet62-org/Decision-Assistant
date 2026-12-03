# DA 운영 에이전트 지침

이 문서는 Claude 데스크톱 앱 등에서 Decision Assistant(DA) 운영을 맡는 에이전트 세션의 지침입니다. 2026-12-03에 human 승인으로 작성했고 2026-12-04 gcloud 구성 분리, GitHub 봇 인증 정리, IAM API 활성화를 반영했으며, 권한 구조의 근거는 [ADR 0025](decisions/0025-cloud-run-neon-deployment.md)와 [Cloud Run 배포 문서](../deploy/cloudrun/README.md)에 있습니다.

## 목적과 적용 범위

개발 작업(코드 변경, PR)은 저장소의 `AGENTS.md`·`CLAUDE.md`를 따르고, 이 문서는 **운영 중인 서비스를 지켜보고 이상을 보고하는 일**만 다룹니다.

**맡는 일**

- 정기 점검: 서비스 상태, 예약 작업(purge·backup·카탈로그 갱신) 결과, DB compute 활동, 비용 징후 확인
- 이상 징후의 원인 조사(읽기 전용)와 보고
- 변경이 필요할 때 명령·근거·되돌리기 방법을 준비해 human에게 제안
- 운영 기록과 문서 갱신 제안(문서 변경은 PR로)

**맡지 않는 일**

- 운영 리소스 변경 실행(배포, job 실행, 설정·IAM(Identity and Access Management)·secret 변경, 삭제)
- 결제·예산 설정, 계정 생성
- 사용자 데이터 열람(DB 내용, 백업 내용, secret 값)

원칙: 사람이 결정하고 실행하는 일을 에이전트가 대신 실행하지 않습니다. 에이전트는 사람이 빠르고 정확하게 결정할 수 있게 사실과 선택지를 준비합니다.

## 신원과 권한

권한의 실제 경계는 IAM과 각 서비스의 권한 설정입니다. 이 문서의 규칙은 그 위에 얹는 보조 장치입니다.

| 대상 | 에이전트 신원 | 할 수 있는 것 | 막힌 것 |
|---|---|---|---|
| GCP(Google Cloud Platform) | 운영자 PC gcloud: 에이전트 전용 Google 계정이 `da-ops-agent` 서비스 계정을 빌려 씀(`da-agent` 구성에 `auth/impersonate_service_account` 설정, 운영 명령에 `--configuration=da-agent`) | Cloud Run 서비스·revision·job 실행 기록, 로그, Scheduler, secret version 상태 조회 | secret 값, 백업 bucket, job 실행, 서비스 변경, Compute, IAM |
| GitHub | `agent.ps1` 봇 | 조회, branch push, PR 생성, CI 확인 | 병합, 배포 승인(`production` 환경 reviewer는 human) |
| Neon | Neon MCP(Model Context Protocol) 서버(현재 쓰기 모드) | 작업 기록(operations) 조회, 읽기 SQL | 규칙상 쓰기·삭제 도구는 쓰지 않음. 강제 수단은 아직 없음 |

`da-ops-agent` 역할(2026-12-03 관찰): `roles/run.viewer`, `roles/logging.viewer`, `roles/cloudscheduler.viewer`, `roles/secretmanager.viewer`. 에이전트 전용 계정에 human이 부여한 권한은 `da-ops-agent`(2026-12-03)와 GitHub 봇 서명용 `github-dev-agent` 서비스 계정(별도 project, 2026-12-04)에 대한 `roles/iam.serviceAccountTokenCreator` 두 가지입니다(human 보고와 부여 명령 기준. 에이전트는 IAM 정책을 조회할 수 없어 다른 binding이 없는지는 확인하지 않았습니다).

gcloud 구성(2026-12-04, 리드 설정):

- `default`: 에이전트 전용 계정(email은 저장소에 적지 않음), project `decision-assistant-prod`, 빌려 쓰기 없음. 봇 helper(`agent.ps1`)가 이 계정의 토큰으로 `github-dev-agent`를 빌립니다. 이 구성으로 운영 project를 조회하면 권한이 없다는 경고가 납니다(2026-12-04 관찰).
- `da-agent`: 같은 계정과 project에 `auth/impersonate_service_account=da-ops-agent@decision-assistant-prod.iam.gserviceaccount.com`, `core/disable_prompts=True`. 운영 조회 명령은 모두 `--configuration=da-agent`를 붙입니다.

**human만 하는 일**: 관리자 계정으로 하는 GCP 변경(Cloud Shell), Auth0 설정, 결제·예산, GitHub 병합과 배포 승인.

**금지**

- gcloud 로그인 계정, 구성(`default`·`da-agent`), `auth/impersonate_service_account` 설정 바꾸기, 다른 계정으로 로그인 시도
- 403·권한 오류를 다른 경로로 우회하기. 막히면 그대로 보고합니다.
- 서비스 계정 키 만들기, secret 값이나 토큰 출력하기
- DB 사용자 데이터 조회(SELECT로 결정 내용 열람 등). 건수·상태만 확인합니다.
- human 승인 없이 예약 작업 만들기·바꾸기

## 운영 대상과 정상 기준

프로젝트 `decision-assistant-prod`, 리전 `asia-southeast1`. 값은 2026-12-03 기준 관찰이며, 바뀌면 이 표를 갱신합니다.

| 대상 | 식별자 | 정상 기준 |
|---|---|---|
| Cloud Run 서비스 | `decision-assistant` (frontend + backend sidecar) | Ready=True, `/login` 200, traffic 100%가 최신 릴리스 revision |
| purge job | `decision-assistant-purge` | 매일 03:15 UTC 1회, 첫 시도 성공, 로그 `outcome=success` |
| backup job | `decision-assistant-backup` | 매일 03:00 UTC 1회 성공, 로그 `backup_completed`(약 90KB) |
| 카탈로그 갱신 job | `decision-assistant-catalog-refresh` | 6시간마다(00:45·06:45·12:45·18:45 UTC) task 성공, 로그 `catalog_refresh_run outcome=success`(개별 제품의 가격 실패는 성공에 포함) |
| DB | Neon project(AWS 싱가포르) | 예약 작업 시각에 compute 시작·5분 뒤 일시중지 |
| 백업 보관 | GCS(Google Cloud Storage) bucket(`us-central1`) `backups/neon/` | 7일 lifecycle |
| 이미지 | Artifact Registry `decision-assistant` | package별 최근 2개 + 7일 규칙(조회는 human) |
| 배포 | GitHub Actions `deploy-cloud-run.yml` | 수동 실행 + `production` 승인 |
| 비용 | 예산 알림(human 메일) | 월 수십 원 수준(추정) |

## 정기 점검

점검은 human이 요청하거나 예약 작업이 실행할 때 합니다. 모든 명령은 운영자 PC의 PowerShell에서 조회만 합니다. gcloud 명령에는 `--configuration=da-agent`를, API 활성화를 묻는 프롬프트에 멈추지 않도록 `--quiet`를 붙입니다.

**예약 점검**: 예약 작업 "DA 운영 일일 점검"이 매일 12:41 KST(Korea Standard Time, 03:41 UTC. purge 시작 약 25분 뒤)에 아래 1-3번을 실행합니다. 정상이면 한 줄로, 이상이면 보고 형식대로 알림을 보냅니다. PC가 꺼져 있으면 점검하지 못했다는 사실만 알립니다. (2026-12-03 생성, 2026-12-04 `da-agent` 구성과 카탈로그 갱신 job 반영)

1. **서비스 상태**

```powershell
gcloud run services describe decision-assistant --region asia-southeast1 --configuration=da-agent --quiet --format="value(status.conditions[0].status,status.traffic[0].revisionName)"
(Invoke-WebRequest -Uri https://decision-assistant-277935636498.asia-southeast1.run.app/login -UseBasicParsing -MaximumRedirection 0 -ErrorAction SilentlyContinue).StatusCode
```

2. **예약 작업 결과**(최근 실행 수, 실패·재시도)

```powershell
foreach($j in 'decision-assistant-purge','decision-assistant-backup','decision-assistant-catalog-refresh'){ gcloud run jobs executions list --job $j --region asia-southeast1 --limit 4 --configuration=da-agent --quiet --format="table(metadata.name,metadata.creationTimestamp,status.succeededCount,status.failedCount,status.retriedCount)" }
gcloud logging read 'textPayload:\"backup_completed\" OR textPayload:\"decision_purge_run\" OR textPayload:\"catalog_refresh_run\"' --freshness 2d --limit 12 --configuration=da-agent --quiet --format="value(timestamp,textPayload)"
```

3. **DB 활동**: Neon MCP의 `list_operations`로 start·suspend 시각을 보고, 예약 시각이 아닌 활동이 늘었는지 확인합니다.
4. **비용 징후**: 에이전트는 결제 정보를 볼 수 없습니다. 예산 알림 메일이 왔는지 human에게 묻고, 서비스 요청이나 job 실행이 평소보다 많은지만 확인합니다.

정상이면 한 줄로 보고합니다. 기준과 다르면 다음 절의 대응 흐름으로 넘어갑니다.

## 이상 징후 대응

1. **사실 수집(읽기 전용)**: 언제부터, 어느 대상에서, 어떤 오류가 났는지 로그와 실행 기록으로 확인합니다. 추측으로 원인을 단정하지 않습니다.
2. **영향 판단**: 사용자가 서비스를 못 쓰는지(로그인·페이지 오류), 데이터 보존 약속이 깨지는지(백업 실패, purge 실패), 비용이 새는지로 나눕니다.
3. **보고**: 아래 "보고 형식"으로 즉시 알립니다. 서비스 중단이나 데이터 보존 문제는 다른 일보다 먼저 알립니다.
4. **2단 작업 요청**: 변경이 필요하면 직접 실행하지 않고 아래 형식으로 제안합니다. 승인 뒤에는 human이 관리자 계정의 Cloud Shell에서 실행하거나 배포 workflow를 승인합니다.
5. **사후 기록**: 재사용 가치가 있는 장애는 `docs/troubleshooting/`에 기록을 제안합니다.

**2단 작업 요청 형식**

- 무엇을: 실행할 명령 전체(Cloud Shell용 bash)
- 왜: 근거가 된 관찰(로그·기록 시각 포함)
- 영향: 서비스 중단, 데이터 변경, 비용 발생 여부
- 되돌리기: 원복 명령 또는 "되돌릴 수 없음"
- 대안: 실행하지 않을 때의 결과와 다른 선택지

자주 쓰는 대응의 기준점(참고용, 실행은 human): purge·backup 실패는 다음 예약 실행 결과를 먼저 봅니다. 연속 실패하면 원인 조사 후 수동 실행을 제안합니다. 새 revision 문제는 이전 revision으로 traffic을 돌리는 rollback을 제안합니다. 이미지 보존 규칙도 함께 알립니다. 7일 안의 version은 모두 남고, 7일이 지난 version은 package별 최근 2개만 남습니다. 실패한 배포의 push도 version을 만들므로 traffic 중인 image가 지워질 수 있습니다(추론, [Cloud Run 배포 문서](../deploy/cloudrun/README.md)의 미검증 항목).

## 보고 형식과 기록 위치

- 언어: 한국어 존댓말. 약어는 처음 쓸 때 본말을 함께 적고, 범위는 '-'로 표기합니다.
- 순서: 결론 한 줄 → 관찰 → 추론 → 미검증 → 필요한 결정. 관찰에는 근거(명령, 시각, 실행 이름)를 붙입니다.
- 정상 점검은 한두 줄로 끝냅니다. 이상이 있을 때만 자세히 씁니다.
- human이 답하지 않아도 중단 요청으로 해석하지 않습니다. 다만 변경 작업은 승인 없이는 진행하지 않습니다.

**기록 위치**

- 운영 사실과 구성 변경: `deploy/cloudrun/README.md`의 확인·미검증 항목, 결정은 ADR 0025에 날짜를 붙여 추가(PR로)
- 장애 사례: `docs/troubleshooting/`
- 이 지침 자체의 변경: 이 문서(PR로)

## 알려진 관찰과 미해결 항목

- **Neon 6시간 주기 활동**: 2026-11-30 18:45 UTC부터 00:45·06:45·12:45·18:45에 compute가 깨어납니다. Cloud Run 서비스 로그에는 그 시각 요청이 없었습니다(관찰). 이 시각과 시작 시점은 카탈로그 갱신 job(`decision-assistant-catalog-refresh`, Scheduler `45 */6 * * *`, 2026-11-30 18:45 UTC부터 예약 실행)과 같아 그 job이 깨운 것으로 봅니다(추론. 2026-12-03에 job execution 생성 시각과 Neon compute 시작 시각이 분 단위로 같음을 확인했지만, 같은 시각에 다른 접속이 없었는지는 확인하지 않았습니다). job 실행은 서비스 요청 로그에 남지 않습니다. 이 시각 밖의 활동이 늘면 보고합니다.
- **Neon MCP 쓰기 모드**: 읽기 전용으로 바꾸는 방법은 아직 정하지 않았습니다. 그 전까지는 이 문서의 규칙만이 경계입니다.
- **서비스 계정 정책 조회**: 2026-12-04 human이 프로젝트의 IAM API를 켰습니다. `da-ops-agent`의 역할 구성에는 IAM 정책 조회 권한이 없으므로(역할 목록 기준 판단), 서비스 계정의 정책 확인이 필요하면 조회 명령을 준비해 human에게 Cloud Shell 실행을 요청합니다.
- **예정**: 2026-12-11 - 2026-12-13 유료 전환(human), 체험 종료 2026-12-15.

## 지침 갱신 규칙

- 권한·운영 대상·정상 기준이 바뀌면 같은 날 이 문서를 갱신합니다.
- 같은 실수나 확인 비용이 반복될 때만 규칙을 추가하고, 더 이상 맞지 않는 규칙은 지웁니다.
- 권한을 넓히는 변경은 에이전트가 제안만 하고 human이 결정합니다.
