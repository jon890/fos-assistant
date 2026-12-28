// 모의 가게의 화면을 창 없는 Chromium 에서 사람처럼 누른다. 새 창도 첫 요청을 보내기 전에 붙는다.
import { setTimeout as pause } from "node:timers/promises";

import { CLOSED, type Chromium, type Params } from "./chromium.ts";

/** 조건이 맞을 때까지 다시 본다. 화면이 바뀌는 중에 난 오류는 다시 보고, 끝내 안 되면 마지막 까닭을 적는다. */
export async function until<T>(
  what: string,
  look: () => Promise<T | undefined | false>,
): Promise<T> {
  const end = performance.now() + 10_000;
  let last = "";
  while (performance.now() < end) {
    try {
      const seen = await look();
      if (seen) return seen;
    } catch (error) {
      last = error instanceof Error ? ` (${error.message})` : "";
    }
    await pause(30);
  }
  throw new Error(`${what}: 10초 안에 되지 않았다${last}`);
}

/** 탭이나 새 창 하나다. */
export class Page {
  /** 떠 있는 확인 창의 글이다. */
  dialog?: string;
  readonly target: string;
  readonly context: string;
  private readonly send: (method: string, params?: Params) => Promise<Params>;

  constructor(
    target: string,
    context: string,
    send: (method: string, params?: Params) => Promise<Params>,
  ) {
    this.target = target;
    this.context = context;
    this.send = send;
  }

  async open(url: string): Promise<void> {
    const { errorText } = await this.send("Page.navigate", { url });
    if (errorText)
      throw new Error(`${url} 을 열지 못했다: ${String(errorText)}`);
  }

  /** 제품의 화면 읽기처럼 화면의 스크립트가 닿지 못하는 실행 공간에서 돌린다. */
  async evaluateApart<T>(expression: string): Promise<T> {
    const { executionContextId } = await this.send("Page.createIsolatedWorld", {
      frameId: this.target,
      worldName: "fos-read",
    });
    return this.evaluate(expression, executionContextId as number);
  }

  async evaluate<T>(expression: string, contextId?: number): Promise<T> {
    const { result, exceptionDetails } = (await this.send("Runtime.evaluate", {
      expression,
      contextId,
      returnByValue: true,
    })) as {
      result: { value: T };
      exceptionDetails?: { exception?: { description?: string } };
    };
    if (exceptionDetails)
      throw new Error(exceptionDetails.exception?.description ?? expression);
    return result.value;
  }

  /** 화면에 보이는 글이다. */
  text(): Promise<string> {
    return this.evaluate<string>("document.body.innerText");
  }

  async sees(...texts: string[]): Promise<void> {
    let seen = "";
    await until(`화면에 「${texts.join("」, 「")}」 가 보이기`, async () => {
      seen = await this.text();
      return texts.every((one) => seen.includes(one));
    }).catch((error: Error) => {
      throw new Error(`${error.message}\n지금 화면: ${seen.slice(0, 600)}`);
    });
  }

  /**
   * 보이고 가려지지 않은 요소의 한가운데를 마우스로 누른다.
   * Chromium 은 첫 화면을 그리기 전의 입력을 버리므로, 다 뜨고 자리가 멈춘 뒤에 누른다.
   */
  async click(selector: string, name = ""): Promise<void> {
    type Spot = { x: number; y: number };
    let before: Spot | undefined;
    const spot = await until(`${selector} ${name} 누르기`, async () => {
      const now = await this.evaluate<Spot | undefined>(`(() => {
        if (document.readyState !== "complete" ||
          !performance.getEntriesByName("first-contentful-paint").length) return;
        const found = [...document.querySelectorAll(${JSON.stringify(selector)})]
          .find((one) => one.checkVisibility() && !one.disabled &&
            one.textContent.includes(${JSON.stringify(name)}));
        if (!found) return;
        found.scrollIntoView({ block: "center", behavior: "instant" });
        // 두 줄로 접힌 링크는 전체의 가운데가 비어 있을 수 있어 첫 줄을 누른다
        const box = found.getClientRects()[0];
        const x = box.x + box.width / 2, y = box.y + box.height / 2;
        const top = document.elementFromPoint(x, y);
        return found.contains(top) && x <= innerWidth ? { x, y } : undefined;
      })()`);
      const still = now && now.x === before?.x && now.y === before.y;
      before = now;
      return still && now;
    });
    const mouse = (type: string) =>
      this.send("Input.dispatchMouseEvent", {
        type,
        ...spot,
        button: "left",
        clickCount: 1,
      });
    await mouse("mousePressed");
    // 누르면 스스로 닫히는 결제 창은 떼는 명령에 답하기 전에 사라진다. 눌린 것이므로 실패로 보지 않는다
    await mouse("mouseReleased").catch((error: Error) => {
      if (!error.message.endsWith(CLOSED)) throw error;
    });
  }

  /** 칸을 비우고 글을 넣은 뒤 칸을 떠난다. */
  async fill(selector: string, text: string): Promise<void> {
    await this.click(selector);
    await this.evaluate(`document.activeElement.select()`);
    await this.send("Input.insertText", { text });
    await this.evaluate(`document.activeElement.blur()`);
  }

  async answerDialog(accept: boolean): Promise<void> {
    await this.send("Page.handleJavaScriptDialog", { accept });
    this.dialog = undefined;
  }
}

/** 정한 폭으로 여는 탭과 새 창의 묶음이다. */
export class Tabs {
  /** 열린 탭과 창이다. 연 차례로 있다. */
  pages: Page[] = [];
  /** 다른 출처로 끼워진 화면이다. 탭과 따로 붙는다. */
  frames: Page[] = [];
  /** 화면이 부른 주소의 호스트다. */
  readonly hosts = new Set<string>();
  private readonly browser: Chromium;
  private readonly width: number;
  private readonly sessions = new Map<string, Page>();

  private constructor(browser: Chromium, width: number) {
    this.browser = browser;
    this.width = width;
    browser.heard = (method, params, session) =>
      this.heard(method, params, session);
  }

  static async start(browser: Chromium, width: number): Promise<Tabs> {
    const tabs = new Tabs(browser, width);
    await browser.send("Target.setAutoAttach", {
      autoAttach: true,
      waitForDebuggerOnStart: true,
      flatten: true,
    });
    return tabs;
  }

  /** 쿠키와 탭을 나누는 공간을 만든다. */
  async context(): Promise<string> {
    const made = await this.browser.send("Target.createBrowserContext");
    return made.browserContextId as string;
  }

  async dispose(context: string): Promise<void> {
    await this.browser.send("Target.disposeBrowserContext", {
      browserContextId: context,
    });
  }

  async open(context: string, url = "about:blank"): Promise<Page> {
    const { targetId } = await this.browser.send("Target.createTarget", {
      url,
      browserContextId: context,
    });
    return until("새 탭에 붙기", async () =>
      this.pages.find((one) => one.target === targetId),
    );
  }

  async close(page: Page): Promise<void> {
    await this.browser.send("Target.closeTarget", { targetId: page.target });
  }

  private heard(method: string, params: Params, sessionId?: string): void {
    if (method === "Target.attachedToTarget") void this.attach(params);
    else if (method === "Target.detachedFromTarget") {
      const gone = this.sessions.get(params.sessionId as string);
      this.sessions.delete(params.sessionId as string);
      this.pages = this.pages.filter((one) => one !== gone);
      this.frames = this.frames.filter((one) => one !== gone);
    } else if (method === "Page.javascriptDialogOpening") {
      const page = this.sessions.get(sessionId!);
      if (page) page.dialog = params.message as string;
    } else if (method === "Network.requestWillBeSent") {
      const { url } = params.request as { url: string };
      if (/^(https?|wss?):/.test(url)) this.hosts.add(new URL(url).hostname);
    }
  }

  /** 새 창도 첫 요청을 보내기 전에 붙어 폭을 맞춘다. */
  private async attach(params: Params): Promise<void> {
    const session = params.sessionId as string;
    const target = params.targetInfo as Record<string, string>;
    const send = (method: string, more?: Params) =>
      this.browser.send(method, more, session);
    const page = new Page(target.targetId!, target.browserContextId!, send);
    const list =
      target.type === "page"
        ? "pages"
        : target.type === "iframe"
          ? "frames"
          : undefined;
    // 멈춰 둔 창은 다시 돌기 전에는 답하지 않을 때가 있다. 답을 하나씩 기다리면 서로 기다리다 멈추므로 차례로 보내기만 하고 함께 기다린다.
    // 보낸 차례대로 처리되므로 폭과 기록은 첫 요청 전에 켜진다
    const sent: Promise<Params>[] = [];
    if (list) {
      this.sessions.set(session, page);
      sent.push(send("Page.enable"), send("Network.enable"));
      // 다른 출처의 끼워진 화면은 따로 붙어야 읽고, 그 화면이 부른 주소도 센다
      sent.push(
        send("Target.setAutoAttach", {
          autoAttach: true,
          waitForDebuggerOnStart: true,
          flatten: true,
        }),
      );
    }
    if (list === "pages")
      sent.push(
        send("Emulation.setDeviceMetricsOverride", {
          width: this.width,
          height: 800,
          deviceScaleFactor: 1,
          mobile: this.width < 600,
        }),
      );
    sent.push(send("Runtime.runIfWaitingForDebugger"));
    try {
      await Promise.all(sent);
      if (list && this.sessions.has(session)) this[list].push(page);
    } catch {
      // 붙는 사이에 닫힌 창이다
    }
  }
}
