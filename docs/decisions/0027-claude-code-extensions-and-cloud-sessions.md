# ADR 0027: Claude Code 확장 구성과 cloud 세션 운영

- Status: Accepted
- Date: 2026-11-30
- Decision: human이 2026-11-30에 cloud 세션의 GitHub 인증 경로, worktree·branch 예외, project skill·MCP 서버 추가, 무관한 plugin 비활성화(`superpowers` 포함), 기존 migration 불변 CI 검사를 승인했다. [ADR 0024](0024-claude-code-harness.md)를 보완하며 대체하지 않는다.

## 배경

2026-11-30 Claude Code cloud 세션에서 하네스 구성을 점검하면서 다음을 확인했다.

- `AGENTS.md`는 GitHub 인증을 Windows 경로의 helper(`agent.ps1`)로만 허용한다. cloud container에는 이 helper가 없어 규칙상 push와 PR 생성이 불가능했다. SessionStart Hook(`cleanup-merged-worktrees.mjs --hook`)도 매 세션 "PR 조회에 실패" 메시지를 내고 `.git/worktree-cleanup.log`에 기록했다.
- cloud 세션은 하네스가 branch를 지정하고 그 branch로만 push하게 한다. `CLAUDE.md`의 worktree 생성과 branch 이름 변경 규칙과 충돌한다.
- 계정에 동기화된 plugin 23개가 이 저장소 세션에도 로드됐다. 대부분 이 저장소와 무관했고 MCP 서버 약 30개가 연결에 실패했다. `superpowers`는 모든 작업에 자체 brainstorming·worktree·subagent·리뷰 절차를 요구해 `CLAUDE.md`의 리드·`implementer`·`reviewer` 운영과 겹쳤다.
- 의존성이 최신 major 버전(Spring Boot 4.1, Spring AI 2.0, Next.js 16.4, Tailwind 4)이라 모델의 기억과 실제 API가 어긋날 가능성이 높다.
- "기존 Flyway migration을 수정하지 않는다"는 규칙은 지시문으로만 강제됐다. Testcontainers는 빈 DB에서 시작하므로 기존 migration을 고쳐도 테스트가 통과할 것으로 추정했다.

## 결정

1. **cloud 세션의 GitHub 인증**: `CLAUDE_CODE_REMOTE=true`인 세션은 세션이 제공하는 이 repository 범위의 GitHub 프록시(`gh api`, `git fetch`·`push`)만 쓴다. commit 작성자는 세션 설정을 그대로 쓰며 bot 작성자를 적용하지 않는다. 로컬 세션의 helper 전용 규칙, 다른 인증 경로 금지, 비밀값 취급 규칙은 바꾸지 않는다.
2. **cloud 세션의 worktree와 branch**: cloud container는 세션 하나에 격리되므로 worktree를 만들지 않는다. 하네스가 지정한 branch를 이름을 바꾸지 않고 쓴다.
3. **SessionStart Hook**: `--hook` 모드에서 `CLAUDE_CODE_REMOTE=true`이면 아무것도 조회·기록·출력하지 않고 종료한다. cloud container는 일회성이라 정리할 worktree가 없다. Hook 수는 ADR 0024대로 하나다.
4. **project skill `api-contract-sync`**: [API contract](../api-contract.md)의 변경 순서를 `.claude/skills/api-contract-sync/SKILL.md`로 둔다. 순서가 고정된 기계적 절차이고 [순서 drift 사례](../troubleshooting/openapi-property-order.md)가 있었다. 설계 판단은 대신하지 않는다. 절차의 source of truth는 계속 `docs/api-contract.md`다.
5. **MCP 서버 context7**: `.mcp.json`에 원격 HTTP 서버 `https://mcp.context7.com/mcp`를 등록한다. 라이브러리 문서 조회용이며 API key 없이 쓴다. `.claude/settings.json`의 `enabledMcpjsonServers: ["context7"]`로 승인 prompt 없이 활성화하므로, 이 저장소의 모든 세션에서 외부 전송 경로가 기본으로 열린다. 조회 질의(라이브러리 이름과 주제)가 외부 서비스로 전송된다. 코드나 사용자 데이터를 보내라는 지시는 두지 않는다. 데이터베이스 MCP는 운영 DB에 닿을 수 있는 경로를 기본값으로 두는 위험에 비해 이득이 작아 추가하지 않는다.
6. **plugin 비활성화**: `.claude/settings.json`의 `enabledPlugins`에서 이 저장소와 무관한 plugin과 `superpowers`를 끈다. 계정 설정은 바꾸지 않으므로 다른 저장소에는 영향이 없다. `github`와 `engineering`은 GitHub MCP를 포함해 결정 1과 `AGENTS.md`가 허용하지 않는 인증 경로가 되므로 함께 끈다. `claude-code-setup`, `frontend-design`, `security-guidance`, `modern-web-guidance`는 유지한다.
7. **migration 불변 검사**: CI의 `validate` job이 pull request에서 base commit과 비교해, base에 있던 `V*__*.sql`이 수정·삭제·rename되면 실패시킨다. Hook이 아닌 CI 검사로 두어 다른 agent와 사람의 변경에도 적용한다. 따라서 ADR 0024의 "도구 호출 차단에 Hook을 쓰지 않는다"는 결정을 바꾸지 않는다.

## 대안과 영향

- cloud 세션에서 push·PR을 금지하고 로컬 세션에 넘기는 안도 있었다. 인증 경로가 하나로 유지되지만 cloud 세션의 작업이 완료 조건(commit·push·PR·CI)을 충족할 수 없어 택하지 않았다. 그 대가로 cloud 세션 commit은 bot 작성자가 아니며, 인증 경로가 실행 환경에 따라 둘이 된다.
- plugin 비활성화를 계정 설정에서 하면 다른 저장소에도 영향을 준다. project 설정에 두면 이 저장소에서만 끈다.
- migration 검사를 PreToolUse Hook으로 두면 Claude Code에만 적용되고 ADR 0024를 바꿔야 해 택하지 않았다.

## 검증하지 못한 가정

이 ADR을 작성한 세션에서는 다음을 확인하지 못했다. 다음 세션에서 확인하고, 다르면 이 문서를 갱신한다.

- project `.claude/settings.json`의 `enabledPlugins: false`가 계정에서 동기화된 plugin도 끄는지 여부
- `enabledMcpjsonServers`로 context7이 승인 prompt 없이 로드되는지 여부. 이 cloud 환경은 MCP 서버 호스트를 별도 허용 없이 통과시키도록 설정돼 있다. 다만 등록 전 직접 호출은 proxy가 403으로 막았다.
- `CLAUDE_CODE_REMOTE` 환경 변수는 이 세션에서 `true`로 관찰했다. 공식 문서와 대조하지는 않았다.
