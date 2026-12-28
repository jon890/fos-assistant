import type { CDPSession, Page } from "playwright-core";
import {
  LOOKS,
  type Operation,
  type RequestParts,
} from "../server/protocol.ts";
import { BrowserWindows } from "../server/windows.ts";
import { ScreenFailure } from "../server/sites.ts";
import { invalid, openLogin, sealLogin } from "./login-codec.ts";
import {
  LoginBytes,
  allowed,
  type LoginRequest,
  validateLogin,
} from "./login-request.ts";
import { check, invoke, LoginPage } from "./login-page.ts";
import type { Opening } from "../act/openings.ts";
import { STEP_TIMEOUT_MS } from "../act/acts.ts";
import {
  authValueField,
  clearDocument,
  fill,
  keep,
  press,
} from "./login-fill.ts";
import { filledValues } from "../act/filled-values.ts";
import { released } from "./login-release.ts";
import { typedCodes } from "../page/typed-codes.ts";
import {
  type FillRequest,
  validateFill,
  ValueFills,
} from "../act/value-fill.ts";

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

/**
 * 요청이 끝나면 남은 일을 기다리지 않고 끝낸다. 제출의 응답을 기다리는 탭에서는 세션을 떼는 명령도 답이 없어(2026-12-25 실측),
 * 기다리면 응답이 올 때까지 다른 화면 동작이 줄에서 나오지 못한다. 요청이 끝난 뒤 화면에 아무것도 보내지 않는 일에만 쓴다.
 */
function untilAborted<T>(signal: AbortSignal, work: Promise<T>): Promise<T> {
  const ended = Promise.withResolvers<never>();
  const abort = () => ended.reject(signal.reason);
  if (signal.aborted) abort();
  else signal.addEventListener("abort", abort, { once: true });
  void work.catch(() => {});
  return Promise.race([work, ended.promise]).finally(() =>
    signal.removeEventListener("abort", abort),
  );
}

/**
 * 앞 문서를 유지하는 `#` 주소의 새 문서를 연다. 새로고침은 앞 화면이 제출의 결과면 그 제출을 다시 보내므로(2026-12-26 실측),
 * `#` 을 뗀 주소를 GET 으로 연 뒤 그 문서에서 `#` 자리로 옮긴다.
 *
 * @return 연 문서의 loader 번호다. 응답이 없으면 앞 문서를 둔 채 요청의 마감에서 던진다
 */
async function openAfresh(
  session: CDPSession,
  url: string,
  previous: string,
  signal: AbortSignal,
): Promise<string> {
  // 그사이 화면이 스스로 다른 문서로 옮겨 갔으면 덮지 않는다
  const { frame } = (await session.send("Page.getFrameTree")).frameTree;
  check(frame.loaderId === previous);
  signal.throwIfAborted();
  const opened = await session.send("Page.navigate", {
    url: url.split("#", 1)[0],
  });
  signal.throwIfAborted();
  check(!opened.errorText && opened.loaderId && opened.loaderId !== previous);
  // 답은 문서가 바뀌기 조금 전에 온다. 그 전에 # 자리로 옮기면 문서를 한 번 더 연다
  while (
    (await session.send("Page.getFrameTree")).frameTree.frame.loaderId ===
    previous
  ) {
    signal.throwIfAborted();
    await new Promise((resolve) => setTimeout(resolve, 30));
  }
  signal.throwIfAborted();
  const moved = await session.send("Page.navigate", { url });
  signal.throwIfAborted();
  check(!moved.errorText);
  return moved.loaderId ?? opened.loaderId;
}

async function navigate(
  page: LoginPage,
  url: string,
  watch: () => Promise<Opening>,
  resume = false,
) {
  const { session, signal } = page;
  const previous = (await session.send("Page.getFrameTree")).frameTree.frame
    .loaderId;
  const opening = await watch();
  // 지켜볼 준비를 하는 사이 마감이 왔으면 아래의 뒷정리가 불리지 않는다
  if (signal.aborted) opening.end();
  signal.throwIfAborted();
  // 그만둔 이동이 응답을 기다리면 끊는다. 응답이 온 뒤 화면이 스스로 시작한 이동은 양식 제출일 수 있어 끊지 않는다.
  const cut = () => void opening.cut();
  signal.addEventListener("abort", cut, { once: true });
  await session.send("Network.setBypassServiceWorker", { bypass: true });
  await session.send("Network.setCacheDisabled", { cacheDisabled: true });
  try {
    signal.throwIfAborted();
    const result = await session.send("Page.navigate", { url });
    // 시간이 지나 끊은 이동은 화면이 바뀐 것이 아니다
    signal.throwIfAborted();
    check(!result.errorText);
    const opened =
      result.loaderId ?? (await openAfresh(session, url, previous, signal));
    check(opened !== previous);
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
          check(resume || frame.loaderId === opened);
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
    signal.removeEventListener("abort", cut);
    if (!signal.aborted) opening.end();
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

/** 창의 모든 문서에 남은 값이 없으면 지금 문서의 번호를 돌려준다. 값을 넣은 기록이 없는 창에 쓴다. */
async function emptyFor(page: Page, session: CDPSession) {
  if (!page.url().startsWith("https://") || !(await released(page, session)))
    return null;
  return (await session.send("Page.getFrameTree")).frameTree.frame.loaderId;
}

export class LoginService {
  readonly windows: BrowserWindows;
  readonly watching = new Map<string, { tab: string; stop: () => void }>();
  readonly keeping = new Set<string>();
  private readonly fills: ValueFills;
  /** 사람이나 비서가 화면을 직접 조작했다. */
  acted() {
    this.windows.acts++;
  }
  constructor(windows: BrowserWindows) {
    this.windows = windows;
    this.fills = new ValueFills(windows);
  }

  // 기존 창 변경 대기열 안에서만 연다. 대기와 중단 때문에 평문을 보관하지 않는다.
  /** @param acted 비서가 화면을 조작하기 시작할 때 그 대화의 번호로 부른다. 받은 파일이 어느 대화의 것인지 정하는 데 쓴다 */
  run(
    op: Operation,
    key: Buffer,
    parts: RequestParts,
    signal: AbortSignal,
    acted?: (conversation: unknown) => void,
  ) {
    return this.windows.exclusive(signal, async () => {
      // 값 넣기는 어느 계정의 화면인지 스스로 본다
      if (op !== "secret.fill" && !LOOKS.has(op)) this.acted();
      if (
        parts.caller !== "login" &&
        !(op === "login.read" && ["tool", "system"].includes(parts.caller)) &&
        !(op === "cookies.clear" && parts.caller === "system")
      )
        invalid();
      const request = filledValues.restore(
        openLogin(key, parts, "request", Buffer.from(parts.body)),
      );
      try {
        if (op === "secret.fill") validateFill(parts.caller, request);
        else validateLogin(op, parts.caller, request);
      } catch (error) {
        if (error instanceof ScreenFailure) throw error;
        invalid();
      }
      let values: LoginBytes | undefined;
      const wipe = () => values?.wipe();
      signal.addEventListener("abort", wipe, { once: true });
      try {
        // 사이트가 넣은 값을 코드처럼 다시 보여도 사이트가 띄운 코드로 내보내지 않는다
        if (["login.fill", "login.auth", "secret.fill"].includes(op))
          for (const value of Object.values(request.values))
            typedCodes.note(value);
        if (op === "login.fill" || op === "login.auth")
          values = new LoginBytes(request);
        if (op === "secret.fill") {
          // 넣기 전에 기억해 그 뒤의 읽기에서 가린다
          if (request.values.password)
            filledValues.note(request.values.password);
          values = new LoginBytes(request);
          acted?.(request.conversation);
        }
        const result = await this.execute(
          op,
          request,
          signal,
          parts.caller,
          values,
        );
        // 봉인한 뒤에는 가릴 수 없다
        return sealLogin(key, parts, "response", filledValues.mask(result));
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
    // 다시 열기는 탭을 새 화면으로 바꾼다. 이어 가기는 사람이 연 화면을 읽을 수도 있어 응답을 기다려 본다.
    // 나머지는 사람이 로그인하는 동안에도 화면을 지켜보므로 사람의 이동을 끊지 않는다
    if (op === "login.reopen") await w.openings.clear(r.tabId, signal);
    if (op === "login.resume" || op === "secret.fill")
      await w.openings.clear(r.tabId, signal, (elapsed) =>
        Math.min(STEP_TIMEOUT_MS / 2, STEP_TIMEOUT_MS - elapsed),
      );
    const { tabs, currentTabId } = await w.snapshot(signal, true);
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
    if (op === "secret.fill") {
      // 사람이 카드로 로그인하는 창과 비서가 보고 있지 않은 탭에는 넣지 않는다
      check(!dedicated && currentTabId === tab.id);
      const active = await w.session(tab.id, signal);
      check(active);
      return withSession(active, signal, () =>
        this.fills.run(
          active,
          r as unknown as FillRequest,
          values!,
          signal,
          (page, url) =>
            navigate(page, url, () => w.openings.watch(tab.id, url), true),
        ),
      );
    }
    check(dedicated === ["login", "auth"].includes(r.purpose));
    const active = await w.session(tab.id, signal);
    check(active);
    return withSession(active, signal, async (session) => {
      const page = new LoginPage(
        session,
        signal,
        r,
        this.keeping,
        () => active.drop(),
        // 비서의 조작을 판정하는 읽기는 비서가 읽는 화면을 모두 본다
        op === "login.read" && caller === "tool" ? active.page : undefined,
      );
      switch (op) {
        case "login.release": {
          // 팝업이 남았으면 값이 어디 있는지 알 수 없다. 확인하지 못하면 전용 창으로 둔다
          check(!tabs.some((t) => w.order.ancestors(t.id).includes(tab.id)));
          const filled = w.filled(tab.id);
          // 넣은 기록이 없으면 떠났는지 볼 문서를 모른다. 사람이 직접 넣은 값일 수 있어 모든 문서에 남은 값이 없는지 본다
          const left = () =>
            filled.length
              ? leftFor(session, filled)
              : emptyFor(active.page, session);
          const next = await left();
          check(next);
          // 뒤로 가기로 값이 든 문서가 되살아나지 않게 기록을 지우고, 그사이 문서가 바뀌었는지 다시 본다
          await session.send("Page.resetNavigationHistory");
          check((await left()) === next);
          signal.throwIfAborted();
          w.release(tab.id);
          for (const watch of [...this.watching.values()])
            if (watch.tab === tab.id) watch.stop();
          return { released: true };
        }
        case "login.reopen":
          check(dedicated);
          return untilAborted(
            signal,
            navigate(page, r.url, () => w.openings.watch(tab.id, r.url)),
          );
        case "login.resume": {
          check(!dedicated);
          if (tab.url !== r.url) return readWork(page, tab.url);
          // originalUrl 은 Control Plane 이 기억해 봉인한 작업 주소이고, 같은 사이트의 공개 https 인지는
          // validateLogin 이 봤다. 사이트가 location.replace 로 옮기면 탐색 기록에 남지 않아 기록은 보지 않는다.
          return untilAborted(
            signal,
            navigate(
              page,
              r.originalUrl,
              () => w.openings.watch(tab.id, r.originalUrl),
              true,
            ),
          );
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
