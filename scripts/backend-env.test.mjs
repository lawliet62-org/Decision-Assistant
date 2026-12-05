import { test } from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { backendEnvironment } from "./backend-env.mjs";

function tempDirectory(t) {
  const directory = mkdtempSync(join(tmpdir(), "decision-env-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  return directory;
}

test("backend에만 파일 설정을 전달하고 명시적 실행 환경을 우선한다", (t) => {
  const file = join(tempDirectory(t), ".env");
  writeFileSync(file, 'DECISION_ASSISTANT_AI_ENABLED=true\nLABEL="한글 값 # 유지"\nSPRING_PROFILES_ACTIVE=local\n');
  const inherited = { DECISION_ASSISTANT_AI_ENABLED: "false" };
  assert.deepEqual(backendEnvironment(["bootRun"], inherited, file), {
    DECISION_ASSISTANT_AI_ENABLED: "false", LABEL: "한글 값 # 유지", SPRING_PROFILES_ACTIVE: "local",
  });
  assert.deepEqual(inherited, { DECISION_ASSISTANT_AI_ENABLED: "false" });
  for (const task of ["test", "integrationTest", "build"]) {
    assert.equal(backendEnvironment([task], inherited, file), inherited);
  }
  assert.equal(backendEnvironment(["bootRun"], { SPRING_PROFILES_ACTIVE: "custom" }, file).SPRING_PROFILES_ACTIVE, "custom");
});

test("파일이 없으면 local 기본값을 사용하고 읽기 오류는 숨기지 않는다", (t) => {
  const directory = tempDirectory(t);
  assert.deepEqual(backendEnvironment(["bootRun"], {}, join(directory, "missing")), { SPRING_PROFILES_ACTIVE: "local" });
  assert.throws(() => backendEnvironment(["bootRun"], {}, directory), /backend\/\.env를 읽지 못했습니다/);
});

test("우선순위는 실행 환경변수, 파일, 기본값 순이다", (t) => {
  // docs/development.md 로컬 설정: 우선순위는 실행 환경변수 → 파일 → 기본값이다.
  const file = join(tempDirectory(t), ".env");
  writeFileSync(file, "SPRING_PROFILES_ACTIVE=local,offline\nONLY_IN_FILE=file\n");
  assert.equal(backendEnvironment(["bootRun"], {}, file).SPRING_PROFILES_ACTIVE, "local,offline", "파일 값이 기본값보다 우선한다");
  // 빈 문자열도 명시적으로 준 실행 환경 값이다. 기본값으로 바꾸지 않는다.
  assert.equal(backendEnvironment(["bootRun"], { SPRING_PROFILES_ACTIVE: "" }, file).SPRING_PROFILES_ACTIVE, "");
  assert.equal(backendEnvironment(["bootRun"], { ONLY_IN_FILE: "env" }, file).ONLY_IN_FILE, "env");
  assert.equal(backendEnvironment(["clean", "bootRun"], {}, file).ONLY_IN_FILE, "file", "여러 task 중 bootRun이 있으면 주입한다");
  writeFileSync(file, "");
  assert.deepEqual(backendEnvironment(["bootRun"], { PATH: "/bin" }, file), { PATH: "/bin", SPRING_PROFILES_ACTIVE: "local" });
});
