import { describe, test } from "node:test";
import assert from "node:assert/strict";
import {
  canSubmitDiscovery, discoveryCreateRequest, discoveryUnavailable, manualCreateRequest, toggleRequirement, toggleUse, validateNewSource, type IntakeConsents,
} from "./intake-request.ts";

// 기대값의 근거: docs/business-rules.md BR-DISC-01, BR-CAT-01, BR-AI-01, BR-EVD-02, 예산 입력 UI
const template = { key: "EARBUDS" as const, version: "intake-v2", uses: ["출퇴근", "운동", "통화"] };
const allConsents: IntakeConsents = { search: true, collection: true, ai: true, sensitive: true };
const noConsents: IntakeConsents = { search: false, collection: false, ai: false, sensitive: false };
const external = { searchEnabled: true, importEnabled: true, catalogEnabled: false };

describe("용도와 최소 사양 선택", () => {
  test("용도는 여러 개 고르고 다시 누르면 해제한다", () => {
    assert.deepEqual(toggleUse([], "운동"), ["운동"]);
    assert.deepEqual(toggleUse(["운동"], "출퇴근"), ["운동", "출퇴근"]);
    assert.deepEqual(toggleUse(["운동", "출퇴근"], "운동"), ["출퇴근"]);
  });

  test("'아직 모르겠어요'는 고른 용도를 모두 비운다", () => {
    assert.deepEqual(toggleUse(["운동", "출퇴근"], undefined), []);
  });

  test("최소 사양은 항목마다 하나를 고르고 같은 선택지나 '상관없음'으로 지운다", () => {
    const current = { anc: "required" };
    assert.deepEqual(toggleRequirement(current, "battery", "8h"), { anc: "required", battery: "8h" });
    assert.deepEqual(toggleRequirement(current, "anc", "optional"), { anc: "optional" });
    assert.deepEqual(toggleRequirement(current, "anc", "required"), {});
    assert.deepEqual(toggleRequirement(current, "anc", undefined), {});
    assert.deepEqual(toggleRequirement(current, "missing", undefined), { anc: "required" });
    assert.deepEqual(current, { anc: "required" });
  });
});

describe("추천 시작 요청", () => {
  test("용도는 템플릿 순서로 보내고 템플릿에 없는 값은 버린다", () => {
    const body = discoveryCreateRequest({ template, uses: ["통화", "모르는 용도", "출퇴근"], budget: 50000, minimumRequirements: {}, title: "", note: "", consents: noConsents });
    assert.deepEqual(body.discovery?.uses, ["출퇴근", "통화"]);
  });

  test("예산은 원 단위로, 제한 없음은 생략하고 템플릿 버전과 조건·동의를 그대로 보낸다", () => {
    const body = discoveryCreateRequest({ template, uses: [], budget: 50000, compatibility: "iOS", minimumRequirements: { anc: "required" }, title: "", note: "", consents: allConsents });
    assert.deepEqual(body, {
      templateKey: "EARBUDS", intentText: undefined, title: undefined,
      discovery: { templateVersion: "intake-v2", uses: [], maxBudget: 50000, compatibility: "iOS", minimumRequirements: { anc: "required" },
        searchConsent: true, collectionConsent: true, aiConsent: true, sensitiveDataAcknowledged: true },
    });
    assert.equal(discoveryCreateRequest({ template, uses: [], budget: undefined, minimumRequirements: {}, title: "", note: "", consents: noConsents }).discovery?.maxBudget, undefined);
  });

  test("동의는 항목별로 보내고 하나만 켜도 다른 동의를 켜지 않는다", () => {
    const body = discoveryCreateRequest({ template, uses: [], minimumRequirements: {}, title: "", note: "", consents: { ...noConsents, collection: true } });
    assert.deepEqual([body.discovery?.searchConsent, body.discovery?.collectionConsent, body.discovery?.aiConsent, body.discovery?.sensitiveDataAcknowledged], [false, true, false, false]);
  });

  test("제목은 앞뒤 공백을 지우고 비면 생략한다. 메모는 입력 그대로 보내고 비면 생략한다", () => {
    const titled = discoveryCreateRequest({ template, uses: [], minimumRequirements: {}, title: "  출퇴근 이어폰  ", note: " 메모 ", consents: noConsents });
    assert.equal(titled.title, "출퇴근 이어폰");
    assert.equal(titled.intentText, " 메모 ");
    const blank = discoveryCreateRequest({ template, uses: [], minimumRequirements: {}, title: "   ", note: "", consents: noConsents });
    assert.equal(blank.title, undefined);
    assert.equal(blank.intentText, undefined);
  });

  test("템플릿 용도 목록이 없으면 용도를 보내지 않는다", () => {
    assert.deepEqual(discoveryCreateRequest({ template: { key: "TABLET", version: "v" }, uses: ["운동"], minimumRequirements: {}, title: "", note: "", consents: noConsents }).discovery?.uses, []);
  });
});

describe("추천 시작 가능 여부", () => {
  test("템플릿과 검색 설정을 불러오기 전에는 시작할 수 없다", () => {
    assert.equal(canSubmitDiscovery({ template: undefined, web: external, ai: { enabled: true }, consents: allConsents }), false);
    assert.equal(canSubmitDiscovery({ template, web: undefined, ai: { enabled: true }, consents: allConsents }), false);
  });

  test("등록 제품 추천은 외부 전송 동의와 외부 서비스 없이 시작한다", () => {
    assert.equal(canSubmitDiscovery({ template, web: { catalogEnabled: true }, ai: undefined, consents: noConsents }), true);
  });

  test("외부 추천은 검색·수집·AI가 모두 켜져 있고 네 가지 확인이 모두 있어야 한다", () => {
    assert.equal(canSubmitDiscovery({ template, web: external, ai: { enabled: true }, consents: allConsents }), true);
    for (const key of ["search", "collection", "ai", "sensitive"] as const)
      assert.equal(canSubmitDiscovery({ template, web: external, ai: { enabled: true }, consents: { ...allConsents, [key]: false } }), false, key);
    assert.equal(canSubmitDiscovery({ template, web: { ...external, searchEnabled: false }, ai: { enabled: true }, consents: allConsents }), false);
    assert.equal(canSubmitDiscovery({ template, web: { ...external, importEnabled: false }, ai: { enabled: true }, consents: allConsents }), false);
    assert.equal(canSubmitDiscovery({ template, web: external, ai: { enabled: false }, consents: allConsents }), false);
    assert.equal(canSubmitDiscovery({ template, web: external, ai: undefined, consents: allConsents }), false);
  });

  test("추천 서비스 꺼짐 안내는 설정을 모두 불러왔고 외부 추천 경로가 꺼졌을 때만 보인다", () => {
    assert.equal(discoveryUnavailable(external, { enabled: false }), true);
    assert.equal(discoveryUnavailable({ ...external, importEnabled: false }, { enabled: true }), true);
    assert.equal(discoveryUnavailable(external, { enabled: true }), false);
    assert.equal(discoveryUnavailable({ catalogEnabled: true }, { enabled: false }), false);
    assert.equal(discoveryUnavailable(undefined, { enabled: false }), false);
    assert.equal(discoveryUnavailable(external, undefined), false);
  });
});

describe("제품 직접 추가", () => {
  const source = (url: string) => ({ url, name: url });

  test("같은 URL은 다시 추가할 수 없다", () => {
    assert.throws(() => validateNewSource([source("https://a.example")], source("https://a.example")), { message: "이미 추가한 페이지입니다." });
  });

  test("후보는 5개까지이며 다섯 번째까지 추가할 수 있다", () => {
    const four = [1, 2, 3, 4].map(index => source(`https://${index}.example`));
    assert.doesNotThrow(() => validateNewSource(four, source("https://5.example")));
    assert.throws(() => validateNewSource([...four, source("https://5.example")], source("https://6.example")), { message: "후보는 최대 5개까지 추가할 수 있습니다." });
  });

  const base = { intentText: "출퇴근", title: "", sources: [source("https://a.example")], templateKey: "EARBUDS" as const, aiConsent: true, webConsent: true, acknowledged: true };

  test("AI와 페이지 수집이 켜져 있을 때만 동의를 보낸다", () => {
    const body = manualCreateRequest({ ...base, ai: { enabled: true }, web: { importEnabled: true } });
    assert.deepEqual(body, { intentText: "출퇴근", title: undefined, selectedSources: base.sources, templateKey: "EARBUDS", aiConsent: true, webConsent: true, sensitiveDataAcknowledged: true });
  });

  test("기능이 꺼져 있거나 설정을 불러오지 못했으면 체크가 남아 있어도 동의를 보내지 않는다", () => {
    const off = manualCreateRequest({ ...base, ai: { enabled: false }, web: { importEnabled: false } });
    assert.equal(off.aiConsent, false);
    assert.equal(off.webConsent, false);
    const unknown = manualCreateRequest({ ...base });
    assert.equal(unknown.aiConsent, false);
    assert.equal(unknown.webConsent, false);
  });

  test("민감정보 확인은 AI 동의가 있을 때만 보낸다", () => {
    assert.equal(manualCreateRequest({ ...base, aiConsent: false, ai: { enabled: true } }).sensitiveDataAcknowledged, false);
    assert.equal(manualCreateRequest({ ...base, acknowledged: false, ai: { enabled: true } }).sensitiveDataAcknowledged, false);
  });

  test("제목은 공백을 지우고 비면 자동 제목을 위해 생략한다", () => {
    assert.equal(manualCreateRequest({ ...base, title: "  내 비교 " }).title, "내 비교");
    assert.equal(manualCreateRequest({ ...base, title: "  " }).title, undefined);
  });
});
