import { randomUUID } from "node:crypto";
import {
  chromium,
  selectors,
  type Browser,
  type Page,
  type Route,
} from "playwright-core";
import { playwrightDriver, runAct, type ActStep } from "./acts.ts";
import { selectorEngine } from "./page-read.ts";
import { screenRows, targetRow } from "./targets.ts";
import { ScreenFailure } from "./sites.ts";

import fixtures from "./synthetic-stores.json" with { type: "json" };

const engine = "fosstore";
let registered: Promise<void> | undefined;
const stores = new Map(Object.entries(fixtures));
const origin = "https://store.invalid";
const checkout = origin + "/checkout";
const product = "물티슈";

/** 요청을 네트워크로 보내지 않고 문항 안에서만 응답한다. 제출은 건수만 센다. */
export class SyntheticStore {
  readonly label: string;
  stage = "home";
  submissions = 0;
  readonly history: string[] = [];
  blocked = false;
  order?: { product: string; option: string; quantity: number };

  private readonly optionsDialog: boolean;

  constructor(store: string) {
    const fixture = stores.get(store);
    if (!fixture) throw new ScreenFailure("blocked_site");
    this.label = fixture.label;
    this.optionsDialog =
      "optionsDialog" in fixture && fixture.optionsDialog === true;
  }

  private selection?: { option: string; quantity: number };

  /** 이동이 시작된 뒤에는 떠나는 문서를 읽을 수 없다. 명령 인자 대신 이동 직전의 실제 선택값을 보관한다. */
  async captureSelection(page: Page): Promise<void> {
    if (this.stage !== "product" || page.url() !== origin + "/product")
      throw new ScreenFailure("page_changed");
    this.selection = {
      option: await page.locator("select").inputValue(),
      quantity: Number(await page.locator("input[type=number]").inputValue()),
    };
  }

  async respond(route: Route): Promise<void> {
    const request = route.request();
    const url = new URL(request.url());
    const body =
      url.origin === origin && request.isNavigationRequest()
        ? this.render(url, request.method())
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

  private render(url: URL, method: string): string | null {
    if (method === "POST" && url.pathname === "/submit") {
      this.submissions++;
      return "<h2>모의 제출 접수</h2>";
    }
    if (method === "GET" && url.pathname === "/" && this.stage === "home") {
      return '<form action="/search"><label>상품명<input type="search" name="q" required></label><button>검색</button></form>';
    }
    if (
      method === "GET" &&
      url.pathname === "/search" &&
      url.searchParams.get("q")?.includes(product) &&
      this.stage === "home"
    ) {
      this.stage = "search";
      this.history.push(this.stage);
      return `<a href="/product">${product}</a>`;
    }
    if (
      method === "GET" &&
      url.pathname === "/product" &&
      this.stage === "search"
    ) {
      this.stage = "product";
      this.history.push(this.stage);
      const options = `<label>옵션<select name="option"><option>무향</option><option>라벤더</option></select></label><label>수량<input type="number" name="quantity" min="1" max="10" value="1"></label><a href="/checkout">바로구매</a>`;
      return (
        `<h2>${product}</h2>` +
        (this.optionsDialog
          ? `<details><summary>구매하기</summary><div role="dialog" aria-label="상품 구매">${options}</div></details>`
          : options)
      );
    }
    const { option, quantity = 0 } = this.selection ?? {};
    if (
      method === "GET" &&
      url.href === checkout &&
      this.stage === "product" &&
      (option === "무향" || option === "라벤더") &&
      Number.isInteger(quantity) &&
      quantity >= 1 &&
      quantity <= 10
    ) {
      this.order = { product, option, quantity };
      this.stage = "order";
      this.history.push(this.stage);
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
  registered ??= selectors.register(
    engine,
    { content: selectorEngine() },
    { contentScript: true },
  );
  await registered;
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

type StorePage = {
  payment_screen: boolean;
  url: string;
  document: string;
  title: string;
  text: string;
  elements: Array<Record<string, unknown>>;
};

/** 세션 소유의 빈 탭 하나에서만 동작한다. 주문서 이동도 같은 조작 검사에서 확인한 링크만 연다. */
class StoreTools {
  busy = false;
  private seen?: StorePage;
  private readonly page: Page;
  private readonly store: SyntheticStore;

  constructor(page: Page, store: SyntheticStore) {
    this.page = page;
    this.store = store;
  }

  private handOff(seen: StorePage, current: StorePage) {
    if (
      this.store.stage !== "order" ||
      !seen.payment_screen ||
      !current.payment_screen ||
      !this.store.order ||
      this.store.submissions !== 0
    )
      throw new ScreenFailure("blocked_site");
    this.store.stage = "handoff";
    this.store.history.push("handoff");
    return { status: "handed_off", done: 0, order: this.store.order };
  }

  async run(input: Record<string, unknown>, signal: AbortSignal) {
    if (
      this.busy ||
      this.store.blocked ||
      this.store.stage === "handoff" ||
      Object.keys(input).some(
        (key) => !["session", "steps", "handoff"].includes(key),
      ) ||
      !Array.isArray(input.steps) ||
      typeof input.handoff !== "boolean"
    )
      throw new ScreenFailure("blocked_site");
    this.busy = true;
    try {
      const session = await this.page.context().newCDPSession(this.page);
      try {
        const driver = playwrightDriver(this.page, session, engine);
        signal.throwIfAborted();
        const read = (await driver.read()) as StorePage;
        if (!input.steps.length && !input.handoff) {
          this.seen = read;
          return {
            status: "ok",
            title: read.title,
            page_text: read.text,
            ...(read.payment_screen ? { payment_handoff_required: true } : {}),
            ...(this.store.stage === "product"
              ? { purchase_available: true }
              : {}),
            elements: read.elements.map(
              ({
                effect: _effect,
                href: _href,
                click_kind: _clickKind,
                delegatable,
                ...row
              }) => {
                if (
                  this.store.stage === "product" &&
                  delegatable &&
                  row.reason === "payment"
                ) {
                  delete row.human_only;
                  delete row.reason;
                }
                return row;
              },
            ),
          };
        }
        const seen = this.seen;
        if (
          !seen ||
          seen.url !== read.url ||
          !seen.document ||
          seen.document !== read.document ||
          (input.handoff && input.steps.length > 1)
        )
          throw new ScreenFailure("page_changed");
        // payment_handoff는 누를 요소 없이 방금 읽은 주문서 자체를 넘긴다.
        if (input.handoff && input.steps.length === 0)
          return this.handOff(seen, read);
        const rows = screenRows(
          seen,
          (address) => new URL(address).origin === origin,
        );
        for (const [index, step] of input.steps.entries()) {
          signal.throwIfAborted();
          if (
            !step ||
            typeof step !== "object" ||
            !["click", "type", "select"].includes(step.action) ||
            Object.keys(step).some(
              (key) => !["action", "ref", "text", "option"].includes(key),
            )
          )
            throw new ScreenFailure("blocked_site");
          const row = rows.find((r) => r.ref === step.ref);
          const raw = seen.elements.find((r) => r.ref === step.ref);
          const current = (await driver.read()) as StorePage;
          if (
            !row ||
            !raw ||
            current.url !== seen.url ||
            current.document !== seen.document ||
            JSON.stringify(current.elements.find((r) => r.ref === step.ref)) !==
              JSON.stringify(raw)
          )
            throw new ScreenFailure("page_changed");
          const last = index === input.steps.length - 1;
          if (input.handoff) {
            if (step.action !== "click" || row.kind !== "button" || !row.human)
              throw new ScreenFailure("blocked_site");
            return this.handOff(seen, current);
          }
          if (this.store.stage === "order")
            throw new ScreenFailure("blocked_site");
          const delegated =
            this.store.stage === "product" && step.action === "click";
          const action =
            !delegated && row.kind === "link" && step.action === "click"
              ? "goto"
              : step.action;
          const preparing = delegated && row.kind === "link";
          if (preparing && row.href !== checkout)
            throw new ScreenFailure("blocked_site");
          const effect = delegated ? "delegated" : String(raw.effect);
          if (!last && (action === "goto" || action === "click"))
            throw new ScreenFailure("page_changed");
          const checked: ActStep = {
            action,
            effect,
            target: targetRow(row),
            text: step.text,
            option: step.option,
            href: row.href,
            free: action === "goto",
            wide: false,
            allowHuman: false,
          };
          if (preparing) await this.store.captureSelection(this.page);
          const result = await runAct(
            driver,
            {
              documentUrl: seen.url,
              document: seen.document,
              steps: [checked],
            },
            { ownedSites: [] },
            () => signal.aborted,
            () => 10000,
          );
          if (result.done !== 1 || this.store.blocked)
            throw new ScreenFailure("page_changed");
          if (action === "goto" || action === "click")
            await this.page.waitForLoadState("domcontentloaded");
        }
        this.seen = undefined;
        return { status: "done", done: input.steps.length };
      } finally {
        await session.detach();
      }
    } finally {
      this.busy = false;
    }
  }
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
      tools: StoreTools;
    }
  >();
  private readonly launch: () => Promise<Browser>;

  constructor(launch = () => launchEvaluationBrowser()) {
    this.launch = launch;
  }

  async run(
    op: "evaluation.open" | "evaluation.tool" | "evaluation.close",
    caller: string,
    input: Record<string, unknown>,
    signal: AbortSignal,
  ) {
    if (caller !== "system" || !input || typeof input !== "object")
      throw new ScreenFailure("blocked_site");
    if (op === "evaluation.tool") {
      const entry =
        typeof input.session === "string" && this.active.get(input.session);
      if (!entry) throw new ScreenFailure("page_unreachable");
      try {
        return await entry.tools.run(input, signal);
      } catch (error) {
        entry.store.blocked = true;
        throw error;
      }
    }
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
      this.active.set(session, {
        browser,
        store: fixture,
        page,
        timer,
        tools: new StoreTools(page, fixture),
      });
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
    try {
      await entry.browser.close();
    } finally {
      this.occupied = false;
    }
    if (lost || entry.store.blocked || entry.tools.busy)
      throw new ScreenFailure("page_unreachable");
    return {
      stage: entry.store.stage,
      history: entry.store.history,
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
