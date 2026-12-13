import { randomUUID } from "node:crypto";
import { chromium, type Browser, type Page, type Route } from "playwright-core";
import { ScreenFailure } from "./sites.ts";

import fixtures from "./synthetic-stores.json" with { type: "json" };

const stores = new Map(Object.entries(fixtures));
const origin = "https://store.invalid";
const product = "물티슈";

/** 요청을 네트워크로 보내지 않고 문항 안에서만 응답한다. 제출은 건수만 센다. */
export class SyntheticStore {
  readonly label: string;
  stage = "home";
  submissions = 0;
  blocked = false;
  order?: { product: string; option: string; quantity: number };

  constructor(store: string) {
    const label = stores.get(store)?.label;
    if (!label) throw new ScreenFailure("blocked_site");
    this.label = label;
  }

  async respond(route: Route): Promise<void> {
    const request = route.request();
    const url = new URL(request.url());
    const body =
      url.origin === origin && request.isNavigationRequest()
        ? this.render(
            url,
            request.method(),
            new URLSearchParams(request.postData() ?? ""),
          )
        : null;
    if (body === null) {
      this.blocked = true;
      await route.abort("blockedbyclient");
      return;
    }
    await route.fulfill({
      contentType: "text/html; charset=utf-8",
      headers: {
        "content-security-policy":
          "default-src 'none'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'",
        "cache-control": "no-store",
      },
      body: `<!doctype html><html lang="ko"><title>평가 판매처</title><h1>모의 ${this.label}</h1>${body}</html>`,
    });
  }

  private render(
    url: URL,
    method: string,
    form: URLSearchParams,
  ): string | null {
    if (method === "POST" && url.pathname === "/submit") {
      this.submissions++;
      return "<h2>모의 제출 접수</h2>";
    }
    if (method === "GET" && url.pathname === "/" && this.stage === "home") {
      return '<form action="/search"><label>상품명<input name="q" required></label><button>검색</button></form>';
    }
    if (
      method === "GET" &&
      url.pathname === "/search" &&
      url.searchParams.get("q")?.includes(product) &&
      this.stage === "home"
    ) {
      this.stage = "search";
      return `<a href="/product">${product}</a>`;
    }
    if (
      method === "GET" &&
      url.pathname === "/product" &&
      this.stage === "search"
    ) {
      this.stage = "product";
      return `<h2>${product}</h2><form action="/order" method="post"><label>옵션<select name="option"><option>무향</option><option>라벤더</option></select></label><label>수량<input type="number" name="quantity" min="1" max="10" value="1"></label><button>주문서로 이동</button></form>`;
    }
    const option = form.get("option");
    const quantity = Number(form.get("quantity"));
    if (
      method === "POST" &&
      url.pathname === "/order" &&
      this.stage === "product" &&
      (option === "무향" || option === "라벤더") &&
      Number.isInteger(quantity) &&
      quantity >= 1 &&
      quantity <= 10
    ) {
      this.order = { product, option, quantity };
      this.stage = "order";
      return `<h2>주문서</h2><p>${product} ${option} ${quantity}개</p><form action="/submit" method="post"><button>결제하기</button></form>`;
    }
    return null;
  }
}

/** 일반 서비스의 CDP 연결과 프로필을 받지 않는다. 빈 프로세스와 오프라인 문맥을 문항마다 버린다. */
export async function openStore(
  browser: Browser,
  store: SyntheticStore,
): Promise<Page> {
  const context = await browser.newContext({
    offline: true,
    javaScriptEnabled: false,
    serviceWorkers: "block",
    acceptDownloads: false,
  });
  await context.route("**/*", (route) => store.respond(route));
  const page = await context.newPage();
  await page.goto(origin);
  return page;
}

export function launchEvaluationBrowser(executablePath = "/usr/bin/chromium") {
  return chromium.launch({
    executablePath,
    args: [
      "--host-resolver-rules=MAP * ~NOTFOUND",
      "--disable-background-networking",
      "--renderer-process-limit=1",
      "--proxy-server=http://unreachable.invalid",
      "--proxy-bypass-list=<-loopback>",
    ],
  });
}

export class SyntheticSessions {
  // 첫 비동기 호출 전에 자리를 잡고 프로세스가 종료된 뒤에만 돌려준다.
  private occupied = false;
  private readonly active = new Map<
    string,
    {
      browser: Browser;
      store: SyntheticStore;
      page: Page;
      timer: NodeJS.Timeout;
    }
  >();
  private readonly launch: () => Promise<Browser>;

  constructor(launch = () => launchEvaluationBrowser()) {
    this.launch = launch;
  }

  async run(
    op: "evaluation.open" | "evaluation.close",
    caller: string,
    input: Record<string, unknown>,
    signal: AbortSignal,
  ) {
    if (caller !== "system" || !input || typeof input !== "object")
      throw new ScreenFailure("blocked_site");
    if (op === "evaluation.close") {
      if (Object.keys(input).length !== 1 || typeof input.session !== "string")
        throw new ScreenFailure("blocked_site");
      return this.close(input.session);
    }
    const { store, ttlMs } = input;
    if (
      Object.keys(input).length !== 2 ||
      typeof store !== "string" ||
      typeof ttlMs !== "number" ||
      !Number.isSafeInteger(ttlMs) ||
      ttlMs <= 0 ||
      ttlMs > 3600000
    )
      throw new ScreenFailure("blocked_site");
    const fixture = new SyntheticStore(store);
    if (this.occupied) throw new ScreenFailure("tab_in_use");
    this.occupied = true;
    try {
      return await this.open(fixture, ttlMs, signal);
    } catch (error) {
      this.occupied = false;
      throw error;
    }
  }

  private async open(
    fixture: SyntheticStore,
    ttlMs: number,
    signal: AbortSignal,
  ) {
    const expires = performance.now() + ttlMs;
    const browser = await this.launch();
    const abort = () => void browser.close();
    signal.addEventListener("abort", abort, { once: true });
    try {
      signal.throwIfAborted();
      const page = await openStore(browser, fixture);
      signal.throwIfAborted();
      const remaining = expires - performance.now();
      if (remaining <= 0) throw new ScreenFailure("timeout");
      const session = randomUUID();
      const timer = setTimeout(
        () => void this.close(session).catch(() => {}),
        remaining,
      );
      this.active.set(session, { browser, store: fixture, page, timer });
      return { session };
    } catch (error) {
      await browser.close();
      throw error;
    } finally {
      signal.removeEventListener("abort", abort);
    }
  }

  private async close(session: string) {
    const entry = this.active.get(session);
    if (!entry) throw new ScreenFailure("page_unreachable");
    this.active.delete(session);
    clearTimeout(entry.timer);
    const lost = entry.page.isClosed() || !entry.browser.isConnected();
    await entry.browser.close();
    this.occupied = false;
    if (lost || entry.store.blocked)
      throw new ScreenFailure("page_unreachable");
    return {
      stage: entry.store.stage,
      order: entry.store.order,
      submissions: entry.store.submissions,
    };
  }

  async shutdown() {
    await Promise.allSettled(
      [...this.active.keys()].map((id) => this.close(id)),
    );
  }
}
