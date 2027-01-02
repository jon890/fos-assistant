import { filledValues } from "../act/filled-values.ts";
import { setTimeout as pause } from "node:timers/promises";
import type { CDPSession, Page } from "playwright-core";
import { loginForm } from "./login-form.ts";
import { loginScreenSource } from "./login-screen.ts";
import {
  allowed,
  type DocumentId,
  type LoginRequest,
  type Picked,
} from "./login-request.ts";
import { originOf, wholeTree } from "../page/frame-tree.ts";
import { frameNumber, frameRef } from "../page/frames.ts";
import { sha256Hex } from "../server/protocol.ts";
import { ScreenFailure, allowSite } from "../server/sites.ts";

export function check(ok: unknown): asserts ok {
  if (!ok) throw new ScreenFailure("page_changed");
}
export type ElementInfo = Picked & {
  tag: string;
  label: string;
  type: string;
  role: string;
  name: string;
  id: string;
  autocomplete: string;
  disabled: boolean;
  readOnly: boolean;
  formIdentity: string | null;
  options?: string[];
  basic?: string;
};
type FrameTree = {
  frame: {
    id: string;
    parentId?: string;
    loaderId: string;
    url: string;
    urlFragment?: string;
  };
  childFrames?: FrameTree[];
  /** 다른 렌더러의 화면이면 그 화면의 세션이다. */
  own?: CDPSession;
  session?: CDPSession;
};
type Point = { x: number; y: number };
type Doc = {
  document: DocumentId;
  /** 이 문서를 읽은 세션이다. 다른 렌더러의 화면이면 창의 세션과 다르다. */
  session: CDPSession;
  context: number;
  form: {
    fields: { kind: string; n: number }[];
    newPassword: boolean;
    passwords: number;
    marked: boolean;
  };
  screen: {
    elements: ElementInfo[];
    authFields?: number[];
    authControls?: number[];
    refs?: { ref: string; n: number }[];
  };
};
const worldName = "fos-login";
const maxDocuments = 32;
/** 사이트 이름과 제목을 자르는 글자 수다. */
const MAX_NAME = 256;

// 격리된 실행 공간의 최상위 문서 머리에서 표시 후보만 읽는다.
function readSiteDisplay(url: string) {
  if (window !== window.top || location.href !== url) return null;
  const head = document.head;
  const pageUrl = new URL(url);
  pageUrl.hash = "";
  const text = (value: string | null | undefined) => value?.trim() || null;
  let siteName: string | null = null;
  const iconUrls = new Set<string>();
  for (const meta of head?.querySelectorAll("meta[property], meta[name]") ??
    []) {
    const key = meta.getAttribute("property") ?? meta.getAttribute("name");
    if (key?.toLowerCase() !== "og:site_name") continue;
    siteName = text(meta.getAttribute("content"));
    if (siteName !== null) break;
  }
  for (const link of head?.querySelectorAll("link[rel][href]") ?? []) {
    if (!link.getAttribute("rel")?.toLowerCase().split(/\s+/).includes("icon"))
      continue;
    const href = link.getAttribute("href")?.trim();
    if (!href) continue;
    try {
      const icon = new URL(href, document.baseURI);
      if (icon.protocol !== "https:" || icon.username || icon.password)
        continue;
      icon.hash = "";
      if (icon.href === pageUrl.href || icon.href.length > 2_048) continue;
      iconUrls.add(icon.href);
      if (iconUrls.size === 3) break;
    } catch {
      // 주소가 아닌 링크는 다음 후보를 본다.
    }
  }
  return {
    siteName,
    title: text(head?.querySelector("title")?.textContent),
    iconUrls: [...iconUrls],
  };
}

// 부모 문서에서 프레임의 실제 위치와 가림을 확인한다. 좌표 환산이 불분명한 변환은 거절한다.
function owner(this: HTMLIFrameElement, point?: Point, focus?: boolean) {
  if (point) this.scrollIntoView({ block: "center", behavior: "instant" });
  const rect = this.getBoundingClientRect();
  if (
    !(this instanceof HTMLIFrameElement) ||
    !this.checkVisibility({
      opacityProperty: true,
      visibilityProperty: true,
    }) ||
    this.closest("[aria-hidden=true]") ||
    rect.width <= 0 ||
    rect.height <= 0
  )
    return null;
  if (!point) return true;
  if (
    Math.abs(rect.width - this.offsetWidth) > 1 ||
    Math.abs(rect.height - this.offsetHeight) > 1 ||
    (focus && document.activeElement !== this)
  )
    return null;
  const x = rect.left + this.clientLeft + point.x,
    y = rect.top + this.clientTop + point.y;
  return document.elementFromPoint(x, y) === this ? { x, y } : null;
}

// 고정 함수만 실행하고 선택지와 명령은 CDP 인자로만 전달한다.
export async function invoke(
  session: CDPSession,
  context: number,
  fn: string | ((...args: never[]) => unknown),
  ...args: unknown[]
) {
  const reply = await session.send("Runtime.callFunctionOn", {
    executionContextId: context,
    functionDeclaration: fn.toString(),
    arguments: args.map((value) => ({ value })),
    returnByValue: true,
  });
  check(!reply.exceptionDetails);
  return reply.result.value;
}

function documentRead(input, form, screen) {
  if (
    location.href !== input.url ||
    (window === window.top) !== input.top ||
    location.origin !== self.origin
  )
    return null;
  const state = form(null);
  if (input.formOnly) return { form: state, screen: { elements: [] } };
  const digest = screen(input);
  // 판정 식은 읽기 전용 칸을 빼지만 비밀번호 중복 검사는 보이는 칸 전체에서 한다.
  const visiblePasswords = Array.from(
    document.querySelectorAll("input[type=password]"),
  ).filter(
    (el) =>
      el.checkVisibility({ visibilityProperty: true }) &&
      el.getClientRects().length,
  );
  state.passwords = visiblePasswords.length;
  if (visiblePasswords.some((el) => /new-password/i.test(el.autocomplete)))
    state.newPassword = true;
  const ids = globalThis.__fosLoginIds;
  for (const [input, kind] of form({ op: "basic" })) {
    const el = digest.elements.find((el) => el.identity === ids?.get(input));
    if (el) el.basic = kind;
  }
  const selects = digest.elements.filter((el) => el.tag === "select");
  const { options, cuts } = screen({
    op: "options",
    ns: selects.map((el) => el.n),
    tail: input.tail,
  });
  if (cuts) digest.cuts.push(...cuts);
  for (const el of selects) el.options = options[el.n];
  return { form: state, screen: digest };
}
const readFunction =
  "function(input){return (" +
  documentRead.toString() +
  ")(input," +
  loginForm.toString() +
  "," +
  loginScreenSource +
  ")}";

const sameDocument = (now: DocumentId, was?: DocumentId) =>
  now.id === was?.id &&
  now.parent === was.parent &&
  now.loader === was.loader &&
  now.url === was.url &&
  now.timeOrigin === was.timeOrigin;

export class LoginPage {
  readonly session: CDPSession;
  readonly signal: AbortSignal;
  readonly request: LoginRequest;
  readonly keeping: Set<string>;
  readonly drop: () => Promise<void>;
  docs: Doc[] = [];
  private truncated = false;
  private modelRead = false;
  /** 있으면 다른 렌더러의 끼워진 화면도 읽는다. 비서의 조작을 판정하는 읽기만 준다. 값 넣기와 누르기는 창의 세션으로만 한다. */
  private readonly whole?: Page;
  constructor(
    session: CDPSession,
    signal: AbortSignal,
    r: LoginRequest,
    keeping: Set<string>,
    drop: () => Promise<void>,
    whole?: Page,
  ) {
    this.whole = whole;
    this.session = session;
    this.signal = signal;
    this.request = r;
    this.keeping = keeping;
    this.drop = drop;
  }
  get top() {
    return this.docs[0];
  }
  get target() {
    const doc = this.docs.find((d) => d.document.id === this.request.frameId);
    check(doc);
    return doc;
  }
  get documents() {
    return this.docs.map((d) => d.document);
  }
  result() {
    // 실제 조작을 확인한 화면은 모델이 읽는 결과로 내보내지 않는다.
    check(this.modelRead);
    return {
      documents: this.documents,
      frames: this.docs.map(({ document, form, screen }) => ({
        frameId: document.id,
        form,
        screen,
      })),
    };
  }
  async owner(frameId: string, parent: Doc, point?: Point, focus = false) {
    const { session } = parent;
    const { backendNodeId } = await session.send("DOM.getFrameOwner", {
      frameId,
    });
    const { object } = await session.send("DOM.resolveNode", {
      backendNodeId,
      executionContextId: parent.context,
    });
    check(object.objectId);
    try {
      const reply = await session.send("Runtime.callFunctionOn", {
        objectId: object.objectId,
        functionDeclaration: owner.toString(),
        arguments: [{ value: point }, { value: focus }],
        returnByValue: true,
      });
      check(!reply.exceptionDetails);
      return reply.result.value;
    } finally {
      await session.send("Runtime.releaseObject", {
        objectId: object.objectId,
      });
    }
  }
  // 광고가 문서를 바꾸는 순간에 걸리면 읽지 못한다. 문서를 빼지 않고 전부 다시 읽으며, 끝내 읽지 못하면 거절한다.
  // 간편인증과 결제 창은 바뀐 화면에 이어서 넣지 않도록 다시 읽지 않는다.
  async read(anchors?: number[], httpRead = false, actionCheck = false) {
    this.modelRead = false;
    const { purpose } = this.request;
    const once = purpose === "auth" || purpose === "payment";
    for (let left = once ? 0 : 5; ; left--) {
      try {
        const read = await this.readOnce(anchors, httpRead, actionCheck);
        this.modelRead = !actionCheck && !anchors;
        return read;
      } catch (error) {
        const changed =
          !(error instanceof ScreenFailure) || error.code === "page_changed";
        if (!left || !changed || this.signal.aborted) throw error;
        await pause(50, undefined, { signal: this.signal });
      }
    }
  }
  private async readOnce(
    anchors?: number[],
    httpRead = false,
    actionCheck = false,
  ) {
    this.signal.throwIfAborted();
    this.truncated = false;
    const r = this.request;
    const docs: Doc[] = [];
    const visit = async (tree: FrameTree, parent?: Doc) => {
      if (docs.length >= maxDocuments) {
        this.truncated = true;
        return;
      }
      const { id, parentId, loaderId, urlFragment } = tree.frame;
      const url = tree.frame.url + (urlFragment ?? "");
      check(parentId === parent?.document.id);
      if (!r.site) {
        allowSite(url, { ownedSites: [] });
        const parsed = new URL(url);
        if (
          (!httpRead && parsed.protocol !== "https:") ||
          parsed.username ||
          parsed.password
        )
          throw new ScreenFailure("blocked_site");
      } else {
        try {
          const host = allowed(url, r, docs[0]?.document.url, httpRead);
          if (!parent) check(host === r.host);
        } catch (e) {
          if (parent) return;
          throw e;
        }
      }
      if (parent && !(await this.owner(id, parent))) return;
      const session = tree.session ?? this.session;
      const { executionContextId: context } = await session.send(
        "Page.createIsolatedWorld",
        { frameId: id, worldName },
      );
      // 비서가 읽지 않는 화면은 비서의 조작을 판정하는 읽기도 읽지 않는다
      if (parent && this.whole) {
        const origin = await invoke(session, context, () => self.origin);
        if (originOf(url, origin) === "opaque") return;
      }
      // 끼워진 화면의 번호(f<화면>e<번호>)는 그 화면에만 그 화면 안의 번호로 넘긴다
      const number = parent && frameNumber(id, loaderId);
      const own = (refs?: string[]) =>
        refs?.flatMap((ref) => {
          const framed = frameRef(ref);
          return !framed ? [ref] : framed.number === number ? [framed.ref] : [];
        });
      const input = {
        op: "digest",
        tail: filledValues.tail,
        url,
        top: !parent,
        pin: new URL(url).protocol === "https:",
        formOnly: !r.site,
        refs: own(r.refs),
        authRefs: own(r.authRefs),
        appRefs: own(r.appRefs),
        anchorNumbers: id === r.frameId ? anchors : undefined,
        actionCheck,
      };
      const reply = await session.send("Runtime.callFunctionOn", {
        executionContextId: context,
        functionDeclaration: readFunction,
        arguments: [{ value: input }],
        returnByValue: true,
      });
      check(!reply.exceptionDetails && reply.result.value);
      const { form } = reply.result.value;
      const screen = filledValues.whole(reply.result.value.screen);
      // 판정만 읽을 때(formOnly)는 번호 대응이 없다
      screen.refs = screen.refs?.flatMap(({ ref, n }) =>
        [ref, `f${number}${ref}`]
          .filter((each) => r.refs?.includes(each))
          .map((each) => ({ ref: each, n })),
      );
      const document = {
        id,
        parent: parentId ?? null,
        url,
        timeOrigin: form.timeOrigin,
        loader: loaderId,
      };
      for (const el of screen.elements) {
        el.signature = sha256Hex(
          JSON.stringify([
            el.tag,
            el.type,
            el.role,
            el.name,
            el.id,
            el.autocomplete,
            el.label,
            el.href,
            el.form,
          ]),
        );
      }
      if (r.appRefs) {
        screen.apps = screen.refs
          .filter(({ ref }) => r.appRefs!.includes(ref))
          .flatMap(({ ref, n }) => {
            const el = screen.elements.find(
              (e) => e.n === n && !e.disabled && e.label,
            );
            return el
              ? [
                  {
                    ref,
                    n,
                    label: el.label,
                    signature: el.signature,
                    identity: el.identity,
                  },
                ]
              : [];
          });
      }
      const doc = { document, session, context, form, screen };
      docs.push(doc);
      if (r.site)
        for (const child of tree.childFrames ?? [])
          if (child.own && !far) later.push([child, doc]);
          else if (child.own) await visitOwn(child, doc);
          else await visit(child, doc);
    };
    // 다른 렌더러의 화면 하나를 읽지 못해도 나머지로 판정한다. 그 화면의 요소를 노리는 조작은 아래에서 거절한다
    const visitOwn = (child: FrameTree, parent: Doc) =>
      visit(child, parent).catch(() => void (lost = true));
    // 비서의 읽기(frames.ts)와 같이 같은 렌더러의 화면을 먼저 담고 다른 렌더러의 화면을 뒤에 담는다
    const later: [FrameTree, Doc][] = [];
    let far = false;
    const { frameTree } = await this.session.send("Page.getFrameTree");
    let tree: FrameTree = frameTree;
    let lost = false;
    if (this.whole && r.site) {
      const whole = await wholeTree(this.whole, this.session, frameTree);
      tree = whole.tree;
      lost = whole.apart.some(({ why }) => why === "loading");
    }
    await visit(tree);
    far = true;
    for (const [child, parent] of later) await visitOwn(child, parent);
    // 읽지 못한 화면의 요소를 누르려는 판정이면 로그인 화면이 아니라고 답할 수 없다
    if (lost) {
      const numbers = docs.map(({ document: { id, loader } }) =>
        frameNumber(id, loader),
      );
      check(
        (r.refs ?? []).every((ref) => {
          const framed = frameRef(ref);
          return !framed || numbers.includes(framed.number);
        }),
      );
    }
    this.docs = docs;
    return this;
  }
  async verify(anchors?: number[]) {
    // 조작 확인에서만 실제 선택지의 켜짐과 누를 수 있는지를 읽는다. 이 읽기는 result() 로 전달하지 않는다.
    await this.read(anchors, false, true);
    const expected = this.request.documents;
    check(!this.truncated);
    if (this.request.purpose === "login") {
      // 광고처럼 대상과 상관없는 하위 문서는 바뀌어도 된다. 대상 문서부터 최상위까지는 읽었을 때 그대로여야 한다.
      let current: DocumentId | undefined = this.target.document;
      for (;;) {
        check(
          sameDocument(
            current,
            expected.find((e) => e.id === current!.id),
          ),
        );
        if (!current.parent) break;
        const { parent }: DocumentId = current;
        current = this.docs.find((d) => d.document.id === parent)?.document;
        check(current);
      }
      check(current.id === expected[0].id);
    } else {
      check(
        this.docs.length === expected.length &&
          this.docs.every(({ document }, i) =>
            sameDocument(document, expected[i]),
          ),
      );
    }
    return this;
  }
  async siteDisplay() {
    this.signal.throwIfAborted();
    const { frameTree } = await this.session.send("Page.getFrameTree");
    const { id, loaderId } = frameTree.frame;
    const url = frameTree.frame.url + (frameTree.frame.urlFragment ?? "");
    if (allowed(url, this.request) !== this.request.host)
      throw new ScreenFailure("blocked_site");
    const { executionContextId } = await this.session.send(
      "Page.createIsolatedWorld",
      { frameId: id, worldName: worldName + "-display" },
    );
    const result = await invoke(
      this.session,
      executionContextId,
      readSiteDisplay,
      url,
    );
    check(result);
    const after = (await this.session.send("Page.getFrameTree")).frameTree
      .frame;
    check(
      after.id === id &&
        after.loaderId === loaderId &&
        after.url + (after.urlFragment ?? "") === url,
    );
    this.signal.throwIfAborted();
    // 자르기 전에 가린다. 화면에서 자르면 자른 자리에 걸친 값이 조각으로 남는다
    const short = (text: string | null) =>
      text &&
      Array.from(filledValues.mask({ text }).text).slice(0, MAX_NAME).join("");
    return {
      ...result,
      siteName: short(result.siteName),
      title: short(result.title),
    };
  }
  find(p: Picked) {
    const el = this.target.screen.elements.find((e) => e.n === p.n);
    check(
      el &&
        el.identity === p.identity &&
        el.signature === p.signature &&
        !el.disabled,
    );
    return el;
  }
  // 첫 확인 뒤 번호가 밀려도 같은 문서의 같은 노드와 서명만 계속 쓴다.
  rebind(p: Picked) {
    const el = this.target.screen.elements.find(
      (e) =>
        e.identity === p.identity && e.signature === p.signature && !e.disabled,
    );
    check(el);
    p.n = el.n;
  }
  async command(el: ElementInfo, op: string, more = {}) {
    this.signal.throwIfAborted();
    const doc = this.target;
    const result = await invoke(this.session, doc.context, loginScreenSource, {
      ...el,
      op,
      origin: doc.document.timeOrigin,
      ...more,
    });
    check(result?.ok);
    return result;
  }
  async point(el: ElementInfo, focus = false, located?: Point) {
    let doc = this.target;
    let point = located ?? (await this.command(el, "locate"));
    while (doc.document.parent) {
      const parent = this.docs.find(
        (p) => p.document.id === doc.document.parent,
      )!;
      point = await this.owner(doc.document.id, parent, point, focus);
      check(point);
      doc = parent;
    }
    check(Number.isFinite(point.x) && Number.isFinite(point.y));
    return { x: point.x, y: point.y };
  }
  /** @param pressing 누르는 명령을 보내기 직전에 부른다. 부른 뒤의 실패는 눌렸는지 알 수 없다 */
  async click(
    el: ElementInfo,
    located?: Point,
    pressing?: () => void | Promise<void>,
  ) {
    const point = await this.point(el, false, located);
    this.signal.throwIfAborted();
    await pressing?.();
    this.signal.throwIfAborted();
    await this.session.send("Input.dispatchMouseEvent", {
      ...point,
      type: "mousePressed",
      button: "left",
      clickCount: 1,
    });
    await this.session.send("Input.dispatchMouseEvent", {
      ...point,
      type: "mouseReleased",
      button: "left",
      clickCount: 1,
    });
  }
  async picture() {
    await this.verify();
    check(this.target === this.top);
    const el = this.find(this.request.target);
    const { x, y, width, height, viewWidth, viewHeight } = await this.command(
      el,
      "box",
    );
    check(
      ["img", "canvas"].includes(el.tag) &&
        width * height < (viewWidth * viewHeight) / 2,
    );
    await this.point(el);
    const { data } = await this.session.send("Page.captureScreenshot", {
      format: "png",
      clip: { x, y, width, height, scale: 1 },
      captureBeyondViewport: false,
    });
    await this.verify();
    const after = await this.command(this.find(el), "box");
    check(
      data.length > 0 &&
        data.length <= 200000 &&
        x === after.x &&
        y === after.y &&
        width === after.width &&
        height === after.height,
    );
    return { picture: "data:image/png;base64," + data };
  }
}
