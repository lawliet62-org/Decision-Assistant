import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

// 완료한 결정의 선택적 구매 기록·회고·기존 예약 알림(BR-REASON-01, BR-DEC-06, outcome-personalization.md).
const backend = "http://127.0.0.1:18080/api/v1/decisions";
const injectState = "http://127.0.0.1:18080/__test/decision-state";

type Decision = { id: string; version: number; currentResolutionId: string; options: { id: string }[]; guidance: Record<string, unknown> };

async function completed(request: APIRequestContext, kind: "CHOSEN" | "DEFERRED" | "ABANDONED"): Promise<Decision> {
  const created = await (await request.post(backend, { data: {
    intentText: "완료 기록 검증", templateKey: "EARBUDS", selectedSources: [{ name: "Alpha", url: "https://example.com/alpha" }],
  } })).json();
  const resolved = await request.post(`${backend}/${created.id}/resolutions`, { data: {
    kind, selectedOptionId: kind === "CHOSEN" ? created.options[0].id : undefined, reasonIds: [], rationale: "완료 기록 검증",
  } });
  expect(resolved.status()).toBe(201);
  return (await request.get(`${backend}/${created.id}`)).json();
}

const outcomeSection = (page: Page) => page.locator("section").filter({ has: page.locator("#outcome") });
const outcomeSelects = (page: Page) => page.locator("#outcome select");

async function openOutcome(page: Page, decision: Decision) {
  await page.goto(`/decisions/${decision.id}`);
  await page.getByRole("button", { name: "선택 사항 · 회고", exact: true }).click();
}

test("후보 선택의 회고는 현재 기록과 version, 잘 맞은 기준·더 엄격히 볼 기준을 함께 보낸다", async ({ page, request }) => {
  const decision = await completed(request, "CHOSEN");
  await openOutcome(page, decision);
  await expect(page.getByRole("heading", { name: "사용 후 회고", exact: true })).toBeVisible();
  const selects = outcomeSelects(page);
  await expect(selects).toHaveCount(5);
  await selects.nth(0).selectOption("5");
  await selects.nth(1).selectOption("PARTIALLY_MET");
  await selects.nth(2).selectOption("false");
  await selects.nth(3).selectOption("착용감");
  await selects.nth(4).selectOption("배터리 적합도");
  await page.getByPlaceholder("예상과 달랐던 점").fill("배터리가 빨리 닳음");
  const sent = page.waitForRequest(r => r.method() === "POST" && r.url().endsWith("/outcome-check-ins"));
  await page.getByRole("button", { name: "회고 저장", exact: true }).click();
  expect((await sent).postDataJSON()).toEqual({
    satisfaction: 5, expectationStatus: "PARTIALLY_MET", notes: "배터리가 빨리 닳음", wouldChooseAgain: false,
    workedWell: "착용감", disappointedBy: "배터리 적합도", resolutionId: decision.currentResolutionId, expectedVersion: decision.version,
  });
  await expect(page.getByText("사용 후 회고를 저장했습니다.")).toBeVisible();
  await expect(outcomeSection(page).getByText(/만족도 5 · PARTIALLY_MET · 배터리가 빨리 닳음/)).toBeVisible();
  await expect(page.getByPlaceholder("예상과 달랐던 점")).toHaveValue("");
});

test("기준을 고르지 않은 후보 선택 회고는 기준을 빈 값으로 보내고 다시 선택할지는 보내지 않는다", async ({ page, request }) => {
  const decision = await completed(request, "CHOSEN");
  await openOutcome(page, decision);
  const sent = page.waitForRequest(r => r.method() === "POST" && r.url().endsWith("/outcome-check-ins"));
  await page.getByRole("button", { name: "회고 저장", exact: true }).click();
  // 기본값: 만족도 4, 아직 판단하기 이른 시점. 빈 기준은 backend가 성향 제안을 만들지 않는 값이다.
  expect((await sent).postDataJSON()).toEqual({
    satisfaction: 4, expectationStatus: "TOO_EARLY", notes: "", workedWell: "", disappointedBy: "",
    resolutionId: decision.currentResolutionId, expectedVersion: decision.version,
  });
});

for (const scenario of [
  { kind: "ABANDONED", heading: "결정 후 회고" },
  { kind: "DEFERRED", heading: "사용 후 회고" },
] as const) {
  test(`${scenario.kind} 회고는 제품 기준을 묻거나 보내지 않는다`, async ({ page, request }) => {
    const decision = await completed(request, scenario.kind);
    await openOutcome(page, decision);
    await expect(page.getByRole("heading", { name: scenario.heading, exact: true })).toBeVisible();
    const selects = outcomeSelects(page);
    await expect(selects.nth(3)).toBeHidden();
    await expect(selects.nth(4)).toBeHidden();
    await expect(selects.nth(3).locator("option")).toHaveCount(1);
    await selects.nth(0).selectOption("2");
    await selects.nth(1).selectOption("NOT_MET");
    await selects.nth(2).selectOption("true");
    await page.getByPlaceholder("예상과 달랐던 점").fill("결정 자체는 괜찮았음");
    const sent = page.waitForRequest(r => r.method() === "POST" && r.url().endsWith("/outcome-check-ins"));
    await page.getByRole("button", { name: "회고 저장", exact: true }).click();
    expect((await sent).postDataJSON()).toEqual({
      satisfaction: 2, expectationStatus: "NOT_MET", notes: "결정 자체는 괜찮았음", wouldChooseAgain: true,
      resolutionId: decision.currentResolutionId, expectedVersion: decision.version,
    });
    await expect(outcomeSection(page).getByText(/만족도 2 · NOT_MET · 결정 자체는 괜찮았음/)).toBeVisible();
  });
}

async function reconsidered(request: APIRequestContext): Promise<Decision> {
  // 이전 기록이 남아 있는 상태에서 현재 기록(currentResolutionId)을 쓰는지 확인하려고 한 번 다시 검토해 완료한다.
  const first = await completed(request, "CHOSEN");
  expect((await request.post(`${backend}/${first.id}/revisions`, { data: { expectedVersion: first.version, mode: "RECONSIDERATION", notPurchased: true } })).ok()).toBe(true);
  const draft = await (await request.get(`${backend}/${first.id}`)).json();
  expect((await request.post(`${backend}/${first.id}/resolutions`, { data: {
    kind: "CHOSEN", selectedOptionId: draft.options[0].id, reasonIds: [], rationale: "다시 검토한 선택", expectedVersion: draft.version,
  } })).status()).toBe(201);
  const decision = await (await request.get(`${backend}/${first.id}`)).json();
  expect(decision.resolutions).toHaveLength(2);
  expect(decision.resolutions.at(-1).id).not.toBe(decision.currentResolutionId);
  return decision;
}

test("구매하지 않기로 함은 현재 기록과 version으로 저장하고 다시 검토를 막지 않는다", async ({ page, request }) => {
  const decision = await reconsidered(request);
  await page.goto(`/decisions/${decision.id}`);
  await expect(page.getByText("구매 상태: 미기록")).toBeVisible();
  const sent = page.waitForRequest(r => r.method() === "PUT" && r.url().endsWith("/purchase"));
  await page.getByRole("button", { name: "구매하지 않기로 함", exact: true }).click();
  expect((await sent).postDataJSON()).toEqual({ expectedVersion: decision.version, resolutionId: decision.currentResolutionId, status: "NOT_PURCHASED" });
  await expect(page.getByText("구매 상태: 구매하지 않기로 함")).toBeVisible();
  // 구매함만 이후 변경·재검토를 막는다(BR-REASON-01).
  await expect(page.getByRole("button", { name: "구매함", exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "다시 검토", exact: true })).toBeDisabled();
  await page.reload();
  await expect(page.getByText("구매 상태: 구매하지 않기로 함")).toBeVisible();
  await page.getByLabel("아직 구매하지 않아 다시 검토합니다").check();
  await page.getByRole("button", { name: "다시 검토", exact: true }).click();
  await expect(page.getByText("다시 검토 중", { exact: false })).toBeVisible();
});

test("다른 곳에서 결정이 바뀐 뒤의 구매 기록은 409를 알리고 구매함으로 표시하지 않는다", async ({ page, request }) => {
  const decision = await completed(request, "CHOSEN");
  await page.goto(`/decisions/${decision.id}`);
  await expect(page.getByText("구매 상태: 미기록")).toBeVisible();
  expect((await request.put(`${backend}/${decision.id}/purchase`, { data: {
    expectedVersion: decision.version, resolutionId: decision.currentResolutionId, status: "PLANNED",
  } })).ok()).toBe(true);
  const response = page.waitForResponse(r => r.request().method() === "PUT" && r.url().endsWith("/purchase"));
  await page.getByRole("button", { name: "구매함", exact: true }).click();
  expect((await response).status()).toBe(409);
  await expect(page.getByText("현재 제품 선택과 최신 내용을 확인하세요.")).toBeVisible();
  await expect(page.getByText("구매 상태: 구매함")).toHaveCount(0);
  await expect(page.getByLabel("아직 구매하지 않아 다시 검토합니다")).toBeVisible();
});

const reminders = {
  pending: "66666666-6666-6666-6666-666666666661",
  sent: "66666666-6666-6666-6666-666666666662",
  skipped: "66666666-6666-6666-6666-666666666663",
};

async function withReminders(request: APIRequestContext, decision: Decision) {
  // 신규 완료는 알림을 만들지 않으므로(BR-DEC-06) 이전 버전의 14일·60일 예약을 상태로 넣는다.
  const injected = await request.post(injectState, { data: { guidance: { ...decision.guidance, reminders: [
    { id: reminders.pending, dueAt: "2026-03-01T15:30:00Z", channel: "EMAIL", status: "PENDING" },
    { id: reminders.sent, dueAt: "2026-04-30T00:00:00Z", channel: "IN_APP", status: "SENT" },
    { id: reminders.skipped, dueAt: "2026-05-01T00:00:00Z", channel: "EMAIL", status: "SKIPPED" },
  ] } } });
  expect(injected.ok()).toBe(true);
}

test("기존 예약 알림은 한국 날짜로 표시하고 대기 중인 알림만 건너뛸 수 있다", async ({ page, request }) => {
  const decision = await completed(request, "CHOSEN");
  await withReminders(request, decision);
  await openOutcome(page, decision);
  const list = outcomeSection(page).locator("li");
  // UTC 2026-03-01 15:30은 한국 날짜 3월 2일이다.
  const pending = list.filter({ hasText: "EMAIL · PENDING" });
  await expect(pending).toContainText("2026. 3. 2.");
  await expect(pending.getByRole("button", { name: "건너뛰기" })).toBeVisible();
  await expect(list.filter({ hasText: "IN_APP · SENT" })).toContainText("2026. 4. 30.");
  await expect(list.filter({ hasText: "IN_APP · SENT" }).getByRole("button")).toHaveCount(0);
  await expect(list.filter({ hasText: "EMAIL · SKIPPED" }).getByRole("button")).toHaveCount(0);
  await expect(outcomeSection(page).getByRole("button", { name: "건너뛰기" })).toHaveCount(1);

  const sent = page.waitForRequest(r => r.method() === "PATCH" && r.url().includes("/reminders/"));
  await pending.getByRole("button", { name: "건너뛰기" }).click();
  const skip = await sent;
  expect(new URL(skip.url()).pathname).toBe(`/api/v1/decisions/${decision.id}/reminders/${reminders.pending}`);
  expect(skip.postDataJSON()).toEqual({ action: "SKIP" });
  await expect(page.getByText("이번 회고 reminder를 건너뜁니다.")).toBeVisible();
  await expect(list.filter({ hasText: "2026. 3. 2." })).toContainText("EMAIL · SKIPPED");
  await expect(outcomeSection(page).getByRole("button", { name: "건너뛰기" })).toHaveCount(0);
});

test("알림 건너뛰기가 실패하면 서버의 안내를 표시하고 알림을 그대로 둔다", async ({ page, request }) => {
  const decision = await completed(request, "CHOSEN");
  await withReminders(request, decision);
  await openOutcome(page, decision);
  await page.route("**/reminders/**", route => route.fulfill({ status: 404, json: { status: 404, detail: "Reminder를 찾을 수 없습니다." } }));
  await outcomeSection(page).getByRole("button", { name: "건너뛰기" }).click();
  await expect(page.getByText("Reminder를 찾을 수 없습니다.")).toBeVisible();
  await expect(page.getByText("이번 회고 reminder를 건너뜁니다.")).toHaveCount(0);
  await expect(outcomeSection(page).locator("li").filter({ hasText: "EMAIL · PENDING" }).getByRole("button", { name: "건너뛰기" })).toBeVisible();
});
