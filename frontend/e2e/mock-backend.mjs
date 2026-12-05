import http from "node:http";
import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { comparisonFixture, recalculate } from "./comparison-fixture.mjs";

// API 계약(docs/api/openapi.json)에 맞춰 요청을 검증하고 응답을 실제 API 형태로 보낸다.
// 실제 API(Jackson)는 schema에 없는 속성을 보내지 않고, 값이 없는 선택 속성을 생략하지 않고 null로 보낸다.
// 계약과 다른 mock 응답은 500으로 드러내 mock 때문에만 통과하는 spec을 막는다.
const openapi = JSON.parse(readFileSync(new URL("../../docs/api/openapi.json", import.meta.url), "utf8"));
const operations = Object.entries(openapi.paths).flatMap(([path, methods]) => Object.entries(methods).map(([method, operation]) => ({
  method: method.toUpperCase(), operation, templated: path.includes("{"),
  pattern: new RegExp(`^${path.replace(/\{[^}]+\}/g, "[^/]+")}$`),
}))).sort((a, b) => Number(a.templated) - Number(b.templated));
const findOperation = (method, pathname) => operations.find(item => item.method === method && item.pattern.test(pathname))?.operation;
const jsonSchema = content => content?.["application/json"]?.schema ?? content?.["*/*"]?.schema;
const resolve = schema => schema?.$ref ? resolve(openapi.components.schemas[schema.$ref.split("/").at(-1)]) : schema ?? {};
const typesOf = schema => [schema.type].flat().filter(Boolean);
const nullable = schema => typesOf(schema).includes("null") || Boolean(schema.anyOf?.some(item => item.type === "null"));
const uuidPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
// request는 받은 값을 검증만 하고(정의되지 않은 속성은 실제 API처럼 무시), response는 계약 형태로 바꾼 값을 돌려준다.
function conform(rawSchema, value, at, problems, request) {
  const schema = resolve(rawSchema);
  if (value != null && schema.anyOf) return conform(schema.anyOf.find(item => item.type !== "null"), value, at, problems, request);
  if (value == null) {
    // 요청의 null·생략은 required(@NotNull)만 검사한다(Jackson은 선택 속성의 null을 받는다).
    if (nullable(schema) || request) return request ? value : null;
    problems.push(`${at}: 값이 없음`);
    return value;
  }
  const expected = typesOf(schema).filter(type => type !== "null");
  const actual = Array.isArray(value) ? "array" : Number.isInteger(value) ? "integer" : typeof value;
  if (expected.length && !expected.includes(actual) && !(actual === "integer" && expected.includes("number"))) {
    problems.push(`${at}: ${expected.join("|")}이어야 하나 ${actual}`);
    return value;
  }
  if (schema.enum && !schema.enum.includes(value)) problems.push(`${at}: 허용되지 않은 값 ${JSON.stringify(value)}`);
  if (actual === "string" && schema.format === "uuid" && !uuidPattern.test(value)) problems.push(`${at}: uuid가 아님 ${JSON.stringify(value)}`);
  if (actual === "string" && schema.format === "date-time" && Number.isNaN(Date.parse(value))) problems.push(`${at}: date-time이 아님`);
  if (request && actual === "string" && schema.maxLength != null && value.length > schema.maxLength) problems.push(`${at}: 최대 ${schema.maxLength}자`);
  if (request && actual === "array" && schema.maxItems != null && value.length > schema.maxItems) problems.push(`${at}: 최대 ${schema.maxItems}개`);
  if (request && typeof value === "number" && schema.minimum != null && value < schema.minimum) problems.push(`${at}: ${schema.minimum} 이상`);
  if (request && typeof value === "number" && schema.maximum != null && value > schema.maximum) problems.push(`${at}: ${schema.maximum} 이하`);
  if (actual === "array" && schema.uniqueItems && new Set(value).size !== value.length) problems.push(`${at}: 중복 값`);
  if (actual === "array") return value.map((item, index) => conform(schema.items ?? {}, item, `${at}[${index}]`, problems, request));
  if (actual !== "object") return value;
  if (request) for (const key of schema.required ?? []) if (value[key] == null) problems.push(`${at}.${key}: 필수 값`);
  if (schema.properties) {
    const entries = Object.entries(schema.properties).map(([key, property]) => [key, conform(property, value[key], `${at}.${key}`, problems, request)]);
    return request ? value : Object.fromEntries(entries);
  }
  if (schema.additionalProperties && typeof schema.additionalProperties === "object") {
    return Object.fromEntries(Object.entries(value).map(([key, item]) => [key, conform(schema.additionalProperties, item, `${at}.${key}`, problems, request)]));
  }
  return value;
}

const decisionId = "11111111-1111-1111-1111-111111111111";
// 실제 템플릿(MinimumRequirements.java)과 같은 rule·minimum·width·height를 보낸다.
const numeric = (id, label, factName, values, unit) => ({ id, label, factName, rule: unit === "Hz" ? "REFRESH_RATE" : "CAPACITY",
  choices: values.map(value => ({ id: String(value), label: `${value === 1000 ? "1TB" : value + unit} 이상`, minimum: value, width: 0, height: 0 })) });
const support = (id, label, factName) => ({ id, label, factName, rule: "SUPPORT", choices: [{ id: "required", label: "지원 필수", minimum: 0, width: 0, height: 0 }] });
const storage = numeric("storage", "저장 공간", "저장공간", [128, 256, 512], "GB");
const refresh = numeric("refreshRate", "화면 주사율", "주사율", [60, 90, 120], "Hz");
const minimumTemplates = {
  LAPTOP: [numeric("memory", "메모리", "메모리", [8, 16, 32], "GB"), numeric("storage", "저장 공간", "저장공간", [256, 512, 1000], "GB")],
  PHONE: [storage, refresh],
  TABLET: [storage, refresh, support("pen", "전용 펜 지원", "펜 지원")],
  MONITOR: [{ id: "resolution", label: "해상도", factName: "해상도", rule: "RESOLUTION", choices: [["fhd", "FHD 이상", 1920, 1080], ["qhd", "QHD 이상", 2560, 1440], ["uhd", "4K UHD 이상", 3840, 2160]].map(([id, label, width, height]) => ({ id, label, minimum: 0, width, height })) }, numeric("refreshRate", "화면 주사율", "주사율", [60, 120, 144, 165], "Hz")],
  EARBUDS: [support("anc", "ANC 지원", "ANC 지원")],
};
const templates = [
  ["LAPTOP", "노트북", "학업", 1000000, "Windows", ["가격", "CPU/GPU", "메모리", "배터리"]],
  ["PHONE", "휴대폰", "일상", 500000, "Android", ["가격", "OS", "화면", "배터리"]],
  ["TABLET", "태블릿", "필기", 300000, "iPadOS", ["가격", "화면", "펜 지원", "무게"]],
  ["MONITOR", "모니터", "사무", 200000, "HDMI", ["가격", "크기", "해상도", "주사율"]],
  ["EARBUDS", "무선 이어폰", "출퇴근", 100000, "iOS", ["가격", "형태", "ANC 지원", "무게"]],
].map(([key, label, use, budget, compatibility, facts]) => ({ key, label, version: "intake-v2", uses: [use, key === "EARBUDS" ? "운동" : key === "TABLET" ? "그림" : "게임"], budgets: [budget], compatibility: [compatibility], facts: [...new Set([...facts, ...minimumTemplates[key].map(item => item.factName)])], minimumRequirements: minimumTemplates[key] }));
const criteria = ["가격", "음질", "착용감", "노이즈 캔슬링", "배터리 적합도"].map((name, index) => ({
  id: `33333333-3333-3333-3333-33333333333${index}`, name,
  kind: index === 0 ? "NUMERIC_UTILITY" : "RATING_1_TO_5",
  direction: index === 0 ? "LOWER_BETTER" : "NOT_APPLICABLE", weight: 1, active: true,
  worstAnchor: index === 0 ? 500000 : undefined, bestAnchor: index === 0 ? 50000 : undefined,
  unit: index === 0 ? "KRW" : undefined,
}));
const questions = [
  ["NUMBER", "context.budget", "이번 구매의 최대 예산은 얼마인가요?"],
  ["SINGLE_CHOICE", "priority", "이번 결정에서 가장 중요한 기준은 무엇인가요?"],
  ["TEXT", "context.avoid", "반드시 피하고 싶은 단점이나 조건이 있나요?"],
].map(([kind, targetKey, prompt]) => ({ id: randomUUID(), kind, targetKey, prompt,
  impact: "비교 참고 정보입니다.", options: kind === "SINGLE_CHOICE" ? criteria.map(item => item.name) : [], status: "OPEN" }));
let current;
let listFixture;
const retentionItem = d => ({ ...d, personalizationEnabled: d.personalizationEnabled ?? true, recoverable: !!d.deletedAt,
  recoverableUntil: d.deletedAt ? new Date(Date.parse(d.deletedAt) + 30 * 86400000).toISOString() : null });
let discoveryHistoryCandidates = [];
// 성향 기억(PreferenceService)과 계정의 회고 이메일 설정(ReminderService). spec은 /__test/preferences로 초기 상태를 넣는다.
// 정렬용 updatedAt은 PreferenceResponse에 없으므로 응답 정규화(conform)가 제거한다.
let preferences = [];
let emailEnabled = false;
const sortedPreferences = () => [...preferences].sort((a, b) => b.updatedAt.localeCompare(a.updatedAt));
let pendingCandidates;
const option = (source) => ({ id: randomUUID(), name: source.name || "후보 · example.com", sourceUrl: source.url });
function create(body) {
  return { id: decisionId, version: 0, title: body.intentText, templateKey: body.templateKey,
    templateVersion: "earbuds-v1", status: "DRAFT", context: { intendedUse: body.intentText, currency: "KRW" },
    options: (body.selectedSources || body.sourceUrls.map(url => ({ url }))).map(option),
    criteria, values: [], constraints: [
      { id: "44444444-4444-4444-4444-444444444440", name: "최대 예산", kind: "NUMERIC_MAX", criterionId: criteria[0].id, unit: "KRW", active: false },
      { id: "44444444-4444-4444-4444-444444444441", name: "필수 호환성", kind: "MANUAL", active: false },
    ], constraintResults: [], resolutions: [], outcomes: [],
    guidance: { intentText: body.intentText, aiConsent: false, webConsent: Boolean(body.webConsent),
      processingStatus: body.intentText.includes("slow") ? "IMPORTING" : "NEEDS_INPUT", readiness: "PROVISIONAL",
      summary: "비교할 제품의 정보와 출처를 확인하세요.", questions: structuredClone(questions),
      evidence: [], candidateSuggestions: [], appliedPreferences: [], reminders: [] },
    createdAt: new Date().toISOString(), updatedAt: new Date().toISOString(), personalizationEnabled: true };
}
function createDiscovery(body) {
  const catalog = body.discovery.templateVersion === "intake-catalog-v1";
  const template = templates.find(item => item.key === body.templateKey);
  const result = create({ ...body, intentText: template.label + " 비교", selectedSources: [] });
  result.discovery = { version: 1, status: "PENDING", policyVersion: "official-kr-v2", generation: 0, displayedGeneration: 0, history: [], conditions: body.discovery, updatedAt: new Date().toISOString() };
  if (catalog) result.discovery.policyVersion = "catalog-v1";
  result.productFacts = [];
  result.guidance.questions = [];
  result.guidance.candidateSuggestions = ["Alpha", "Beta", "Gamma"].map((name, index) => ({
    id: randomUUID(), name: template.label + " " + name, url: "https://example.com/" + name, reason: "주요 정보를 확인하고 비교하세요.", status: "PROPOSED",
    facts: [{ name: "가격", value: (100000 + index * 10000) + " KRW", sourceUrl: "https://example.com/" + name, quote: name + " 제품 기본 구성 가격", fetchedAt: new Date().toISOString(), verificationStatus: "UNREVIEWED" }],
  }));
  // 브라우저 테스트의 고정 사례: 충족 / 미달 / 근거 없음. 실제 판정기는 backend 테스트에서 검증한다.
  result.guidance.candidateSuggestions.forEach((candidate, index) => {
    const actuals = index === 0
      ? { memory: "32 GB", storage: "1 TB", refreshRate: "165 Hz", resolution: "4K UHD", anc: "지원", pen: "전용 펜 지원" }
      : { memory: "4 GB", storage: "64 GB", refreshRate: "30 Hz", resolution: "1280x720", anc: "미지원", pen: "미지원" };
    candidate.requirementChecks = template.minimumRequirements.filter(item => body.discovery.minimumRequirements?.[item.id]).map(item => {
      const fact = { name: item.factName, value: actuals[item.id], sourceUrl: candidate.url, quote: candidate.name + " " + item.factName + " " + actuals[item.id], fetchedAt: new Date().toISOString(), verificationStatus: "UNREVIEWED" };
      if (index < 2) candidate.facts.push(fact);
      return { id: item.id, label: item.label, requiredValue: item.choices.find(choice => choice.id === body.discovery.minimumRequirements[item.id]).label,
        status: ["MEETS", "BELOW", "UNKNOWN"][index], facts: index < 2 ? [fact] : [] };
    });
    candidate.officialOffer = { purchaseUrl: `https://qcystore.co.kr/product/fixture/${100 + index}/`, seller: "QCY 공식몰", price: 100000 + index * 10000, currency: "KRW", imageUrl: index === 0 ? "https://qcystore.co.kr/web/product/fixture.jpg" : undefined, fetchedAt: new Date().toISOString(), policyVersion: "official-kr-v2" };
    if (body.discovery.compatibility) {
      candidate.compatibilityCheck = { id: "compatibility", label: "기본 연결·사용 호환성", requiredValue: body.discovery.compatibility,
        status: ["MEETS", "BELOW", "UNKNOWN"][index], facts: [], unknownReason: index === 2 ? "MISSING" : undefined };
      candidate.reason = index === 2 ? "기본 연결·사용 호환성을 수집 근거로 확인하지 못했습니다." : "조건별 지원 근거와 제한 사항을 확인하세요.";
    }
    candidate.sourceKind = "OFFICIAL_STORE";
    candidate.recommendationGroup = candidate.requirementChecks.length || candidate.compatibilityCheck ? ["RECOMMENDED", "BELOW", "UNKNOWN"][index] : "RECOMMENDED";
    if (catalog) {
      candidate.officialOffer.policyVersion = "catalog-v1";
      candidate.priceStatus = index === 2 ? "EXPIRED" : "VERIFIED";
      if (index === 2) { candidate.officialOffer.fetchedAt = "2020-01-01T00:00:00Z"; candidate.recommendationGroup = "UNKNOWN"; }
    }
  });
  return result;
}
const server = http.createServer(async (request, response) => {
  const url = new URL(request.url, "http://localhost");
  const operation = findOperation(request.method, url.pathname);
  const label = `${request.method} ${url.pathname}`;
  const write = (status, body, headers) => { response.writeHead(status, { "content-type": "application/json", ...headers }); response.end(JSON.stringify(body)); };
  const send = (status, body, headers = {}) => {
    if (status >= 400) return write(status, { type: "about:blank", title: http.STATUS_CODES[status], status, instance: url.pathname, ...body }, headers);
    if (!operation) return write(status, body, headers);
    const declared = operation.responses?.[String(status)];
    const problems = declared ? [] : [`${label}: 계약에 없는 응답 status ${status}`];
    const schema = jsonSchema(declared?.content);
    const conformed = schema ? conform(schema, body, "response", problems, false) : body;
    if (problems.length) {
      console.error(`[mock-backend] ${label} 응답이 API 계약과 다릅니다\n  ${problems.join("\n  ")}`);
      return write(500, { type: "about:blank", title: "Mock contract violation", status: 500, detail: `mock 응답이 API 계약과 다릅니다: ${problems.join("; ")}` });
    }
    return write(status, conformed, headers);
  };
  // 실제 API처럼 browser의 변경 요청은 XSRF-TOKEN cookie와 같은 X-XSRF-TOKEN header가 있어야 한다(403).
  // cookie 없이 spec이 직접 보내는 준비 요청(APIRequestContext)은 검사하지 않는다.
  const csrfCookie = /(?:^|;\s*)XSRF-TOKEN=([^;]*)/.exec(request.headers.cookie ?? "")?.[1];
  if (operation && !["GET", "HEAD"].includes(request.method) && csrfCookie !== undefined && request.headers["x-xsrf-token"] !== decodeURIComponent(csrfCookie)) {
    return send(403, { detail: "CSRF token이 없거나 일치하지 않습니다." });
  }
  // 실제 API(SecurityConfiguration)는 /api의 모든 비로그인 요청에 401을 보낸다. 비로그인 상태는 브라우저 컨텍스트에 넣은
  // test 전용 cookie로만 재현해 다른 spec의 기본 로그인 상태에 영향을 주지 않는다.
  if (url.pathname.startsWith("/api/") && /(?:^|;\s*)mock-auth=anonymous(?:;|$)/.test(request.headers.cookie ?? "")) return send(401, {});
  let body = {};
  if (request.method !== "GET") { let raw = ""; for await (const chunk of request) raw += chunk; body = raw ? JSON.parse(raw) : {}; }
  const requestSchema = jsonSchema(operation?.requestBody?.content);
  if (operation) {
    const problems = [];
    // query parameter는 Spring처럼 쉼표 구분과 반복을 모두 배열로 받고, 정수·enum·범위를 검증한다.
    for (const parameter of (operation.parameters ?? []).filter(item => item.in === "query")) {
      const raw = url.searchParams.getAll(parameter.name);
      const schema = resolve(parameter.schema);
      if (!raw.length) { if (parameter.required) problems.push(`query.${parameter.name}: 필수 값`); continue; }
      const itemSchema = schema.type === "array" ? resolve(schema.items) : schema;
      const values = (schema.type === "array" ? raw.flatMap(value => value.split(",")) : raw.slice(0, 1))
        .map(value => itemSchema.type === "integer" ? (/^-?\d+$/.test(value) ? Number(value) : value) : value);
      conform(schema.type === "array" ? schema : itemSchema, schema.type === "array" ? values : values[0], `query.${parameter.name}`, problems, true);
    }
    if (requestSchema) conform(requestSchema, body, "request", problems, true);
    if (problems.length) {
      console.error(`[mock-backend] ${label} 요청이 API 계약과 다릅니다\n  ${problems.join("\n  ")}`);
      return send(400, { detail: "요청 형식이 올바르지 않습니다.", violations: problems });
    }
  }
  if (request.method === "POST" && url.pathname === "/__test/decision-list") {
    listFixture = Array.from({ length: body.empty ? 0 : 15 }, (_, i) => ({
      id: `99999999-9999-9999-9999-${String(i).padStart(12, "0")}`, version: 0,
      title: `결정 ${String(i + 1).padStart(2, "0")}`, templateKey: i % 2 ? "LAPTOP" : "EARBUDS",
      status: i < 11 ? "DRAFT" : i < 13 ? "CHOSEN" : i === 13 ? "DEFERRED" : "ABANDONED",
      createdAt: new Date(Date.UTC(2026, 0, i + 1)).toISOString(), updatedAt: new Date(Date.UTC(2026, 1, i + 1)).toISOString(),
    }));
    // 기존 호환 ARCHIVED 상태 행. 새 보관 기능(archivedAt)과 별개이며 요청한 경우에만 추가한다.
    for (let i = 0; i < (body.legacyArchived ?? 0); i++) listFixture.push({
      id: `99999999-9999-9999-9999-${String(100 + i).padStart(12, "0")}`, version: 0,
      title: `기존 보관 ${String(i + 1).padStart(2, "0")}`, templateKey: "EARBUDS", status: "ARCHIVED",
      createdAt: new Date(Date.UTC(2025, 0, i + 1)).toISOString(), updatedAt: new Date(Date.UTC(2025, 1, i + 1)).toISOString(),
    });
    return send(200, { ok: true });
  }
  // API로는 만들 수 없는 이전 형식 상태(예: 고정본의 null 목록)를 현재 결정에 직접 넣는다(test 전용).
  // 이 경로의 응답은 넣은 상태 그대로이고, 이후 API 응답은 계약 형태로 정규화된다.
  if (request.method === "POST" && url.pathname === "/__test/decision-state") {
    if (!current) return send(404, { detail: "Not found" });
    Object.assign(current, body);
    return write(200, current);
  }
  if (request.method === "POST" && url.pathname === "/__test/preferences") {
    let tick = 0;
    preferences = (body.items ?? []).map(item => ({ templateKey: "EARBUDS", strength: 2, status: "PROPOSED", confidence: "LOW", sourceDecisionId: null, ...item,
      updatedAt: new Date(Date.UTC(2026, 0, 1, 0, 0, tick++)).toISOString() }));
    emailEnabled = Boolean(body.emailEnabled);
    return send(200, { ok: true });
  }
  if (url.pathname === "/api/v1/preferences" && request.method === "GET") return send(200, sortedPreferences());
  const preferenceMatch = /^\/api\/v1\/preferences\/([^/]+)$/.exec(url.pathname);
  if (preferenceMatch) {
    const item = preferences.find(candidate => candidate.id === preferenceMatch[1]);
    if (!item) return send(404, { detail: "성향 기억을 찾을 수 없습니다." });
    if (request.method === "DELETE") { preferences = preferences.filter(candidate => candidate !== item); return send(204); }
    // 실제 API처럼 action은 대소문자를 구분하지 않고, EDIT는 statement·strength가 필요하며 CONFIRMED가 된다. 그 밖은 422다.
    const action = String(body.action).toUpperCase();
    if (action === "EDIT" && (!body.statement?.trim() || body.strength == null)) return send(422, { detail: "Decision is not ready", violations: ["EDIT에는 statement와 strength가 필요합니다."] });
    if (!["CONFIRM", "DISMISS", "EDIT"].includes(action)) return send(422, { detail: "Decision is not ready", violations: ["action은 CONFIRM, DISMISS 또는 EDIT여야 합니다."] });
    if (action === "EDIT") Object.assign(item, { statement: body.statement.trim(), strength: body.strength });
    item.status = action === "DISMISS" ? "DISMISSED" : "CONFIRMED";
    item.updatedAt = new Date(Math.max(Date.now(), ...preferences.map(candidate => Date.parse(candidate.updatedAt) + 1))).toISOString();
    return send(200, item);
  }
  if (url.pathname === "/api/v1/notification-preferences") {
    if (request.method === "PATCH") emailEnabled = Boolean(body.emailEnabled);
    return send(200, { emailEnabled });
  }
  if (request.method === "GET" && url.pathname === "/api/v1/decisions/counts") {
    const rows = (listFixture ?? (current ? [current] : [])).filter(d => !d.deletedAt && !d.archivedAt);
    return send(200, ["DRAFT", "CHOSEN", "DEFERRED", "ABANDONED", "ARCHIVED"].map(status => ({ status, count: rows.filter(d => d.status === status).length })));
  }
  if (request.method === "GET" && url.pathname === "/api/v1/decisions/selection") {
    const selected = url.searchParams.getAll("statuses").flatMap(s => s.split(","));
    return send(200, (listFixture ?? (current ? [current] : [])).filter(d => !d.deletedAt && !d.archivedAt && (!selected.length || selected.includes(d.status))));
  }
  if (request.method === "GET" && url.pathname === "/api/v1/decisions") {
    const selected = url.searchParams.getAll("statuses").flatMap(s => s.split(","));
    const rows = (listFixture ?? (current ? [current] : [])).filter(d => !d.deletedAt && !d.archivedAt && (!selected.length || selected.includes(d.status)));
    const field = { UPDATED_AT: "updatedAt", CREATED_AT: "createdAt", TITLE: "title", TEMPLATE_KEY: "templateKey" }[url.searchParams.get("sort")] ?? "updatedAt";
    const factor = url.searchParams.get("direction") === "ASC" ? 1 : -1;
    rows.sort((a, b) => factor * String(a[field]).localeCompare(String(b[field])) || a.id.localeCompare(b.id));
    const size = Number(url.searchParams.get("size") ?? 10);
    const totalPages = Math.ceil(rows.length / size);
    const page = Math.max(0, Math.min(Number(url.searchParams.get("page") ?? 0), totalPages - 1));
    return send(200, { items: rows.slice(page * size, (page + 1) * size), page, size, totalElements: rows.length, totalPages });
  }
  if (url.pathname === "/api/v1/decisions/recovery-notice") return send(200, { restoredTo: null });
  if (url.pathname === "/api/v1/decisions/management") {
    const view = url.searchParams.get("view");
    const rows = (listFixture ?? []).filter(d => view === "TRASH" ? d.deletedAt : !d.deletedAt && (view === "ARCHIVE" ? d.archivedAt : !d.archivedAt));
    const page = Number(url.searchParams.get("page") ?? 0);
    return send(200, { items: rows.slice(page * 10, page * 10 + 10).map(retentionItem), page, hasNext: rows.length > page * 10 + 10 });
  }
  // 결정 상세 화면의 개인화 활용 변경. 응답은 실제 API처럼 RetentionItem 형태다.
  if (request.method === "PATCH" && current && !listFixture && url.pathname === `/api/v1/decisions/${decisionId}/retention`) {
    if (current.version !== body.expectedVersion) return send(409, { detail: "결정이 변경되었습니다. 목록을 새로고침하세요." });
    if (!["PERSONALIZATION_ON", "PERSONALIZATION_OFF"].includes(body.action)) return send(400, { detail: "Unsupported in mock" });
    current.personalizationEnabled = body.action === "PERSONALIZATION_ON"; current.version++;
    return send(200, { id: current.id, version: current.version, title: current.title, status: current.status, recoverable: false, personalizationEnabled: current.personalizationEnabled });
  }
  if (request.method === "PATCH" && url.pathname.endsWith("/retention")) {
    const row = listFixture?.find(d => url.pathname === `/api/v1/decisions/${d.id}/retention`);
    if (!row) return send(404, { detail: "결정을 찾을 수 없습니다." });
    if (row.version !== body.expectedVersion) return send(409, { detail: "결정이 변경되었습니다. 목록을 새로고침하세요." });
    // 실제 API(DecisionRetentionService)처럼 복구는 휴지통의 결정만, 다른 변경은 휴지통 밖의 결정만, 보관은 완료 phase(CHOSEN·DEFERRED·ABANDONED)만 허용한다.
    if (body.action === "RESTORE" && !row.deletedAt) return send(409, { detail: "복구 가능한 기간이 아닙니다." });
    if (body.action !== "RESTORE" && row.deletedAt) return send(404, { detail: "휴지통의 결정은 먼저 복구해야 합니다." });
    if (body.action === "ARCHIVE" && !["CHOSEN", "DEFERRED", "ABANDONED"].includes(row.status)) return send(422, { detail: "Decision is not ready", violations: ["종료된 결정만 보관할 수 있습니다."] });
    if (body.action === "ARCHIVE") row.archivedAt = new Date().toISOString();
    if (body.action === "UNARCHIVE") row.archivedAt = null;
    if (body.action === "RESTORE") row.deletedAt = null;
    if (body.action === "PERSONALIZATION_ON") row.personalizationEnabled = true;
    if (body.action === "PERSONALIZATION_OFF") row.personalizationEnabled = false;
    row.version++;
    return send(200, retentionItem(row));
  }
  const listRow = listFixture?.find(d => !d.deletedAt && url.pathname === `/api/v1/decisions/${d.id}`);
  if (listRow && request.method === "GET") return send(200, { ...create({ intentText: listRow.title, templateKey: listRow.templateKey, selectedSources: [] }), ...listRow });
  if (request.method === "DELETE" && url.pathname.startsWith("/api/v1/decisions/")) {
    if (!listRow) return send(404, { detail: "결정을 찾을 수 없습니다." });
    if (Number(url.searchParams.get("expectedVersion")) !== listRow.version) return send(409, { detail: "결정이 변경되었습니다." });
    listRow.deletedAt = new Date().toISOString();
    listRow.version++;
    return send(204);
  }
  if (request.url === "/api/v1/me") return send(200, { id: "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", email: "user@example.com" }, { "set-cookie": "XSRF-TOKEN=test-token; Path=/; SameSite=Lax" });
  if (request.url === "/api/v1/intake-templates") return send(200, templates);
  if (request.url === "/api/v1/product-lookups/capabilities") return send(200, {
    catalogEnabled: false, searchEnabled: true, searchProvider: "Serper", searchNotice: "입력한 제품명을 Serper로 전송하는 데 동의합니다.",
    importEnabled: true, importProvider: "Firecrawl", importNotice: "선택한 공개 URL을 Firecrawl로 보내 정보를 가져오는 데 동의합니다.",
    discoveryPolicy: { version: "official-kr-v2", scope: "KOREAN_OFFICIAL_STORES", priceBasis: "OBSERVED_KRW_PRICE" },
  });
  if (request.method === "POST" && request.url === "/api/v1/product-lookups") {
    if (!body.searchConsent) return send(400, { detail: "Consent required" });
    if (body.query === "limit") return send(429, { detail: "이번 달 검색 한도에 도달했습니다. URL 직접 추가를 이용하세요." });
    return send(200, { results: body.query === "none" ? [] : [
      { title: "Buds Pro", url: "https://example.com/buds-pro", description: "Pro 모델 제품 페이지" },
      { title: "Buds 2", url: "https://example.com/buds-2", description: "2세대 제품 페이지" },
      { title: "Buds Lite", url: "https://example.com/buds-lite", description: "Lite 모델 제품 페이지" },
    ] });
  }
  if (request.method === "POST" && request.url === "/api/v1/decisions") {
    listFixture = undefined;
    current = body.discovery ? createDiscovery(body) : create(body);
    if (body.title === "조건 비교 브라우저 검증 (가상제품)") comparisonFixture(current);
    else if (body.title === "예산 없는 조건 비교 (가상제품)") comparisonFixture(current, null);
    else if (body.title === "같은 가격 조건 비교 (가상제품)") comparisonFixture(current, 100000, [70000, 70000, 40000]);
    // 생성 시 지정한 제목은 실제 API처럼 앞뒤 U+0020 이하 문자를 제거하고, 비면 자동 제목을 둔다. 위 고정 사례 제목은 기존 화면 기대값을 위해 반영하지 않는다.
    else if (typeof body.title === "string" && body.title.replace(/^[\x00-\x20]+|[\x00-\x20]+$/g, "").trim()) current.title = body.title.replace(/^[\x00-\x20]+|[\x00-\x20]+$/g, "");
    discoveryHistoryCandidates = current.guidance.candidateSuggestions; pendingCandidates = undefined;
    if (body.legacyFixture) { current.title = body.title; delete current.guidance; }
    if (body.webConsent) current.guidance.evidence = current.options.map(item => ({
      id: randomUUID(), optionId: item.id, url: item.sourceUrl, status: "FAILED", error: "수집 실패", stale: false,
    }));
    return send(201, current);
  }
  if (request.method === "GET" && request.url === `/api/v1/decisions/${decisionId}`) {
    if (current?.discovery?.status === "PENDING") {
      current.discovery.status = "SUCCEEDED";
      if (pendingCandidates) {
        current.guidance.candidateSuggestions = pendingCandidates;
        discoveryHistoryCandidates = pendingCandidates;
        current.discovery.displayedGeneration = current.discovery.generation;
        pendingCandidates = undefined;
      }
    }
    return send(200, current);
  }
  if (request.url === "/api/v1/ai/capabilities") return send(200, { enabled: true, provider: "gemini", model: "test", requiresSensitiveDataAcknowledgement: true });
  if (request.url.endsWith("/reason-templates")) return send(200, [{id:"budget",label:"예산에 적합함",kind:"CHOSEN"},{id:"information",label:"추가 정보가 필요함",kind:"DEFERRED"},{id:"no_match",label:"조건에 맞는 제품이 없음",kind:"ABANDONED"}]);
  if (request.url.endsWith("/memories")) return send(200, []);
  if (!current) return send(404, { detail: "Not found" });
  if (request.method === "PUT" && request.url.endsWith("/comparison")) {
    if (body.expectedVersion !== current.version) return send(409, { detail: "최신 비교를 확인하세요." });
    current.comparison.settings = body.settings; current.version++;
    return send(200, recalculate(current));
  }
  if (request.method === "PUT" && request.url.endsWith("/comparison/confirmation")) {
    if (body.expectedVersion !== current.version) return send(409, { detail: "최신 비교를 확인하세요." });
    current.comparison.confirmations = current.comparison.confirmations.filter(item => item.optionId !== body.optionId || item.feature !== body.feature);
    if (body.supported != null) current.comparison.confirmations.push({ ...body, confirmedAt: new Date().toISOString() });
    current.version++; return send(200, recalculate(current));
  }
  if (request.method === "PATCH" && request.url.includes("/candidate-suggestions/")) {
    const id = request.url.split("/").at(-1);
    const candidate = current.guidance.candidateSuggestions.find(item => item.id === id);
    if (candidate && body.action === "ACCEPT") {
      const added = option(candidate); current.options.push(added);
      current.productFacts.push({ optionId: added.id, facts: candidate.facts, requirementChecks: candidate.requirementChecks, officialOffer: candidate.officialOffer, sourceKind: candidate.sourceKind, compatibilityCheck: candidate.compatibilityCheck });
    }
    if (candidate) candidate.status = body.action === "ACCEPT" ? "ACCEPTED" : "DISMISSED";
    current.guidance.candidateSuggestions = current.guidance.candidateSuggestions.filter(item => item.id !== id);
    current.version++; return send(200, current);
  }
  if (request.method === "POST" && request.url.endsWith("/discovery/retry")) {
    if (body.expectedVersion !== current.discovery?.version) return send(409, { detail: "추천 상태가 변경되었습니다. 다시 불러오세요." });
    current.discovery = { ...current.discovery, version: current.discovery.version + 1, status: "PENDING", error: null };
    return send(200, current);
  }
  if (request.method === "POST" && request.url.endsWith("/discovery/refresh")) {
    if (body.expectedVersion !== current.discovery.version || ["PENDING", "RUNNING"].includes(current.discovery.status)) return send(409, { detail: "추천 상태가 변경되었습니다." });
    const generation = current.discovery.generation + 1;
    current.discovery.history.push({ generation: current.discovery.displayedGeneration, status: "SUCCEEDED", policyVersion: current.discovery.policyVersion, candidates: structuredClone(discoveryHistoryCandidates) });
    pendingCandidates = createDiscovery({ templateKey: current.templateKey, discovery: current.discovery.conditions }).guidance.candidateSuggestions;
    pendingCandidates.forEach(candidate => { candidate.name += ` 추가 ${generation}`; });
    current.discovery = { ...current.discovery, generation, version: current.discovery.version + 1, status: "PENDING", stage: "SEARCH", error: null };
    return send(200, current);
  }
  if (request.method === "POST" && request.url.endsWith("/sources")) {
    if (!current.options.some(item => item.sourceUrl === body.url)) current.options.push(option(body));
    current.version++; return send(201, current);
  }
  if (request.method === "POST" && request.url.endsWith("/retry")) {
    current.guidance.evidence.forEach(item => { item.status = "SUCCEEDED"; delete item.error; });
    current.version++; return send(200, current);
  }
  if (request.method === "POST" && request.url.endsWith("/answer")) {
    const id = request.url.split("/").at(-2);
    current.guidance.questions = current.guidance.questions.filter(item => item.id !== id);
    current.version++; return send(200, current);
  }
  if (request.method === "PUT" && request.url.endsWith("/draft")) {
    if (body.expectedVersion !== current.version) return send(409, { detail: "최신 내용을 다시 불러오세요." });
    if (current.status !== "DRAFT") return send(409, { detail: "선택 또는 포기된 Decision은 draft를 수정할 수 없습니다." });
    // 실제 API처럼 UpdateDraftRequest의 속성만 반영한다. 다른 응답 속성의 상태 주입은 /__test/decision-state를 쓴다.
    for (const key of ["title", "context", "options", "criteria", "values", "constraints", "constraintResults"]) current[key] = body[key];
    current.version++;
    if (current.guidance) current.guidance.readiness = current.values.length === current.options.length * criteria.length ? "VERIFIED_READY" : "PROVISIONAL";
    return send(200, current);
  }
  if (request.method === "POST" && request.url.endsWith("/evaluations") && body.expectedVersion !== current.version) return send(409, { detail: "Decision version이 변경되었습니다." });
  if (request.method === "POST" && request.url.endsWith("/evaluations")) return send(201, {
    id: randomUUID(), decisionId, decisionVersion: current.version, inputHash: "test-hash", llmStatus: "NOT_REQUESTED",
    algorithmResult: { recommendedOptionId: current.options[0].id, options: current.options.map(item => ({
      optionId: item.id, optionName: item.name, score: 80, feasible: true, usesEstimatedValues: false, contributions: [], failedConstraints: [],
    })) },
  });
  if (request.method === "POST" && request.url.endsWith("/resolutions")) {
    // 실제 API(DecisionService.resolve)처럼 진행 중 draft만 완료하고, 보낸 version과 정정·재검토 중 version 누락을 409로 거절한다.
    if (current.status !== "DRAFT") return send(409, { detail: "선택 또는 포기된 Decision은 수정할 수 없습니다." });
    if (current.editMode && body.expectedVersion == null) return send(409, { detail: "기록 수정·재검토는 최신 version으로 완료하세요." });
    if (body.expectedVersion != null && body.expectedVersion !== current.version) return send(409, { detail: "비교가 변경되었습니다. 최신 내용을 확인한 뒤 기록하세요." });
    if (body.kind === "CHOSEN" ? !current.options.some(item => item.id === body.selectedOptionId) : body.selectedOptionId != null) return send(422, { detail: "선택한 후보를 확인하세요.", violations: ["CHOSEN resolution에만 Decision의 selectedOptionId를 지정합니다."] });
    // 날짜 표시 검증은 요청의 createdAt으로 기록 시각을 고정할 수 있다. 화면은 createdAt을 보내지 않는다.
    const resolution = { id: randomUUID(), ...body, purchaseStatus: "UNRECORDED", editMode: current.editMode, previousResolutionId: current.revisionBaseId, createdAt: body.createdAt ?? new Date().toISOString() };
    resolution.comparisonSnapshot = structuredClone({ schemaVersion: "comparison-v2", capturedAt: resolution.createdAt, title: current.title, context: current.context, options: current.options, criteria: current.criteria, values: current.values, productFacts: current.productFacts, comparison: current.comparison });
    if (current.editMode === "CORRECTION") current.resolutions.find(item => item.id === current.revisionBaseId).supersededAt = resolution.createdAt;
    current.status = body.kind; current.resolutions.unshift(resolution); current.version++;
    current.currentResolutionId = resolution.id;
    current.editMode = undefined; current.revisionBaseId = undefined;
    return send(201, resolution);
  }
  if (request.method === "POST" && request.url.endsWith("/revisions/cancel")) {
    if (body.expectedVersion !== current.version || !current.editMode || !current.revisionDraft) return send(409, { detail: "취소할 재검토를 찾을 수 없습니다. 최신 내용을 확인하세요." });
    const version = current.version + 1; current = current.revisionDraft; current.version = version; return send(200,current);
  }
  if (request.method === "PUT" && request.url.endsWith("/purchase")) {
    const resolution = current.resolutions.find(r => r.id === current.currentResolutionId);
    if (body.expectedVersion !== current.version || current.status !== "CHOSEN" || resolution?.id !== body.resolutionId) return send(409, { detail: "현재 제품 선택과 최신 내용을 확인하세요." });
    if (resolution.purchaseStatus === "PURCHASED") return send(409, { detail: "구매 완료 기록은 변경할 수 없습니다." });
    resolution.purchaseStatus = body.status; resolution.purchaseRecordedAt = new Date().toISOString(); current.version++; return send(200,current);
  }
  if (request.method === "POST" && request.url.endsWith("/revisions")) {
    if (body.expectedVersion !== current.version || !["CHOSEN", "DEFERRED", "ABANDONED"].includes(current.status)) return send(409, { detail: "최신 기록을 확인하세요." });
    if (current.resolutions.find(r => r.id === current.currentResolutionId)?.purchaseStatus === "PURCHASED") return send(409, { detail: "구매한 선택은 재검토할 수 없습니다." });
    if (body.notPurchased !== true) return send(409, { detail: "아직 구매하지 않았는지 확인하세요." });
    current.revisionDraft = structuredClone(current);
    current.revisionBaseId = current.currentResolutionId;
    current.currentResolutionId = undefined; current.editMode = body.mode; current.status = "DRAFT"; current.version++;
    return send(200, current);
  }
  if (request.method === "POST" && request.url.endsWith("/outcome-check-ins")) {
    // 실제 API(DecisionService.addOutcome)처럼 완료한 결정의 현재 기록에만 회고를 연결하고, 보낸 version·기록이 다르면 409다.
    if (body.expectedVersion != null && body.expectedVersion !== current.version) return send(409, { detail: "결정이 변경되었습니다. 최신 기록을 확인하세요." });
    if (!["CHOSEN", "DEFERRED", "ABANDONED"].includes(current.status)) return send(409, { detail: "회고는 완료된 결정에만 기록할 수 있습니다." });
    if (body.resolutionId != null && body.resolutionId !== current.currentResolutionId) return send(409, { detail: "회고 대상 결정이 변경되었습니다. 최신 기록을 확인하세요." });
    const outcome = { id: randomUUID(), ...body, resolutionId: current.currentResolutionId, createdAt: body.createdAt ?? new Date().toISOString() };
    current.outcomes.unshift(outcome);
    // 가장 이른 진행 중 알림(PENDING·SENT)을 회고 완료로 바꾼다.
    const active = (current.guidance?.reminders ?? []).filter(item => ["PENDING", "SENT"].includes(item.status));
    const firstDue = active.map(item => item.dueAt).sort()[0];
    active.filter(item => item.dueAt === firstDue).forEach(item => { item.status = "COMPLETED"; });
    return send(201, outcome);
  }
  const reminderMatch = new RegExp(`^/api/v1/decisions/${decisionId}/reminders/([^/]+)$`).exec(url.pathname);
  if (request.method === "PATCH" && reminderMatch) {
    // 실제 API(ReminderService.updateReminder): 결정의 알림이 아니면 404, SKIP은 SKIPPED. RESCHEDULE은 화면이 쓰지 않아 mock이 지원하지 않는다.
    const reminder = current.guidance?.reminders?.find(item => item.id === reminderMatch[1]);
    if (!reminder) return send(404, { detail: "Reminder를 찾을 수 없습니다." });
    const action = String(body.action).toUpperCase();
    if (action === "RESCHEDULE" && body.dueAt != null) return send(400, { detail: "Unsupported in mock" });
    if (action !== "SKIP") return send(422, { detail: "Decision is not ready", violations: ["action은 SKIP 또는 dueAt이 있는 RESCHEDULE이어야 합니다."] });
    reminder.status = "SKIPPED";
    return send(204);
  }
  return send(404, { detail: "Not found" });
});
server.listen(18080, "127.0.0.1");
