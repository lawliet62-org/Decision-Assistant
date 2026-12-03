# Cloud Run 배포

[ADR 0025](../../docs/decisions/0025-cloud-run-neon-deployment.md)의 Cloud Run 단일 서비스와 GitHub Actions 배포를 구현한 자산이다. 2026-11-30 전환(cutover)으로 이 문서의 Cloud Run 서비스가 운영 서비스가 됐고, 기존 단일 VM은 2026-12-03 삭제했다([운영 전환 기록](#운영-전환-기록)). [단일 VM 문서](../README.md)는 역사 기록으로만 남는다. 운영 점검을 맡는 에이전트의 권한과 절차는 [운영 에이전트 지침](../../docs/ops-agent-guide.md)에 있다. 휴지통 만료 삭제 job과 백업 job은 이 디렉터리에 정의(template)가 있고, 2026-11-28에 리드가 human 승인 아래 [아래 절차](#cloud-run-job휴지통-만료-삭제백업)로 실제 job과 Cloud Scheduler를 만들었다. 카탈로그 가격·사양 갱신 job도 정의가 있고, 2026-11-30 human 운영자가 human 승인 아래 [카탈로그 갱신 job 절차](#카탈로그-갱신-job)로 실제 job, 전용 실행 계정, Cloud Scheduler job을 만들었다. 도메인 연결은 아직 없다.

배포는 human이 승인한 수동 실행에서만 일어난다. `main` 병합은 배포를 일으키지 않는다(2026-11-28 human 결정).

## 구성

| 파일 | 역할 |
|---|---|
| [`.github/workflows/deploy-cloud-run.yml`](../../.github/workflows/deploy-cloud-run.yml) | 수동 실행. 준비(검사·미리보기) → 승인 → 배포 → tag·Release |
| [`service.template.yaml`](service.template.yaml) | 서비스 정의 template. 운영자가 render해 `gcloud run services replace`로 적용 |
| [`smoke.sh`](smoke.sh) | `/login` 200과 미인증 `/api/v1/me` 401을 제한 시간 안에 재시도하며 확인 |
| [`purge-job.template.yaml`](purge-job.template.yaml) | 휴지통 만료 삭제 job(`decision-assistant-purge`) 정의 template. 운영자가 render해 `gcloud run jobs replace`로 적용 |
| [`backup-job.template.yaml`](backup-job.template.yaml) | 백업 job(`decision-assistant-backup`) 정의 template. 적용 방식은 위와 같음 |
| [`catalog-refresh-job.template.yaml`](catalog-refresh-job.template.yaml) | 카탈로그 가격·사양 갱신 job(`decision-assistant-catalog-refresh`) 정의 template. 적용 방식은 위와 같음([카탈로그 갱신 job 절](#카탈로그-갱신-job)) |
| [`backup/`](backup/) | 백업 job image(`postgres:17-alpine` 기반)와 `pg_dump`·upload script |
| [`restore-counts.sql`](restore-counts.sql) | 복원 시험에서 두 database의 Flyway 버전과 table별 행 수를 비교하는 읽기 전용 조회 |
| [`update-job-images.sh`](update-job-images.sh) | workflow가 배포 뒤 job의 image만 이번 digest로 바꾸고 결과를 기록 |
| [`scripts/release/notes.mjs`](../../scripts/release/notes.mjs) | version 결정과 규칙 기반 릴리스 노트 생성(Git 기록과 실행 결과만 사용) |

리소스(2026-11-28 - 2026-11-30 생성·관찰):

- GCP project `decision-assistant-prod`(number `277935636498`), 리전 `asia-southeast1`
- Artifact Registry 저장소 `asia-southeast1-docker.pkg.dev/decision-assistant-prod/decision-assistant`, image `backend`·`frontend`·`backup`(`backup`은 workflow가 push)
- Cloud Run 서비스 `decision-assistant`, 공개 주소 `https://decision-assistant-277935636498.asia-southeast1.run.app`
- runtime 서비스 계정 `decision-assistant-prod-backen@decision-assistant-prod.iam.gserviceaccount.com`
- 배포용 서비스 계정 `github-deployer@decision-assistant-prod.iam.gserviceaccount.com`
- WIF provider `projects/277935636498/locations/global/workloadIdentityPools/github/providers/decision-assistant`
- Cloud Run Job `decision-assistant-purge`(backend image)·`decision-assistant-backup`(backup image). 리드가 2026-11-28 human 승인 아래 template을 현재 서비스의 값으로 render해 만들었다. 둘 다 runtime 서비스 계정으로 실행하고 secret version은 `db-password` 2, `auth0-client-secret` 1이다(backup job은 `db-password`만 참조).
- 카탈로그 갱신 job 실행용 서비스 계정 `decision-assistant-catalog@decision-assistant-prod.iam.gserviceaccount.com`(2026-11-30 human 운영자 생성, project 수준 역할 없음, 관찰). 권한은 [카탈로그 갱신 job의 신뢰 경계](#카탈로그-갱신-job의-신뢰-경계)에 있다.
- Cloud Run Job `decision-assistant-catalog-refresh`(backend image, 위 전용 계정으로 실행, `FIRECRAWL_SECRET_VERSION=1`로 `firecrawl-api-key`도 읽음). 2026-11-30 human 운영자가 같은 방식으로 render해 만들었다(관찰).
- Scheduler 호출용 서비스 계정 `decision-assistant-scheduler@decision-assistant-prod.iam.gserviceaccount.com`(2026-11-28 생성, project 수준 역할 없음)
- Cloud Scheduler HTTP job `decision-assistant-backup`(`0 3 * * *`)·`decision-assistant-purge`(`15 3 * * *`), 위치 `asia-southeast1`, 시간대 `Etc/UTC`. purge는 2026-11-28 `5 3 * * *`로 만들었고 2026-11-29 03:15로 옮겼다([Cloud Scheduler 절](#cloud-scheduler운영자-human-승인-뒤)). 2026-11-30 human 운영자가 세 번째 HTTP job `decision-assistant-catalog-refresh`(`45 */6 * * *`, 같은 위치·시간대)를 만들었다(운영자 보고).

서비스 구조: `frontend` container(Next.js, port 3000)가 외부 요청을 받는 ingress이고 `backend` container(Spring Boot, 8080)는 같은 인스턴스의 sidecar다. frontend image는 `BACKEND_URL=http://localhost:8080`으로 build하며 rewrites가 이 주소에 고정된다. `container-dependencies`로 backend가 먼저 뜨고, backend startup probe(TCP 8080)는 최대 240초를 기다린다. 인스턴스는 0-1개, 요청이 없을 때 CPU를 할당하지 않는다.

## 운영 전환 기록

- 2026-11-30: Cloud Run 서비스가 운영 서비스가 됐다. 공개 주소는 위 `run.app` 주소다. human이 기존 `dns.army` hostname을 Auth0 설정과 dynv6에서 제거했다. 같은 날 운영 VM `decision-assistant-prod`를 중지했다.
- 2026-12-03: human 승인 아래 VM `decision-assistant-prod`를 disk와 함께 삭제했다. VM 시기의 백업(bucket의 `backups/<시각>.dump`)은 bucket의 7일 lifecycle로 만료된다.
- 2026-12-03: 서비스와 purge·backup job이 `db-password` version 2를 참조하는 것을 확인한 뒤 version 1을 사용 중지(disable)했다. 사용 중지 전에는 카탈로그 갱신 job을 확인 대상에 넣지 않았다. 이 job도 `DB_SECRET_VERSION=2`로 version 2를 참조함은 사용 중지 뒤 같은 날 job 정의 조회로 확인했다(관찰). 사용 중지 시각을 기록하지 않아, 사용 중지 뒤 이 job이 실제로 성공한 첫 실행은 특정하지 않았다.
- 2026-12-03: 에이전트의 운영 조회 경로를 읽기 전용 서비스 계정 `da-ops-agent`로 바꾸고, 운영자 PC의 gcloud에서 관리자 계정과 운영자 개인 Google 계정, ADC(Application Default Credentials)를 로그아웃했다. 결정은 [ADR 0025](../../docs/decisions/0025-cloud-run-neon-deployment.md)의 2026-12-03 기록, 권한과 점검 절차는 [운영 에이전트 지침](../../docs/ops-agent-guide.md)에 있다.
- 2026-12-04: 운영자 임시 권한 회수. human이 project의 IAM API를 켜고 관리자 계정의 Cloud Shell에서 두 서비스 계정의 정책을 조회했다(관찰, human이 공유한 출력).
  - Scheduler 호출 계정 `decision-assistant-scheduler`: 관리자 계정의 `roles/iam.serviceAccountUser` 하나가 있었다. 운영자 개인 Google 계정의 binding은 없었다(관찰).
  - 카탈로그 갱신 job 실행 계정 `decision-assistant-catalog`: 배포용 계정 `github-deployer`와 관리자 계정의 `roles/iam.serviceAccountUser`가 있었다. 운영자 개인 Google 계정의 binding은 없었다(관찰).
  - 해석(미확인): 2026-11-28·11-30 기록의 수혜 계정은 "운영자 개인 `gcloud` 계정"이다. 2026-12-03 로그아웃 기록상 운영자 PC의 gcloud에는 관리자 계정과 개인 계정이 모두 있었으므로, 당시 어느 계정이 쓰였는지는 기록만으로 정할 수 없다.
    - Scheduler 호출 계정(2026-11-28 부여): 회수 기록이 없는데 개인 계정 binding이 없었다. 당시 계정이 관리자 계정이었거나, 기록되지 않은 회수가 있었다.
    - 카탈로그 갱신 job 실행 계정(2026-11-30 부여): 당시 계정이 관리자 계정이었다면 "바로 회수했다"는 운영자 보고와 다르다. 개인 계정이었다면 보고대로 회수됐고 관리자 계정 binding은 다른 경위로 생겼다.
  - human 승인 아래 같은 날 관리자 계정 binding 두 건을 회수했다. 회수 뒤 Scheduler 호출 계정의 정책에는 binding이 없고, 카탈로그 갱신 job 실행 계정에는 `github-deployer`의 `roles/iam.serviceAccountUser`만 남았다(관찰). 이후 Scheduler job이나 카탈로그 갱신 job 정의를 바꿀 때는 아래 절차대로 명령을 실행하는 계정에 임시로 부여하고 끝나면 회수한다.

## 신뢰 경계

배포 권한은 human에게 종속되며 GitHub와 WIF 설정으로 강제한다.

- **(가) 승인 관문.** workflow의 클라우드 단계(WIF 인증, Artifact Registry push, Cloud Run 배포, traffic 전환)는 모두 `environment: production`을 선언한 `deploy` job 하나에 있다. 이 environment에는 human이 GitHub 설정에서 required reviewer(저장소 소유자)와 배포 branch `main` 제한을 직접 구성한다. environment 설정은 저장소 관리자만 바꿀 수 있고 bot에는 그 권한이 없다. 에이전트(bot)는 workflow를 실행할 수 있지만 `deploy` job은 required reviewer인 human이 승인해야 시작된다.
- **(나) WIF 조건.** provider는 `repository_id=1339097882`, `repository_owner_id=102518515`, `ref=refs/heads/main`인 GitHub OIDC token만 받고, 배포용 서비스 계정의 `roles/iam.workloadIdentityUser`는 `attribute.workflow_ref`가 `lawliet62/Decision-Assistant/.github/workflows/deploy-cloud-run.yml@refs/heads/main`인 주체에만 있다(2026-11-28 관찰). provider 조건에는 `assertion.environment=='production'`도 있어 `production` environment를 선언한 job의 token만 받는다(2026-11-28 리드가 적용하고 조회로 확인. 같은 날 첫 실행에서 승인된 `deploy` job의 인증이 통과했다. 조건에 맞지 않는 token이 거부되는지는 실제 인증으로 확인하지 않았다). 다른 branch, PR, 다른 workflow 파일, 승인되지 않은 job은 이 계정을 쓸 수 없다. workflow 파일 이름이나 environment 이름을 바꾸면 GCP 조건도 바꿔야 한다.
  - 2026-12-02 저장소 이전([ADR 0028](../../docs/decisions/0028-organization-merge-queue.md)): 저장소가 `lawliet62-org/Decision-Assistant`로 옮겨졌다. 공개 API 조회로 `repository_id`는 `1339097882` 그대로이고 owner id는 `363663025`임을 확인했다. 위 조건의 `repository_owner_id`는 `363663025`로, `attribute.workflow_ref`는 `lawliet62-org/Decision-Assistant/.github/workflows/deploy-cloud-run.yml@refs/heads/main`으로 바꿔야 한다. human이 갱신했다고 보고했으나 GCP 조건 값을 조회하지 않았고, 이전 뒤 배포 인증도 실행으로 확인하지 않았다.
- **(다) 관문의 범위.** 이 관문은 GitHub와 WIF 범위의 강제다. 에이전트가 PC에서 human의 개인 `gh` 로그인이나 배포 권한이 있는 `gcloud` 계정을 쓸 수 있다면 우회된다. 그 격리는 운영 에이전트의 권한 구성에서 따로 다룬다(미해결).
  - 2026-12-03: `gcloud` 쪽은 운영자 PC가 읽기 전용 `da-ops-agent`만 빌려 쓰고 관리자 계정은 PC에서 로그아웃했다([운영 전환 기록](#운영-전환-기록)). 개인 `gh` 로그인의 격리는 이 기록에서 확인하지 않았다.
  - 2026-12-04: GitHub 봇 helper(`agent.ps1`)도 에이전트 전용 계정으로 옮겼다. helper는 GitHub 토큰이 아니라 운영자 PC gcloud의 Google 계정 토큰으로 서명용 서비스 계정을 빌려 GitHub App token을 만든다. 2026-12-03 운영자 개인 Google 계정을 로그아웃한 뒤 2026-12-04 옮길 때까지 helper가 동작하지 않았다. 이 계정은 GitHub App 서명용 `github-dev-agent` 서비스 계정(별도 project)에 대한 `roles/iam.serviceAccountTokenCreator`를 받았고, `da-ops-agent` 빌려 쓰기는 기본 구성이 아닌 `da-agent` gcloud 구성에만 둔다. GitHub App에는 workflow 실행 권한이 있지만 배포 job은 `production` 환경의 human 승인을 거친다.
- **(라) 대리 승인 경로 없음.** "human이 명령하면 에이전트가 직접 승인·배포"하는 경로는 두지 않는다. 그런 경로는 에이전트의 자기 승인과 구분해 강제할 수 없기 때문이다.
- environment 이름은 정확히 `production`이어야 한다. workflow가 존재하지 않는 environment 이름을 참조하면 GitHub가 **보호 규칙 없는 environment를 자동으로 만들어** 승인 없이 job이 실행된다. 이름을 바꾸거나 새 job에 environment를 붙일 때는 GitHub 설정에 같은 이름의 보호 규칙이 먼저 있어야 한다.
- 서비스 계정 key와 GitHub secret은 없다. workflow에 적힌 project·리전·서비스·저장소·provider·계정 email은 식별자이며 비밀값이 아니다.
- 배포용 서비스 계정의 권한은 Artifact Registry 저장소 수준 `roles/artifactregistry.writer`, Cloud Run 서비스 수준 `roles/run.developer`, runtime 서비스 계정에 대한 `roles/iam.serviceAccountUser`뿐이다. project 수준 역할과 user-managed key는 없다(2026-11-28 관찰). 두 job의 image를 바꾸는 데 쓰는 job 수준 `roles/run.developer`는 리드가 2026-11-28 job을 만든 뒤 human 승인 아래 따로 부여했다([Cloud Run Job 절](#cloud-run-job휴지통-만료-삭제백업)). 이 권한이 없으면 workflow는 job 갱신을 건너뛴다. 2026-11-30에 카탈로그 갱신 job 수준 `roles/run.developer`(운영자 보고)와 그 job의 전용 실행 계정 `decision-assistant-catalog` 하나에 대한 `roles/iam.serviceAccountUser`(관찰)가 더해졌다([카탈로그 갱신 job의 신뢰 경계](#카탈로그-갱신-job의-신뢰-경계)).
- **승인된 배포는 임의의 code를 runtime 서비스 계정과 카탈로그 갱신 job의 전용 실행 계정으로 실행할 수 있다(`actAs`).** runtime 계정은 Prod Secret(`db-password`, `auth0-client-secret`)을, 전용 계정은 그 둘과 `firecrawl-api-key`를 읽으므로, workflow·backend code를 바꾸는 PR의 병합과 배포 승인은 Prod Secret 접근과 같은 무게로 검토한다. 병합과 승인은 human만 한다.
- `roles/run.developer`는 IAM상 env·서비스 계정·scaling 같은 서비스·job 설정도 바꿀 수 있다. workflow가 image만 바꾸는 것은 IAM이 아니라 workflow 내용으로 지키는 약속이다. 이렇게 나눈 이유는 허용 email 목록 같은 비공개 값이 저장소와 Actions log에 들어가지 않게 하기 위해서다.
- GitHub에 쓰는 권한(`contents: write`)은 `release` job에만 있고 이 job에는 클라우드 인증이 없다. 준비 job은 `contents: read`만 갖는다.
- workflow log에는 image digest, revision 이름, 후보 주소, smoke의 HTTP status, job 갱신 결과만 남는다. `gcloud run services describe`·`gcloud run jobs describe` 결과는 env를 포함하므로 jq로 필요한 값만 꺼내고 원문을 출력하지 않는다. image는 GCP 인증 전에 build해 build context에 인증 파일이 생기기 전 상태로 만든다.
- 후보 revision은 traffic 0%이지만 tag 주소(`candidate---…`)로 직접 열린다. 서비스가 공개 호출을 허용하므로 배포 중에는 이 주소도 같은 조건으로 공개된다. workflow는 끝날 때 성공·실패와 무관하게 tag를 지운다.
- 후보 revision은 운영 DB(Neon)에 연결하고 기동할 때 Flyway migration을 적용한다. **smoke가 실패해 traffic이 이전 revision에 남아도 schema는 이미 새 버전이다.** migration은 이전 backend가 계속 동작하는 형태로 작성해야 한다.

## 수동 배포 절차

1. GitHub Actions에서 **Cloud Run deploy**를 고르고 branch `main`으로 **Run workflow**를 실행한다. 에이전트가 실행해도 된다.
2. `version` 입력은 선택이다. 형식은 `vMAJOR.MINOR.PATCH`(앞자리 0 금지, 예: `v0.3.0`)다. 비우면 가장 최근 semver tag의 patch를 1 올린다(예: `v0.2.0` → `v0.2.1`). 형식이 틀리거나 이미 있는 tag면 `prepare` job이 실패하고 배포는 시작되지 않는다.
3. `prepare` job이 끝나면 실행 화면의 job summary에 릴리스 노트 미리보기(배포 commit, 마이그레이션 포함 여부와 스키마 버전, 직전 tag 이후 변경 목록)가 나온다. 배포 결과 항목은 "배포 후 기록"으로 표시된다.
4. required reviewer(human)가 미리보기를 보고 `production` 배포를 승인한다. 거절하거나 승인하지 않으면 아무것도 배포되지 않는다.
5. `deploy` job: 실행을 시작한 commit(`github.sha`)을 build한다. 승인을 기다리는 동안 `main`이 앞서가도 배포 대상은 바뀌지 않는다.
   1. Java 21로 backend `bootJar`, backend·frontend·backup image build(`linux/amd64`, frontend는 `BACKEND_URL=http://localhost:8080`, backup은 `deploy/cloudrun/backup`만 build context), tag는 commit SHA. `--provenance=false --sbom=false`로 attestation manifest와 image index 없이 tag마다 image manifest 하나만 push해, cleanup policy의 version 수가 릴리스 수와 같게 한다(배경은 아래 확인 항목의 "attestation 비활성화")
   2. WIF 인증, Artifact Registry push, registry digest 확보
   3. 배포 전 traffic 100% revision을 log에 남김
   4. `gcloud run services update --no-traffic --tag candidate --container frontend --image <digest> --container backend --image <digest>`로 traffic 없는 새 revision 생성. 서비스 단위 flag는 첫 `--container` 앞에 둔다([사례](../../docs/troubleshooting/gcloud-run-container-flag-order.md)). 새 revision이 준비되지 않으면 여기서 실패한다
   5. 후보 tag의 revision이 최신 생성·준비 revision인지, 서비스 template의 image가 이번 digest인지 확인
   6. 후보 tag 주소에서 smoke(최대 300초 재시도)
   7. traffic을 후보 revision 100%로 전환하고 실제 traffic이 그 revision 100%인지 확인
   8. 공개 주소에서 같은 smoke
   9. 후보 tag 제거(실패해도 job은 성공으로 두고 릴리스 노트에 결과를 남긴다)
   10. 공개 주소 smoke가 통과했을 때만 `update-job-images.sh`로 `decision-assistant-purge` ← backend digest, `decision-assistant-backup` ← backup digest, `decision-assistant-catalog-refresh` ← backend digest를 `gcloud run jobs update --image`로 바꾸고, 갱신 뒤 job의 container image가 그 digest인지 확인한다. job을 실행하지는 않는다. job 조회가 실패하면(없음, 또는 job 수준 권한이 없어 없는 job과 구분되지 않음) 경고를 남기고 "건너뜀"으로, 갱신 명령이 거부되거나 확인 값이 다르면 "실패"로 기록한다. 어느 경우에도 서비스는 되돌리지 않고 `deploy` job은 성공으로 둔다
6. `release` job: 배포 job이 성공했을 때만 실행된다. 같은 이름의 tag가 없음을 다시 확인하고 배포 commit에 tag를 만들며 GitHub Release를 게시한다. 기본 `GITHUB_TOKEN`을 쓴다.

실행은 `concurrency`로 직렬화하고 진행 중인 실행을 취소하지 않는다. 승인을 기다리는 실행도 순서를 차지한다. 대기 중인 실행은 GitHub 동작상 하나만 남고 더 새 실행이 들어오면 대체된다.

### 실패했을 때의 상태

| 실패 지점 | traffic | tag·Release |
|---|---|---|
| `prepare`(ref, version 형식·중복) | 변화 없음. 클라우드 인증 전이다 | 만들지 않음 |
| 승인 거절·미승인 | 변화 없음 | 만들지 않음 |
| build, push, revision 생성 명령의 거부 | 이전 revision에 그대로. 새 revision이 생기지 않는다 | 만들지 않음 |
| revision 생성 뒤의 준비 실패, 후보 확인, 후보 smoke | 이전 revision에 그대로. 후보 revision은 남지만 traffic 0%이고 tag는 지운다. DB migration은 이미 적용됐을 수 있다 | 만들지 않음 |
| traffic 전환 확인 | 전환 명령이 일부 적용됐을 수 있다. log의 traffic 값을 보고 필요하면 rollback | 만들지 않음 |
| 공개 주소 smoke | **이미 새 revision**. log에 이전 revision으로 되돌리는 명령이 남는다. 자동 rollback은 하지 않는다 | 만들지 않음 |
| job image 갱신(건너뜀·실패) | 새 revision. 서비스 배포는 끝났다. 해당 job은 이전 image를 계속 쓴다 | 만든다. 릴리스 노트에 job별 결과가 남는다. 운영자가 job image를 확인한다 |
| `release`(tag가 그 사이 생김 등) | 새 revision. 배포는 끝났다 | 운영자가 확인해 수동으로 정리 |

## 릴리스 노트

`release` job이 [`scripts/release/notes.mjs`](../../scripts/release/notes.mjs)로 만든다. LLM·외부 API·추가 secret을 쓰지 않는다. 기존 `v0.2.0` Release의 항목(배포 커밋 해시, 마이그레이션, 배포 시각, 확인한 항목과 미검증 항목)을 따른다.

- 배포 커밋 해시: 전체 SHA.
- 마이그레이션: 직전 릴리스 tag와 배포 commit 사이에 `backend/src/main/resources/db/migration/`에 **추가된** 파일이 있으면 "포함"과 파일 목록, 없으면 "미포함". 스키마 버전은 그 시점 파일 중 가장 높은 `V<번호>__` 번호이며 "스키마 30 유지" 또는 "스키마 30 → 31"로 적는다.
- 직전 릴리스 tag: 배포 commit에 포함된 `vMAJOR.MINOR.PATCH` tag 중 가장 높은 것(배포 commit 자체를 가리키는 tag 제외).
- 배포 시각: Cloud Run revision 생성 시작부터 공개 주소 smoke 통과까지, UTC, 범위는 하이픈.
- 배포 대상: 서비스·리전·새 revision·배포 전 traffic revision·backend·frontend·backup image digest.
- 포함된 변경: 직전 tag 이후 `main`의 first-parent commit. `제목 (#번호)`는 `#번호 제목`으로, `풀 리퀘스트 병합 #번호`는 본문의 `* ` 항목 중 첫째를 제목으로 쓰고 나머지는 "외 N건"으로 적는다. 그 밖의 commit은 짧은 SHA와 제목이다.
- 확인한 항목: workflow 실행 결과에서 온 값(smoke 마지막 줄, traffic 확인 값, tag 제거 결과, job별 image 갱신 결과 "갱신함(job 이름)"·"건너뜀(...)"·"실패(...)")만 쓴다. 값이 없으면 "기록 없음"으로 남기며 성공으로 채우지 않는다.
- 미검증 항목: 자동 배포가 확인하지 않는 것(실제 로그인, 계정 간 격리, 쓰기 흐름, rollback 가능 여부, 각 job의 실제 실행 결과와 백업 복원, 로그 보존·비용)을 고정 목록으로 적는다. workflow는 job image만 바꾸고 job을 실행하지 않는다.

로컬 확인: `node scripts/release/notes.mjs version [--input=vX.Y.Z]`, `node scripts/release/notes.mjs notes --preview --commit=HEAD --version=vX.Y.Z`. 규칙의 자동 시험은 `scripts/release/notes.test.mjs`, job template의 정적 검사(placeholder, digest placeholder image, purge env와 서비스 backend env의 차이, secret 참조, backup script의 세션 table 데이터 제외)는 `scripts/cloudrun-templates.test.mjs`이며 둘 다 `npm run check:quick`에 포함된다.

### 보완 규칙

workflow가 만든 본문은 `<!-- generated:start -->`와 `<!-- generated:end -->` marker 사이에 있다.

- marker 안은 실행 결과에서 온 사실이므로 이후 수정하지 않는다. 틀린 내용을 발견하면 marker 안을 고치지 않고 보완 절에 정정으로 적는다.
- 에이전트나 human이 덧붙이는 내용은 marker 뒤의 `## 보완` 절에 쓴다. 항목마다 작성 주체(human 또는 에이전트 이름)와 작성일을 적고, 내용을 관찰(직접 확인한 결과와 출처)·추론(근거와 불확실성)·미검증으로 나눈다.
- 예: 실제 로그인 확인, 운영 중 발견한 문제, rollback 여부.

에이전트가 보완을 실행하는 자동화(에이전트 측 절차)는 아직 없다.

## 최초 생성과 설정 변경(운영자)

env·서비스 계정·scaling·resource 같은 서비스 설정은 workflow가 아니라 template을 render해 적용한다. 필요한 도구는 운영자 권한으로 인증된 `gcloud`, bash, `envsubst`(GNU gettext. Linux, Cloud Shell, Git Bash에 있음), `jq`다.

Windows에서는 Git Bash로 실행한다. 2026-11-30 운영자 PC(Windows Git Bash)에서 확인한 준비 사항이다. 막힌 증상과 판단은 [사례](../../docs/troubleshooting/cloud-run-operator-git-bash-actas.md)에 있다.

- Git Bash에는 `jq`가 없을 수 있다. `winget install jqlang.jq`로 설치한 뒤 Git Bash를 새 창으로 연다. `jq`가 없으면 `gcloud ... | jq`에서 `jq: command not found`와 함께 gcloud가 `OSError: [Errno 22]`로 끝나 gcloud 문제처럼 보인다.
- 새 창에는 이전 창에서 지정한 변수(`PROJECT`, `REGION` 등)와 shell 함수(`render`, `schedule`)가 없다. 다시 지정하지 않으면 `--project "$PROJECT"`가 빈 값이 되어 `The project property is set to the empty string` 오류가 난다.
- Windows용 `jq`의 출력은 줄 끝에 `\r`이 붙을 수 있다. 파일이나 변수에 담을 때는 `tr -d '\r'`을 거친다.
- Git Bash에서는 한글 출력이 깨져 보일 수 있다(출력 내용 자체의 문제는 아니다). 운영자가 새로 쓰는 확인 명령의 출력 문구는 영문을 권장한다.
- 권장: 로컬 Git Bash 준비가 번거로우면 브라우저의 Google Cloud Shell에서 같은 절차를 실행할 수 있다. Cloud Shell에는 `gcloud`·`jq`·`envsubst`가 미리 설치돼 있고 운영자 계정으로 인증돼 있다. 이 절차를 Cloud Shell에서 실제로 실행해 확인하지는 않았다.

1. 저장소 밖의 비공개 파일(예: `~/decision-assistant/cloudrun.env`)에 값을 적는다. 이 파일과 render 결과는 commit하지 않는다.

   ```bash
   RUNTIME_SERVICE_ACCOUNT=decision-assistant-prod-backen@decision-assistant-prod.iam.gserviceaccount.com
   FRONTEND_IMAGE=<현재 운영 frontend image digest>
   BACKEND_IMAGE=<현재 운영 backend image digest>
   DEV_PROJECT_ID=<Dev project ID>
   PROD_PROJECT_ID=decision-assistant-prod
   DB_SECRET_VERSION=<숫자>
   AUTH0_SECRET_VERSION=<숫자>
   AUTH0_CLIENT_ID=<Auth0 client ID>
   AUTH0_ISSUER_URI=<Auth0 issuer>
   ALLOWED_EMAILS=<쉼표로 구분한 허용 email>
   PUBLIC_HOST=decision-assistant-277935636498.asia-southeast1.run.app
   NEON_HOST=<Neon host>
   DB_USERNAME=<Neon DB role>
   ```

   **파일이 없을 때.** 운영 서비스의 backend container env와 서비스 계정에서 만든다. 2026-11-30 운영자 PC에 파일이 없어 이 명령으로 만들었다. 값은 화면에 출력하지 않고 key마다 값이 있는지만 확인한다.

   ```bash
   PROJECT=decision-assistant-prod
   REGION=asia-southeast1
   mkdir -p ~/decision-assistant
   gcloud run services describe decision-assistant --project "$PROJECT" --region "$REGION" --format=json | jq -r '
     ([.spec.template.spec.containers[] | select(.name == "backend") | .env[]? | {(.name): .value}] | add) as $e
     | def v(k): ($e[k] // "") | @sh;
     "RUNTIME_SERVICE_ACCOUNT=\(.spec.template.spec.serviceAccountName // "" | @sh)",
     "DEV_PROJECT_ID=\(v("DECISION_ASSISTANT_SECRETS_DEV_PROJECT_ID"))",
     "PROD_PROJECT_ID=\(v("DECISION_ASSISTANT_SECRETS_PROD_PROJECT_ID"))",
     "DB_SECRET_VERSION=\(v("DB_SECRET_VERSION"))",
     "AUTH0_SECRET_VERSION=\(v("AUTH0_SECRET_VERSION"))",
     "AUTH0_CLIENT_ID=\(v("AUTH0_CLIENT_ID"))",
     "AUTH0_ISSUER_URI=\(v("AUTH0_ISSUER_URI"))",
     "ALLOWED_EMAILS=\(v("DECISION_ASSISTANT_ALLOWED_EMAILS"))",
     "NEON_HOST=\(($e.DB_URL // "") | (capture("^jdbc:postgresql://(?<h>[^/?]+)/").h // "") | @sh)",
     "DB_USERNAME=\(v("DB_USERNAME"))",
     "FIRECRAWL_SECRET_VERSION=1"' | tr -d '\r' > ~/decision-assistant/cloudrun.env
   while IFS='=' read -r k v; do [ -n "$v" ] && [ "$v" != "''" ] && echo "$k set" || echo "$k EMPTY"; done < ~/decision-assistant/cloudrun.env
   ```

   - 11개 key가 모두 `set`이어야 한다(2026-11-30 관찰: 11개 모두 `set`). `EMPTY`가 있으면 서비스의 env 이름이 바뀌었는지 확인한다.
   - 값은 `@sh`로 shell 따옴표에 담기므로 아래 `set -a; . <파일>`로 읽을 수 있다.
   - 이 파일의 `RUNTIME_SERVICE_ACCOUNT`는 서비스 runtime 계정이다. 다른 계정으로 실행하는 job(카탈로그 갱신 job)은 파일을 읽은 뒤 shell에서 덮어쓴다([카탈로그 갱신 job 3단계](#운영-절차운영자-human-승인-뒤)).
   - `FIRECRAWL_SECRET_VERSION=1`은 2026-11-30의 `firecrawl-api-key` version이다. version을 추가하면 이 값도 바꾼다.
   - `FRONTEND_IMAGE`·`BACKEND_IMAGE`·`PUBLIC_HOST`와 job용 `BACKUP_IMAGE`·`BACKUP_BUCKET`은 만들지 않는다. image는 render 직전에 아래 2단계로 확인한 현재 digest를 shell에서 지정하거나 파일에 더하고, `PUBLIC_HOST`는 위 목록의 값을 더한다.

2. image는 반드시 현재 운영 중인 digest를 넣는다. template에는 image도 들어 있어 다른 값을 넣으면 code가 그 버전으로 바뀐다. 현재 값은 다음으로 확인한다(env는 출력하지 않는다).

   ```bash
   gcloud run services describe decision-assistant --project decision-assistant-prod --region asia-southeast1 --format=json \
     | jq -r '.spec.template.spec.containers[] | "\(.name) \(.image)"'
   ```

3. 저장소 루트에서 render한다. 빈 값이 있거나 placeholder가 남으면 메시지가 나온다. 메시지가 나오면 적용하지 않는다.

   ```bash
   set -a; . ~/decision-assistant/cloudrun.env; set +a
   vars='RUNTIME_SERVICE_ACCOUNT FRONTEND_IMAGE BACKEND_IMAGE DEV_PROJECT_ID PROD_PROJECT_ID DB_SECRET_VERSION AUTH0_SECRET_VERSION AUTH0_CLIENT_ID AUTH0_ISSUER_URI ALLOWED_EMAILS PUBLIC_HOST NEON_HOST DB_USERNAME'
   for v in $vars; do [ -n "${!v:-}" ] || echo "$v 값이 비어 있습니다"; done
   out="$(mktemp -d)/service.yaml"
   envsubst "$(printf '${%s} ' $vars)" < deploy/cloudrun/service.template.yaml > "$out"
   grep -n '\${' "$out" && echo "남은 placeholder가 있습니다"
   ```

4. 적용하고 확인한 뒤 render 결과를 지운다.

   ```bash
   gcloud run services replace "$out" --project decision-assistant-prod --region asia-southeast1
   rm -r "$(dirname "$out")"
   bash deploy/cloudrun/smoke.sh https://decision-assistant-277935636498.asia-southeast1.run.app
   gcloud run services describe decision-assistant --project decision-assistant-prod --region asia-southeast1 --format=json \
     | jq '.status.traffic'
   ```

   `replace`는 새 revision을 만들고 smoke 없이 바로 traffic을 줄 수 있다. template에는 traffic 항목이 없다. `replace`로만 적용해 온 서비스의 traffic 대상은 2026-11-28 첫 workflow 실행 시점에 LATEST 100%였다(그 실행의 log로 관찰). workflow 배포가 한 번 성공한 뒤에는 traffic이 특정 revision에 고정되는데, 그 상태에서 `replace`가 traffic을 어떻게 두는지는 확인하지 않았다. 적용 뒤 traffic을 확인하고, 필요하면 아래 rollback 명령으로 원하는 revision을 지정한다. 이 경로는 운영자의 개인 `gcloud` 권한으로 실행되며 workflow의 승인 관문을 거치지 않는다.

최초 생성에도 같은 절차를 쓴다. 공개 호출 허용(`roles/run.invoker`), 위 신뢰 경계의 IAM binding, WIF provider, GitHub `production` environment의 보호 규칙은 template에 포함되지 않는 별도 설정이다. 앞의 셋은 2026-11-28에 리드가 human 승인 아래 만들었고, environment 보호 규칙은 human이 GitHub 설정에서 직접 구성한다. 다시 만들 때도 별도 승인을 받는다.

`DECISION_ASSISTANT_RECOVERY_RESTORED_TO`는 VM 구성처럼 복원 직후에만 쓰는 값이라 template에 넣지 않았다. 복원 절차를 Cloud Run에 맞게 정할 때 함께 다룬다.

## 수동 rollback

운영자가 자신의 `gcloud` 권한으로 실행한다.

```bash
gcloud run revisions list --service decision-assistant --project decision-assistant-prod --region asia-southeast1
gcloud run services update-traffic decision-assistant --project decision-assistant-prod --region asia-southeast1 \
  --to-revisions <이전 revision>=100
bash deploy/cloudrun/smoke.sh https://decision-assistant-277935636498.asia-southeast1.run.app
```

- 릴리스 노트와 배포 log의 "배포 전 traffic revision"이 직전 운영 revision이다.
- DB schema는 되돌리지 않는다. 이전 revision의 backend가 현재 schema에서 동작할 때만 rollback 대상이 된다([VM 문서의 복구 원칙](../README.md#백업복원과-삭제-재적용)과 같다).
- rollback은 tag·Release를 지우지 않는다. 해당 Release의 `## 보완` 절에 rollback 사실과 이유를 적는다.
- rollback 뒤 원인을 고치거나 revert하는 PR을 병합하고, 새 version으로 다시 배포한다.

## Cloud Run Job(휴지통 만료 삭제·백업)

[ADR 0025](../../docs/decisions/0025-cloud-run-neon-deployment.md) 결정 4·5의 구현이다. 서비스 인스턴스가 0개여도 실행되도록 Cloud Scheduler가 매일 두 job을 실행한다. 공개 HTTP endpoint는 추가하지 않는다.

| job | image | 하는 일 | 실행 시각(UTC) |
|---|---|---|---|
| `decision-assistant-purge` | 서비스와 같은 backend image | `DECISION_ASSISTANT_JOB=purge-expired-decisions`로 web server·예약 작업·Flyway·카탈로그 기동 작업 없이 기동해 만료된 휴지통 결정을 남은 대상이 없을 때까지 삭제하고 끝난다. `product_event=decision_purge_run outcome=success\|incomplete\|failed purged=<n> remaining=<n\|unknown>`을 남기고 성공이면 0, 아니면 1로 끝난다 | 매일 03:15(2026-11-29 03:05에서 변경. 백업 뒤 Neon 자동 일시중지와 겹치지 않게 하려는 조치다. 2026-11-30 - 2026-12-03 예약 실행 4일 동안 첫 시도 실패가 없었고(관찰), 시각 변경의 효과로 본다(추론, 아래 확인한 항목). [사례](../../docs/troubleshooting/cloud-run-purge-neon-autosuspend.md)) |
| `decision-assistant-backup` | [`backup/`](backup/)의 image(`postgres:17-alpine` + `curl`·`jq`) | `pg_dump -Fc`(TLS `sslmode=require`)로 dump를 임시 파일에 받고(로그인 세션 table `public.spring_session`·`public.spring_session_attributes`는 구조만 넣고 행은 넣지 않는다. 아래 신뢰 경계), 비어 있지 않은지와 `pg_restore --list`로 읽히는지 확인한 뒤 `gs://<bucket>/backups/neon/<UTC 시각>.dump`로 올린다. 마지막 줄은 `backup_completed object=... bytes=<n>`, 실패하면 `backup_failed reason=...`과 1 | 매일 03:00 |

일회 실행 mode는 backend의 별도 변경으로 들어간다. purge job은 그 변경이 포함된 backend image에서만 의도대로 동작한다.

### job의 신뢰 경계

- **실행 주체.** 두 job 모두 기존 runtime 서비스 계정으로 실행한다. 백업만을 위한 새 서비스 계정·DB role·secret은 만들지 않는다(2026-11-28 human 결정). purge job은 서비스와 같은 Secret bootstrap으로 `db-password`·`auth0-client-secret`을 읽고 운영 DB에서 삭제를 수행한다. backup job은 기존 애플리케이션 DB role로 읽기만 한다.
- **DB 비밀번호 전달.** backup job은 job 정의의 secret 참조(`db-password`, 숫자 version 고정, `latest` 금지)로 Cloud Run이 Secret Manager에서 읽어 `PGPASSWORD` env로 넣는다. job 정의와 `describe` 결과에는 secret 이름과 version만 보이고 값은 보이지 않는다. 값은 container 안의 process env에 있으므로 그 image가 실행하는 code는 값을 읽을 수 있다. script는 비밀번호·access token·접속 문자열을 출력하지 않는다.
- **Cloud Storage 권한.** upload에는 bucket의 `storage.objects.create`만 쓴다. script는 object를 읽거나 나열하지 않으며 `ifGenerationMatch=0`으로 기존 object를 덮어쓰지 않는다. access token은 metadata server에서 받아 권한 077의 임시 header 파일로만 `curl`에 넘긴다.
- **bucket.** 기존 비공개 bucket(`us-central1`, uniform access, public access prevention, soft delete 끔, `backups/` 7일 삭제 lifecycle)을 그대로 쓴다. 새 object는 `backups/neon/` 아래에 쌓이고 같은 lifecycle로 지워진다. 전환 전까지 VM은 계속 `backups/<시각>.dump`를 쓴다(2026-11-28 human 결정). VM은 2026-12-03 삭제했고, VM이 남긴 `backups/<시각>.dump`는 같은 7일 lifecycle로 만료된다([운영 전환 기록](#운영-전환-기록)).
- **세션 데이터 제외.** `pg_dump`는 `--exclude-table-data=public.spring_session --exclude-table-data=public.spring_session_attributes`로 두 세션 table의 행을 넣지 않고 table·index·제약 정의만 넣는다(2026-11-28 human 결정, [ADR 0025](../../docs/decisions/0025-cloud-run-neon-deployment.md) 결정 5). 세션 행에는 직렬화된 Spring Security context(OIDC ID token, email claim 포함)가 들어 있다. 이유는 세 가지다. 세션은 복원할 가치가 없고(복구 절차가 세션 무효화를 요구한다), 백업에 담기는 개인정보를 줄이며, 복원 뒤 이미 로그아웃한 세션이 되살아나지 않게 한다. 따라서 이 백업에서 복원한 database에는 로그인 세션이 없고 모든 사용자가 다시 로그인한다. 다른 table을 빼려면 같은 방식으로 이름을 명시해 추가하며 wildcard는 쓰지 않는다. VM 백업(`deploy/backup.sh`)은 바꾸지 않는다. 2026-11-28 기준 VM은 #116 이전 image를 실행해 세션을 DB에 저장하지 않고, 전환 뒤 종료할 대상이다.
- **배포용 계정.** workflow는 두 job의 image만 바꾸며 job을 실행하지 않는다. 그러려면 배포용 서비스 계정에 두 job 수준의 `roles/run.developer`가 있어야 하고, 리드가 2026-11-28 job을 만든 뒤 human 승인 아래 따로 부여했다. 이 역할은 IAM상 job의 env·서비스 계정·secret 참조도 바꿀 수 있으며, image만 바꾸는 것은 서비스와 같이 workflow 내용으로 지키는 약속이다. 승인된 배포는 두 job에서도 임의의 code를 runtime 계정으로 실행할 수 있다(`actAs`).
- **Scheduler 호출 계정.** 전용 서비스 계정 `decision-assistant-scheduler`에 두 job 수준의 `roles/run.invoker`만 준다(project 수준 역할 없음, 2026-11-28 관찰). 이 계정은 job 실행만 요청할 수 있고 job 정의를 바꾸지 못한다.
- **운영자 계정의 임시 권한.** Scheduler job을 만들려면 명령을 실행하는 사람이 Scheduler 호출 계정을 `actAs`할 수 있어야 한다. 그래서 2026-11-28 운영자 개인 `gcloud` 계정에 이 서비스 계정 하나에 대한 `roles/iam.serviceAccountUser`를 부여했다(project 수준이 아니다). 이 계정을 쓰는 Scheduler job을 새로 만들거나 바꾸지 않는 한 필요 없으므로 전환 끝에 회수할 목록에 둔다([IAM 절](#iam리드가-human-승인-아래-부여)). 2026-12-04 조회에서 운영자 개인 Google 계정의 binding은 없었고 관리자 계정의 binding이 있어 같은 날 회수했다. 이 binding이 2026-11-28 부여분인지는 미확인이다([운영 전환 기록](#운영-전환-기록)).
- **시험용 endpoint 변경.** `backup.sh`는 로컬 시험에서만 `BACKUP_TEST_ENDPOINTS=1`과 `BACKUP_METADATA_BASE_URL`·`BACKUP_STORAGE_BASE_URL`로 metadata·Storage 주소를 바꿀 수 있다. job 정의에는 넣지 않는다. 이 값 없이 주소 변경 env만 있으면 script가 실패한다.

### job 정의 render와 적용(운영자)

필요한 도구와 비공개 env 파일은 [최초 생성과 설정 변경](#최초-생성과-설정-변경운영자)과 같다. 같은 파일에 다음 두 값을 더한다.

```bash
BACKUP_IMAGE=<backup image digest>
BACKUP_BUCKET=<기존 비공개 backup bucket 이름>
```

- `BACKEND_IMAGE`는 일회 실행 mode가 포함된 backend image digest여야 한다. 서비스의 현재 backend digest를 쓰면 서비스와 같은 code가 된다.
- `BACKUP_IMAGE`는 workflow가 push한 digest를 쓴다. 릴리스 노트의 "backup image" 항목에 digest가 남는다. job이 있고 배포용 계정에 job 수준 권한이 있으면 이후 배포는 두 job의 image를 이번 digest로 바꾼다(2026-11-28 `v0.2.3`에서 처음 두 job 모두 "갱신함").
- 이미 있는 job을 다시 render할 때는 현재 image를 넣는다. template에는 image도 들어 있어 다른 값을 넣으면 job code가 바뀐다.

```bash
gcloud run jobs describe decision-assistant-purge --project decision-assistant-prod --region asia-southeast1 --format=json \
  | jq -r '.spec.template.spec.template.spec.containers[] | "\(.name) \(.image)"'
gcloud run jobs describe decision-assistant-backup --project decision-assistant-prod --region asia-southeast1 --format=json \
  | jq -r '.spec.template.spec.template.spec.containers[] | "\(.name) \(.image)"'
```

저장소 루트에서 render한다. 빈 값이나 남은 placeholder가 있으면 메시지가 나오고, 그때는 적용하지 않는다.

```bash
set -a; . ~/decision-assistant/cloudrun.env; set +a
out="$(mktemp -d)"
render() {  # render <template> <결과 파일> <변수 이름...>
  local template="$1" target="$2" v; shift 2
  for v in "$@"; do [ -n "${!v:-}" ] || echo "$v 값이 비어 있습니다"; done
  envsubst "$(printf '${%s} ' "$@")" < "$template" > "$target"
  if grep -n '\${' "$target"; then echo "$target 에 남은 placeholder가 있습니다"; fi
}
render deploy/cloudrun/purge-job.template.yaml "$out/purge-job.yaml" RUNTIME_SERVICE_ACCOUNT BACKEND_IMAGE \
  DEV_PROJECT_ID PROD_PROJECT_ID DB_SECRET_VERSION AUTH0_SECRET_VERSION AUTH0_CLIENT_ID AUTH0_ISSUER_URI ALLOWED_EMAILS \
  NEON_HOST DB_USERNAME
render deploy/cloudrun/backup-job.template.yaml "$out/backup-job.yaml" RUNTIME_SERVICE_ACCOUNT BACKUP_IMAGE \
  NEON_HOST DB_USERNAME DB_SECRET_VERSION BACKUP_BUCKET
```

적용하고 render 결과를 지운다. `replace`는 job을 만들거나 정의를 바꾸기만 하고 실행하지 않는다.

```bash
gcloud run jobs replace "$out/purge-job.yaml" --project decision-assistant-prod --region asia-southeast1
gcloud run jobs replace "$out/backup-job.yaml" --project decision-assistant-prod --region asia-southeast1
rm -r "$out"
```

### IAM(리드가 human 승인 아래 부여)

job을 만든 뒤 실행한다. 아래 변수는 이후 절에서도 쓴다.

```bash
PROJECT=decision-assistant-prod
REGION=asia-southeast1
RUNTIME=decision-assistant-prod-backen@decision-assistant-prod.iam.gserviceaccount.com
DEPLOYER=github-deployer@decision-assistant-prod.iam.gserviceaccount.com
INVOKER=decision-assistant-scheduler@decision-assistant-prod.iam.gserviceaccount.com
JOBS='decision-assistant-purge decision-assistant-backup'

# 배포용 계정: 두 job의 image 갱신(job 수준)
for job in $JOBS; do
  gcloud run jobs add-iam-policy-binding "$job" --project "$PROJECT" --region "$REGION" \
    --member "serviceAccount:$DEPLOYER" --role roles/run.developer
done

# runtime 계정: bucket에 object 생성만. 이미 있는지 먼저 본다(email만 출력).
gcloud storage buckets get-iam-policy "gs://$BACKUP_BUCKET" --format=json \
  | jq -r --arg m "serviceAccount:$RUNTIME" '.bindings[] | select(.members[]? == $m) | .role'
gcloud storage buckets add-iam-policy-binding "gs://$BACKUP_BUCKET" \
  --member "serviceAccount:$RUNTIME" --role roles/storage.objectCreator
```

runtime 계정이 `db-password`·`auth0-client-secret`을 읽는 권한은 서비스 구성에서 이미 있다(위 신뢰 경계).

2026-11-28 리드가 human 승인 아래 부여한 IAM(관찰):

- 배포용 계정: 두 job 수준 `roles/run.developer`. `v0.2.3` 배포의 job image 갱신이 두 job 모두 "갱신함"이었다.
- Scheduler 호출 계정: 두 job 수준 `roles/run.invoker`만([Cloud Scheduler 절](#cloud-scheduler운영자-human-승인-뒤)).
- 운영자 개인 `gcloud` 계정: Scheduler 호출 계정 하나에 대한 `roles/iam.serviceAccountUser`. Scheduler job을 그 계정으로 만들기 위한 임시 권한이며 **전환 끝에 회수한다**(email은 저장소에 적지 않는다). 2026-12-04 조회에서 운영자 개인 Google 계정의 binding은 없었고, 관리자 계정에 있던 같은 역할의 binding을 회수했다([운영 전환 기록](#운영-전환-기록)).

runtime 계정의 bucket 권한은 수동 backup 실행의 upload 성공으로 object 생성이 허용됨을 확인했다. 어느 binding으로 허용되는지는 이 문서에 따로 기록하지 않았다.

```bash
# 운영자 계정의 임시 권한 부여와 회수. <운영자 email>은 저장소에 적지 않는다.
gcloud iam service-accounts add-iam-policy-binding "$INVOKER" --project "$PROJECT" \
  --member "user:<운영자 email>" --role roles/iam.serviceAccountUser
gcloud iam service-accounts remove-iam-policy-binding "$INVOKER" --project "$PROJECT" \
  --member "user:<운영자 email>" --role roles/iam.serviceAccountUser
```

### 수동 실행과 결과 확인(운영자)

Scheduler를 만들기 전에 각 job을 한 번 수동으로 실행해 확인한다. `--wait`는 실행이 끝날 때까지 기다린다.

```bash
gcloud run jobs execute decision-assistant-backup --project "$PROJECT" --region "$REGION" --wait
gcloud run jobs execute decision-assistant-purge --project "$PROJECT" --region "$REGION" --wait
gcloud run jobs executions list --job decision-assistant-backup --project "$PROJECT" --region "$REGION" --limit 5
gcloud run jobs executions list --job decision-assistant-purge --project "$PROJECT" --region "$REGION" --limit 5
gcloud logging read 'resource.type="cloud_run_job" AND resource.labels.job_name="decision-assistant-backup" AND ("backup_completed" OR "backup_failed")' \
  --project "$PROJECT" --freshness 2d --limit 5 --format 'value(timestamp,textPayload)'
gcloud logging read 'resource.type="cloud_run_job" AND resource.labels.job_name="decision-assistant-purge" AND "decision_purge_run"' \
  --project "$PROJECT" --freshness 2d --limit 5 --format json | jq -r '.[] | "\(.timestamp) \(.textPayload // .jsonPayload.message // "")"'
gcloud storage ls -l "gs://$BACKUP_BUCKET/backups/neon/"
```

- backup 성공은 `backup_completed` 줄과 bucket의 같은 이름 object 크기(`bytes`와 같음)로 판단한다. 실패하면 `backup_failed reason=` 값으로 단계(`pg_dump`, `empty_dump`, `unreadable_archive`, `metadata_token`, `upload_status status=<HTTP>`, `size_mismatch` 등)를 본다.
- purge 결과는 `decision_purge_run`의 `outcome`·`purged`·`remaining`으로 판단한다. 2026-11-28·29 조회에서 purge 요약 줄은 `textPayload`로 남았다(`textPayload:decision_purge_run` 필터로 찾음, 관찰). 위 `jq` 식은 backend log 설정이 JSON으로 바뀌는 경우에 대비해 `jsonPayload.message`도 받는다. 그 key 이름은 확인하지 않았다.
- 실패한 task는 job 정의의 `maxRetries: 1`에 따라 한 번 더 실행된다. backup 재시도는 새 시각의 새 object를 만든다. 재시도로 성공하면 실행(execution)은 성공으로 끝나므로, 첫 시도의 실패는 task 시도 기록과 `Container called exit(1)` log로만 보인다([사례](../../docs/troubleshooting/cloud-run-purge-neon-autosuspend.md)).

### Cloud Scheduler(운영자, human 승인 뒤)

결제 계정당 무료 3개 중 이 절의 2개를 쓰고, 2026-11-30 [카탈로그 갱신 job](#카탈로그-갱신-job)의 Scheduler job까지 3개를 모두 쓴다. 이 절의 두 Scheduler job은 Cloud Run Jobs API의 `:run`을 OAuth token으로 호출하는 HTTP target이며, Cloud Run job과 같은 리전에 둔다. 명령을 실행하는 운영자는 `$INVOKER`에 대한 `iam.serviceAccounts.actAs`(예: `roles/iam.serviceAccountUser`)가 필요하다.

```bash
gcloud services enable cloudscheduler.googleapis.com --project "$PROJECT"
gcloud iam service-accounts create decision-assistant-scheduler --project "$PROJECT" \
  --display-name "Cloud Scheduler invoker for decision-assistant jobs"
for job in $JOBS; do
  gcloud run jobs add-iam-policy-binding "$job" --project "$PROJECT" --region "$REGION" \
    --member "serviceAccount:$INVOKER" --role roles/run.invoker
done

schedule() {  # schedule <job 이름> <cron(UTC)>
  gcloud scheduler jobs create http "$1" --project "$PROJECT" --location "$REGION" \
    --schedule "$2" --time-zone Etc/UTC \
    --uri "https://run.googleapis.com/v2/projects/$PROJECT/locations/$REGION/jobs/$1:run" \
    --http-method POST \
    --oauth-service-account-email "$INVOKER" \
    --oauth-token-scope https://www.googleapis.com/auth/cloud-platform
}
schedule decision-assistant-backup '0 3 * * *'
# backup이 깨운 Neon compute가 5분 유휴 뒤 일시중지되는 시각(03:05 무렵)을 피한다.
schedule decision-assistant-purge '15 3 * * *'

# 확인: 즉시 한 번 실행하고 상태를 본다. 강제 실행은 execution을 두 개 만들 수 있다(아래).
gcloud scheduler jobs run decision-assistant-backup --project "$PROJECT" --location "$REGION"
gcloud scheduler jobs describe decision-assistant-backup --project "$PROJECT" --location "$REGION" \
  --format 'value(state,lastAttemptTime,status)'
```

- URI 형식(`https://run.googleapis.com/v2/projects/<project>/locations/<리전>/jobs/<job>:run`)과 `--http-method POST`·`--oauth-service-account-email`은 [Cloud Run 공식 문서 Execute jobs on a schedule](https://docs.cloud.google.com/run/docs/execute/jobs-on-schedule)의 예시와 같다. 그 문서에 따르면 Scheduler 리전은 job 리전과 같지 않아도 되지만, 여기서는 관리 위치를 줄이기 위해 같은 리전을 쓴다.
- Scheduler의 재시도 설정은 기본값으로 둔다. 실패 재시도는 Cloud Run job의 `maxRetries`가 맡는다. 2026-11-28에 만든 두 Scheduler job에서 관찰한 기본값은 `attemptDeadline` 180s, `retryConfig`의 `maxRetryDuration` 0s, 최소 backoff 5s, 최대 backoff 3600s, `maxDoublings` 5다. Scheduler 호출 자체가 실패했을 때 이 값으로 어떻게 재시도하는지는 확인하지 않았다.
- purge 시각 변경: 2026-11-28에는 purge를 `5 3 * * *`로 만들었다. 2026-11-29 첫 예약 실행에서 purge의 첫 task 시도가 기동 중 DB 연결 종료로 실패했고(재시도로 성공), 그 시각이 backup이 깨운 Neon compute의 자동 일시중지 시각과 같았다. 리드가 human 승인 아래 같은 날 기존 Scheduler job의 schedule을 `15 3 * * *`로 바꿨다(아래 update 명령, exit 0, 바꾼 뒤 다음 실행 예정 시각 `2026-11-30T03:15:00Z`를 조회로 확인). 새로 만들 때는 위 명령을, 이미 있는 job은 `gcloud scheduler jobs update http decision-assistant-purge --project "$PROJECT" --location "$REGION" --schedule '15 3 * * *'`를 쓴다. 경위와 판단 근거는 [사례](../../docs/troubleshooting/cloud-run-purge-neon-autosuspend.md)에 있다.
- **강제 실행의 중복 execution(관찰, 원인 미상).** 2026-11-28 12:48 UTC 무렵 `gcloud scheduler jobs run`을 job마다 한 번씩 실행했더니 job마다 execution이 약 30초 간격으로 두 개 생겼다(backup `drqtt` 12:47:48·`crwmp` 12:48:20, purge `xwht8` 12:47:50·`2clrh` 12:48:20). 네 execution은 모두 성공했고 Scheduler log에는 job마다 시도가 두 번, 모두 HTTP 200으로 남았다. 2026-11-29 예약 실행은 job마다 execution이 하나였다. 강제 실행으로 확인할 때는 execution이 두 개 생길 수 있다고 보고 `executions list`로 개수를 확인한다.
- 두 job은 중복 실행을 견딘다고 본다. backup은 실행마다 다른 시각 이름의 object를 `ifGenerationMatch=0`으로 새로 만들고, purge는 만료된 휴지통 결정만 지우므로 두 번째 실행은 남은 대상만 처리한다(코드와 위 관찰에서의 추론). 두 purge 실행이 겹쳐 같은 결정을 동시에 지우는 경우는 확인하지 않았다. 같은 날 직접 실행한 purge의 삭제 대상은 0건이었다.

### 복원 시험(운영자, Neon)

백업이 실제로 복원되는지 주기적으로 확인한다. 운영 DB를 덮어쓰지 않고, 버려도 되는 별도 Neon branch의 새 database에만 복원한다. 실제 장애 복구(삭제 audit 재적용, 복원 시각 안내, 세션 무효화)는 [VM 문서의 백업·복원과 삭제 재적용](../README.md#백업복원과-삭제-재적용) 원칙을 따르며, Cloud Run 구성에 맞춘 복구 절차는 아직 정하지 않았다.

1. Neon console에서 운영 branch의 child branch(예: `restore-test-<날짜>`)를 만들고 그 branch의 host와 접속할 role을 확인한다. 이 branch에도 운영 데이터 사본이 생기므로 시험이 끝나면 바로 지운다.
2. Cloud Shell(운영 project)에서 dump를 임시 디렉터리로 받고 `postgres:17-alpine`의 `pg_restore`로 새 database에 복원한다. dump를 개인 PC 등 GCP 밖으로 내려받는 것은 이 절차에 포함하지 않는다.

   ```bash
   object=backups/neon/<시각>.dump
   work="$(mktemp -d)"; chmod 700 "$work"
   gcloud storage cp "gs://$BACKUP_BUCKET/$object" "$work/backup.dump"
   export PGHOST=<restore branch host> PGUSER=<role> PGSSLMODE=require
   read -rs PGPASSWORD; export PGPASSWORD
   docker run --rm -e PGHOST -e PGUSER -e PGPASSWORD -e PGSSLMODE -v "$work:/work:ro" postgres:17-alpine sh -c '
     createdb restore_check &&
     pg_restore --exit-on-error --no-owner --no-acl --dbname=restore_check /work/backup.dump'
   ```

   `--no-acl`이 필요한 이유(2026-11-28 관찰): 세션 제외 전 image가 만든 실제 Neon dump(`backups/neon/20261128T124826Z.dump`)를 일반 PostgreSQL 17에 `--exit-on-error --no-owner`로만 복원하면 `ALTER DEFAULT PRIVILEGES FOR ROLE cloud_admin IN SCHEMA public GRANT ALL ON SEQUENCES TO neon_superuser ...`에서 멈췄다. 이 문장은 Neon이 관리하는 role(`cloud_admin`, `neon_superuser`)을 참조하므로, 그 role이 없는 database에서는 실행할 수 없는 것으로 본다(추론, 오류 본문은 기록하지 않았다). `--no-acl`을 더하면 성공했고 `public` table 29개의 행 수와 Flyway 버전 30이 운영 DB와 같았다(이 시험의 실행 방법은 아래 "2026-11-28 복원 시험" 참고). `--no-acl`은 GRANT·REVOKE와 default privileges를 복원하지 않고, 객체 소유자를 복원을 실행한 role로 두는 것은 `--no-owner`다. 실제 장애 복구에서 원래 role에 준 권한 없이도 충분한지는 확인하지 않았다. [VM 문서](../README.md#백업복원과-삭제-재적용)의 복원 명령에는 `--no-owner`만 있다. Neon dump를 복원할 때는 이 명령을 쓴다.

3. branch에 원래 있던 `decision_assistant`와 복원한 `restore_check`의 table별 행 수와 Flyway 버전을 비교한다. branch는 백업 뒤에 만들었으므로 그 사이의 쓰기만큼 차이가 날 수 있다.

   `spring_session`·`spring_session_attributes`는 백업에 행이 없으므로([세션 데이터 제외](#job의-신뢰-경계)) 복원 쪽이 0행인 것이 정상이다. 세션 제외로 생기는 차이는 이 두 줄뿐이다. 그래서 두 table은 비교에서 빼고 복원 쪽이 0행인지 따로 확인한다.

   저장소 루트에서 실행한다. [`restore-counts.sql`](restore-counts.sql)은 Flyway 버전과 `public` schema의 table별 행 수를 출력한다.

   ```bash
   for db in decision_assistant restore_check; do
     docker run --rm -e PGHOST -e PGUSER -e PGPASSWORD -e PGSSLMODE -v "$PWD/deploy/cloudrun:/sql:ro" postgres:17-alpine \
       psql -d "$db" -At -v ON_ERROR_STOP=1 -f /sql/restore-counts.sql > "$work/$db.txt"
   done
   sessions='^spring_session(_attributes)? '
   grep -Ev "$sessions" "$work/decision_assistant.txt" > "$work/source.cmp"
   grep -Ev "$sessions" "$work/restore_check.txt" > "$work/restored.cmp"
   diff "$work/source.cmp" "$work/restored.cmp" && echo "세션 table 외 차이 없음"
   grep -E "$sessions" "$work/restore_check.txt"  # 기대값: spring_session 0, spring_session_attributes 0
   ```

4. 정리한다: `unset PGPASSWORD; rm -rf "$work"`, Neon console에서 restore branch를 삭제한다. 결과(대상 object, 복원 성공 여부, 차이)를 운영 기록에 남긴다.

2026-11-28 복원 시험(관찰): 첫 복원 시험은 위 절차가 아니라 human이 그날 고른 방법으로 실행했다. dump `backups/neon/20261128T124826Z.dump`를 운영자 PC로 내려받아 외부 연결이 없는(`--network none`) 일회용 `postgres:17-alpine` container에 복원했고, 결과는 위 `--no-acl` 설명과 같다. 시험 뒤 dump, container, 임시 파일을 지웠다. 이 dump는 세션 제외 전 image가 만들었으므로 위 3단계의 세션 table 0행 확인은 해당하지 않는다. 문서의 기준 절차는 그대로 Cloud Shell과 Neon restore branch이며, 이 절차 자체는 아직 실행하지 않았다(아래 미검증).

## 카탈로그 갱신 job

[ADR 0026](../../docs/decisions/0026-catalog-refresh-job-and-claude-provider.md) 결정 1-3의 구현이다. 운영 Web 서비스의 `@Scheduled` 가격·사양 갱신은 계속 꺼 두고, 같은 backend image를 `DECISION_ASSISTANT_JOB=refresh-catalog`로 6시간마다 한 번 실행한다. 2026-11-30 human 운영자가 human 승인 아래 [운영 절차](#운영-절차운영자-human-승인-뒤) 1-7단계를 실행했다. 전용 서비스 계정과 IAM, Cloud Run Job, Cloud Scheduler job을 만들고 첫 수동 실행을 마쳤으며, 개발 환경의 정기 가격·사양 갱신을 껐다(7단계는 운영자 보고). Secret `firecrawl-api-key`는 그 전에 이미 있었다.

각 단계의 2026-11-30 결과에는 출처를 붙인다. "관찰"은 운영자가 붙여 준 명령 출력으로 리드가 확인한 것이고, "운영자 보고"는 출력 없이 성공했다고 보고받은 것이다.

| 항목 | 값 |
|---|---|
| Cloud Run Job | `decision-assistant-catalog-refresh`([template](catalog-refresh-job.template.yaml)), 서비스와 같은 backend image |
| 실행 계정 | 전용 서비스 계정 `decision-assistant-catalog@decision-assistant-prod.iam.gserviceaccount.com`(아래 신뢰 경계) |
| 하는 일 | 기한이 된 가격 확인을 기존 `CatalogRefreshWorker`로 최대 30개 처리한 뒤 사양 확인 worker를 하나씩 실행하고 끝난다. manifest는 등록하지 않고 Web 서비스가 등록한 DB 상태를 쓴다 |
| 실행 시각(UTC) | `45 */6 * * *`(00:45·06:45·12:45·18:45). 03:00 backup, 03:15 purge, Neon 자동 일시중지 시각과 겹치지 않게 했다 |
| 종료 코드 | 실행이 끝나면 0(개별 제품의 검증 실패 포함). 가격 단계나 사양 worker 밖으로 나온 예외, 월 사용량 조회 실패가 있으면 나머지 단계를 실행한 뒤 1. 기동 실패(Secret, DB)도 1 |
| 실행 요약 | `product_event=catalog_refresh_run outcome=success\|failed price_outcome=… price_attempted=<n> price_verified=<n> price_failed=<n> spec_workers=<n> spec_failed=<n> monthly_calls=<n> monthly_limit=500` 한 줄. 사양 worker 예외는 `catalog_spec_refresh_failed worker=<class> error=<예외 class>`. 제품별 결과는 기존 `catalog_refresh`·`catalog_price_change`·`catalog_spec_refresh` 줄이다 |
| 재시도·시간 상한 | `maxRetries: 1`, `timeoutSeconds: 3600`. 계산과 재시도가 외부 요청을 반복하지 않는 근거는 template 주석에 있다 |

### 카탈로그 갱신 job의 신뢰 경계

- **Firecrawl 키.** Prod Secret Manager의 `firecrawl-api-key`를 쓴다(2026-11-30 version 1, ENABLED, 관찰). backend의 Secret bootstrap이 `DECISION_ASSISTANT_WEB_ENABLED=true`일 때만 `FIRECRAWL_SECRET_VERSION`의 숫자 version을 읽는다. 이 job이 더 요구하는 secret은 없다. AI·검색·메일은 꺼져 있어 `gemini`·`openai`·`serper`·`resend` 키를 읽지 않는다.
- **사용자 URL 수집.** job mode에는 HTTP API와 `@Scheduled` 작업이 없어 `WEB_ENABLED=true`여도 사용자 URL 수집(`EvidenceWorkflowWorker`, 직접 확인 API)은 실행되지 않는다. Firecrawl에는 운영자가 manifest에 등록한 공개 판매 URL만 보낸다. 운영 Web 서비스의 `WEB_ENABLED`는 계속 `false`다.
- **실행 계정.** 전용 서비스 계정 `decision-assistant-catalog@decision-assistant-prod.iam.gserviceaccount.com`으로 실행한다. Firecrawl 계정에 결제 수단이 등록돼 있어(human 제공 정보) 키가 유출되면 과금 위험이 있으므로, [ADR 0026](../../docs/decisions/0026-catalog-refresh-job-and-claude-provider.md) 미결 결정 4의 조건에 따라 2026-11-30 human이 승인했다.
  - 이 계정의 권한은 `db-password`·`auth0-client-secret`·`firecrawl-api-key` 각각에 대한 secret 수준 `roles/secretmanager.secretAccessor`뿐이다. project 수준 역할은 없다.
  - 기존 runtime 계정에는 Firecrawl 키 권한을 주지 않는다. 운영 서비스와 purge·backup job은 Firecrawl 키를 읽을 수 없다.
  - 배포용 계정에 이 계정 하나에 대한 `roles/iam.serviceAccountUser`를 준다. 배포 workflow가 이 job의 image를 갱신할 때 실행 계정에 대한 `actAs`가 필요하다고 보기 때문이다. job 정의를 `replace`할 때 `actAs`가 요구되는 것은 2026-11-30 관찰로 확인했다(아래 3단계). `jobs update --image`에서도 같은지는 확인하지 않았다(아래 미검증 항목).
  - 트레이드오프: 승인된 배포 workflow는 이 계정으로 임의의 code를 실행할 수 있으므로 결과적으로 Firecrawl 키에 접근할 수 있다. 기존 runtime 계정과 같은 수준이며, 배포 승인을 Prod Secret 접근과 같은 무게로 검토하는 위 [신뢰 경계](#신뢰-경계)가 그대로 적용된다.
  - 검토한 대안: 배포용 계정에 이 계정의 `actAs`를 주지 않는 방식은 채택하지 않았다. 배포마다 이 job의 image 갱신이 "실패"로 기록되고 운영자가 image를 수동으로 맞춰야 한다. 맞추지 않으면 schema 변경 뒤 job이 오래된 code로 실행될 위험이 있다.
  - Firecrawl 결제 수단이 없는 구성이라면 미결 결정 4의 기본안(기존 runtime 계정 재사용, `firecrawl-api-key` 하나에 대한 accessor만 추가)을 쓴다. 이 경우 runtime 계정으로 실행하는 서비스와 두 job도 Firecrawl 키를 읽을 수 있게 된다.
- **배포용 계정과 Scheduler 호출 계정.** 기존 두 job과 같다. 배포용 계정에는 이 job 수준 `roles/run.developer`, Scheduler 호출 계정에는 이 job 수준 `roles/run.invoker`만 준다.
- **운영자 계정의 임시 권한.** job 정의를 `gcloud run jobs replace`로 만들거나 바꾸는 사람은 실행 계정에 대한 `iam.serviceAccounts.actAs`가 필요하다. 2026-11-30 운영자 개인 `gcloud` 계정에는 이 권한이 없어 첫 `replace`가 거부됐다(관찰). project Owner에는 `actAs`가 포함되므로 이 계정은 Owner가 아니라고 본다(거부 사실에서의 추론, 역할은 조회하지 않음). 그래서 `replace`할 때만 이 계정 하나에 대한 `roles/iam.serviceAccountUser`를 부여하고 끝나면 바로 회수한다(3단계). 이후 job 설정을 바꿀 때도 같은 방식으로 부여·회수한다. 수동 실행(job 수준 실행 권한), Scheduler job 생성(Scheduler 호출 계정의 `actAs`), 배포의 image 갱신(배포용 계정의 `actAs`)에는 이 권한이 필요 없다고 본다(권한 구조에 근거한 리드 판단, 실행으로 확인하지 않음). 2026-11-30에 준 권한은 바로 회수했으므로 [IAM 절](#iam리드가-human-승인-아래-부여)의 "전환 끝에 회수"할 목록에 더할 것은 없다(회수는 운영자 보고). 2026-12-04 조회에서 `decision-assistant-catalog`에는 운영자 개인 Google 계정의 binding이 없었고 관리자 계정의 binding이 있어 같은 날 회수했다. 이것이 운영자 보고와 다른지는 당시 쓴 계정에 달려 있어 확인하지 않았다([운영 전환 기록](#운영-전환-기록)).

### 운영 절차(운영자, human 승인 뒤)

아래 변수와 `render`·`schedule` 함수는 위 [render 절](#job-정의-render와-적용운영자), [IAM 절](#iam리드가-human-승인-아래-부여), [Cloud Scheduler 절](#cloud-scheduler운영자-human-승인-뒤)의 것을 쓴다. 이 절에서 더 쓰는 변수는 다음과 같다. Windows Git Bash에서 실행하면 [최초 생성 절의 준비 사항](#최초-생성과-설정-변경운영자)을 먼저 본다. 새 창을 열면 변수와 함수를 다시 지정한다.

```bash
CATALOG_SA=decision-assistant-catalog@decision-assistant-prod.iam.gserviceaccount.com
CATALOG_JOB=decision-assistant-catalog-refresh
```

1. 실행 계정을 정한다. Firecrawl 대시보드에서 결제 수단을 확인하고, 등록돼 있으면 [신뢰 경계](#카탈로그-갱신-job의-신뢰-경계)대로 전용 계정을 쓴다. 계정 생성과 권한은 따로 human 승인을 받는다. 2026-11-30에는 결제 수단이 등록돼 있어 전용 계정을 만들었다.

   ```bash
   gcloud iam service-accounts create decision-assistant-catalog --project "$PROJECT"
   for s in db-password auth0-client-secret; do
     gcloud secrets add-iam-policy-binding "$s" --project "$PROJECT" \
       --member "serviceAccount:$CATALOG_SA" --role roles/secretmanager.secretAccessor
   done
   # 배포 workflow의 job image 갱신용. 이 계정 하나에 대해서만 준다(project 수준 아님).
   gcloud iam service-accounts add-iam-policy-binding "$CATALOG_SA" --project "$PROJECT" \
     --member "serviceAccount:$DEPLOYER" --role roles/iam.serviceAccountUser
   EXEC_SA="$CATALOG_SA"
   ```

   결제 수단이 없으면 계정을 만들지 않고 `EXEC_SA="$RUNTIME"`으로 둔다. runtime 계정은 이미 `db-password`·`auth0-client-secret`을 읽고, 배포용 계정도 이미 그 계정에 대한 `roles/iam.serviceAccountUser`가 있다.

2. Secret을 준비하고 실행 계정(`$EXEC_SA`)에 `firecrawl-api-key` 읽기를 준다. 먼저 version이 있는지 본다. 있으면 secret을 새로 만들지 않는다. 만들 때 키는 화면에 표시하지 않고 표준 입력으로만 넣는다.

   ```bash
   gcloud secrets versions list firecrawl-api-key --project "$PROJECT" --format 'value(name,state)'
   # secret이 없을 때만 실행한다.
   gcloud secrets create firecrawl-api-key --project "$PROJECT" --replication-policy automatic
   read -rs FIRECRAWL_KEY; printf '%s' "$FIRECRAWL_KEY" | gcloud secrets versions add firecrawl-api-key --project "$PROJECT" --data-file=-; unset FIRECRAWL_KEY

   gcloud secrets add-iam-policy-binding firecrawl-api-key --project "$PROJECT" \
     --member "serviceAccount:$EXEC_SA" --role roles/secretmanager.secretAccessor
   ```

   binding 뒤 실행 계정의 권한을 확인한다. member 이름만으로 거르므로 secret 값과 다른 member는 출력하지 않는다.

   ```bash
   for s in db-password auth0-client-secret firecrawl-api-key; do
     gcloud secrets get-iam-policy "$s" --project "$PROJECT" --format=json \
       | jq -r --arg s "$s" --arg m "serviceAccount:$EXEC_SA" '"\($s): \([.bindings[]? | select(.members[]? == $m) | .role] | join(","))"'
   done
   # 전용 계정일 때: 계정 자체의 정책과 project 수준 역할(출력 없음이 기대값)
   gcloud iam service-accounts get-iam-policy "$CATALOG_SA" --project "$PROJECT" --format=json \
     | jq -r '.bindings[]? | "\(.role) \(.members | join(","))"'
   gcloud projects get-iam-policy "$PROJECT" --format=json \
     | jq -r --arg m "serviceAccount:$CATALOG_SA" '.bindings[] | select(.members[]? == $m) | .role'
   ```

   2026-11-30 결과(관찰):
   - `firecrawl-api-key`는 version 1이 이미 있었고 ENABLED였다. 작업 전 이 secret의 IAM binding은 비어 있었다(runtime 계정 binding도 없음). 그래서 runtime 계정에 주는 binding은 실행하지 않았다.
   - 전용 계정 생성과 binding 뒤 확인: secret 3개 모두 전용 계정에 `roles/secretmanager.secretAccessor`, 계정 정책은 `roles/iam.serviceAccountUser serviceAccount:github-deployer@decision-assistant-prod.iam.gserviceaccount.com` 한 줄, project 수준 역할 없음.

3. render하고 적용한다. 비공개 env 파일이 없으면 [최초 생성 절](#최초-생성과-설정-변경운영자)의 "파일이 없을 때" 명령으로 만든다. 그 파일의 `RUNTIME_SERVICE_ACCOUNT`는 서비스 runtime 계정이므로 **파일을 읽은 뒤** shell에서 실행 계정으로 덮어쓴다. `BACKEND_IMAGE`는 `refresh-catalog` mode가 포함된 backend digest여야 하며, 서비스의 현재 backend digest를 쓰면 서비스와 같은 code가 된다. 이후 배포는 이 job의 image도 그 배포의 backend digest로 바꾼다.

   ```bash
   set -a; . ~/decision-assistant/cloudrun.env; set +a
   export RUNTIME_SERVICE_ACCOUNT="$EXEC_SA"
   gcloud run services describe decision-assistant --project "$PROJECT" --region "$REGION" --format=json \
     | jq -r '(.spec.template.spec.containers[] | "\(.name) \(.image)"), (.status.traffic[] | "traffic \(.revisionName // "LATEST") \(.percent)")'
   export BACKEND_IMAGE="$(gcloud run services describe decision-assistant --project "$PROJECT" --region "$REGION" --format=json \
     | jq -r '.spec.template.spec.containers[] | select(.name == "backend") | .image' | tr -d '\r')"
   echo "$BACKEND_IMAGE"
   ```

   서비스 template의 image는 가장 최근 배포가 만든 revision의 값이다. 후보 smoke가 실패한 배포 뒤에는 traffic이 없는 후보 revision의 image일 수 있으므로(배포 절차 기준 추론), traffic 100% revision이 가장 최근 배포의 revision인지 위 출력으로 확인한다. 다르면 `gcloud run revisions describe <traffic revision> --project "$PROJECT" --region "$REGION" --format=json | jq -r '.spec.containers[] | "\(.name) \(.image)"'`로 그 revision의 backend image를 쓴다.

   render 결과는 저장소 밖 고정 경로에 둔다. 2026-11-30에는 `out="$(mktemp -d)"`로 만든 경로가 단계 사이에 비어 `/catalog-refresh-job.yaml` 경로 오류가 났고(원인은 확인하지 않았다), 고정 경로로 바꿔 진행했다.

   ```bash
   out=~/decision-assistant/render
   mkdir -p "$out"
   render deploy/cloudrun/catalog-refresh-job.template.yaml "$out/catalog-refresh-job.yaml" RUNTIME_SERVICE_ACCOUNT BACKEND_IMAGE \
     DEV_PROJECT_ID PROD_PROJECT_ID DB_SECRET_VERSION AUTH0_SECRET_VERSION FIRECRAWL_SECRET_VERSION AUTH0_CLIENT_ID \
     AUTH0_ISSUER_URI ALLOWED_EMAILS NEON_HOST DB_USERNAME
   ```

   운영자 계정에 실행 계정의 `actAs`를 임시로 주고, `replace` 뒤 바로 회수한다. 운영자 email은 `gcloud` 설정에서 읽으며 저장소에 적지 않는다. runtime 계정을 실행 계정으로 쓰고 운영자에게 이미 그 계정의 `actAs`가 있으면 부여·회수를 하지 않는다. 회수 명령은 원래 있던 binding도 지운다.

   ```bash
   OPERATOR="$(gcloud config get-value account | tr -d '\r')"
   gcloud iam service-accounts add-iam-policy-binding "$EXEC_SA" --project "$PROJECT" \
     --member "user:$OPERATOR" --role roles/iam.serviceAccountUser
   gcloud run jobs replace "$out/catalog-refresh-job.yaml" --project "$PROJECT" --region "$REGION"
   gcloud iam service-accounts remove-iam-policy-binding "$EXEC_SA" --project "$PROJECT" \
     --member "user:$OPERATOR" --role roles/iam.serviceAccountUser
   rm -r "$out"
   ```

   적용 결과를 확인한다. 기대값은 실행 계정, 위 `BACKEND_IMAGE`, template의 env 수 23이다.

   ```bash
   gcloud run jobs describe "$CATALOG_JOB" --project "$PROJECT" --region "$REGION" --format=json \
     | jq -r '.spec.template.spec.template.spec | "sa=\(.serviceAccountName) image=\(.containers[0].image) env=\(.containers[0].env | length)"'
   ```

   2026-11-30 결과:
   - 서비스 확인(관찰): backend image `asia-southeast1-docker.pkg.dev/decision-assistant-prod/decision-assistant/backend@sha256:664b73f1be871e6797f383d3c4639c722f3fe25a5da9b7b6e8d79bd6eab93b06`(`v0.2.5`, PR #131 merge commit `860f019`에서 배포), traffic `decision-assistant-00015-nok` 100%.
   - 첫 `replace`는 거부됐다(관찰): `Permission 'iam.serviceaccounts.actAs' denied on service account decision-assistant-catalog@decision-assistant-prod.iam.gserviceaccount.com`. human 승인으로 위 임시 부여 뒤 `replace`가 성공했다. 임시 권한의 회수와 회수 확인은 운영자 보고다. 2026-12-04 조회 결과는 [운영 전환 기록](#운영-전환-기록)에 있다.
   - 적용 결과(관찰): `sa=decision-assistant-catalog@decision-assistant-prod.iam.gserviceaccount.com`, image는 위 digest, env 23개.

4. job 수준 IAM을 준다. 배포용 계정 권한이 없으면 workflow는 이 job 갱신을 "건너뜀"으로 기록한다.

   ```bash
   gcloud run jobs add-iam-policy-binding "$CATALOG_JOB" --project "$PROJECT" --region "$REGION" \
     --member "serviceAccount:$DEPLOYER" --role roles/run.developer
   gcloud run jobs add-iam-policy-binding "$CATALOG_JOB" --project "$PROJECT" --region "$REGION" \
     --member "serviceAccount:$INVOKER" --role roles/run.invoker
   ```

   2026-11-30: 배포용 계정 `roles/run.developer`, Scheduler 호출 계정 `roles/run.invoker`를 부여했다(운영자 보고).

5. 첫 실행을 수동으로 하고 확인한다. 이 실행부터 Firecrawl 크레딧을 쓴다(활성 제품 수만큼).

   ```bash
   gcloud run jobs execute "$CATALOG_JOB" --project "$PROJECT" --region "$REGION" --wait
   gcloud run jobs executions list --job "$CATALOG_JOB" --project "$PROJECT" --region "$REGION" --limit 5
   # 결과·요약 줄과 가격 거절 단계 로그. 문자열 검색이라 payload 형식(textPayload·jsonPayload)을 가리지 않는다.
   CATALOG_LOG_KEYS='"catalog_refresh" OR "catalog_spec_refresh" OR "catalog_price_change" OR "anker_price_check" OR "sennheiser_price_check" OR "marshall_visible_price_check" OR "marshall_offer_check" OR "samsung_buds4_price_check" OR "jbl_tunebeam2_price_check" OR "sony_c710n_price_check" OR "sony_c710n_option_list"'
   gcloud logging read "resource.type=\"cloud_run_job\" AND resource.labels.job_name=\"$CATALOG_JOB\" AND ($CATALOG_LOG_KEYS)" \
     --project "$PROJECT" --freshness 1d --limit 200 --format json | jq -r 'sort_by(.timestamp) | .[] | "\(.timestamp) \(.textPayload // .jsonPayload.message // "")"'
   ```

   - 지난 실행을 볼 때는 `--freshness` 대신 execution의 시작·종료 시각(UTC, `executions list`)을 timestamp 조건으로 둔다. `gcloud logging read --help`(Google Cloud SDK 570.0.0)는 `--freshness`(기본 `1d`)가 내림차순 정렬이고 timestamp 조건이 없는 filter에서만 동작한다고 설명하므로, 시각 조건을 두면 1일 기본값에 잘리지 않는다(help 설명 기준이며 실제 조회로는 확인하지 않았다). 예: 2026-11-30 첫 수동 실행.

     ```bash
     FROM=2026-11-30T13:08:00Z; TO=2026-11-30T13:13:00Z
     gcloud logging read "resource.type=\"cloud_run_job\" AND resource.labels.job_name=\"$CATALOG_JOB\" AND timestamp>=\"$FROM\" AND timestamp<=\"$TO\" AND ($CATALOG_LOG_KEYS)" \
       --project "$PROJECT" --limit 200 --format json | jq -r 'sort_by(.timestamp) | .[] | "\(.timestamp) \(.textPayload // .jsonPayload.message // "")"'
     ```
   - 제품은 순차 처리하므로, 거절 단계 로그(`*_price_check` 등)는 같은 제품의 `catalog_refresh … outcome=` 줄 앞에 나온다. 단계 로그의 의미와 한계는 [가격 검증 실패의 거절 단계 진단](../../docs/troubleshooting/catalog-price-rejection-stages.md)을 따른다. 단계 줄이 없으면 원인을 추정하기 전에 조회 기간·`--limit`·payload 형식부터 확인한다. 이 project의 Cloud Logging 보존 기간은 확인하지 않았다.
   - `catalog_refresh_run`의 `outcome`과 숫자를 본다. `price_attempted`가 활성 제품 수와 같고 `monthly_calls`가 그만큼 늘었는지 확인한다. 제품별 `catalog_refresh … outcome=`의 실패 코드는 [카탈로그 운영](../../docs/catalog-operations.md)의 원인 진단 대상이다(ADR 0026 결정 3).
   - 최종 결과의 기준은 DB의 `catalog_observations`다. Firecrawl 대시보드의 사용량이 시도 수와 맞는지도 본다.
   - 실패한 task는 한 번 재시도된다. 재시도로 성공하면 execution은 성공으로 보이므로 task 시도 수를 함께 본다.

   2026-11-30 첫 수동 실행(관찰):
   - execution `decision-assistant-catalog-refresh-7jdt4`, 13:08:04 UTC 생성, 13:12:33 종료(약 4분), task 1/1, `Container called exit(0)`, 재시도 없음.
   - 요약: `product_event=catalog_refresh_run outcome=success price_outcome=success price_attempted=23 price_verified=20 price_failed=3 spec_workers=24 spec_failed=0 monthly_calls=23 monthly_limit=500`. `price_attempted=23`은 배포 commit `860f019`의 manifest 활성 제품 수 23과 같다(저장소 기준 대조).
   - 가격 실패 3건은 모두 `PRICE_CONTEXT_MISSING`이다: `marshall-motif-ii-anc`, `anker-liberty5-pro-d1203`, `sennheiser-momentum-tw5`. 당시 위 조회식에는 단계 로그 키워드가 없었다(2026-12-02 보완). 2026-12-02에 위 timestamp 조건 조회로 단계 로그를 읽었다. Marshall은 `PURCHASE_AREA`(`regularMatches`·`purchaseAreas`는 2026-11-29 개발 실행과 같음), 앤커 154와 젠하이저는 `CANONICAL`이었다. 11-29 개발 DB 기록의 앤커 `priceValidUntil` 기간 경계와는 다른 단계다. 진단은 [가격 검증 실패의 거절 단계 진단](../../docs/troubleshooting/catalog-price-rejection-stages.md#운영-job-단계-로그2026-11-30-2026-12-02)에 있다.
   - `catalog_price_change` 줄은 없었다. 운영 DB의 첫 관측이라 비교할 이전 가격이 없었기 때문으로 본다(추정).
   - 사양: 제품별 `catalog_spec_refresh` 줄은 활성 제품 22개의 34개 항목이 모두 `outcome=VERIFIED`였고 `UNVERIFIED`·`SOURCE_UNAVAILABLE` 줄은 없었다(관찰, 같은 조회의 결과가 `--limit 100`보다 적어 잘리지 않음). 나머지 worker 2개(`marshall-minor-iv-black`, `qcy-ht10-hires`)는 비활성 제품 대상이라 조회하지 않는다(코드 기준). `spec_failed=0`은 worker 밖으로 나온 예외 수일 뿐이므로 사양 결과는 제품별 줄로 판단한다.
   - Firecrawl 대시보드의 사용량 증가분은 아직 확인하지 않았다.

6. Scheduler job을 만든다. 무료 3개 중 마지막 하나를 쓴다.

   ```bash
   schedule "$CATALOG_JOB" '45 */6 * * *'
   gcloud scheduler jobs describe "$CATALOG_JOB" --project "$PROJECT" --location "$REGION" \
     --format 'value(state,schedule,timeZone)'
   ```

   2026-11-30: Scheduler job `decision-assistant-catalog-refresh`를 `45 */6 * * *`, `Etc/UTC`, 위 `schedule` 함수와 같은 HTTP target으로 만들었다(운영자 보고). 이로써 결제 계정당 무료 3개를 모두 쓴다. 수동 실행 직후라 강제 실행(`scheduler jobs run`)은 하지 않았다.

   예약 실행 결과(2026-12-03 관찰, `executions list`와 위 조회식):
   - 2026-11-30 18:45 UTC부터 6시간마다 execution이 만들어졌고, 생성 주체(`run.googleapis.com/creator`)는 Scheduler 호출 계정이었다. 12-03 06:45 UTC까지 11번 모두 task 성공이었다.
   - 11-30 18:45부터 12-02 12:45까지 8번은 `price_attempted=0`이었다. 수동 실행에서 시도한 제품의 다음 시도 기한(48시간 뒤)이 오지 않았기 때문이다. `monthly_calls`는 12-01 00:45 실행부터 0으로 표시됐다(월 단위 집계, UTC).
   - 2026-12-02 18:45 실행(`55nc7`, 약 4분)은 `price_attempted=23 price_verified=15 price_failed=8 spec_failed=0 monthly_calls=23`이었다. 실패 8건은 모두 `PRICE_CONTEXT_MISSING`이다: 앤커 5개(`DISPLAYED_REGULAR_PRICE`, #151), 젠하이저(`CANONICAL`), Marshall MOTIF II(`PURCHASE_AREA`), 삼성 버즈4(`PROMOTION_HORIZON`). 진단은 [가격 검증 실패의 거절 단계 진단](../../docs/troubleshooting/catalog-price-rejection-stages.md#운영-job-단계-로그2026-11-30-2026-12-02)에 있다.

7. 운영 job이 예약 실행되기 시작하면 개발 DB의 정기 가격 갱신을 멈춘다. 개발과 운영이 같은 Firecrawl 계정을 쓰기 때문이다(ADR 0026 결정 2). 개발 환경은 운영자 PC의 `npm run dev`에서 실행된다.
   - `npm run dev`를 실행하는 checkout의 `backend/.env`에 `DECISION_ASSISTANT_CATALOG_REFRESH_ENABLED=false`를 둔다. 사양 갱신도 운영 job이 수행하므로 `DECISION_ASSISTANT_CATALOG_SPEC_REFRESH_ENABLED=false`를 권장한다. 같은 제조사 페이지에 대한 중복 요청을 피하기 위해서다.
   - 실행 중인 `npm run dev`를 종료하고 다시 시작해야 반영된다. 실행 환경변수가 `backend/.env`보다 우선하므로([Development workflow](../../docs/development.md#로컬-설정과-developer-identity)) shell에 같은 이름의 값이 있으면 그것도 지운다.
   - 진단용 단발 실행은 사용량 원장(ADR 0026 미결 결정 7)에 기록한다.
   - 2026-11-30: 운영자 PC의 `backend/.env`에서 `DECISION_ASSISTANT_CATALOG_REFRESH_ENABLED`와 `DECISION_ASSISTANT_CATALOG_SPEC_REFRESH_ENABLED`를 `false`로 바꿨고, 그 시점에 실행 중인 `npm run dev`는 없었다(운영자 보고).
   - 개발 PC에서 갱신해 운영 DB에 반영하는 방식은 이 절차에 포함하지 않는다. PC가 꺼져 있으면 갱신이 멈춰 가격이 72시간 뒤 만료되고, 개발 PC에 운영 DB 쓰기 자격 증명을 두게 된다. ADR 0026은 같은 자격 증명 경계 문제로 GitHub Actions의 운영 DB 직접 갱신을 채택하지 않았으므로, 이 방식으로 바꾸려면 ADR 0026을 먼저 바꿔야 한다(2026-11-30 리드 검토. human의 최종 결정은 기록되지 않았다).

### 중단과 되돌리기

- 일시 중단: `gcloud scheduler jobs pause decision-assistant-catalog-refresh --project "$PROJECT" --location "$REGION"`(다시 켤 때는 `resume`). 실행 중인 execution은 `gcloud run jobs executions cancel`로 멈춘다. 중단된 제품은 예약 1회를 소비하고 48시간 뒤 다시 시도된다.
- 가격만 끄기: template의 `DECISION_ASSISTANT_CATALOG_REFRESH_ENABLED`를 `false`로 render해 `jobs replace`한다(운영자 계정의 임시 `actAs` 부여·회수 포함, 3단계). 사양 확인만 끄려면 `DECISION_ASSISTANT_CATALOG_SPEC_REFRESH_ENABLED`를 같은 방식으로 바꾼다.
- 가격은 72시간 뒤 자연 만료되어 확인 필요로 표시되고 DB 이력은 지우지 않는다([카탈로그 운영](../../docs/catalog-operations.md#성능과-장애-대응)).
- 완전히 되돌리려면 Scheduler job과 Cloud Run Job을 삭제한다. 전용 계정을 더 쓰지 않으면 그 계정의 secret 3개 accessor와 배포용 계정의 `actAs`를 회수하고 계정을 삭제한다(runtime 계정을 썼다면 그 계정의 `firecrawl-api-key` accessor를 회수한다). 배포 workflow는 job이 없으면 "건너뜀(job 없음)"으로 기록하고 계속한다.

## 확인한 항목과 미검증 항목

확인함:

- 리드가 2026-11-28 위 template과 같은 구조로 배포: `/login` 200, 미인증 `/api/v1/me` 401, Flyway 30 적용, backend 기동 약 25초, Cloud Run 서비스 계정 ADC로 기존 Secret bootstrap 동작. 운영자가 로그인·결정 생성·목록·비교·로그아웃·재로그인을 확인했다(PR #103 수정 포함 revision `decision-assistant-00002-dq6`).
- 로컬(Windows, Docker 29): 두 image build, frontend image의 rewrite 대상이 `http://localhost:8080`, 로컬 registry push 뒤 `RepoDigests`에서 registry digest 추출(registry의 `Docker-Content-Digest`와 일치), template YAML parse와 render, backend env 이름·고정값의 `deploy/compose.yaml` 대조, `smoke.sh`의 공개 주소 통과와 실패·입력 거부 동작, `notes.mjs`의 version 결정과 `v0.2.0` 이후 실제 Git 기록으로 만든 릴리스 노트.
- `production` environment 구성(2026-11-28 첫 실행 전 리드가 GitHub API로 조회): required reviewer는 저장소 소유자 1명, 배포 branch 정책은 `main`. branch 제한이 다른 branch의 실행을 실제로 막는지는 확인하지 않았다(첫 실행은 `main`에서 시작됐다).
- [첫 실행](https://github.com/lawliet62/Decision-Assistant/actions/runs/46130545418)(2026-11-28, `main` `805986c`, human이 `workflow_dispatch`로 시작): 실행의 승인 기록에 저장소 소유자의 `production` 승인이 있고 `deploy` job은 그 뒤에 시작됐다. WIF 인증(environment 조건 포함), Artifact Registry push, registry digest 확보까지 통과했다. 서비스 수준 `roles/run.developer`로 `services describe`(배포 전 revision 조회)와 `update-traffic --remove-tags`(정리 단계)가 허용됐다. `gcloud run services update`는 인자 해석에서 거부돼 revision을 만들지 못했고 `release` job은 건너뛰어 tag·Release가 생기지 않았다([사례](../../docs/troubleshooting/gcloud-run-container-flag-order.md)). 정리 단계의 출력은 traffic `100% LATEST (currently decision-assistant-00002-dq6)`였다. 그 시점 서비스의 traffic 대상은 특정 revision이 아니라 LATEST였다.
- [두 번째 실행](https://github.com/lawliet62/Decision-Assistant/actions/runs/46134019406)(2026-11-28, `main` `6ebd2fd`, human이 시작·승인)이 모든 단계를 통과해 `v0.2.1`을 배포했다.
  - `services update`가 traffic 0%의 revision `decision-assistant-00003-yan`을 만들었다. 첫 실행 시점에 traffic 대상은 LATEST였고, 이 실행에서 `--no-traffic`은 기존 traffic을 `decision-assistant-00002-dq6`에 둔 채 새 revision을 만들었다.
  - 후보 tag 주소는 `https://candidate---decision-assistant-<hash>-as.a.run.app` 형식이었고 smoke가 1회 만에 통과했다.
  - `update-traffic --to-revisions` 뒤 traffic은 새 revision 100%였고 공개 주소 smoke가 통과했다. 후보 tag는 제거됐다. 서비스 수준 `roles/run.developer`로 revision 생성과 traffic 전환이 모두 허용됐다.
  - `release` job이 tag `v0.2.1`(배포 commit)과 GitHub Release를 만들었고 릴리스 노트가 게시됐다.
  - 배포 뒤 리드가 두 revision을 조회해 비교했다. spec에서 다른 값은 두 container의 image뿐이고 env 개수(backend 21, frontend 0), startup probe, `container-dependencies`, 최대 인스턴스 수, 서비스 계정이 같았다. `--container ... --image`만 지정한 update는 나머지 설정을 바꾸지 않았다.
  - 배포 뒤 서비스의 traffic 대상은 LATEST가 아니라 `decision-assistant-00003-yan`으로 고정돼 있다.
  - 배포 뒤 운영자가 새 revision을 로그인한 상태로 사용했다. 요청 log에는 결정 생성(201), 초안 저장과 추천 후보 변경(200), 페이지·API 조회(200)가 남았고 error 수준 container log는 없었다. 운영자는 이어서 예산 없이 만든 결정에서 비교 단계로 이동할 때 Next.js 기본 오류 화면이 나왔다고 보고했다. 원인 분석과 수정은 별도 PR에서 다룬다.
- Cloud Run Job 자산(2026-11-28, 에이전트가 로컬과 인자 해석으로 확인. 이 확인 시점에는 실제 GCP 리소스를 만들지 않았다. 실제 구성의 확인은 아래 항목):
  - 로컬(Windows, Docker 29): backup image build, 실행 사용자 uid 10001. TLS를 켠 `postgres:17-alpine` container와 가짜 metadata·Storage server(Node)를 외부 연결이 없는 Docker network에 두고 실행했을 때 exit 0과 `backup_completed object=gs://test-bucket/backups/neon/<시각>.dump bytes=7309`. 가짜 server가 받은 요청은 `POST /upload/storage/v1/b/test-bucket/o?uploadType=media&ifGenerationMatch=0&name=backups%2Fneon%2F<시각>.dump`, `Authorization: Bearer <token>`, 본문 7309 byte였다. 받은 본문을 `pg_restore --exit-on-error --no-owner`로 새 database에 복원해 두 table의 행 수(120, 345)와 내용 hash가 원본과 같았다.
  - 실패 경로(모두 exit 1, upload 전 단계는 upload 요청 없음): 틀린 비밀번호(`reason=pg_dump`), Storage 412·403·500(`reason=upload_status status=<code>`), 응답 크기 불일치(`reason=size_mismatch`), 빈 dump(`reason=empty_dump`), archive가 아닌 dump(`reason=unreadable_archive`), `PGSSLMODE=disable`, 시험 flag 없는 주소 변경, 비밀번호 env 없음, metadata server 접속 불가.
  - gcloud 570.0.0(클라우드 작업 공간, API 접속 차단 환경)에서 가짜 값으로 render한 두 job 정의가 `gcloud run jobs replace`의 YAML·schema 해석을 통과해 API 호출 단계까지 갔다. 모르는 field를 넣으면 `Failed to parse value(s) in protobuf [Job]`로 거부되는 것도 확인했다. workflow의 `jobs describe --format=value(metadata.name)`, `jobs describe --format=json`, `jobs update --quiet --image <digest>`와 이 절의 `scheduler jobs create http`, `run jobs add-iam-policy-binding`, `run jobs execute --wait`, `run jobs executions list`, `scheduler jobs run`, `storage buckets add-iam-policy-binding`도 같은 방식으로 인자 해석을 통과했다.
  - `update-job-images.sh`를 가짜 `gcloud`로 실행: 정상 갱신, job 없음(`Cannot find job`), 권한 거부, 갱신 거부, 갱신 뒤 image 불일치를 각각 "갱신함"·"건너뜀(job 없음)"·"건너뜀(job 조회 실패...)"·"실패(...)"로 기록하고 항상 exit 0. describe의 env 값은 출력하지 않았다.
  - Git Bash에서 이 절의 `render` 함수(빈 값·남은 placeholder 메시지 포함)와 `restore-counts.sql`의 비교(같으면 "차이 없음", 행을 지우면 차이 감지)를 가짜 값과 로컬 DB로 실행했다.
- 세션 데이터 제외(2026-11-28, 에이전트가 로컬에서 확인. Windows, Docker 29): 외부 연결이 없는 Docker network에 TLS를 켠 `postgres:17-alpine`과 가짜 metadata·Storage server를 두고, V3 migration과 같은 모양의 세션 두 table과 일반 table에 행을 넣은 뒤 새로 build한 backup image를 그대로 실행했다. exit 0, `backup_completed`. 받은 dump의 `pg_restore --list`에는 네 table 정의가 모두 있고 `TABLE DATA`는 세션이 아닌 두 table에만 있었다. `pg_restore --exit-on-error --no-owner --no-acl`로 새 database에 복원한 결과 `spring_session` 3 → 0, `spring_session_attributes` 6 → 0, `decisions` 5 → 5(내용 hash 같음), `flyway_schema_history` 1 → 1이었고 세션 table의 index 5개(PK index 2개 포함)와 제약 3개(PK 2개, FK 1개)가 남았다. 위 3단계 비교 명령의 `grep`·`diff` 부분은 클라우드 작업 공간의 bash에서 이 행 수 출력을 넣어 "세션 table 외 차이 없음"과 두 세션 table 0행을 내고, 일반 table 행 수를 바꾸면 차이를 내는 것을 확인했다.
- Cloud Run Job·Scheduler 실제 구성(2026-11-28-29, 리드가 human 승인 아래 만들고 실행):
  - 생성: 두 job을 template에서 현재 서비스의 값으로 render해 `jobs replace`로 만들었다. 실행 계정과 secret version, IAM은 위 [리소스 목록](#구성)과 [IAM 절](#iam리드가-human-승인-아래-부여)에 있다.
  - backup 수동 실행(`jobs execute --wait`, 2026-11-28): 약 16초에 성공, `backup_completed object=gs://<bucket>/backups/neon/20261128T124438Z.dump bytes=92682`(bucket 이름은 이 문서에 적지 않는다). runtime 계정의 bucket 권한으로 `ifGenerationMatch=0` 생성 전용 upload가 허용됐고 응답 크기 확인(`size_mismatch` 없음)을 통과했다. `postgres:17-alpine`의 `pg_dump`가 Neon에 TLS로 접속했다.
  - purge 수동 실행(`jobs execute --wait`, 2026-11-28): 성공. 실제 `oidc` profile과 `gcp` secrets mode로 28.6초에 기동했고 `product_event=decision_purge_run outcome=success purged=0 remaining=0`을 남겼다. Tomcat·Flyway log 줄은 없었다. 지금 env 구성으로 일회 실행 mode가 기동·종료된다.
  - Scheduler 강제 실행(`scheduler jobs run`, 2026-11-28 12:48 UTC 무렵): job마다 execution이 두 개 생겼고 모두 성공했다(위 [Cloud Scheduler 절](#cloud-scheduler운영자-human-승인-뒤)). Scheduler 호출 계정의 job 수준 `roles/run.invoker`로 `asia-southeast1` Scheduler의 `:run` 호출(overrides 없음)이 HTTP 200으로 허용됐다.
  - 복원 시험(2026-11-28): `20261128T124826Z.dump`를 운영자 PC의 일회용 container에 복원했다. `--no-owner`만으로는 Neon role의 default privileges 문장에서 실패했고 `--no-acl`을 더해 성공했으며, `public` table 29개의 행 수와 Flyway 버전 30이 운영 DB와 같았다([복원 시험 절](#복원-시험운영자-neon)).
  - `v0.2.3` 배포(2026-11-28 14:48, revision `decision-assistant-00009-wit`): workflow의 job image 갱신이 처음으로 두 job 모두 "갱신함"이었고, 두 job의 image가 릴리스의 digest와 같았다. 배포용 계정의 job 수준 권한과 runner의 backup image build·push가 동작했다.
  - 세션 저장과 백업 제외(2026-11-28, `v0.2.3` 뒤): human이 로그인한 뒤 `spring_session`에 1행(principal 설정, `max_inactive_interval` 604800, attribute `SPRING_SECURITY_CONTEXT`)이 있었다. 새 image로 수동 실행한 backup의 `20261128T145311Z.dump`(92,039 byte)는 `pg_restore --list`에 두 세션 table의 TABLE·CONSTRAINT·INDEX·FK 항목이 있고 그 table의 TABLE DATA는 없었다(TABLE DATA 27개, table 29개). 실제 운영 DB의 세션 행이 백업에서 빠진다.
  - 첫 예약 실행(2026-11-29): backup은 execution 하나(`qvtr7`, 03:00:09 시작, Scheduler 시도 HTTP 200)로 `backups/neon/20261129T030029Z.dump`(92,039 byte)를 만들었다. purge는 execution 하나(`v8v2x`, 03:05:09 시작)가 두 번째 task 시도에서 성공했다. 첫 시도는 기동 중 DB 연결이 닫혀 실패했고 `maxRetries: 1`의 재시도가 흡수했다([사례](../../docs/troubleshooting/cloud-run-purge-neon-autosuspend.md)). 같은 날 purge 시각을 03:15로 옮겼다.
- attestation 비활성화(2026-11-29, 에이전트가 로컬에서 확인. Windows, Docker 29.9.3, containerd image store): backup image를 같은 build 인자로 build해 로컬 registry에 push했다. 플래그 없이는 tag가 OCI image index(image manifest와 `attestation-manifest` 하나)였고, `--provenance=false --sbom=false`로는 OCI image manifest 하나였다. 후자에서 workflow와 같은 `RepoDigests` 추출(Git Bash. Windows 출력의 줄 끝 `\r`만 더 지웠다)이 registry의 `Docker-Content-Digest`와 같은 digest를 돌려줬다. 배경: 이전 build의 tag는 image index·image manifest·약 1.5KB attestation manifest로, 릴리스 하나가 version 3개였다(Artifact Registry에서 관찰). 저장소의 cleanup policy(7일 지난 version 삭제, 최근 6개 version 유지. 2026-11-28 관찰, 2026-11-29 활성 상태 재확인)에서 7일 안의 version은 모두 남고, 7일이 지난 version은 최근 6개(이전 형식에서는 릴리스 2개)만 남는다. 이 경계에서 index와 하위 manifest가 갈라지는지, Artifact Registry가 index에 연결된 manifest 삭제를 막는지는 확인하지 않았다(추정 위험). 형식을 바꾼 뒤에는 6개가 릴리스 6개를 뜻하므로, 보존 개수는 저장량(2026-11-29 관찰 1.41GB, 무료 범위 0.5GB)을 다시 잰 뒤 정한다. `v0.2.4` 배포(2026-11-29, revision `decision-assistant-00012-xuj`)에서 runner가 push한 세 image의 tag는 각각 image manifest 하나(`application/vnd.docker.distribution.manifest.v2+json`)였고(Artifact Registry 관찰), 보존 개수는 2로 정했다(아래 미검증 항목의 Artifact Registry 사용량).

- 카탈로그 갱신 job 실제 구성(2026-11-30, human 운영자가 human 승인 아래 만들고 실행. "관찰"과 "운영자 보고"의 구분은 [카탈로그 갱신 job 절](#카탈로그-갱신-job)과 같다):
  - 생성: render한 template이 실제 `gcloud run jobs replace`를 통과해 job이 만들어졌다. 실행 계정은 전용 계정, image는 서비스의 backend digest, env 23개였다(관찰).
  - job 정의를 `replace`하는 사람에게 실행 계정의 `actAs`가 필요하다(관찰: 권한이 없는 운영자 계정의 `replace` 거부). 이 문서에 "Cloud Run이 job 갱신에 `actAs`를 요구한다는 일반 동작에 근거한 추정, 미확인"으로 적었던 내용 중 job 생성(`replace`) 시점은 확인됐다. 배포용 계정의 `jobs update --image`는 아래 미검증 항목이다.
  - 첫 수동 실행: 약 4분에 `exit(0)`로 끝나 `timeoutSeconds: 3600` 안에 들었고 재시도가 없었다. 전용 계정으로 secret 3개를 읽어 기동했고, Cloud Run에서 공식 사양 페이지를 직접 조회한 활성 제품 22개의 사양 34개 항목이 모두 VERIFIED였다(제품별 로그. 비활성 제품 대상 worker 2개는 조회하지 않음). 가격은 23개 시도 중 20개 VERIFIED였다(관찰).
  - job 수준 IAM과 Scheduler job 생성(운영자 보고).
- purge 시각 변경(03:15) 뒤의 예약 실행 관찰(2026-11-30 - 2026-12-03, 리드 관찰):
  - purge는 하루 한 번 실행됐고 매일 첫 task 시도에 성공했다(failed 0, retried 0. execution `smlj7` 11-30, `bxrbl` 12-01, `b52gw` 12-02, `xjr44` 12-03). 11-30 로그는 `outcome=success purged=0 remaining=0`이었다.
  - backup도 하루 한 번 성공했다(`6gxgn` 11-30 `20261130T030023Z.dump` 93,264 byte, `p2ck7`, `9cd94`, `wrxh8`).
  - Neon 작업 기록에서 compute는 backup 때 03:00에 시작해 03:05:30에 일시중지됐고, purge 때 03:15:3x에 다시 시작해 03:20-03:21에 일시중지됐다. purge 실행 중 일시중지는 없었다. 시각 변경이 2026-11-29 실패 조건(backup이 깨운 compute의 일시중지와 purge 기동의 겹침)을 피했다고 본다(추론, 4일 관찰).

미검증:

- 카탈로그 갱신 job에서 아직 확인하지 않은 것(2026-11-30 기준, 2026-12-04 갱신):
  - 배포용 계정의 `gcloud run jobs update --image`가 이 job(전용 실행 계정)에서 허용되는지. 다음 배포 릴리스 노트의 job별 결과가 "갱신함(decision-assistant-catalog-refresh)"인지로 확인한다.
  - 가격 실패의 원인 중 젠하이저 canonical 거절, 삼성 `PROMOTION_HORIZON`의 세부 조건, 앤커 154의 11-30 canonical 거절. 단계는 2026-12-02와 12-03에 조회했다(6단계의 예약 실행 결과). 첫 예약 실행과 Scheduler 호출 계정의 `:run` 호출은 확인됐다.
  - Firecrawl 대시보드 사용량이 시도 수(23)만큼 늘었는지, Firecrawl 무료 플랜의 운영 사용 조건.
  - 개발 정기 갱신 중지(7단계). 운영자 보고만 있고 조회 결과는 보지 않았다. 운영자 임시 권한은 2026-12-04 조회와 회수로 정리했다([운영 전환 기록](#운영-전환-기록)). 2026-11-28·11-30 임시 권한을 받은 계정이 관리자 계정과 개인 계정 중 무엇이었는지는 미확인이다.
  - 운영자 계정의 `actAs`가 수동 실행·Scheduler job 생성·배포 image 갱신에는 필요 없다는 판단(권한 구조 기준).
  - 절차의 `gcloud secrets create`·`versions add`(이번에는 secret이 이미 있어 실행하지 않았다), `scheduler jobs pause`, `run jobs executions cancel`의 인자 해석.
- Cloud Run Job 전반에서 아직 실제로 확인하지 않은 것:
  - Neon compute의 6시간 주기 시작(2026-11-30 18:45 UTC부터 00:45·06:45·12:45·18:45)의 출처. 그 시각 Cloud Run 서비스 요청 로그는 없었다(관찰). 시각과 시작 시점이 카탈로그 갱신 job의 예약(`45 */6 * * *`, 첫 예약 실행 2026-11-30 18:45)과 같아 그 job으로 본다(추론). 2026-12-03에 job execution 생성 시각(예: `567fv` 00:45:04, `7crmx` 06:45:04)과 Neon compute 시작 시각이 분 단위로 같음을 확인했지만, 같은 시각에 다른 접속이 없었는지는 확인하지 않았다.
  - 강제 실행(`scheduler jobs run`)이 execution을 두 개 만든 원인. 예약 실행에서는 하나였다.
  - runtime 계정의 bucket 권한이 `roles/storage.objectCreator` 하나뿐인지. upload 성공으로는 생성이 허용된다는 것만 안다.
  - 없는 job을 job 수준 권한만 가진 배포용 계정이 조회할 때의 오류가 NOT_FOUND인지 권한 거부인지(둘 다 "건너뜀"으로 기록하지만 문구가 다르다). 실제 NOT_FOUND 오류 문구(`Cannot find job`)도 확인하지 않았다.
  - `gcloud run jobs update --image`가 image 외의 job 설정을 바꾸지 않는지(서비스는 두 번째 실행에서 확인했다). `v0.2.3`에서는 image가 digest와 같은 것만 확인했다.
  - `roles/run.invoker`가 overrides 있는 `:run`을 거부하는지, `gcloud run jobs execute --wait`가 실패한 실행에서 0이 아닌 값으로 끝나는지, Scheduler 호출 자체가 실패했을 때의 재시도 동작.
  - 기준 복원 절차(Cloud Shell과 Neon restore branch) 자체. Neon restore branch의 role이 `createdb`를 할 수 있는지 포함. 2026-11-28 시험은 다른 방법이었다.
  - 세션 제외 뒤 dump를 실제로 복원했을 때 세션 table이 0행으로 남는지. 운영 dump는 `pg_restore --list`까지만 확인했다(로컬 시험은 위 항목).
  - purge job의 `DECISION_ASSISTANT_ALLOWED_EMAILS`를 뺄 수 있는지. 비어 있으면 기동이 실패하는 bean이 있어 남겼고, 일회 실행 mode에서 해당 bean이 만들어지지 않으면 뺄 수 있다.
- 비용: job 실행의 vCPU·메모리 사용은 Cloud Run 무료 범위 안으로 예상하지만 측정하지 않았다. backup job(asia-southeast1)에서 bucket(`us-central1`)으로의 지역 간 전송과 Neon의 외부 전송량이 0원으로 유지되는지는 확인하지 않았다.
- workflow의 job 갱신이 "실패"일 때의 실제 기록과 동작. 실제로 기록된 결과는 `v0.2.2`의 "건너뜀(job 조회 실패: job이 없거나 조회 권한이 없음)"(job 생성 전)과 `v0.2.3`의 "갱신함(decision-assistant-purge)"·"갱신함(decision-assistant-backup)"뿐이다(두 Release의 릴리스 노트로 확인).
- 실패 경로의 실제 동작: 후보 smoke 실패 시 traffic 유지, 공개 주소 smoke 실패 시의 안내, rollback 명령. 첫 두 실행은 이 경로를 지나지 않았다.
- 새 revision에서의 로그아웃·재로그인, 계정 간 격리. workflow의 smoke는 `/login`과 미인증 `/api/v1/me`만 본다.
- traffic이 특정 revision에 고정된 상태에서 `services replace`가 traffic을 어떻게 두는지.
- `actionlint` 검사(PC에 없어 YAML parse와 기존 workflow 대조로 대신했다).
- Artifact Registry 사용량. 2026-11-29 human 승인으로 cleanup policy를 "7일 지난 version 삭제 + package별 최근 2개 version 유지"로 바꿨다(이전 6개, 리드가 적용하고 `describe`로 확인). 목적은 smoke 실패로 traffic이 이전 revision에 남을 때 그 image가 지워지지 않게 하는 것이다. 다만 2개는 릴리스가 아니라 package별 최근 version 수이고, workflow는 smoke 전에 image를 push하므로 실패한 실행도 version을 만든다. 따라서 직전 성공 릴리스 뒤 push가 두 번 이상이고 그 version이 7일을 넘기면 traffic 중인 image도 삭제 대상이 된다(문서 기준 추론, 미확인). 7일 안의 version은 개수와 관계없이 모두 남는다. `v0.2.4` 뒤 저장소는 1.60GB였고 그 릴리스로 약 190MB 늘었다(관찰). 정리 뒤 약 0.66GB, 무료 0.5GB 초과분 월 약 25원은 추정이다. 7일 안에 여러 번 배포하면 그 기간에는 모든 version이 남아 저장량이 더 크다. 실제 삭제는 저장소 생성일(2026-11-27)과 7일 조건으로 보아 2026-12-04 무렵부터 시작될 것으로 추정하며, 정리 뒤 저장량은 확인하지 않았다. image가 지워진 revision을 Cloud Run이 다시 기동할 수 있는지도 확인하지 않았다.
