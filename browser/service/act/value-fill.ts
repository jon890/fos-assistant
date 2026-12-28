// 비서가 고른 칸에 저장한 아이디와 비밀번호를 넣는다(docs/features/browser/assistant-login/design.md 의 "값 넣기 도구").
// 화면이 무엇인지와 어느 칸, 어느 단추인지는 비서가 정했다. 여기서는 비밀값을 넣어도 되는 문서와 칸인지만 본다.

import { setTimeout as pause } from "node:timers/promises";
import type { CDPSession, Page } from "playwright-core";
import { evaluateIn, mergeFrames } from "../page/frames.ts";
import { requireLogin } from "../login/login-codec.ts";
import { fill } from "../login/login-fill.ts";
import {
  check,
  invoke,
  LoginPage,
  type ElementInfo,
} from "../login/login-page.ts";
import {
  allowed,
  LoginBytes,
  type LoginRequest,
  type Picked,
  registeredDomain,
  tabId,
} from "../login/login-request.ts";
import { readableAddress } from "../page/page-address.ts";
import { pageExpression } from "../page/page-read.ts";
import { ScreenFailure } from "../server/sites.ts";
import { screenRows } from "./targets.ts";
import type { BrowserWindows } from "../server/windows.ts";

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
      (r.accountIsPassword === undefined || r.accountIsPassword === true) &&
      (r.unattended === undefined || r.unattended === true) &&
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
    await unchanged(active.page, session, r);
    await read.read();
    const chosen = pick(read, r);
    let now = { page: read, picks: named(r, chosen) };
    const key = [r.work, r.tabId, r.site].join("|");
    if (!this.fresh.has(key)) {
      await this.reopen(active, r, key, () => navigate(read, url));
      const found = await again(open, chosen, r, signal);
      if (!found) throw new Refused("reopened");
      checkPayment(await readTargets(active.page, session));
      now = found;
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
    const typedHere = username ? () => false : values.same("password");
    await allowedScreen(page, r, justEntered, typedHere);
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
      // 사이트가 늦게 계정을 바꾸면 조작 횟수로는 알 수 없다. 비밀번호만 넣을 때는 내기 전에 다시 본다
      if (!username)
        await allowedScreen(page, r, justEntered, typedHere).catch((error) => {
          throw error instanceof Refused ? new Refused("page_changed") : error;
        });
      untouched();
    };
    // 던지면 제출을 누르기 전이다. 같은 계정의 비밀번호는 다시 넣을 수 있어 앞서 낸 아이디를 계속 기억한다
    const result = await fill(page, values, undefined, submitting).catch(
      (error) => {
        if (username || !justEntered) windows.entered = undefined;
        throw error;
      },
    );
    // 내는 동안 누가 조작했으면 횟수가 이미 달라져 다음 화면에서 쓰지 못한다
    windows.entered =
      username && r.submit && !("unknown" in result)
        ? { fill: key, account: r.account, acts }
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
  const account = plain(r.account);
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
