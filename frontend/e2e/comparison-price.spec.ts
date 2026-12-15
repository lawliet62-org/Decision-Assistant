import { expect, test } from "@playwright/test";

// BR-CMP-01: 가격 차이는 비교 중인 후보끼리 계산하고, 보류한 후보는 계산에서 뺀다. 가격 판정 계산 자체는 comparison-summary.test.ts가 검증한다.
// fixture 가격: 가상 Alpha 70,000원, 가상 Beta 70,000원, 가상 Gamma 40,000원.
test("보류한 후보를 가격 차이 계산에서 빼고 같은 가격은 '같은 가격'으로 표시한다", async ({ request, page }) => {
  const decision = await (await request.post("http://127.0.0.1:18080/api/v1/decisions", { data: {
    title: "같은 가격 조건 비교 (가상제품)", intentText: "같은 가격 비교", templateKey: "EARBUDS", webConsent: false,
    selectedSources: ["Alpha", "Beta", "Gamma"].map(name => ({ name: `가상 ${name}`, url: `https://example.com/${name.toLowerCase()}` })),
  } })).json();
  await page.goto(`/decisions/${decision.id}`);
  await page.getByRole("button", { name: "2. 비교·평가", exact: true }).click();
  const difference = page.getByRole("region", { name: "추가 비용과 차이" });
  // 가장 싼 Gamma(ANC 충족)가 기준 후보라 Alpha(ANC 미달)·Beta(ANC 충족) 모두 설명할 지원 차이가 없다.
  await expect(difference.locator("p").filter({ hasText: "보다" })).toHaveText([
    "가상 Alpha: 가상 Gamma보다 30,000원 추가",
    "가상 Beta: 가상 Gamma보다 30,000원 추가",
  ]);
  await expect(difference).not.toContainText("은 이 후보가 충족하고 기준 후보는 미달입니다");

  const saved = page.waitForRequest(r => r.method() === "PUT" && r.url().endsWith("/comparison"));
  await page.getByRole("article", { name: "가상 Gamma 조건 비교", exact: true }).getByRole("button", { name: "이 후보 비교 보류", exact: true }).click();
  expect((await saved).postDataJSON().settings.deferredOptionIds).toEqual([decision.options[2].id]);
  await expect(page.getByRole("article", { name: "가상 Gamma 조건 비교", exact: true })).toHaveCount(0);
  await expect(difference.locator("p").filter({ hasText: "보다" })).toHaveText(["가상 Beta: 가상 Alpha보다 0원 차이 · 같은 가격"]);
  await expect(difference).not.toContainText("Gamma");
  // 같은 가격의 기준 후보는 응답 순서상 앞의 Alpha이며, Alpha의 ANC 미달과 Beta의 충족만 지원 차이로 설명한다.
  await expect(difference).toContainText("선택한 조건 중 ANC 지원은 이 후보가 충족하고 기준 후보는 미달입니다.");
});
