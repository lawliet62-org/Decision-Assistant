// Claude Code 예약 점검 workflow(.github/workflows/catalog-claude-review.yml)의 결정적 보조 단계.
// - claude-args: manifest의 공식 판매·사양 출처 host만 WebFetch로 허용하는 Claude Code 인자를 만든다.
// - check-patch: Claude가 만든 변경이 허용 경로 안의 일반 텍스트 변경인지, PR 제목·본문이 형식에 맞는지 확인한다.
// PR job은 patch를 적용하기 전에 main의 이 파일을 실행하므로 Claude가 수정한 내용은 실행되지 않는다.
import fs from "node:fs";
import process from "node:process";
import { pathToFileURL } from "node:url";

export const MODEL = "claude-opus-5-5";
export const MAX_TURNS = 40;
export const MAX_BUDGET_USD = 6;
export const BRANCH_PREFIX = "ops/catalog-review-";
export const STATUS_DIR = ".catalog-review";
export const MAX_PATCH_BYTES = 512 * 1024;

// Claude가 수정할 수 있는 경로. workflow·지침·스크립트·의존성 정의는 포함하지 않는다.
export const EDITABLE_PATHS = [
  "backend/src/main/resources/catalog/earbuds.json",
  "backend/src/main/java/com/decisionassistant/guidance/**",
  "backend/src/test/java/com/decisionassistant/guidance/**",
  "docs/catalog-operations.md",
  "docs/evaluations/**",
  "docs/troubleshooting/**",
];

export function isEditable(path) {
  if (typeof path !== "string" || !path || path.startsWith("/") || path.split("/").some(part => part === ".." || part === "" || part === ".")) return false;
  if (/(^|\/)(AGENTS|CLAUDE)\.md$/.test(path)) return false;
  return EDITABLE_PATHS.some(rule => rule.endsWith("/**") ? path.startsWith(rule.slice(0, -2)) : path === rule);
}

export function allowedHosts(manifest) {
  const hosts = new Set();
  for (const product of manifest) {
    const urls = [product.purchaseUrl, ...(product.facts ?? []).map(fact => fact.evidence?.sourceUrl)];
    for (const url of urls.filter(Boolean)) {
      const parsed = new URL(url);
      if (parsed.protocol !== "https:") throw new Error(`https가 아닌 등록 출처: ${product.id}`);
      hosts.add(parsed.hostname.toLowerCase());
    }
  }
  return [...hosts].sort();
}

// --tools로 Bash·WebSearch·subagent를 아예 제공하지 않고, dontAsk 모드로 허용 규칙 밖의 호출을 거부한다.
// 작업 디렉터리 밖 읽기는 dontAsk에서 거부된다. .git은 checkout이 남긴 token 설정이 있으므로 읽기도 막는다.
export function claudeArgs(manifest) {
  const allowed = [
    ...EDITABLE_PATHS.map(path => `Edit(./${path})`),
    ...allowedHosts(manifest).map(host => `WebFetch(domain:${host})`),
  ];
  return [
    `--model ${MODEL}`,
    "--effort medium",
    `--max-turns ${MAX_TURNS}`,
    `--max-budget-usd ${MAX_BUDGET_USD}`,
    "--permission-mode dontAsk",
    '--tools "Read,Glob,Grep,Edit,Write,WebFetch"',
    `--allowedTools "${allowed.join(",")}"`,
    '--disallowedTools "Bash,WebSearch,Read(./.git/**),Edit(./.git/**),Edit(./.github/**),Edit(./.claude/**)"',
    "--append-system-prompt-file .github/claude/catalog-review.md",
    `--json-schema '${JSON.stringify(RESULT_SCHEMA)}'`,
  ].join("\n");
}

export const RESULT_SCHEMA = {
  type: "object",
  additionalProperties: false,
  required: ["changed", "title", "body", "summary"],
  properties: {
    changed: { type: "boolean" },
    title: { type: "string", maxLength: 100 },
    body: { type: "string", maxLength: 20000 },
    summary: { type: "string", maxLength: 2000 },
  },
};

// git diff --binary 출력에서 변경 경로를 모으고 허용되지 않는 형태를 거절한다.
export function inspectPatch(patch) {
  const problems = [];
  if (Buffer.byteLength(patch, "utf8") > MAX_PATCH_BYTES) problems.push("patch가 너무 큽니다");
  const paths = new Set();
  for (const line of patch.split(/\r?\n/)) {
    const header = /^diff --git a\/(\S+) b\/(\S+)$/.exec(line);
    if (/^diff --git /.test(line) && !header) problems.push("해석할 수 없는 diff 머리글");
    if (header) { paths.add(header[1]); paths.add(header[2]); }
    for (const prefix of ["rename from ", "rename to ", "copy from ", "copy to "]) if (line.startsWith(prefix)) paths.add(line.slice(prefix.length));
    if (/^(new file mode|deleted file mode|old mode|new mode) /.test(line) && !/ 100644$/.test(line)) problems.push(`허용되지 않는 파일 mode: ${line}`);
    if (/^GIT binary patch$|^Binary files /.test(line)) problems.push("binary 변경은 허용하지 않습니다");
  }
  for (const path of paths) if (!isEditable(path)) problems.push(`허용되지 않는 경로: ${path}`);
  if (paths.size === 0) problems.push("변경된 파일이 없습니다");
  return { paths: [...paths].sort(), problems };
}

export function inspectResult(result) {
  const problems = [];
  if (!result || typeof result !== "object") return ["Claude 결과가 없습니다"];
  if (result.changed !== true) problems.push("Claude 결과가 변경 없음(changed=false)입니다");
  if (typeof result.title !== "string" || !result.title.trim() || result.title.length > 100 || /[\r\n]/.test(result.title)) problems.push("PR 제목 형식 오류");
  if (typeof result.body !== "string" || !result.body.trim() || result.body.length > 20000) problems.push("PR 본문 형식 오류");
  if (typeof result.body === "string" && !/https:\/\//.test(result.body)) problems.push("PR 본문에 출처 URL이 없습니다");
  return problems;
}

export function branchName(date, runNumber) {
  if (!Number.isInteger(runNumber) || runNumber < 1) throw new Error("run number 오류");
  return `${BRANCH_PREFIX}${date.toISOString().slice(0, 10)}-${runNumber}`;
}

export function prBody(result, runUrl) {
  return `${result.body.trim()}

---

이 PR은 [Claude Code 예약 점검](${runUrl})이 만들었습니다. 내용은 외부 페이지와 Claude 판단에 근거하므로, 검토자는 본문의 출처를 직접 열어 확인한 뒤 병합합니다. 사양 확인 시각은 이 PR 문구로 연장되지 않습니다([카탈로그 운영](docs/catalog-operations.md#제품사양-관리)).
`;
}

const readJson = path => JSON.parse(fs.readFileSync(path, "utf8"));

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const [command, ...args] = process.argv.slice(2);
  const manifestPath = new URL("../../backend/src/main/resources/catalog/earbuds.json", import.meta.url);
  if (command === "claude-args") {
    console.log(claudeArgs(readJson(manifestPath)));
  } else if (command === "check-patch") {
    // check-patch <patch> <result.json> <out-dir>: 통과하면 out-dir에 title.txt·body.md·branch.txt를 쓴다.
    const [patchPath, resultPath, outDir] = args;
    const patch = fs.readFileSync(patchPath, "utf8");
    const result = readJson(resultPath);
    const { paths, problems } = inspectPatch(patch);
    problems.push(...inspectResult(result));
    if (problems.length) {
      for (const problem of problems) console.error(`catalog_review_rejected ${problem}`);
      process.exit(1);
    }
    const runUrl = `${process.env.GITHUB_SERVER_URL}/${process.env.GITHUB_REPOSITORY}/actions/runs/${process.env.GITHUB_RUN_ID}`;
    fs.mkdirSync(outDir, { recursive: true });
    fs.writeFileSync(`${outDir}/title.txt`, result.title.trim());
    fs.writeFileSync(`${outDir}/body.md`, prBody(result, runUrl));
    fs.writeFileSync(`${outDir}/branch.txt`, branchName(new Date(), Number(process.env.GITHUB_RUN_NUMBER)));
    console.log(`catalog_review_accepted files=${paths.join(",")}`);
  } else {
    console.error("Usage: node scripts/catalog/claude-review.mjs claude-args | check-patch <patch> <result.json> <out-dir>");
    process.exit(2);
  }
}
