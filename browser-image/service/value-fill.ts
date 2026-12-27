// 비서가 고른 칸에 저장한 아이디와 비밀번호를 넣는다(docs/features/browser/assistant-login/design.md 의 "값 넣기 도구").
// 화면이 무엇인지와 어느 칸, 어느 단추인지는 비서가 정했다. 여기서는 비밀값을 넣어도 되는 문서와 칸인지만 본다.

import { setTimeout as pause } from "node:timers/promises";
import type { CDPSession, Frame, Page } from "playwright-core";
import { evaluateIn, mergeFrames } from "./frames.ts";
import { requireLogin } from "./login-codec.ts";
import { fill } from "./login-fill.ts";
import { check, invoke, LoginPage, type ElementInfo } from "./login-page.ts";
import {
  allowed,
  LoginBytes,
  type LoginRequest,
  type Picked,
  registeredDomain,
  tabId,
} from "./login-request.ts";
import { readableAddress } from "./page-address.ts";
import { pageExpression } from "./page-read.ts";
import { ScreenFailure } from "./sites.ts";
import { screenRows } from "./targets.ts";

const KINDS = ["username", "password"] as const;
const MAX_BYTES = 512;
/** 다시 연 화면의 스크립트가 칸을 그리기를 기다리는 상한이다. */
const DRAWN_MS = 3000;
const REF = /^(?:f[1-9]\d{0,5})?e[1-9]\d{0,3}$/;

/** 비서가 읽은 요소다. 읽은 뒤 바뀌지 않았는지 종류와 이름으로 다시 본다. */
type Target = { ref: string; kind: string; label: string };
export type FillRequest = {
  tabId: string;
  /** 일의 번호다. 새로 연 문서인지를 일마다 센다. */
  work: string;
  site: string;
  /** 비서가 읽은 문서의 번호다. */
  document: string;
  fields: (Target & { secret: (typeof KINDS)[number] })[];
  submit?: Target;
  keep?: Target;
  values: Record<string, string>;
  /** 저장한 아이디다. 비밀번호만 묻는 화면의 계정과 비교하고 화면에는 넣지 않는다. */
  account: string;
};

export type FillStatus =
  | "submitted"
  | "filled"
  | "submitted_unknown"
  | "reopened"
  | "not_allowed_page"
  | "new_password_page"
  | "other_account"
  | "page_changed"
  | "covered";

class Refused extends Error {
  readonly status: FillStatus;
  constructor(status: FillStatus) {
    super(status);
    this.status = status;
  }
}

const target = (each: Target | undefined) =>
  !!each &&
  typeof each.ref === "string" &&
  REF.test(each.ref) &&
  typeof each.kind === "string" &&
  typeof each.label === "string";

/** 비서가 고른 요소를 칸, 제출 단추, 유지 선택의 차례로 준다. */
const targetsOf = (r: FillRequest): Target[] =>
  [...r.fields, r.submit, r.keep].filter((each) => each !== undefined);

export function validateFill(caller: string, r: FillRequest) {
  requireLogin(r && typeof r === "object" && !Array.isArray(r));
  requireLogin(
    caller === "login" &&
      tabId(r.tabId) &&
      typeof r.work === "string" &&
      /^[A-Za-z0-9:_-]{1,64}$/.test(r.work) &&
      registeredDomain(r.site) &&
      typeof r.document === "string" &&
      typeof r.account === "string" &&
      r.account.trim().length > 0 &&
      (r.submit === undefined || target(r.submit)) &&
      (r.keep === undefined || target(r.keep)) &&
      Array.isArray(r.fields) &&
      r.fields.length > 0 &&
      r.fields.length <= KINDS.length &&
      r.fields.every(target) &&
      r.values !== null &&
      typeof r.values === "object",
  );
  const kinds = r.fields.map((field) => field.secret);
  const refs = targetsOf(r).map((each) => each.ref);
  requireLogin(
    kinds.every((kind) => KINDS.includes(kind)) &&
      new Set(kinds).size === kinds.length &&
      new Set(refs).size === refs.length &&
      Object.keys(r.values).length === kinds.length,
  );
  for (const kind of kinds) {
    const value = r.values[kind];
    requireLogin(
      typeof value === "string" &&
        value.length > 0 &&
        value.isWellFormed() &&
        Buffer.byteLength(value) <= MAX_BYTES,
    );
  }
}

const plain = (text: string) => text.replace(/\s+/g, " ").trim();

/** 가린 글자다. 하나뿐이면 필수 표시일 수 있어, 둘 이상 잇거나 메일 주소 안에 있을 때만 가린 계정으로 본다. */
const MASK = /[*＊•●…]/;
const MASKED = /[*＊•●]{2}|[*＊•●…].*@|@.*[*＊•●…]/;
const ACCOUNT_LIKE = /[A-Za-z0-9._%+\-@*＊•●…]+/g;
const MAIL = /^[^@]+@[^@.]+(\.[^@.]+)+$/;
const bare = (text: string) => plain(text).toLowerCase().replaceAll("-", "");

/** 그 글에 저장한 아이디와 다른 계정이 보이는가. 일부만 보이는 계정은 보이는 앞 글자로 본다. */
export function otherAccount(text: string, account: string) {
  const mine = bare(account);
  const same = (shown: string) =>
    shown === mine || (!mine.includes("@") && shown.split("@")[0] === mine);
  return (text.match(ACCOUNT_LIKE) ?? []).some((token) => {
    const shown = bare(token).replace(/\.+$/, "");
    if (!MASKED.test(shown)) return MAIL.test(shown) && !same(shown);
    const front = shown.split(MASK)[0];
    return !mine.startsWith(front) && !same(front);
  });
}

/** 화면에 보이는 짧은 글 덩어리와 보통 칸의 값이다. 화면의 계정을 볼 때만 쓰고 응답에 담지 않는다. */
function shownTexts() {
  const seen = (el: Element) =>
    el.checkVisibility({ opacityProperty: true, visibilityProperty: true });
  const found: { text: string; typed: boolean }[] = [];
  for (const el of document.querySelectorAll("body *")) {
    if (el instanceof HTMLInputElement) {
      if (["text", "email", "tel"].includes(el.type) && seen(el))
        found.push({ text: el.value, typed: true });
    } else if (
      el instanceof HTMLElement &&
      (el.textContent?.length ?? 0) <= 600 &&
      !["SCRIPT", "STYLE", "TEMPLATE"].includes(el.tagName) &&
      seen(el)
    ) {
      // 문의 메일은 로그인하는 계정이 아니라 글에서 뺀다
      let text = String(el.innerText);
      const mails = "a[href^='mailto:']";
      if (el.closest(mails)) continue;
      for (const link of el.querySelectorAll<HTMLElement>(mails))
        if (link.innerText) text = text.replaceAll(link.innerText, " ");
      found.push({ text, typed: false });
    }
  }
  return found;
}

type Active = { page: Page; session: CDPSession; drop: () => Promise<void> };
type Picks = { fields: Picked[]; submit?: Picked; keep?: Picked };
type Navigate = (page: LoginPage, url: string) => Promise<unknown>;
/**
 * 저장한 아이디를 넣어 제출한 기억이다. 바로 다음 화면이 비밀번호만 물을 때 같은 계정으로 본다. 그 뒤에 누가 화면을 직접 조작하면 다른
 * 아이디를 냈을 수 있어 지운다(forget).
 */
type Entered = {
  account: string;
  /** 제출한 화면의 방문 기록 번호다. 옮겨 갔다가 돌아왔으면 없다. 거기서 다시 나간 화면은 다른 계정의 것일 수 있다. */
  entry?: number;
  /** 바로 다음 화면의 번호다. 아직 옮기지 않았으면 제출한 화면이다. */
  next: number;
  /** 최상위 화면이 지금 next 인가. */
  near: boolean;
};
type Fresh = {
  tab: string;
  end: () => void;
  entered?: Entered;
  /** 최상위 화면이 옮겨 간 것을 모두 살핀 때다. */
  followed: Promise<void>;
};

/** 화면이 바뀌는 순간에 기록을 읽을 수 있을 때까지 기다리는 상한이다. */
const SETTLE_MS = 5000;

/** 화면이 막 바뀌는 동안 Chromium 은 기록을 주지 않는다. 옮겨 간 화면을 모르는 것이 아니므로 기다렸다가 다시 읽는다. 다른 오류는 던진다. */
function settling(error: Error) {
  if (!error.message.includes("Not attached to an active page")) throw error;
}

/** 탭의 방문 기록에서 지금 화면과 바로 앞 화면, 앞으로 가면 나올 화면의 번호다. 기록이 차면 자리는 그대로여서 자리로 비교하지 않는다. */
async function entriesOf(session: CDPSession) {
  const read = () => session.send("Page.getNavigationHistory").catch(settling);
  const until = performance.now() + SETTLE_MS;
  let history = await read();
  for (; !history; history = await read()) {
    if (performance.now() > until) throw new ScreenFailure("page_changed");
    await pause(10);
  }
  const { currentIndex, entries } = history;
  const ids = entries.map((each) => each.id);
  return {
    now: ids[currentIndex],
    last: ids[currentIndex - 1],
    ahead: ids.slice(currentIndex + 1),
  };
}

/**
 * 최상위 화면이 옮겨 간 바로 그때의 기록으로 바로 다음 화면을 정한다. 끼워진 화면의 이동도 기록에 번호를 더하고 앞으로 갈 화면을 지우므로,
 * 값을 넣을 때의 기록으로는 알 수 없다.
 *
 * @returns 기억을 계속 둘 것인가. 다음 화면 없이 뒤로 갔으면 false 다
 */
function follow(
  entered: Entered,
  { now, last, ahead }: Awaited<ReturnType<typeof entriesOf>>,
) {
  const { entry, next } = entered;
  if (next === entry) {
    if (ahead.includes(entry)) return false;
    entered.next = now;
  } else if (now === entry) entered.entry = undefined;
  // 중간 화면이 자리를 넘겨주고 옮겼다
  else if (entry !== undefined && last === entry) entered.next = now;
  entered.near = now === entered.next;
  return true;
}

export class ValueFills {
  /** 일, 탭, 등록 도메인마다 새로 연 뒤인가. 그동안 캐시와 서비스 워커를 끄고 있는 세션을 갖는다. */
  private readonly fresh = new Map<string, Fresh>();

  async run(
    active: Active,
    r: FillRequest,
    values: LoginBytes,
    signal: AbortSignal,
    navigate: Navigate,
  ): Promise<{ status: FillStatus; kept?: boolean }> {
    try {
      return await this.steps(active, r, values, signal, navigate);
    } catch (error) {
      if (error instanceof Refused) return { status: error.status };
      if (error instanceof ScreenFailure && error.code === "blocked_site")
        return { status: "not_allowed_page" };
      if (
        error instanceof ScreenFailure &&
        error.code === "page_changed" &&
        !signal.aborted
      )
        return { status: "page_changed" };
      throw error;
    } finally {
      values.wipe();
    }
  }

  /** 사람이나 비서가 화면을 직접 조작했거나 값을 새로 넣는다. 앞서 낸 아이디로 이어지는 화면이라고 볼 수 없다. */
  forget() {
    for (const each of this.fresh.values()) each.entered = undefined;
  }

  private async steps(
    active: Active,
    r: FillRequest,
    values: LoginBytes,
    signal: AbortSignal,
    navigate: Navigate,
  ): Promise<{ status: FillStatus; kept?: boolean }> {
    const { session } = active;
    const open = async () => {
      const { frame } = (await session.send("Page.getFrameTree")).frameTree;
      const url = frame.url + (frame.urlFragment ?? "");
      const request = {
        tabId: r.tabId,
        site: r.site,
        purpose: "login",
        refs: targetsOf(r).map((each) => each.ref),
      } as LoginRequest;
      request.host = allowed(url, request);
      return {
        url,
        page: new LoginPage(session, signal, request, new Set(), active.drop),
      };
    };
    const { page: read, url } = await open();
    await unchanged(session, r);
    await read.read();
    const chosen = pick(read, r);
    let now = { page: read, picks: named(r, chosen) };
    const key = [r.work, r.tabId, r.site].join("|");
    if (!this.fresh.has(key)) {
      await this.reopen(active, r, key, () => navigate(read, url));
      const found = await again(open, chosen, r, signal);
      if (!found) throw new Refused("reopened");
      now = found;
    }
    const { page, picks } = now;
    const fresh = this.fresh.get(key);
    const { now: entry } = await entriesOf(session);
    await fresh?.followed;
    const before = fresh?.entered;
    await allowedScreen(page, r, before?.account === r.account && before.near);
    Object.assign(page.request, {
      documents: page.documents,
      mode: "judged",
      submitted: false,
      assistant: true,
      fields: picks.fields.map((each, index) => ({
        ...each,
        kind: r.fields[index].secret,
      })),
      submit: picks.submit ?? null,
      keep: picks.keep,
    });
    for (const each of [...picks.fields, picks.submit])
      if (each)
        await page.point(page.find(each)).catch((error) => {
          if (error instanceof ScreenFailure && error.code === "page_changed")
            throw new Refused("covered");
          throw error;
        });
    // 제출하는 동안 이미 옮겨 가므로 누르기 전에 적는다. 아이디를 넣어 제출한 화면만 기억한다
    const username = r.fields.some((each) => each.secret === "username");
    if (username || before?.account !== r.account) this.forget();
    if (fresh && r.submit && username)
      fresh.entered = { account: r.account, entry, next: entry, near: true };
    // 던지면 제출을 누르기 전이다. 비밀번호는 같은 화면에 다시 넣을 수 있어 앞서 낸 아이디를 계속 기억한다
    const result = await fill(page, values).catch((error) => {
      if (username) this.forget();
      throw error;
    });
    if ("unknown" in result || (r.submit && !username)) this.forget();
    if ("unknown" in result) return { status: "submitted_unknown" };
    return {
      status: r.submit ? "submitted" : "filled",
      ...("kept" in result && result.kept
        ? { kept: result.kept.after === true }
        : {}),
    };
  }

  /** 캐시와 서비스 워커를 끈 채 지금 주소를 GET 으로 다시 연다. 앞의 제출은 되풀이하지 않는다. */
  private async reopen(
    active: Active,
    r: FillRequest,
    key: string,
    navigate: () => Promise<unknown>,
  ) {
    for (const [other, { tab, end }] of this.fresh)
      if (tab === r.tabId && !other.startsWith(r.work + "|")) {
        this.fresh.delete(other);
        end();
      }
    // 요청이 끝나면 떼는 세션과 따로 둔다. 다음 로그인 화면도 캐시와 서비스 워커를 거치지 않게 한다
    const guard = await active.page.context().newCDPSession(active.page);
    const fresh: Fresh = {
      tab: r.tabId,
      followed: Promise.resolve(),
      end: () => {
        active.page.off("framenavigated", moved);
        void guard.detach().catch(() => {});
      },
    };
    const moved = (frame: Frame) => {
      const { entered, followed } = fresh;
      if (!entered || frame !== active.page.mainFrame()) return;
      const at = entriesOf(guard).catch(() => null);
      fresh.followed = followed.then(async () => {
        const seen = await at;
        if (!(seen && follow(entered, seen)) && fresh.entered === entered)
          fresh.entered = undefined;
      });
    };
    active.page.on("framenavigated", moved);
    try {
      await guard.send("Network.enable");
      await guard.send("Network.setCacheDisabled", { cacheDisabled: true });
      await guard.send("Network.setBypassServiceWorker", { bypass: true });
      await navigate();
    } catch (error) {
      fresh.end();
      throw error;
    }
    this.fresh.set(key, fresh);
    active.page.once("close", () => this.fresh.delete(key));
  }
}

/** 비서가 읽은 화면 그대로인가. 결제 화면이거나 결제 단추를 골랐으면 거절한다. */
async function unchanged(session: CDPSession, r: FillRequest) {
  const { frameTree } = await session.send("Page.getFrameTree");
  const value = await evaluateIn(
    session,
    frameTree.frame.id,
    pageExpression({ op: "read", acting: true }),
  ).catch(() => check(false));
  await mergeFrames(session, frameTree, value, { ownedSites: [] });
  if (value.payment_screen) throw new Refused("not_allowed_page");
  check(value.document === r.document);
  const rows = screenRows(value, readableAddress);
  for (const each of targetsOf(r)) {
    const row = rows.find(({ ref }) => ref === each.ref);
    check(row && row.kind === each.kind && row.label === each.label);
    if (row.reason === "payment") throw new Refused("not_allowed_page");
  }
}

/** 다시 연 화면에서 같은 서명의 칸과 단추를 하나씩 찾는다. 접힌 탭처럼 비서가 다시 열어야 하면 null 이다. */
async function again(
  open: () => Promise<{ page: LoginPage }>,
  before: ElementInfo[],
  r: FillRequest,
  signal: AbortSignal,
) {
  const until = performance.now() + DRAWN_MS;
  for (;;) {
    signal.throwIfAborted();
    const { page } = await open();
    try {
      await page.read();
      for (const doc of page.docs) {
        const found = before.map(({ signature }) =>
          doc.screen.elements.filter(
            (el) => el.signature === signature && !el.disabled,
          ),
        );
        if (found.some((same) => same.length !== 1)) continue;
        page.request.frameId = doc.document.id;
        const elements = found.map(([el]) => el);
        for (const el of elements) await page.point(el);
        return { page, picks: named(r, elements) };
      }
    } catch (error) {
      if (!(error instanceof ScreenFailure) || error.code !== "page_changed")
        throw error;
    }
    if (performance.now() >= until) return null;
    await pause(100, undefined, { signal });
  }
}

async function allowedScreen(
  page: LoginPage,
  r: FillRequest,
  justEntered: boolean,
) {
  const forms = page.docs.map((doc) => doc.form);
  const passwords = forms.reduce((sum, form) => sum + form.passwords, 0);
  if (passwords > 1 || forms.some((form) => form.newPassword))
    throw new Refused("new_password_page");
  if (r.fields.some((field) => field.secret === "username")) return;
  // 비밀번호만 묻는 화면은 저장한 아이디가 글자까지 그대로 보이면 넣는다. 계정이 안 보이거나 일부만 보이면
  // 바로 앞 화면에 그 아이디를 직접 넣어 제출했고 다른 계정이 보이지 않을 때만 넣는다(사용자 결정 2026-12-26)
  const account = plain(r.account);
  let other = false;
  for (const doc of page.docs) {
    const shown: ReturnType<typeof shownTexts> = await invoke(
      page.session,
      doc.context,
      shownTexts,
    );
    if (shown.some(({ text }) => plain(text) === account)) return;
    other ||= shown.some(
      ({ text, typed }) =>
        otherAccount(text, account) ||
        (typed &&
          bare(text) !== "" &&
          !MASKED.test(text) &&
          bare(text) !== bare(account)),
    );
  }
  if (justEntered && !other) return;
  throw new Refused("other_account");
}

function named(r: FillRequest, found: ElementInfo[]): Picks {
  const left = found.map(({ n, signature, identity }) => ({
    n,
    signature,
    identity,
  }));
  const fields = left.splice(0, r.fields.length);
  return {
    fields,
    ...(r.submit ? { submit: left.shift() } : {}),
    ...(r.keep ? { keep: left.shift() } : {}),
  };
}

/** 비서가 고른 번호의 요소다. 모두 한 화면에 있어야 한다. */
function pick(page: LoginPage, r: FillRequest): ElementInfo[] {
  for (const doc of page.docs) {
    const elements = targetsOf(r).flatMap(({ ref }) => {
      const n = doc.screen.refs?.find((each) => each.ref === ref)?.n;
      return doc.screen.elements.filter((el) => el.n === n);
    });
    if (elements.length !== targetsOf(r).length) continue;
    page.request.frameId = doc.document.id;
    return elements;
  }
  throw new ScreenFailure("page_changed");
}
