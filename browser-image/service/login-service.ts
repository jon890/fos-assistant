import type { CDPSession } from "playwright-core";
import { type Operation, type RequestParts } from "./protocol.ts";
import { BrowserWindows } from "./windows.ts";
import { ScreenFailure } from "./sites.ts";
import { invalid, openLogin, sealLogin } from "./login-codec.ts";
import {
  LoginBytes,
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
    for (;;) {
      signal.throwIfAborted();
      const { frame } = (await session.send("Page.getFrameTree")).frameTree;
      if (frame.loaderId !== previous) {
        check(!result.loaderId || frame.loaderId === result.loaderId);
        const { executionContextId } = await session.send(
          "Page.createIsolatedWorld",
          { frameId: frame.id, worldName: "fos-login" },
        );
        if (
          await invoke(
            session,
            executionContextId,
            () => document.readyState !== "loading",
          )
        )
          break;
      }
      await new Promise((resolve) => setTimeout(resolve, 30));
    }
    return (await page.read()).result();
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
    if (op === "cookies.clear" || op === "login.check") {
      const tab = await w.temporary("document", signal);
      try {
        const active = await w.session(tab.id, signal);
        check(active);
        return await withSession(active, signal, (session) =>
          op === "cookies.clear"
            ? cookies(session, r.domains, signal)
            : navigate(
                new LoginPage(session, signal, r, this.keeping, () =>
                  active.drop(),
                ),
                r.url,
              ),
        );
      } finally {
        await w.closeTemporary(tab.id);
      }
    }
    const { tabs } = await w.snapshot([], signal, true);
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
        for (const popup of popups.reverse()) await w.closeTemporary(popup.id);
        if (tab) await w.closeTemporary(tab.id);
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
    check(dedicated === (r.purpose !== "work"));
    const active = await w.session(tab.id, signal);
    check(active);
    return withSession(active, signal, async (session) => {
      const page = new LoginPage(session, signal, r, this.keeping, () =>
        active.drop(),
      );
      switch (op) {
        case "login.reopen":
          check(dedicated);
          return navigate(page, r.url);
        case "login.resume": {
          check(!dedicated);
          if (tab.url !== r.url) return (await page.read()).result();
          const { entries, currentIndex } = await session.send(
            "Page.getNavigationHistory",
          );
          // 리다이렉트는 한 기록에 최종 주소와 처음 탐색한 주소를 남긴다.
          const current = entries[currentIndex];
          check(
            entries
              .slice(0, currentIndex + 1)
              .some((e) => e.url === r.originalUrl) ||
              (current?.url === r.url &&
                current.userTypedURL === r.originalUrl),
          );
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
          return fill(page, values!);
        default:
          invalid();
      }
    });
  }
}
