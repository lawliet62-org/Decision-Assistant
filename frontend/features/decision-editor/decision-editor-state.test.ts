import { describe, test } from "node:test";
import assert from "node:assert/strict";
import {
  appendNote, criterionSummary, decisionHeading, readinessBadge, discoveryEmptyText, discoveryStageText, evaluationRequest, formatDraftValue, initialStage, isCompletedStatus,
  isEvaluateDisabled, isLlmAvailable, isPending, optionalNumber, upsertCellValue, upsertConstraintResult, weightChoices, type DraftValue,
} from "./decision-editor-state.ts";

const ids = (...values: string[]) => { const queue = [...values]; return () => queue.shift() ?? assert.fail("예상보다 많은 id를 만들었습니다."); };

describe("완료 상태와 시작 단계", () => {
  // BR-REASON-01: 제품 선택·보류·포기는 모두 결정 완료다.
  for (const status of ["CHOSEN", "DEFERRED", "ABANDONED"] as const) {
    test(`${status}는 완료이며 선택 기록 단계에서 연다`, () => {
      assert.equal(isCompletedStatus(status), true);
      assert.equal(initialStage(status), 2);
    });
  }
  // ARCHIVED 이후 허용 동작은 아직 정하지 않았으므로 여기서 고정하지 않는다.
  for (const status of ["DRAFT", null, undefined] as const) {
    test(`${status}는 완료가 아니며 비교 준비에서 연다`, () => {
      assert.equal(isCompletedStatus(status), false);
      assert.equal(initialStage(status), 0);
    });
  }
});

describe("자동 갱신 대상", () => {
  test("DRAFT에서 수집 중이거나 추천이 대기·실행 중이면 갱신한다", () => {
    assert.equal(isPending({ status: "DRAFT", guidance: { processingStatus: "IMPORTING" } }), true);
    assert.equal(isPending({ status: "DRAFT", discovery: { status: "PENDING" } }), true);
    assert.equal(isPending({ status: "DRAFT", discovery: { status: "RUNNING" } }), true);
  });

  test("완료한 결정은 진행 중 표시가 남아 있어도 갱신하지 않는다", () => {
    assert.equal(isPending({ status: "CHOSEN", guidance: { processingStatus: "IMPORTING" } }), false);
    assert.equal(isPending({ status: "DEFERRED", discovery: { status: "RUNNING" } }), false);
  });

  test("수집·추천이 끝났거나 실패하면 갱신하지 않는다", () => {
    for (const status of ["SUCCEEDED", "FAILED", "PARTIAL", null] as const)
      assert.equal(isPending({ status: "DRAFT", guidance: { processingStatus: "READY" }, discovery: status ? { status } : null }), false, String(status));
    assert.equal(isPending({ status: "DRAFT" }), false);
  });
});

describe("AI 관점 평가 동의 경계", () => {
  // BR-AI-01: AI 호출에는 명시적 동의가 필요하다. 생성 시 AI 처리에 동의하지 않은 결정은 Algorithm만 실행한다.
  test("AI가 켜져 있고 결정 생성 시 AI 처리에 동의했을 때만 고를 수 있다", () => {
    assert.equal(isLlmAvailable({ enabled: true }, { aiConsent: true }), true);
    assert.equal(isLlmAvailable({ enabled: true }, { aiConsent: false }), false);
    assert.equal(isLlmAvailable({ enabled: true }, {}), false);
    assert.equal(isLlmAvailable({ enabled: false }, { aiConsent: true }), false);
    assert.equal(isLlmAvailable(undefined, { aiConsent: true }), false);
  });

  test("guidance가 없는 이전 결정은 AI 설정만 본다", () => {
    assert.equal(isLlmAvailable({ enabled: true }, null), true);
    assert.equal(isLlmAvailable({ enabled: true }, undefined), true);
    assert.equal(isLlmAvailable({ enabled: false }, null), false);
  });

  test("AI 관점을 포함할 때만 전송 동의와 민감정보 확인을 보낸다", () => {
    assert.deepEqual(evaluationRequest(7, true, true, true), { expectedVersion: 7, includeLlm: true, aiConsent: true, sensitiveDataAcknowledged: true });
    assert.deepEqual(evaluationRequest(7, true, true, false), { expectedVersion: 7, includeLlm: true, aiConsent: true, sensitiveDataAcknowledged: false });
  });

  test("AI를 쓸 수 없으면 체크가 남아 있어도 동의를 보내지 않는다", () => {
    assert.deepEqual(evaluationRequest(3, true, false, true), { expectedVersion: 3, includeLlm: false, aiConsent: false, sensitiveDataAcknowledged: false });
  });

  test("AI 관점을 고르지 않으면 민감정보 확인이 있어도 보내지 않는다", () => {
    assert.deepEqual(evaluationRequest(0, false, true, true), { expectedVersion: 0, includeLlm: false, aiConsent: false, sensitiveDataAcknowledged: false });
  });

  test("평가 실행은 저장 전 변경, 전송 확인 전 AI 포함, 검증 준비 전이면 막는다", () => {
    const ready = { readiness: "VERIFIED_READY" };
    assert.equal(isEvaluateDisabled({ dirty: false, includeLlm: false, acknowledged: false, guidance: ready }), false);
    assert.equal(isEvaluateDisabled({ dirty: true, includeLlm: false, acknowledged: false, guidance: ready }), true);
    assert.equal(isEvaluateDisabled({ dirty: false, includeLlm: true, acknowledged: false, guidance: ready }), true);
    assert.equal(isEvaluateDisabled({ dirty: false, includeLlm: true, acknowledged: true, guidance: ready }), false);
    assert.equal(isEvaluateDisabled({ dirty: false, includeLlm: false, acknowledged: false, guidance: { readiness: "PROVISIONAL" } }), true);
    assert.equal(isEvaluateDisabled({ dirty: false, includeLlm: false, acknowledged: false, guidance: { readiness: null } }), true);
    assert.equal(isEvaluateDisabled({ dirty: false, includeLlm: false, acknowledged: false, guidance: null }), false);
  });
});

describe("비교표 칸 편집", () => {
  test("빈 칸에 수치를 입력하면 사용자가 확인한 값으로 추가한다", () => {
    const current: DraftValue[] = [];
    const next = upsertCellValue(current, "o1", "c1", "numericValue", "12.5", ids("v1"));
    assert.deepEqual(next, [{ id: "v1", optionId: "o1", criterionId: "c1", certainty: "CONFIRMED", origin: "USER", verificationStatus: "CONFIRMED", numericValue: 12.5 }]);
    assert.deepEqual(current, []);
  });

  test("자동 추출 값을 수정하면 같은 id를 유지하고 USER·CONFIRMED로 바꾸며 출처는 남긴다", () => {
    const current: DraftValue[] = [
      { id: "v1", optionId: "o1", criterionId: "c1", numericValue: 5, certainty: "ESTIMATED", origin: "WEB_EXTRACTED", verificationStatus: "UNREVIEWED", sourceUrl: "https://example.com" },
      { id: "v2", optionId: "o2", criterionId: "c1", numericValue: 9, certainty: "CONFIRMED" },
    ];
    const next = upsertCellValue(current, "o1", "c1", "numericValue", "7", ids());
    assert.deepEqual(next[0], { id: "v1", optionId: "o1", criterionId: "c1", numericValue: 7, certainty: "CONFIRMED", origin: "USER", verificationStatus: "CONFIRMED", sourceUrl: "https://example.com" });
    assert.equal(next[1], current[1]);
    assert.equal(current[0].numericValue, 5);
  });

  test("1~5점을 입력하면 수치를 지우고, 수치를 입력하면 점수를 지운다", () => {
    const current: DraftValue[] = [{ id: "v1", optionId: "o1", criterionId: "c1", numericValue: 3, rating: 2, certainty: "CONFIRMED" }];
    const rated = upsertCellValue(current, "o1", "c1", "rating", "4", ids());
    assert.equal(rated[0].rating, 4);
    assert.equal("numericValue" in rated[0], false);
    const numeric = upsertCellValue(current, "o1", "c1", "numericValue", "8", ids());
    assert.equal(numeric[0].numericValue, 8);
    assert.equal("rating" in numeric[0], false);
  });

  test("칸을 비우면 값을 없음으로 두고 행은 남긴다", () => {
    const current: DraftValue[] = [{ id: "v1", optionId: "o1", criterionId: "c1", numericValue: 3, certainty: "CONFIRMED" }];
    const next = upsertCellValue(current, "o1", "c1", "numericValue", "", ids());
    assert.equal(next.length, 1);
    assert.equal(next[0].numericValue, undefined);
    assert.equal(formatDraftValue(next[0]), undefined);
  });

  test("수치 0은 값 없음이 아니다", () => {
    const next = upsertCellValue([], "o1", "c1", "numericValue", "0", ids("v1"));
    assert.equal(next[0].numericValue, 0);
    assert.equal(formatDraftValue(next[0], "g"), "0 g");
  });

  test("숫자 입력칸의 빈칸은 값 없음, 그 밖은 숫자다", () => {
    assert.equal(optionalNumber(""), undefined);
    assert.equal(optionalNumber("0"), 0);
    assert.equal(optionalNumber("150000"), 150000);
    assert.equal(optionalNumber("-1.5"), -1.5);
  });
});

describe("값과 기준 표시", () => {
  test("값이 없거나 수치·점수가 모두 없으면 미확인(undefined)이다", () => {
    assert.equal(formatDraftValue(undefined, "g"), undefined);
    assert.equal(formatDraftValue({ optionId: "o", criterionId: "c", certainty: "CONFIRMED", numericValue: null, rating: null }, "g"), undefined);
  });

  test("수치에는 단위를 붙이고 점수는 n/5로 표시한다", () => {
    const base = { optionId: "o", criterionId: "c", certainty: "CONFIRMED" as const };
    assert.equal(formatDraftValue({ ...base, numericValue: 5.5 }, "시간"), "5.5 시간");
    assert.equal(formatDraftValue({ ...base, numericValue: 5.5 }, null), "5.5");
    assert.equal(formatDraftValue({ ...base, numericValue: 5.5 }, ""), "5.5");
    assert.equal(formatDraftValue({ ...base, rating: 4 }, "시간"), "4/5");
    assert.equal(formatDraftValue({ ...base, numericValue: 2, rating: 4 }, "g"), "2 g");
  });

  test("중요도 선택지는 1·2·3과 현재 값을 중복 없이 오름차순으로 둔다", () => {
    assert.deepEqual(weightChoices(2), [1, 2, 3]);
    assert.deepEqual(weightChoices(5), [1, 2, 3, 5]);
    assert.deepEqual(weightChoices(0.5), [0.5, 1, 2, 3]);
    assert.deepEqual(weightChoices(null), [1, 2, 3]);
    assert.deepEqual(weightChoices(10), [1, 2, 3, 10]);
  });

  test("수치 기준의 기준값이 없으면 null 대신 미입력으로 표시한다", () => {
    assert.equal(criterionSummary({ name: "무게", weight: 2, kind: "NUMERIC_UTILITY", bestAnchor: null, worstAnchor: null, unit: null }), "무게: 중요도 2 · 최선 미입력, 최악 미입력 ");
    assert.equal(criterionSummary({ name: "무게", weight: 2, kind: "NUMERIC_UTILITY", bestAnchor: 4, worstAnchor: 8, unit: "g" }), "무게: 중요도 2 · 최선 4, 최악 8 g");
    assert.equal(criterionSummary({ name: "무게", weight: 1, kind: "NUMERIC_UTILITY", bestAnchor: 0, worstAnchor: 10, unit: "g" }), "무게: 중요도 1 · 최선 0, 최악 10 g");
  });

  test("1~5점 기준은 점수 범위를 표시한다", () => {
    assert.equal(criterionSummary({ name: "착용감", weight: 3, kind: "RATING_1_TO_5" }), "착용감: 중요도 3 · 1~5점");
  });
});

describe("필수 조건 확인 결과와 메모", () => {
  test("같은 후보·조건의 결과는 id를 유지한 채 바꾸고 목록 끝으로 옮긴다", () => {
    const results = [
      { id: "r1", optionId: "o1", constraintId: "k1", status: "UNKNOWN" as const },
      { id: "r2", optionId: "o2", constraintId: "k1", status: "PASS" as const },
    ];
    assert.deepEqual(upsertConstraintResult(results, "o1", "k1", "FAIL", ids()), [
      results[1], { id: "r1", optionId: "o1", constraintId: "k1", status: "FAIL" },
    ]);
    assert.equal(results[0].status, "UNKNOWN");
  });

  test("새 조합은 새 id로 추가하고 다른 조합을 보존한다", () => {
    const results = [{ id: "r1", optionId: "o1", constraintId: "k1", status: "PASS" as const }];
    assert.deepEqual(upsertConstraintResult(results, "o1", "k2", "PASS", ids("r9")), [results[0], { id: "r9", optionId: "o1", constraintId: "k2", status: "PASS" }]);
  });

  test("과거 기록 참고는 기존 메모 다음 줄에 붙이고 빈 메모는 건너뛴다", () => {
    assert.equal(appendNote("기존", "참고"), "기존\n참고");
    assert.equal(appendNote("", "참고"), "참고");
    assert.equal(appendNote(null, "참고"), "참고");
    assert.equal(appendNote(undefined, "참고"), "참고");
  });
});

describe("추천 진행·빈 결과 안내", () => {
  // BR-DISC-05: 빈 결과의 원인을 구분해 안내한다.
  test("빈 결과의 원인별 안내", () => {
    assert.match(discoveryEmptyText("NO_OFFICIAL_RESULTS"), /공식 판매처의 제품 페이지를 찾지 못했습니다/);
    assert.match(discoveryEmptyText("NO_VERIFIED_OFFERS"), /비교 가능한 가격을 확인하지 못했습니다/);
    assert.match(discoveryEmptyText("NO_NEW_PRODUCTS"), /이전 추천을 제외한 새 제품/);
    assert.match(discoveryEmptyText("CATALOG_EMPTY"), /등록된 제품을 준비 중/);
    assert.equal(discoveryEmptyText("SOMETHING_NEW"), "이번 검색에서 추천할 제품을 확인하지 못했습니다. 제품을 직접 추가할 수 있습니다.");
  });

  test("진행 단계별 안내와 알 수 없는 단계의 기본 안내", () => {
    assert.equal(discoveryStageText("SEARCH"), "공식 판매처에서 제품을 찾고 있습니다…");
    assert.equal(discoveryStageText("PERSISTENCE"), "추천 결과를 저장하고 있습니다…");
    for (const stage of [null, undefined, "", "UNKNOWN_STAGE"]) assert.equal(discoveryStageText(stage), "제품 정보를 찾고 있습니다…");
  });
});

describe("머리글 상태 문구와 배지", () => {
  for (const [status, label] of [
    ["DRAFT", "비교 중"], ["CHOSEN", "결정 완료 · 후보 선택"], ["DEFERRED", "결정 완료 · 보류"],
    ["ABANDONED", "결정 완료 · 구매하지 않음"], ["ARCHIVED", "보관됨"],
  ] as const) {
    test(`${status} 상태는 '${label}'로 표시한다`, () => {
      assert.equal(decisionHeading("EARBUDS", status), `무선 이어폰 · ${label}`);
    });
  }

  test("제품군별 이름을 쓰고, 제품군·상태가 없으면 직접 비교·비교 중으로 표시한다", () => {
    assert.equal(decisionHeading("LAPTOP", "DRAFT"), "노트북 · 비교 중");
    assert.equal(decisionHeading("PHONE", "DRAFT"), "휴대폰 · 비교 중");
    assert.equal(decisionHeading("TABLET", "DRAFT"), "태블릿 · 비교 중");
    assert.equal(decisionHeading("MONITOR", "DRAFT"), "모니터 · 비교 중");
    assert.equal(decisionHeading("CUSTOM", "CHOSEN"), "직접 비교 · 결정 완료 · 후보 선택");
    assert.equal(decisionHeading(undefined, undefined), "직접 비교 · 비교 중");
    assert.equal(decisionHeading(null, null), "직접 비교 · 비교 중");
  });

  test("검증 준비(VERIFIED_READY)일 때만 '검증 준비됨' 배지다", () => {
    assert.deepEqual(readinessBadge({ readiness: "VERIFIED_READY" }), { verified: true, label: "검증 준비됨" });
  });

  for (const guidance of [{ readiness: "PROVISIONAL" as const }, { readiness: null }, {}, null, undefined]) {
    test(`readiness ${JSON.stringify(guidance)}는 '잠정 비교' 배지다`, () => {
      assert.deepEqual(readinessBadge(guidance), { verified: false, label: "잠정 비교" });
    });
  }
});
