import { createServer } from "node:http";
import type { AddressInfo } from "node:net";
import {
  chromium,
  expect,
  test,
  type BrowserContext,
  type Page,
} from "@playwright/test";

/**
 * Control Plane 이 간편 로그인 단추를 누른 뒤 계정 로그인 탭을 따라갈 때 기대는 실제 Chromium 의 CDP 사건을 본다
 * (docs/features/browser/in-chat-login/design.md 의 「PR7 고른 단추와 새 탭, 팝업」). 서버를 부르지 않는다.
 *
 * - 로그인 탭이 연 팝업, `noopener` 팝업, `target=_blank` 링크, `rel="noopener noreferrer"` 링크의 `Target.targetCreated` 가 `openerId` 로
 *   로그인 탭을 가리키고, 다른 탭이 연 탭은 다른 탭을 가리킨다
 * - 스스로 곧 닫히는 팝업의 `Target.targetDestroyed` 가 1초 안에 온다(계정 세션으로 곧바로 돌아오는 팝업)
 * - 같은 탭이 다른 등록 도메인을 302 로 거쳐 돌아오면 최상위 frame 의 `Network.requestWillBeSent`(문서)에 그 도메인 주소가 있고,
 *   끼워진 화면의 문서 요청은 최상위 frame 번호가 다르다
 */
const SITE = "https://shop.example.com";
const ACCOUNT = "https://accounts.idp.example.net";

type TargetEvent = {
  method: string;
  targetId: string;
  openerId?: string;
  at: number;
};

async function serve(context: BrowserContext) {
  await context.route(`${SITE}/**`, async (route) => {
    const url = new URL(route.request().url());
    if (url.pathname === "/self-close") {
      await route.fulfill({
        contentType: "text/html",
        body: "<script>window.close()</script>",
      });
      return;
    }
    await route.fulfill({
      contentType: "text/html; charset=utf-8",
      body: `<a id="blank" href="${ACCOUNT}/login" target="_blank">새 탭</a>
        <a id="noopener" href="${ACCOUNT}/login" target="_blank" rel="noopener noreferrer">새 탭</a>`,
    });
  });
  await context.route(`${ACCOUNT}/**`, async (route) => {
    await route.fulfill({
      contentType: "text/html",
      body: "<p>계정 로그인</p>",
    });
  });
}

async function targetId(page: Page) {
  const session = await page.context().newCDPSession(page);
  const info = (await session.send("Target.getTargetInfo")) as {
    targetInfo: { targetId: string };
  };
  await session.detach();
  return info.targetInfo.targetId;
}

test.beforeEach(({ browserName }) => {
  test.skip(browserName !== "chromium", "CDP 사건은 Chromium 에서만 본다");
});

test("로그인 탭이 연 팝업과 새 탭은 openerId 가 로그인 탭이고, 다른 탭이 연 탭은 아니다", async ({
  browser,
}) => {
  const context = await browser.newContext();
  await serve(context);
  const login = await context.newPage();
  const other = await context.newPage();
  await login.goto(`${SITE}/login`);
  await other.goto(`${SITE}/other`);
  const loginId = await targetId(login);
  const otherId = await targetId(other);

  const cdp = await browser.newBrowserCDPSession();
  const events: TargetEvent[] = [];
  cdp.on("Target.targetCreated", ({ targetInfo }) =>
    events.push({
      method: "created",
      targetId: targetInfo.targetId,
      openerId: targetInfo.openerId,
      at: Date.now(),
    }),
  );
  await cdp.send("Target.setDiscoverTargets", { discover: true });
  const existing = new Set(events.map((event) => event.targetId));
  events.length = 0;

  await login.evaluate(
    (url) => window.open(url, "popup", "width=400,height=600"),
    `${ACCOUNT}/login`,
  );
  await login.evaluate(
    (url) => window.open(url, "_blank", "noopener"),
    `${ACCOUNT}/login`,
  );
  await login.click("#blank");
  await login.click("#noopener");
  await other.evaluate(
    (url) => window.open(url, "elsewhere"),
    `${ACCOUNT}/login`,
  );
  await expect
    .poll(() => events.filter((event) => !existing.has(event.targetId)).length)
    .toBeGreaterThanOrEqual(5);

  const openers = events
    .filter((event) => !existing.has(event.targetId))
    .map((event) => event.openerId);
  expect(openers.filter((opener) => opener === loginId)).toHaveLength(4);
  expect(openers.filter((opener) => opener === otherId)).toHaveLength(1);
  await cdp.detach();
  await context.close();
});

test("스스로 곧 닫히는 팝업은 생긴 지 1초 안에 targetDestroyed 가 온다", async ({
  browser,
}) => {
  const context = await browser.newContext();
  await serve(context);
  const login = await context.newPage();
  await login.goto(`${SITE}/login`);
  const loginId = await targetId(login);
  const cdp = await browser.newBrowserCDPSession();
  const events: TargetEvent[] = [];
  cdp.on("Target.targetCreated", ({ targetInfo }) =>
    events.push({
      method: "created",
      targetId: targetInfo.targetId,
      openerId: targetInfo.openerId,
      at: Date.now(),
    }),
  );
  cdp.on("Target.targetDestroyed", ({ targetId: id }) =>
    events.push({ method: "destroyed", targetId: id, at: Date.now() }),
  );
  await cdp.send("Target.setDiscoverTargets", { discover: true });

  await login.evaluate(
    (url) => window.open(url, "popup", "width=400,height=600"),
    `${SITE}/self-close`,
  );
  await expect
    .poll(() => events.some((event) => event.method === "destroyed"))
    .toBe(true);

  const created = events.find(
    (event) => event.method === "created" && event.openerId === loginId,
  )!;
  const destroyed = events.find(
    (event) =>
      event.method === "destroyed" && event.targetId === created.targetId,
  )!;
  expect(destroyed.at - created.at).toBeLessThan(1000);
  await cdp.detach();
  await context.close();
});

test("다른 등록 도메인을 302 로 거쳐 돌아오는 같은 탭은 최상위 frame 문서 요청에 그 도메인이 남는다", async () => {
  // 가로채기로는 302 를 따라가지 않아, 로컬 서버와 이름 바꾸기 규칙으로 두 등록 도메인을 만든다
  const server = createServer((request, response) => {
    const host = (request.headers.host ?? "").split(":")[0];
    const port = (server.address() as AddressInfo).port;
    if (host === "shop.example.com" && request.url === "/go") {
      response
        .writeHead(302, {
          location: `http://accounts.idp.example.net:${port}/authorize`,
        })
        .end();
    } else if (
      host === "accounts.idp.example.net" &&
      request.url === "/authorize"
    ) {
      response
        .writeHead(302, { location: `http://shop.example.com:${port}/back` })
        .end();
    } else {
      response
        .writeHead(200, { "content-type": "text/html; charset=utf-8" })
        .end(
          host === "shop.example.com"
            ? `<iframe src="http://accounts.idp.example.net:${port}/frame"></iframe>`
            : "<p>계정</p>",
        );
    }
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  const port = (server.address() as AddressInfo).port;
  const browser = await chromium.launch({
    args: [
      "--host-resolver-rules=MAP *.example.com 127.0.0.1, MAP *.example.net 127.0.0.1",
    ],
  });
  try {
    const login = await browser.newPage();
    const session = await login.context().newCDPSession(login);
    const tree = (await session.send("Page.getFrameTree")) as {
      frameTree: { frame: { id: string } };
    };
    const top = tree.frameTree.frame.id;
    const documents: { frameId: string; url: string }[] = [];
    session.on("Network.requestWillBeSent", (event) => {
      if (event.type === "Document")
        documents.push({ frameId: event.frameId!, url: event.request.url });
    });
    await session.send("Network.enable");

    await login.goto(`http://shop.example.com:${port}/login`);
    await login.goto(`http://shop.example.com:${port}/go`);
    await expect(login).toHaveURL(`http://shop.example.com:${port}/back`);

    const topHosts = documents
      .filter((each) => each.frameId === top)
      .map((each) => new URL(each.url).hostname);
    expect(topHosts).toContain("accounts.idp.example.net");
    expect(topHosts.at(-1)).toBe("shop.example.com");
    // 사이트 화면에 끼워진 계정 도메인 화면은 최상위 frame 이 아니다
    const framed = documents.filter(
      (each) => new URL(each.url).pathname === "/frame",
    );
    expect(framed.length).toBeGreaterThan(0);
    expect(framed.every((each) => each.frameId !== top)).toBe(true);
  } finally {
    await browser.close();
    server.close();
  }
});
