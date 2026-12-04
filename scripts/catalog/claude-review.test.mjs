import assert from "node:assert/strict";
import fs from "node:fs";
import test from "node:test";
import { allowedHosts, branchName, claudeArgs, inspectPatch, inspectResult, isEditable, prBody } from "./claude-review.mjs";

const manifest = JSON.parse(fs.readFileSync(new URL("../../backend/src/main/resources/catalog/earbuds.json", import.meta.url), "utf8"));
const patchFor = (path, extra = "") => `diff --git a/${path} b/${path}
${extra}index 1111111..2222222 100644
--- a/${path}
+++ b/${path}
@@ -1 +1 @@
-a
+b
`;

test("WebFetch는 manifest의 공식 판매·사양 출처 host만 허용한다", () => {
  const hosts = allowedHosts(manifest);
  assert.ok(hosts.includes("qcystore.co.kr"));
  assert.ok(hosts.includes("www.apple.com"));
  assert.ok(hosts.every(host => /^[a-z0-9.-]+$/.test(host) && !host.startsWith("*")));
  assert.throws(() => allowedHosts([{ id: "x", purchaseUrl: "http://plain.example/p", facts: [] }]), /https/);
});

test("Claude 인자는 모델·turn·비용 상한을 두고 Bash·웹 검색 없이 허용 규칙만 실행한다", () => {
  const args = claudeArgs(manifest);
  assert.match(args, /^--model claude-opus-5-5$/m);
  assert.match(args, /^--max-turns 40$/m);
  assert.match(args, /^--max-budget-usd 6$/m);
  assert.match(args, /^--permission-mode dontAsk$/m);
  const tools = /^--tools "([^"]+)"$/m.exec(args)[1].split(",");
  assert.deepEqual(tools, ["Read", "Glob", "Grep", "Edit", "Write", "WebFetch"]);
  const allowed = /^--allowedTools "([^"]+)"$/m.exec(args)[1].split(",");
  assert.ok(allowed.every(rule => /^Edit\(\.\/[^)]+\)$/.test(rule) || /^WebFetch\(domain:[a-z0-9.-]+\)$/.test(rule)), "bare Read·Edit·WebFetch 허용 없음");
  const denied = /^--disallowedTools "([^"]+)"$/m.exec(args)[1].split(",");
  for (const rule of ["Bash", "WebSearch", "Read(./.git/**)", "Edit(./.github/**)"]) assert.ok(denied.includes(rule), rule);
  assert.match(args, /^--append-system-prompt-file \.github\/claude\/catalog-review\.md$/m);
  assert.ok(fs.existsSync(new URL("../../.github/claude/catalog-review.md", import.meta.url)));
  const schema = JSON.parse(/^--json-schema '(.+)'$/m.exec(args)[1]);
  assert.deepEqual(schema.required, ["changed", "title", "body", "summary"]);
});

test("수정 허용 경로는 manifest와 카탈로그 문서 일부뿐이다", () => {
  for (const path of ["backend/src/main/resources/catalog/earbuds.json",
    "docs/evaluations/catalog-review-2026-12-08/README.md", "docs/catalog-operations.md"]) assert.ok(isEditable(path), path);
  for (const path of [".github/workflows/ci.yml", ".github/claude/catalog-review.md", "scripts/catalog/check-sources.mjs", "scripts/catalog/claude-review.mjs",
    "AGENTS.md", "backend/AGENTS.md", "docs/evaluations/AGENTS.md", "package.json", "backend/build.gradle", "docs/decisions/0026-x.md",
    "docs/evaluations/../../.github/x", "/etc/passwd", "backend/src/main/java/com/decisionassistant/guidance/OfficialProductParser.java",
    "backend/src/test/java/com/decisionassistant/guidance/OfficialProductParserTest.java", "backend/src/main/resources/application.yaml", ""]) assert.ok(!isEditable(path), path);
});

test("patch 검사는 허용 경로 밖·binary·mode·rename 우회를 거절한다", () => {
  assert.deepEqual(inspectPatch(patchFor("backend/src/main/resources/catalog/earbuds.json")).problems, []);
  assert.ok(inspectPatch(patchFor(".github/workflows/ci.yml")).problems.some(p => p.includes(".github/workflows/ci.yml")));
  const rename = `diff --git a/docs/evaluations/a.md b/docs/evaluations/a.md
similarity index 100%
rename from docs/evaluations/a.md
rename to scripts/catalog/claude-review.mjs
`;
  assert.ok(inspectPatch(rename).problems.some(p => p.includes("scripts/catalog/claude-review.mjs")));
  assert.ok(inspectPatch(patchFor("docs/evaluations/run.sh", "new file mode 100755\n")).problems.some(p => p.includes("mode")));
  assert.ok(inspectPatch(patchFor("docs/evaluations/link", "new file mode 120000\n")).problems.some(p => p.includes("mode")));
  assert.deepEqual(inspectPatch(patchFor("docs/evaluations/new.md", "new file mode 100644\n")).problems, []);
  assert.ok(inspectPatch("diff --git a/docs/evaluations/x.png b/docs/evaluations/x.png\nGIT binary patch\n").problems.some(p => p.includes("binary")));
  assert.ok(inspectPatch("").problems.length > 0);
  assert.ok(inspectPatch(patchFor("docs/evaluations/a.md") + "x".repeat(600 * 1024)).problems.some(p => p.includes("너무")));
});

test("PR 결과는 변경 표시·한 줄 제목·출처 URL이 있는 본문이어야 한다", () => {
  const ok = { changed: true, title: "ops: 카탈로그 정기 점검 제안", body: "근거: https://qcystore.co.kr/product/detail.html?product_no=994", summary: "" };
  assert.deepEqual(inspectResult(ok), []);
  assert.ok(inspectResult({ ...ok, changed: false }).length > 0);
  assert.ok(inspectResult({ ...ok, title: "a\nb" }).length > 0);
  assert.ok(inspectResult({ ...ok, title: "x".repeat(101) }).length > 0);
  assert.ok(inspectResult({ ...ok, body: "출처 없음" }).length > 0);
  assert.ok(inspectResult(null).length > 0);
  assert.match(prBody(ok, "https://github.com/o/r/actions/runs/1"), /Claude Code 예약 점검\]\(https:\/\/github\.com\/o\/r\/actions\/runs\/1\)/);
});

test("branch 이름은 type/short-kebab 규칙과 점검 접두사를 따른다", () => {
  assert.equal(branchName(new Date("2026-12-08T09:30:00Z"), 7), "ops/catalog-review-2026-12-08-7");
  assert.match(branchName(new Date(), 1), /^[a-z]+\/[a-z0-9-]+$/);
  assert.throws(() => branchName(new Date(), Number.NaN));
});

test("수정 허용 경로 판정은 접두사 우회와 비정규 경로를 거절한다", () => {
  assert.ok(isEditable("docs/troubleshooting/catalog-x.md"));
  assert.ok(isEditable("docs/evaluations/a/b/c.md"));
  for (const path of ["docs/evaluationsX/a.md", "docs/evaluations", "docs/evaluations/./a.md", "docs/evaluations//a.md", "docs/evaluations/a/..",
    "docs/troubleshooting/CLAUDE.md", "backend/src/main/resources/catalog/earbuds.json/", "./docs/catalog-operations.md", null, undefined, 1]) {
    assert.equal(isEditable(path), false, String(path));
  }
});

test("patch 검사는 해석할 수 없는 머리글과 copy·mode 변경도 거절한다", () => {
  const spaced = "diff --git a/docs/evaluations/a b.md b/docs/evaluations/a b.md\n";
  assert.ok(inspectPatch(spaced).problems.includes("해석할 수 없는 diff 머리글"));
  const quoted = 'diff --git "a/docs/evaluations/\\355\\225\\234.md" "b/docs/evaluations/\\355\\225\\234.md"\n';
  assert.ok(inspectPatch(quoted).problems.includes("해석할 수 없는 diff 머리글"));
  const copy = `diff --git a/docs/evaluations/a.md b/docs/evaluations/b.md
similarity index 100%
copy from docs/evaluations/a.md
copy to .github/workflows/ci.yml
`;
  assert.ok(inspectPatch(copy).problems.includes("허용되지 않는 경로: .github/workflows/ci.yml"));
  const chmod = "diff --git a/docs/evaluations/a.md b/docs/evaluations/a.md\nold mode 100644\nnew mode 100755\n";
  assert.deepEqual(inspectPatch(chmod).problems, ["허용되지 않는 파일 mode: new mode 100755"]);
  const binary = "diff --git a/docs/evaluations/x.png b/docs/evaluations/x.png\nBinary files a/docs/evaluations/x.png and b/docs/evaluations/x.png differ\n";
  assert.ok(inspectPatch(binary).problems.includes("binary 변경은 허용하지 않습니다"));
  const crlf = patchFor("docs/catalog-operations.md").replace(/\n/g, "\r\n");
  assert.deepEqual(inspectPatch(crlf), { paths: ["docs/catalog-operations.md"], problems: [] });
  const two = patchFor("docs/evaluations/b.md") + patchFor("docs/evaluations/a.md");
  assert.deepEqual(inspectPatch(two).paths, ["docs/evaluations/a.md", "docs/evaluations/b.md"]);
  assert.deepEqual(inspectPatch("").problems, ["변경된 파일이 없습니다"]);
  const limit = patchFor("docs/evaluations/a.md");
  assert.deepEqual(inspectPatch(limit + "x".repeat(512 * 1024 - Buffer.byteLength(limit))).problems, [], "정확히 512 KiB는 허용한다");
  assert.ok(inspectPatch(limit + "x".repeat(512 * 1024 - Buffer.byteLength(limit) + 1)).problems.includes("patch가 너무 큽니다"));
});

test("PR 결과 검사는 공백 제목·긴 본문·문자열 아닌 본문을 거절한다", () => {
  const ok = { changed: true, title: "ops: 점검", body: "https://x.example", summary: "" };
  assert.deepEqual(inspectResult(ok), []);
  assert.deepEqual(inspectResult({ ...ok, title: "   " }), ["PR 제목 형식 오류"]);
  assert.deepEqual(inspectResult({ ...ok, title: "a\rb" }), ["PR 제목 형식 오류"]);
  assert.deepEqual(inspectResult({ ...ok, title: "x".repeat(100) }), []);
  assert.deepEqual(inspectResult({ ...ok, body: `https://x ${"y".repeat(20000)}` }), ["PR 본문 형식 오류"]);
  assert.deepEqual(inspectResult({ ...ok, body: "http://plain.example" }), ["PR 본문에 출처 URL이 없습니다"]);
  assert.deepEqual(inspectResult({ ...ok, body: 1 }), ["PR 본문 형식 오류"]);
  assert.deepEqual(inspectResult("x"), ["Claude 결과가 없습니다"]);
  assert.match(prBody({ body: "  본문  \n" }, "u"), /^본문\n\n---\n/);
});

test("branch 번호는 1 이상의 정수만, 허용 host는 소문자로 정렬·중복 제거한다", () => {
  for (const runNumber of [0, -1, 1.5, "3"]) assert.throws(() => branchName(new Date("2026-12-08T00:00:00Z"), runNumber), /run number/, String(runNumber));
  assert.equal(branchName(new Date("2026-12-31T23:59:59Z"), 12), "ops/catalog-review-2026-12-31-12", "UTC 날짜를 쓴다");
  assert.deepEqual(allowedHosts([
    { id: "a", purchaseUrl: "https://Shop.Example/p", facts: [{ evidence: { sourceUrl: "https://spec.example/a" } }, { evidence: {} }] },
    { id: "b", purchaseUrl: "https://shop.example/q" },
  ]), ["shop.example", "spec.example"]);
  assert.throws(() => allowedHosts([{ id: "x", purchaseUrl: "not a url" }]));
  assert.throws(() => allowedHosts([{ id: "x", facts: [{ evidence: { sourceUrl: "ftp://files.example/a" } }] }]), /https가 아닌 등록 출처: x/);
});
