// 비서가 고른 칸에 저장한 아이디와 비밀번호(docs/features/browser/assistant-login/design.md 의 "값 넣기 도구"), 저장한 계좌번호
// (docs/features/memory/account-numbers/design.md 의 "칸에 넣기")를 넣는다.
// 화면이 무엇인지와 어느 칸, 어느 단추인지는 비서가 정했다. 여기서는 비밀값을 넣어도 되는 문서와 칸인지만 본다.

import { setTimeout as pause } from "node:timers/promises";
import type { CDPSession, Page, Protocol } from "playwright-core";
import { evaluateIn, mergeFrames } from "../page/frames.ts";
import { within } from "../page/photo-check.ts";
import { screenParts } from "../page/screen-parts.ts";
import { requireLogin } from "../login/login-codec.ts";
import { fill, numberField } from "../login/login-fill.ts";
import {
  check,
  invoke,
  LoginPage,
  type ElementInfo,
} from "../login/login-page.ts";
import {
  allowed,
  type DocumentId,
  LoginBytes,
  type LoginRequest,
  type Picked,
  registeredDomain,
  tabId,
} from "../login/login-request.ts";
import { readableAddress } from "../page/page-address.ts";
import { pageExpression } from "../page/page-read.ts";
import { ScreenFailure } from "../server/sites.ts";
import { filledValues } from "./filled-values.ts";
import { screenRows } from "./targets.ts";
import type { BrowserWindows } from "../server/windows.ts";

const KINDS = ["username", "password"] as const;
/** 저장한 계좌번호다. 칸 하나에 이것만 넣고 단추는 누르지 않는다. */
const NUMBER = "account_number";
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
  fields: (Target & { secret: (typeof KINDS)[number] | typeof NUMBER })[];
  submit?: Target;
  keep?: Target;
  values: Record<string, string>;
  /** 저장한 아이디다. 비밀번호만 묻는 화면의 계정과 비교하고 화면에는 넣지 않는다. 계좌번호를 넣을 때는 없다. */
  account?: string;
  /** 저장한 아이디가 비밀번호와 같은 값이다. 아이디만 넣을 때도 비밀번호로 보고 가린다. */
  accountIsPassword?: true;
  /** 사용자가 없는 실행이다. 비밀번호만 묻는 화면에는 같은 일에서 바로 앞에 그 아이디를 냈을 때만 넣는다. */
  unattended?: true;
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
  | "covered"
  /** 비밀 칸이거나 글 칸이 아니다. */
  | "not_allowed_field"
  /** 번호 전체가 한 칸에 들어가지 않는다. 나눠 받는 화면일 수 있어 사람이 넣는다. */
  | "does_not_fit";
type FillResult = { status: FillStatus; kept?: boolean; reopened?: true };
/**
 * 계좌번호 넣기가 어디까지 갔는가. typing 은 치기 시작해 아직 다 넣지 못한 칸이다. earlier 는 앞선 넣기의 일부가 이미 남아 있을 수 있던 문서인가다.
 * 이번 칸을 다 넣거나 비워도 앞의 것은 그대로라 그 문서의 기억을 지우지 않는다.
 */
type Progress = {
  reopened?: true;
  typing?: { document: DocumentId; identity: string; earlier: boolean };
};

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

export const fillsNumber = (r: FillRequest) =>
  r.fields.some((field) => field.secret === NUMBER);

export function validateFill(caller: string, r: FillRequest) {
  requireLogin(r && typeof r === "object" && !Array.isArray(r));
  requireLogin(
    caller === "login" &&
      tabId(r.tabId) &&
      typeof r.work === "string" &&
      /^[A-Za-z0-9:_-]{1,64}$/.test(r.work) &&
      registeredDomain(r.site) &&
      typeof r.document === "string" &&
      (r.submit === undefined || target(r.submit)) &&
      (r.keep === undefined || target(r.keep)) &&
      Array.isArray(r.fields) &&
      r.fields.length > 0 &&
      r.fields.length <= KINDS.length &&
      r.fields.every(target) &&
      r.values !== null &&
      typeof r.values === "object",
  );
  if (fillsNumber(r)) {
    requireLogin(
      r.fields.length === 1 &&
        !r.submit &&
        !r.keep &&
        r.account === undefined &&
        r.accountIsPassword === undefined &&
        r.unattended === undefined &&
        Object.keys(r.values).length === 1 &&
        typeof r.values[NUMBER] === "string" &&
        /^\d{7,14}$/.test(r.values[NUMBER]),
    );
    return;
  }
  requireLogin(
    typeof r.account === "string" &&
      r.account.trim().length > 0 &&
      (r.accountIsPassword === undefined || r.accountIsPassword === true) &&
      (r.unattended === undefined || r.unattended === true),
  );
  const kinds = r.fields.map((field) => field.secret as (typeof KINDS)[number]);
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
type Fresh = { tab: string; end: () => void };

export class ValueFills {
  /** 일, 탭, 등록 도메인마다 새로 연 뒤인가. 그동안 캐시와 서비스 워커를 끄고 있는 세션을 갖는다. */
  private readonly fresh = new Map<string, Fresh>();
  private readonly windows: Pick<BrowserWindows, "entered" | "acts">;
  constructor(windows: Pick<BrowserWindows, "entered" | "acts">) {
    this.windows = windows;
  }

  async run(
    active: Active,
    r: FillRequest,
    values: LoginBytes,
    signal: AbortSignal,
    navigate: Navigate,
    /** 신청서를 다시 열기 시작하면 부른다. 마감이 먼저 와 결과를 주지 못해도 알리게 한다. */
    reopening: () => void = () => {},
  ): Promise<FillResult> {
    const at: Progress = {};
    // 화면을 다시 열어 신청서의 다른 칸이 비었다. 넣지 못했어도 알려 비서가 다시 채우게 한다
    const answer = (result: FillResult): FillResult =>
      at.reopened ? { ...result, reopened: true } : result;
    try {
      const reopen: Navigate = (page, url) => {
        if (fillsNumber(r)) {
          at.reopened = true;
          reopening();
        }
        return navigate(page, url);
      };
      return answer(await this.steps(active, r, values, signal, reopen, at));
    } catch (error) {
      if (error instanceof Refused) return answer({ status: error.status });
      if (error instanceof ScreenFailure && error.code === "blocked_site")
        return answer({ status: "not_allowed_page" });
      if (
        error instanceof ScreenFailure &&
        error.code === "page_changed" &&
        !signal.aborted
      )
        return answer({ status: "page_changed" });
      throw error;
    } finally {
      values.wipe();
      if (at.typing) await emptied(active.page, at.typing);
    }
  }

  private async steps(
    active: Active,
    r: FillRequest,
    values: LoginBytes,
    signal: AbortSignal,
    navigate: Navigate,
    at: Progress,
  ): Promise<FillResult> {
    const { session } = active;
    const number = fillsNumber(r);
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
      request.sameHost = number;
      return {
        url,
        page: new LoginPage(session, signal, request, new Set(), active.drop),
      };
    };
    const { page: read, url } = await open();
    await unchanged(active.page, session, r);
    await read.read();
    if (number && r.fields[0].kind !== "input")
      throw new Refused("not_allowed_field");
    // 바로 앞에서 화면에 있는 것을 본 칸이다. 여기에 없으면 다른 호스트의 끼워진 화면에 있다
    const chosen = pick(read, r, number ? "not_allowed_page" : undefined);
    let now = { page: read, picks: named(r, chosen) };
    const fits = async ({ page, picks }: typeof now) => {
      if (number) await fitting(page, picks.fields[0], values.length(NUMBER));
    };
    await fits(now);
    const key = [r.work, r.tabId, r.site].join("|");
    if (!this.fresh.has(key)) {
      await this.reopen(active, r, key, () => navigate(read, url));
      const found = await again(open, chosen, r, signal);
      if (!found) throw new Refused("reopened");
      checkPayment(await readTargets(active.page, session));
      now = found;
      await fits(now);
    }
    const { page, picks } = now;
    const { windows } = this;
    // 계정을 확인하기 전의 횟수다. 달라졌으면 그사이 누가 다른 계정의 화면으로 바꿨을 수 있다
    const { acts, entered } = windows;
    const untouched = () => {
      if (windows.acts !== acts) throw new Refused("page_changed");
    };
    const justEntered =
      entered?.fill === key &&
      entered.account === r.account &&
      entered.acts === acts;
    const username = r.fields.some((each) => each.secret === "username");
    const typedHere =
      username || number ? () => false : values.same("password");
    const whole = number ? values.same(NUMBER) : undefined;
    if (!number) await allowedScreen(page, r, justEntered, typedHere);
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
    untouched();
    const submitting = async () => {
      if (whole) {
        // 화면이 붙임표를 넣는 것은 두고, 숫자를 버렸으면 비운다
        const { value } = await fieldNow(page, picks.fields[0]);
        if (!whole(value.replace(/\D/g, ""))) throw new Refused("does_not_fit");
      }
      // 사이트가 늦게 계정을 바꾸면 조작 횟수로는 알 수 없다. 비밀번호만 넣을 때는 내기 전에 다시 본다
      else if (!username)
        await allowedScreen(page, r, justEntered, typedHere).catch((error) => {
          throw error instanceof Refused ? new Refused("page_changed") : error;
        });
      untouched();
    };
    if (number) {
      const { document } = page.target;
      const earlier = filledValues.partial.has(document.loader);
      at.typing = { document, identity: picks.fields[0].identity, earlier };
      filledValues.partial.add(document.loader);
    }
    // 던지면 제출을 누르기 전이다. 같은 계정의 비밀번호는 다시 넣을 수 있어 앞서 낸 아이디를 계속 기억한다
    const result = await fill(page, values, undefined, submitting).catch(
      (error) => {
        if (username || !justEntered) windows.entered = undefined;
        throw error;
      },
    );
    if (at.typing && !at.typing.earlier)
      filledValues.partial.delete(at.typing.document.loader);
    at.typing = undefined;
    // 내는 동안 누가 조작했으면 횟수가 이미 달라져 다음 화면에서 쓰지 못한다
    windows.entered =
      username && r.submit && !("unknown" in result)
        ? { fill: key, account: r.account!, acts }
        : undefined;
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
    this.windows.entered = undefined;
    // 요청이 끝나면 떼는 세션과 따로 둔다. 다음 로그인 화면도 캐시와 서비스 워커를 거치지 않게 한다
    const guard = await active.page.context().newCDPSession(active.page);
    const fresh: Fresh = {
      tab: r.tabId,
      end: () => {
        void guard.detach().catch(() => {});
      },
    };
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
async function unchanged(page: Page, session: CDPSession, r: FillRequest) {
  const value = await readTargets(page, session);
  checkPayment(value);
  check(value.document === r.document);
  const rows = screenRows(value, readableAddress);
  for (const each of targetsOf(r)) {
    const row = rows.find(({ ref }) => ref === each.ref);
    check(row && row.kind === each.kind && row.label === each.label);
    if (row.reason === "payment") throw new Refused("not_allowed_page");
  }
}

async function readTargets(page: Page, session: CDPSession) {
  const { frameTree } = await session.send("Page.getFrameTree");
  const value = await evaluateIn(
    session,
    frameTree.frame.id,
    pageExpression({ op: "read", acting: true }),
  ).catch(() => check(false));
  await mergeFrames(page, session, frameTree, value, { ownedSites: [] });
  return value;
}

function checkPayment(value: { payment_screen?: boolean }) {
  if (value.payment_screen) throw new Refused("not_allowed_page");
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
  /** 이번에 넣은 비밀번호를 그대로 보여 주는 칸의 글인가. 다른 계정으로 보지 않는다. */
  typedHere: (text: string) => boolean,
) {
  const forms = page.docs.map((doc) => doc.form);
  const passwords = forms.reduce((sum, form) => sum + form.passwords, 0);
  if (passwords > 1 || forms.some((form) => form.newPassword))
    throw new Refused("new_password_page");
  if (r.fields.some((field) => field.secret === "username")) return;
  // 비밀번호만 묻는 화면은 저장한 아이디가 글자까지 그대로 보이면 넣는다. 계정이 안 보이거나 일부만 보이면
  // 바로 앞 화면에 그 아이디를 직접 넣어 제출했고 다른 계정이 보이지 않을 때만 넣는다(사용자 결정 2026-12-26).
  // 직접 넣지 않았으면 저장한 아이디가 보여도 고른 계정은 함께 보이는 다른 계정일 수 있다
  // 사용자가 없으면 저장한 아이디가 보여도 바로 앞에 내지 않았으면 넣지 않는다. 로그인이 아니라 중요한 일의 본인 확인일 수 있다
  if (r.unattended && !justEntered) throw new Refused("other_account");
  const account = plain(r.account!);
  let mine = false;
  let other = false;
  for (const doc of page.docs) {
    const shown: ReturnType<typeof shownTexts> = await invoke(
      page.session,
      doc.context,
      shownTexts,
    );
    mine ||= shown.some(({ text }) => plain(text) === account);
    other ||= shown.some(
      ({ text, typed }) =>
        !(typed && typedHere(text)) &&
        (otherAccount(text, account) ||
          (typed &&
            bare(text) !== "" &&
            !MASKED.test(text) &&
            bare(text) !== bare(account))),
    );
  }
  if (!other && (mine || justEntered)) return;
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
function pick(
  page: LoginPage,
  r: FillRequest,
  missing?: FillStatus,
): ElementInfo[] {
  for (const doc of page.docs) {
    const elements = targetsOf(r).flatMap(({ ref }) => {
      const n = doc.screen.refs?.find((each) => each.ref === ref)?.n;
      return doc.screen.elements.filter((el) => el.n === n);
    });
    if (elements.length !== targetsOf(r).length) continue;
    page.request.frameId = doc.document.id;
    return elements;
  }
  if (missing) throw new Refused(missing);
  throw new ScreenFailure("page_changed");
}

/** 칸의 글자 수 상한과 지금 값, 비서의 읽기가 비밀 칸으로 보는 칸인지다. 값은 넣은 번호와 비교만 하고 응답에 담지 않는다. */
function fieldState(
  identity: string,
  parts: {
    secretField: (el: Element, name: string) => boolean;
    fieldName: (el: Element) => string;
  },
) {
  const el = Array.from(document.querySelectorAll("input")).find(
    (each) => loginIds()?.get(each) === identity,
  );
  return (
    el && {
      room: el.maxLength,
      secret:
        parts.secretField(el, parts.fieldName(el)) ||
        /^(?:disc|circle|square)$/.test(
          getComputedStyle(el).getPropertyValue("-webkit-text-security"),
        ),
      value: el.value,
    }
  );
}
/** 칸을 비우고 초점을 뗀다. 그 칸이 비었는가를 준다. */
function emptyField(identity: string) {
  const el = Array.from(document.querySelectorAll("input")).find(
    (each) => loginIds()?.get(each) === identity,
  );
  if (!el) return false;
  el.blur();
  if (!el.value) return true;
  el.value = "";
  for (const type of ["input", "change"])
    el.dispatchEvent(new Event(type, { bubbles: true }));
  return !el.value;
}
/** 화면 안에서 요소에 붙인 번호다(login-screen.ts 의 identity). 두 함수와 함께 보낸다. */
function loginIds() {
  return (globalThis as unknown as { __fosLoginIds?: WeakMap<Element, string> })
    .__fosLoginIds;
}
const inPage = (fn: (...args: never[]) => unknown, more = "undefined") =>
  `(identity) => { ${loginIds.toString()} return (${fn.toString()})(identity, ${more}); }`;
const FIELD_STATE = inPage(fieldState, `(${screenParts.toString()})()`);
const EMPTY_FIELD = inPage(emptyField);

async function fieldNow(page: LoginPage, picked: Picked) {
  const state: ReturnType<typeof fieldState> = await invoke(
    page.session,
    page.target.context,
    FIELD_STATE,
    picked.identity,
  );
  check(state);
  return state;
}

const loaders = (tree: Protocol.Page.FrameTree): string[] => [
  tree.frame.loaderId,
  ...(tree.childFrames ?? []).flatMap(loaders),
];

/** 번호 전체를 넣을 수 있는 글 칸이 아니면 거절한다. 어느 칸인지는 비서가 정했다. */
async function fitting(page: LoginPage, picked: Picked, length: number) {
  if (!numberField(page.find(picked))) throw new Refused("not_allowed_field");
  const { room, secret } = await fieldNow(page, picked);
  if (secret) throw new Refused("not_allowed_field");
  if (room >= 0 && room < length) throw new Refused("does_not_fit");
}

/**
 * 치다 멈춘 칸을 비운다. 마감이 오면 넣던 세션은 이미 떼어져 새 세션으로 한다. 비운 것을 확인하지 못하면 그 문서의 기억을 남겨, 문서를 벗어날
 * 때까지 칸의 값과 사진을 주지 않게 한다.
 */
async function emptied(
  page: Page,
  { document, identity, earlier }: NonNullable<Progress["typing"]>,
) {
  const work = async (session: CDPSession) => {
    // 멈추기 전에 보낸 글자가 늦게 들어올 수 있어 잠시 뒤에 한 번 더 본다
    for (const wait of [0, 150]) {
      await pause(wait);
      const { frameTree } = await session.send("Page.getFrameTree");
      // 벗어난 문서는 뒤로 가기로 되살아날 수 있어 기억을 남긴다
      if (!loaders(frameTree).includes(document.loader)) return false;
      const { executionContextId } = await session.send(
        "Page.createIsolatedWorld",
        { frameId: document.id, worldName: "fos-login" },
      );
      if (!(await invoke(session, executionContextId, EMPTY_FIELD, identity)))
        return false;
    }
    return true;
  };
  let session: CDPSession | undefined;
  try {
    session = await within(page.context().newCDPSession(page));
    if ((await within(work(session))) && !earlier)
      filledValues.partial.delete(document.loader);
  } catch {
    // 화면이 멈췄거나 연결이 끊겼다. 남았을 수 있다는 기억을 그대로 둔다
  } finally {
    void session?.detach().catch(() => {});
  }
}
