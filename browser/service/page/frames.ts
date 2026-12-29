// 같은 등록 도메인의 끼워진 화면을 최상위 화면과 함께 읽는다(docs/features/browser/assistant-login/design.md 의 "화면 읽기").
// 끼워진 화면의 요소 번호는 f<화면 번호>e<번호> 다. 화면 번호는 그 화면의 문서 식별값에서 만들어, 화면이 새로 열리면 앞 번호가 맞지 않는다.
// 로그인 요약(login-page.ts)이 담는 화면과 같은 차례로 앞의 몇 개만 읽는다. 로그인 화면인지 보지 못한 화면의 단추를 비서에게 열지 않는다.

import { filledValues } from "../act/filled-values.ts";
import { setTimeout as pause } from "node:timers/promises";
import type { CDPSession, Page, Protocol } from "playwright-core";
import {
  type Apart,
  hostOf,
  nearby,
  originOf,
  sameSite,
  type Tree,
  treeIn,
  wholeTree,
} from "./frame-tree.ts";
import { pageExpression } from "./page-read.ts";
import { sha256Hex } from "../server/protocol.ts";
import { limits } from "./read-values.ts";
import { screenParts } from "./screen-parts.ts";
import { allowSite, type SiteRules } from "../server/sites.ts";

type Point = { x: number; y: number } | null;
type Row = Record<string, unknown> & {
  ref: string;
  at?: Point;
  pressable?: boolean;
  blocked_by?: string;
};
/** 끼워진 화면과 그것을 끼운 문서다. session 은 끼운 문서의 세션이다. */
type Link = { id: string; parent: string; session: CDPSession };
type PageValue = {
  url: string;
  text: string;
  text_truncated: boolean;
  elements: Row[];
  elements_truncated: boolean;
  document: string;
  payment_screen?: boolean;
  mergeable?: boolean;
  frames?: FrameFacts[];
  unread_frames?: UnreadFrames[];
};

/**
 * 보이는데 함께 읽지 못한 끼워진 화면을 까닭마다 센 것이다. 비서가 읽고 다음 행동을 정한다.
 *
 * - protected: 화면 가운데 하나에 결제, 주문, 이체, 인증 신호가 있거나 구매를 맡긴 탭이라 끼워진 화면을 모두 주지 않는다
 * - other_site: 등록 도메인이 다르다
 * - loading: 아직 뜨는 중이거나 읽는 사이 바뀌었다
 * - limit: 함께 읽는 수를 넘었다
 * - unsupported: 읽지 않는 방식으로 끼웠거나(srcdoc, object, http, 출처를 버린 sandbox), 열지 못했거나, 플러그인이 맡는 사이트다.
 *   웹 컴포넌트(shadow DOM) 안에 그린 본문도 읽지 못해 여기에 센다
 */
export interface UnreadFrames {
  reason: (typeof REASONS)[number];
  count: number;
  /** 다른 사이트의 화면이면 그 호스트다. 주소의 나머지는 주지 않는다. */
  sites?: string[];
}
const REASONS = [
  "protected",
  "other_site",
  "loading",
  "limit",
  "unsupported",
] as const;

/** 읽은 끼워진 화면 하나다. rows 는 상한으로 자르기 전의 요소라 선택자 엔진이 세는 수와 같다. */
export interface InnerFrame {
  number: number;
  id: string;
  /** 그 화면을 다루는 세션이다. 다른 렌더러의 화면이면 최상위 세션과 다르다. */
  session: CDPSession;
  loader: string;
  url: string;
  document: string;
  rows: Record<string, unknown>[];
  /** 그 화면만 보고 정한 결제 화면인가다. 사실로 읽은 화면에만 있다. */
  payment?: boolean;
}

/**
 * 끼워진 화면 하나의 사실이다. 어느 화면을 비서에게 보이고 어느 요소를 누를지는 Control Plane 이 이 값을 보고 정한다. 서비스는 합치거나 빼지
 * 않는다.
 */
export interface FrameFacts {
  /** 화면의 번호다. 요소 번호의 앞부분과 같다. 문서가 새로 열리거나 주소가 바뀌면 달라진다. 다른 렌더러의 화면에는 없다. */
  frame?: number;
  /** 이 화면을 끼운 화면의 번호다. 최상위 화면이 끼웠으면 없다. */
  parent?: number;
  /** 화면의 주소다. data: 주소에는 문서 전체가 들어 있어 종류만 준다. */
  url: string;
  /** 지금 보이는가. 확인하지 못했으면 없다. */
  visible?: boolean;
  /** 읽었는가. 보이지 않거나, 다른 렌더러에 있거나, 읽는 사이 바뀌었거나, 읽는 수를 넘었으면 거짓이다. */
  read: boolean;
  /** 부모 문서가 이 화면에 붙인 이름과 바로 앞의 짧은 글이다. */
  names?: string[];
  /** 최상위 화면의 읽기에서 주소만 뺀 모양이다. 글자 칸의 값은 없고 값이 있는지만 있다. */
  page?: Omit<PageValue, "mergeable" | "url">;
}

/** 한 화면의 요소를 room 개까지 문서 차례로 고른다. 역할 표시 없는 칸은 그 room 에서 기존 요소를 담고 남는 자리에만 담는다. */
const fit = (rows: Row[], room: number): Row[] => {
  let base = room;
  let spare = room - rows.filter((row) => !row.custom).length;
  return rows
    .filter((row) => (row.custom ? spare-- : base--) > 0)
    .map(({ custom: _custom, ...row }) => row as Row);
};

/**
 * 여러 화면을 합칠 때 화면마다 fit 에 넘길 room 이다. 기존 요소 자리를 모든 화면에서 먼저 확보하고, 역할 표시 없는 칸은 그때
 * 남은 자리에만 담는다.
 */
const frameRooms = (pages: Row[][], room: number): number[] => {
  let baseLeft = room;
  const bases = pages.map((rows) => {
    const count = rows.filter((row) => !row.custom).length;
    const take = Math.min(count, baseLeft);
    baseLeft -= take;
    return take;
  });
  let spare = baseLeft;
  return pages.map((rows, index) => {
    const count = rows.filter((row) => row.custom).length;
    const take = Math.min(count, spare);
    spare -= take;
    return bases[index] + take;
  });
};

/** 응답에 넣을 주소다. data: 주소는 종류까지만 남긴다. */
const shownUrl = (url: string) => /^data:[^;,]{0,80}/i.exec(url)?.[0] ?? url;

/** 사실로 읽는 화면의 수다. 넘는 화면은 주소만 준다. */
const MAX_READS = 20;
/** 함께 읽는 끼워진 화면의 수다. 로그인 요약이 담는 수(LoginReads.MAX_INNER)와 같다. */
const MAX_FRAMES = 5;
/** 알릴 화면의 가장 작은 변이다. 단추 하나를 담지 못하는 크기라 광고와 추적용 화면으로 본다. */
const MIN_SHOWN = 24;
/** 알릴 다른 사이트의 수다. */
const MAX_SITES = 5;
/** 뜨는 중인 같은 사이트의 화면을 기다리는 상한이다. 넘으면 뜨는 중이라고 알린다. */
const LATE_MS = 1_000;
const FRAME_REF = /^f([1-9][0-9]{0,5})(e[1-9][0-9]{0,3})$/;
/** 최상위 문서만 보고 정한 완화다. 끼워진 화면의 요소에는 붙이지 않아 일반 쓰기의 누르기로만 다룬다. */
const RELAXED = ["free_click", "click_key", "delegatable"];

/** 끼워진 화면의 번호다. 같은 화면이라도 문서가 새로 열리면 달라진다. */
export function frameNumber(id: string, loader: string): number {
  return (
    (parseInt(sha256Hex(id + "\n" + loader).slice(0, 10), 16) % 999_999) + 1
  );
}

/** 끼워진 화면의 요소 번호를 화면 번호와 그 화면 안의 번호로 나눈다. 최상위 요소의 번호면 null 이다. */
export function frameRef(ref: string): { number: number; ref: string } | null {
  const match = FRAME_REF.exec(ref);
  return match ? { number: Number(match[1]), ref: match[2] } : null;
}

export const frameUrl = ({ frame }: Protocol.Page.FrameTree) =>
  frame.url + (frame.urlFragment ?? "");

/**
 * 부모 문서에서 끼워진 화면의 요소 자리가 지금 눌리는지 본다. 보이지 않는 화면이면 null 이다. points 는 그 화면 안의 좌표이고, 화면 안에서
 * 굴려야 보이는 요소는 null 이라 끼워진 화면 자체가 눌리는지만 본다. frame 이나 object 로 끼운 화면은 보이는지 판정하지 못해 false 다.
 */
function outside(
  this: HTMLIFrameElement,
  points: Point[],
): { blocked: string; at: Point }[] | null | false {
  // @ts-expect-error 이 자리에 공통 판정 함수의 글을 끼워 넣는다
  const parts = SCREEN_PARTS();
  if (!(this instanceof HTMLIFrameElement)) return false;
  if (
    !this.checkVisibility({
      opacityProperty: true,
      visibilityProperty: true,
    }) ||
    parts.near(this, "[aria-hidden=true]") ||
    !parts.visible(this)
  )
    return null;
  const box = this.getBoundingClientRect();
  const style = getComputedStyle(this);
  const left = box.left + this.clientLeft + parseFloat(style.paddingLeft);
  const top = box.top + this.clientTop + parseFloat(style.paddingTop);
  return points.map((point) => {
    const at = point && { x: left + point.x, y: top + point.y };
    const shown =
      at && at.x >= 0 && at.y >= 0 && at.x < innerWidth && at.y < innerHeight;
    return {
      blocked: parts.blockOf(this, at ? { point: at } : {}),
      at: shown ? at : null,
    };
  });
}

function ownerNames(this: Element): string[] {
  // @ts-expect-error 이 자리에 공통 판정 함수의 글을 끼워 넣는다
  const { dom, nearTexts } = SCREEN_PARTS();
  const named = (dom.attr(this, "aria-labelledby") || "")
    .split(/\s+/)
    .map((id: string) => id && document.getElementById(id));
  const own = ["title", "aria-label", "name", "id"].map((each) =>
    dom.attr(this, each),
  );
  const short = own.filter((each) => each && each.length <= 80);
  return [...new Set<string>([...short, ...nearTexts(this, named)])];
}

/**
 * 읽지 못한 화면이 사람에게 보이는가. 보이면 여는 주소와 굴려야 뜨는 화면인지를 주고, 아니면 null 이다. 어떤 요소로 끼웠든 본다.
 */
function shownOwner(
  this: Element & { src?: unknown; loading?: unknown },
  [least]: number[],
): { src: string; lazy: boolean } | null {
  // @ts-expect-error 이 자리에 공통 판정 함수의 글을 끼워 넣는다
  const parts = SCREEN_PARTS();
  if (
    this.clientWidth < least ||
    this.clientHeight < least ||
    !this.checkVisibility({
      opacityProperty: true,
      visibilityProperty: true,
    }) ||
    parts.near(this, "[aria-hidden=true]") ||
    !parts.visible(this) ||
    parts.blockOf(this) === "folded"
  )
    return null;
  return { src: String(this.src ?? ""), lazy: this.loading === "lazy" };
}
/**
 * 웹 컴포넌트(shadow DOM) 안에 글을 그려 읽기에서 빠진 큰 영역의 수다. 버튼이나 아이콘 같은 작은 부품은 세지 않는다. 겹친 것은 바깥 하나만
 * 센다. 바깥의 글을 slot 으로 받아 그리는 것은 그 글을 읽으므로, 안에만 있는 글이 더 길 때만 센다. 열린 shadow root 바로
 * 아래의 글, 상자가 없는 요소에 직접 그린 글, 바깥에서 받지 않아 화면에 보이는 slot 의 기본 글도 센다. slot 자신의
 * 계산된 visibility 가 hidden 이거나, slot 이나 조상의 display 가 none 이면 기본 글을 세지 않는다. visibility 는
 * 물려받은 뒤 자식이 visible 로 다시 정할 수 있어 조상 값을 그대로 쓰지 않는다. 닫힌(closed) shadow root 는 알아볼 수 없다.
 */
function shadowedAreas(): { count: number } {
  // @ts-expect-error 이 자리에 공통 판정 함수의 글을 끼워 넣는다
  const { dom, visible } = SCREEN_PARTS();
  const large = (el: Element) => {
    const { width, height } = dom.box(el);
    return width * height * 4 >= innerWidth * innerHeight && visible(el);
  };
  const length = (node: Node) => dom.content(node).trim().length;
  const ownText = (node: Node) =>
    Array.from(dom.get(node, "childNodes") as NodeListOf<Node>)
      .filter((child) => dom.type(child) === 3)
      .reduce((sum, child) => sum + length(child), 0);
  // display:none 은 자식이 다시 정해도 그려지지 않는다. visibility 는 요소의 계산값이 상속과 재지정을 이미 반영한다.
  const hiddenUp = (el: Element) => {
    for (let up = dom.parent(el); up; up = dom.parent(up)) {
      if (getComputedStyle(up).display === "none") return true;
    }
    return false;
  };
  const fallbackText = (el: Element) => {
    const method = Object.getOwnPropertyDescriptor(
      HTMLSlotElement.prototype,
      "assignedNodes",
    )?.value;
    if (typeof method !== "function" || method.call(el).length) return 0;
    const style = getComputedStyle(el);
    if (
      style.display === "none" ||
      style.visibility === "hidden" ||
      hiddenUp(el)
    )
      return 0;
    // display:contents 는 상자가 없어도 기본 글이 그려진다
    if (style.display !== "contents" && !visible(el)) return 0;
    return ownText(el);
  };
  const contentsText = (el: Element) => {
    const style = getComputedStyle(el);
    if (
      style.display !== "contents" ||
      style.visibility === "hidden" ||
      hiddenUp(el)
    )
      return 0;
    return ownText(el);
  };
  const written = (root: ShadowRoot): number =>
    ownText(root) +
    Array.from(root.querySelectorAll("*")).reduce((sum, el) => {
      const inner = dom.shadow(el) ? written(dom.shadow(el)) : 0;
      if (dom.matches(el, "style,script,template")) return sum + inner;
      if (dom.matches(el, "slot")) return sum + inner + fallbackText(el);
      if (!visible(el)) return sum + inner + contentsText(el);
      return sum + inner + ownText(el);
    }, 0);
  const hosts = Array.from(document.querySelectorAll("*")).filter(
    (el) => dom.shadow(el) && large(el) && written(dom.shadow(el)) > length(el),
  );
  const outer = hosts.filter(
    (el) => !hosts.some((other) => other !== el && dom.contains(other, el)),
  );
  return { count: outer.length };
}
const SHADOWED = `(() => {
  const SCREEN_PARTS = ${screenParts.toString()};
  return (${shadowedAreas.toString()})();
})()`;

const parentSource = (
  work: (...args: never[]) => unknown,
) => `function (points) {
  const SCREEN_PARTS = ${screenParts.toString()};
  return (${work.toString()}).call(this, points);
}`;
const outsideSource = parentSource(outside);
const ownerSource = parentSource(ownerNames);
const shownSource = parentSource(shownOwner);

/** 그 화면의 격리된 실행 공간에서 식을 돌린다. 답이 없으면 던진다. */
export async function evaluateIn(
  session: CDPSession,
  frameId: string,
  expression: string,
) {
  const { executionContextId } = await session.send(
    "Page.createIsolatedWorld",
    { frameId, worldName: "fos-read" },
  );
  const answer = await session.send("Runtime.evaluate", {
    expression,
    contextId: executionContextId,
    returnByValue: true,
  });
  if (answer.exceptionDetails || !answer.result.value)
    throw new Error("frame_changed");
  return filledValues.whole(answer.result.value);
}

async function onOwner(
  { id: frameId, parent: parentId, session }: Link,
  functionDeclaration: string,
  points: Point[] | number[] = [],
) {
  const { backendNodeId } = await session.send("DOM.getFrameOwner", {
    frameId,
  });
  const { executionContextId } = await session.send(
    "Page.createIsolatedWorld",
    { frameId: parentId, worldName: "fos-read" },
  );
  const { object } = await session.send("DOM.resolveNode", {
    backendNodeId,
    executionContextId,
  });
  if (!object.objectId) throw new Error("frame_changed");
  try {
    const reply = await session.send("Runtime.callFunctionOn", {
      objectId: object.objectId,
      functionDeclaration,
      arguments: [{ value: points }],
      returnByValue: true,
    });
    if (reply.exceptionDetails) throw new Error("frame_changed");
    return reply.result.value;
  } finally {
    await session.send("Runtime.releaseObject", { objectId: object.objectId });
  }
}

const fromParent = async (
  link: Link,
  points: Point[] = [],
): Promise<ReturnType<typeof outside>> => onOwner(link, outsideSource, points);

const shownIn = async (link: Link): Promise<ReturnType<typeof shownOwner>> =>
  onOwner(link, shownSource, [MIN_SHOWN]).catch(() => null);

const linkOf = (tree: Tree, parent: Tree): Link => ({
  id: tree.frame.id,
  parent: parent.frame.id,
  session: parent.session,
});

/** 끼워진 화면의 요소가 바깥 화면들에서도 눌리는 자리인지 본다. 보이지 않는 화면이면 거짓이다. */
async function placeRows(chain: Link[], rows: Row[]) {
  let points = rows.map((row) => row.at ?? null);
  for (const link of chain) {
    const seen = await fromParent(link, points);
    if (!seen) return false;
    seen.forEach(({ blocked }, index) => {
      const row = rows[index];
      if (!blocked || !row.pressable) return;
      row.pressable = false;
      row.blocked_by = blocked;
    });
    points = seen.map(({ at }) => at);
  }
  return true;
}

function allowed(url: string, rules: SiteRules): boolean {
  try {
    allowSite(url, rules);
    return true;
  } catch {
    return false;
  }
}

/** 읽지 않기로 한 화면이다. 보이는지는 알릴 때 본다. */
type Skipped = {
  why: UnreadFrames["reason"];
  url: string;
  link: Link;
  /** 그 화면을 다루는 세션이다. 붙지 않은 화면이면 없다. */
  session?: CDPSession;
};

/** 주소만 보고 읽지 않는 까닭이다. 읽어도 되면 null 이다. */
function unreadable(
  top: Tree,
  { frame }: Tree,
  rules: SiteRules,
): Apart["why"] | null {
  // 응답을 받기 전의 화면은 주소가 비어 있다
  if (!frame.url) return "loading";
  if (sameSite(top, { frame }))
    return allowed(frame.url, rules) ? null : "unsupported";
  return hostOf(frame.url) ? "other_site" : "unsupported";
}

/**
 * 읽을 화면을 문서 차례(깊이 우선)로 고른다. 다른 사이트이거나 보이지 않는 화면, 최상위로 열어도 거절되는 화면(플러그인이 맡는 사이트)은 그
 * 안까지 보지 않는다. 고르지 않은 화면은 까닭과 함께 skipped 로 준다. 최상위와 같은 렌더러의 화면에 자리를 먼저 주고 남는 자리에 다른 렌더러의
 * 화면을 넣는다. 로그인 읽기(login-page.ts)도 같은 차례다. lost 는 보이는 같은 사이트의 화면에 붙지 못했거나, 보이는지 확인하지 못했거나, 그 사이 바뀌었다는 뜻이다.
 */
async function visibleFrames(top: Tree, apart: Apart[], rules: SiteRules) {
  const found: { tree: Tree; chain: Link[] }[] = [];
  const skipped: Skipped[] = [];
  const later: (() => Promise<void>)[] = [];
  let near = true;
  let lost = false;
  const take = async (tree: Tree, parent: Tree, above: Link[]) => {
    const { url, id } = tree.frame;
    const { session } = tree;
    const link = linkOf(tree, parent);
    const why =
      unreadable(top, tree, rules) ??
      (found.length >= MAX_FRAMES ? "limit" : null);
    const seen = why ? false : await fromParent(link);
    if (seen === null) return;
    const origin =
      seen &&
      originOf(
        url,
        await evaluateIn(session, id, "self.origin").catch(() => {}),
      );
    if (origin === "moved") {
      lost = true;
      skipped.push({ why: "loading", url, link });
      return;
    }
    if (origin !== "kept") {
      skipped.push({ why: why ?? "unsupported", url, link, session });
      return;
    }
    const chain = [link, ...above];
    found.push({ tree, chain });
    await visit(tree, chain);
  };
  const visit = async (parent: Tree, above: Link[]): Promise<void> => {
    for (const { id, url, why, parent: at } of apart) {
      if (at !== parent.frame.id) continue;
      const link = { ...linkOf(parent, parent), id };
      skipped.push({ why, url, link });
      if (why === "loading")
        lost ||= (await fromParent(link).catch(() => false)) !== null;
    }
    for (const tree of parent.childFrames ?? [])
      if (near && tree.own) later.push(() => take(tree, parent, above));
      else await take(tree, parent, above);
  };
  await visit(top, []);
  near = false;
  for (const next of later) await next();
  return { found, skipped, lost };
}

/** 그 화면의 본문이 비었는가. 보여 줄 것이 없으면 읽지 못한 것이 아니다. */
const EMPTY = `!document.body || (!document.body.innerText.trim() && !document.body.querySelector(":not(script, style, link, meta, template, noscript)"))`;

/** 읽지 못한 화면 가운데 사람에게 보이고 본문이 있는 것만 까닭마다 센다. 다른 사이트의 화면은 안을 보지 않는다. */
async function unreadFrames(
  top: Tree,
  skipped: Skipped[],
): Promise<UnreadFrames[]> {
  const seen = await Promise.all(
    skipped.map(async ({ why, url, link, session }) => {
      const shown = await shownIn(link);
      if (!shown) return null;
      if (
        session &&
        why !== "loading" &&
        why !== "other_site" &&
        (await evaluateIn(session, link.id, EMPTY).catch(() => false))
      )
        return null;
      // 응답을 기다리는 화면은 열려는 주소로 나눈다. 다른 사이트면 떠도 읽지 못한다
      if (why !== "loading" || url || nearby(top.frame, shown.src))
        return { why, site: hostOf(url) };
      const site = hostOf(shown.src);
      return { why: site ? "other_site" : "unsupported", site };
    }),
  );
  return REASONS.flatMap((reason) => {
    const same = seen.filter((each) => each?.why === reason);
    if (!same.length) return [];
    if (reason !== "other_site") return [{ reason, count: same.length }];
    const sites = [...new Set(same.map((each) => each!.site))];
    return [{ reason, count: same.length, sites: sites.slice(0, MAX_SITES) }];
  });
}

/**
 * 뜨는 중인 같은 사이트의 화면이 보이면 잠시 기다린 뒤의 트리를 준다. 다른 사이트의 화면과 굴려야 뜨는 화면은 기다리지 않는다. 읽기의 앞에서만
 * 부른다.
 */
export async function lateFrames(
  session: CDPSession,
  top: Protocol.Page.FrameTree,
): Promise<Protocol.Page.FrameTree> {
  const until = performance.now() + LATE_MS;
  const waited = new Set<string>();
  const late = async (parent: Tree): Promise<boolean> => {
    for (const tree of parent.childFrames ?? []) {
      const { id, url } = tree.frame;
      if (!url) {
        const shown = await shownIn(linkOf(tree, parent));
        if (!shown || shown.lazy || !nearby(top.frame, shown.src)) continue;
        waited.add(id);
        return true;
      }
      // 기다린 화면은 글이 다 온 뒤에 읽는다
      const state =
        waited.has(id) &&
        (await evaluateIn(session, id, "document.readyState").catch(() => ""));
      if (state === "loading" || (await late(tree))) return true;
    }
    return false;
  };
  while ((await late(treeIn(session, top))) && performance.now() < until) {
    await pause(50);
    top = (await session.send("Page.getFrameTree")).frameTree;
  }
  return top;
}

/**
 * 끼워진 화면마다 읽은 사실을 문서 차례로 준다. inner 는 조작이 요소를 다시 찾을 때 쓴다. urls 는 Playwright 가 아는 끼워진 화면의
 * 주소들이다. 다른 렌더러의 화면은 이 세션으로 읽지 못해 그 가운데 남는 주소만 준다. only 를 주면 그 번호의 화면만 읽는다.
 */
export async function readFrames(
  session: CDPSession,
  top: Protocol.Page.FrameTree,
  urls: string[],
  purchaseAssigned: boolean,
  only?: number[],
): Promise<{ facts: FrameFacts[]; inner: InnerFrame[] }> {
  const facts: FrameFacts[] = [];
  const inner: InnerFrame[] = [];
  const read = async (fact: FrameFacts, tree: Tree, chain: Link[]) => {
    const { frame } = tree;
    const number = fact.frame!;
    const names = (await onOwner(chain[0], ownerSource)) as string[];
    const command = { op: "read", inner: true, facts: true, purchaseAssigned };
    const {
      mergeable: _,
      url,
      ...page
    } = (await evaluateIn(
      session,
      frame.id,
      pageExpression(command),
    )) as PageValue;
    if (url !== frameUrl(tree)) return;
    if (!(await placeRows(chain, page.elements))) return;
    const { document, elements: rows } = page;
    for (const row of rows) {
      // 최상위 화면만 보고 정한 완화다. 남기면 번호가 밀린 요소를 찾아 누른다. 구매로 누를 수 있는지의 표시는 조작이 대조하므로 둔다
      for (const name of RELAXED) if (name !== "delegatable") delete row[name];
      // 이름이 붙은 동작(검색, 링크)은 주소를 최상위 탭에서 연다. 끼운 화면의 요소는 그 화면 안에서 누르기만 한다
      if (row.effect !== "locked") row.effect = "write";
    }
    const { id, loaderId: loader } = frame;
    const payment = page.payment_screen === true;
    inner.push({ number, id, session, loader, url, document, rows, payment });
    page.elements = fit(rows, limits.MAX_FRAME_ELEMENTS).map(
      ({ at: _at, ...row }) => ({ ...row, ref: `f${number}${row.ref}` }),
    );
    page.elements_truncated ||= rows.length > page.elements.length;
    Object.assign(fact, { read: true, names, page });
  };
  const visit = async (parent: Tree, above: Link[], from?: FrameFacts) => {
    for (const tree of parent.childFrames ?? []) {
      const url = frameUrl(tree);
      const { id, loaderId } = tree.frame;
      const number = frameNumber(id, `${loaderId}\n${url}`);
      const chain = [linkOf(tree, parent), ...above];
      const fact: FrameFacts = {
        frame: number,
        url: shownUrl(url),
        read: false,
      };
      if (from) fact.parent = from.frame;
      // 번호가 겹치면 어느 화면의 요소인지 알 수 없다
      const twin = facts.some((each) => each.frame === number);
      if (twin) delete fact.frame;
      facts.push(fact);
      try {
        const seen =
          from?.visible === false ? null : await fromParent(chain[0]);
        // 끼운 화면이 보이는지 모르면 그 안도 모른다. 스스로 숨은 화면은 숨은 것이다
        if (seen === null) fact.visible = false;
        else if (seen && (!from || from.visible)) fact.visible = true;
        const wanted = only ? only.includes(number) : inner.length < MAX_READS;
        if (fact.visible && wanted && !twin) await read(fact, tree, chain);
      } catch {
        // 읽는 사이 화면이 바뀌었다. 읽지 못했다고 알린다
      }
      await visit(tree, chain, fact);
    }
  };
  await visit(treeIn(session, top), []);
  const shown = urls.map(shownUrl);
  for (const url of shown) {
    const known = facts.filter((each) => each.url === url).length;
    if (known < shown.filter((each) => each === url).length)
      facts.push({ url, read: false });
  }
  return { facts, inner };
}

/** 읽은 화면들에서 웹 컴포넌트 안에 그려 읽지 못한 큰 영역을 unread_frames 에 더한다. */
export async function noteShadowed(
  session: CDPSession,
  frameId: string,
  inner: InnerFrame[],
  value: Pick<PageValue, "unread_frames">,
): Promise<void> {
  const counts = await Promise.all(
    [{ session, id: frameId }, ...inner].map((each) =>
      evaluateIn(each.session, each.id, SHADOWED).then(
        ({ count }) => Number(count),
        () => 0,
      ),
    ),
  );
  const count = counts.reduce((sum, each) => sum + each, 0);
  if (!count) return;
  const unread = (value.unread_frames ??= []);
  const same = unread.find(({ reason }) => reason === "unsupported");
  if (same) same.count += count;
  else unread.push({ reason: "unsupported", count });
}

/**
 * 최상위 화면의 읽기 값에 끼워진 화면의 글과 요소를 더한다. 어느 화면이든 결제, 주문, 이체, 인증 신호가 있거나 읽지 못한 같은 사이트의 화면이 있으면
 * 더하지 않는다. 바깥에 이체 금액이 있고 안쪽에 확인 단추만 있는 화면을 나눠 판정하면 잠글 단추를 놓치기 때문이다. maxText 는 합친 글의 상한이다.
 * report 가 참이면 읽지 못한 화면을 unread_frames 로 알린다.
 */
export async function mergeFrames(
  page: Page,
  session: CDPSession,
  frameTree: Protocol.Page.FrameTree,
  value: PageValue,
  rules: SiteRules,
  maxText: number = limits.MAX_TEXT,
  report = false,
): Promise<InnerFrame[]> {
  const inner: InnerFrame[] = [];
  const { mergeable } = value;
  delete value.mergeable;
  if (page.frames().length < 2 && !frameTree.childFrames?.length) return inner;
  if (!mergeable && !report) return inner;
  const reads: { frame: InnerFrame; page: PageValue }[] = [];
  let top: Tree | undefined;
  let skipped: Skipped[] = [];
  let found: Awaited<ReturnType<typeof visibleFrames>>["found"] = [];
  // 하나라도 막히면 모두 함께 빠진다. 까닭도 모두 같다
  let blocked: "protected" | "loading" | null = mergeable ? null : "protected";
  try {
    const whole = await wholeTree(page, session, frameTree);
    const seen = await visibleFrames(whole.tree, whole.apart, rules);
    top = whole.tree;
    ({ found, skipped } = seen);
    // 보이는 같은 사이트의 화면 하나를 읽지 못했으면 거기에 결제 금액이나 인증 칸이 있는지 모른다
    if (seen.lost) blocked ??= "loading";
    for (const { tree, chain } of blocked ? [] : found) {
      const { id, loaderId } = tree.frame;
      const read = (await evaluateIn(
        tree.session,
        id,
        `Object.assign(${pageExpression({ op: "read", inner: true, maxText })}, { parsing: document.readyState === "loading" })`,
      )) as PageValue & { parsing: boolean };
      // 글이 다 오지 않은 화면은 온 데까지 주고 뜨는 중이라고 함께 알린다
      if (read.parsing)
        skipped.push({ why: "loading", url: frameUrl(tree), link: chain[0] });
      if (!read.mergeable) {
        blocked = "protected";
        break;
      }
      const number = frameNumber(id, loaderId);
      if (
        // 트리를 본 뒤에 다른 문서로 바뀌었다
        read.url !== frameUrl(tree) ||
        !(await placeRows(chain, read.elements)) ||
        // 번호가 겹치면 어느 화면의 요소인지 알 수 없다
        reads.some(({ frame }) => frame.number === number)
      ) {
        blocked = "loading";
        break;
      }
      const frame = {
        number,
        id,
        session: tree.session,
        loader: loaderId,
        url: frameUrl(tree),
        document: read.document,
        rows: read.elements,
      };
      reads.push({ frame, page: read });
    }
  } catch {
    // 읽는 사이 화면이 바뀌었다. 최상위 화면만 준다
    blocked = "loading";
  }
  if (report) {
    if (blocked) {
      const same = new Set(found.map(({ chain }) => chain[0]));
      skipped = skipped.filter(({ link }) => !same.has(link));
      for (const { tree, chain } of found)
        skipped.push({
          why: blocked,
          url: tree.frame.url,
          link: chain[0],
          session: tree.session,
        });
    }
    const unread = top
      ? await unreadFrames(top, skipped)
      : [{ reason: "loading" as const, count: 1 }];
    if (unread.length) value.unread_frames = unread;
  }
  if (blocked) return inner;
  const rooms = frameRooms(
    reads.map(({ page }) => page.elements),
    limits.MAX_FRAME_ELEMENTS,
  );
  for (let index = 0; index < reads.length; index++) {
    const { frame, page } = reads[index];
    inner.push(frame);
    const rows = fit(page.elements, rooms[index]).map((row) => {
      const copy: Row = { ...row, ref: `f${frame.number}${row.ref}` };
      delete copy.at;
      for (const name of RELAXED) delete copy[name];
      // 무엇을 골랐는지는 주지 않고 골랐는지만 알린다. 체크 칸의 checked 는 켜졌는지만 뜻해 그대로 준다
      delete copy.selected;
      if (copy.radio) delete copy.checked;
      // 이름이 붙은 안전 동작(검색, 수량)도 최상위 문서만 보고 정한 것이다
      if (copy.effect !== "locked") copy.effect = "write";
      return copy;
    });
    value.elements.push(...rows);
    if (rows.length < page.elements.length || page.elements_truncated)
      value.elements_truncated = true;
    const text = page.text && `\n\n[끼워진 화면]\n${page.text}`;
    if (value.text.length + text.length <= maxText) value.text += text;
    else value.text_truncated = true;
    if (page.text_truncated) value.text_truncated = true;
  }
  return inner;
}
