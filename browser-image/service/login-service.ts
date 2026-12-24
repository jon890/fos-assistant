import type { CDPSession } from "playwright-core";
import { type Operation, type RequestParts } from "./protocol.ts";
import { BrowserWindows } from "./windows.ts";
import { ScreenFailure } from "./sites.ts";
import { invalid, openLogin, sealLogin } from "./login-codec.ts";
import {
  LoginBytes,
  allowed,
  type LoginRequest,
  validateLogin,
} from "./login-request.ts";
import { check, invoke, LoginPage } from "./login-page.ts";
import {
  authValueField,
  clearDocument,
  fill,
  keep,
  press,
} from "./login-fill.ts";

// HTTP 응답이 끝나도 CDP 명령은 남을 수 있다. 세션을 떼어 창 변경 대기열도 풀어 준다.
async function withSession<T>(
  active: NonNullable<Awaited<ReturnType<BrowserWindows["session"]>>>,
  signal: AbortSignal,
  work: (session: CDPSession) => Promise<T>,
) {
  signal.throwIfAborted();
  const detach = () => void active.drop();
  signal.addEventListener("abort", detach, { once: true });
  try {
    return await work(active.session);
  } finally {
    signal.removeEventListener("abort", detach);
  }
}

// 작업 탭이 도착한 화면을 읽는다. 로그인과 작업 화면은 같은 등록 도메인의 다른 호스트일 수 있어 도착한 호스트로 읽는다.
// 다른 사이트나 공개 https 가 아닌 화면은 allowed 가 blocked_site 로 거절한다.
async function readWork(page: LoginPage, url: string) {
  const request = { ...page.request, host: allowed(url, page.request) };
  const { session, signal, keeping, drop } = page;
  const here = new LoginPage(session, signal, request, keeping, drop);
  return (await here.read()).result();
}

// 한 문서를 읽다 이만큼 거듭 실패하면 옮겨 가는 중이 아니라 읽지 못하는 화면이거나 닫힌 탭으로 본다.
const MAX_SAME_DOCUMENT_FAILURES = 5;

async function navigate(page: LoginPage, url: string, resume = false) {
  const { session, signal } = page;
  const previous = (await session.send("Page.getFrameTree")).frameTree.frame
    .loaderId;
  await session.send("Network.setBypassServiceWorker", { bypass: true });
  await session.send("Network.setCacheDisabled", { cacheDisabled: true });
  try {
    signal.throwIfAborted();
    const result = await session.send("Page.navigate", { url });
    check(!result.errorText);
    if (resume && !result.loaderId) {
      const { frame } = (await session.send("Page.getFrameTree")).frameTree;
      check(
        frame.loaderId === previous &&
          frame.url + (frame.urlFragment ?? "") === url,
      );
      await session.send("Page.reload", {
        ignoreCache: true,
        loaderId: previous,
      });
    } else {
      check(result.loaderId && result.loaderId !== previous);
    }
    let reading = "";
    let failures = 0;
    for (;;) {
      signal.throwIfAborted();
      try {
        const { frame } = (await session.send("Page.getFrameTree")).frameTree;
        if (frame.loaderId !== reading) {
          reading = frame.loaderId;
          failures = 0;
        }
        if (frame.loaderId !== previous) {
          check(
            resume || !result.loaderId || frame.loaderId === result.loaderId,
          );
          const { executionContextId } = await session.send(
            "Page.createIsolatedWorld",
            { frameId: frame.id, worldName: "fos-login" },
          );
          const ready = await invoke(
            session,
            executionContextId,
            () => document.readyState !== "loading",
          );
          if (ready)
            return resume
              ? await readWork(page, frame.url)
              : (await page.read()).result();
        }
      } catch (error) {
        // 작업 화면은 열리자마자 또 옮겨 갈 수 있어, 읽는 사이 문서가 바뀌면 도착한 문서를 다시 읽는다.
        // 다른 사이트로 옮겨 갔거나 같은 문서에서 거듭 실패하면 거절하고, 끝없이 옮겨 가면 요청의 시간 상한에서 멈춘다.
        signal.throwIfAborted();
        if (
          !resume ||
          ++failures >= MAX_SAME_DOCUMENT_FAILURES ||
          (error instanceof ScreenFailure && error.code !== "page_changed")
        )
          throw error;
      }
      await new Promise((resolve) => setTimeout(resolve, 30));
    }
  } finally {
    await session
      .send("Network.setCacheDisabled", { cacheDisabled: false })
      .catch(() => {});
    await session
      .send("Network.setBypassServiceWorker", { bypass: false })
      .catch(() => {});
  }
}

async function cookies(
  session: CDPSession,
  domains: string[],
  signal: AbortSignal,
) {
  const { cookies } = await session.send("Storage.getCookies");
  for (const cookie of cookies) {
    const host = cookie.domain.replace(/^\./, "").toLowerCase();
    if (
      cookie.partitionKeyOpaque ||
      !domains.some((d) => host === d || host.endsWith("." + d))
    )
      continue;
    signal.throwIfAborted();
    const { name, domain, path, partitionKey } = cookie;
    await session.send("Network.deleteCookies", {
      name,
      domain,
      path,
      partitionKey,
    });
  }
  return { cleared: true };
}

/**
 * 화면에 넣은 표시나 사이트가 준 처음 값과 다른 입력값이 있는가. 뒤로 가기로 새로 연 문서에 Chromium 이 되살린 값은 문서 번호도 표시도 없어 값으로 찾는다.
 * 값은 돌려주지 않는다. 다 열리지 않은 문서는 값이 아직 되살아나지 않았을 수 있어 null 이다.
 */
function holdsValues(): boolean | null {
  const texts = [
    "text",
    "tel",
    "number",
    "password",
    "email",
    "search",
    "date",
  ];
  const documents = [document];
  for (const doc of documents) {
    if (doc.readyState !== "complete") return null;
    for (const frame of doc.querySelectorAll("iframe"))
      if (frame.contentDocument) documents.push(frame.contentDocument);
    for (const el of doc.querySelectorAll("input"))
      if (texts.includes(el.type) && el.value && el.value !== el.defaultValue)
        return true;
  }
  return document.documentElement.hasAttribute("data-fos-login");
}

// 끝나지 않는 광고나 그림이 있는 화면을 기다리는 상한이다. 넘기면 확인하지 못한 것으로 본다.
const LOADED_MS = 3000;

/** 값을 넣은 문서가 이 탭에 더는 없는가. 넣은 문서의 번호, 최상위에 남긴 표시와 되살아난 값을 함께 본다. */
async function left(
  session: CDPSession,
  filled: string[],
  signal: AbortSignal,
) {
  const end = performance.now() + LOADED_MS;
  for (;;) {
    signal.throwIfAborted();
    const { frameTree } = await session.send("Page.getFrameTree");
    const loaders: string[] = [];
    const visit = (tree: typeof frameTree) => {
      loaders.push(tree.frame.loaderId);
      for (const child of tree.childFrames ?? []) visit(child);
    };
    visit(frameTree);
    if (loaders.some((loader) => filled.includes(loader))) return false;
    const { executionContextId } = await session.send(
      "Page.createIsolatedWorld",
      { frameId: frameTree.frame.id, worldName: "fos-login" },
    );
    const holding = await invoke(session, executionContextId, holdsValues);
    if (holding !== null) return !holding;
    if (performance.now() >= end) return false;
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
}

export class LoginService {
  readonly windows: BrowserWindows;
  readonly watching = new Map<string, { tab: string; stop: () => void }>();
  readonly keeping = new Set<string>();
  constructor(windows: BrowserWindows) {
    this.windows = windows;
  }

  // 기존 창 변경 대기열 안에서만 연다. 대기와 중단 때문에 평문을 보관하지 않는다.
  run(op: Operation, key: Buffer, parts: RequestParts, signal: AbortSignal) {
    return this.windows.exclusive(signal, async () => {
      if (
        parts.caller !== "login" &&
        !(op === "login.read" && ["tool", "system"].includes(parts.caller)) &&
        !(op === "cookies.clear" && parts.caller === "system")
      )
        invalid();
      const request = openLogin(key, parts, "request", Buffer.from(parts.body));
      try {
        validateLogin(op, parts.caller, request);
      } catch (error) {
        if (error instanceof ScreenFailure) throw error;
        invalid();
      }
      let values: LoginBytes | undefined;
      const wipe = () => values?.wipe();
      signal.addEventListener("abort", wipe, { once: true });
      try {
        if (op === "login.fill" || op === "login.auth")
          values = new LoginBytes(request);
        const result = await this.execute(
          op,
          request,
          signal,
          parts.caller,
          values,
        );
        return sealLogin(key, parts, "response", result);
      } catch (e) {
        if (e instanceof ScreenFailure) throw new ScreenFailure(e.code);
        if (signal.aborted) throw new ScreenFailure("timeout");
        throw new ScreenFailure("page_changed");
      } finally {
        signal.removeEventListener("abort", wipe);
        wipe();
      }
    });
  }

  private async execute(
    op: Operation,
    r: LoginRequest,
    signal: AbortSignal,
    caller: string,
    values?: LoginBytes,
  ) {
    const w = this.windows;
    if (op === "cookies.clear") {
      const tab = await w.temporary("document", signal);
      try {
        const active = await w.session(tab.id, signal);
        check(active);
        return await withSession(active, signal, (session) =>
          cookies(session, r.domains, signal),
        );
      } finally {
        await w.closeTemporary(tab.id);
      }
    }
    const { tabs } = await w.snapshot(signal, true);
    if (op === "login.tabs") {
      const id = r.opening ? w.loginId(r.opening) : r.tabId;
      return {
        tabId: id ?? null,
        tabs: tabs
          .filter(
            (t) => id && (t.id === id || w.order.ancestors(t.id).includes(id)),
          )
          .map((t) => ({ ...t, parent: w.order.parents.get(t.id) ?? null })),
      };
    }
    if (op === "login.marked") {
      const marked: string[] = [];
      for (const tab of tabs) {
        if (!tab.url.startsWith("https://")) continue;
        const active = await w.session(tab.id, signal);
        if (!active) continue;
        await withSession(active, signal, async (session) => {
          const { frameTree } = await session.send("Page.getFrameTree");
          const { executionContextId } = await session.send(
            "Page.createIsolatedWorld",
            { frameId: frameTree.frame.id, worldName: "fos-login" },
          );
          if (
            await invoke(session, executionContextId, () =>
              document.documentElement.hasAttribute("data-fos-login"),
            )
          )
            marked.push(tab.id);
        });
      }
      return { marked };
    }
    const tab = tabs.find((t) => t.id === r.tabId);
    if (op === "login.close") {
      const belongs = (id: string) =>
        id === r.tabId || w.order.ancestors(id).includes(r.tabId);
      const popups = tabs.filter((t) => t.id !== r.tabId && belongs(t.id));
      if (tab || popups.length) check(w.isLogin(r.tabId));
      const stop = await w.closeOpened(r.tabId);
      try {
        for (const watch of this.watching.values())
          if (belongs(watch.tab)) watch.stop();
        let left = false;
        for (const popup of popups.reverse())
          if (!(await w.closeTemporary(popup.id))) left = true;
        // 팝업을 남겼으면 로그인 창도 남긴다. 먼저 닫으면 남은 팝업이 어느 로그인의 것인지 잃어 다시 닫지 못한다
        if (tab && !left) await w.closeTemporary(tab.id);
      } finally {
        await stop();
      }
      const remaining = await w.cdp.pages(signal);
      check(!remaining.some((t) => belongs(t.id)));
      return { closed: true };
    }
    check(tab);
    if (op === "login.open") {
      check(!w.isLogin(tab.id) && tab.url === r.url && !w.loginId(r.opening));
      const opened = await w.temporary("dedicated", signal, r.opening);
      return { tabId: opened.id };
    }
    const dedicated = w.isLogin(tab.id);
    check(dedicated === ["login", "auth"].includes(r.purpose));
    const active = await w.session(tab.id, signal);
    check(active);
    return withSession(active, signal, async (session) => {
      const page = new LoginPage(session, signal, r, this.keeping, () =>
        active.drop(),
      );
      switch (op) {
        case "login.release": {
          // 팝업이 남았거나 값을 넣은 기록이 없으면 값이 어디 있는지 알 수 없다. 확인하지 못하면 전용 창으로 둔다
          const filled = w.filled(tab.id);
          check(
            filled.length &&
              !tabs.some((t) => w.order.ancestors(t.id).includes(tab.id)) &&
              (await left(session, filled, signal)),
          );
          // 뒤로 가기로 값이 든 문서가 되살아나지 않게 기록을 지우고, 그사이 돌아갔는지 다시 본다
          await session.send("Page.resetNavigationHistory");
          check(await left(session, filled, signal));
          signal.throwIfAborted();
          w.release(tab.id);
          return { released: true };
        }
        case "login.reopen":
          check(dedicated);
          return navigate(page, r.url);
        case "login.resume": {
          check(!dedicated);
          if (tab.url !== r.url) return readWork(page, tab.url);
          // originalUrl 은 Control Plane 이 기억해 봉인한 작업 주소이고, 같은 사이트의 공개 https 인지는
          // validateLogin 이 봤다. 사이트가 location.replace 로 옮기면 탐색 기록에 남지 않아 기록은 보지 않는다.
          return navigate(page, r.originalUrl, true);
        }
        case "login.read":
          return (
            await page.read(
              undefined,
              caller !== "system" &&
                r.purpose === "work" &&
                r.authRefs === undefined,
            )
          ).result();
        case "login.site-display":
          return page.siteDisplay();
        case "login.picture":
          return page.picture();
        case "login.keep":
          return keep(page, r.target, r.dialog);
        case "login.press":
          return press(page);
        case "login.clear": {
          await page.verify();
          const auth = r.purpose === "auth";
          for (const doc of auth ? page.docs : [page.target]) {
            const ids = doc.screen.elements
              .filter(auth ? authValueField : (el) => el.type === "password")
              .map((el) => el.identity);
            await clearDocument(page, doc.context, ids);
          }
          return { cleared: true };
        }
        case "login.fill":
        case "login.auth":
          this.watching.get(tab.id + ":human")?.stop();
          return fill(page, values!, (loaders) =>
            w.markFilled(tab.id, loaders),
          );
        default:
          invalid();
      }
    });
  }
}
