import { expect, test } from "@playwright/test";

// 화면의 날짜는 브라우저 시간대와 관계없이 한국 시간(Asia/Seoul) 기준 YYYY-MM-DD로 표시한다.
// 브라우저를 UTC로 두어 브라우저 시간대에 기대는 구현이면 실패하게 한다.
test.use({ timezoneId: "UTC" });

const backend = "http://127.0.0.1:18080/api/v1/decisions";
// UTC로는 11월 25일이지만 한국 시간으로는 11월 26일 03:52다.
const recordedAt = "2026-11-25T18:52:10Z";
const koreaDate = "2026-11-26";
const utcDate = "2026-11-25";

test("결정 당시 기록과 회고 날짜를 한국 날짜로 표시한다", async ({ page, request }) => {
  const decision = await (await request.post(backend, { data: {
    intentText: "한국 날짜 표시 검증", templateKey: "EARBUDS", selectedSources: [{ name: "Alpha", url: "https://example.com/alpha" }],
  } })).json();
  const resolution = await (await request.post(`${backend}/${decision.id}/resolutions`, { data: {
    kind: "DEFERRED", reasonIds: ["information"], primaryReasonId: "information", rationale: "새벽에 기록한 보류", createdAt: recordedAt,
  } })).json();
  await request.post(`${backend}/${decision.id}/outcome-check-ins`, { data: {
    resolutionId: resolution.id, satisfaction: 4, expectationStatus: "MET", notes: "새벽에 남긴 회고", createdAt: recordedAt,
  } });

  await page.goto(`/decisions/${decision.id}`);
  const summary = page.locator("summary").filter({ hasText: "새벽에 기록한 보류" });
  await expect(summary).toContainText(`${koreaDate} · 보류`);
  await expect(summary).not.toContainText(utcDate);

  await page.getByRole("button", { name: "선택 사항 · 회고", exact: true }).click();
  await expect(page.getByText(`${koreaDate} · 만족도 4`, { exact: false })).toBeVisible();
  await expect(page.getByText(`${utcDate} · 만족도 4`, { exact: false })).toHaveCount(0);
});

test("과거 결정 참고와 AI 해석 날짜를 한국 날짜로 표시한다", async ({ page, request }) => {
  const decision = await (await request.post(backend, { data: {
    intentText: "과거 기록 날짜 검증", templateKey: "EARBUDS", selectedSources: [{ name: "Alpha", url: "https://example.com/alpha" }],
  } })).json();
  const source = { decisionId: "past-decision", resolutionId: "past-resolution", title: "과거 이어폰", kind: "CHOSEN", selectedName: "가상 버즈",
    reasonIds: ["budget"], primaryReasonId: "budget", rationale: "가벼워서 선택", decidedAt: recordedAt, purchaseStatus: "UNRECORDED", outcomes: [] };
  const saved = { sourceDecisionId: source.decisionId, resolutionId: source.resolutionId, provider: "fixture", model: "fixture-model",
    promptVersion: "contextual-memory-v1", createdAt: recordedAt, insight: { summary: "가벼움을 이유로 선택했습니다.", relevance: "이번에도 무게가 중요하면 참고합니다.", conditions: ["무게를 확인하세요."], uncertainty: "현재 후보의 무게는 별도 확인이 필요합니다." } };
  await page.route("**/api/v1/decisions/*/memories", route => route.fulfill({ json: [source] }));
  await page.route("**/api/v1/decisions/*/memories/*/insight", route => route.fulfill({ json: {
    available: true, provider: "fixture", model: "fixture-model", dataNotice: "가상 provider 고지", input: { currentTitle: decision.title, source }, inputHash: "fixture-hash", saved,
  } }));

  await page.goto(`/decisions/${decision.id}`);
  await expect(page.getByText(`${koreaDate} · 과거 이어폰`, { exact: false })).toBeVisible();
  await expect(page.getByText(`AI 해석 · fixture · fixture-model · ${koreaDate}`, { exact: false })).toBeVisible();
  await expect(page.getByText(utcDate, { exact: false })).toHaveCount(0);
});

test("메모 없이 완료한 결정 화면에는 '최근 기록' 줄이 없다", async ({ page, request }) => {
  const decision = await (await request.post(backend, { data: {
    intentText: "메모 없는 완료 검증", templateKey: "EARBUDS", selectedSources: [{ name: "Alpha", url: "https://example.com/alpha" }],
  } })).json();
  await page.goto(`/decisions/${decision.id}`);
  await page.getByRole("button", { name: "3. 선택 기록", exact: true }).click();
  await page.getByLabel("실제로 선택한 후보").selectOption({ label: "Alpha" });
  const sent = page.waitForRequest(r => r.method() === "POST" && r.url().endsWith("/resolutions"));
  await page.getByRole("button", { name: "결정 완료", exact: true }).click();
  // api-contract.md: 새 화면은 완료 요청에 expectedVersion을 반드시 보낸다.
  expect((await sent).postDataJSON()).toMatchObject({ kind: "CHOSEN", rationale: "", expectedVersion: decision.version, selectedOptionId: decision.options[0].id });
  await expect(page.getByRole("heading", { name: "결정을 완료했습니다" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "결정 당시 기록" })).toBeVisible();
  await expect(page.getByText("이유 미입력", { exact: false })).toBeVisible();
  await expect(page.getByText(/최근 기록:/)).toHaveCount(0);
  await page.reload();
  await expect(page.getByRole("heading", { name: "결정 당시 기록" })).toBeVisible();
  await expect(page.getByText(/최근 기록:/)).toHaveCount(0);
});
