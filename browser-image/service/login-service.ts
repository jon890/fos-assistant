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
 * 값을 넣은 문서가 이 탭에 더는 없으면 지금 문서의 번호를 돌려준다. 넣은 문서의 번호와 최상위에 남긴 표시를 본다. 뒤로 가기로 연 새 문서는 번호도 표시도 없이
 * 넣은 값을 되살리므로, 끼워진 화면까지 뒤로 가기로 연 문서가 있으면 떠난 것으로 보지 않는다. 새로 고친 문서는 칸이 비어 있어 막지 않는다.
 */
async function leftFor(session: CDPSession, filled: string[]) {
  const { frameTree } = await session.send("Page.getFrameTree");
  const frames: (typeof frameTree)["frame"][] = [];
  const visit = (tree: typeof frameTree) => {
    frames.push(tree.frame);
    for (const child of tree.childFrames ?? []) visit(child);
  };
  visit(frameTree);
  if (frames.some((frame) => filled.includes(frame.loaderId))) return null;
  for (const frame of frames) {
    const { executionContextId } = await session.send(
      "Page.createIsolatedWorld",
      { frameId: frame.id, worldName: "fos-login" },
    );
    const kept = await invoke(session, executionContextId, () => {
      const [entry] = performance.getEntriesByType("navigation");
      return (
        (entry as PerformanceNavigationTiming | undefined)?.type ===
          "back_forward" ||
        (window === window.top &&
          document.documentElement.hasAttribute("data-fos-login"))
      );
    });
    if (kept) return null;
  }
  return frameTree.frame.loaderId;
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
              !tabs.some((t) => w.order.ancestors(t.id).includes(tab.id)),
          );
          const next = await leftFor(session, filled);
          check(next);
          // 뒤로 가기로 값이 든 문서가 되살아나지 않게 기록을 지우고, 그사이 문서가 바뀌었는지 다시 본다
          await session.send("Page.resetNavigationHistory");
          check((await leftFor(session, filled)) === next);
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
