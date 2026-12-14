import { expect, test, type Page, type Request } from "@playwright/test";

// 성향 기억 검토와 회고 이메일 설정(BR-PREF-01, BR-DEC-06). 초기 상태는 mock의 test 전용 경로로 넣는다.
// mock의 목록·변경·삭제 응답은 PreferenceService·ReminderService와 같은 규칙(최근 변경 순, CONFIRM/DISMISS, 없는 id 404)을 따른다.
const mock = "http://127.0.0.1:18080";
const ids = {
  proposed: "55555555-5555-5555-5555-555555555551",
  confirmed: "55555555-5555-5555-5555-555555555552",
  dismissed: "55555555-5555-5555-5555-555555555553",
};
const items = [
  { id: ids.proposed, criterionName: "착용감", statement: "‘착용감’을 중요하게 본 선택이 실제 사용에서 잘 맞았습니다.", strength: 3, status: "PROPOSED", confidence: "LOW" },
  { id: ids.confirmed, criterionName: "배터리 적합도", statement: "다음 무선 이어폰 비교에서는 ‘배터리 적합도’을 더 엄격히 확인합니다.", strength: 2, status: "CONFIRMED", confidence: "MEDIUM" },
  { id: ids.dismissed, templateKey: "LAPTOP", criterionName: "무게", statement: "가벼운 노트북이 잘 맞았습니다.", strength: 1, status: "DISMISSED", confidence: "HIGH" },
];
const emptyText = "선택 후 회고를 남기면 검토할 성향이 여기에 나타납니다.";
const card = (page: Page, statement: string) => page.locator("article").filter({ hasText: statement });
const emailToggle = (page: Page) => page.getByRole("checkbox", { name: /회고 이메일/ });
const isPreferenceWrite = (request: Request) => request.method() !== "GET" && new URL(request.url()).pathname.startsWith("/api/v1/preferences/");

async function seed(request: import("@playwright/test").APIRequestContext, data: { items?: unknown[]; emailEnabled?: boolean }) {
  expect((await request.post(`${mock}/__test/preferences`, { data })).ok()).toBe(true);
}

async function open(page: Page) {
  const list = page.waitForResponse(response => new URL(response.url()).pathname === "/api/v1/preferences" && response.request().method() === "GET");
  const email = page.waitForResponse(response => new URL(response.url()).pathname === "/api/v1/notification-preferences");
  await page.goto("/preferences");
  await Promise.all([list, email]);
}

test("성향 기억이 없으면 빈 안내를 보이고 이메일 설정은 서버 값을 따른다", async ({ page, request }) => {
  for (const enabled of [true, false]) {
    await seed(request, { items: [], emailEnabled: enabled });
    await open(page);
    await expect(page.getByText(emptyText)).toBeVisible();
    await expect(page.locator("article")).toHaveCount(0);
    if (enabled) await expect(emailToggle(page)).toBeChecked(); else await expect(emailToggle(page)).not.toBeChecked();
  }
});

test("상태별로 적용·사용하지 않기 버튼을 나누고 근거와 강도를 표시한다", async ({ page, request }) => {
  await seed(request, { items });
  await open(page);
  await expect(page.getByText(emptyText)).toHaveCount(0);
  // 화면은 서버 응답 순서를 그대로 보여 준다(mock은 backend와 같은 최근 변경 순이며, seed는 앞 항목부터 오래된 순).
  await expect(page.locator("article")).toHaveCount(3);
  await expect(page.locator("article").first()).toContainText("가벼운 노트북이 잘 맞았습니다.");

  const proposed = card(page, items[0].statement);
  await expect(proposed).toContainText("EARBUDS · LOW confidence");
  await expect(proposed).toContainText("적용 기준: 착용감 · 강도 3/3");
  await expect(proposed).toContainText("PROPOSED");
  await expect(proposed.getByRole("button", { name: "다음 결정에 적용" })).toBeVisible();
  await expect(proposed.getByRole("button", { name: "사용하지 않기" })).toBeVisible();
  await expect(proposed.getByRole("button", { name: "삭제" })).toBeVisible();

  const confirmed = card(page, items[1].statement);
  await expect(confirmed).toContainText("적용 기준: 배터리 적합도 · 강도 2/3");
  await expect(confirmed.getByRole("button", { name: "다음 결정에 적용" })).toHaveCount(0);
  await expect(confirmed.getByRole("button", { name: "사용하지 않기" })).toBeVisible();
  await expect(confirmed.getByRole("button", { name: "삭제" })).toBeVisible();

  const dismissed = card(page, items[2].statement);
  await expect(dismissed).toContainText("LAPTOP · HIGH confidence");
  await expect(dismissed).toContainText("DISMISSED");
  await expect(dismissed.getByRole("button", { name: "다음 결정에 적용" })).toBeVisible();
  await expect(dismissed.getByRole("button", { name: "사용하지 않기" })).toHaveCount(0);
  await expect(dismissed.getByRole("button", { name: "삭제" })).toBeVisible();
});

for (const scenario of [
  { name: "다음 결정에 적용", target: 0, action: "CONFIRM", status: "CONFIRMED", hidden: "다음 결정에 적용", shown: "사용하지 않기" },
  { name: "사용하지 않기", target: 1, action: "DISMISS", status: "DISMISSED", hidden: "사용하지 않기", shown: "다음 결정에 적용" },
] as const) {
  test(`'${scenario.name}'은 그 성향에만 ${scenario.action}을 보내고 다시 읽은 상태를 표시한다`, async ({ page, request }) => {
    await seed(request, { items });
    await open(page);
    const item = items[scenario.target];
    const sent = page.waitForRequest(isPreferenceWrite);
    const reload = page.waitForResponse(response => new URL(response.url()).pathname === "/api/v1/preferences" && response.request().method() === "GET");
    await card(page, item.statement).getByRole("button", { name: scenario.name }).click();
    const patch = await sent;
    expect(patch.method()).toBe("PATCH");
    expect(new URL(patch.url()).pathname).toBe(`/api/v1/preferences/${item.id}`);
    expect(patch.postDataJSON()).toEqual({ action: scenario.action });
    await reload;
    const updated = card(page, item.statement);
    await expect(updated).toContainText(scenario.status);
    await expect(updated.getByRole("button", { name: scenario.hidden })).toHaveCount(0);
    await expect(updated.getByRole("button", { name: scenario.shown })).toBeVisible();
    // 변경한 성향은 최근 변경 순 목록의 맨 앞으로 오고, 다른 성향의 상태는 그대로다.
    await expect(page.locator("article").first()).toContainText(item.statement);
    await expect(card(page, items[2].statement)).toContainText("DISMISSED");
    await expect(page.getByText("성향을 변경하지 못했습니다.")).toHaveCount(0);
    await page.reload();
    await expect(card(page, item.statement)).toContainText(scenario.status);
  });
}

test("삭제는 선택한 성향에만 DELETE를 보내고 그 성향만 목록에서 사라진다", async ({ page, request }) => {
  await seed(request, { items });
  await open(page);
  const sent = page.waitForRequest(isPreferenceWrite);
  await card(page, items[1].statement).getByRole("button", { name: "삭제" }).click();
  const deletion = await sent;
  expect(deletion.method()).toBe("DELETE");
  expect(new URL(deletion.url()).pathname).toBe(`/api/v1/preferences/${ids.confirmed}`);
  await expect(card(page, items[1].statement)).toHaveCount(0);
  await expect(page.locator("article")).toHaveCount(2);
  await expect(card(page, items[0].statement)).toBeVisible();
  await expect(card(page, items[2].statement)).toBeVisible();
  await page.reload();
  await expect(page.locator("article")).toHaveCount(2);
  await expect(card(page, items[1].statement)).toHaveCount(0);
  expect((await (await request.get(`${mock}/api/v1/preferences`)).json()).map((item: { id: string }) => item.id).sort()).toEqual([ids.proposed, ids.dismissed]);
});

test("마지막 성향을 삭제하면 빈 안내를 표시한다", async ({ page, request }) => {
  await seed(request, { items: [items[0]] });
  await open(page);
  await expect(page.getByText(emptyText)).toHaveCount(0);
  await card(page, items[0].statement).getByRole("button", { name: "삭제" }).click();
  await expect(page.getByText(emptyText)).toBeVisible();
});

test("목록을 불러오지 못하면 오류를 알린다", async ({ page, request }) => {
  await seed(request, { items });
  await page.route("**/api/v1/preferences", route => route.fulfill({ status: 500, json: { status: 500, detail: "서버 오류" } }));
  await page.goto("/preferences");
  await expect(page.getByText("성향 기억을 불러오지 못했습니다.")).toBeVisible();
  await expect(page.locator("article")).toHaveCount(0);
});

for (const scenario of [
  { button: "다음 결정에 적용", method: "PATCH", message: "성향을 변경하지 못했습니다." },
  { button: "사용하지 않기", method: "PATCH", message: "성향을 변경하지 못했습니다." },
  { button: "삭제", method: "DELETE", message: "성향을 삭제하지 못했습니다." },
] as const) {
  test(`'${scenario.button}' 실패는 오류를 알리고 서버의 성향을 그대로 표시한다`, async ({ page, request }) => {
    await seed(request, { items });
    await open(page);
    await page.route(`**/api/v1/preferences/${ids.proposed}`, route => route.request().method() === scenario.method
      ? route.fulfill({ status: 500, json: { status: 500, detail: "서버 오류" } }) : route.fallback());
    await card(page, items[0].statement).getByRole("button", { name: scenario.button }).click();
    await expect(page.getByText(scenario.message)).toBeVisible();
    const unchanged = card(page, items[0].statement);
    await expect(unchanged).toContainText("PROPOSED");
    await expect(unchanged.getByRole("button", { name: "다음 결정에 적용" })).toBeVisible();
    await expect(page.locator("article")).toHaveCount(3);
    // 가로챈 요청 외의 변경 요청이 mock에 도달하지 않았음을 확인한다.
    const stored = (await (await request.get(`${mock}/api/v1/preferences`)).json()) as { id: string; status: string }[];
    expect(stored.find(item => item.id === ids.proposed)?.status).toBe("PROPOSED");
  });
}

for (const scenario of [
  { from: false, to: true },
  { from: true, to: false },
]) {
  test(`회고 이메일을 ${scenario.to ? "켜면" : "끄면"} 계정 설정에 저장하고 다시 열어도 유지한다`, async ({ page, request }) => {
    await seed(request, { items: [], emailEnabled: scenario.from });
    await open(page);
    const sent = page.waitForRequest(request => request.method() === "PATCH" && new URL(request.url()).pathname === "/api/v1/notification-preferences");
    await emailToggle(page).click();
    expect((await sent).postDataJSON()).toEqual({ emailEnabled: scenario.to });
    if (scenario.to) await expect(emailToggle(page)).toBeChecked(); else await expect(emailToggle(page)).not.toBeChecked();
    await page.reload();
    if (scenario.to) await expect(emailToggle(page)).toBeChecked(); else await expect(emailToggle(page)).not.toBeChecked();
    expect(await (await request.get(`${mock}/api/v1/notification-preferences`)).json()).toEqual({ emailEnabled: scenario.to });
  });
}

test("회고 이메일 변경이 실패하면 오류를 알리고 이전 설정을 표시한다", async ({ page, request }) => {
  await seed(request, { items: [], emailEnabled: false });
  await open(page);
  await page.route("**/api/v1/notification-preferences", route => route.request().method() === "PATCH"
    ? route.fulfill({ status: 503, json: { status: 503, detail: "잠시 후 다시 시도하세요." } }) : route.fallback());
  await emailToggle(page).click();
  await expect(page.getByText("이메일 reminder 설정을 변경하지 못했습니다.")).toBeVisible();
  await expect(emailToggle(page)).not.toBeChecked();
  // 가로챈 요청 외의 변경 요청이 mock에 도달하지 않았음을 확인한다.
  expect(await (await request.get(`${mock}/api/v1/notification-preferences`)).json()).toEqual({ emailEnabled: false });
});

test("결정 화면은 확인한 성향의 적용 내역을 표시하고, 적용한 성향이 없으면 표시하지 않는다", async ({ page, request }) => {
  const created = await (await request.post(`${mock}/api/v1/decisions`, { data: {
    intentText: "성향 적용 표시 검증", templateKey: "EARBUDS", selectedSources: [{ name: "Alpha", url: "https://example.com/alpha" }],
  } })).json();
  await page.goto(`/decisions/${created.id}`);
  await expect(page.getByRole("heading", { name: "비교 준비 상태" })).toBeVisible();
  await expect(page.getByText("과거 결정에서 적용")).toHaveCount(0);

  const applied = [
    { id: ids.confirmed, templateKey: "EARBUDS", criterionName: "배터리 적합도", statement: items[1].statement, strength: 2, status: "CONFIRMED", confidence: "MEDIUM" },
    { id: ids.proposed, templateKey: "EARBUDS", criterionName: "착용감", statement: "착용감을 우선합니다.", strength: 3, status: "CONFIRMED", confidence: "LOW" },
  ];
  expect((await request.post(`${mock}/__test/decision-state`, { data: { guidance: { ...created.guidance, appliedPreferences: applied } } })).ok()).toBe(true);
  await page.reload();
  await expect(page.getByText("과거 결정에서 적용")).toBeVisible();
  const section = page.locator("section").filter({ has: page.getByRole("heading", { name: "비교 준비 상태" }) });
  for (const item of applied) await expect(section.getByText(item.statement, { exact: true })).toBeVisible();
});
