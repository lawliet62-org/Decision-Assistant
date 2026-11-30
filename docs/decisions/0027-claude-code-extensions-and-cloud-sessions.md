# ADR 0027: Claude Code 확장 구성과 cloud 세션 운영

- Status: Accepted
- Date: 2026-11-30
- Decision: human이 2026-11-30에 cloud 세션의 GitHub 사용 범위, worktree·branch 예외, project skill·MCP 서버 추가, 무관한 plugin 비활성화(`superpowers` 포함), 기존 migration 불변 CI 검사를 승인했다. 같은 날 cloud 세션 branch를 넘겨받는 절차도 결정했다. 신원은 분리한 채로 두고, 로컬 helper 세션이 내용이 바뀌는 bot commit을 push한다. [ADR 0024](0024-claude-code-harness.md)를 보완하며 대체하지 않는다.

## 배경

2026-11-30 Claude Code cloud 세션에서 하네스 구성을 점검하면서 다음을 확인했다.

- `AGENTS.md`는 GitHub 인증을 Windows 경로의 helper(`agent.ps1`)로만 허용한다. cloud container에는 이 helper가 없어 규칙상 push와 PR 생성이 불가능했다. SessionStart Hook(`cleanup-merged-worktrees.mjs --hook`)도 매 세션 "PR 조회에 실패" 메시지를 내고 `.git/worktree-cleanup.log`에 기록했다.
- cloud 세션은 하네스가 branch를 지정하고 그 branch로만 push하게 한다. `CLAUDE.md`의 worktree 생성과 branch 이름 변경 규칙과 충돌한다.
- 계정에 동기화된 plugin 23개가 이 저장소 세션에도 로드됐다. 대부분 이 저장소와 무관했고 MCP 서버 약 30개가 연결에 실패했다. `superpowers`는 모든 작업에 자체 brainstorming·worktree·subagent·리뷰 절차를 요구해 `CLAUDE.md`의 리드·`implementer`·`reviewer` 운영과 겹쳤다.
- 의존성이 최신 major 버전(Spring Boot 4.1, Spring AI 2.0, Next.js 16.4, Tailwind 4)이라 모델의 기억과 실제 API가 어긋날 가능성이 높다.
- "기존 Flyway migration을 수정하지 않는다"는 규칙은 지시문으로만 강제됐다. Testcontainers는 빈 DB에서 시작하므로 기존 migration을 고쳐도 테스트가 통과할 것으로 추정했다.

## 결정

1. **cloud 세션의 GitHub 사용 범위**: `CLAUDE_CODE_REMOTE=true`인 세션은 세션이 제공하는 이 repository 범위의 GitHub 프록시로 `git fetch`·`push`와 읽기 전용 조회(`gh api` GET)만 한다. 프록시를 거친 GitHub API 쓰기는 human 본인 계정으로 기록되므로, PR·Issue·코멘트의 생성·수정과 PR branch 갱신(`update-branch`)은 하지 않는다. 이런 작업은 로컬 helper 세션(`lawliet62-dev-agent[bot]`)이 맡는다. cloud 세션의 완료 조건은 검증된 commit을 작업 branch에 push하고, 로컬 세션에 넘길 PR 제목·본문 초안을 human에게 보고하는 것이다. commit 작성자는 세션 설정(`claude`)을 그대로 쓴다. 로컬 세션의 helper 전용 규칙, 다른 인증 경로 금지, 비밀값 취급 규칙은 바꾸지 않는다.
   - 2026-11-30 수정: 처음 결정은 cloud 세션의 PR 생성도 허용했다. 그러나 PR #133과 Issue #134·#135가 human 계정(`lawliet62`)으로 생성됐다. GitHub에서는 PR 작성자가 자기 PR을 승인할 수 없어 CODEOWNERS(`@lawliet62`)의 code owner 승인 요건을 충족할 수 없다. 그래서 human이 위와 같이 범위를 줄였다. commit은 `claude` 신원으로 기록돼 문제가 없었다.
   - 2026-11-30 추가 관찰: 위 수정 후 로컬 helper 세션이 bot 신원으로 다시 연 PR #136도 code owner 승인으로 merge할 수 없었다. cloud 세션의 `git push`도 프록시를 거쳐 human 계정(`lawliet62`)의 push로 기록된다. 그런데 `main` ruleset의 `require_last_push_approval`은 마지막으로 push한 사람의 승인을 인정하지 않는다. code owner가 `lawliet62` 한 명이므로, cloud 세션이 마지막으로 push한 branch에는 승인할 수 있는 사람이 없다. PR #136에서는 human 승인에 따라 로컬 helper 세션이 이 기록을 담은 commit을 bot 신원으로 push해 마지막 push 주체를 바꿨다. cloud 세션 branch를 넘겨받을 때의 지속적인 처리 방식은 바로 다음 항목의 human 결정을 따른다. 진단 과정과 선택지는 [cloud 세션이 push한 branch의 PR을 승인할 수 없는 경우](../troubleshooting/cloud-session-last-push-approval.md)에 있다.
   - 2026-11-30 human 결정(넘겨받기 절차): cloud 세션과 로컬 helper 세션의 GitHub 신원은 분리한 채로 둔다. `lawliet62`로 통일하면 code owner가 어떤 PR도 승인할 수 없다. bot으로 통일하려면 cloud 환경에 bot의 장기 자격 증명을 둬야 하는데, 이는 helper가 키를 저장하지 않도록 한 설계를 뒤집는다. 대신 로컬 helper 세션은 cloud 세션이 push한 branch로 PR을 열면, 승인을 요청하기 전에 내용이 바뀌는 commit을 하나 이상 bot 신원으로 push한다. 이 commit은 리뷰에서 나온 개선처럼 PR 범위 안의 실제 변경이어야 한다. PR #140에서 빈 commit은 승인 차단을 풀지 못했다. 넣을 변경이 없으면 임의 내용을 만들지 않고 human에게 보고한다. 이후 human 계정의 push가 다시 생기면 같은 절차를 반복한다. cloud 세션의 추가 push와 GitHub 화면의 "Update branch"가 여기에 해당한다. 그래서 cloud 세션은 넘긴 branch에 추가 push가 필요하면 그 사실을 human에게 함께 보고한다.
2. **cloud 세션의 worktree와 branch**: cloud container는 세션 하나에 격리되므로 worktree를 만들지 않는다. 하네스가 지정한 branch를 이름을 바꾸지 않고 쓴다.
3. **SessionStart Hook**: `--hook` 모드에서 `CLAUDE_CODE_REMOTE=true`이면 아무것도 조회·기록·출력하지 않고 종료한다. cloud container는 일회성이라 정리할 worktree가 없다. Hook 수는 ADR 0024대로 하나다.
4. **project skill `api-contract-sync`**: [API contract](../api-contract.md)의 변경 순서를 `.claude/skills/api-contract-sync/SKILL.md`로 둔다. 순서가 고정된 기계적 절차이고 [순서 drift 사례](../troubleshooting/openapi-property-order.md)가 있었다. 설계 판단은 대신하지 않는다. 절차의 source of truth는 계속 `docs/api-contract.md`다.
5. **MCP 서버 context7**: `.mcp.json`에 원격 HTTP 서버 `https://mcp.context7.com/mcp`를 등록한다. 라이브러리 문서 조회용이며 API key 없이 쓴다. `.claude/settings.json`의 `enabledMcpjsonServers: ["context7"]`로 승인 prompt 없이 활성화하므로, 이 저장소의 모든 세션에서 외부 전송 경로가 기본으로 열린다. 조회 질의(라이브러리 이름과 주제)가 외부 서비스로 전송된다. 코드나 사용자 데이터를 보내라는 지시는 두지 않는다. 데이터베이스 MCP는 운영 DB에 닿을 수 있는 경로를 기본값으로 두는 위험에 비해 이득이 작아 추가하지 않는다.
6. **plugin 비활성화**: `.claude/settings.json`의 `enabledPlugins`에서 이 저장소와 무관한 plugin과 `superpowers`를 끈다. 계정 설정은 바꾸지 않으므로 다른 저장소에는 영향이 없다. `github`와 `engineering`은 GitHub MCP를 포함해 결정 1과 `AGENTS.md`가 허용하지 않는 인증 경로가 되므로 함께 끈다. `claude-code-setup`, `frontend-design`, `security-guidance`, `modern-web-guidance`는 유지한다.
7. **migration 불변 검사**: CI의 `validate` job이 pull request에서 base commit과 비교해, base에 있던 `V*__*.sql`이 수정·삭제·rename되면 실패시킨다. Hook이 아닌 CI 검사로 두어 다른 agent와 사람의 변경에도 적용한다. 따라서 ADR 0024의 "도구 호출 차단에 Hook을 쓰지 않는다"는 결정을 바꾸지 않는다.

## 대안과 영향

- cloud 세션의 PR도 human 신원으로 허용하는 안은 merge마다 ruleset bypass가 필요해 승인 게이트를 약화하므로 택하지 않았다. 그 대가로 cloud 세션의 작업은 PR 생성과 CI 확인을 로컬 세션에 넘겨야 끝나며, cloud 세션 commit은 bot 작성자가 아니다.
- plugin 비활성화를 계정 설정에서 하면 다른 저장소에도 영향을 준다. project 설정에 두면 이 저장소에서만 끈다.
- migration 검사를 PreToolUse Hook으로 두면 Claude Code에만 적용되고 ADR 0024를 바꿔야 해 택하지 않았다.

## 적용 후 관찰과 남은 가정

2026-11-30 같은 cloud 세션이 이 branch의 설정으로 다시 시작됐을 때 다음을 관찰했다(Default 환경, `allow_mcp_servers: true`).

- **plugin 비활성화(결정 6)는 cloud 세션에 적용되지 않았다.** 끄기로 한 plugin(`engineering`, `exa`, `marketing`, `productivity` 등)의 MCP 서버가 계속 로드되고 연결을 시도했다. project `enabledPlugins`는 계정에서 동기화된 plugin을 cloud 세션에서 끄지 못한다. 로컬 CLI 세션에서 적용되는지는 확인하지 않았다.
- **context7(결정 5)은 cloud 세션에서 연결되지 않았다.** `enabledMcpjsonServers` 덕분에 승인 prompt 없이 연결을 시도했지만, proxy가 403(`no rule or network setting allows this host`)으로 거부했다. 환경의 `allow_mcp_servers`는 `.mcp.json`에 등록한 서버 호스트를 허용하지 않는다. human 승인으로 같은 날 Default cloud 환경의 허용 호스트에 `mcp.context7.com`을 추가했고, 이후 연결과 문서 조회가 동작했다. 다른 cloud 환경에서 쓰려면 같은 허용이 필요하다. 로컬 세션에는 이 제한이 없다.
- 남은 가정: `CLAUDE_CODE_REMOTE` 환경 변수는 cloud 세션에서 `true`로 관찰했으며, 공식 문서와 대조하지는 않았다.

설정은 로컬 세션에서의 효과와 의도를 기록하기 위해 유지한다. cloud 세션의 plugin 정리는 저장소 밖 설정(계정의 plugin 설정)이므로 human이 별도로 결정한다.
