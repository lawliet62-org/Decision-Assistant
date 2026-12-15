import { describe, test } from "node:test";
import assert from "node:assert/strict";
import {
  apiStatuses, deleteOutcome, groupCounts, groupStatus, hiddenSelectionCount, isScopeSelected, openedStatuses, parseDirection, parsePage, parseSort,
  requestedHasNoResults, requestedStatuses, resetPages, selectedStatuses, selectionErrorMessage, shownStatuses, snapshotsByGroup, toggleOpened,
  type Count, type Summary,
} from "./decision-list-state.ts";

// 기대값의 근거: docs/business-rules.md BR-LIST-01, BR-DELETE-01, BR-DEC-04(보류·포기도 결정 완료 그룹)
const query = (text: string) => new URLSearchParams(text);
const item = (id: string, status: Summary["status"] = "DRAFT"): Summary => ({ id, status, title: id });

describe("상태 그룹", () => {
  test("보류·구매하지 않음은 결정 완료 그룹에 속하고 나머지는 그대로다", () => {
    assert.equal(groupStatus("ABANDONED"), "CHOSEN");
    assert.equal(groupStatus("DEFERRED"), "CHOSEN");
    assert.equal(groupStatus("CHOSEN"), "CHOSEN");
    assert.equal(groupStatus("DRAFT"), "DRAFT");
    assert.equal(groupStatus("ARCHIVED"), "ARCHIVED");
    assert.equal(groupStatus(null), null);
    assert.equal(groupStatus(undefined), undefined);
  });

  test("결정 완료 그룹은 API에 세 완료 상태로 요청한다", () => {
    assert.deepEqual(apiStatuses(["CHOSEN"]), ["CHOSEN", "ABANDONED", "DEFERRED"]);
    assert.deepEqual(apiStatuses(["DRAFT", "CHOSEN", "ARCHIVED"]), ["DRAFT", "CHOSEN", "ABANDONED", "DEFERRED", "ARCHIVED"]);
    assert.deepEqual(apiStatuses([]), []);
  });

  test("상태별 건수를 그룹별로 합치고 count가 없으면 0으로 본다", () => {
    const counts: Count[] = [
      { status: "DRAFT", count: 3 }, { status: "CHOSEN", count: 2 }, { status: "ABANDONED", count: 4 },
      { status: "DEFERRED" }, { status: "ARCHIVED", count: 0 },
    ];
    assert.deepEqual(groupCounts(counts), [{ status: "DRAFT", count: 3 }, { status: "CHOSEN", count: 6 }, { status: "ARCHIVED", count: 0 }]);
  });

  test("응답에 없는 그룹도 0건으로 만든다", () => {
    assert.deepEqual(groupCounts([]), [{ status: "DRAFT", count: 0 }, { status: "CHOSEN", count: 0 }, { status: "ARCHIVED", count: 0 }]);
  });

  test("기존 호환 보관됨 그룹은 해당 결정이 있을 때만 표시한다", () => {
    assert.deepEqual(shownStatuses([{ status: "DRAFT", count: 1 }, { status: "ARCHIVED", count: 0 }]), ["DRAFT", "CHOSEN"]);
    assert.deepEqual(shownStatuses([{ status: "ARCHIVED", count: 1 }]), ["DRAFT", "CHOSEN", "ARCHIVED"]);
    assert.deepEqual(shownStatuses(undefined), ["DRAFT", "CHOSEN"]);
  });
});

describe("URL 탐색 상태", () => {
  const shown = shownStatuses([]);

  test("statuses가 없으면 표시하는 상태 전체를 요청한 것으로 본다", () => {
    assert.deepEqual(requestedStatuses(query(""), shown), ["DRAFT", "CHOSEN"]);
  });

  test("statuses가 비어 있으면 선택한 상태가 없다", () => {
    assert.deepEqual(requestedStatuses(query("statuses="), shown), []);
  });

  test("이전 링크의 구매하지 않음·보류는 결정 완료로 열고, 알 수 없는 값은 무시하며 그룹 순서를 따른다", () => {
    assert.deepEqual(requestedStatuses(query("statuses=ABANDONED"), shown), ["CHOSEN"]);
    assert.deepEqual(requestedStatuses(query("statuses=DEFERRED,DRAFT,UNKNOWN"), shown), ["DRAFT", "CHOSEN"]);
  });

  test("표시하지 않는 보관됨을 지정한 링크는 요청에는 남지만 화면 선택에서는 빠진다", () => {
    const requested = requestedStatuses(query("statuses=ARCHIVED"), shown);
    assert.deepEqual(requested, ["ARCHIVED"]);
    assert.deepEqual(selectedStatuses(requested, shown), []);
  });

  test("open은 이전 링크의 완료 상태를 결정 완료 그룹으로 연다", () => {
    assert.deepEqual(openedStatuses(query("open=ABANDONED,DRAFT")), ["CHOSEN", "DRAFT"]);
    assert.deepEqual(openedStatuses(query("")), [""]);
  });

  test("그룹을 열면 빈 항목을 버리고 추가하며, 닫으면 해당 그룹만 뺀다", () => {
    assert.equal(toggleOpened([""], "DRAFT", false), "DRAFT");
    assert.equal(toggleOpened(["DRAFT"], "CHOSEN", false), "DRAFT,CHOSEN");
    assert.equal(toggleOpened(["DRAFT", "CHOSEN"], "DRAFT", true), "CHOSEN");
  });

  test("정렬은 지원하는 네 기준만 받고 그 밖의 값은 수정일이다", () => {
    for (const sort of ["UPDATED_AT", "CREATED_AT", "TITLE", "TEMPLATE_KEY"]) assert.equal(parseSort(query(`sort=${sort}`)), sort);
    for (const sort of ["", "title", "PRICE", "toString", "__proto__", "hasOwnProperty"]) assert.equal(parseSort(query(`sort=${sort}`)), "UPDATED_AT");
    assert.equal(parseSort(query("")), "UPDATED_AT");
  });

  test("정렬 방향은 ASC만 오름차순이고 기본은 최신순(DESC)이다", () => {
    assert.equal(parseDirection(query("direction=ASC")), "ASC");
    for (const value of ["", "DESC", "asc", "UP"]) assert.equal(parseDirection(query(`direction=${value}`)), "DESC");
    assert.equal(parseDirection(query("")), "DESC");
  });

  const pages: [string, number][] = [
    ["", 0], ["0", 0], ["3", 3], ["1000000", 1000000], ["1000001", 0], ["-1", 0], ["1.5", 0], ["abc", 0], ["Infinity", 0], [" ", 0],
  ];
  for (const [value, expected] of pages) {
    test(`페이지 값 "${value}"는 ${expected}페이지로 읽는다`, () => {
      assert.equal(parsePage(query(value === "" ? "" : `page.DRAFT=${encodeURIComponent(value)}`), "DRAFT"), expected);
    });
  }

  test("페이지는 그룹별로 읽는다", () => {
    const params = query("page.DRAFT=2&page.CHOSEN=5");
    assert.equal(parsePage(params, "DRAFT"), 2);
    assert.equal(parsePage(params, "CHOSEN"), 5);
    assert.equal(parsePage(params, "ARCHIVED"), 0);
  });

  test("필터·정렬 변경은 모든 그룹의 페이지만 지우고 다른 탐색 상태는 남긴다", () => {
    const params = query("page.DRAFT=2&page.CHOSEN=1&page.ARCHIVED=4&open=DRAFT&sort=TITLE&statuses=DRAFT");
    resetPages(params);
    assert.equal(params.toString(), "open=DRAFT&sort=TITLE&statuses=DRAFT");
  });

  test("결정은 있지만 요청한 상태에 결정이 없을 때만 결과 없음 안내를 한다", () => {
    const counts: Count[] = [{ status: "DRAFT", count: 2 }, { status: "CHOSEN", count: 0 }, { status: "ARCHIVED", count: 0 }];
    assert.equal(requestedHasNoResults(counts, ["CHOSEN"]), true);
    assert.equal(requestedHasNoResults(counts, ["ARCHIVED"]), true);
    assert.equal(requestedHasNoResults(counts, ["DRAFT", "CHOSEN"]), false);
    assert.equal(requestedHasNoResults(counts, []), false);
    assert.equal(requestedHasNoResults([{ status: "DRAFT", count: 0 }, { status: "CHOSEN", count: 0 }], ["CHOSEN"]), false);
  });
});

describe("범위 선택 판정", () => {
  const counts: Count[] = [{ status: "DRAFT", count: 2 }, { status: "CHOSEN", count: 1 }, { status: "ARCHIVED", count: 0 }];
  const drafts = [item("a"), item("b")];
  const chosenGroup = [item("c", "ABANDONED")];
  const all = { a: drafts[0], b: drafts[1], c: chosenGroup[0] };

  test("건수가 있는 모든 상태의 snapshot이 건수와 같고 모두 선택돼 있으면 선택된 범위다", () => {
    assert.equal(isScopeSelected(["DRAFT", "CHOSEN"], counts, { DRAFT: drafts, CHOSEN: chosenGroup }, all), true);
  });

  test("건수가 0인 상태는 snapshot이 없어도 판정에서 제외한다", () => {
    assert.equal(isScopeSelected(["DRAFT", "ARCHIVED"], counts, { DRAFT: drafts }, all), true);
  });

  test("범위의 모든 상태가 0건이면 선택된 범위가 아니다", () => {
    assert.equal(isScopeSelected(["ARCHIVED"], counts, {}, all), false);
    assert.equal(isScopeSelected([], counts, {}, all), false);
    assert.equal(isScopeSelected(["DRAFT"], undefined, { DRAFT: drafts }, all), false);
  });

  test("하나라도 선택이 빠지면 선택된 범위가 아니다", () => {
    assert.equal(isScopeSelected(["DRAFT"], counts, { DRAFT: drafts }, { a: drafts[0] }), false);
  });

  test("전체 선택 이후 새 결정이 들어와 건수가 달라지면 선택된 범위가 아니다", () => {
    assert.equal(isScopeSelected(["DRAFT"], [{ status: "DRAFT", count: 3 }], { DRAFT: drafts }, all), false);
  });

  test("전체 선택하지 않은 상태(snapshot 없음)는 개별로 다 골라도 선택된 범위가 아니다", () => {
    assert.equal(isScopeSelected(["DRAFT"], counts, {}, all), false);
  });

  test("id가 없는 결정이 snapshot에 있으면 선택된 범위가 아니다", () => {
    assert.equal(isScopeSelected(["CHOSEN"], counts, { CHOSEN: [{ status: "CHOSEN" }] }, all), false);
  });

  test("전체 선택 응답을 요청 범위의 그룹별로 나누고 범위 밖 그룹은 만들지 않는다", () => {
    const items = [item("a"), item("c", "DEFERRED"), item("d", "CHOSEN"), item("e", "ARCHIVED")];
    assert.deepEqual(snapshotsByGroup(["DRAFT", "CHOSEN"], items), { DRAFT: [items[0]], CHOSEN: [items[1], items[2]] });
    assert.deepEqual(snapshotsByGroup(["ARCHIVED"], []), { ARCHIVED: [] });
  });

  test("현재 펼친 페이지에 보이지 않는 선택 수를 센다", () => {
    assert.equal(hiddenSelectionCount(all, { DRAFT: ["a"], CHOSEN: [] }), 2);
    assert.equal(hiddenSelectionCount(all, { DRAFT: ["a", "b"], CHOSEN: ["c"] }), 0);
    assert.equal(hiddenSelectionCount(all, {}), 3);
    assert.equal(hiddenSelectionCount({}, { DRAFT: ["a"] }), 0);
  });
});

describe("오류와 삭제 결과", () => {
  test("선택 API의 403·404는 오래된 서버 안내, 그 밖은 일반 재시도 안내다", () => {
    assert.match(selectionErrorMessage(403), /서버를 최신 버전으로 다시 시작/);
    assert.match(selectionErrorMessage(404), /서버를 최신 버전으로 다시 시작/);
    for (const status of [400, 401, 409, 500, 503]) assert.equal(selectionErrorMessage(status), "결정 목록을 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.");
  });

  const outcomes: [number, boolean, string][] = [
    [204, true, "DELETED"], [200, true, "DELETED"], [404, false, "DELETED"], [409, false, "CONFLICT"],
    [400, false, "FAILED"], [403, false, "FAILED"], [412, false, "FAILED"], [500, false, "FAILED"],
  ];
  for (const [status, ok, expected] of outcomes) {
    test(`삭제 응답 ${status}는 ${expected}다`, () => assert.equal(deleteOutcome({ ok, status }), expected));
  }
});
