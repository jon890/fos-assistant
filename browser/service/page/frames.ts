// 같은 등록 도메인의 끼워진 화면을 최상위 화면과 함께 읽는다(docs/features/browser/assistant-login/design.md 의 "화면 읽기").
// 끼워진 화면의 요소 번호는 f<화면 번호>e<번호> 다. 화면 번호는 그 화면의 문서 식별값에서 만들어, 화면이 새로 열리면 앞 번호가 맞지 않는다.
// 로그인 요약(login-page.ts)이 담는 화면과 같은 차례로 앞의 몇 개만 읽는다. 로그인 화면인지 보지 못한 화면의 단추를 비서에게 열지 않는다.

import { filledValues } from "../act/filled-values.ts";
import type { CDPSession, Protocol } from "playwright-core";
import { pageExpression } from "./page-read.ts";
import { sha256Hex } from "../server/protocol.ts";
import { limits } from "./read-values.ts";
import { screenParts } from "./screen-parts.ts";
import { allowSite, type SiteRules } from "../server/sites.ts";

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
  /** 승인한 구매의 탭에서 합친 화면의 번호다. 제출 직전에 Control Plane 이 앞서 읽은 것과 비교한다. */
  frames?: number[];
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
const RELAXED = ["free_click", "click_key", "expanded"];
/** 승인한 구매에서 끼워진 칸이 비밀 칸인지 보는 이름이다. 칸의 이름표가 바깥 화면에 있을 수 있어 최상위 칸의 이름 판정보다 넓게 본다. */
const GUARDED =
  /비밀\s*번호|패스워드|암호(?!화)|인증\s*(?:번호|코드)|보안\s*(?:번호|코드)|핀\s*번호|(?:카드|계좌|주민(?:\s*등록)?)\s*번호|유효\s*기간|\bpin\b|\bpw\b|cv[cv]|\botp\b|one-time-code|\bcc-|pass(?:word|code|wd)|pwd|verification.?code|card.?(?:no|num)|acc(?:(?:oun)?t)?.?(?:no|num)/i;
/** 이름이 숫자 한 글자이거나 빈 단추가 끼워진 화면에 이만큼 있으면 키패드로 본다. */
const MIN_KEYS = 10;

/** 끼워진 화면의 번호다. 같은 화면이라도 문서가 새로 열리면 달라진다. 승인한 구매의 탭에서는 loader 에 주소를 이어 줘 주소만 바뀌어도 달라진다. */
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

/** 부모 문서에서 끼워진 화면을 가리키는 이름과 바로 둘레의 짧은 글이다. 칸 하나만 담은 화면은 이름표가 부모에 있다. */
function ownerNames(this: Element): string[] {
  // @ts-expect-error 이 자리에 공통 판정 함수의 글을 끼워 넣는다
  const { dom } = SCREEN_PARTS();
  const FIELDS = "input,select,textarea,iframe,frame";
  const texts = ["title", "aria-label", "name", "id"].map((each) =>
    dom.attr(this, each),
  );
  for (const id of (dom.attr(this, "aria-labelledby") || "").split(/\s+/))
    texts.push(id && document.getElementById(id)?.textContent);
  const before = dom.get(this, "previousSibling");
  const beside = dom.previous(this);
  const near = [
    before?.nodeType === 3 && dom.content(before),
    // 앞 요소가 다른 칸이나 화면을 담았으면 그 글은 그쪽의 이름표다
    beside &&
      !dom.matches(beside, FIELDS) &&
      !dom.one(beside, FIELDS) &&
      dom.text(beside),
  ];
  let area = dom.parent(this);
  while (area && !(dom.text(area) || "").trim()) area = dom.parent(area);
  // 다른 칸이나 화면도 담은 묶음의 글은 어느 쪽의 이름표인지 알 수 없다
  if (area && dom.all(area, FIELDS).length === 1) near.push(dom.text(area));
  const short = near.filter((text) => text && text.trim().length <= 40);
  return [...texts, ...short].filter(Boolean);
}
const parentSource = (
  work: (...args: never[]) => unknown,
) => `function (points) {
  const SCREEN_PARTS = ${screenParts.toString()};
  return (${work.toString()}).call(this, points);
}`;
const outsideSource = parentSource(outside);
const ownerSource = parentSource(ownerNames);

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
  session: CDPSession,
  frameId: string,
  parentId: string,
  functionDeclaration: string,
  value: Point[] = [],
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
      arguments: [{ value }],
      returnByValue: true,
    });
    if (reply.exceptionDetails) throw new Error("frame_changed");
    return reply.result.value;
  } finally {
    await session.send("Runtime.releaseObject", { objectId: object.objectId });
  }
}

const fromParent = async (
  session: CDPSession,
  frameId: string,
  parentId: string,
  points: Point[],
): Promise<ReturnType<typeof outside>> =>
  onOwner(session, frameId, parentId, outsideSource, points);

/** 부모 문서가 비밀 칸이라고 적은 화면인가. */
const guardedOwner = async (
  session: CDPSession,
  { id, parent }: { id: string; parent: string },
) =>
  (
    (await onOwner(session, id, parent, ownerSource)) as ReturnType<
      typeof ownerNames
    >
  ).some((name) => GUARDED.test(name));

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
 * 안까지 보지 않는다. 승인한 구매의 탭에서는 비밀 칸을 담았다고 적힌 화면도 보지 않는다.
 */
async function visibleFrames(
  session: CDPSession,
  top: Tree,
  rules: SiteRules,
  purchaseAssigned: boolean,
) {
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
      if (purchaseAssigned && (await guardedOwner(session, link))) continue;
      const chain = [link, ...above];
      found.push({ tree, chain });
      await visit(tree, chain);
    }
  };
  await visit(top, []);
  return found;
}

const secretIn = (rows: Row[]) => rows.some((row) => row.reason === "secret");

/**
 * 승인한 구매에서 합칠 화면들에 키패드가 있는가. 비밀 칸과 키, 안내가 서로 다른 화면에 있으면 화면마다의 판정이 놓치므로 모아서 본다. 요소를
 * 만든 방법은 보지 않고, 확실하지 않으면 키패드로 본다.
 */
function keypadAmong(top: Row[], frames: Row[][]): boolean {
  const keys = frames.map((rows) =>
    rows.filter(
      (row) =>
        (row.kind === "button" || row.kind === "link") &&
        /^\d?$/.test(String(row.label).trim()),
    ),
  );
  return (
    keys.flat().length >= MIN_KEYS ||
    keys.some(
      (each, index) =>
        (each.length > 1 || each.some((row) => row.label !== "")) &&
        [top, ...frames.filter((_, at) => at !== index)].some(secretIn),
    )
  );
}

/** 승인한 구매에서 합칠 칸이 비밀 칸이거나 이름을 알 수 없으면 사람 몫으로 바꾼다. */
function guardField(row: Row) {
  const { names } = row as { names?: string[] };
  delete row.names;
  if (!names || (row.label && !names.some((name) => GUARDED.test(name))))
    return;
  row.human_only = true;
  row.reason = "secret";
  row.effect = "locked";
  row.value_withheld = true;
  delete row.delegatable;
}

/**
 * 최상위 화면의 읽기 값에 끼워진 화면의 글과 요소를 더한다. 어느 화면이든 결제, 주문, 이체, 인증 신호가 있거나 읽지 못한 화면이 있으면 더하지
 * 않는다. 바깥에 이체 금액이 있고 안쪽에 확인 단추만 있는 화면을 나눠 판정하면 잠글 단추를 놓치기 때문이다. maxText 는 합친 글의 상한이다.
 *
 * <p>purchaseAssigned 는 Control Plane 이 승인한 구매의 탭이라고 확인한 읽기와 조작에서만 참이다. 그때는 주문서와 결제 화면도 합치고 구매로 누를 수
 * 있는 표시(delegatable)를 남긴다. 이체, 인증, 키패드가 있으면 그때도 더하지 않는다.
 */
export async function mergeFrames(
  session: CDPSession,
  top: Tree,
  value: PageValue,
  rules: SiteRules,
  maxText: number = limits.MAX_TEXT,
  purchaseAssigned = false,
): Promise<InnerFrame[]> {
  const inner: InnerFrame[] = [];
  const { mergeable } = value;
  delete value.mergeable;
  if (!mergeable || !top.childFrames?.length) return inner;
  const reads: { frame: InnerFrame; page: PageValue }[] = [];
  try {
    for (const { tree, chain } of await visibleFrames(
      session,
      top,
      rules,
      purchaseAssigned,
    )) {
      const { id, loaderId } = tree.frame;
      const page = (await evaluateIn(
        session,
        id,
        pageExpression({ op: "read", inner: true, maxText, purchaseAssigned }),
      )) as PageValue;
      if (!page.mergeable) return [];
      if (purchaseAssigned) page.elements.forEach(guardField);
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
      const url = frameUrl(tree);
      const number = frameNumber(
        id,
        purchaseAssigned ? `${loaderId}\n${url}` : loaderId,
      );
      // 번호가 겹치면 어느 화면의 요소인지 알 수 없다
      if (reads.some(({ frame }) => frame.number === number)) return [];
      const frame = {
        number,
        id,
        loader: loaderId,
        url,
        document: page.document,
        rows: page.elements,
      };
      reads.push({ frame, page });
    }
  } catch {
    // 읽는 사이 화면이 바뀌었다. 최상위 화면만 준다
    return [];
  }
  if (
    purchaseAssigned &&
    keypadAmong(
      value.elements,
      reads.map(({ page }) => page.elements),
    )
  )
    return [];
  if (purchaseAssigned) value.frames = reads.map(({ frame }) => frame.number);
  let room = limits.MAX_FRAME_ELEMENTS;
  for (const { frame, page } of reads) {
    inner.push(frame);
    const rows = page.elements.slice(0, room).map((row) => {
      const copy: Row = { ...row, ref: `f${frame.number}${row.ref}` };
      delete copy.at;
      for (const name of RELAXED) delete copy[name];
      if (!purchaseAssigned) delete copy.delegatable;
      // 무엇을 골랐는지는 주지 않고 골랐는지만 알린다. 체크 칸의 checked 는 켜졌는지만 뜻해 그대로 준다.
      // 승인한 구매의 탭에서는 고른 결제 수단을 승인한 것과 비교하도록 비밀 칸이 아니면 알린다
      if (!purchaseAssigned || copy.value_withheld) {
        delete copy.selected;
        if (copy.radio) delete copy.checked;
      }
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
