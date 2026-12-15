// 신호 전파와 하위 프로세스 정리는 gradle-wrapper.test.mjs가 fake gradlew로 검증한다. 여기서는 OS 신호 없이 확인할 수 있는
// 종료 결과 전달, 중복 stop, 실행 실패만 본다.
import { test } from "node:test";
import assert from "node:assert/strict";
import { startManagedProcess } from "./managed-process.mjs";

const quiet = { stdio: "ignore" };

test("자연 종료한 프로세스의 종료 코드를 전달하고 종료 뒤 stop은 같은 결과를 돌려준다", async () => {
  const managed = startManagedProcess(process.execPath, ["-e", "process.exit(3)"], quiet);
  const result = await managed.completed;
  assert.deepEqual(result, { code: 3, signal: null });
  assert.deepEqual(await managed.stop(), result);
});

test("stop을 여러 번 불러도 같은 결과를 돌려준다", { timeout: 10000 }, async () => {
  const managed = startManagedProcess(process.execPath, ["-e", "setInterval(() => {}, 1000)"], { ...quiet, shutdownGraceMs: 2000 });
  const [result, again] = await Promise.all([managed.stop("SIGTERM"), managed.stop("SIGINT")]);
  assert.deepEqual(again, result);
  if (process.platform === "win32") assert.notEqual(result.code, 0);
  else assert.deepEqual(result, { code: null, signal: "SIGTERM" });
});

test("종료 중 다시 stop을 불러도 신호를 한 번만 보낸다", { timeout: 10000, skip: process.platform === "win32" }, async () => {
  // 자식은 SIGTERM을 받으면 잠시 뒤 종료하고, 그사이 SIGINT를 받았으면 exit code 3으로 알린다.
  const script = [
    "let interrupted = false;",
    "process.on('SIGINT', () => { interrupted = true; });",
    "process.on('SIGTERM', () => setTimeout(() => process.exit(interrupted ? 3 : 0), 300));",
    "setInterval(() => {}, 1000);",
    "process.stdout.write('ready\\n');",
  ].join(" ");
  const managed = startManagedProcess(process.execPath, ["-e", script], { stdio: ["ignore", "pipe", "ignore"], shutdownGraceMs: 4000 });
  await new Promise(resolve => managed.child.stdout.once("data", resolve));
  const [result, again] = await Promise.all([managed.stop("SIGTERM"), managed.stop("SIGINT")]);
  assert.deepEqual(result, { code: 0, signal: null });
  assert.deepEqual(again, result);
});

test("실행 파일이 없으면 completed가 spawn 오류로 끝난다", async () => {
  const managed = startManagedProcess("decision-assistant-missing-command-for-test", [], quiet);
  await assert.rejects(managed.completed, error => error.code === "ENOENT");
});
