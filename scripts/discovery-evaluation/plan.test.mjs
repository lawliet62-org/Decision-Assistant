import { test } from "node:test";
import assert from "node:assert/strict";
import { selectRemaining } from "./plan.mjs";

const cases = [{id:"one"},{id:"two"},{id:"three"}];
const identity = {variant:"a",commit:"abc",jarSha256:"jar",casesSha256:"cases"};
const previous = {...identity,completed:1,unexecuted:["two","three"]};
const rows = [{caseId:"one",decisionId:"decision",metrics:{coverageComplete:true},discovery:{status:"PARTIAL"}}];
const created = [{caseId:"one",decisionId:"decision"}];

test("실패 결과도 재실행하지 않고 시작하지 않은 조건만 선택한다", () => {
  assert.deepEqual(selectRemaining(cases,previous,rows,created,identity), cases.slice(1));
});
test("다른 바이너리나 입력과 결과를 혼합하지 않는다", () => {
  for (const key of Object.keys(identity)) assert.throws(() => selectRemaining(cases,previous,rows,created,{...identity,[key]:"other"}));
});
test("실행 중이거나 계측이 누락된 작업은 자동으로 다시 만들지 않는다", () => {
  assert.throws(() => selectRemaining(cases,previous,[],created,identity));
  assert.throws(() => selectRemaining(cases,previous,[{...rows[0],metrics:{coverageComplete:false}}],created,identity));
  assert.throws(() => selectRemaining(cases,{...previous,unexecuted:["three"]},rows,created,identity));
});

test("이어가기 조건이 맞지 않으면 각 원인으로 거절한다", () => {
  const run = (overrides = {}) => () => selectRemaining(overrides.cases ?? cases, overrides.previous ?? previous, overrides.rows ?? rows,
    overrides.created ?? created, identity);
  assert.throws(run({ created: [...created, { caseId: "two", decisionId: "d2" }] }), /생성됐지만 결과가 확정되지 않은 실행/);
  assert.throws(run({ previous: { ...previous, completed: 2 } }), /생성됐지만 결과가 확정되지 않은 실행/);
  assert.throws(run({ created: [{ caseId: "one", decisionId: "other" }] }), /이전 실행 순서 또는 완료 계측/);
  assert.throws(run({ rows: [{ ...rows[0], caseId: "two" }], created: [{ caseId: "two", decisionId: "decision" }] }), /이전 실행 순서/);
  assert.throws(run({ previous: { ...previous, caseIds: ["one", "two", "two"], unexecuted: ["two", "two"] } }), /알 수 없거나 중복된 조건/);
  assert.throws(run({ previous: { ...previous, caseIds: ["one", "ghost"], unexecuted: ["ghost"] } }), /알 수 없거나 중복된 조건/);
  assert.throws(run({ previous: { ...previous, caseIds: ["one"], unexecuted: [] } }), /남은 미실행 조건이 없습니다/);
});

test("이전 실험의 caseIds와 미실행 목록으로 남은 조건을 고른다", () => {
  // 반환 순서(cases.json 순서인지 caseIds 순서인지)는 문서가 정하지 않아 고정하지 않는다.
  const ordered = { ...previous, caseIds: ["one", "three", "two"], unexecuted: ["three", "two"] };
  assert.deepEqual(selectRemaining(cases, ordered, rows, created, identity).map(item => item.id).sort(), ["three", "two"]);
  const partial = { ...previous, caseIds: ["one", "three"], unexecuted: ["three"] };
  assert.deepEqual(selectRemaining(cases, partial, rows, created, identity), [{ id: "three" }], "이전 실험에 없던 조건은 추가하지 않는다");
});
