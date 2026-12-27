// 간편인증 여는 항목 한 번 누르기(screen.entry)다. 로그인 방식을 고르는 화면에서 Control Plane 이 확인한 항목 하나를 대신 누른다.
//
// 로그인 화면에서 서버가 누르는 유일한 길이라 조작(screen.act)보다 좁게 받는다. 확인 때의 문서와 요소가 그대로일 때만,
// 다시 읽은 요소가 결제나 비밀 칸, 글자 칸이 아니고 목적지가 같은 사이트일 때만 누른다. 누르는 동안에는 그 창의 문서 요청을
// 멈춰 세워 승인 주소와 다른 사이트로 가는 이동을 끊고, 그 창이 새로 연 창을 닫는다. 이 장치를 켜지 못하면 누르지 않는다.
// 계약과 남는 위험은 docs/features/connectors/chat-service-connection/design.md 의 "PR8c 여는 항목 대신 누르기" 가 갖는다.

import type { CDPSession } from "playwright-core";
import {
  type ActDriver,
  type ElementCommand,
  STEP_MARGIN_MS,
  STEP_TIMEOUT_MS,
} from "../act/acts.ts";
import { guardSession } from "../server/connection.ts";
import {
  allowSite,
  ScreenFailure,
  siteHost,
  type SiteRules,
} from "../server/sites.ts";
import {
  parseTarget,
  screenRows,
  type ScreenRow,
  type Target,
  targetRow,
  type TargetRow,
  unchanged,
} from "../act/targets.ts";

/** 누른 뒤 이동이나 새 창이 시작되기를 기다리는 시간이다. 이보다 늦게 시작한 이동은 보지 못한다. */
export const ENTRY_SETTLE_MS = 1000;
/** 시작한 최상위 이동이 리다이렉트를 끝낼 때까지 더 지키는 시간의 상한이다. */
export const ENTRY_CHAIN_MS = 5000;

const SITE = /^[a-z0-9-]+(?:\.[a-z0-9-]+)+$/;
const TYPING = ["select", "textarea", "editor"];

export interface EntryRequest {
  documentUrl: string;
  document: string;
  target: Target;
  /** 지금 화면의 사이트(등록 도메인)다. Control Plane 이 공개 접미사 목록으로 정해 보낸다. */
  site: string;
}

/**
 * 누르지 않았거나 끝까지 지키지 못한 까닭이다. refused 는 다시 읽은 요소나 목적지가 여는 항목의 경계 밖이고, unguarded 는
 * 이동과 새 창을 끊는 장치를 켜지 못한 것이다.
 */
export type EntryStopped =
  | "changed"
  | "refused"
  | "unguarded"
  | "taken"
  | "failed";

export interface EntryResult {
  clicked: boolean;
  stopped?: EntryStopped;
  /** 끊은 이동의 수다. */
  cut: number;
  /** 닫은 새 창의 수다. */
  closed: number;
  beforeUrl: string;
  document: string;
  target: TargetRow;
}

/** 장치가 판정을 청하는 문서 요청이다. top 은 최상위 문서의 이동인가다. body 는 양식 제출의 본문이다. */
export interface DocumentRequest {
  url: string;
  top: boolean;
  body?: string;
}

/** 켜 둔 장치다. */
export interface EntryGuard {
  /** 지금 시작해 있는 최상위 이동이 끝났는가. 리다이렉트 사이에는 거짓이다. */
  idle(): boolean;
  /** 끈다. 여러 번 불러도 같다. */
  stop(): Promise<{ cut: number; closed: number }>;
}

/** 장치를 켠다. 켜지 못하면 던진다. */
export type StartGuard = (
  allowed: (request: DocumentRequest) => boolean,
) => Promise<EntryGuard>;

const isString = (value: unknown): value is string => typeof value === "string";

/** 요청 본문의 여는 항목 부분을 확인한다. 모양이 맞지 않으면 null 이다. */
export function parseEntry(body: Record<string, unknown>): EntryRequest | null {
  const target = parseTarget(body.target);
  if (
    !isString(body.documentUrl) ||
    !isString(body.document) ||
    !target ||
    !isString(body.site) ||
    !SITE.test(body.site)
  )
    return null;
  return {
    documentUrl: body.documentUrl,
    document: body.document,
    target,
    site: body.site,
  };
}

/** `+` 를 빈칸으로, 올바른 `%XX` 를 그 바이트로 바꾼다. 깨진 `%` 는 그대로 둔다. */
function decode(text: string): string {
  const raw = Buffer.from(text, "utf8");
  const out: number[] = [];
  const hex = (byte: number | undefined) =>
    byte === undefined ? NaN : parseInt(String.fromCharCode(byte), 16);
  for (let i = 0; i < raw.length; i++) {
    const high = hex(raw[i + 1]);
    const low = hex(raw[i + 2]);
    if (raw[i] === 0x2b) out.push(0x20);
    else if (raw[i] === 0x25 && !Number.isNaN(high) && !Number.isNaN(low)) {
      out.push(high * 16 + low);
      i += 2;
    } else out.push(raw[i]);
  }
  return Buffer.from(out).toString("utf8");
}

/**
 * OAuth 승인 요청 주소인가. Control Plane 의 OAuthRequests.authorize 와 같은 규칙이고 tests/fixtures/service/oauth.json 으로 대조한다.
 * 질의 인자에 client_id 와 함께 response_type 이나 request_uri 가 있거나, 인자 값을 한 겹 풀어 본 주소가 그런 주소면 참이다.
 * 주소를 URL 문법으로 읽지 않는다. 브라우저는 깨진 퍼센트 인코딩이 든 주소도 연다.
 */
export function oauthAuthorize(url: string, depth = 1): boolean {
  if (url.trim() === "") return false;
  const beforeHash = url.split("#", 1)[0];
  const question = beforeHash.indexOf("?");
  if (question < 0) return false;
  const names = new Set<string>();
  let nested = false;
  for (const pair of beforeHash.slice(question + 1).split(/[&;]/)) {
    const equals = pair.indexOf("=");
    names.add(decode(equals < 0 ? pair : pair.slice(0, equals)).trim());
    if (depth > 0 && equals >= 0 && !nested)
      nested = oauthAuthorize(decode(pair.slice(equals + 1)), depth - 1);
  }
  return (
    nested ||
    (names.has("client_id") &&
      (names.has("response_type") || names.has("request_uri")))
  );
}

/** 그 사이트 안의 공개 웹 주소이고 플러그인이 맡지 않으며 승인 주소가 아닌가. 여는 항목의 목적지와 누른 뒤의 최상위 이동이 이 경계를 쓴다. */
export function entryDestination(
  url: string,
  site: string,
  rules: SiteRules,
): boolean {
  let host: string;
  try {
    host = allowSite(url, rules);
  } catch {
    return false;
  }
  return (host === site || host.endsWith("." + site)) && !oauthAuthorize(url);
}

/**
 * 누른 뒤의 문서 요청을 보낼지 정한다. 끼워진 화면은 승인 주소만 끊는다.
 * 승인 인자를 주소가 아니라 양식 본문에 넣은 제출(POST)도 승인 요청으로 본다.
 */
export function entryNavigation(
  request: DocumentRequest,
  site: string,
  rules: SiteRules,
): boolean {
  if (request.body !== undefined && oauthAuthorize("?" + request.body))
    return false;
  return request.top
    ? entryDestination(request.url, site, rules)
    : !oauthAuthorize(request.url);
}

/** 다시 읽은 요소가 여는 항목으로 누를 만한가. Control Plane 의 SimpleAuthEntryCheck 와 같은 경계다. */
function acceptable(
  row: ScreenRow,
  url: string,
  request: EntryRequest,
  rules: SiteRules,
  publicUrl: (url: string) => boolean,
): boolean {
  const host = siteHost(url);
  if (host !== request.site && !host.endsWith("." + request.site)) return false;
  // 글자 칸과 고를 칸은 여는 항목이 아니다. 켜고 끄는 칸(로그인 방식을 고르는 라디오 단추)은 받는다
  if (TYPING.includes(row.kind) || (row.kind === "input" && row.state === ""))
    return false;
  // 읽기 식이 결제, 금융 제출, 비밀 칸으로 분류한 요소는 받지 않는다
  if (row.reason !== "") return false;
  const known = row.href !== "" && publicUrl(row.href);
  // 사람 몫 가운데는 목적지가 공개 웹 주소가 아닌 링크만 받는다. 로그인 방식 항목이 흔히 javascript: 링크다
  if (row.human && (row.href === "" || known)) return false;
  // http 와 https 목적지는 내부 주소도 여기서 걸린다. 그 밖의 스킴은 문서 요청을 멈춰 세우는 장치가 본다
  if (/^https?:/i.test(row.href))
    return entryDestination(row.href, request.site, rules);
  return true;
}

const pause = (ms: number) =>
  new Promise<void>((resolve) => setTimeout(resolve, ms));

/**
 * 여는 항목을 한 번 누른다. 문서나 요소의 신원이 확인 때와 다르면 아무것도 하지 않고 ScreenFailure 로 던지고, 그 뒤는 한 데까지를 돌려준다.
 *
 * @param taken 멈춤을 받았는가. 누르기 전에만 본다
 * @param remaining 남은 마감(ms)
 */
export async function runEntry(
  driver: Pick<ActDriver, "read" | "click">,
  guard: StartGuard,
  request: EntryRequest,
  rules: SiteRules,
  taken: () => boolean,
  remaining: () => number,
  wait: (ms: number) => Promise<void> = pause,
): Promise<EntryResult> {
  const publicUrl = (url: string) => {
    try {
      allowSite(url, { ownedSites: [] });
      return true;
    } catch {
      return false;
    }
  };
  let value: { url?: unknown; document?: unknown };
  try {
    value = await driver.read();
  } catch {
    throw new ScreenFailure("page_changed");
  }
  const url = isString(value?.url) ? value.url : "";
  if (url.startsWith("chrome-error://"))
    throw new ScreenFailure("page_unreachable");
  if (url !== request.documentUrl || value.document !== request.document)
    throw new ScreenFailure("page_changed");
  allowSite(url, rules);
  const rows = screenRows(value, publicUrl);
  // 확인 때와 같은 번호의 요소가 종류, 이름, 사람 몫 여부, 켜짐 상태까지 같아야 한다. 번호가 밀린 것은 받지 않는다
  const row = unchanged(rows, request.target);
  if (!row) throw new ScreenFailure("page_changed");
  const result: EntryResult = {
    clicked: false,
    cut: 0,
    closed: 0,
    beforeUrl: url,
    document: request.document,
    target: targetRow(row),
  };
  const stop = (stopped: EntryStopped): EntryResult => ({ ...result, stopped });
  if (!acceptable(row, url, request, rules, publicUrl)) return stop("refused");
  if (taken()) return stop("taken");
  if (remaining() - STEP_MARGIN_MS <= 0) return stop("failed");
  let on: EntryGuard;
  try {
    on = await guard((each) => entryNavigation(each, request.site, rules));
  } catch {
    // 장치 없이 누르면 승인 주소로 가는 이동을 끊지 못한다. 누르지 않는 쪽으로 실패한다
    return stop("unguarded");
  }
  let outcome: "ok" | "changed" | "cleared" | "failed";
  try {
    // 읽기 식이 요소를 세는 것과 같은 원값에서 센다. 선택자 엔진이 누르기 직전에 문서와 이 수를 다시 대조한다
    const raw = (
      Array.isArray((value as { elements?: unknown }).elements)
        ? (value as { elements: unknown[] }).elements
        : []
    ) as { ref?: unknown; kind?: unknown; label?: unknown }[];
    const self = raw.find((each) => each?.ref === row.ref);
    const command: ElementCommand = {
      ref: row.ref,
      kind: row.kind,
      label: row.label,
      seen: {
        document: request.document,
        state: row.state,
        same: raw.filter(
          (each) => each?.kind === self?.kind && each?.label === self?.label,
        ).length,
      },
    };
    // 누르기의 기다림 상한은 장치를 켠 뒤 남은 시간으로 정한다. 켜는 데 오래 걸려 시간이 모자라면 누르지 않는다
    const timeout = Math.min(STEP_TIMEOUT_MS, remaining() - STEP_MARGIN_MS);
    if (timeout <= 0) return stop("failed");
    try {
      const pressed = await driver.click(command, timeout);
      // 여는 항목은 가려진 것을 따로 알리지 않는다
      outcome = typeof pressed === "string" ? pressed : "failed";
    } catch {
      outcome = "failed";
    }
    // 누르지 못했다고 답한 경우에도 눌렸을 수 있어 결과와 상관없이 같은 시간을 지킨다
    await wait(
      Math.max(0, Math.min(ENTRY_SETTLE_MS, remaining() - STEP_MARGIN_MS)),
    );
    const until = Math.min(ENTRY_CHAIN_MS, remaining() - STEP_MARGIN_MS);
    for (let spent = 0; !on.idle() && spent < until; spent += 50)
      await wait(50);
  } finally {
    Object.assign(result, await on.stop().catch(() => ({})));
  }
  if (outcome === "ok") return { ...result, clicked: true };
  return stop(outcome === "changed" ? "changed" : "failed");
}

/** 그 창이 새로 여는 창을 닫는 감시를 켠다. 끄면 닫은 수를 준다. 실제는 BrowserWindows.closeOpened 다. */
export type WatchOpened = () => Promise<() => Promise<number>>;

export interface NavigationRequest extends DocumentRequest {
  requestId: string;
  redirectedRequestId?: string;
  method: string;
}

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
  cut: number;
  /** 보낸 최상위 요청이다. 응답이 리다이렉트가 아니거나 실패하면 지운다. */
  flying: Set<string>;
}

/** 세션마다 하나다. 장치를 끈 뒤에도 남아 멈춘 요청에 답한다. 답하지 않으면 그 화면은 끝내 열리지 않는다. */
interface Watch {
  /** 마지막에 켠 장치다. */
  rule: Rule;
  on: boolean;
  /** 끄기 전에 시작한 요청이 모두 왔는가. 그 뒤에 처음 보는 요청은 사람이나 화면이 새로 시작한 것이다. */
  settled: boolean;
  /** 끈 뒤에도 리다이렉트를 기다리느라 멈춰 세운 적이 있는가. 없으면 끈 뒤에 멈춘 요청은 모두 끄기 전에 시작한 것이다. */
  again: boolean;
  /** 보낸 요청과 그것을 보낸 장치다. 응답이 늦어 다음 장치가 켜져도 리다이렉트는 보낸 장치의 규칙으로 본다. */
  sent: Map<string, Rule>;
  /** 리다이렉트 응답을 받아 다음 주소의 요청이 멈추기를 기다리는 요청이다. */
  turning: Set<string>;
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

/** 멈춘 요청 하나에 답한다. 규칙이 던지면 끊는다. */
function answerPaused(
  session: CDPSession,
  watch: Watch,
  event: PausedDocument,
): void {
  const { sent, turning } = watch;
  const { requestId, redirectedRequestId: from } = event;
  const turned = (id: string) => {
    if (turning.delete(id) && !watch.on && !turning.size)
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
  // 리다이렉트를 기다리려고 다시 멈춰 세운 동안 함께 멈춘 다른 요청이다. 사람이 연 화면일 수 있어 그대로 보낸다
  if (!before && watch.again && watch.settled) return void answer(true);
  const rule = before ?? watch.rule;
  if (from !== undefined) {
    rule.flying.delete(from);
    sent.delete(from);
    turned(from);
  }
  const top = event.frameId === rule.top;
  let allowed = false;
  try {
    allowed = rule.allowed({
      requestId,
      redirectedRequestId: from,
      method: event.request.method,
      url: event.request.url,
      top,
      body: event.request.postData,
    });
  } catch {
    // 규칙이 던지면 끊는다
  }
  if (allowed) {
    sent.set(requestId, rule);
    if (top) rule.flying.add(requestId);
  } else rule.cut++;
  void answer(allowed);
}

/**
 * CDP 로 켜는 장치다. Fetch 로 그 창의 문서 요청을 요청 단계와 응답 단계에서 멈춰 세운다. 리다이렉트는 단계마다 새 요청으로
 * 멈추므로 중간에 승인 주소로 꺾여도 끊는다. 판정이 던지면 끊는다. 다른 출처의 끼워진 화면은 다른 프로세스라 여기서 보지 못한다.
 * 켜 둔 동안 보낸 이동은 끈 뒤에 응답이 와도 끝날 때까지 리다이렉트를 같은 판정으로 본다.
 *
 * @param top 맨 위 프레임의 번호다. 아직 멈춰 있는 새 창은 렌더러에 물을 수 없어 부른 쪽이 준다
 */
export async function fetchGuard(
  session: CDPSession,
  opened: WatchOpened,
  allowed: (request: NavigationRequest) => boolean,
  top?: string,
): Promise<EntryGuard> {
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
    watch.again = watch.turning.size > 0;
    // 기다리는 리다이렉트가 있으면 형식을 그대로 두되, Chromium 이 답하는지는 같은 명령으로 본다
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
  return {
    idle: () => rule.flying.size === 0,
    stop: () =>
      (stopped ??= (async () => {
        const closed = await unwatch().catch(() => 0);
        await off();
        return { cut: rule.cut, closed };
      })()),
  };
}
