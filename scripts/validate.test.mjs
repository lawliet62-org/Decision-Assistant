// validate.mjs는 test 파일을 수동 목록으로 실행한다. 새 *.test.mjs를 목록에 넣지 않으면 `npm run check`와 CI가
// 그 테스트를 조용히 건너뛰므로, 목록과 실제 파일을 대조한다. validate.mjs는 import하면 검증 명령을 실행하므로 원문만 읽는다.
import assert from "node:assert/strict";
import { readdirSync, readFileSync, existsSync } from "node:fs";
import { join, relative, sep } from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

const root = fileURLToPath(new URL("../", import.meta.url));
const validate = readFileSync(new URL("./validate.mjs", import.meta.url), "utf8");

function testFiles(directory) {
  return readdirSync(directory, { withFileTypes: true }).flatMap(entry => {
    const path = join(directory, entry.name);
    if (entry.isDirectory()) return entry.name === "node_modules" ? [] : testFiles(path);
    return entry.name.endsWith(".test.mjs") ? [relative(root, path).split(sep).join("/")] : [];
  });
}

const registered = [...validate.matchAll(/"(scripts\/[^"]+\.test\.mjs)"/g)].map(match => match[1]);

test("scripts 아래의 모든 *.test.mjs가 validate.mjs에 등록돼 있다", () => {
  const files = testFiles(join(root, "scripts")).sort();
  assert.ok(files.length > 0);
  const missing = files.filter(file => !registered.includes(file));
  assert.deepEqual(missing, [], `validate.mjs의 node --test 목록에 추가하세요: ${missing.join(", ")}`);
});

test("validate.mjs에 등록된 test 파일은 실제로 있고 한 번만 실행된다", () => {
  assert.ok(registered.length > 0, "등록된 test 파일을 찾지 못했습니다. validate.mjs 목록 형식이 바뀌었으면 이 테스트를 갱신하세요.");
  for (const file of registered) assert.ok(existsSync(join(root, file)), `없는 test 파일이 등록돼 있습니다: ${file}`);
  const duplicates = registered.filter((file, index) => registered.indexOf(file) !== index);
  assert.deepEqual(duplicates, []);
});

test("deploy의 Python 테스트는 CI가 test_*.py 패턴으로 찾는다", () => {
  const ci = readFileSync(join(root, ".github/workflows/ci.yml"), "utf8");
  assert.match(ci, /python3 -m unittest discover -s deploy -p 'test_\*\.py'/);
  const pythonTests = readdirSync(join(root, "deploy")).filter(name => /^test_.*\.py$/.test(name));
  assert.ok(pythonTests.length > 0);
  // discover는 package가 아닌 하위 디렉터리를 찾지 않으므로 deploy 바로 아래에 둔다.
  const nested = readdirSync(join(root, "deploy"), { withFileTypes: true }).filter(entry => entry.isDirectory())
    .flatMap(entry => readdirSync(join(root, "deploy", entry.name)).filter(name => /^test_.*\.py$/.test(name)).map(name => `${entry.name}/${name}`));
  assert.deepEqual(nested, []);
});
