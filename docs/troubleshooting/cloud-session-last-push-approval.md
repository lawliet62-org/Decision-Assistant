# cloud 세션이 push한 branch의 PR을 승인할 수 없는 경우

## 증상과 기대 결과

2026-11-30에 Claude Code cloud 세션이 구현하고 push한 `claude/wonderful-dijkstra-vwvf5t`를 로컬 helper 세션이 bot 신원(`lawliet62-dev-agent[bot]`)으로 PR #136으로 열었다. [ADR 0027](../decisions/0027-claude-code-extensions-and-cloud-sessions.md) 결정 1의 수정대로 PR 작성자가 bot이면 code owner(`lawliet62`)가 승인할 수 있다고 기대했다. CI `validate`가 통과했고 `lawliet62`가 두 번 승인했지만 merge가 막혔다.

```text
Merging is blocked
New changes require approval from someone other than lawliet62 because they were the last pusher.
```

## 원인과 확인 범위

확인된 사실:

- `main` ruleset의 `pull_request` 규칙은 `require_code_owner_review`, `require_last_push_approval`, `dismiss_stale_reviews_on_push`가 모두 `true`다. `gh api repos/<owner>/<repo>/rules/branches/main`으로 확인했다.
- branch의 push 기록 6건은 branch 생성부터 마지막 push까지 actor가 모두 `lawliet62`였다. commit 작성자와 committer는 `Claude`였다.
- CODEOWNERS의 code owner는 `@lawliet62` 한 명이다.
- 따라서 PR 작성자가 bot이어도 마지막 push를 한 `lawliet62`의 승인은 인정되지 않고, 승인할 수 있는 다른 사람이 없다.

추정:

- cloud 세션의 GitHub proxy는 human 계정 자격으로 push하므로, cloud 세션이 마지막으로 push한 branch는 모두 같은 이유로 막힐 것이다. 확인한 것은 PR #136 한 건이다.
- `require_extra_approval_for_unattributed_changes`도 `true`다. commit 작성자와 push 주체가 다른 commit에 이 규칙이 어떤 조건을 더하는지는 확인하지 않았다. PR #136의 차단 메시지는 마지막 push 규칙만 지목했다.

진단 팁: PR timeline의 `committed` 이벤트는 commit 작성자만 보여 주고 push 주체는 보여 주지 않는다. push 주체는 activity API로 확인한다.

```powershell
& C:\Users\dlwld\Tools\github-agent\agent.ps1 exec gh api "repos/<owner>/<repo>/activity?ref=refs/heads/<branch>" --jq '.[] | {activity_type, actor: .actor.login, after, timestamp}'
```

## 조치

상태: **부분 해결.** PR #136에만 적용한 우회다.

- human 승인에 따라 로컬 helper 세션이 ADR 0027 보완과 이 문서를 담은 commit을 `--bot-author`로 만들어 force 없이 push했다. 이로써 마지막 push 주체가 bot이 된다. `dismiss_stale_reviews_on_push` 때문에 기존 승인은 무효가 되므로 code owner가 다시 승인해야 한다.
- `gh pr update-branch`로도 bot push를 만들 수 있지만, base branch가 앞서 있을 때만 가능하다. PR #136에서는 `main`이 움직이지 않아 쓸 수 없었다.

## 남은 선택지

cloud 세션 branch를 넘겨받을 때마다 같은 처리가 필요하다. 지속적인 처리 방식은 인증 경계와 ADR 0027을 바꾸므로 human 결정 없이 정하지 않는다.

- 로컬 helper 세션이 PR을 열 때 bot commit을 하나 push하는 절차를 workflow에 둔다. 빈 commit도 "reviewable push"로 인정되는지는 확인하지 않았다.
- `require_last_push_approval`을 끄거나 bypass를 둔다. 승인 게이트를 약화하므로 ADR 0027이 택하지 않은 방향이다.
