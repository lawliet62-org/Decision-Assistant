# Development workflow

## Prerequisites

`scripts/gradle.mjs`와 `npm run dev`는 소유한 하위 프로세스의 종료를 기다린다. Gradle wrapper 실행은 `--no-daemon`으로 격리하며 SIGINT·SIGTERM을 하위 트리에 전달한다. POSIX에서는 5초 후 강제 종료하고 Windows에서는 `taskkill /T /F`를 사용한다. 자세한 재현과 검증 범위는 [종료 신호 troubleshooting](troubleshooting/dev-server-process-shutdown.md)을 따른다.

- Java 21
- Node.js 22.18 이상과 npm (frontend unit test가 flag 없는 TypeScript type stripping을 사용한다)
- Docker (full validation과 local PostgreSQL)

## Golden path

1. 변경 전 root와 scoped `AGENTS.md`, 관련 docs/ADR을 읽고 current branch, upstream, working tree를 확인한다.
2. canonical default branch의 최신 기준에서 `<type>/<short-kebab-description>` 형식의 작업별 branch를 준비한다. 기존 branch의 목적과 변경이 현재 task와 명확히 같으면 session이 달라도 그 branch를 이어서 사용한다. Claude Code cloud 세션은 하네스가 지정한 branch를 그대로 쓴다([ADR 0027](decisions/0027-claude-code-extensions-and-cloud-sessions.md)).
3. 구현이 [Human Decision Gate](#human-decision-gate)에 해당하는지 확인하고, 해당하면 선택을 구현하기 전에 human의 결정을 받는다.
4. 작은 단위로 구현하고 가까운 unit/type test를 실행한다.
5. `npm run check:quick`으로 빠르게 검증하고, API/DB 변경 또는 완료 전에는 `npm run check`을 실행한다.
6. 자기 변경만 stage하고 staged diff를 검토한 뒤 `<type>: <summary>` 형식으로 commit한다.
7. repository를 변경한 구현 작업은 별도의 원격 전달 요청을 기다리지 않고 작업 branch를 remote에 push한 뒤 Pull Request를 생성한다. PR에는 목적, 주요 변경, 실행한 검증, 남은 제약을 기록한다.
8. CI 결과를 확인하고 자기 변경이 유발한 실패는 로컬 재현과 원인 분석 후 수정·검증·추가 commit으로 해결한다.
   - Claude Code cloud 세션은 7-8단계 중 push까지만 하고 PR 제목·본문 초안을 human에게 보고한다. PR 생성과 CI 확인은 로컬 helper 세션이 맡는다([ADR 0027](decisions/0027-claude-code-extensions-and-cloud-sessions.md) 결정 1).
   - 로컬 helper 세션은 cloud 세션 branch로 PR을 열면, 승인을 요청하기 전에 PR 범위 안의 실제 변경을 bot 신원 commit으로 push한다. cloud 세션의 push는 human 계정으로 기록돼, 마지막 push 승인 규칙 때문에 code owner의 승인이 인정되지 않는다. 빈 commit은 인정되지 않았다. 넣을 변경이 없으면 임의 내용을 만들지 않고 human에게 보고한다. 그 뒤 human 계정의 push(cloud 세션의 추가 push, GitHub 화면의 "Update branch")가 생기면 같은 절차를 반복한다([사례](troubleshooting/cloud-session-last-push-approval.md)).
9. CI가 통과하면 human review를 기다린다. agent는 자신의 PR을 merge하지 않는다.

## Human Decision Gate

이 gate는 이미 정해진 요구사항을 재승인하는 절차가 아니다. 현재 human 요청, human이 승인한 spec·issue 또는 Accepted ADR이 선택을 명확히 결정했다면 충족된 것으로 본다. 그렇지 않다면 agent는 다음 선택을 확정하는 구현 전에 human의 명시적 결정을 받는다.

- 제품 boundary, 핵심 domain invariant 또는 사용자에게 적용되는 정책 변경
- 데이터 삭제·재해석·대규모 backfill이나 ownership·retention 변경처럼 비가역적이거나 데이터 의미를 바꾸는 migration
- 인증·인가·보안·개인정보 또는 외부 AI·service로의 데이터 전송 경계 변경
- 새로운 외부 provider, 배포 단위, 운영 infrastructure 또는 핵심 runtime capability 도입
- Accepted ADR을 뒤집거나 현재 architecture boundary 변경
- 기존 관례로 결정할 수 없고, 선택이 지속적인 contract·운영 비용·vendor lock-in을 만들거나 전환 비용이 큰 경우

기존 architecture와 승인된 제품 동작 안에서의 국소적 구현, 쉽게 되돌릴 수 있는 refactoring, source of truth에 맞추는 bug fix, 승인된 기능을 위한 additive schema 변경, routine dependency 갱신, boilerplate·formatting·generated code 갱신은 agent가 자율적으로 수행한다. 기존 validation과 test로 충분히 검증할 수 있는 세부 구현은 가장 단순하고 가역적인 선택을 우선한다.

결정을 요청할 때는 한 화면에서 판단할 수 있도록 다음만 간결하게 제시한다. 현실적인 대안은 최대 두 개로 제한하고 상세 배경은 요청받을 때 확장한다.

- 지금 해결하려는 문제
- 추천안
- 현실적인 대안
- 핵심 trade-off와 영향 범위·되돌리기 비용
- 검증 방법
- human이 실제로 선택할 항목

ADR은 human이 내린 장기 결정을 기록하지만 승인 자체를 대신하지 않는다.

## 범위 밖 개선 기회 발견 및 제안

이 정책은 향후 모든 개발 작업에 적용한다. 현재 작업 중 자연스럽게 발견한 개선 기회를 후속 목표로 제안하되, 후보 발굴을 위한 광범위한 추가 탐색이나 현재 작업 범위의 임의 확장은 수행하지 않는다.

### 발견과 선정

- 현재 목표 밖의 결함, 성능·사용자 경험(UX)·유지보수성 문제, 구조 개선 기회 중 실제 코드·테스트·로그·문서에서 확인한 근거가 있는 후보를 우선한다. 추정에 기반한 후보는 확인된 사실과 미확인 가정을 구분하고 예상 효과와 근거의 확실성을 설명한다.
- 기대 효과와 작업 비용·복잡성을 함께 고려한다. 효과에 비해 비용이나 복잡성이 지나치게 크면 제외하거나 우선순위를 낮춘다. 유의미한 후보가 없으면 제안하지 않는다.
- 기존 Issue와의 중복은 확인 가능한 범위에서 검토하고, 중복되면 신규 제안 대신 기존 Issue를 참조한다. 확인하지 못했다면 중복 확인의 한계를 명시한다.

### 현재 작업과 승인 경계

- 현재 목표 달성과 검증에 필수적인 수정은 기존 작업 범위에서 수행하되, 기존 권한·승인 정책을 따른다. 필수 여부가 불명확하고 범위가 크게 확장되면 사용자에게 확인한다.
- 보안·개인정보 위험, 데이터 손실 가능성, 현재 작업을 막는 결함 등 즉각적인 대응이 필요한 문제는 최종 보고까지 기다리지 않고 즉시 보고한다. 대응은 기존 권한·승인 정책을 준수하며, 즉시 보고가 범위 밖 구현의 허가는 아니다.
- 범위 밖 개선은 현재 변경에 임의로 포함하거나 구현하지 않는다. 후보 제안은 Issue 생성이나 후속 작업 착수를 의미하지 않는다. 실제 GitHub Issue 생성과 별도 개선 작업은 각각 사용자의 명시적인 승인 또는 요청이 있을 때만 수행한다. Issue 생성 승인을 구현 착수 승인으로 간주하지 않으며, 후속 작업은 승인된 목적과 범위 안에서 진행한다.
- 기존 worktree 격리, Human Decision Gate, 권한·승인, 검증·테스트 및 commit·push·Pull Request·CI 정책은 그대로 적용한다. 새 도구나 자동화 시스템은 추가하지 않는다.

### 최종 보고 형식

현재 작업 완료 후 최종 보고에 중요도순으로 최대 3개의 Issue 후보를 간결하게 제시한다. 후보가 없으면 해당 항목을 생략한다.

```md
## 범위 밖 개선 후보

1. **문제 또는 개선 기회:** <발생 조건과 영향>
   - **근거와 위치:** <코드 경로·식별자, 테스트, 로그 또는 문서 링크>
   - **확인된 사실 / 미확인 가정:** <관찰 결과와 추정, 근거의 확실성>
   - **예상 효과:** <기대 효과와 비용·복잡성을 고려한 우선순위 이유>
   - **권장 작업 범위:** <별도로 다룰 최소 범위>
   - **검증 방법:** <개선 여부를 확인할 방법>
   - **기존 Issue:** <중복 시 참조 링크 또는 확인 결과·한계>
```

### Troubleshooting과의 역할 구분

기존 [문서 유지](#문서-유지)와 [Troubleshooting 작성 기준](troubleshooting/README.md)은 유지한다. Troubleshooting은 재사용 가치가 있는 증상·원인·진단 과정·해결 방법과 미해결 상태를 기록하는 지식 저장소이고, Issue 후보는 앞으로 해결할 미해결 문제나 개선 작업의 제안이다. 이미 해결되어 추가 작업이 필요하지 않은 문제는 후보로 제안하지 않는다. 두 기록이 모두 필요하면 중복 서술을 최소화하고 관련 Troubleshooting 문서를 참조한다. Troubleshooting 기록이 있다는 이유만으로 Issue를 생성하지 않는다.

## Technical Review Candidates

Technical Review Candidate는 agent가 승인된 경계 안에서 자율적으로 구현한 선택 중, 현실적인 대안과 의미 있는 trade-off 때문에 향후 기술 리뷰에서 실제 코드와 검증을 다시 볼 가치가 있는 소수의 PR-local pointer다.

이 mechanism은 non-blocking이다. Human 승인 필요 여부를 판단하거나 기존 자율 구현 범위를 줄이지 않으며, candidate에 포함되었다는 이유만으로 별도 답변이나 merge 전 처리를 요구하지 않는다. 구현 중 Human Decision Gate 대상이 발견되면 candidate로 대신 기록하지 않고 해당 선택을 구현하기 전에 결정을 요청한다.

PR을 준비할 때 최종 diff와 검증 결과를 기준으로 다음 조건을 모두 충족하는 선택만 선별한다.

- 이번 PR에서 실제로 선택하고 구현했다.
- 현재 제약 안에서 현실적인 대안이 둘 이상 있었다.
- correctness, consistency·concurrency, security·privacy, failure behavior, performance·cost·scalability, system boundary 또는 변경 비용에 의미 있는 영향을 준다.
- 선택 이유가 diff, test 또는 기존 source of truth만으로 쉽게 복원되지 않는다.
- 기술 리뷰가 구현이나 위험 판단을 실질적으로 바꿀 수 있다.

boilerplate, formatting, generated code, 명백하거나 기계적인 선택, repository convention을 그대로 따른 구현, 완료된 작업의 요약, 미해결 TODO·제약, 구현하지 않은 아이디어는 제외한다. 승인된 spec·business rule·Accepted ADR이 이미 결정한 내용을 반복하지 않으며, 장기간 유지할 architecture 선택은 기존 기준에 따라 ADR로 남긴다.

기본값은 0개이며 개수를 채우지 않는다. 보통 최대 3개로 제한하고, 더 많으면 밀접한 항목을 합친 뒤 review 결과에 가장 큰 영향을 줄 수 있는 선택만 남긴다. 0개이면 PR section을 생략한다.

기록 형식은 다음과 같다.

```md
## Technical review candidates

- **Decision:** <이번 PR에서 실제로 구현한 선택>
  - **Why review-worthy:** <주요 현실적 대안과 핵심 trade-off 또는 위험>
  - **Where:** `<관련 path/symbol>`, `<관련 test>`
```

review로 구현이 바뀌면 merge 전에 candidate도 최종 선택에 맞게 갱신하거나 제거한다. Merge 후에는 PR history에 보존하며 별도 문서로 자동 집계하지 않는다. 이후 장기 규칙이나 architecture decision이 되면 그 시점에 관련 source of truth 또는 ADR로 승격한다.

## Git workflow details

### Worktree 격리

탐색·검증·개발 명령은 task의 worktree에서 실행한다. 커밋된 다른 branch의 내용은 이 worktree에서 `git show <ref>:<path>`로 확인한다. 원본 checkout에만 있는 파일이 필요하면 작업 디렉터리를 옮기지 않고 `Get-Content -LiteralPath <절대경로>` 등으로 필요한 범위만 읽는다. 격리는 다른 worktree의 변경·개발 실행 충돌을 방지하기 위한 것이며, 필요한 파일 읽기를 금지하는 정책이 아니다. 읽는 도중 다른 세션이 파일을 바꿀 수 있으므로 검증 근거는 가능하면 고정된 commit을 사용한다. 원본의 의존성·설정·실행 결과를 현재 worktree의 검증 결과로 간주하지 않는다. 독립 세션은 worktree를 독점하고, 하위 agent는 부모의 worktree를 공유하므로 부모가 작업 충돌을 조정한다. Windows에서 worktree의 명령이 실패하면 [Windows worktree 명령 진단](troubleshooting/windows-worktree-permissions.md)으로 프로세스 시작 실패, Git 소유권, 파일 접근 실패를 구분한다.

#### Claude Code

세션은 `claude --worktree <작업명>`이나 JetBrains Air가 만든 worktree에서 시작하고, 원본 checkout에서 시작됐으면 리드가 EnterWorktree 도구로 `.claude/worktrees/<작업명>/`을 만들어 옮긴다. `--worktree`와 EnterWorktree로 만든 branch는 fetch한 origin 기본 branch를 기준으로 `worktree-<작업명>`이라는 이름으로 만들어진다. 도구가 만든 branch(`worktree-<작업명>`, `air/...`)는 첫 push 전에 `git branch -m <type>/<short-kebab-description>`으로 이름을 바꾼다. 새 worktree에는 `frontend/node_modules`와 `backend/.env`가 없으므로 필요한 의존성은 그 worktree에서 설치한다. cloud 세션(`CLAUDE_CODE_REMOTE=true`)은 container가 세션 하나에 격리되므로 worktree를 만들지 않고 하네스가 지정한 branch를 이름을 바꾸지 않고 쓴다. SessionStart Hook도 cloud 세션에서는 아무것도 하지 않는다([ADR 0027](decisions/0027-claude-code-extensions-and-cloud-sessions.md)).

세션 간 점유를 강제하는 Hook은 두지 않는다. worktree 하나에 리드 세션 하나만 둔다는 규칙과 별도 worktree에서의 작업으로 격리하며, subagent는 리드의 worktree를 공유한다. 리드·subagent 운영과 리뷰 사이클은 루트 `CLAUDE.md`가, 결정의 배경은 [ADR 0024](decisions/0024-claude-code-harness.md)가 다룬다. 지침 파일이 기대대로 로드되지 않으면 [Claude Code 지침 로드 진단](troubleshooting/claude-code-instruction-loading.md)을 따른다.

새 세션을 시작하면 SessionStart Hook이 `.worktrees/`·`.claude/worktrees/` 바로 아래 worktree 중 head SHA가 일치하는 `MERGED` PR이 있고 변경 파일과 재생성할 수 없는 ignored 파일이 없는 것만 branch와 함께 지운다(조건은 [ADR 0024](decisions/0024-claude-code-harness.md)). JetBrains Air worktree(`~/.air/worktrees/temporary/` 바로 아래)는 Air가 자체 기록으로 관리하므로 지우지 않는다. 같은 조건으로 merge가 확인되면 세션 시작 메시지로 알리고, 정리는 Air에서 세션을 완료해 Air가 하게 한다. merge됐지만 로컬 변경이 있는 Air worktree도 따로 알린다. 그 밖의 위치는 대상이 아니다. 판정은 `npm run worktrees:clean`(dry run)으로 확인하고 `npm run worktrees:clean -- --apply`로 직접 실행하며, Hook 결과는 `<git common dir>/worktree-cleanup.log`에 남는다.

#### Codex CLI worktree guard

현재 Hook은 호출의 작업 디렉터리를 기준으로 점유를 확인하므로 읽기 명령이어도 점유된 checkout을 `workdir`로 지정하면 차단된다. shell 명령 문자열을 읽기 전용으로 추측해 통과시키지 않으며, 자기 worktree에서 읽는다. OS 읽기 권한과 Hook 점유는 별개다. [Windows worktree 명령 진단](troubleshooting/windows-worktree-permissions.md)을 참조한다.

독립 Codex 세션은 worktree를 독점한다. 하위 agent는 부모의 세션 ID와 worktree를 공유하므로 부모가 작업 충돌을 조정한다. Node.js와 Git을 준비한 뒤 저장소 루트에서 `node scripts/install-worktree-guard.mjs`를 실행하고, 새 Codex CLI 세션의 `/hooks`에서 Hook 정의를 검토·신뢰한다. 이미 실행 중인 세션은 종료하고 다시 시작해야 보호된다. 정의가 바뀌면 다시 검토한다.

설치기는 사용자 홈의 `.codex/hooks.json`, `.codex/worktree-guard-runtime/`, `.codex/worktree-guard-repos.json`을 사용한다. 다른 사용자 Hook 설정은 덮어쓰지 않는다. 연결 worktree에서 프로젝트 Hook을 발견하지 못하는 Codex 환경을 고려해 사용자 Hook을 사용하고, 등록된 Git 공통 디렉터리에 속한 저장소만 점유를 확인한다. 다른 저장소는 통과시킨다. 공통 설정 파일이 손상되면 적용 대상을 판단할 수 없어 다른 저장소의 작업도 차단될 수 있다. 다른 저장소에 적용할 때도 해당 저장소에서 설치기를 실행한다. 시작·재개, 사용자 입력, 지원되는 도구 호출에서 점유를 확인하며 종료 시 소유 기록을 해제한다. 설정이 적용되지 않은 세션은 보호되지 않는다.

기록은 `~/.codex/worktree-guard`에 있으며 같은 사용자와 파일 시스템을 공유하는 worktree만 조정한다. sandbox에서 이 디렉터리에 접근할 수 있어야 한다. 같은 세션 ID를 동시에 재개한 실행은 서로 구별할 수 없다. Hook을 건너뛰는 도구 경로, 다른 agent 제품, 다른 컴퓨터 및 Hook 미실행을 차단하는 보안 경계는 아니다. Hook 실행 실패나 시간 초과 자체는 도구 호출을 차단하지 않을 수 있다. 보호가 활성화되지 않으면 별도 worktree를 사용한다. [Codex Hook 문서](https://learn.chatgpt.com/docs/hooks)를 참조한다.

비정상 종료 후 기록은 자동 만료되지 않는다. 해당 worktree에서 `node scripts/worktree-guard.mjs inspect`로 소유 세션 ID를 확인하고, 그 세션과 하위 작업이 모두 끝났음을 확인한 후 `node scripts/worktree-guard.mjs release <세션ID>`를 실행한다. 손상된 기록은 확인 없이 삭제하지 않는다. 이 복구는 현재 소유자의 작업과 동시에 실행하면 안 된다. 충돌한 세션은 다른 worktree를 사용하거나 기존 세션 종료 후 다시 시도한다.

### Working tree and branch safety

- 새 branch를 만들기 전에 기존 변경이 없거나 해당 변경이 현재 task에 속함이 명확해야 한다. 소유권이 불명확하면 branch 전환, stash, commit으로 임의 이동하지 않고 human에게 확인한다.
- default branch에서는 commit·push하지 않는다. remote의 canonical default branch와 local upstream이 다르면 추측해 바꾸지 말고 불일치를 보고한다.
- 광범위한 `git add .`보다 task에 속한 path를 명시적으로 stage한다. 사용자의 변경이 같은 파일에 있다면 해당 hunk을 분리하고 전체 파일을 임의로 stage하지 않는다.
- `reset --hard`, `clean -fd`, 강제 checkout, 무단 rebase·history rewrite·force push는 실행하지 않는다. 복구나 [stacked PR](stacked-prs.md) 정리를 위해 불가피하면 정확한 대상, 영향, 복구 방법을 제시하고 human의 명시적 승인을 받는다.

### Commit and Pull Request

독립 작업은 최신 `origin/main`에서 분기한다. 의존 작업을 별도 PR로 검토할 때는 일렬 stacked PR로 구성할 수 있다. 첫 PR의 base는 `main`, 후속 PR의 base는 직전 head로 명시하고 완료 보고에 head/base와 병합 순서를 포함한다. human이 기반부터 squash merge하고, 후속 PR의 base 변경과 정리·재검증은 [stacked PR 절차](stacked-prs.md)에 따라 수동으로 한다. 이력 재작성이 필요하면 위 [Working tree and branch safety](#working-tree-and-branch-safety)의 human 승인 절차를 따른다.

- commit type은 기본적으로 `feat`, `fix`, `docs`, `test`, `refactor`, `chore`를 사용하고 summary는 변경 결과를 간결하게 설명한다.
- commit은 review 가능한 논리 단위로 만들되 파일별로 기계적으로 분할하지 않는다. secret, credential, local-only 설정은 commit하지 않는다.
- 긴 작업은 논리 단위가 완성되고 관련 검증이 통과한 시점에만 checkpoint commit·push한다. 컴파일되지 않거나 중간 상태만 담은 WIP commit을 자동 생성하지 않는다.
- agent는 자신의 branch와 PR만 push·갱신하며, default branch push, PR merge, auto-merge 설정, merge queue 추가를 수행하지 않는다.
- PR의 검토 요청은 [`.github/CODEOWNERS`](../.github/CODEOWNERS)에 따라 GitHub가 저장소 소유자에게 자동으로 보낸다. 어떤 agent나 도구가 PR을 열어도 같게 동작하도록 agent 지침이 아니라 저장소 설정에 둔다. human이 자신을 검토자로 지정할 필요가 없고, agent도 따로 지정하지 않는다. draft PR은 ready로 전환할 때 요청된다. GitHub는 PR의 base branch에 있는 CODEOWNERS를 기준으로 삼는다([GitHub 문서](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/customizing-your-repository/about-code-owners) 기준이며 이 저장소에서 따로 확인하지 않았다). 승인 요건은 main ruleset이 강제하며, ruleset의 code owner review 요구에 따라 병합에는 이 파일에 적힌 소유자의 승인이 필요하다([현재 적용 상태](#repository-protection-target)).
- main은 merge queue로 병합한다. queue가 최신 main과 합친 merge group commit에서 `validate`를 다시 실행하므로, 다른 PR이 병합돼 자기 PR이 뒤처져도 branch를 갱신하지 않는다([ADR 0028](decisions/0028-organization-merge-queue.md)). strict 때문에 쓰던 "merge 준비 전 `BEHIND`이면 갱신" 규칙은 merge queue 시험 뒤 폐지했다.
- human이 요청하거나 merge 준비 완료를 보고하기 직전에는 base가 `main`인 자기 PR의 `mergeStateStatus`를 확인한다. `DIRTY`(충돌)이면 queue에 넣어도 병합되지 않으므로 아래 충돌 규칙에 따라 보고한다.
- branch 갱신은 human이 요청하거나, 최신 main의 변경이 작업에 필요하거나, [stacked PR](stacked-prs.md)을 정리할 때만 한다. 이때는 `& C:\Users\dlwld\Tools\github-agent\agent.ps1 exec gh pr update-branch <번호>`를 쓴다. 기본 merge 방식은 GitHub 서버에서 main을 PR branch에 merge하므로 force push가 없다. `--rebase`는 쓰지 않는다. Claude Code cloud 세션은 이 갱신을 하지 않고 로컬 helper 세션에 넘긴다([ADR 0027](decisions/0027-claude-code-extensions-and-cloud-sessions.md) 결정 1).
- 갱신 후 CI를 다시 확인하고 결과를 보고한다. 서버에서 갱신한 뒤에는 로컬 branch가 원격보다 뒤처지므로, 다음 commit·push 전에 fetch 후 원격 branch를 merge해 맞춘다. push가 거절돼도 force push하지 않는다.
- 충돌로 갱신이 실패하거나 `mergeStateStatus`가 `DIRTY`이면 충돌을 해결하지 않고 충돌 파일과 원인을 보고한다. 충돌 해결은 새 코드 변경이므로 human이 요청한 경우에만 별도 commit으로 수행하고 리뷰·검증 절차를 다시 거친다.
- 변경 작업은 remote tracking branch, review 가능한 commit, open PR, CI 결과, clean working tree가 모두 확인되기 전에 완료로 보고하지 않는다. Claude Code cloud 세션은 remote tracking branch, review 가능한 commit, clean working tree와 human에게 보고한 PR 초안으로 완료를 보고하고, open PR과 CI 결과는 로컬 helper 세션이 확인한다([ADR 0027](decisions/0027-claude-code-extensions-and-cloud-sessions.md) 결정 1).

### CI response

- 실패한 job과 log를 확인하고 자기 변경과의 연관성을 먼저 판단한다. 테스트 삭제·skip, assertion 약화, quality threshold 하향, 무관한 코드 수정으로 통과시키지 않는다.
- 자기 변경으로 인한 실패는 원인을 수정하고 관련 local validation을 다시 실행한다. 반복되는 실패가 검증 부재나 문맥 탐색 문제라면 harness 개선을 함께 검토한다.
- 기존 실패, flaky test, CI infrastructure·외부 service 장애라면 unrelated change로 해결하지 않고 재현 결과와 근거를 PR에 남긴다.

### Exceptions

- 문서 분석, code review, 진단처럼 repository 변경이 요청되지 않은 작업은 branch·commit·push·PR을 생성하지 않는다.
- remote, credential, network, hosting service API 권한이 없으면 우회하지 말고 완료한 범위와 blocker를 정확히 보고한다.
- human이 지정한 기존 task branch는 계속 사용할 수 있지만, agent가 default branch 직접 push나 self-merge 예외를 독자적으로 선언하지 않는다.

## Repository protection target

실제 적용 상태는 GitHub ruleset으로 확인한다. 2026-11-28에 main에 적용되는 규칙을 GitHub API로 조회한 결과는 다음과 같다. PR 경유, approving review 1개, 새 commit push 시 stale approval dismiss, 가장 최근 push에 대한 승인, code owner review, 선형 이력, 삭제·force push 금지, `validate` 요구와 최신 `main` 동기화가 적용돼 있다. conversation resolution 요구는 적용돼 있지 않고, ruleset이 허용하는 merge method는 merge·squash·rebase 전부다. administrator bypass 여부와 repository 수준의 merge method·head branch 자동 삭제 설정은 이 조회로 확인하지 못했다. "Allow GitHub Actions to create and approve pull requests"는 꺼져 있다(같은 날 human이 설정 화면에서 확인).

2026-12-02에 저장소를 `lawliet62-org` Organization으로 옮긴 뒤 main 규칙을 공개 API(`rules/branches/main`)로 다시 조회했다. merge queue가 추가됐고(merge method squash, 한 번에 build하는 항목 최대 5개, group당 1-5개, 최소 group 크기를 채우기 위한 대기 5분, check 응답 제한 60분) `validate`의 최신 `main` 동기화 요구(strict)는 꺼졌다. 위의 나머지 규칙은 그대로다. `pull_request` 규칙의 `require_extra_approval_for_unattributed_changes: true`는 이번 조회에서 처음 기록했으며 이전 전에도 있었는지는 모른다. queue를 통한 실제 병합은 같은 날 PR #145로 확인했다([ADR 0028](decisions/0028-organization-merge-queue.md) 시험 결과).

code owner는 [`.github/CODEOWNERS`](../.github/CODEOWNERS)에 적힌 저장소 소유자 한 명이므로, 병합에 필요한 승인은 소유자의 것이어야 한다. 이 파일의 소유자 지정을 바꾸면 승인할 수 있는 주체도 바뀐다.

아래는 보호 목표이며 이미 모두 적용됐다는 뜻은 아니다. 보호가 부족해도 default branch push 권한으로 해석하지 않는다. merge queue에 문제가 생기면 [ADR 0028](decisions/0028-organization-merge-queue.md)의 rollback(queue 규칙 제거, strict 재설정)을 따른다.

- Pull Request를 통한 변경만 허용하고 approving review 1개를 요구한다.
- 새 commit이 push되면 stale approval을 dismiss하고, 가장 최근 push는 PR 작성자가 아닌 human이 승인하게 한다.
- required status check으로 `validate`를 지정하고, merge queue가 최신 `main`과 합친 merge group commit에서 `validate`를 통과한 뒤에만 병합하게 한다. Qodana는 warning 실패 기준을 확정하기 전까지 필요할 때 수동으로 실행하는 진단 도구로 사용한다.
- conversation resolution을 요구하고 force push와 branch deletion을 금지하며 administrator bypass도 허용하지 않는다.
- repository merge method는 squash merge만 허용하고 merge 후 head branch를 자동 삭제한다.

Agent의 GitHub identity는 human 계정과 분리한다. Bot 계정 또는 GitHub App에는 작업 branch 작성·push, Pull Request 작성·갱신, Actions/check 조회에 필요한 최소 권한만 주고 administration·branch protection bypass 권한과 human credential은 제공하지 않는다.

## Commands

- `npm run dev`: Docker PostgreSQL과 backend `local` 인증 프로필/frontend 개발 서버를 함께 시작한다. 종료해도 PostgreSQL 컨테이너는 유지한다.
- `npm run check:quick`: 개발 설정 로더 테스트 + backend unit + frontend lint/typecheck/unit
- `npm --prefix frontend run test:unit`: frontend 순수 로직(`features/**`, `shared/**`의 `*.test.ts`)을 Node 내장 test runner로 검증한다. 의존성을 추가하지 않고 Node의 TypeScript type stripping으로 실행하므로 테스트 대상 모듈은 JSX·enum 없이 쓰고, 상대 import에 `.ts` 확장자를 붙이며 `@/` alias는 `import type`에만 쓴다.
- `npm run check`: quick + Testcontainers PostgreSQL integration + OpenAPI drift + frontend production build
- `npm --prefix frontend run api:generate`: committed OpenAPI에서 TypeScript type 재생성
- `npm --prefix frontend run test:e2e`: mock backend와 Chromium으로 guided intake 브라우저 흐름 검증
- CI는 stacked PR도 검증하도록 모든 PR base branch에서 실행하고, merge queue의 `merge_group` 이벤트에서도 같은 `validate`를 실행한다. full check 후 Chromium 제품 검색→선택→회고와 실패 복구 E2E를 별도로 실행한다. 외부 API key는 CI에 필요하지 않다.
- CI 밖의 예약 workflow 중 Claude Code 카탈로그 점검은 전용 environment·App token으로 PR만 만든다([Claude Code 예약 점검](catalog-claude-review.md)). 그 PR도 같은 `validate`와 human 병합을 거친다.

## 로컬 설정과 Developer Identity

실제 API key는 파일/환경 변수에 넣지 않는다. [ADR 0008](decisions/0008-identity-based-secret-management.md)에 따라 backend가 GCP Secret Manager에서 기동 시 직접 조회한다. `backend/.env.example`은 **비밀 아닌 설정** 예시다. `npm run dev`와 `npm run backend:dev`는 `backend/.env`를 자동으로 읽어 backend 자식 프로세스에만 전달한다. IntelliJ의 npm 실행도 동일하다. 파일에 작성한 활성화 설정이 실제 개발 실행에 반영되도록 공통 로더를 사용하며, frontend나 테스트·빌드 실행에는 파일 설정을 주입하지 않는다. 우선순위는 실행 환경변수 → 파일 → 기본값이다. 파일이 없으면 기본값을 사용하며 읽기 오류는 실패로 표시한다.

### Cloud-free 기본 경로

파일·실행 환경에 별도 설정이 없으면 `npm run dev`는 `local` + `offline`으로 실행한다. 로컬 Compose DB의 disposable 비밀번호만 사용하고 AI/검색/수집/메일은 기본 비활성이다. Google Cloud 계정과 ADC 없이 직접 입력·비교를 개발할 수 있다. 외부 기능을 켜면서 offline을 유지하면 조용히 무시하지 않고 기동을 거부한다.

`npm run check`와 일반 CI는 Production/Dev Secret을 읽지 않는다. `test` profile은 Secret 로딩과 AI/메일을 강제로 끄고 provider key에 fixture만 공급한다. 검색/수집 활성화는 `@SpringBootTest(properties=...)`의 명시적 fixture에 한정하며 이 경우 외부 provider/worker를 mock한다. 개발자 shell의 managed mode, API key, feature flag는 이 경로를 활성화하지 못한다. 실제 cloud smoke를 일반 test task에 추가하지 않는다.

### 실제 Dev provider 사용

1. 운영자가 [Secret management runbook](deployment.md#secret-management)에 따라 Dev 프로젝트의 필요한 Secret과 읽기 권한을 준비한다. Prod 읽기 권한은 주지 않는다. 두 프로젝트 ID는 비밀이 아니며 Dev/Prod에서 공유하는 환경별 설정 목록으로 관리한다.
2. Google Cloud CLI를 설치하고 개발자 계정으로 ADC를 설정한다. `gcloud auth login`만으로 애플리케이션 ADC가 설정되는 것은 아니다.

```powershell
gcloud auth application-default login
gcloud auth application-default set-quota-project YOUR_DEV_PROJECT_ID
```

quota project 사용 권한이 없으면 운영자에게 해당 Dev 프로젝트의 `serviceusage.services.use`에 필요한 최소 권한을 요청한다. 이를 해결하려고 프로젝트 Editor/Owner를 부여하지 않는다. ADC는 로컬 인증 파일을 만들 수 있으므로 OS 계정과 파일 접근을 보호하고 저장소에 복사하지 않는다. 앱 API key나 서비스 계정 JSON private key를 내려받는 방식은 사용하지 않는다. 직접 사용자 ADC가 기본이며 개발자 impersonation은 필요할 때만 사용한다.

3. `backend/.env`에는 다음과 같이 비밀 아닌 값만 기록한다. 실제 프로젝트 ID와 등록된 숫자 버전을 사용한다.

```dotenv
SPRING_PROFILES_ACTIVE=local
DECISION_ASSISTANT_SECRETS_MODE=gcp
DECISION_ASSISTANT_SECRETS_DEV_PROJECT_ID=your-decision-dev
DECISION_ASSISTANT_SECRETS_PROD_PROJECT_ID=your-decision-prod
DECISION_ASSISTANT_SEARCH_ENABLED=true
SERPER_SECRET_VERSION=1
DECISION_ASSISTANT_WEB_ENABLED=true
FIRECRAWL_SECRET_VERSION=1
DECISION_ASSISTANT_AI_ENABLED=false
```

Prod 프로젝트가 아직 준비되지 않았다면 계획된 별도 ID를 기록할 수 있지만 Prod 설정 완료로 취급하지 않는다. 앱은 local에서 Dev 프로젝트만 조회한다. 프로젝트 ID 설정 자체는 IAM 격리의 대체물이 아니다.

4. 저장소 루트의 첫 터미널에서 실행한다.

```powershell
npm run dev
```

backend만 실행하려면 DB를 준비한 뒤 `npm run backend:dev`를 사용한다. Gradle 또는 IntelliJ JVM 직접 실행에는 같은 **비밀 아닌 설정**을 명시적으로 전달한다. 조회된 키는 JVM 안에만 들어가며 Node/Frontend의 환경으로 export하지 않는다. 기존 shell에 남은 `*_API_KEY`, `AUTH0_CLIENT_SECRET`, `DB_PASSWORD`는 제거해야 한다. 평문 입력이 남으면 기동이 거부된다. 설정 변경 후 backend를 재시작한다.

Serper는 제품명 검색, Firecrawl은 페이지 수집과 기존 대안 검색이다. AI 구조화는 `DECISION_ASSISTANT_AI_ENABLED=true`, `GEMINI_SECRET_VERSION`과 Dev의 `gemini-api-key`가 추가로 필요하다. OpenAI를 선택하면 `DECISION_ASSISTANT_AI_PROVIDER=openai`, `DECISION_ASSISTANT_AI_MODEL`/`OPENAI_MODEL`, `OPENAI_SECRET_VERSION`을 설정한다. `AI_CHAT_PROVIDER`는 더 이상 사용하지 않고 선택한 provider에 맞춰 Spring AI client를 설정한다. 기존 사용자 전송 동의와 provider별 비용 정책은 변하지 않는다.

공유 Dev DB는 `DB_URL`, `DB_USERNAME`, `DB_SECRET_VERSION`과 `SPRING_DOCKER_COMPOSE_ENABLED=false`를 사용한다. 비밀번호는 Dev의 `db-password`에서 읽는다. Compose의 connection details가 공유 DB 설정을 덮어쓰지 않도록 통합 `npm run dev` 대신 backend를 개별 실행한다.

문제 해결: `IDENTITY_TYPE_NOT_ALLOWED`는 잘못된 ADC 종류, `GCP_PERMISSION_DENIED`는 IAM/API/quota project, `VERSION_REQUIRED_*`는 버전 누락, `PLAINTEXT_INPUT_*`는 예전 실행 설정을 먼저 확인한다. 오류 해결을 위해 Secret 값·ADC 파일·전체 환경을 로그나 PR에 붙이지 않는다. [ADC 공식 문서](https://docs.cloud.google.com/docs/authentication/application-default-credentials)를 참고한다.

## Database

`docker compose -f backend/compose.yaml up -d`로 개발 DB를 시작한다. JPA `ddl-auto=validate`이며 schema source of truth는 Flyway다. 적용된 migration을 수정하지 않는다.

인증 도입 전 Decision이 있는 개발 DB에는 V3 ownership migration을 적용하지 않는다. 데이터가 disposable하다는 전제에서 컨테이너를 제거한 뒤 빈 DB로 migration한다. 개별 backend 실행에는 `--spring.profiles.active=local`을 명시한다. Production은 `oidc` profile, Auth0 설정, exact email allowlist가 모두 필요하다.

### 휴지통 만료 purge job mode

`DECISION_ASSISTANT_JOB=purge-expired-decisions` 또는 `--decision-assistant.job=purge-expired-decisions`를 주면 backend가 web server·예약 작업·카탈로그 기동 작업·Flyway migration 없이 만료 결정을 모두 purge하고 종료한다([ADR 0025](decisions/0025-cloud-run-neon-deployment.md) 결정 4). schema는 migration하지 않으므로 web 실행으로 migration된 DB가 필요하다. 로컬에서는 bootJar를 만든 뒤 개발 DB를 대상으로 실행한다. 종료 코드는 성공 0, 실패 또는 만료 결정 잔여 1이며 결과는 `product_event=decision_purge_run` 로그 한 줄로 남는다.

```powershell
cd backend
.\gradlew.bat bootJar
java -jar build\libs\decision-assistant-api-0.0.1-SNAPSHOT.jar --spring.profiles.active=local --decision-assistant.job=purge-expired-decisions
```

같은 switch의 `refresh-catalog`는 기한이 된 카탈로그 가격 확인(최대 30개)과 사양 확인 worker를 한 번씩 실행하고 종료한다([ADR 0026](decisions/0026-catalog-refresh-job-and-claude-provider.md)). manifest 등록은 하지 않는다. 결과는 `product_event=catalog_refresh_run` 한 줄로 남고, 개별 제품의 검증 실패는 종료 코드 0, worker 밖으로 나온 예외는 1이다. 가격·사양 갱신 flag와 Firecrawl 설정을 켜면 실제 외부 요청과 Firecrawl 크레딧이 쓰이므로 개발 DB에서 실행할 때는 사용량 원장 기록 규칙(ADR 0026 미결 결정 7)을 따른다. 운영 절차는 [Cloud Run 배포 문서](../deploy/cloudrun/README.md#카탈로그-갱신-job)에 있다.

## 문서 유지

- 문서는 작성 주체의 관점이 드러나는 대화체 대신 프로젝트의 결정·근거·현재 동작을 직접 서술한다. 예를 들어 요청자를 제3자로 지칭해 결정 사항을 설명하지 않는다.

- 반복 진단의 탐색 비용과 근거 없는 원인 추정을 줄이기 위해, agent는 승인된 작업에서 얻은 재사용 가치가 있는 진단을 별도 요청 없이 `docs/troubleshooting/`에 작성하거나 갱신한다. [작성 기준](troubleshooting/README.md)에 따라 선정하고 최종 보고에 추가·갱신한 문서를 알린다. 이 규칙은 문서 유지에 적용되며 제품 범위 변경, 새 유료 실험 또는 Human Decision Gate 대상의 구현을 승인하지 않는다.
- 동작 설명은 가능한 test/OpenAPI/config에서 생성하거나 연결한다.
- 제품 boundary 변경은 `product.md`, 핵심 용어 변경은 `domain.md`를 같은 변경에서 갱신한다.
- 장기간 유지할 architecture 선택과 대안은 ADR로 남긴다.
- 완료된 일의 로그나 코드와 동일한 목록은 문서화하지 않는다.

### UI 화면 모음 갱신

[UI 화면 모음](ui/README.md)은 화면이 바뀐 뒤에도 갱신되지 않으면 실제 화면과 다른 자료가 된다. 그래서 화면 변경과 재촬영을 같은 PR에서 처리한다.

- 화면에 보이는 결과(문구·배치·간격·상태 표시·조작)를 바꾸는 frontend 변경은, 같은 PR에서 화면 모음을 [재촬영](ui/README.md#재촬영과-유지-방법)하고 README의 촬영 기준과 바뀐 장면의 설명을 갱신한다. 촬영용 mock·fixture 변경도 같다. 애플리케이션 변경을 commit한 뒤 촬영하고, 촬영 스크립트가 다시 쓴 이미지 전체와 `capture-manifest.json`을 별도 commit으로 둔다. 일부 이미지만 골라 commit하면 manifest의 기준 commit과 이미지가 어긋난다.
- PR 본문에 "UI 화면 모음" 항목을 두고 바뀐 장면과 원인(화면 변경, 날짜·시각 문구, rendering 차이)을 적는다. 화면 변경이 있지만 바뀐 장면이 없다고 판단했으면, 확인한 장면과 근거를 적는다.
- 여러 PR을 모아 한 번에 재촬영하는 것은 human이 그렇게 정한 경우에만 한다. 그때는 각 PR 본문에 낡게 되는 장면을 적고, 묶음의 마지막 PR이 병합된 뒤 재촬영 전용 PR을 연다.

### 개발 Sony 사양 점검 실행

scripts/gradle.mjs의 bootRun에서 명시적으로 활성화한 기본 local DB만 Sony helper를 시작한다. prepareCatalogInspection은 test class를 컴파일하며 JUnit은 실행하지 않는다. Java 오프라인 CLI에는 Node가 고정 공개 URL에서 읽은 원문만 stdin으로 전달한다. CLI는 네트워크·DB·Secret을 사용하지 않는다. 준비 실패는 오류를 남기고 backend 기동을 막지 않으며 확인 시각도 연장하지 않는다.

helper는 사전 7일 예약과 revision·identity·근거·optimistic version을 대조한 뒤 fact_reviews와 version만 갱신한다. backend 종료 시 helper도 종료한다. 외부 DB·운영/복수 프로필·Secret 기반 DB에는 연결하지 않는다. 운영 runtime이나 인증 구조 변경은 포함하지 않는다. [운영 방법](catalog-operations.md#sony-wf-c710n-개발-환경-자동-점검)을 따른다.

Samsung 버즈4의 오프라인 가격 진단은 실제 렌더링 크기를 반영해 고정 URL에 한해 최대 300만 자(UTF-8 입력 최대 900만 바이트)를 허용한다. 다른 상품의 진단 입력 제한은 유지한다. CLI 검증은 원문 출처의 실제 조회나 DB 저장 성공을 대신하지 않는다.
