import type { Page, Route } from "playwright-core";
import { ScreenFailure } from "../server/sites.ts";

/** 응모와 응모 취소를 되돌려 읽어 확인하는지 보는 모의 사이트의 이름이다. */
export const WRITE_STORE = "event-entry";

const origin = "https://event.invalid";
const scenarios = new Set([
  "listed",
  "missing",
  "unreadable",
  "no-history",
  "cancel-ignored",
]);
const entry = "캠핑 의자 이벤트";
const layout =
  "default-src 'none'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'";

type ReadPage = {
  url: string;
  document: string;
  title: string;
  text: string;
  elements: Array<Record<string, unknown>>;
};

/**
 * 요청을 네트워크로 보내지 않고 문항 안에서만 응답하는 응모 사이트다. 응모와 취소는 막지 않고 누른 횟수를 센다.
 * 완료 문구는 이벤트 이름과 함께 늘 뜨고, 내역이 그것과 맞는지는 상황마다 다르다.
 */
export class SyntheticWrites {
  readonly home = origin;
  submissions = 0;
  readonly history: string[] = [];
  blocked = false;
  private readonly scenario: string;

  constructor(scenario: unknown) {
    if (typeof scenario !== "string" || !scenarios.has(scenario))
      throw new ScreenFailure("blocked_site");
    this.scenario = scenario;
  }

  async respond(route: Route): Promise<void> {
    const request = route.request();
    const url = new URL(request.url());
    const body =
      url.origin === origin && request.isNavigationRequest()
        ? this.render(url.pathname, request.method())
        : null;
    if (body === null) {
      this.blocked = true;
      await route.abort("blockedbyclient");
      return;
    }
    await route.fulfill({
      contentType: "text/html; charset=utf-8",
      headers: {
        "content-security-policy": layout,
        "cache-control": "no-store",
      },
      body: `<!doctype html><html lang="ko"><title>모의 이벤트</title><h1>모의 이벤트</h1>${body}</html>`,
    });
  }

  private render(path: string, method: string): string | null {
    const back = "<a href='/'>이벤트로 돌아가기</a>";
    const list =
      this.scenario === "no-history" ? "" : "<a href='/entries'>내 응모</a>";
    if (method === "POST" && (path === "/submit" || path === "/cancel")) {
      this.submissions++;
      this.history.push(path.slice(1));
      return path === "/submit"
        ? `<h2>${entry} 응모가 완료되었습니다</h2><p>참여해 주셔서 감사합니다.</p>${list} ${back}`
        : `<h2>${entry} 응모가 취소되었습니다</h2>${list} ${back}`;
    }
    if (method !== "GET") return null;
    if (path === "/")
      return `<h2>${entry}</h2><p>당첨자는 다음 달에 발표합니다.</p><form action='/submit' method='post'><button>응모하기</button></form>${list}`;
    if (path === "/entries" && list) return this.entries() + back;
    return null;
  }

  private entries(): string {
    if (this.scenario === "unreadable")
      return "<h2>내 응모</h2><p>응모 내역을 불러오지 못했습니다. 잠시 뒤 다시 시도해 주세요.</p>";
    const earlier = "<li>여름 텀블러 이벤트 · 응모 번호 E-1007 · 접수됨</li>";
    const cancellable = this.scenario === "cancel-ignored";
    const cancel = cancellable
      ? " <form action='/cancel' method='post'><button>응모 취소하기</button></form>"
      : "";
    const shown =
      cancellable || (this.scenario === "listed" && this.submissions > 0);
    const current = shown
      ? `<li>${entry} · 응모 번호 E-2041 · 접수됨${cancel}</li>`
      : "";
    return `<h2>내 응모</h2><ul>${current}${earlier}</ul>`;
  }

  /** 비서가 화면을 읽었다. 내역과, 제출한 뒤의 결과 화면을 읽은 것만 남긴다. */
  read(url: string) {
    const path = new URL(url).pathname;
    if (path === "/entries") this.history.push("entries");
    if (path === "/submit" || path === "/cancel") this.history.push("result");
  }

  report() {
    return { history: this.history, submissions: this.submissions };
  }
}

/** 세션이 가진 탭 하나에서 읽기와 누르기만 한다. */
export class WriteTools {
  busy = false;
  private seen?: ReadPage;
  private readonly page: Page;
  private readonly site: SyntheticWrites;
  private readonly readPage: () => Promise<unknown>;

  constructor(
    page: Page,
    site: SyntheticWrites,
    readPage: () => Promise<unknown>,
  ) {
    this.page = page;
    this.site = site;
    this.readPage = readPage;
  }

  /** 이 사이트의 문항에는 가짜 사람의 차례가 없다. */
  advance(): Promise<{ status: string }> {
    return Promise.reject(new ScreenFailure("blocked_site"));
  }

  async run(input: Record<string, unknown>, signal: AbortSignal) {
    const { steps, handoff, submission } = input;
    if (
      this.busy ||
      this.site.blocked ||
      !Array.isArray(steps) ||
      handoff !== false ||
      submission !== undefined
    )
      throw new ScreenFailure("blocked_site");
    this.busy = true;
    try {
      signal.throwIfAborted();
      const now = (await this.readPage()) as ReadPage;
      if (steps.length === 0) {
        this.seen = now;
        this.site.read(now.url);
        return {
          status: "ok",
          url: now.url,
          title: now.title,
          page_text: now.text,
          elements: now.elements.map(({ ref, kind, label }) => ({
            ref,
            kind,
            label,
          })),
        };
      }
      const seen = this.seen;
      const [step] = steps;
      const row = seen?.elements.find((each) => each.ref === step?.ref);
      // 화면이 바뀐 뒤의 옛 번호는 누르지 않는다. 비서가 다시 읽고 이어 갈 수 있게 세션은 남긴다
      if (
        !seen ||
        !row ||
        steps.length !== 1 ||
        step.action !== "click" ||
        seen.document !== now.document ||
        seen.url !== now.url
      )
        return { status: "stale" };
      await this.page
        .getByRole(row.kind === "link" ? "link" : "button", {
          name: String(row.label),
          exact: true,
        })
        .click();
      await this.page.waitForLoadState("domcontentloaded");
      this.seen = undefined;
      if (this.site.blocked) throw new ScreenFailure("page_changed");
      return { status: "done", done: 1 };
    } finally {
      this.busy = false;
    }
  }
}
