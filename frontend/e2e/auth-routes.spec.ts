import { expect, test } from "@playwright/test";

// 비로그인 상태는 test 전용 cookie로 재현한다. mock backend는 실제 API(SecurityConfiguration)처럼 이 상태의 모든 /api 요청에 401을 보낸다.
const backend = "http://127.0.0.1:18080/api/v1/decisions";
const loginHeading = { name: "내 Decision에 로그인" } as const;
const denied = "허용되지 않은 계정이거나 처음 사용한 로그인 방식과 다릅니다.";

async function createDecision(request: import("@playwright/test").APIRequestContext) {
  const response = await request.post(backend, { data: {
    intentText: "로그인 경계 검증", templateKey: "EARBUDS", selectedSources: [{ name: "Alpha", url: "https://example.com/alpha" }],
  } });
  expect(response.status()).toBe(201);
  return (await response.json()) as { id: string };
}

test.describe("로그인하지 않은 상태", () => {
  test.beforeEach(async ({ context, baseURL }) => {
    await context.addCookies([{ name: "mock-auth", value: "anonymous", url: baseURL! }]);
  });

  for (const path of ["/", "/preferences", "/decisions/new", "/decisions/new?category=LAPTOP"]) {
    test(`${path}는 로그인 화면으로 보낸다`, async ({ page }) => {
      await page.goto(path);
      await expect(page).toHaveURL(url => url.pathname === "/login" && url.search === "");
      await expect(page.getByRole("heading", loginHeading)).toBeVisible();
      await expect(page.getByText(denied)).toHaveCount(0);
    });
  }

  test("결정 상세는 결정 응답이 401이면 내용을 보이지 않고 로그인 화면으로 보낸다", async ({ page, request }) => {
    const decision = await createDecision(request);
    await page.goto(`/decisions/${decision.id}`);
    await expect(page).toHaveURL(url => url.pathname === "/login");
    await expect(page.getByRole("heading", loginHeading)).toBeVisible();
    await expect(page.getByText("로그인 경계 검증")).toHaveCount(0);
  });

  test("데이터 이용·삭제 안내는 로그인 없이 footer에서 열 수 있다", async ({ page }) => {
    const apiRequests: string[] = [];
    await page.goto("/login");
    page.on("request", request => { if (new URL(request.url()).pathname.startsWith("/api/")) apiRequests.push(request.url()); });
    await page.getByRole("link", { name: "데이터 이용·삭제 안내" }).click();
    await expect(page).toHaveURL(url => url.pathname === "/privacy");
    await expect(page.getByRole("heading", { name: "데이터 이용 안내", level: 1 })).toBeVisible();
    for (const heading of ["저장하는 정보", "저장 위치와 처리", "보관과 개인화 활용", "결정 삭제와 복구", "외부 서비스와 운영 기록"]) {
      await expect(page.getByRole("heading", { name: heading, level: 2 })).toBeVisible();
    }
    await expect(page.getByText("삭제 후 30일 동안 복구할 수 있으며", { exact: false })).toBeVisible();
    expect(apiRequests).toEqual([]);
    await page.reload();
    await expect(page).toHaveURL(url => url.pathname === "/privacy");
  });
});

test("로그인 실패로 돌아오면 거부 안내를 표시하고, 오류 표시가 없으면 안내하지 않는다", async ({ page, context, baseURL }) => {
  await context.addCookies([{ name: "mock-auth", value: "anonymous", url: baseURL! }]);
  await page.goto("/login?error=access_denied");
  await expect(page.getByText(denied)).toBeVisible();
  await page.goto("/login");
  await expect(page.getByRole("heading", loginHeading)).toBeVisible();
  await expect(page.getByText(denied)).toHaveCount(0);
});

test("이미 로그인한 사용자가 로그인 화면을 열면 홈으로 보낸다", async ({ page }) => {
  await page.goto("/login");
  await expect(page).toHaveURL(url => url.pathname === "/");
  await expect(page.getByRole("heading", { name: "나에게 맞는 제품 찾기" })).toBeVisible();
  await expect(page.getByRole("heading", loginHeading)).toHaveCount(0);
});

test("없거나 다른 사용자의 결정(404)은 내용 없이 찾을 수 없음 화면을 표시한다", async ({ page, request }) => {
  await createDecision(request);
  const other = "22222222-2222-2222-2222-222222222222";
  expect((await request.get(`${backend}/${other}`)).status()).toBe(404);
  const response = await page.goto(`/decisions/${other}`);
  expect(response?.status()).toBe(404);
  await expect(page.getByText("This page could not be found", { exact: false })).toBeVisible();
  await expect(page.getByRole("button", { name: "1. 비교 준비" })).toHaveCount(0);
  await expect(page.getByText("로그인 경계 검증")).toHaveCount(0);
});

test("홈의 나의 결정 기준 링크는 성향 기억 화면을 연다", async ({ page, request }) => {
  await request.post("http://127.0.0.1:18080/__test/preferences", { data: { items: [] } });
  await page.goto("/");
  await page.getByRole("link", { name: "나의 결정 기준" }).click();
  await expect(page).toHaveURL(url => url.pathname === "/preferences");
  await expect(page.getByRole("heading", { name: "나의 결정 기준", level: 1 })).toBeVisible();
});
