import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { afterEach, expect, test } from "bun:test";
import manifest from "../assistant.json";
import { createServer } from "../src/server.ts";
import { BROWSER_URL_ENV, checkLogin } from "../src/session.ts";
import { forgetLeftTabs } from "../src/tab.ts";
import { startFakeBrowser, type FakeBrowser } from "./fake-browser.ts";
import { SHEET_URL } from "./fake-shop.ts";

let browser: FakeBrowser | null = null;
afterEach(() => browser?.stop());

async function connect(env: Record<string, string>) {
  const client = new Client({ name: "naver-shopping-test", version: "1.0.0" });
  const [clientTransport, serverTransport] =
    InMemoryTransport.createLinkedPair();
  await createServer(env).connect(serverTransport);
  await client.connect(clientTransport);
  return client;
}

test("로그인 쿠키 둘이 있으면 연결됐다고 답하고 탭을 열지 않는다", async () => {
  browser = startFakeBrowser();
  expect(await checkLogin({ [BROWSER_URL_ENV]: browser.url })).toEqual({
    browser: "connected",
    logged_in: true,
  });
  expect(browser.http.some((line) => line.includes("/json/new"))).toBe(false);
});

test("로그인 쿠키가 없으면 로그인 화면 탭을 남기고 login 넘기기로 끝낸다", async () => {
  browser = startFakeBrowser({
    href: "https://nid.naver.com/nidlogin.login",
    loginForm: true,
  });
  browser.cookies.splice(0, 1);
  forgetLeftTabs();
  const client = await connect({ [BROWSER_URL_ENV]: browser.url });
  const result = await client.callTool({
    name: "check_shopping_login",
    arguments: {},
  });
  const body = JSON.parse((result.content as { text: string }[])[0]!.text);
  expect(result.isError).toBeUndefined();
  expect(body.status).toBe("HUMAN_ACTION_REQUIRED");
  expect(body.handoff).toMatchObject({
    code: "NAVER_SHOPPING_LOGIN_REQUIRED",
    need: "login",
  });
  expect(typeof body.handoff.tab).toBe("string");
  expect(browser.http.some((line) => line.includes("/json/new"))).toBe(true);
  forgetLeftTabs();
});

test("중계 주소가 비면 닿지 않음, 모양이 틀리면 입력 오류다", async () => {
  await expect(checkLogin({})).rejects.toMatchObject({
    code: "NAVER_SHOPPING_BROWSER_UNREACHABLE",
  });
  await expect(
    checkLogin({ [BROWSER_URL_ENV]: "file:///etc/passwd" }),
  ).rejects.toMatchObject({
    code: "NAVER_SHOPPING_INVALID_INPUT",
  });
});

test("서버의 도구는 선언과 같고 채우기와 결제 말고는 읽기 전용이며 설명은 선언 그대로다", async () => {
  const client = await connect({});
  const { tools } = await client.listTools();
  expect(tools.map((tool) => tool.name).sort()).toEqual(
    Object.keys(manifest.tools).sort(),
  );
  for (const tool of tools) {
    // 대시보드는 준비 도구가 읽기 전용일 때만 부른다. 채우기와 결제만 계정 상태를 바꾸는 도구다.
    expect(tool.annotations?.readOnlyHint).toBe(
      !["fill_checkout", "execute_payment"].includes(tool.name),
    );
    expect(tool.description).toBe(
      manifest.tools[tool.name as keyof typeof manifest.tools].description,
    );
  }
});

test("상품 고르기 카드 도구는 담당이 고른 값 pick 을 선택 칸으로 받고 고른 까닭은 맡김과 후보 하나뿐이다", async () => {
  const client = await connect({ [BROWSER_URL_ENV]: "http://127.0.0.1:9/x" });
  const { tools } = await client.listTools();
  const offer = tools.find((tool) => tool.name === "prepare_offer");
  const properties = offer?.inputSchema.properties as Record<string, any>;
  expect(offer?.inputSchema.required ?? []).not.toContain("pick");
  expect(Object.keys(properties.pick.properties).sort()).toEqual([
    "options",
    "quantity",
    "reason",
    "seller_url",
  ]);
  expect(properties.pick.properties.reason.enum).toEqual([
    "delegated",
    "single",
  ]);
  expect(properties.pick.required.sort()).toEqual([
    "quantity",
    "reason",
    "seller_url",
  ]);
});

test("도구 오류는 코드만 싣고 중계 주소를 싣지 않는다", async () => {
  const client = await connect({
    [BROWSER_URL_ENV]: "http://127.0.0.1:9/gateway-token-0123456789",
  });
  const result = await client.callTool({
    name: "check_shopping_login",
    arguments: {},
  });
  const text = (result.content as { text: string }[])[0]!.text;
  expect(result.isError).toBe(true);
  expect(JSON.parse(text)).toEqual({
    error: { code: "NAVER_SHOPPING_BROWSER_UNREACHABLE" },
  });
  expect(text).not.toContain("gateway-token");
});

test("상품 찾기는 선택한 정렬을 네이버 검색 주소로 보내고 생략하면 기본 순서를 쓴다", async () => {
  browser = startFakeBrowser({ state: "[]" });
  const client = await connect({ [BROWSER_URL_ENV]: browser.url });
  const sorts = [undefined, "LOW_PRICE", "HIGH_PRICE", "REVIEW"];
  for (const sort of sorts) {
    const result = await client.callTool({
      name: "search_products",
      arguments: { query: "물티슈 100매", ...(sort ? { sort } : {}) },
    });
    expect(result.isError).toBeFalsy();
  }
  const urls = browser.commands
    .filter(({ method }) => method === "Page.navigate")
    .map(({ params }) => new URL(params.url));
  expect(urls.map((url) => [...url.searchParams])).toEqual([
    [["query", "물티슈 100매"]],
    [
      ["query", "물티슈 100매"],
      ["sort", "LOW_PRICE"],
    ],
    [
      ["query", "물티슈 100매"],
      ["sort", "HIGH_PRICE"],
    ],
    [
      ["query", "물티슈 100매"],
      ["sort", "REVIEW"],
    ],
  ]);
});

test("지원하지 않는 정렬은 상품 검색 탭을 열기 전에 거절한다", async () => {
  browser = startFakeBrowser();
  const client = await connect({ [BROWSER_URL_ENV]: browser.url });
  const result = await client.callTool({
    name: "search_products",
    arguments: { query: "물티슈", sort: "RECENT" },
  });
  expect(result.isError).toBe(true);
  expect(browser.http).toEqual([]);
});

test("사람이 해야 하는 화면이면 오류가 아닌 결과에 넘기기 칸(code, need, 남긴 탭)을 싣는다", async () => {
  browser = startFakeBrowser({
    href: "https://nid.naver.com/nidlogin.login",
    loginForm: true,
    state: "[]",
  });
  const client = await connect({ [BROWSER_URL_ENV]: browser.url });
  const result = await client.callTool({
    name: "search_products",
    arguments: { query: "물티슈" },
  });
  expect(result.isError).toBeFalsy();
  const body = JSON.parse((result.content as { text: string }[])[0]!.text);
  expect(body).toMatchObject({
    status: "HUMAN_ACTION_REQUIRED",
    handoff: {
      code: "NAVER_SHOPPING_LOGIN_REQUIRED",
      need: "login",
      tab: "tab-1",
    },
  });
  // 모델이 성공으로 읽지 않도록, 끝나지 않았다는 말과 사람이 풀어야 한다는 안내가 글에 든다.
  expect(body.message).toContain("사람이 해야 하는 화면에서 멈췄");
  expect(body.message).toContain("끝나지 않았");
  expect(body).not.toHaveProperty("error");
  forgetLeftTabs();
});

test("넘기기 결과가 연달아 와도 Hermes 의 연속 실패 집계(isError)에 들어가지 않는다", async () => {
  browser = startFakeBrowser({ captcha: true, state: "[]" });
  const client = await connect({ [BROWSER_URL_ENV]: browser.url });
  // Hermes 는 같은 서버의 isError 결과가 연속 3회면 60초 동안 호출을 막는다. 그 횟수보다 많이 부른다.
  for (let call = 0; call < 5; call++) {
    const result = await client.callTool({
      name: "search_products",
      arguments: { query: "물티슈" },
    });
    expect(result.isError).toBeFalsy();
    const body = JSON.parse((result.content as { text: string }[])[0]!.text);
    expect(body.handoff).toMatchObject({
      code: "NAVER_SHOPPING_CAPTCHA",
      need: "captcha",
    });
  }
  forgetLeftTabs();
});

test("화면 넘기기가 아닌 실패는 그대로 isError 결과다", async () => {
  const client = await connect({});
  const result = await client.callTool({
    name: "search_products",
    arguments: { query: "물티슈" },
  });
  expect(result.isError).toBe(true);
  expect(JSON.parse((result.content as { text: string }[])[0]!.text)).toEqual({
    error: { code: "NAVER_SHOPPING_BROWSER_UNREACHABLE" },
  });
});

test("선언은 입력 칸이 없고 구매 내역 찾기 밖의 도구는 사람이 연 대화에서만 돌며 채우기와 결제가 구매 위험도다", () => {
  expect(manifest.fields).toEqual([]);
  const tools = manifest.tools as Record<
    string,
    { attended_only?: boolean; risk: string; approval?: string }
  >;
  // 구매 내역 찾기만 사람이 없는 실행에서도 부른다(spec DECISION38). 승인도 없다.
  for (const [name, tool] of Object.entries(tools))
    expect(tool.attended_only).toBe(
      name === "find_shopping_purchases" ? undefined : true,
    );
  expect(tools.find_shopping_purchases!.approval).toBeUndefined();
  for (const [name, tool] of Object.entries(tools))
    expect(tool.risk).toBe(
      ["fill_checkout", "execute_payment"].includes(name) ? "PURCHASE" : "READ",
    );
  expect(tools.fill_checkout!.approval).toBe("always");
  expect(manifest.execution_guard).toEqual({
    protocol: "approval-claim-v2",
    prepare_tool: "prepare_checkout",
    offer_tool: "prepare_offer",
    purchase_prepare_tool: "prepare_purchase",
    scope_fields: [],
    operations: { fill_checkout: "CREATE", execute_payment: "CREATE" },
    kinds: { fill_checkout: "CHECKOUT", execute_payment: "PAYMENT" },
    navigation: {
      checkout_pages: ["https://orders.pay.naver.com/"],
      avoid_labels: ["장바구니", "선물하기", "찜"],
    },
  });
  // 주문서 주소는 허락을 두지 않을 곳이라 채우기가 읽는 주문서 호스트를 덮어야 한다.
  expect(
    manifest.execution_guard.navigation.checkout_pages.some((prefix) =>
      SHEET_URL.startsWith(prefix),
    ),
  ).toBe(true);
  expect(new URL(manifest.owner_browser_login_url).hostname).toBe(
    "nid.naver.com",
  );
});
