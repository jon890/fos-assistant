import { createHash } from "node:crypto";
import { setTimeout as pause } from "node:timers/promises";
import type { CDPSession } from "playwright-core";
import { submittableAddress } from "../page/page-address.ts";
import { paymentNavigation } from "../payment/payment-navigation.ts";
import { checkSheet, orderLookup, orderSheet } from "./order-lookup.ts";
import { BrowserWindows } from "./windows.ts";
import { OpenedWindows, type Press } from "../act/opened-window.ts";
import { BLANK, DeadlineExceeded } from "./operations.ts";
import { allowSite, ScreenFailure, type SiteRules } from "./sites.ts";
import { frameRef } from "../page/frames.ts";
import { FRAME, readScreen } from "../page/screenshot.ts";
import { MAX_WHOLE_TEXT } from "../page/read-values.ts";
import { filledValues, sameSite } from "../act/filled-values.ts";
import { uploadCopies } from "../act/upload-copies.ts";
import {
  isReadId,
  isTextPlace,
  type TextPage,
  TextPages,
} from "../page/text-pages.ts";
import { firstDocument, checkedDocument } from "../page/document.ts";
import {
  cutStalled,
  gotoThrough,
  guardedNavigationFailure,
  navigateDocument,
} from "../act/navigation.ts";
import { LOOKS, MAX_DEADLINE_MS, type Operation } from "./protocol.ts";
import {
  type ElementCommand,
  STEP_MARGIN_MS,
  STEP_TIMEOUT_MS,
  parseAct,
  parseDialogStep,
  readableAddress,
  playwrightDriver,
  runAct,
  untilExpired,
} from "../act/acts.ts";
import type { ApartFrames } from "../act/apart-frames.ts";
import {
  ASKED,
  type FollowedFrames,
  type Judge,
} from "../act/followed-frames.ts";
import { type NavigationGuard, fetchGuard } from "../act/document-guard.ts";
import {
  described,
  DialogGuard,
  guardedDriver,
  type OtherTabs,
} from "../act/dialog-guard.ts";
import {
  crashesOnClose,
  leftOpen,
  type OpenDialogs,
  type TabDialog,
} from "../act/dialogs.ts";

/** 창 정리가 확인 창 때문에 남기는 탭의 상한이다. 창을 거듭 띄우는 사이트가 탭을 끝없이 쌓지 못하게 한다. */
export const MAX_LEFT = 3;
/** 닫기 요청 하나가 받는 창 번호의 상한이다. */
const MAX_CLOSE = 50;
/** 렌더러의 답을 기다리는 동작이다. 답이 없어도 마감에 줄을 풀어 창 목록과 창 정리가 멈추지 않게 한다. */
const RENDERER: ReadonlySet<Operation> = new Set([
  "screen.navigate",
  "screen.blank",
  "screen.frame",
  "screen.read",
  "screen.screenshot",
  "screen.act",
]);
/** 이동을 만들지 않는 동작이다. 다른 탭에 창이 떠 있으면 고른 탭이 답하는지 먼저 본다. */
const READING: ReadonlySet<Operation> = new Set([
  "screen.frame",
  "screen.read",
  "screen.screenshot",
]);
/** 탭에 새 화면을 여는 동작이다. 주소로 연 앞 이동을 기다리지 않고 바꾼다. */
const REPLACING: ReadonlySet<Operation> = new Set([
  "screen.navigate",
  "screen.blank",
]);
/** 비서가 지금 화면을 쓰는 동작이다. 사람이 주소로 연 이동의 응답을 기다리다가 오지 않으면 끊고 앞 화면을 쓴다. */
const USING: ReadonlySet<Operation> = new Set([
  "screen.read",
  "screen.screenshot",
  "screen.act",
]);
/** 마감 이만큼 전에 다른 탭의 창에 막혔는지 본다. 창 때문이면 시간 초과 대신 창을 알릴 시간이다. */
const JUDGE_MARGIN_MS = 500;
const NO_DIALOGS: OpenDialogs = {
  current: () => undefined,
  moving: () => false,
  waiting: () => undefined,
  sending: () => false,
  stopped: () => {},
  watch: () => () => {},
  dismiss: () => Promise.resolve(false),
  agentAnswer: () => Promise.resolve("changed"),
};
/**
 * 탭 목록에 주소가 적히기를 기다리는 상한과 다시 볼 때까지의 시간이다.
 * 이동이 끝났다고 답한 직후에도 Chromium 의 목록에는 약 10ms 동안 주소가 빈 글자다(2026-12-25 실측).
 */
const ADDRESS_MS = 500;
const ADDRESS_AGAIN_MS = 10;

/** 조작 번호의 모양이다. Control Plane 이 조작마다 만든다. */
const ACT_ID = /^[A-Za-z0-9_-]{1,64}$/;

function invalid(): never {
  throw new ScreenFailure("internal");
}
function list<T>(input: unknown, valid: (item: T) => boolean): T[] {
  if (
    !Array.isArray(input) ||
    !input.every((item) => item != null && valid(item))
  )
    invalid();
  return input;
}
const isString = (s: unknown): s is string => typeof s === "string";
const strings = (s: unknown) => list<string>(s, isString);

function rules(body: Record<string, unknown>): SiteRules {
  return {
    ownedSites: list<SiteRules["ownedSites"][number]>(
      body.ownedSites,
      (item) => isString(item.host) && isString(item.connectorId),
    ),
  };
}

/** 누른 뒤 끼워진 화면을 기다리는 상한이다. 아래의 기다림이 모두 이 안에서 끝난다. 끝나지 않은 화면은 답한 뒤에도 이어서 감시한다. */
const AFTER_MS = 3_000;
/** 끼워진 화면을 누른 뒤 그 화면이 이동이나 요청을 시작하기를 기다리는 시간이다. */
const FRAMED_SETTLE_MS = 100;
/** 끼워진 화면을 누른 뒤 진행 중인 요청이 끝나기를 기다리는 상한이다. */
const FRAMED_ASK_MS = 2_000;
/** 응답을 받은 화면의 스크립트가 이어서 돌 시간이다. */
const FRAMED_NEXT_MS = 50;
/** 답하던 화면이 스크립트를 마치고 다시 답하기를 기다리는 상한이다. */
const TOLD_MS = 1_500;
/** 누르기 전에 화면이 답하는지 보는 시간이다. */
const ANSWER_MS = 200;

// 선택 칸은 격리된 공간에서 change를 보내므로 클릭과 달리 브라우저의 이동까지 기다리지 않는다.
// 제출을 시작했다면 그 프레임의 이동이 끝날 때까지 목적지 검사를 유지한다.
// 끼워진 화면(framed)이면 누르기도 같다. Playwright 는 최상위 화면의 이동만 기다린다. 진행 중인 요청이 끝날 때까지도 상한 안에서 검사를 유지한다.
async function withSelectionNavigation<T>(
  session: CDPSession,
  signal: AbortSignal,
  select: () => Promise<T>,
  framed?: {
    apart: ApartFrames;
    /** 누른 뒤의 기다림이 끝나야 하는 때다. 마감을 넘기면 누르기가 됐는데도 실패로 답하게 된다. */
    until: () => number;
  },
  /** 거짓을 준 이동은 기다리지 않는다. */
  heed: (event: { reason: string; frameId: string }) => boolean = () => true,
): Promise<T> {
  const tell = (method: "enable" | "disable") =>
    Promise.allSettled([
      session.send(`Page.${method}`),
      ...(framed ? [session.send(`Network.${method}`)] : []),
    ]);
  await tell("enable");
  // 세션이 따로인 화면은 사건을 늘 켜 둔다
  const sessions = [session, ...(framed?.apart.sessions ?? [])];
  const moving = new Set<string>();
  const asked = new Set<string>();
  let open = true;
  const requested = (event: {
    disposition: string;
    reason: string;
    frameId: string;
    url: string;
  }) => {
    if (!/^https?:/i.test(event.url) || !heed(event)) return;
    if (
      open &&
      event.disposition === "currentTab" &&
      (framed || event.reason.startsWith("formSubmission"))
    )
      moving.add(event.frameId);
  };
  const stopped = (event: { frameId: string }) => moving.delete(event.frameId);
  const sent = (event: { requestId: string; type?: string }) => {
    if (ASKED.includes(event.type ?? "")) asked.add(event.requestId);
  };
  const answered = (event: { requestId: string }) =>
    asked.delete(event.requestId);
  for (const session of sessions) {
    session.on("Page.frameRequestedNavigation", requested);
    session.on("Page.frameStoppedLoading", stopped);
    session.on("Page.frameDetached", stopped);
    session.on("Network.requestWillBeSent", sent);
    session.on("Network.loadingFinished", answered);
    session.on("Network.loadingFailed", answered);
  }
  const wait = async (until: number, busy: () => boolean) => {
    while (busy() && !signal.aborted && performance.now() < until)
      await pause(10);
  };
  try {
    signal.throwIfAborted();
    asked.clear();
    const result = await select();
    let end = Infinity;
    if (framed) {
      const last = framed.until();
      const upTo = (ms: number) => Math.min(last, performance.now() + ms);
      const asking = upTo(FRAMED_ASK_MS);
      await wait(upTo(FRAMED_SETTLE_MS), () => true);
      do {
        await wait(asking, () => asked.size > 0);
        await wait(upTo(FRAMED_NEXT_MS), () => true);
        // 렌더러는 이동이나 요청을 시작한다는 사건을 이 물음의 답보다 먼저 보낸다
        let told = false;
        void Promise.all([
          session.send("Page.getFrameTree").catch(() => {}),
          framed.apart.answers(TOLD_MS),
        ]).then(() => (told = true));
        await wait(upTo(TOLD_MS), () => !told);
      } while (asked.size && !signal.aborted && performance.now() < asking);
      // 여기까지 시작한 이동만 기다린다. 화면이 스스로 계속 띄우는 광고까지 기다리면 늘 상한을 채운다
      open = false;
      end = last;
    }
    await wait(end, () => moving.size > 0);
    return result;
  } finally {
    for (const session of sessions) {
      session.off("Page.frameRequestedNavigation", requested);
      session.off("Page.frameStoppedLoading", stopped);
      session.off("Page.frameDetached", stopped);
      session.off("Network.requestWillBeSent", sent);
      session.off("Network.loadingFinished", answered);
      session.off("Network.loadingFailed", answered);
    }
    // 이미 누른 뒤다. 끄는 답을 기다리다 실패로 답하지 않는다
    void tell("disable");
  }
}

const siteAllowed = (url: string, rules: SiteRules): boolean => {
  try {
    allowSite(url, rules);
    return true;
  } catch {
    return false;
  }
};

export class ScreenService {
  private windows: BrowserWindows;
  private clock: () => number;
  private dialogs: OpenDialogs;
  private texts: TextPages;
  /** 멈춤을 받은 조작 번호와 잊는 시각이다. 조작보다 멈춤이 먼저 닿아도 그 조작을 시작하지 않게 마감 상한 동안 기억한다. */
  private stops = new Map<string, number>();
  constructor(
    windows: BrowserWindows,
    clock: () => number = () => performance.now(),
    dialogs: OpenDialogs = NO_DIALOGS,
  ) {
    this.windows = windows;
    this.clock = clock;
    this.dialogs = dialogs;
    this.texts = new TextPages(clock);
  }

  /**
   * deadlineMs 는 요청의 마감이다. 줄을 서서 기다린 시간도 여기서 뺀다.
   * guarded 는 이 동작의 창 처리를 받는다. 마감에 걸린 응답에도 이미 닫은 알림창의 글을 담는 데 쓴다.
   */
  run(
    op: Operation,
    body: Record<string, unknown>,
    caller: string,
    signal: AbortSignal,
    deadlineMs = MAX_DEADLINE_MS,
    guarded?: (dialogs: DialogGuard) => void,
  ) {
    // 멈춤은 화면 동작의 줄을 서지 않고 바로 받는다. 돌고 있는 조작이 다음 단계 전에 본다
    if (op === "screen.stop") {
      if (!isString(body.actId) || !ACT_ID.test(body.actId))
        return Promise.reject(new ScreenFailure("internal"));
      const now = this.clock();
      for (const [id, until] of this.stops)
        if (until <= now) this.stops.delete(id);
      this.stops.set(body.actId, now + MAX_DEADLINE_MS);
      return Promise.resolve({});
    }
    const until = this.clock() + deadlineMs;
    return this.windows.exclusive(signal, async () => {
      if (!LOOKS.has(op)) this.windows.acts++;
      const dialogs = new DialogGuard(this.dialogs);
      guarded?.(dialogs);
      const expired = Promise.withResolvers<never>();
      const abort = () => expired.reject(new DeadlineExceeded());
      if (RENDERER.has(op))
        signal.addEventListener("abort", abort, { once: true });
      // 동작을 시작할 때 탭이 이미 응답을 기다리던 이동이다. 그 이동이 그대로면 렌더러가 답하지 않아 아무것도 하지 못한 것이다
      let before: { tabId: string; id: number } | undefined;
      const waiting = () =>
        before && this.dialogs.waiting(before.tabId) === before.id
          ? new ScreenFailure("page_waiting", { tabId: before.tabId })
          : undefined;
      // 하지 않았다고 답할 수 있는 것은 화면에 아무것도 보내지 않은 동안뿐이다. 맡긴 구매는 그 답을 믿고 결제를 다시 준비한다.
      // 그렇게 답한 뒤에는 화면이 풀려도 보내지 않는다
      let refused = false;
      const begin = () => {
        if (refused) throw new DeadlineExceeded();
        before = undefined;
      };
      const judging = setTimeout(
        () => {
          dialogs.judge();
          const failure = waiting();
          if (failure) {
            refused = true;
            expired.reject(failure);
          }
        },
        until - this.clock() - JUDGE_MARGIN_MS,
      );
      try {
        const work = this.execute(
          op,
          body,
          caller,
          signal,
          () => until - this.clock(),
          dialogs,
          (tabId) => {
            const id = this.dialogs.waiting(tabId);
            if (id) before = { tabId, id };
          },
          begin,
        );
        void work.catch(() => {});
        const result = await Promise.race([work, expired.promise]);
        // 누르기는 제 상한에 걸려도 실패를 결과로 돌려준다
        if (result.stopped === "failed") dialogs.judge();
        await dialogs.settle();
        return { ...result, ...dialogs.report() };
      } catch (error) {
        const silent =
          error instanceof DeadlineExceeded ||
          (error instanceof ScreenFailure && error.code === "page_changed");
        throw await dialogs.explain((silent && waiting()) || error);
      } finally {
        clearTimeout(judging);
        signal.removeEventListener("abort", abort);
        dialogs.end();
        const { blocked } = dialogs;
        if (blocked)
          this.windows.blocked.enter(
            blocked,
            (tabId) => !!this.dialogs.current(tabId),
            (ended) => this.windows.connection.answered(blocked.tabId, ended),
          );
      }
    });
  }

  private taken(actId: string): boolean {
    return (this.stops.get(actId) ?? 0) > this.clock();
  }

  private async execute(
    op: Operation,
    body: Record<string, unknown>,
    caller: string,
    signal: AbortSignal,
    remaining: () => number,
    dialogs: DialogGuard,
    using: (tabId: string) => void,
    begin: () => void,
  ): Promise<Record<string, unknown>> {
    const windows = this.windows;
    if (op === "screen.act") {
      if (
        !isString(body.actId) ||
        !ACT_ID.test(body.actId) ||
        !isString(body.tabId)
      )
        invalid();
      // 멈춤이 먼저 닿은 조작은 브라우저에 닿기 전에 끝낸다
      if (this.taken(body.actId))
        return { tabId: body.tabId, done: 0, stopped: "taken", steps: [] };
    }
    let snapshot = await windows.snapshot(signal, caller !== "screen");
    const lookup =
      op === "screen.navigate" && body.orderLookup !== undefined
        ? orderLookup(body)
        : null;
    if (lookup && caller !== "tool") invalid();
    const id = lookup
      ? orderSheet(windows, snapshot, lookup, lookup.sheetUrl).id
      : snapshot.currentTabId;
    const answer = op === "screen.act" ? parseDialogStep(body.steps) : null;
    // 창에 답하면 멈춘 이동이 이어진다. 그 이동을 기다리거나 끊지 않는다
    const uses = USING.has(op) && caller !== "screen" && !answer;
    if (id && (REPLACING.has(op) || uses)) {
      const waited = await windows.openings.clear(
        id,
        signal,
        (elapsed) =>
          uses
            ? // 남은 마감의 반은 앞 화면을 쓰는 데 남긴다
              Math.min(STEP_TIMEOUT_MS - elapsed, remaining() / 2)
            : 0,
        () => isString(body.actId) && this.taken(body.actId),
      );
      // 기다리는 동안 목록의 주소는 아직 열리지 않은 주소다
      if (waited) {
        snapshot = await windows.snapshot(signal, true);
        if (lookup) orderSheet(windows, snapshot, lookup, lookup.sheetUrl);
        else if (snapshot.currentTabId !== id)
          throw new ScreenFailure("page_changed");
      }
      if (caller !== "screen" && (!isString(body.tabId) || body.tabId === id))
        using(id);
    }
    const page = snapshot.tabs.find((tab) => tab.id === id);
    signal.throwIfAborted();
    // 서로 연 창들은 렌더러를 함께 쓸 수 있어 다른 창의 확인 창도 이 탭의 답을 막는다
    const family = (tabId: string) => {
      const order = windows.order;
      const root = (id: string) => order.ancestors(id).at(-1) ?? id;
      return order.order.filter(
        (each) => each !== tabId && root(each) === root(tabId),
      );
    };
    // 비서가 읽어도 되는 탭의 alert 만 닫고 글을 준다. 로그인 창은 로그인 따라가기가, 남이 쓰는 탭은 그쪽이 맡는다.
    // 동작이 탭을 옮길 수 있어 사이트는 창이 뜬 순간의 주소로 본다
    const checkReadable = (each: string, dialog: TabDialog) => {
      if (caller !== "tool" || body.closeAlerts !== true) invalid();
      if (strings(body.excludedTabIds).includes(each) || windows.isLogin(each))
        throw new ScreenFailure("tab_in_use");
      if (!dialog.urls.length) throw new ScreenFailure("blocked_site");
      for (const url of dialog.urls) allowSite(url, rules(body));
    };
    const readable = (each: string, dialog: TabDialog) => {
      try {
        checkReadable(each, dialog);
        return true;
      } catch {
        return false;
      }
    };
    const watchDialogs = (
      tabId: string,
      wait: OtherTabs["wait"] = READING.has(op) ? "judge" : undefined,
    ) => {
      return dialogs.start(tabId, readable, signal, {
        tabs: family(tabId),
        answered: (ended) => windows.connection.answered(tabId, ended),
        wait,
        // 카드 미리보기와 주문 내역 조회는 현재 탭을 바꾸지 않는다
        leads: !lookup && op !== "screen.frame",
      });
    };
    // 창에 멈춘 이동은 답하면 이어지므로 끊지 않는다. 다른 탭의 창은 판단한 뒤에야 남긴 창이 되는데, 이동의 기다림이
    // 마감 직전의 판단보다 먼저 끝날 수 있어 여기서 먼저 판단한다. 판단은 이미 아는 값만 보고 기다리지 않는다
    // 앞 화면의 제출도 함께 끊기므로 그 응답을 기다리면 끊지 않는다
    const kept = (tabId: string) => {
      dialogs.judge();
      return dialogs.left !== undefined || this.dialogs.sending(tabId);
    };
    // 제출 때문에 끊지 않고 남긴 이동은 계속 지켜보아, 제출의 응답이 온 뒤의 차례가 끊게 한다(openings.clear).
    // 지켜볼 연결을 열지 못해도 이동은 한다
    const go = async <T>(
      tabId: string,
      session: Parameters<typeof cutStalled>[0],
      signal: AbortSignal,
      url: string,
      open: () => Promise<T>,
    ): Promise<T> => {
      const opening = await windows.openings
        .watch(tabId, url)
        .catch(() => undefined);
      let left = false;
      try {
        return await cutStalled(
          session,
          signal,
          () => (left = kept(tabId)),
          open,
          () => this.dialogs.stopped(tabId),
        );
      } finally {
        if (!left || !opening?.waiting) opening?.end();
      }
    };
    // 목록에 주소가 적히기를 짧게 기다려 실제 주소로 판정한다. 끝내 비어 있으면 빈 채로 돌려주어 빈 화면처럼 blocked_site 로 끝난다.
    // Control Plane 은 그 code 에서만 빈 화면인지 묻고 주소를 열라고 안내한다. 그사이 탭이 닫히면 화면이 바뀐 것이다
    const settledUrl = async (tab: { id: string; url: string }) => {
      const end = this.clock() + ADDRESS_MS;
      let url: string | undefined = tab.url;
      while (!url) {
        if (url === undefined) throw new ScreenFailure("page_changed");
        if (this.clock() >= end) break;
        await pause(ADDRESS_AGAIN_MS);
        signal.throwIfAborted();
        const pages = await windows.cdp.pages(signal);
        url = pages.find((each) => each.id === tab.id)?.url;
      }
      return url;
    };
    // 마감이나 닫지 않는 창이 오면 브라우저에 남은 일을 끊는다
    const ended = AbortSignal.any([signal, dialogs.signal]);
    // 창에 막힌 렌더러를 기다리지 않게, 창에 답하는 단계는 화면을 읽는 조작과 갈라 먼저 처리한다
    if (answer) {
      if (!id || id !== body.tabId) throw new ScreenFailure("page_changed");
      // 지금 탭을 막은 창은 다른 탭에 떠 있을 수 있다. 그 탭은 막힌 탭 판정이 안다
      const asking = [id, ...windows.blocked.askingTabs(id)].find(
        (each) => this.dialogs.current(each)?.id === answer.dialog,
      );
      const dialog = asking && this.dialogs.current(asking);
      if (!asking || !dialog || dialog.kind === "alert")
        throw new ScreenFailure("dialog_changed");
      // 사이트가 미리 넣은 값을 비서가 모른 채 보내지 않는다
      if (
        dialog.kind === "prompt" &&
        answer.accept &&
        answer.text === undefined
      )
        invalid();
      const busy = body.busyRootTabIds as Record<string, unknown>;
      if (typeof busy !== "object" || !busy) invalid();
      const login = new Set(strings(busy.login));
      for (const each of new Set([id, asking])) {
        if (
          strings(body.excludedTabIds).includes(each) ||
          windows.order
            .ancestors(each)
            .slice(0, 5)
            .some((tab) => login.has(tab))
        )
          throw new ScreenFailure("tab_in_use");
      }
      checkReadable(asking, dialog);
      const none = { tabId: id, done: 0, steps: [] };
      if (this.taken(body.actId as string))
        return { ...none, stopped: "taken" };
      signal.throwIfAborted();
      const result = await this.dialogs.agentAnswer(
        asking,
        dialog,
        answer.accept,
        answer.text,
      );
      if (result === "changed") throw new ScreenFailure("dialog_changed");
      if (result === "watched") throw new ScreenFailure("dialog_watched");
      const { kind, message } = described(dialog);
      return {
        ...none,
        answered: { kind, message, accept: answer.accept },
        ...(result === "answered" ? { done: 1 } : { stopped: "unknown" }),
      };
    }
    switch (op) {
      case "screen.tabs":
        return snapshot;
      case "screen.trim": {
        if (
          !Number.isSafeInteger(body.maxAttached) ||
          Number(body.maxAttached) < 0 ||
          typeof body.finishing !== "boolean"
        )
          invalid();
        const protectedIds = new Set(strings(body.guardedTabIds));
        const order = windows.order.order;
        const limit = body.finishing ? 1 : Number(body.maxAttached) + 1;
        const closable = order.filter(
          (each) =>
            each !== id &&
            !protectedIds.has(each) &&
            (body.finishing || each !== order[0]),
        );
        // 확인 창 때문에 남기는 탭은 따로 세어 보통 탭의 자리를 빼앗지 않게 한다
        const left = closable.filter((each) =>
          leftOpen(this.dialogs.current(each)),
        );
        let excess = left.length - MAX_LEFT;
        for (const candidate of left) {
          if (excess <= 0) break;
          if (
            crashesOnClose(this.dialogs.current(candidate)) ||
            // 사람이 원격 화면에서 답하려는 탭이다
            (id && candidate === windows.blocked.asking(id))
          )
            continue;
          if ((await windows.cdp.close(candidate, signal)) !== false) excess--;
        }
        let remaining = order.length - left.length;
        for (const candidate of closable) {
          if (remaining <= limit) break;
          if (left.includes(candidate)) continue;
          if ((await windows.cdp.close(candidate, signal)) !== false)
            remaining--;
        }
        return {};
      }
      case "screen.recover": {
        if (!isString(body.tabId)) invalid();
        if (
          windows.order.order.includes(body.tabId) &&
          // 창을 띄운 렌더러는 살아 있어 되살릴 것이 없다
          !this.dialogs.current(body.tabId) &&
          (await windows.connection.isCrashed(body.tabId, signal))
        ) {
          if (windows.order.order[0] === body.tabId)
            await windows.cdp.create(BLANK, signal);
          await windows.cdp.close(body.tabId, signal);
        }
        return {};
      }
      case "screen.windows": {
        // 임시 탭을 뺀 모든 창과 그 창을 연 창이다.
        const pages = await windows.cdp.pages(signal);
        const hidden = windows.hiddenPages(pages);
        return {
          tabs: pages
            .filter((tab) => !hidden.has(tab.id))
            .map((tab) => ({
              id: tab.id,
              url: tab.url,
              openerTabId: windows.order.parents.get(tab.id) ?? "",
            })),
        };
      }
      case "screen.close": {
        const tabIds = strings(body.tabIds);
        if (tabIds.length > MAX_CLOSE) invalid();
        const hashes = body.urlHashes as Record<string, unknown>;
        if (!hashes || typeof hashes !== "object" || Array.isArray(hashes))
          invalid();
        // 사용자가 목록을 본 뒤 이동했거나 로그인을 시작한 창은 남긴다. 마지막 창도 닫지 않는다.
        // Chromium 이 닫기를 수락한 직후에도 목록에 창이 잠시 남을 수 있다.
        const closed = new Set<string>();
        for (const id of new Set(tabIds)) {
          const pages = await windows.cdp.pages(signal);
          const hidden = windows.hiddenPages(pages);
          const visible = pages.filter(
            (tab) => !hidden.has(tab.id) && !closed.has(tab.id),
          );
          if (visible.length <= 1) break;
          const tab = visible.find((page) => page.id === id);
          if (
            !tab ||
            windows.isLogin(id) ||
            leftOpen(this.dialogs.current(id)) ||
            // 목록에는 가린 주소를 주었을 수 있다
            ![tab.url, filledValues.mask({ url: tab.url }).url].some(
              (url) =>
                hashes[id] === createHash("sha256").update(url).digest("hex"),
            )
          )
            continue;
          if ((await windows.cdp.close(id, signal)) !== false) closed.add(id);
        }
        return { closed: closed.size };
      }
      case "screen.blank": {
        // 지금 화면이 없으면 창을 만들지 않는다
        if (!page) return {};
        await watchDialogs(page.id);
        const selected = await dialogs.race(windows.session(page.id, signal));
        if (!selected) throw new ScreenFailure("page_changed");
        const detach = () => void selected.drop();
        ended.addEventListener("abort", detach, { once: true });
        try {
          signal.throwIfAborted();
          const result = await dialogs.race(
            selected.session.send("Page.navigate", { url: BLANK }),
          );
          if (result.errorText) throw new ScreenFailure("page_unreachable");
          return { tabId: page.id };
        } finally {
          ended.removeEventListener("abort", detach);
        }
      }
      case "screen.frame": {
        if (!isString(body.tabId)) invalid();
        const tabId = body.tabId;
        const siteRules = rules(body);
        const pages = await windows.cdp.pages(signal);
        const tab = pages.find((each) => each.id === tabId);
        if (!tab || windows.hiddenPages(pages).has(tabId))
          throw new ScreenFailure("page_changed");
        const tabUrl = await settledUrl(tab);
        allowSite(tabUrl, siteRules);
        await watchDialogs(tabId);
        const crashed = () => windows.crashed.has(tabId);
        if (crashed() || !windows.connection.known(tabId)) {
          windows.crashed.delete(tabId);
          if (
            (await dialogs.race(windows.connection.isCrashed(tabId, signal))) ||
            crashed()
          )
            throw new ScreenFailure("tab_crashed", { tabId });
        }
        const selected = await dialogs.race(windows.session(tabId, signal));
        if (!selected) throw new ScreenFailure("page_changed");
        const detach = () => {
          void selected.drop();
        };
        ended.addEventListener("abort", detach, { once: true });
        try {
          signal.throwIfAborted();
          // 사진과 같은 검사(photo-check.ts)를 거친다. 걸리면 secret_visible 로 찍지 않는다
          const result = await dialogs.race(
            readScreen(
              selected.page,
              selected.session,
              tabUrl,
              siteRules,
              { engine: selected.engine, frame: FRAME },
              signal,
            ),
          );
          return {
            tabId,
            mimeType: result.mimeType,
            imageBase64: result.imageBase64,
          };
        } catch (error) {
          if (signal.aborted) throw new DeadlineExceeded();
          if (crashed()) throw new ScreenFailure("tab_crashed", { tabId });
          if (error instanceof ScreenFailure) throw error;
          throw new ScreenFailure("page_changed");
        } finally {
          ended.removeEventListener("abort", detach);
        }
      }
      case "document.read": {
        if (!isString(body.url)) invalid();
        const url = checkedDocument(body.url, rules(body));
        const tab = await windows.temporary("document", signal);
        const close = () => windows.closeTemporary(tab.id);
        let closing: Promise<void> | undefined;
        const abort = () => {
          closing ??= close();
          void closing.catch(() => {});
        };
        signal.addEventListener("abort", abort, { once: true });
        try {
          signal.throwIfAborted();
          const selected = await windows.session(tab.id, signal);
          if (!selected) throw new ScreenFailure("page_changed");
          return await firstDocument(selected.session, url, signal);
        } finally {
          signal.removeEventListener("abort", abort);
          await (closing ?? close());
        }
      }
      case "screen.navigate": {
        if (lookup) body.url = body.ordersUrl;
        if (!isString(body.url)) invalid();
        // 요청받은 주소를 한 번 더 본다. 떠나는 화면의 주소는 보지 않는다
        allowSite(body.url, rules(body));
        if (caller === "tool" && !readableAddress(body.url))
          throw new ScreenFailure("blocked_site");
        // 주소로 가기는 창이 꼭 있어야 한다. 살아 있는 창이 없으면 빈 화면을 만든다
        const tab = page ?? (await windows.cdp.create(BLANK, signal));
        await watchDialogs(tab.id);
        if (
          page &&
          (await dialogs.race(windows.connection.isCrashed(tab.id, signal)))
        )
          throw new ScreenFailure("tab_crashed", { tabId: tab.id });
        const selected = await dialogs.race(windows.session(tab.id, signal));
        if (!selected) throw new ScreenFailure("page_changed");
        // 떠나는 문서의 번호다. 응답을 기다리는 화면은 답하지 않으므로 기다리지 않는다. 늦으면 뜬 창을 새 문서의 것으로 알리지 않을 뿐이다
        void selected.session
          .send("Page.getFrameTree")
          .then((tree) => {
            dialogs.leaving = tree.frameTree.frame.loaderId;
          })
          // 읽지 못해도 이동은 이어 간다. 떠나는 문서를 모르므로 뜬 창을 새 문서의 것으로 알리지 않는다
          .catch(() => {});
        // 가린 주소는 지금 화면과 같은 사이트로 갈 때만 원래 주소로 바꾼다
        const { url: real } = filledValues.restore({ url: body.url });
        if (!lookup && real !== body.url) {
          const { frame } = (
            await dialogs.race(selected.session.send("Page.getFrameTree"))
          ).frameTree;
          if (sameSite(real, frame.url, frame.domainAndRegistry)) {
            allowSite(real, rules(body));
            if (caller === "tool" && !readableAddress(real))
              throw new ScreenFailure("blocked_site");
            body.url = real;
          }
        }
        const destination = String(body.url);
        // 막힌 탭에서는 이동 감시를 켜고 끄는 명령도 답이 없다. 세션을 떼어 뒷정리가 줄을 막지 않게 한다
        const detach = () => void selected.drop();
        ended.addEventListener("abort", detach, { once: true });
        let redirected = false;
        // 이번에 연 주소의 요청이다. 앞 화면이 낸 양식의 요청과 섞지 않는다
        const own = { id: "", blocked: false };
        // 요청에는 # 뒤가 없다
        const asked = destination.startsWith("http")
          ? new URL(destination).href.split("#")[0]
          : destination;
        let guard: NavigationGuard | null = null;
        const watching =
          caller !== "tool"
            ? null
            : fetchGuard(
                selected.session,
                () => windows.closeOpened(tab.id),
                ({ url, body: post, top, requestId, redirectedRequestId }) => {
                  if (lookup && top && (redirectedRequestId || url !== asked))
                    return false;
                  if (top && redirectedRequestId) redirected = true;
                  if (top && !redirectedRequestId && url === asked)
                    own.id = requestId;
                  const mine =
                    top && (redirectedRequestId ?? requestId) === own.id;
                  // 넘어갈 때마다 요청 번호가 새로 붙는다
                  if (mine)
                    Object.assign(own, { id: requestId, blocked: true });
                  if (post !== undefined || !readableAddress(url)) return false;
                  allowSite(url, rules(body));
                  if (mine) own.blocked = false;
                  return true;
                },
              );
        try {
          signal.throwIfAborted();
          guard = watching && (await dialogs.race(watching));
          if (lookup) {
            await dialogs.race(
              checkSheet(selected.session, lookup, destination),
            );
            orderSheet(
              windows,
              await windows.snapshot(signal, true),
              lookup,
              lookup.sheetUrl,
            );
          }
          // 문서가 바뀐 때까지만 기다린다. 옮기기 전 Page.navigate 뒤에 본 것과 같은 때다
          await dialogs.race(
            navigateDocument(
              {
                goto: (url, options) =>
                  go(tab.id, selected.session, signal, url, () => {
                    begin();
                    return gotoThrough(
                      selected.page,
                      url,
                      options as Parameters<typeof gotoThrough>[2],
                      () => own.blocked,
                    );
                  }).catch((error: Error) => {
                    // 앞 화면의 제출 때문에 끊지 않고 남긴 이동은 뒤에 열릴 수 있다. 접속하지 못한 주소로 답하면 다시 열지 못하게 막힌다
                    if (
                      error.name === "TimeoutError" &&
                      !dialogs.left &&
                      this.dialogs.sending(tab.id)
                    )
                      throw new ScreenFailure("page_waiting", {
                        tabId: tab.id,
                      });
                    throw error;
                  }),
              },
              destination,
              Math.max(
                1,
                Math.min(STEP_TIMEOUT_MS, remaining() - STEP_MARGIN_MS),
              ),
              signal,
            ),
          );
        } catch (error) {
          if (
            error instanceof ScreenFailure &&
            error.code === "navigation_retryable"
          ) {
            const cut = (await guard?.stop())?.cut ?? 0;
            throw guardedNavigationFailure(cut, redirected, error);
          }
          throw error;
        } finally {
          ended.removeEventListener("abort", detach);
          if (guard) await guard.stop();
          else
            void watching?.then(
              (late) => late.stop(),
              () => {},
            );
        }
        if (lookup) {
          orderSheet(
            windows,
            await windows.snapshot(signal, true),
            lookup,
            destination,
          );
          const result = await dialogs.race(
            readScreen(
              selected.page,
              selected.session,
              destination,
              rules(body),
              null,
              signal,
            ),
          );
          orderSheet(
            windows,
            await windows.snapshot(signal, true),
            lookup,
            destination,
          );
          if (!("page" in result) || !result.page)
            throw new ScreenFailure("page_changed");
          Object.assign(
            result.page,
            filledValues.mask({ text: result.page.text }),
          );
          return {
            tabId: tab.id,
            openerTabIds: windows.order.ancestors(tab.id),
            ...result,
          };
        }
        return {
          tabId: tab.id,
          beforeUrl: tab.url,
          arrivedUrl: selected.page.url(),
        };
      }
      case "screen.read":
      case "screen.screenshot":
      case "screen.act": {
        const act = op === "screen.act" ? (parseAct(body) ?? invalid()) : null;
        const copies = act?.steps.flatMap((step) => step.files ?? []) ?? [];
        const uploads = uploadCopies.open(body.conversation, copies);
        // 조작이 어떻게 끝나든 사본을 두 번 쓰지 않는다. 넣은 파일은 화면이 따로 갖는다
        uploadCopies.drop(copies);
        if (!uploads) throw new ScreenFailure("page_changed");
        // 읽을 때 찾을 이름이다. 글자 그대로 비교에만 쓴다
        const find = op === "screen.read" ? body.find : undefined;
        if (
          find !== undefined &&
          (typeof find !== "string" || !find.trim() || find.length > 80)
        )
          invalid();
        // 앞 읽기가 준 다음 위치다. 그 자리부터 이어 준다
        const place = op === "screen.read" ? body.textFrom : undefined;
        if (place !== undefined && !isTextPlace(place)) invalid();
        // 앞 읽기의 번호다. 그 뒤로 새로 생긴 줄만 준다. 찾은 링크를 이미 준 것으로 표시하지 않게 찾기와 함께 받지 않는다
        const since = op === "screen.read" ? body.textSince : undefined;
        if (
          since !== undefined &&
          (!isReadId(since) || place !== undefined || find !== undefined)
        )
          invalid();
        // 조작은 Control Plane 이 읽은 창이 닫혔으면 다른 창에서 하지 않는다
        if (!page || !id)
          throw new ScreenFailure(act ? "page_changed" : "blocked_site");
        const ancestors = windows.order.ancestors(id);
        const busy = body.busyRootTabIds as Record<string, unknown>;
        if (typeof busy !== "object" || !busy) invalid();
        const login = new Set(strings(busy.login));
        if (
          strings(body.excludedTabIds).includes(id) ||
          ancestors.slice(0, 5).some((tab) => login.has(tab))
        )
          throw new ScreenFailure("tab_in_use");
        const siteRules = rules(body);
        // 다른 탭의 창에 막혀 이동을 끝내지 못한 탭과 갓 열린 탭은 주소가 비어 있다. 답하지 않으면 마감에 창을 알린다
        if (!page.url && !act) await watchDialogs(id, "answer");
        const pageUrl = await dialogs.race(settledUrl(page));
        allowSite(pageUrl, siteRules);
        if ((act || body.purchaseAssigned === true) && id !== body.tabId)
          throw new ScreenFailure("page_changed");
        await watchDialogs(id);
        const crashed = () => windows.crashed.has(id);
        // 이 연결이 붙인 뒤의 렌더러 종료는 연결의 사건이 알린다. 붙이기 전에 죽은 창과 사건이 온 창만 새 연결로 확인한다.
        // 죽은 창을 사람이 다시 불러와 살렸을 수 있어서 사건만으로 거절하지 않는다
        if (crashed() || !windows.connection.known(id)) {
          windows.crashed.delete(id);
          if (
            (await dialogs.race(windows.connection.isCrashed(id, signal))) ||
            crashed()
          )
            throw new ScreenFailure("tab_crashed", { tabId: id });
        }
        const selected = await dialogs.race(windows.session(id, signal));
        if (!selected) throw new ScreenFailure("page_changed");
        const { session } = selected;
        if (act) {
          // 렌더러가 답하지 않으면 읽기나 명령이 끝나지 않는다. 마감이 오면 세션을 떼고 기다리지 않고 끝내 다음 요청의 줄을 푼다
          const expired = Promise.withResolvers<never>();
          void expired.promise.catch(() => {});
          // 조작이 켠 장치다. 마감에 끝나도 새 창 감시가 남지 않게 끈다
          const guards: NavigationGuard[] = [];
          // 일반 쓰기의 누르기가 연 창이다. 첫 요청부터 검사하고 하나만 남긴다.
          // 응답에 번호를 넣지 않으므로 맡긴 구매의 허락이 이 창으로 옮겨 가지 않는다
          let opened: OpenedWindows | undefined;
          const actId = body.actId as string;
          /** 쓰기 누르기를 준비하기 시작한 뒤 누르는 탭이 연 창이다. */
          const born: string[] = [];
          const shut = async (child: string) => {
            if (!crashesOnClose(this.dialogs.current(child)))
              await windows.closeChild(child);
          };
          const shutAll = async (children: string[]) => {
            // 넘겨받은 사람이 연 창일 수 있어 닫지 않는다
            if (this.taken(actId)) return;
            await Promise.all(
              children.map((child) => shut(child).finally(windows.hide(child))),
            );
          };
          /** 감시가 받지 못한 창을 닫는다. 마감까지만 기다린다. */
          const shutStrays = async (watching: OpenedWindows) =>
            Promise.race([
              watching.strays(born).then(shutAll),
              expired.promise,
            ]);
          const abort = () => {
            for (const guard of guards) void guard.stop().catch(() => {});
            void selected.drop();
            expired.reject(new DeadlineExceeded());
          };
          signal.addEventListener("abort", abort, { once: true });
          // 듣는 쪽이 있으면 누르기가 연 파일 고르기 창이 화면에 뜨지 않는다. 떠 있으면 그 탭이 닫힐 때까지 조작을 받지 않는다
          const unopened = () => {};
          if (act) selected.page.on("filechooser", unopened);
          // 닫지 않는 창이 뜨면 한 데까지를 돌려줘야 해서 던지지 않고 화면을 다루는 손만 끊는다
          const detach = () => void selected.drop();
          dialogs.signal.addEventListener("abort", detach, { once: true });
          try {
            signal.throwIfAborted();
            let openedTabId: string | undefined;
            // 마지막으로 한 쓰기 누르기다. 누르지 못했으면 그동안 열린 창은 이 누르기가 연 것이 아니다
            let press: Press | undefined;
            let apart: ApartFrames | undefined;
            // 파일을 넣은 뒤 화면이 양식을 보냈거나 옮겨 갔는가. 이미 올라갔을 수 있어 비서에게 알린다
            let moved = false;
            const delegated = act?.steps.every(
              (step) => step.effect === "delegated",
            );
            const driver = untilExpired(
              playwrightDriver(
                selected.page,
                session,
                selected.engine,
                delegated === true && body.purchaseAssigned === true,
                remaining,
                ended,
                body.purchaseAssigned === true ? null : siteRules,
                act && body.frames === true
                  ? act.steps.map(
                      ({ target }) => frameRef(target.ref)?.number ?? 0,
                    )
                  : null,
              ),
              () => ended.aborted,
              begin,
            );
            const goto = driver.goto;
            driver.goto = (url, timeout) =>
              go(id, session, ended, url, () =>
                goto(url, timeout).catch((error: unknown) => {
                  // 파일을 받는 주소는 화면이 그대로 남고 받기가 시작된다. 이동 실패로 답하면 비서가 같은 파일을 다시 받는다
                  if (!/Download is starting/.test(String(error))) throw error;
                }),
              );
            // 앞 누르기에 답한 뒤에도 감시를 이어 가는 화면이다
            const kept = windows.kept(id);
            // 이번 조작의 판정이다. 답할 때 이번 조작이 남긴 화면을 가려낸다
            let own: Judge | undefined;
            if (act?.steps.some((step) => step.effect === "approved")) {
              // 승인받은 단추가 든 화면의 전송은 막지 않는다. 다른 화면은 이어서 본다
              const taking = (command: ElementCommand) => {
                kept.approve(driver.frameId?.(command));
              };
              const { click, command } = driver;
              driver.click = (target, timeout) => {
                taking(target);
                return click(target, timeout);
              };
              driver.command = (operation) => {
                if (operation.op === "select") taking(operation);
                return command(operation);
              };
            }
            if (
              act?.steps.some(
                (step) => step.effect && step.effect !== "approved",
              )
            ) {
              // runAct가 같은 문서의 결제 단추 하나를 확인한 뒤 click을 부를 때만 제출을 감시한다.
              const confirmation =
                act.steps.length === 1 &&
                act.steps[0].effect === "payment-confirm"
                  ? paymentNavigation(session, siteRules)
                  : null;
              const dismissing = act.steps.some(
                (step) => step.effect === "payment-dismiss",
              );
              let writing = false;
              // 파일을 넣으려고 누른 뒤 고르기 창이 열리기를 기다리는 동안이다. 제출 단추를 잘못 눌렀을 수 있어 아무것도 보내지 않는다
              let choosing = false;
              // 보낸 양식이다. 누르기가 끝난 뒤 본문째 넘어가는 리다이렉트도 누르는 동안과 같게 본다
              const written = new Set<string>();

              const judge: Judge = (
                { url, body, method, ...request },
                sending,
              ) => {
                allowSite(url, siteRules);
                if (method === "POST" || body !== undefined) {
                  if (
                    !(
                      sending || written.has(request.redirectedRequestId ?? "")
                    ) ||
                    method !== "POST" ||
                    !submittableAddress(url)
                  )
                    return false;
                  written.add(request.requestId);
                  return true;
                }
                // 결제 팝업을 거절하는 동안 결제 목적지로 이동하지 않는다.
                return (
                  method === "GET" &&
                  (dismissing ? submittableAddress(url) : readableAddress(url))
                );
              };

              own = judge;
              const click = driver.click;
              driver.click = async (command, timeout) => {
                const framed = frameRef(command.ref) !== null;
                try {
                  await frames.ready();
                } catch {
                  return "changed";
                }
                await frames.answers(ANSWER_MS);
                // 승인받은 결제와 맡긴 구매가 보내는 것은 앞 누르기의 판정으로 막지 않는다
                if (confirmation || delegated) frames.release();
                if (confirmation)
                  return confirmation.click(
                    command,
                    () => click(command, timeout),
                    driver.framed?.(command),
                    () => remaining() - STEP_MARGIN_MS,
                  );
                // 일반 쓰기의 누르기와 고르기에서만 양식 전송을 허용하고 목적지는 계속 검사한다.
                const before = writing;
                writing = command.effect === "write";
                const pressed = { ok: false };
                // 고르기 창을 여는 누르기는 파일을 넣는 쪽이 함께 기다린다
                const picking = choosing;
                // 고르기 창을 기다리는 동안 열린 창은 남기지 않는다
                press = writing
                  ? picking
                    ? { ok: false }
                    : pressed
                  : undefined;
                if (writing && framed && !picking)
                  kept.renew(driver.frameId?.(command));
                // 맡긴 구매의 주문 화면은 스스로 주문을 보낸다. 누른 뒤에 지켜보지 않는다
                const followed = delegated
                  ? undefined
                  : frames.follow(judge, writing && !picking, framed);
                const until = waiting();

                try {
                  const outcome = await (framed && !picking
                    ? withSelectionNavigation(
                        session,
                        signal,
                        () => click(command, timeout),
                        { apart: frames, until },
                      )
                    : click(command, timeout));
                  pressed.ok = outcome === "ok";
                  if (pressed.ok && followed && !picking)
                    await framesSettled(followed, until());
                  // 창이 열렸는지 알고 다음 단계로 간다
                  await opened?.sync();
                  return outcome;
                } finally {
                  writing = before;
                }
              };
              const upload = driver.upload;
              driver.upload = async (command, files, choose, timeout) => {
                const framed = frameRef(command.ref) !== null;
                try {
                  await frames.ready();
                } catch {
                  return "changed";
                }
                await frames.answers(ANSWER_MS);
                const { frameTree } = await session.send("Page.getFrameTree");
                // 파일을 넣자마자 양식을 보내는 화면이 있다. 넣은 뒤의 전송은 고르기와 같게 본다
                const inserted: Press = { ok: false };
                press = inserted;
                writing = true;
                if (framed) kept.renew(driver.frameId?.(command));
                let followed = frames.follow(judge, true, framed);
                const until = waiting();
                let release = async () => {};
                const chosen = () => {
                  choosing = false;
                  followed = frames.follow(judge, true, framed);
                  press = inserted;
                  void release();
                };
                try {
                  const outcome = await withSelectionNavigation(
                    session,
                    signal,
                    () =>
                      upload(
                        command,
                        files,
                        async () => {
                          choosing = true;
                          release = await guard.hold(() => choosing);
                          selected.page.once("filechooser", chosen);
                          return choose();
                        },
                        timeout,
                      ),
                    framed ? { apart: frames, until } : undefined,
                    ({ reason, frameId }) => {
                      if (choosing) return false;
                      if (
                        reason.startsWith("formSubmission") ||
                        frameId === frameTree.frame.id
                      )
                        moved = true;
                      return true;
                    },
                  );
                  inserted.ok = outcome === "ok";
                  if (inserted.ok) await framesSettled(followed, until());
                  await opened?.sync();
                  return outcome;
                } finally {
                  selected.page.off("filechooser", chosen);
                  await release();
                  choosing = writing = false;
                }
              };
              // 처음 부른 때부터 센다. 한 누르기의 기다림이 차례로 더해지지 않게 모두 이 때까지만 기다린다
              const waiting = () => {
                let until: number | undefined;
                return () =>
                  (until ??=
                    performance.now() +
                    Math.min(AFTER_MS, remaining() - STEP_MARGIN_MS));
              };
              // 누르기가 띄우거나 옮긴 끼워진 화면은 다 뜬 뒤에도 스스로 다시 옮겨 갈 수 있다. 잠잠해질 때까지 상한 안에서 판정을 켜 둔다
              const framesSettled = async (
                followed: FollowedFrames,
                until: number,
              ) => {
                await frames.answers(
                  Math.min(TOLD_MS, until - performance.now()),
                );
                followed.close();
                while (
                  !signal.aborted &&
                  !dialogs.left &&
                  performance.now() < until &&
                  followed.moving
                )
                  await pause(10);
              };
              const command = driver.command;
              driver.command = async (operation) => {
                press = undefined;
                if (operation.op !== "select" || operation.effect !== "write")
                  return command(operation);
                const framed = frameRef(operation.ref) !== null;
                try {
                  await frames.ready();
                } catch {
                  return { ok: false };
                }
                await frames.answers(ANSWER_MS);
                writing = true;
                if (framed) kept.renew(driver.frameId?.(operation));
                const followed = frames.follow(judge, true, framed);
                const until = waiting();
                try {
                  const chosen = await withSelectionNavigation(
                    session,
                    signal,
                    () => command(operation),
                    framed ? { apart: frames, until } : undefined,
                  );
                  await framesSettled(followed, until());
                  return chosen;
                } finally {
                  writing = false;
                }
              };
              const writes = act.steps.some((step) => step.effect === "write");
              const frames = (apart = await windows.apartFrames(id));
              signal.throwIfAborted();
              const guard = await fetchGuard(
                session,
                () =>
                  windows.closeOpened(id, (child) => {
                    if (signal.aborted) return false;
                    if (delegated) {
                      if (openedTabId) return false;
                      openedTabId = child;
                      return true;
                    }
                    // 쓰기 누르기가 연 창은 opened 가 남기거나 닫는다. 멈춘 채로 닫으면 그 창을 연 탭이 누르기가 끝날 때까지 멈춘다
                    if (writes) born.push(child);
                    return writes;
                  }),
                confirmation?.allowed ??
                  ((request) => {
                    if (choosing && (request.top || request.method !== "GET"))
                      return false;
                    if (!delegated) return judge(request, writing);
                    allowSite(request.url, siteRules);
                    return ["GET", "POST"].includes(request.method);
                  }),
              );
              guards.push(guard);
              signal.throwIfAborted();
              // 세션이 따로인 화면이 보내는 문서 요청은 창의 세션에 오지 않는다. 사이트와 상관없이 모두 같은 판정을 켠다. 누르는 동안 새로
              // 뜨는 화면도 켠 뒤에 돈다. 켜지 못하면 누르지 않는다
              try {
                await guard.cover(frames);
              } catch {
                signal.throwIfAborted();
                throw new ScreenFailure("page_changed");
              }
              signal.throwIfAborted();
              if (writes)
                try {
                  opened = await windows.watchOpened(id, () => press, signal);
                  await shutStrays(opened);
                } catch (error) {
                  // 켜지 못했으면 그동안 열린 창은 모두 검사 없이 풀렸다. 답을 늦추지 않고 뒤에서 닫는다
                  if (!opened) void shutAll(born);
                  throw error;
                }
              signal.throwIfAborted();
            }
            const running: Promise<object> = runAct(
              guardedDriver(driver, dialogs),
              act,
              siteRules,
              () => this.taken(actId),
              remaining,
              // 새 창이 앞에 왔다. 남은 단계는 가려진 탭에서 하지 않고 화면을 다시 읽게 한다
              () => openedTabId !== undefined || opened?.any === true,
              uploads,
            );
            void running.catch(() => {});
            const result = await Promise.race([running, expired.promise]);
            // 감시를 끌 때 사건을 놓친 창도 다시 대조한다. 모델이 탭 번호를 고를 수 없다.
            if (delegated || opened)
              await Promise.all(guards.map((guard) => guard.stop()));
            // 끝나지 않은 화면은 답한 뒤에도 이어서 본다. 사람이 넘겨받았으면 그만둔다
            if (this.taken(actId)) apart?.release();
            else apart?.keep();
            const loading = own !== undefined && kept.left(own);
            // 창이 열렸다는 사건이 감시를 켠 뒤에 늦게 왔을 수 있다
            if (opened) await shutStrays(opened);
            if (openedTabId && !dialogs.left) {
              // 새 창은 열리자마자 빈 문서일 수 있다. 후속 읽기가 최초 이동보다 앞서지 않게 한다.
              const child = await windows.session(openedTabId, signal);
              await child?.page
                .waitForURL((url) => /^https?:$/.test(url.protocol), {
                  waitUntil: "domcontentloaded",
                  timeout: Math.min(
                    3000,
                    Math.max(1, remaining() - STEP_MARGIN_MS),
                  ),
                })
                .catch(() => {});
              signal.throwIfAborted();
            }
            let stopped: string | undefined;
            if (opened) {
              const taken = () => this.taken(actId);
              const kept = await opened.settle({
                allowed: (url) => siteAllowed(url, siteRules),
                stopped: () => signal.aborted || !!dialogs.left || taken(),
                taken,
                remaining: () => remaining() - STEP_MARGIN_MS,
              });
              signal.throwIfAborted();
              // 연 창을 남기지 못했으면 누르기만 됐다고 답하지 않는다. 비서가 멈추고 화면을 다시 읽는다
              if (!kept && opened.any) stopped = taken() ? "taken" : "changed";
            }
            return {
              tabId: id,
              ...(stopped ? { stopped } : {}),
              ...result,
              ...(openedTabId ? { openedTabId } : {}),
              ...(loading ? { loading } : {}),
              ...(moved ? { moved } : {}),
            };
          } catch (error) {
            if (signal.aborted) throw new DeadlineExceeded();
            throw error;
          } finally {
            signal.removeEventListener("abort", abort);
            dialogs.signal.removeEventListener("abort", detach);
            if (act) selected.page.off("filechooser", unopened);
            if (act) await Promise.all(guards.map((guard) => guard.stop()));
            // 창이 떠 있는 탭을 닫으면 Chromium 이 통째로 죽는 경우가 있다. 그 탭은 일이 끝날 때의 정리가 맡는다
            await opened?.close({
              shut,
              hide: (child) => windows.hide(child),
              remaining: () => remaining() - STEP_MARGIN_MS,
            });
          }
        }
        const detach = () => {
          void selected.drop();
        };
        ended.addEventListener("abort", detach, { once: true });
        try {
          signal.throwIfAborted();
          const result = await dialogs.race(
            readScreen(
              selected.page,
              session,
              pageUrl,
              siteRules,
              op === "screen.screenshot" ? { engine: selected.engine } : null,
              signal,
              op === "screen.read" && body.purchaseAssigned === true,
              find as string | undefined,
              op === "screen.read" ? MAX_WHOLE_TEXT : undefined,
              op === "screen.read" && body.frames === true,
            ),
          );
          if ("page" in result) {
            // 나눈 자리에 넣은 값이 걸리지 않게 나누기 전에 가린다
            const read = result.page as unknown as TextPage;
            Object.assign(read, filledValues.mask({ text: read.text }));
            if (isReadId(since)) this.texts.since(id, read, since);
            else this.texts.split(id, read, place as string | undefined);
          }
          return { tabId: id, openerTabIds: ancestors, ...result };
        } catch (error) {
          if (signal.aborted) throw new DeadlineExceeded();
          if (crashed()) throw new ScreenFailure("tab_crashed", { tabId: id });
          if (error instanceof ScreenFailure) throw error;
          throw new ScreenFailure("page_changed");
        } finally {
          ended.removeEventListener("abort", detach);
        }
      }
      default:
        return invalid();
    }
  }
}
