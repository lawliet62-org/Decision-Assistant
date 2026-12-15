# cloud 세션에서 전체 검증을 실행하려 할 때 막히는 지점

Claude Code cloud 세션(`CLAUDE_CODE_REMOTE=true`)의 container에서 `npm run check`와 e2e를 실행하려 하면 코드와 무관한 환경 문제 세 가지가 차례로 나타난다. 각각 증상이 코드 결함처럼 보이지만 원인은 container 구성이다. 2026-12-04 테스트 보완 작업에서 관찰했다(Default 환경, 4 CPU, Docker 29.9.3, Node.js 22.23.5).

## 요약

| 증상 | 실제 원인 | 조치 | 상태 |
|---|---|---|---|
| `integrationTest`가 Testcontainers 시작에서 실패 | Docker daemon이 실행 중이 아님 | `dockerd`를 백그라운드로 시작 | 해결 |
| Gradle이 의존성을 받다가 "Could not resolve"로 실패 | Maven Central 응답 일부가 HTTP 429 | 같은 명령을 재시도해 cache를 채운 뒤 `--offline` | 부분 해결(원인 미확정) |
| e2e가 "Executable doesn't exist … chromium_headless_shell-1234"로 실패 | 미리 설치된 Chromium revision이 프로젝트의 Playwright와 다름 | 추적하지 않는 Playwright 설정으로 실행 파일 경로 지정 | 우회 |

## 1. Docker daemon

- 증상: `./backend/gradlew -p backend integrationTest`가 Testcontainers의 Docker 환경 탐지에서 실패한다.
- 확인: `docker info`가 daemon 연결 오류를 낸다. Docker CLI와 daemon binary는 설치돼 있다.
- 조치: `nohup dockerd > <세션 임시 디렉터리>/dockerd.log 2>&1 &`로 시작한 뒤 `docker info`가 성공할 때까지 기다린다. `postgres:17-alpine` image는 첫 실행에서 받는다.
- 주의: 세션 worker가 다시 시작되면(사용량 제한 뒤 재개 등) daemon이 내려가 있다. 받아 둔 image는 남는다. integration test를 다시 실행하기 전에 `docker info`부터 확인한다.

## 2. Maven Central의 HTTP 429

- 증상: 처음 실행한 Gradle build가 의존성 해석 단계에서 실패한다. 실패하는 artifact가 실행마다 달라 특정 의존성의 문제처럼 보이지 않는다.
- 확인된 사실: 같은 명령을 반복하면 Gradle cache에 쌓인 항목 수가 실행마다 늘었다(81 → 105 → 115 → 138 → 154 → 157). 7번째 실행에서 성공했다. Gradle은 한 build 안에서 저장소 요청이 실패하면 그 저장소를 남은 build 동안 쓰지 않으므로, 일부 요청만 실패해도 build 전체가 실패한다.
- 추정: 세션의 outbound proxy를 거친 요청에 Maven Central이 요청량 제한(429)을 건 것으로 본다. 제한의 기준(IP 공유 여부, 시간당 한도)은 확인하지 못했다.
- 조치: 동시 요청을 줄이고 재시도 횟수를 늘려 같은 명령을 성공할 때까지 반복했다.

  ```bash
  ./backend/gradlew -p backend --no-daemon --max-workers=1 \
    -Dorg.gradle.internal.repository.max.tentatives=8 \
    -Dorg.gradle.internal.repository.initial.backoff=1500 \
    test integrationTest
  ```

  cache가 채워진 뒤에는 `--offline`을 붙여 네트워크를 쓰지 않는다. 이후 실행은 429와 무관하다.
- 하지 않은 것: 저장소 밖 Gradle 설정(`~/.gradle/init.d`)으로 mirror 저장소를 추가하는 방법은 세션의 권한 정책이 거부했고, 우회하지 않았다. 의존성 출처를 바꾸는 선택이므로 필요하면 human이 환경 설정(setup script 또는 허용 호스트)으로 결정한다.
- 다음 진단 범위: 환경의 setup script에서 의존성을 미리 받아 두면 세션마다 반복되는지 확인할 수 있다(미실행).

## 3. Playwright Chromium revision

- 증상: `npm --prefix frontend run test:e2e`가 다음 오류로 모든 test에서 실패한다.

  ```text
  Error: browserType.launch: Executable doesn't exist at /opt/pw-browsers/chromium_headless_shell-1234/chrome-headless-shell-linux64/chrome-headless-shell
  ```

- 원인: container에는 Chromium이 `/opt/pw-browsers/chromium-1243`으로 미리 설치돼 있고, 프로젝트의 `@playwright/test`(1.62.1)는 revision 1234를 찾는다. 안내문은 `npx playwright install`을 권하지만 cloud 세션에서는 실행하지 않는다(미리 설치된 browser를 쓰도록 구성된 환경이다).
- 조치: 저장소 설정은 바꾸지 않고, 추적하지 않는 설정 파일을 만들어 실행 파일 경로만 지정한다. 파일은 `.git/info/exclude`에 등록해 stage되지 않게 한다.

  ```ts
  // frontend/playwright.cloud.config.ts (commit하지 않는다)
  import base from "./playwright.config";

  const launchOptions = { executablePath: "/opt/pw-browsers/chromium" };
  export default {
    ...base,
    use: { ...base.use, trace: "off" as const, launchOptions },
    projects: (base.projects ?? []).map(project => ({ ...project, use: { ...project.use, launchOptions } })),
  };
  ```

  실행: `cd frontend && npx playwright test -c playwright.cloud.config.ts --trace off --reporter=line`
- 한계: 설치된 Chromium(1243)은 CI가 쓰는 revision(1234)과 다르다. cloud 세션의 e2e 통과는 CI `validate`의 e2e 통과를 대신하지 않는다.
- 부작용: 이 파일이 `frontend/`에 있으면 `npm run lint`가 warning 1건을 낸다(error 아님). 저장소 파일의 문제가 아니다.

## 함께 지킬 것

- 같은 container에서 Gradle을 동시에 실행하지 않는다([겹친 Gradle 테스트의 결과 파일 충돌](parallel-gradle-test-output.md)). subagent를 병렬로 쓸 때는 `flock <잠금 파일> ./backend/gradlew …` 형식으로 실행하게 해 직렬화했다. backend 검증과 frontend e2e는 서로 다른 자원을 쓰므로 병행할 수 있었다.
- UI 화면 모음 촬영(`playwright.docs.config.ts`)은 cloud container에서 실행하면 화면 변경이 없어도 이미지 51개가 바뀐다(글꼴 등 렌더링 환경 차이로 추정, 원인 미확인). 호환성 확인용으로만 실행하고 결과 이미지는 commit하지 않는다.
- 참고 시간: 이 container에서 backend `test integrationTest`는 약 13분, e2e 139건은 약 3분 20초가 걸렸다. CI `validate`의 20분 제한과 직접 비교할 수는 없다(CPU 수와 cache 상태가 다르다).
