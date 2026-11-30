# cloud 세션이 push한 branch의 PR을 승인할 수 없는 경우

## 증상과 기대 결과

2026-11-30에 Claude Code cloud 세션이 구현하고 push한 `claude/wonderful-dijkstra-vwvf5t`를 로컬 helper 세션이 bot 신원(`lawliet62-dev-agent[bot]`)으로 PR #136으로 열었다. [ADR 0027](../decisions/0027-claude-code-extensions-and-cloud-sessions.md) 결정 1의 수정대로 PR 작성자가 bot이면 code owner(`lawliet62`)가 승인할 수 있다고 기대했다. CI `validate`가 통과했고 `lawliet62`가 두 번 승인했지만 merge가 막혔다. 같은 날 cloud 세션이 push한 `claude/gifted-gates-6ro5qt`를 bot PR #140으로 다시 열었을 때도 같은 메시지로 막혔다.

```text
Merging is blocked
New changes require approval from someone other than lawliet62 because they were the last pusher.
```

## 원인과 확인 범위

확인된 사실:

- `main` ruleset의 `pull_request` 규칙은 `require_code_owner_review`, `require_last_push_approval`, `dismiss_stale_reviews_on_push`가 모두 `true`다. `gh api repos/<owner>/<repo>/rules/branches/main`으로 확인했다.
- PR #136 branch의 push 기록 6건은 branch 생성부터 마지막 push까지 actor가 모두 `lawliet62`였다. commit 작성자와 committer는 `Claude`였다. PR #140 branch도 생성 push와 GitHub 화면의 "Update branch" merge(`5f1915b`)가 모두 `lawliet62`의 push로 기록됐다.
- CODEOWNERS의 code owner는 `@lawliet62` 한 명이다.
- 따라서 PR 작성자가 bot이어도 마지막 push를 한 `lawliet62`의 승인은 인정되지 않고, 승인할 수 있는 다른 사람이 없다.

추정:

- cloud 세션의 GitHub proxy는 human 계정 자격으로 push하므로, cloud 세션이 마지막으로 push한 branch는 모두 같은 이유로 막힐 것이다. 확인한 것은 PR #136과 #140 두 건이다.
- 빈 commit이 통하지 않은 것은 GitHub가 내용이 바뀌지 않은 push를 승인 판정의 "reviewable push"로 보지 않기 때문으로 보인다. PR #140 한 건에서 추론했다. 차단의 기준이 된 human push가 생성 push(`ab4731e`)였는지 "Update branch" merge(`5f1915b`)였는지는 구분하지 못했다.
- `require_extra_approval_for_unattributed_changes`도 `true`다. commit 작성자와 push 주체가 다른 commit에 이 규칙이 어떤 조건을 더하는지는 확인하지 않았다. PR #136의 차단 메시지는 마지막 push 규칙만 지목했다.

진단 팁: PR timeline의 `committed` 이벤트는 commit 작성자만 보여 주고 push 주체는 보여 주지 않는다. push 주체는 activity API로 확인한다.

```powershell
& C:\Users\dlwld\Tools\github-agent\agent.ps1 exec gh api "repos/<owner>/<repo>/activity?ref=refs/heads/<branch>" --jq '.[] | {activity_type, actor: .actor.login, after, timestamp}'
```

## 조치

상태: **해결.** 넘겨받기 절차를 [ADR 0027](../decisions/0027-claude-code-extensions-and-cloud-sessions.md) 결정 1과 [Development workflow](../development.md#golden-path)에 정했다. PR 범위 안에 넣을 변경이 없는 경우는 절차가 아니라 human 보고로 남는다.

| PR | bot이 push한 commit | 결과 |
|---|---|---|
| #136 | ADR 0027 보완과 이 문서(`bfdb457`) | 재승인 후 merge |
| #140 | 빈 commit(`835a7fd`) | 해당 SHA를 승인했지만 계속 `REVIEW_REQUIRED` |
| #140 | reviewer 지적 1줄 반영(`3474690`) | 재승인 후 merge |

- bot commit은 `--bot-author`로 만들고 force 없이 push했다. `dismiss_stale_reviews_on_push` 때문에 push 전의 승인은 무효가 되므로 code owner가 다시 승인해야 한다.
- `gh pr update-branch`로도 bot push를 만들 수 있지만, base branch가 앞서 있을 때만 가능하다. 이 방식이 차단을 푸는지는 확인하지 않았다.
- GitHub 화면의 "Update branch" merge는 human 계정의 push로 기록된다(PR #140의 `5f1915b`). 그래서 bot push 뒤에 누르면 다시 막힐 것으로 보지만, 그 순서는 관찰하지 않았다. 결정에 따라 예방 조치로 branch 갱신은 helper 세션에 맡긴다.

## 결정과 기각한 대안

2026-11-30 human은 신원을 분리한 채로 넘겨받기 절차를 고정하기로 했다. 다음 대안은 택하지 않았다.

- cloud와 로컬을 같은 신원으로 통일: `lawliet62`로 통일하면 code owner가 어떤 PR도 승인할 수 없다. bot으로 통일하려면 cloud 환경에 bot의 장기 자격 증명을 둬야 해서 helper의 키 비저장 설계를 뒤집는다. 2026-11-30 [cloud 환경 문서](https://code.claude.com/docs/en/cloud-environments.md)를 조사한 결과, 환경 변수는 그 환경을 쓰는 사람이 읽을 수 있고 Anthropic이 호스팅하는 cloud 세션의 GitHub 신원을 bot으로 바꾸는 설정은 찾지 못했다. 하위 agent가 조사했고, 환경 변수로 token을 넣어 push 신원이 바뀌는지는 시험하지 않았다.
- `require_last_push_approval`을 끄거나 bypass를 둔다: 승인 게이트를 약화하므로 ADR 0027이 택하지 않은 방향이다.
