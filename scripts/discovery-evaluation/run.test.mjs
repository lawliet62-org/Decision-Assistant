// run.mjs는 수동 Dev 실험 runner라 import하면 바로 실행된다. 서버 기동·API 호출 전 단계의 입력 거부만 별도 process로 확인한다.
// 아래 사례는 모두 네트워크 요청·backend/.env 읽기·결과 디렉터리 생성 전에 실패해야 한다.
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { existsSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const SCRIPT = fileURLToPath(new URL("./run.mjs", import.meta.url));

test("명시적 실행 인자와 안전한 생성 간격이 없으면 아무것도 만들지 않고 거절한다", (t) => {
  const directory = mkdtempSync(join(tmpdir(), "discovery-run-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  const output = join(directory, "out");
  const live = ["--execute-live", "--variant", "a", "--jar", join(directory, "missing.jar"), "--output", output];
  const cases = [
    [[], /명시적 실행 필요/],
    [live.filter(arg => arg !== "--execute-live"), /명시적 실행 필요/],
    [["--execute-live", "--variant", "b", "--jar", "x.jar", "--output", output], /명시적 실행 필요/],
    [["--execute-live", "--variant", "baseline", "--output", output], /명시적 실행 필요/],
    [["--execute-live", "--variant", "baseline", "--jar", "x.jar"], /명시적 실행 필요/],
    [[...live, "--min-interval-ms", "12999"], /생성 간격은 13000ms 이상 정수/],
    [[...live, "--min-interval-ms", "13000.5"], /생성 간격은 13000ms 이상 정수/],
    [[...live, "--min-interval-ms", "abc"], /생성 간격은 13000ms 이상 정수/],
  ];
  for (const [args, pattern] of cases) {
    const result = spawnSync(process.execPath, [SCRIPT, ...args], { cwd: directory, encoding: "utf8", timeout: 10000 });
    assert.equal(result.status, 1, `${args.join(" ")}\n${result.stderr}`);
    assert.match(result.stderr, pattern, args.join(" "));
    assert.equal(existsSync(output), false, args.join(" "));
  }
});
