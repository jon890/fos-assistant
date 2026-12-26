import { createServer } from "node:net";
import { chromium, expect, test, type Page } from "@playwright/test";
import { loginFormSources } from "./login-script-sources.ts";

/**
 * 서버가 유지 체크를 누른 뒤 확인 창(confirm)이 뜨는 경우를 실제 Chrome 에서 본다(docs/features/browser/login-keep/design.md 의 「유지 누르기의 확인 창」).
 * 운영 연결(WebSocketCdpConnector)처럼 페이지 타깃의 WebSocket 을 직접 열고 닫는다. 누르기 연결을 닫아도 창이 수락되지 않고, 창이 뜨기 전에
 * Page.enable 해 둔 연결이 그 창을 받아 취소할 수 있는지 본다. 창이 뜬 뒤 붙은 연결은 그 창을 받지 못해(설계 DECISION14 개정의 근거) 서버가 창 받기
 * 연결을 누르기 전에 연다. Playwright 는 dialog 리스너가 없으면 창을 저절로 닫으므로 리스너로 붙잡아 두기만 한다. 서버를 부르지 않는다.
 */

type Message = {
  id?: number;
  method?: string;
  params?: Record<string, unknown>;
};

async function freePort() {
  return new Promise<number>((resolve, reject) => {
    const server = createServer();
    server.once("error", reject);
    server.listen(0, "127.0.0.1", () => {
      const address = server.address();
      server.close(() =>
        resolve(typeof address === "object" && address ? address.port : 0),
      );
    });
  });
}

/** 페이지 타깃 하나의 CDP WebSocket 이다. 받은 사건과 명령 응답을 모은다. */
class TargetSocket {
  readonly events: Message[] = [];
  private readonly replies = new Map<number, Message & { error?: unknown }>();
  private next = 1;
  private readonly socket: WebSocket;

  private constructor(socket: WebSocket) {
    this.socket = socket;
    socket.addEventListener("message", (event) => {
      const message = JSON.parse(String(event.data)) as Message & {
        error?: unknown;
      };
      if (message.method) this.events.push(message);
      else if (message.id !== undefined) this.replies.set(message.id, message);
    });
  }

  static async open(url: string) {
    const socket = new WebSocket(url);
    await new Promise((resolve, reject) => {
      socket.addEventListener("open", resolve, { once: true });
      socket.addEventListener("error", reject, { once: true });
    });
    return new TargetSocket(socket);
  }

  /** 명령을 보내고 번호를 돌려준다. 창이 떠 있으면 Chrome 이 마우스 호출의 응답을 돌려주지 않을 수 있어 응답을 기다리지 않는다. */
  send(method: string, params: Record<string, unknown> = {}) {
    const id = this.next++;
    this.socket.send(JSON.stringify({ id, method, params }));
    return id;
  }

  reply(id: number) {
    return this.replies.get(id);
  }

  async close() {
    this.socket.close();
    await new Promise((resolve) => setTimeout(resolve, 300));
  }
}

async function pageSocketUrl(port: number) {
  const targets = (await (
    await fetch(`http://127.0.0.1:${port}/json/list`)
  ).json()) as {
    type: string;
    webSocketDebuggerUrl: string;
  }[];
  const target = targets.find((each) => each.type === "page");
  if (!target) throw new Error("페이지 타깃이 없다");
  return target.webSocketDebuggerUrl;
}

async function launch(port: number) {
  const browser = await chromium.launch({
    args: [`--remote-debugging-port=${port}`],
  });
  const page = await browser.newPage();
  return { browser, page };
}

async function keepScreen(page: Page) {
  await page.setContent(`<label><input type="checkbox" id="keep"
      onclick="if (!(window.answer = confirm('로그인 상태를 유지하면 개인 기기에서만 쓰세요'))) event.preventDefault()"> 로그인 상태 유지</label>`);
  const box = await page.locator("#keep").boundingBox();
  if (!box) throw new Error("체크 상자가 보이지 않는다");
  return { x: box.x + box.width / 2, y: box.y + box.height / 2 };
}

for (const source of loginFormSources) {
  test(`[${source.name}] 누르기 연결을 닫아도 유지 체크가 띄운 confirm 은 수락되지 않고 남으며, 누르기 전에 열어 둔 창 받기 연결이 그 창을 받아 취소할 수 있다 @both`, async () => {
    const port = await freePort();
    const { browser, page } = await launch(port);
    try {
      const at = await keepScreen(page);
      const shown: string[] = [];
      // 처리하지 않고 붙잡아만 둔다. 리스너가 없으면 Playwright 가 창을 닫는다
      page.on("dialog", (dialog) => shown.push(dialog.type()));
      // 서버의 창 받기 연결은 누르기 전에 Page.enable 해 둔다(BrowserLoginDriver.press)
      const dialogs = await TargetSocket.open(await pageSocketUrl(port));
      const enabled = dialogs.send("Page.enable");
      await expect.poll(() => dialogs.reply(enabled)).toBeTruthy();

      const pressing = await TargetSocket.open(await pageSocketUrl(port));
      pressing.send("Input.dispatchMouseEvent", {
        type: "mousePressed",
        x: at.x,
        y: at.y,
        button: "left",
        clickCount: 1,
      });
      pressing.send("Input.dispatchMouseEvent", {
        type: "mouseReleased",
        x: at.x,
        y: at.y,
        button: "left",
        clickCount: 1,
      });
      await expect.poll(() => shown).toEqual(["confirm"]);
      await pressing.close();

      expect(
        dialogs.events
          .filter((event) => event.method === "Page.javascriptDialogOpening")
          .map((event) => event.params?.type),
      ).toEqual(["confirm"]);
      // 누르기 연결을 닫은 뒤에도 창이 닫히지 않았다
      expect(
        dialogs.events.filter(
          (event) => event.method === "Page.javascriptDialogClosed",
        ),
      ).toEqual([]);
      // 창 받기 연결이 취소한다. 창이 이미 닫혔다면 이 명령은 오류를 돌려준다
      const handled = dialogs.send("Page.handleJavaScriptDialog", {
        accept: false,
      });
      await expect.poll(() => dialogs.reply(handled)).toBeTruthy();
      expect(dialogs.reply(handled)?.error).toBeUndefined();
      await expect
        .poll(() =>
          page.evaluate(
            () => (window as unknown as { answer?: boolean }).answer,
          ),
        )
        .toBe(false);
      expect(await page.locator("#keep").isChecked()).toBe(false);
      await dialogs.close();
    } finally {
      await browser.close();
    }
  });

  test(`[${source.name}] 제출 감지는 서버가 켰다고 표시한 유지 체크의 켜짐을 값과 따로 보낸다 @both`, async ({
    page,
  }) => {
    await page.setContent(`<form><input type="email" value="fos-test-user"><input type="password" value="fos-test-secret-K1">
    <label><input type="checkbox" id="keep" data-fos-keep checked> 로그인 상태 유지</label><button type="button">로그인</button></form>`);
    const cdp = await page.context().newCDPSession(page);
    const got: string[] = [];
    cdp.on("Runtime.bindingCalled", (event) => {
      if (event.name === "fosLoginSubmit") got.push(event.payload);
    });
    await cdp.send("Runtime.enable");
    await cdp.send("Runtime.addBinding", {
      name: "fosLoginSubmit",
      executionContextName: "fos-login-watch",
    });
    const { frameTree } = await cdp.send("Page.getFrameTree");
    const { executionContextId } = await cdp.send("Page.createIsolatedWorld", {
      frameId: frameTree.frame.id,
      worldName: "fos-login-watch",
    });
    await cdp.send("Runtime.evaluate", {
      expression: source.expression({ op: "watch", binding: "fosLoginSubmit" }),
      contextId: executionContextId,
      returnByValue: true,
    });

    // 사람이 원격 화면에서 끄고 로그인한다
    await page.locator("#keep").uncheck();
    await page.getByRole("button", { name: "로그인" }).click();
    await page.locator("#keep").check();
    await page.getByRole("button", { name: "로그인" }).click();

    await expect.poll(() => got.length).toBe(2);
    const lines = got.map((payload) => payload.split("\n"));
    expect(lines.map((each) => each[1])).toEqual(["keep:0", "keep:1"]);
    expect(JSON.parse(lines[0][2])).toEqual({
      username: "fos-test-user",
      password: "fos-test-secret-K1",
      field: "",
      screen: "",
    });
  });
}
