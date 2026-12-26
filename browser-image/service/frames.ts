// 같은 등록 도메인의 끼워진 화면을 최상위 화면과 함께 읽는다(docs/features/browser/assistant-login/design.md 의 "화면 읽기").
// 끼워진 화면의 요소 번호는 f<화면 번호>e<번호> 다. 화면 번호는 그 화면의 문서 식별값에서 만들어, 화면이 새로 열리면 앞 번호가 맞지 않는다.
// 로그인 요약(login-page.ts)이 담는 화면과 같은 차례로 앞의 몇 개만 읽는다. 로그인 화면인지 보지 못한 화면의 단추를 비서에게 열지 않는다.

import { filledValues } from "./filled-values.ts";
import type { CDPSession, Protocol } from "playwright-core";
import { pageExpression } from "./page-read.ts";
import { sha256Hex } from "./protocol.ts";
import { limits } from "./read-values.ts";
import { screenParts } from "./screen-parts.ts";
import { allowSite, type SiteRules } from "./sites.ts";

type Tree = Protocol.Page.FrameTree;
type Point = { x: number; y: number } | null;
type Row = Record<string, unknown> & {
  ref: string;
  at?: Point;
  pressable?: boolean;
  blocked_by?: string;
};
type PageValue = {
  text: string;
  text_truncated: boolean;
  elements: Row[];
  elements_truncated: boolean;
  document: string;
  mergeable?: boolean;
};

/** 읽은 끼워진 화면 하나다. rows 는 상한으로 자르기 전의 요소라 선택자 엔진이 세는 수와 같다. */
export interface InnerFrame {
  number: number;
  id: string;
  loader: string;
  url: string;
  document: string;
  rows: Record<string, unknown>[];
}

/** 함께 읽는 끼워진 화면의 수다. 로그인 요약이 담는 수(LoginReads.MAX_INNER)와 같다. */
const MAX_FRAMES = 5;
const FRAME_REF = /^f([1-9][0-9]{0,5})(e[1-9][0-9]{0,3})$/;
/** 최상위 문서만 보고 정한 완화다. 끼워진 화면의 요소에는 붙이지 않아 일반 쓰기의 누르기로만 다룬다. */
const RELAXED = [
  "free_click",
  "click_kind",
  "click_key",
  "expanded",
  "delegatable",
];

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

export const frameUrl = ({ frame }: Tree) =>
  frame.url + (frame.urlFragment ?? "");

const hostOf = (url: string) => {
  try {
    const parsed = new URL(url);
    return parsed.protocol === "https:" ? parsed.hostname : "";
  } catch {
    return "";
  }
};

/** 최상위 화면과 등록 도메인이 같은 https 화면인가. 등록 도메인은 Chromium 이 프레임마다 알린 값이다. */
function sameSite(top: Tree, child: Tree): boolean {
  const host = hostOf(child.frame.url);
  return (
    host !== "" &&
    (host === hostOf(top.frame.url) ||
      (!!child.frame.domainAndRegistry &&
        child.frame.domainAndRegistry === top.frame.domainAndRegistry))
  );
}

/**
 * 부모 문서에서 끼워진 화면의 요소 자리가 지금 눌리는지 본다. 보이지 않는 화면이면 null 이다. points 는 그 화면 안의 좌표이고, 화면 안에서
 * 굴려야 보이는 요소는 null 이라 끼워진 화면 자체가 눌리는지만 본다.
 */
function outside(
  this: HTMLIFrameElement,
  points: Point[],
): { blocked: string; at: Point }[] | null {
  // @ts-expect-error 이 자리에 공통 판정 함수의 글을 끼워 넣는다
  const parts = SCREEN_PARTS();
  if (
    !(this instanceof HTMLIFrameElement) ||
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
const outsideSource = `function (points) {
  const SCREEN_PARTS = ${screenParts.toString()};
  return (${outside.toString()}).call(this, points);
}`;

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

async function fromParent(
  session: CDPSession,
  frameId: string,
  parentId: string,
  points: Point[],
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
      functionDeclaration: outsideSource,
      arguments: [{ value: points }],
      returnByValue: true,
    });
    if (reply.exceptionDetails) throw new Error("frame_changed");
    return reply.result.value as ReturnType<typeof outside>;
  } finally {
    await session.send("Runtime.releaseObject", { objectId: object.objectId });
  }
}

function allowed(url: string, rules: SiteRules): boolean {
  try {
    allowSite(url, rules);
    return true;
  } catch {
    return false;
  }
}

/**
 * 읽을 화면을 문서 차례(깊이 우선)로 고른다. 다른 사이트이거나 보이지 않는 화면, 최상위로 열어도 거절되는 화면(플러그인이 맡는 사이트)은 그
 * 안까지 보지 않는다.
 */
async function visibleFrames(session: CDPSession, top: Tree, rules: SiteRules) {
  const found: { tree: Tree; chain: { id: string; parent: string }[] }[] = [];
  const visit = async (
    parent: Tree,
    above: { id: string; parent: string }[],
  ): Promise<void> => {
    for (const tree of parent.childFrames ?? []) {
      if (found.length >= MAX_FRAMES) return;
      if (!sameSite(top, tree) || !allowed(tree.frame.url, rules)) continue;
      const link = { id: tree.frame.id, parent: parent.frame.id };
      if (!(await fromParent(session, link.id, link.parent, []))) continue;
      const chain = [link, ...above];
      found.push({ tree, chain });
      await visit(tree, chain);
    }
  };
  await visit(top, []);
  return found;
}

/**
 * 최상위 화면의 읽기 값에 끼워진 화면의 글과 요소를 더한다. 어느 화면이든 결제, 주문, 이체, 인증 신호가 있거나 읽지 못한 화면이 있으면 더하지
 * 않는다. 바깥에 이체 금액이 있고 안쪽에 확인 단추만 있는 화면을 나눠 판정하면 잠글 단추를 놓치기 때문이다. maxText 는 합친 글의 상한이다.
 */
export async function mergeFrames(
  session: CDPSession,
  top: Tree,
  value: PageValue,
  rules: SiteRules,
  maxText: number = limits.MAX_TEXT,
): Promise<InnerFrame[]> {
  const inner: InnerFrame[] = [];
  const { mergeable } = value;
  delete value.mergeable;
  if (!mergeable || !top.childFrames?.length) return inner;
  const reads: { frame: InnerFrame; page: PageValue }[] = [];
  try {
    for (const { tree, chain } of await visibleFrames(session, top, rules)) {
      const { id, loaderId } = tree.frame;
      const page = (await evaluateIn(
        session,
        id,
        pageExpression({ op: "read", inner: true, maxText }),
      )) as PageValue;
      if (!page.mergeable) return [];
      let points = page.elements.map((row) => row.at ?? null);
      for (const { id: child, parent } of chain) {
        const seen = await fromParent(session, child, parent, points);
        if (!seen) return [];
        seen.forEach(({ blocked }, index) => {
          const row = page.elements[index];
          if (!blocked || !row.pressable) return;
          row.pressable = false;
          row.blocked_by = blocked;
        });
        points = seen.map(({ at }) => at);
      }
      const number = frameNumber(id, loaderId);
      // 번호가 겹치면 어느 화면의 요소인지 알 수 없다
      if (reads.some(({ frame }) => frame.number === number)) return [];
      const frame = {
        number,
        id,
        loader: loaderId,
        url: frameUrl(tree),
        document: page.document,
        rows: page.elements,
      };
      reads.push({ frame, page });
    }
  } catch {
    // 읽는 사이 화면이 바뀌었다. 최상위 화면만 준다
    return [];
  }
  let room = limits.MAX_FRAME_ELEMENTS;
  for (const { frame, page } of reads) {
    inner.push(frame);
    const rows = page.elements.slice(0, room).map((row) => {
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
    room -= rows.length;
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
