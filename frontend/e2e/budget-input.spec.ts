import { expect, test } from "@playwright/test";

test("예산을 만원 단위로 조절·입력하고 원 단위로 전송한다", async ({ page }) => {
  await page.goto("/decisions/new");
  const budget = page.getByRole("textbox", { name: "최대 예산", exact: true });
  await expect(budget).toHaveValue("5");
  for (const [name, value] of [["5만원 늘리기", "10"], ["1만원 늘리기", "11"], ["5만원 줄이기", "6"], ["1만원 줄이기", "5"]]) {
    await page.getByRole("button", { name, exact: true }).click();
    await expect(budget).toHaveValue(value);
  }
  await budget.fill("12");
  await expect(page.getByText("최대 120,000원", { exact: true })).toBeVisible();
  await budget.fill("12.5");
  await expect(budget).toHaveValue("12");
  await budget.fill("-1");
  await expect(budget).toHaveValue("12");
  await budget.fill("10000");
  await expect(page.getByText("최대 100,000,000원", { exact: true })).toBeVisible();
  await expect(page.getByRole("button", { name: "1만원 늘리기", exact: true })).toBeDisabled();
  await expect(page.getByRole("button", { name: "5만원 늘리기", exact: true })).toBeDisabled();
  await expect(page.getByRole("button", { name: "5만원 줄이기", exact: true })).toBeEnabled();
  // 범위 밖 직접 입력(10,001만원, 0만원)은 받지 않고 이전 값을 유지한다.
  await budget.fill("10001");
  await expect(budget).toHaveValue("10000");
  await budget.fill("0");
  await expect(budget).toHaveValue("10000");
  await budget.fill("3");
  await page.getByRole("button", { name: "5만원 줄이기", exact: true }).click();
  await expect(budget).toHaveValue("1");
  await expect(page.getByRole("button", { name: "1만원 줄이기", exact: true })).toBeDisabled();
  await expect(page.getByRole("button", { name: "5만원 줄이기", exact: true })).toBeDisabled();
  await expect(page.getByRole("button", { name: "1만원 늘리기", exact: true })).toBeEnabled();
  await budget.clear();
  await expect(page.getByText("예산 제한 없음", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "5만원부터 설정", exact: true }).click();
  await expect(budget).toHaveValue("5");
  await page.getByRole("button", { name: "제한 없음으로 변경", exact: true }).click();
  await expect(budget).toBeEmpty();
  await budget.fill("12");
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(page.locator("body")).toHaveJSProperty("scrollWidth", 390);
  await page.screenshot({ path: test.info().outputPath("budget-mobile.png"), fullPage: true });
  const sent = page.waitForRequest(request => request.method() === "POST" && request.url().endsWith("/api/v1/decisions"));
  for (const checkbox of await page.getByRole("checkbox").all()) await checkbox.check();
  await page.getByRole("button", { name: "추천 제품 보기", exact: true }).click();
  expect((await sent).postDataJSON().discovery.maxBudget).toBe(120000);
});

// 예산 입력 UI: 기존 비교의 저장 금액은 열기만 해서는 반올림하거나 변경하지 않는다. 증감 버튼은 반올림한 만원 값에서 계산한다.
test("만원 단위가 아닌 저장 예산은 그대로 표시하고 증감 후 적용할 때만 원 단위로 저장한다", async ({ request, page }) => {
  const backend = "http://127.0.0.1:18080/api/v1/decisions";
  const created = await (await request.post(backend, { data: {
    title: "조건 비교 브라우저 검증 (가상제품)", intentText: "가상 제품 비교", templateKey: "EARBUDS", webConsent: false,
    selectedSources: [{ name: "가상 Alpha", url: "https://example.com/alpha" }, { name: "가상 Beta", url: "https://example.com/beta" }],
  } })).json();
  const stored = await request.put(`${backend}/${created.id}/comparison`, { data: { expectedVersion: created.version, settings: { ...created.comparison.settings, maxBudget: 12345 } } });
  expect(stored.status()).toBe(200);
  const saves: unknown[] = [];
  page.on("request", r => { if (r.method() === "PUT" && r.url().endsWith("/comparison")) saves.push(r.postDataJSON()); });
  await page.goto(`/decisions/${created.id}`);
  await page.getByRole("button", { name: "2. 비교·평가", exact: true }).click();
  const budget = page.getByLabel("비교 예산 상한", { exact: true });
  await expect(budget).toHaveValue("1.2345");
  await expect(page.getByText("최대 12,345원", { exact: true })).toBeVisible();
  await expect(page.getByText("저장 조건:", { exact: false })).toContainText("12,345원 이하");
  await page.getByRole("button", { name: "1만원 늘리기", exact: true }).click();
  await expect(budget).toHaveValue("2");
  const saved = page.waitForResponse(r => r.request().method() === "PUT" && r.url().endsWith("/comparison"));
  await page.getByRole("button", { name: "조건 적용", exact: true }).click();
  expect((await saved).status()).toBe(200);
  // 화면을 연 뒤 보낸 저장 요청은 '조건 적용' 한 번뿐이다.
  expect(saves).toEqual([{ expectedVersion: created.version + 1, settings: { ...created.comparison.settings, maxBudget: 20000 } }]);
  await expect(page.getByText("저장 조건:", { exact: false })).toContainText("20,000원 이하");
});
