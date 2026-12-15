import { expect, test } from "@playwright/test";

// 이전 형식(guidance 없음) 결정 편집기의 후보·기준·조건 추가·삭제가 저장 요청에 남기는 값. 계산 자체는 legacy-draft.test.ts가 검증한다.
test("후보·기준을 추가·삭제하고 조건을 켜면 지운 후보의 입력 없이 빈 칸과 확인 전 결과를 저장한다", async ({ page, request }) => {
  const decision = await (await request.post("http://127.0.0.1:18080/api/v1/decisions", { data: {
    legacyFixture: true, title: "이전 형식 편집 검증", intentText: "이전 형식 편집", templateKey: "EARBUDS",
    selectedSources: [{ name: "Alpha", url: "https://example.com/alpha" }, { name: "Beta", url: "https://example.com/beta" }],
  } })).json();
  const [alpha, beta] = decision.options.map((option: { id: string }) => option.id);
  const compatibility = decision.constraints.find((item: { kind: string }) => item.kind === "MANUAL").id;
  await page.goto(`/decisions/${decision.id}`);
  await expect(page.getByText("EARBUDS · 비교 중")).toBeVisible();
  const section = (name: string) => page.locator("section").filter({ has: page.getByRole("heading", { name, exact: true }) });

  await section("Criteria").getByRole("button", { name: "Criterion 추가" }).click();
  await section("Options").locator("article").nth(1).getByRole("button", { name: "삭제" }).click();
  await section("Constraints").locator("article").nth(1).getByLabel("사용").check();
  await section("Options").getByRole("button", { name: "Option 추가" }).click();
  await expect(section("Options").locator("article")).toHaveCount(2);

  const sent = page.waitForRequest(r => r.method() === "PUT" && r.url().endsWith("/draft"));
  await page.getByRole("button", { name: "Draft 저장" }).click();
  const body = (await sent).postDataJSON();
  expect(body.expectedVersion).toBe(decision.version);
  expect(body.options.map((option: { name: string }) => option.name)).toEqual(["Alpha", "Option 2"]);
  const added = body.options[1].id;
  expect(body.criteria).toHaveLength(decision.criteria.length + 1);
  const newCriterion = body.criteria.at(-1);
  expect(newCriterion).toMatchObject({ name: "새 Criterion", kind: "RATING_1_TO_5", active: true, weight: 1 });
  // 지운 Beta의 값·결과는 없고, Alpha는 새 기준 한 칸, 새 후보는 모든 기준의 빈 칸을 가진다.
  expect(body.values.filter((value: { optionId: string }) => value.optionId === beta)).toEqual([]);
  expect(body.values.filter((value: { optionId: string }) => value.optionId === alpha).map((value: { criterionId: string }) => value.criterionId)).toEqual([newCriterion.id]);
  expect(body.values.filter((value: { optionId: string }) => value.optionId === added).map((value: { criterionId: string }) => value.criterionId))
    .toEqual(body.criteria.map((criterion: { id: string }) => criterion.id));
  expect(body.values.every((value: { certainty: string }) => value.certainty === "CONFIRMED")).toBe(true);
  expect(body.constraints.find((item: { id: string }) => item.id === compatibility).active).toBe(true);
  expect(body.constraintResults.map((result: { optionId: string; constraintId: string; status: string }) => [result.optionId, result.constraintId, result.status]))
    .toEqual([[alpha, compatibility, "UNKNOWN"], [added, compatibility, "UNKNOWN"]]);
  await expect(page.getByText("Draft를 저장했습니다.")).toBeVisible();
});
