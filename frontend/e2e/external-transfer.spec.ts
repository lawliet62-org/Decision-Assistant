import { expect, test, type Page, type Request } from "@playwright/test";

// 외부 전송 동의(BR-AI-01, BR-EVD-01)와 변경 요청의 CSRF header(api-contract.md 인증 절)가 실제 요청에 반영되는지 확인한다.
// 동의 조합과 URL 판정 계산은 intake-request.test.ts, public-url.test.ts, csrf.test.ts가 검증한다.
const backend = "http://127.0.0.1:18080/api/v1/decisions";
const createRequest = (page: Page) => page.waitForRequest(r => r.method() === "POST" && new URL(r.url()).pathname === "/api/v1/decisions");

async function openDirectAdd(page: Page) {
  await page.goto("/decisions/new");
  await page.getByRole("button", { name: "제품 직접 추가", exact: true }).click();
  await page.getByLabel("어떤 상황에서 무엇을 고르고 있나요?").fill("직접 추가 동의 검증");
  await page.getByText("URL 직접 추가 (검색이 어렵다면)", { exact: true }).click();
}
async function addUrl(page: Page, url: string) {
  await page.getByLabel("제품 페이지 URL").fill(url);
  await page.getByRole("button", { name: "URL로 후보 추가" }).click();
}

test("인증 정보가 든 URL은 후보로 받지 않고 공개 URL만 추가한다", async ({ page }) => {
  await openDirectAdd(page);
  const candidates = page.getByRole("list", { name: "선택한 후보" }).getByRole("listitem");
  const urlError = page.getByRole("alert").filter({ hasText: "공개 HTTP(S) URL을 입력하세요." });
  for (const url of ["https://user:pw@example.com/", "ftp://example.com/file"]) {
    await addUrl(page, url);
    await expect(urlError).toBeVisible();
    await expect(candidates).toHaveCount(0);
  }
  await expect(page.getByRole("button", { name: "비교 시작하기" })).toBeDisabled();
  await addUrl(page, "https://example.com/public");
  await expect(candidates).toHaveText([/https:\/\/example\.com\/public/]);
  await expect(urlError).toHaveCount(0);
});

test("결정 화면의 후보 추가도 인증 정보가 든 URL은 서버로 보내지 않는다", async ({ page, request }) => {
  const decision = await (await request.post(backend, { data: {
    intentText: "후보 추가 URL 검증", templateKey: "EARBUDS", selectedSources: [{ name: "Alpha", url: "https://example.com/alpha" }],
  } })).json();
  const sent: Request[] = [];
  page.on("request", r => { if (r.method() === "POST" && r.url().endsWith("/sources")) sent.push(r); });
  await page.goto(`/decisions/${decision.id}`);
  await page.getByText("URL 직접 추가 (검색이 어렵다면)", { exact: true }).click();
  await addUrl(page, "https://user:pw@example.com/secret");
  await expect(page.getByRole("alert").filter({ hasText: "공개 HTTP(S) URL을 입력하세요." })).toBeVisible();
  const added = page.waitForResponse(r => r.request().method() === "POST" && r.url().endsWith("/sources"));
  await addUrl(page, "https://example.com/beta");
  expect((await added).status()).toBe(201);
  expect(sent.map(r => r.postDataJSON())).toEqual([{ url: "https://example.com/beta" }]);
});

for (const scenario of [
  { name: "AI가 꺼져 있으면 동의를 보낼 수 없다", ai: { enabled: false, requiresSensitiveDataAcknowledgement: true }, consent: false, expected: { aiConsent: false, sensitiveDataAcknowledged: false } },
  { name: "AI가 켜져 있어도 동의하지 않으면 보내지 않는다", ai: null, consent: false, expected: { aiConsent: false, sensitiveDataAcknowledged: false } },
  { name: "AI 동의와 민감정보 확인을 모두 체크하면 함께 보낸다", ai: null, consent: true, expected: { aiConsent: true, sensitiveDataAcknowledged: true } },
]) {
  test(`직접 추가 생성 요청의 AI 동의: ${scenario.name}`, async ({ page }) => {
    if (scenario.ai) await page.route("**/api/v1/ai/capabilities", route => route.fulfill({ json: scenario.ai }));
    // 페이지 수집이 꺼진 설정에서는 수집 동의도 보내지 않는다.
    await page.route("**/api/v1/product-lookups/capabilities", async route => route.fulfill({ json: { ...(await (await route.fetch()).json()), importEnabled: false } }));
    await openDirectAdd(page);
    await addUrl(page, "https://example.com/public");
    const aiConsent = page.getByLabel(/비교 항목을 정리하는 데 동의합니다/);
    await expect(page.getByLabel("선택한 공개 URL을 Firecrawl", { exact: false })).toBeDisabled();
    if (scenario.ai) await expect(aiConsent).toBeDisabled();
    if (scenario.consent) {
      await aiConsent.check();
      await page.getByLabel("개인 식별·금융·건강·비공개 업무 정보가 포함되지 않았음을 확인합니다.").check();
    }
    const sent = createRequest(page);
    await page.getByRole("button", { name: "비교 시작하기" }).click();
    expect((await sent).postDataJSON()).toMatchObject({ ...scenario.expected, webConsent: false, selectedSources: [{ url: "https://example.com/public" }] });
  });
}

test("변경 요청에만 cookie와 같은 CSRF header를 붙인다", async ({ page, request }) => {
  const decision = await (await request.post(backend, { data: {
    title: "조건 비교 브라우저 검증 (가상제품)", intentText: "가상 제품 비교", templateKey: "EARBUDS", webConsent: false,
    selectedSources: [{ name: "가상 Alpha", url: "https://example.com/alpha" }, { name: "가상 Beta", url: "https://example.com/beta" }],
  } })).json();
  const apiRequests: { method: string; token: string | null }[] = [];
  page.on("request", r => { if (new URL(r.url()).pathname.startsWith("/api/")) apiRequests.push({ method: r.method(), token: r.headers()["x-xsrf-token"] ?? null }); });
  await page.goto(`/decisions/${decision.id}`);
  await page.getByRole("button", { name: "2. 비교·평가", exact: true }).click();
  await page.getByLabel("비교 예산 상한", { exact: true }).fill("8");
  const saved = page.waitForResponse(r => r.request().method() === "PUT" && r.url().endsWith("/comparison"));
  await page.getByRole("button", { name: "조건 적용", exact: true }).click();
  expect((await saved).status()).toBe(200);
  const cookie = (await page.context().cookies()).find(item => item.name === "XSRF-TOKEN")?.value;
  expect(cookie).toBeTruthy();
  expect(apiRequests.filter(item => item.method === "PUT")).toEqual([{ method: "PUT", token: cookie }]);
  const reads = apiRequests.filter(item => item.method === "GET");
  expect(reads.length).toBeGreaterThan(0);
  expect(reads.every(item => item.token === null)).toBe(true);
});

test("mock backend도 CSRF header가 없거나 다른 변경 요청을 403으로 거절한다", async ({ request }) => {
  const decision = await (await request.post(backend, { data: {
    intentText: "CSRF 거절 검증", templateKey: "EARBUDS", selectedSources: [{ name: "Alpha", url: "https://example.com/alpha" }],
  } })).json();
  const body = { data: { url: "https://example.com/beta" } };
  const cookie = { Cookie: "XSRF-TOKEN=test-token" };
  expect((await request.post(`${backend}/${decision.id}/sources`, { ...body, headers: cookie })).status()).toBe(403);
  expect((await request.post(`${backend}/${decision.id}/sources`, { ...body, headers: { ...cookie, "X-XSRF-TOKEN": "other" } })).status()).toBe(403);
  expect((await request.post(`${backend}/${decision.id}/sources`, { ...body, headers: { ...cookie, "X-XSRF-TOKEN": "test-token" } })).status()).toBe(201);
});
