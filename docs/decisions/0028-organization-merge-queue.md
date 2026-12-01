# ADR 0028: Organization 이전과 merge queue, stacked PR 자동화 제거

- Status: Accepted
- Date: 2026-12-02
- Decision: human이 2026-12-02에 저장소를 무료 GitHub Organization으로 옮기고 `main`에 merge queue를 켜기로 했다. 같은 날 stacked PR 자동 restack(StackKeeper)을 완전히 제거하기로 했다. [ADR 0012](0012-stacked-pr-restack.md)를 대체한다.
- 범위: 이 ADR을 담은 PR은 저장소 이전 전에 `main`에 병합한다. 조직 생성, 저장소 이전, GitHub App·ruleset·environment·변수 변경, GCP WIF 갱신은 human이 아래 runbook대로 직접 한다. 소유자 이름(`lawliet62/...`)을 참조하는 파일 갱신과 `update-branch` 규칙 폐지는 이전 뒤 별도 PR로 한다.

## 배경

- `main` ruleset은 required check `validate`에 최신 `main` 동기화(`strict_required_status_checks_policy: true`)를 함께 요구한다. 그래서 PR 하나가 병합될 때마다 열린 나머지 PR이 뒤처지고, agent가 [`gh pr update-branch`](../development.md#commit-and-pull-request)로 갱신한 뒤 CI를 다시 기다리는 일이 반복된다.
- GitHub 문서("Managing a merge queue", 2026-12-02 조회)에 따르면 merge queue는 Organization이 소유한 public 저장소, 또는 GitHub Enterprise Cloud를 쓰는 Organization의 private 저장소에서만 쓸 수 있다. 이 저장소는 개인 계정 소유 public 저장소라 지금은 쓸 수 없다. 같은 문서는 merge queue가 "Require branches to be up to date before merging"과 같은 보장을 제공하면서 PR 작성자에게 branch 갱신과 재검사 대기를 요구하지 않는다고 설명한다.
- StackKeeper(ADR 0012)는 한 번도 활성화되지 않았다. 2026-12-02 리드 세션이 GitHub에서 확인한 결과는 다음과 같다. `RESTACK_ENABLED`가 `true`가 아니어서 최근 실행이 모두 skipped였다. `automation/stack-state` branch가 없고 stack 등록 실행도 없었다. `stack-ready`는 `main`의 필수 검사가 아니다. 또 StackKeeper는 stack 안의 후속 PR만 다루므로, 독립 PR이 뒤처지는 위 문제는 해결하지 못한다.

## 결정

1. 저장소를 무료 GitHub Organization으로 옮기고 `main` ruleset에 merge queue를 요구한다. merge queue가 같은 보장을 제공하므로 최신 `main` 동기화 요구(strict)는 끈다. PR 경유, 승인, code owner, last push approval, `validate` 필수 규칙은 유지한다.
2. CI(`.github/workflows/ci.yml`)는 `merge_group`(`checks_requested`) 이벤트에서도 `validate`를 실행한다. 기존 migration 불변 검사([ADR 0027](0027-claude-code-extensions-and-cloud-sessions.md) 결정 7)도 merge group commit을 `merge_group.base_sha`와 비교한다.
3. StackKeeper를 제거한다. `restack.yml` workflow, `scripts/restack/`, `npm run test:restack`, CI의 `Restack snapshot` step, `AGENTS.md`의 force push 예외를 삭제한다. stacked PR은 계속 쓸 수 있지만, 선행 PR의 squash merge 뒤 후속 PR의 base 변경과 정리는 [수동 절차](../stacked-prs.md)로 한다. 이력 재작성이 필요하면 [Working tree and branch safety](../development.md#working-tree-and-branch-safety)의 human 명시 승인을 받는다.
4. agent는 계속 PR을 merge하거나 merge queue에 넣지 않는다. 병합과 enqueue는 human이 한다.

## 대안

- **App token으로 뒤처진 PR을 자동 `update-branch`하는 workflow**: 저장소를 옮기지 않아도 된다. 그러나 PR마다 CI를 다시 기다리는 직렬 대기는 그대로다. bot push 뒤 last push approval 때문에 승인을 다시 받아야 하는지도 확인하지 않았다. 새 App 권한과 workflow를 유지해야 한다.
- **strict 끄기**: 가장 단순하지만, 최신 `main`과 합친 상태가 검증되지 않은 채 병합될 수 있어 게이트가 약해진다.
- **StackKeeper 유지**: 독립 PR의 뒤처짐 문제를 해결하지 못하고, 쓰지 않는 App 권한·환경·스크립트를 계속 유지해야 한다.

## 영향

- 이 PR이 병합되면 stack 자동 정리 경로가 없어진다. 후속 PR 정리는 사람이 한다. 자동화가 켜진 적이 없으므로 현재 운영에서 사라지는 기능은 없다.
- merge queue를 켜기 전까지는 strict가 그대로라 `update-branch` 규칙이 계속 필요하다. 규칙 폐지는 merge queue 시험이 끝난 뒤 별도 PR로 한다.
- merge queue가 켜지면 병합은 queue에서 최신 `main`과 앞선 queue 항목을 합친 merge group commit으로 `validate`를 통과해야 이뤄진다. queue에 오래 머무르면 CI 실행이 늘어날 수 있다.
- 저장소 이전은 GitHub App 설치, GCP WIF 조건, 로컬 helper 설정, git remote에 영향을 준다. 아래 runbook에서 다룬다.

## human 이전 runbook

표기: **(문서)**는 GitHub 문서로 확인한 내용(2026-12-02 조회), **(미검증)**은 이 저장소에서 확인하지 않은 추정이다.

### a. 순서 조건

이 ADR을 담은 PR이 `main`에 병합된 뒤에만 merge queue를 켠다. CI workflow에 `merge_group` trigger가 없으면 queue에서 `validate`가 보고되지 않아 queue의 어떤 PR도 병합되지 않는다 **(문서)**. merge group 실행은 group commit에 담긴 workflow 정의를 쓸 것으로 보므로 **(미검증)**, trigger가 이미 `main`에 있어야 이후 모든 group에 포함된다.

### b. 이전 전

1. 무료 GitHub Organization을 만든다.
2. private GitHub App은 App을 소유한 계정에만 설치할 수 있다 **(문서)**. 계속 쓰는 App 두 개(에이전트 helper의 bot App, 카탈로그 리뷰 App `CLAUDE_CODE_APP_ID`)의 소유권을 Organization으로 옮긴다(App 설정 → Advanced → Transfer ownership **(문서)**). 이전으로 기존 설치가 제거될 때는 GitHub가 경고를 보여 준다 **(문서)**. 개인 계정의 설치가 사라지면 저장소를 옮겨 Organization에 다시 설치할 때까지 helper와 카탈로그 리뷰의 App token 발급이 실패할 것으로 본다 **(미검증)**. 그래서 App 소유권 이전은 저장소 이전 직전에 하고, Organization 설치는 c의 저장소 이전 직후에 이 저장소 하나만 골라 한다. App ID·Client ID·private key가 소유권 이전 뒤 그대로인지는 **(미검증)**이다. installation ID는 새 설치이므로 바뀔 것으로 본다 **(미검증)**.
3. StackKeeper App은 옮기지 않고 삭제한다. 변수 `STACKKEEPER_CLIENT_ID`·`RESTACK_ENABLED`, secret `STACKKEEPER_PRIVATE_KEY`(environment나 repository 범위 중 실제로 있는 곳), `restack` environment가 있으면 함께 삭제한다. 이 PR이 병합돼 `restack.yml`이 없어진 뒤에 삭제한다.
4. 주의: 이전 직전 1주 동안 clone이 100회를 넘었거나 GitHub Actions 사용이 100회를 넘었거나 저장소에 Marketplace action이 있으면, 기존 `OWNER/REPOSITORY-NAME` 조합이 영구히 retire돼 같은 이름으로 다시 만들 수 없다 **(문서)**. 기존 URL과 `git clone`·`fetch`·`push`는 새 위치로 redirect된다 **(문서)**. 옛 위치에 같은 이름의 저장소를 새로 만들면 redirect가 영구히 사라진다 **(문서)**.

### c. 이전

1. 저장소 Settings → Danger Zone → Transfer에서 새 Organization을 고른다 **(문서)**.
2. secret, webhook, deploy key는 이전 뒤에도 연결이 유지된다 **(문서)**. Actions variable, environment(`production`의 required reviewer와 배포 branch 제한, `claude-code-scheduled` 포함), ruleset이 유지되는지는 **(미검증)**이므로 이전 직후 설정 화면이나 API로 확인한다. 빠진 것이 있으면 다른 작업 전에 원래 값으로 다시 만든다. 특히 `production` environment의 보호 규칙이 없는 상태에서 배포 workflow를 실행하지 않는다([deploy/cloudrun/README.md](../../deploy/cloudrun/README.md) 신뢰 경계 (가)).
3. 이전하면 Organization의 기본 저장소 권한 설정이 적용되고, 원래 소유자는 collaborator로 추가된다 **(문서)**. Organization 수준 Actions 정책(허용 action, `GITHUB_TOKEN` 기본 권한, "Allow GitHub Actions to create and approve pull requests", fork PR 실행 승인)이 저장소의 기존 설정과 같은지도 확인한다 **(미검증)**. Claude Code cloud 세션의 GitHub 프록시가 이전된 저장소에 그대로 접근하는지, 카탈로그 리뷰 예약·수동 실행의 actor가 여전히 `User`로 잡히는지([catalog-claude-review.md](../catalog-claude-review.md)의 근거는 삭제된 restack workflow의 과거 관찰)도 첫 실행에서 확인한다 **(미검증)**.
4. b.2에서 옮긴 App 두 개를 Organization에 설치하면서 저장소는 이 저장소 하나만 고른다.

### d. 이전 직후: GCP WIF

GCP WIF provider 조건의 `repository_owner_id`(현재 `102518515`)와 배포 서비스 계정 binding의 `attribute.workflow_ref`(현재 `lawliet62/Decision-Assistant/.github/workflows/deploy-cloud-run.yml@refs/heads/main`)를 새 Organization 값으로 바꿔야 배포가 다시 된다. 바꾸기 전까지 `deploy-cloud-run`은 인증에서 실패한다. `repository_id`(`1339097882`)는 이전 뒤에도 그대로일 것으로 본다 **(미검증)**. 보안 경계를 바꾸는 작업이므로 human이 직접 한다. 현재 조건은 [deploy/cloudrun/README.md](../../deploy/cloudrun/README.md) 신뢰 경계 (나)에 있다.

### e. 이전 직후: 소유자와 로컬 설정

1. `.github/CODEOWNERS`의 `@lawliet62`는 human이 Organization owner로서 저장소 쓰기 권한을 가지면 그대로 유효하다.
2. 로컬 helper(`C:\Users\dlwld\Tools\github-agent\agent.ps1`, 저장소 밖)의 설치 대상과 저장소 경로 설정을 새 Organization 값으로 바꾸고 `agent.ps1 verify`로 확인한다.
3. 로컬 clone은 redirect에 기대지 않고 `git remote set-url origin <새 URL>`로 바꾼다 **(문서 권고)**.

### f. main ruleset

1. "Require merge queue"를 추가한다. merge method는 squash로 둔다. 기존 `required_linear_history`와 호환된다. 처음에는 build concurrency와 group 크기(merge limits)를 작게 시작한다.
2. merge queue가 같은 보장을 제공하므로 "Require branches to be up to date before merging"(strict)을 끈다.
3. 기존 PR 경유, 승인, code owner review, last push approval, `validate` 필수 규칙은 그대로 둔다.

### g. 시험과 rollback

시험 PR 하나를 queue에 넣어 `merge_group` CI에서 `validate`가 보고되고 병합까지 되는지 확인한다. 실패하면 ruleset에서 merge queue 규칙을 지우고 strict를 다시 켜 원래 상태로 돌린다.

### h. 병합 방법

GitHub 웹의 "Merge when ready"나 `gh pr merge`로 PR을 queue에 넣는다. IntelliJ의 병합 버튼이 merge queue를 지원하는지는 **(미검증)**이다. agent는 계속 merge하거나 enqueue하지 않는다.

### i. 이후 별도 PR

- 소유자 이름 참조 갱신: `AGENTS.md` 인증 절, `scripts/cleanup-merged-worktrees.mjs`의 `REPOSITORY`, `deploy/cloudrun/README.md`의 WIF 문구.
- merge queue 시험 통과 뒤 `update-branch` 규칙 폐지(`AGENTS.md`, [Commit and Pull Request](../development.md#commit-and-pull-request)).

## 이전 결과 (2026-12-02)

human이 runbook b-f를 마쳤다고 보고한 뒤 리드 세션이 확인한 결과다. 저장소·규칙·environment 조회는 helper 설정을 바꾸기 전이라 인증 없는 공개 API로 했다.

- 저장소는 `lawliet62-org/Decision-Assistant`로 옮겨졌다. `repository_id`는 `1339097882` 그대로이고, 새 owner는 Organization(id `363663025`)이다. 기존 URL의 API 요청은 새 위치로 redirect됐다.
- main 규칙은 merge queue(squash, build 최대 5개, group당 1-5개, 최소 group 크기를 채우기 위한 대기 5분, `ALLGREEN`, check 응답 제한 60분)와 strict 해제를 포함하고, PR 경유·승인 1개·stale approval dismiss·last push approval·code owner review·선형 이력·삭제와 force push 금지·`validate` 요구가 그대로 남았다.
- environment `production`(required reviewer와 branch 정책)과 `claude-code-scheduled`(branch 정책)이 남았고 `restack`은 없다. Actions variable과 secret은 공개 API로 볼 수 없어 확인하지 않았다.
- helper 설정의 기존 installation ID는 404를 반환했다. b.2에서 예상한 대로 Organization 설치는 새 installation ID를 쓴다. human이 알려 준 새 ID와 새 저장소 경로로 로컬 helper 설정을 바꾸고 `git remote set-url`을 한 뒤 `agent.ps1 verify`가 통과했다. 접근 가능 저장소는 이 저장소 하나이고 권한(actions·contents·issues·pull_requests·workflows write, checks·metadata read)은 helper가 요구하는 집합과 일치한다. helper는 설치의 `app_id`가 설정의 App ID와 같은지 검사하고 같은 KMS 키 버전으로 서명하므로, App 소유권 이전 뒤에도 App ID와 private key는 그대로다. 카탈로그 리뷰 App의 Organization 설치는 확인하지 않았다.
- CODEOWNERS(runbook e.1)는 공개 API `codeowners/errors`가 빈 배열을 반환해 오류 없이 해석된다.
- GCP WIF 갱신은 human이 했다고 보고했다. 조건 값과 이전 뒤 배포 인증은 확인하지 않았다.
- g의 시험은 i의 소유자 이름 갱신 PR을 queue로 병합해 확인한다. `update-branch` 규칙 폐지는 시험이 통과한 뒤 별도 PR로 한다. 시험이 실패해 strict로 되돌리면 이 규칙이 다시 필요하기 때문이다.
- queue 한도(build·group 최대 5개, 최소 group 크기 대기 5분, check 응답 제한 60분)는 human에 따르면 GitHub 기본값이다. f.1은 작게 시작하라고 했지만, human이 이 값을 의도적으로 유지하기로 했다. 같은 날 조회한 최근 CI 성공 10회는 6.5-8.5분 걸려 응답 제한 안에 든다.

## 시험 결과 (2026-12-02)

- PR #145를 human이 queue에 넣었다. [`merge_group` 실행 46724378198](https://github.com/lawliet62-org/Decision-Assistant/actions/runs/46724378198)이 임시 branch `gh-readonly-queue/main/pr-145-c3bb8f0...`에서 돌았고 `validate`가 성공했다. 이 실행이 group commit의 상태를 보고해 PR이 병합됐다.
- migration 불변 검사 step은 건너뛰지 않고 실행돼 성공했다. `BASE_SHA`(`merge_group.base_sha`)는 queue에 넣을 당시 `main` 끝 commit `c3bb8f0`이었다. 앞선 queue 항목이 있을 때 이 값이 무엇인지는 아직 관찰하지 않았다.
- 병합 뒤 `main` 끝 commit은 merge group commit과 같은 `58460d0`이었다. queue가 검증한 commit이 그대로 `main`에 올라간다. 그래서 병합 뒤 `main` push CI는 같은 commit을 다시 검증한다. 이 실행은 `main` 범위 Actions 캐시를 만들어 PR 실행이 재사용하게 하므로 유지한다(GitHub 캐시 범위 규칙에 따른 판단이며 이 저장소에서 측정하지 않았다).
- 시험이 통과했으므로 `update-branch` 규칙을 폐지했다. 갱신은 최신 `main`의 변경이 필요하거나 stacked PR을 정리할 때만 한다([Commit and Pull Request](../development.md#commit-and-pull-request)).
- 같은 PR에서 CI의 `pull_request` trigger에서 `edited`를 뺐다. 이 이벤트는 StackKeeper의 `Restack snapshot` step을 위해 PR #19에서 추가됐는데, 그 step이 없어진 뒤에는 제목·본문 수정만으로 전체 검사를 다시 돌릴 뿐이었다.
  - job에 "base가 바뀐 경우만 실행" 조건을 거는 방식은 쓰지 않았다. 조건 때문에 건너뛴 필수 check는 통과로 보고되므로(GitHub required status check 문서 기준이며 이 저장소에서 시험하지 않았다), 실패한 PR도 제목을 고치면 PR 화면에 통과로 표시된다. merge group 검증은 그대로 돌기 때문에 병합까지 뚫리지는 않지만 표시가 틀린다.
  - base를 `main`으로 바꾼 PR의 `validate` 결과는 다음 push 전까지 옛 base 기준이다. 병합 전에는 queue가 최신 `main`과 합쳐 다시 검증하므로 게이트는 약해지지 않는다. base가 `main`이 아닌 PR에는 원래 필수 게이트가 없다.
