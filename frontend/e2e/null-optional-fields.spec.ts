import { expect, test } from "@playwright/test";

// 실제 API는 값이 없는 선택 속성을 생략하지 않고 null로 보낸다. 생성 타입은 undefined만 표현하므로 null 응답으로 화면을 확인한다.
// 결정 화면의 첫 응답은 server에서 받으므로 page.route로는 바꿀 수 없다. API로 만들 수 없는 이전 형식 상태는 mock의 test 전용 경로로 넣는다.
const backend = "http://127.0.0.1:18080/api/v1/decisions";
const injectState = "http://127.0.0.1:18080/__test/decision-state";

test("목록이 없는 이전 형식의 결정 당시 기록도 화면이 열린다", async ({ request, page }) => {
  const errors: string[] = [];
  page.on("pageerror", error => errors.push(error.message));
  const created = await (await request.post(backend, { data: {
    title: "조건 비교 브라우저 검증 (가상제품)", intentText: "가상 제품 비교", templateKey: "EARBUDS", webConsent: false,
    selectedSources: [{ name: "가상 Alpha", url: "https://example.com/alpha" }, { name: "가상 Beta", url: "https://example.com/beta" }],
  } })).json();
  expect((await request.post(`${backend}/${created.id}/resolutions`, { data: { kind: "CHOSEN", selectedOptionId: created.options[1].id, rationale: "이전 형식 기록" } })).ok()).toBe(true);
  const decision = await (await request.get(`${backend}/${created.id}`)).json();
  // 이전 형식의 기록에는 options·productFacts key가 없어 API가 null을 보낸다.
  decision.resolutions[0].comparisonSnapshot.options = null;
  decision.resolutions[0].comparisonSnapshot.productFacts = null;
  const injected = await (await request.post(injectState, { data: { resolutions: decision.resolutions } })).json();
  expect(injected.resolutions[0].comparisonSnapshot).toMatchObject({ options: null, productFacts: null });

  await page.goto(`/decisions/${created.id}`);
  await page.getByRole("button", { name: "3. 선택 기록", exact: true }).click();
  await expect(page.getByRole("heading", { name: "결정 당시 기록" })).toBeVisible();
  await page.locator("summary").filter({ hasText: "이전 형식 기록" }).click();
  await expect(page.getByText("선택한 후보 없음 · 당시 근거를 보존한 기록입니다.", { exact: false })).toBeVisible();
  await expect(page.getByText("This page couldn't load", { exact: false })).toHaveCount(0);
  expect(errors).toEqual([]);
});

test("기준값이 없는 수치 기준은 null 대신 미입력으로 표시한다", async ({ request, page }) => {
  const created = await (await request.post(backend, { data: {
    title: "기준값 없는 수치 기준 (가상제품)", intentText: "가상 제품 비교", templateKey: "EARBUDS", webConsent: false,
    selectedSources: [{ name: "가상 Alpha", url: "https://example.com/alpha" }],
  } })).json();
  const criteria = created.criteria.map((criterion: { kind: string }) => criterion.kind === "NUMERIC_UTILITY" ? { ...criterion, bestAnchor: null, worstAnchor: null } : criterion);
  const { title, context, options, values, constraints, constraintResults } = created;
  const saved = await request.put(`${backend}/${created.id}/draft`, { data: { expectedVersion: created.version, title, context, options, criteria, values, constraints, constraintResults } });
  expect(saved.status()).toBe(200);
  expect((await saved.json()).criteria.find((criterion: { kind: string }) => criterion.kind === "NUMERIC_UTILITY")).toMatchObject({ bestAnchor: null, worstAnchor: null });

  await page.goto(`/decisions/${created.id}`);
  await page.getByRole("button", { name: "2. 비교·평가", exact: true }).click();
  await page.locator("summary").filter({ hasText: "비교 값 확인과 평가" }).click();
  await page.locator("summary").filter({ hasText: "점수 기준과 필수 조건" }).click();
  const anchors = page.getByRole("listitem").filter({ hasText: "가격: 중요도 1" });
  await expect(anchors).toContainText("최선 미입력, 최악 미입력");
  await expect(anchors).not.toContainText("null");
  await expect(anchors).not.toContainText("undefined");
});
