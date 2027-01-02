// 비서가 조작하는 동안 그 창의 문서 요청을 멈춰 세워 정한 규칙에 맞는 이동만 보내고, 그 창이 새로 연 창을 닫는 장치다.

import type { CDPSession } from "playwright-core";
import { guardSession } from "../server/connection.ts";
import type { ApartFrames } from "./apart-frames.ts";
import type { KeptFrames } from "./followed-frames.ts";

/** 장치가 판정을 청하는 문서 요청이다. top 은 최상위 문서의 이동인가다. body 는 양식 제출의 본문이다. */
export interface DocumentRequest {
  url: string;
  top: boolean;
  body?: string;
}

/** 켜 둔 장치다. */
export interface NavigationGuard {
  /** 지금 시작해 있는 최상위 이동이 끝났는가. 리다이렉트 사이에는 거짓이다. */
  idle(): boolean;
  /**
   * 세션이 따로인 끼워진 화면의 문서 요청도 같은 판정으로 본다. 켜 둔 동안 새로 뜨는 화면도 본다. 지금 있는 화면에 켜지 못하면 던진다.
   * 끄면 함께 꺼지고, 그 화면이 답하기를 기다리지 않는다. 끊은 수에는 넣지 않는다. 누르기가 띄운 화면이 끝나지 않았으면(KeptFrames)
   * 그 화면의 요청은 끝날 때까지 계속 보고, 그동안 다른 화면이 결제 주소로 보내는 전송도 막는다.
   */
  cover(frames: ApartFrames): Promise<void>;
  /**
   * 돌려준 함수를 부르거나 장치를 끌 때까지, held 가 참이면 값을 바꾸는 요청을 종류와 상관없이 끊는다. 화면의 코드가 보내는
   * 요청도 본다. cover 로 더한 화면에도 걸고, 그동안 새로 뜨는 화면도 본다.
   */
  hold(held: () => boolean): Promise<() => Promise<void>>;
  /** 끈다. 여러 번 불러도 같다. */
  stop(): Promise<{ cut: number; closed: number }>;
  /**
   * 끈 뒤에도 이 규칙으로 문서 요청을 계속 본다. 그 뒤에 켠 다른 장치가 켜져 있는 동안에는 matches 가 참인 요청만 이 규칙이 맡고
   * 나머지는 그 장치가 맡는다. 그 장치가 끊은 요청은 cut 으로 알린다. 창마다 마지막에 부른 하나만 남는다.
   */
  retain(holder: Holder): void;
  /** retain 을 끝낸다. 여러 번 불러도 같다. */
  release(): void;
}

/** 끈 뒤에도 규칙을 남긴 쪽이다. */
export interface Holder {
  matches(request: NavigationRequest): boolean;
  cut(request: NavigationRequest): void;
}

/** 그 창이 새로 여는 창을 닫는 감시를 켠다. 끄면 닫은 수를 준다. 실제는 BrowserWindows.closeOpened 다. */
export type WatchOpened = () => Promise<() => Promise<number>>;

export interface NavigationRequest extends DocumentRequest {
  requestId: string;
  redirectedRequestId?: string;
  method: string;
  /** 이동하는 프레임의 번호다. */
  frameId?: string;
}

/** 서버의 값을 바꾸지 않는 요청이다. */
const SAFE = ["GET", "HEAD", "OPTIONS"];
const REDIRECTS = [301, 302, 303, 307, 308];
/**
 * 리다이렉트 응답을 보내라는 명령에 Chromium 이 답한 뒤 다음 주소의 요청을 기다리는 상한이다. 요청은 바로 온다.
 * 그 사이 이동이 취소되면 오지 않는다. 명령을 보낸 때부터 세면 Chromium 이 잠시 멈춘 동안 기다림이 먼저 끝난다.
 */
const TURN_MS = 5000;
/**
 * 장치를 끄는 명령에 Chromium 이 답한 뒤 끄기 전에 시작한 요청이 마저 멈추기를 기다리는 시간이다.
 * 답이 온 때를 경계로 삼지 못한다. 프레임을 쉬지 않고 여는 화면에서 답보다 264ms 늦게 온 요청이 있었다(2026-12-25 실측).
 */
const LATE_MS = 1000;

interface PausedDocument {
  requestId: string;
  frameId: string;
  /** 없으면 문서로 보고 판정한다. */
  resourceType?: string;
  request: { url: string; method: string; postData?: string };
  responseStatusCode?: number;
  responseErrorReason?: string;
  responseHeaders?: { name: string; value: string }[];
  redirectedRequestId?: string;
}

/**
 * 이 응답 뒤에 다음 문서 요청이 오는가. Location 이 없거나 비었으면 이동이 거기서 끝나고, 카드사 앱을 여는 주소는
 * 문서를 요청하지 않는다. 읽지 못하는 주소는 놓치지 않게 온다고 본다.
 */
function followed(event: PausedDocument): boolean {
  if (!REDIRECTS.includes(event.responseStatusCode ?? 0)) return false;
  const location = event.responseHeaders?.find(
    ({ name }) => name.toLowerCase() === "location",
  )?.value;
  if (!location?.trim()) return false;
  try {
    return /^https?:$/.test(new URL(location, event.request.url).protocol);
  } catch {
    return true;
  }
}

/** 장치 하나의 규칙과 셈이다. */
interface Rule {
  top: string;
  allowed: (request: NavigationRequest) => boolean;
  /** 참이면 문서가 아닌 요청도 값을 바꾸는 것은 끊는다. */
  held?: () => boolean;
  cut: number;
  /** 보낸 최상위 요청이다. 응답이 리다이렉트가 아니거나 실패하면 지운다. */
  flying: Set<string>;
  /** 누르기의 장치인가. 끈 뒤에 남은 화면이 있으면 다른 화면이 스스로 보내는 일반 전송은 막지 않는다. */
  covers?: boolean;
}

/** 세션마다 하나다. 장치를 끈 뒤에도 남아 멈춘 요청에 답한다. 답하지 않으면 그 화면은 끝내 열리지 않는다. */
interface Watch {
  /** 마지막에 켠 장치다. */
  rule: Rule;
  on: boolean;
  /** 끈 뒤에도 남은 규칙이다. */
  held?: { rule: Rule; holder: Holder };
  /** 끄기 전에 시작한 요청이 모두 왔는가. 그 뒤에 처음 보는 요청은 사람이나 화면이 새로 시작한 것이다. */
  settled: boolean;
  /** 끈 뒤에도 리다이렉트를 기다리거나 끝나지 않은 화면을 보느라 멈춰 세운 적이 있는가. 없으면 끈 뒤에 멈춘 요청은 모두 끄기 전에 시작한 것이다. */
  again: boolean;
  /** 보낸 요청과 그것을 보낸 장치다. 응답이 늦어 다음 장치가 켜져도 리다이렉트는 보낸 장치의 규칙으로 본다. */
  sent: Map<string, Rule>;
  /** 리다이렉트 응답을 받아 다음 주소의 요청이 멈추기를 기다리는 요청이다. */
  turning: Set<string>;
  /** 장치를 끈 뒤에도 판정을 이어 갈 화면과 그 규칙이다. 다른 화면은 끈 직후(late)와 그 뒤(elsewhere)의 규칙으로 본다. */
  kept?: { frames: KeptFrames; rule: Rule; late: Rule; elsewhere: Rule };
}
const watches = new WeakMap<CDPSession, Watch>();

/** 문서 요청을 멈춰 세울 주소를 정한다. */
const pauseDocuments = (session: CDPSession, urlPattern: string) =>
  session.send("Fetch.enable", {
    patterns: (["Request", "Response"] as const).map((requestStage) => ({
      urlPattern,
      resourceType: "Document" as const,
      requestStage,
    })),
  });

/**
 * 새 요청을 더는 멈춰 세우지 않는다. Fetch.disable 을 쓰지 않는다.
 * Chromium 은 막 시작해 아직 멈췄다고 알리지 않은 요청을 Fetch.disable 때 잃어버린다. 그 끼운 화면은 요청도 나가지 않고
 * 끝내 열리지 않는다(2026-12-25 실측). 어느 주소에도 맞지 않는 형식으로 바꾸면 그 요청이 그대로 나간다.
 */
const pauseNothing = (session: CDPSession) =>
  pauseDocuments(session, "fos-none:").catch(() => {});

/** 끈 장치가 아직 요청을 멈춰 세워야 하는가. */
const needed = ({ turning, kept, held }: Watch): boolean =>
  held !== undefined || turning.size > 0 || kept?.frames.active === true;

/** 끝나지 않은 화면이 없어졌다. 꺼진 장치면 요청을 더 멈춰 세우지 않는다. */
function rest(session: CDPSession): void {
  const watch = watches.get(session);
  if (watch && !watch.on && !needed(watch)) void pauseNothing(session);
}

/** 지금부터 처음 보는 요청은 다음 조작이나 사람이 시작한 것으로 본다. */
function settle(session: CDPSession): void {
  const watch = watches.get(session);
  if (watch && !watch.on) watch.settled = true;
}

/** 멈춘 요청 하나에 답한다. 규칙이 던지면 끊는다. */
function answerPaused(
  session: CDPSession,
  watch: Watch,
  event: PausedDocument,
): void {
  const { sent, turning } = watch;
  const { requestId, redirectedRequestId: from } = event;
  const turned = (id: string) => {
    if (turning.delete(id) && !watch.on && !needed(watch))
      void pauseNothing(session);
  };
  const answer = (allowed: boolean): Promise<unknown> =>
    (allowed
      ? session.send("Fetch.continueRequest", { requestId })
      : session.send("Fetch.failRequest", {
          requestId,
          errorReason: "Aborted",
        })
    ).catch(() => {});
  if ((event.resourceType ?? "Document") !== "Document")
    return void answer(
      !watch.rule.held?.() || SAFE.includes(event.request.method),
    );
  if (
    event.responseStatusCode !== undefined ||
    event.responseErrorReason !== undefined
  ) {
    if (!followed(event)) {
      sent.get(requestId)?.flying.delete(requestId);
      sent.delete(requestId);
    } else if (sent.has(requestId)) {
      // Chromium 은 다음 주소를 멈출지를 그때의 형식으로 다시 정한다. 장치를 껐으면 그 요청이 멈출 때까지만 다시 멈춰 세운다
      if (!watch.on && !turning.size) {
        watch.again = true;
        void pauseDocuments(session, "*").catch(() => {});
      }
      turning.add(requestId);
      // 명령이 실패하거나 탭이 닫혀도 answer 는 끝난다. 그때도 기다림을 그만둔다
      void answer(true).then(() =>
        setTimeout(() => turned(requestId), TURN_MS).unref(),
      );
      return;
    }
    return void answer(true);
  }
  const before = from === undefined ? undefined : sent.get(from);
  let kept: Rule | undefined;
  if (!watch.on && watch.kept?.frames.active) {
    const { frames, rule, late, elsewhere } = watch.kept;
    if (frames.holds(event.frameId)) kept = rule;
    else if (watch.settled) kept = elsewhere;
    else if (watch.rule.covers) kept = late;
  }
  const { held } = watch;
  // 끈 뒤에도 멈춰 세운 동안 함께 멈춘 다른 요청이다. 사람이 연 화면일 수 있어 그대로 보낸다
  if (!before && !kept && !held && watch.again && watch.settled)
    return void answer(true);
  const request: NavigationRequest = {
    requestId,
    redirectedRequestId: from,
    method: event.request.method,
    url: event.request.url,
    frameId: event.frameId,
    top: event.frameId === (before ?? watch.rule).top,
    body: event.request.postData,
  };
  const rule =
    before ??
    (held &&
    ((!watch.on && !kept && watch.settled) || held.holder.matches(request))
      ? held.rule
      : (kept ?? watch.rule));
  if (from !== undefined) {
    rule.flying.delete(from);
    sent.delete(from);
    turned(from);
  }
  let allowed = false;
  try {
    allowed = rule.allowed(request);
  } catch {
    // 규칙이 던지면 끊는다
  }
  if (allowed) {
    sent.set(requestId, rule);
    if (request.top) rule.flying.add(requestId);
  } else {
    rule.cut++;
    if (held && !before && rule !== held.rule) held.holder.cut(request);
  }
  void answer(allowed);
}

/**
 * CDP 로 켜는 장치다. Fetch 로 그 창의 문서 요청을 요청 단계와 응답 단계에서 멈춰 세운다. 리다이렉트는 단계마다 새 요청으로
 * 멈추므로 중간에 승인 주소로 꺾여도 끊는다. 판정이 던지면 끊는다. 다른 프로세스에서 도는 끼워진 화면은 cover 로 더해야
 * 본다.
 * 켜 둔 동안 보낸 이동은 끈 뒤에 응답이 와도 끝날 때까지 리다이렉트를 같은 판정으로 본다.
 *
 * @param top 맨 위 프레임의 번호다. 아직 멈춰 있는 새 창은 렌더러에 물을 수 없어 부른 쪽이 준다
 */
export async function fetchGuard(
  session: CDPSession,
  opened: WatchOpened,
  allowed: (request: NavigationRequest) => boolean,
  top?: string,
): Promise<NavigationGuard> {
  top ??= (await session.send("Page.getFrameTree")).frameTree.frame.id;
  const rule: Rule = { top, allowed, cut: 0, flying: new Set() };
  // 멈춘 요청은 감시 세션이 다룬다. 창의 문서는 동작의 세션으로 물어, 답이 없을 때 마감이 끊게 한다
  const fetching = guardSession(session);
  let watching = watches.get(fetching);
  if (watching)
    Object.assign(watching, { rule, on: true, settled: false, again: false });
  else {
    const made: Watch = {
      rule,
      on: true,
      settled: false,
      again: false,
      sent: new Map(),
      turning: new Set(),
    };
    fetching.on("Fetch.requestPaused", (event) =>
      answerPaused(fetching, made, event),
    );
    watches.set(fetching, (watching = made));
  }
  const watch = watching;
  const off = async () => {
    // 늦게 끝난 앞 장치가 지금 켜져 있는 장치를 끄지 않는다
    if (watch.rule !== rule) return;
    watch.on = false;
    watch.again = needed(watch);
    // 기다리는 리다이렉트나 끝나지 않은 화면이 있으면 형식을 그대로 두되, Chromium 이 답하는지는 같은 명령으로 본다
    await (watch.again
      ? pauseDocuments(fetching, "*").catch(() => {})
      : pauseNothing(fetching));
    setTimeout(() => {
      if (watch.rule === rule) watch.settled = true;
    }, LATE_MS).unref();
  };
  let unwatch: () => Promise<number>;
  try {
    await pauseDocuments(fetching, "*");
    unwatch = await opened();
  } catch (error) {
    await off();
    throw error;
  }
  let stopped: Promise<{ cut: number; closed: number }> | undefined;
  const covered: { inner: NavigationGuard; own: CDPSession }[] = [];
  let apart: ApartFrames | undefined;
  /** 값을 바꾸는 요청을 끊는 동안 뜬 화면에도 같은 것을 건다. */
  let holding:
    | ((inner: NavigationGuard, own: CDPSession) => Promise<void>)
    | undefined;
  let uncover = () => {};
  let finish = () => {};
  return {
    idle: () => rule.flying.size === 0,
    cover: async (frames) => {
      if (stopped) return;
      apart = frames;
      const none = async () => async () => 0;
      const { kept } = frames;
      const judged = (allowed: Rule["allowed"]): Rule => ({
        ...rule,
        allowed,
        flying: new Set<string>(),
      });
      const keeping = {
        frames: kept,
        rule: judged((request) => kept.allows(request)),
        late: judged((request) => kept.elsewhere(request, true)),
        elsewhere: judged((request) => kept.elsewhere(request, false)),
      };
      rule.covers = true;
      watch.kept = keeping;
      const cover = async (own: CDPSession) => {
        const inner = await fetchGuard(own, none, allowed, rule.top);
        const inside = watches.get(own)!;
        inside.kept = keeping;
        inside.rule.covers = true;
        if (!stopped) {
          covered.push({ inner, own });
          return holding?.(inner, own);
        }
        // 끈 뒤에 뜬 화면이다. 이어서 보는 화면의 요청만 본다
        await inner.stop().catch(() => {});
        settle(own);
      };
      const all = () => [fetching, ...frames.sessions];
      kept.renewed = () => all().forEach(settle);
      kept.ended = () => {
        if (!stopped) return;
        all().forEach(rest);
        frames.rest(cover);
      };
      uncover = () => {
        if (!kept.active) frames.rest(cover);
      };
      finish = () => frames.keep();
      await frames.watch(cover, rule.top);
    },
    hold: async (held) => {
      rule.held = held;
      await fetching.send("Fetch.enable", {
        patterns: [
          { urlPattern: "*", requestStage: "Request" },
          {
            urlPattern: "*",
            resourceType: "Document",
            requestStage: "Response",
          },
        ],
      });
      const freed: (() => Promise<void>)[] = [];
      holding = async (inner, own) => {
        try {
          freed.push(await inner.hold(held));
        } catch (error) {
          // 그 사이 사라진 화면이면 볼 것이 없다
          if (apart?.sessions.includes(own)) throw error;
        }
        if (rule.held !== held) await free();
      };
      const free = async () => {
        await Promise.all(freed.splice(0).map((each) => each()));
      };
      await Promise.all(covered.map(({ inner, own }) => holding!(inner, own)));
      return async () => {
        if (!rule.held) return;
        rule.held = holding = undefined;
        await free();
        // 장치를 껐으면 끄면서 이미 형식을 바꿨다
        if (watch.rule === rule && watch.on)
          await pauseDocuments(fetching, "*").catch(() => {});
      };
    },
    stop: () =>
      (stopped ??= (async () => {
        finish();
        const closed = await unwatch().catch(() => 0);
        await off();
        uncover();
        for (const { inner } of covered) void inner.stop().catch(() => {});
        return { cut: rule.cut, closed };
      })()),
    retain: (holder) => {
      watch.held = { rule, holder };
    },
    release: () => {
      if (watch.held?.rule !== rule) return;
      watch.held = undefined;
      if (watch.on) return;
      // 이미 멈춘 요청은 남은 규칙이 없으니 그대로 보낸다
      watch.again = true;
      rest(fetching);
    },
  };
}
