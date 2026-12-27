import { filledValues } from "../act/filled-values.ts";
import { randomUUID } from "node:crypto";
import type { WebSocket } from "ws";
import type { ServiceOptions } from "../server/server.ts";
import { StreamCodec } from "../stream/stream-codec.ts";
import { connectBrowser, ScreenCdp } from "../stream/stream-cdp.ts";
import { loginForm, passwordFieldHash } from "./login-form.ts";
import { loginScreenSource } from "./login-screen.ts";
import { check } from "./login-page.ts";
import { allowed, tabId } from "./login-request.ts";
import { STREAM } from "../server/protocol.ts";
import { siteHost } from "../server/sites.ts";

// 그림 연결의 교체와 무관한 한 탭의 구독이다. 연결을 잃으면 등록을 해제하고 놓친 사건은 다시 만들지 않는다.
export function loginWatch(
  ws: WebSocket,
  options: ServiceOptions,
  nonce: string,
  deadline: number,
) {
  const incoming = new StreamCodec(
    options.key!,
    nonce,
    "request",
    "login.watch",
  );
  const outgoing = new StreamCodec(
    options.key!,
    nonce,
    "response",
    "login.watch",
  );
  const login = options.login!;
  const { windows, port } = options.stream!;
  const life = new AbortController();
  const { signal } = life;
  let timer = setTimeout(stop, deadline),
    opened = false;
  let tab: string, subscription: string, watchKey: string;
  const start = performance.now();
  function stop() {
    if (signal.aborted) return;
    clearTimeout(timer);
    if (login.watching.get(watchKey)?.stop === stop)
      login.watching.delete(watchKey);
    life.abort();
    ws.terminate();
    options.log.write({
      op: "login.watch",
      caller: "login",
      ms: Math.round(performance.now() - start),
      result: opened ? "ok" : "failed",
    });
  }
  function send(event: object) {
    if (signal.aborted) return;
    if (ws.bufferedAmount > STREAM.payload) return stop();
    try {
      ws.send(
        outgoing.seal({
          tabId: tab,
          subscription,
          ...filledValues.mask({ event }).event,
        }),
        (error) => {
          if (error) stop();
        },
      );
    } catch {
      stop();
    }
  }
  ws.on("error", stop);
  ws.once("close", stop);
  ws.on("message", (bytes, binary) => {
    try {
      check(binary && Buffer.isBuffer(bytes));
      const m = incoming.open(bytes);
      if (m?.type === "close") return stop();
      check(
        !tab &&
          m?.type === "open" &&
          tabId(m.tabId) &&
          typeof m.subscription === "string" &&
          /^[a-z0-9_-]{1,64}$/i.test(m.subscription) &&
          ["provider", "card", "human"].includes(m.mode) &&
          Number.isInteger(m.deadlineMs) &&
          m.deadlineMs > 0 &&
          m.deadlineMs <= 2147483647,
      );
      tab = m.tabId;
      subscription = m.subscription;
      watchKey = tab + ":" + m.mode;
      void open(m).catch(stop);
    } catch {
      stop();
    }
  });
  async function open(m) {
    await windows.exclusive(signal, async () => {
      const { tabs } = await windows.snapshot(signal, true);
      const target = tabs.find((t) => t.id === tab);
      check(target && windows.isLogin(tab));
      if (m.mode === "human")
        check(
          allowed(target.url, { ...m, purpose: "auth", site: m.host }) ===
            m.host,
        );
      signal.throwIfAborted();
      login.watching.get(watchKey)?.stop();
      login.watching.set(watchKey, { tab, stop });
    });
    const page = await ScreenCdp.connect(
      "ws://127.0.0.1:" + port + "/devtools/page/" + tab,
      signal,
    );
    page.lost = stop;
    if (m.mode === "provider") {
      const browser = await connectBrowser(port, signal);
      browser.lost = stop;
      const family = new Set([tab]);
      const existing = new Set(
        (await browser.send("Target.getTargets")).targetInfos.map(
          (t) => t.targetId,
        ),
      );
      browser.event = (method, p) => {
        const info = p.targetInfo;
        if (
          method === "Target.targetCreated" &&
          info.type === "page" &&
          !existing.has(info.targetId) &&
          family.has(info.openerId)
        ) {
          family.add(info.targetId);
          windows.order.parents.set(info.targetId, info.openerId);
          send({
            type: "popup",
            id: info.targetId,
            parent: info.openerId,
            url: info.url,
          });
        }
        if (method === "Target.targetDestroyed" && family.has(p.targetId))
          send({ type: "destroyed", id: p.targetId });
      };
      await browser.send("Target.setDiscoverTargets", {
        discover: true,
        filter: [{ type: "page" }],
      });
      await page.send("Page.enable");
      const { frameTree } = await page.send("Page.getFrameTree");
      let topFrame = frameTree.frame.id;
      page.event = (method, p) => {
        if (method === "Page.frameNavigated" && !p.frame.parentId) {
          topFrame = p.frame.id;
          send({ type: "navigated", url: p.frame.url });
        }
        // HTTP 리다이렉트에서 문서가 열리지 않아도 중간 제공자 호스트는 알린다.
        if (
          method === "Network.requestWillBeSent" &&
          p.type === "Document" &&
          p.frameId === topFrame &&
          /^https?:\/\//.test(p.request.url)
        ) {
          const host = siteHost(p.request.url);
          if (host) send({ type: "document_request", host });
        }
      };
      await page.send("Network.enable", { maxPostDataSize: 0 });
    } else if (m.mode === "card") {
      let choice = false;
      page.event = (method, p) => {
        if (method === "Page.javascriptDialogClosed" && choice) {
          choice = false;
          send({ type: "dialog_closed" });
        }
        if (method !== "Page.javascriptDialogOpening") return;
        if (login.keeping.has(tab)) return;
        if (p.type !== "alert") {
          choice = true;
          return send({ type: "choice" });
        }
        send({
          type: "alert",
          message: filledValues.shorten(String(p.message), STREAM.dialogChars),
        });
        void page
          .send("Page.handleJavaScriptDialog", { accept: true })
          .catch(stop);
      };
      await page.send("Page.enable");
    } else {
      const binding = "fos" + randomUUID().replaceAll("-", "");
      const source =
        'if(window===window.top && location.protocol==="https:" && location.hostname===' +
        JSON.stringify(m.host) +
        "){(" +
        loginForm.toString() +
        ")(" +
        JSON.stringify({ op: "watch", binding }) +
        "," +
        loginScreenSource +
        ")}";
      // 제출마다 보낸다. 틀린 값을 낸 뒤 다시 내거나 비밀번호 보기 같은 다른 단추를 누를 수 있어, 받는 쪽이 마지막 값만 남긴다
      page.event = (method, p) => {
        if (method !== "Runtime.bindingCalled" || p.name !== binding || !opened)
          return;
        try {
          const [url, line, body] = String(p.payload).split("\n");
          check(
            allowed(url, { ...m, purpose: "auth", site: m.host }) === m.host,
          );
          const { field, screen, unread, ...values } = JSON.parse(body ?? line);
          if (unread === true) return send({ type: "unread", host: m.host });
          check(typeof field === "string" && typeof screen === "string");
          // 칸 이름은 넘기지 않고 같은 칸인지 견줄 해시만 넘긴다. 알아볼 정보가 없는 칸이면 뺀다
          const hash = passwordFieldHash(field);
          const screenHash = passwordFieldHash(screen);
          check(
            typeof values.username === "string" &&
              typeof values.password === "string" &&
              values.password &&
              Buffer.byteLength(values.username) <= 512 &&
              Buffer.byteLength(values.password) <= 512,
          );
          send({
            type: "submitted",
            host: m.host,
            values,
            ...(hash ? { field: hash } : {}),
            ...(screenHash ? { screen: screenHash } : {}),
            ...(body ? { keep: line === "keep:1" } : {}),
          });
        } catch {
          stop();
        }
      };
      // Page 를 켜지 않으면 아래 식이 지금 문서에만 걸리고, 틀린 값을 낸 뒤 새로 열린 문서의 제출을 놓친다
      await page.send("Page.enable");
      await page.send("Runtime.enable");
      await page.send("Runtime.addBinding", {
        name: binding,
        executionContextName: binding,
      });
      await page.send("Page.addScriptToEvaluateOnNewDocument", {
        worldName: binding,
        source,
        runImmediately: true,
      });
    }
    signal.throwIfAborted();
    clearTimeout(timer);
    timer = setTimeout(stop, m.deadlineMs);
    opened = true;
    send({ type: "accepted" });
  }
}
