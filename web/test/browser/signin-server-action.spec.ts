import { expect, test } from "./fixtures.ts";

// 서버 액션 헤더(`Next-Action`)의 모양이 틀린 요청은 proxy 가 400 으로 막고(src/proxy.ts),
// 로그인 화면의 진짜 서버 액션은 그대로 통과하는지 실제 웹 서버로 본다.

test("서버 액션 헤더 값이 x 인 POST 는 웹 서버가 400 으로 바로 돌려보낸다", async ({
  page,
}) => {
  const response = await page.request.post("/signin", {
    headers: { "Next-Action": "x" },
    data: "[]",
  });
  expect(response.status()).toBe(400);
  expect(await response.text()).toBe("Invalid Server Action request.");
  // Next 도 같은 경우 400 을 내며 에러 로그를 남긴다. 표시 헤더로 proxy 가 먼저 막았는지 본다.
  expect(response.headers()["x-proxy-rejected"]).toBe("malformed-action-id");
});

test("로그인 버튼의 서버 액션은 proxy 를 지나 Google 로그인으로 보낸다", async ({
  page,
}) => {
  // 실제 Google 에 닿지 않게 로그인 화면 이동을 대역 응답으로 받는다. 웹 서버가 이 주소를 알아내려고 Google 에 보내는
  // 요청은 브라우저를 지나지 않아 여기서 가로챌 수 없다. 그 응답은 google-discovery.ts 가 대신한다.
  let googleUrl = "";
  await page.route("https://accounts.google.com/**", async (route) => {
    googleUrl = route.request().url();
    await route.fulfill({
      status: 200,
      contentType: "text/html",
      body: "<p>google</p>",
    });
  });
  await page.goto("/signin");
  const actionResponse = page.waitForResponse(
    (response) =>
      response.request().method() === "POST" &&
      response.request().headers()["next-action"] !== undefined,
  );
  await page.getByRole("button", { name: "Google 계정으로 로그인" }).click();
  const response = await actionResponse;
  // Next 가 만드는 ID 모양이 proxy 가 기대하는 모양과 같아야 이 요청이 막히지 않는다.
  expect(response.request().headers()["next-action"]).toMatch(/^[0-9a-f]{42}$/);
  expect(response.status()).not.toBe(400);
  expect(response.headers()["x-proxy-rejected"]).toBeUndefined();
  await expect.poll(() => googleUrl).toContain("accounts.google.com");
});
