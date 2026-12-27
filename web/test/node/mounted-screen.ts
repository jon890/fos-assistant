import { createRequire } from "node:module";
import { join } from "node:path";
import { createElement, type ReactNode } from "react";
import { loadScreenModule } from "./avatar-sheet.ts";

/**
 * 화면 부품을 브라우저 없이 실제 React 로 띄워 누르고 다시 그린다. 상태, effect, 화면이 값을 넘기는 자리까지 실제 코드가 돈다.
 *
 * <p>문서는 React 가 그리는 데 쓰는 만큼만 흉내 낸다. 배치, 색, 초점, 스크롤, 실제 이동은 없으므로 브라우저 테스트가 본다.
 * 누르기는 React 가 노드에 둔 `onClick` 을 바로 부르고, 꺼진 단추는 누르지 못해 실패한다.
 */

const WEB = join(import.meta.dirname, "../..");
const webRequire = createRequire(join(WEB, "package.json"));

class FakeNode extends EventTarget {
  childNodes: FakeNode[] = [];
  parentNode: FakeNode | null = null;
  attributes = new Map<string, string>();
  style = { setProperty() {} };
  namespaceURI = "http://www.w3.org/1999/xhtml";
  nodeName: string;
  nodeType: number;
  nodeValue = "";

  constructor(nodeType: number, nodeName: string, value = "") {
    super();
    this.nodeType = nodeType;
    this.nodeName = nodeName;
    this.nodeValue = value;
  }
  get tagName() {
    return this.nodeName;
  }
  get ownerDocument() {
    return page;
  }
  get firstChild() {
    return this.childNodes[0] ?? null;
  }
  get lastChild() {
    return this.childNodes.at(-1) ?? null;
  }
  get nextSibling(): FakeNode | null {
    const all = this.parentNode?.childNodes ?? [];
    return all[all.indexOf(this) + 1] ?? null;
  }
  get dataset() {
    return Object.fromEntries(
      [...this.attributes]
        .filter(([name]) => name.startsWith("data-"))
        .map(([name, value]) => [
          name.slice(5).replace(/-(\w)/g, (_, c: string) => c.toUpperCase()),
          value,
        ]),
    );
  }
  get textContent(): string {
    return this.nodeType === 3
      ? this.nodeValue
      : this.childNodes.map((child) => child.textContent).join("");
  }
  set textContent(value: string) {
    for (const child of this.childNodes) child.parentNode = null;
    this.childNodes = [];
    if (value) this.appendChild(new FakeNode(3, "#text", value));
  }
  setAttribute(name: string, value: unknown) {
    this.attributes.set(name.toLowerCase(), String(value));
  }
  removeAttribute(name: string) {
    this.attributes.delete(name.toLowerCase());
  }
  getAttribute(name: string) {
    return this.attributes.get(name) ?? null;
  }
  appendChild(child: FakeNode) {
    return this.insertBefore(child, null);
  }
  insertBefore(child: FakeNode, before: FakeNode | null) {
    child.parentNode?.removeChild(child);
    const at = before === null ? -1 : this.childNodes.indexOf(before);
    this.childNodes.splice(at < 0 ? this.childNodes.length : at, 0, child);
    child.parentNode = this;
    return child;
  }
  removeChild(child: FakeNode) {
    this.childNodes = this.childNodes.filter((item) => item !== child);
    child.parentNode = null;
    return child;
  }
  append(child: FakeNode) {
    this.appendChild(child);
  }
  hasChildNodes() {
    return this.childNodes.length > 0;
  }
  get parentElement() {
    return this.parentNode;
  }
  querySelector(selector: string): FakeNode | null {
    return this.querySelectorAll(selector)[0] ?? null;
  }
  contains(other: FakeNode | null): boolean {
    return (
      other !== null && (other === this || this.contains(other.parentNode))
    );
  }
  querySelectorAll(selector: string): FakeNode[] {
    const name = /^\[([\w-]+)\]$/.exec(selector)?.[1];
    if (!name) throw new Error(`${selector} 는 이 문서가 찾지 못한다`);
    return descendants(this).filter((node) => node.attributes.has(name));
  }
  focus() {}
  scrollIntoView() {}
}

class FakeDocument extends FakeNode {
  visibilityState = "visible";
  hidden = false;
  activeElement = null;
  defaultView = globalThis;
  documentElement = new FakeNode(1, "HTML");
  body = new FakeNode(1, "BODY");
  createElement(name: string) {
    return new FakeNode(1, name.toUpperCase());
  }
  createElementNS(_: string, name: string) {
    return new FakeNode(1, name);
  }
  createTextNode(value: string) {
    return new FakeNode(3, "#text", value);
  }
  createComment(value: string) {
    return new FakeNode(8, "#comment", value);
  }
}

const page = new FakeDocument(9, "#document");

function descendants(node: FakeNode): FakeNode[] {
  return node.childNodes.flatMap((child) => [child, ...descendants(child)]);
}

const events = new EventTarget();
const stored = new Map<string, string>();
const storage = {
  getItem: (key: string) => stored.get(key) ?? null,
  setItem: (key: string, value: string) => void stored.set(key, String(value)),
  removeItem: (key: string) => void stored.delete(key),
};

/** 화면에 들어온 것을 알리는 관찰자다. 테스트가 `watchers` 로 보인 것을 정한다. */
export const watchers: {
  targets: ScreenNode[];
  see(nodes: ScreenNode[], ratio: number): void;
}[] = [];
class FakeObserver {
  targets: FakeNode[] = [];
  constructor(callback: (entries: object[]) => void) {
    const { targets } = this;
    watchers.push({
      targets,
      see: (nodes, ratio) =>
        callback(
          nodes.map((target) => ({
            target,
            intersectionRatio: ratio,
            isIntersecting: ratio > 0,
          })),
        ),
    });
  }
  observe(target: FakeNode) {
    this.targets.push(target);
  }
  unobserve() {}
  disconnect() {
    this.targets.length = 0;
  }
}

Object.assign(globalThis, {
  window: globalThis,
  document: page,
  IS_REACT_ACT_ENVIRONMENT: true,
  IntersectionObserver: FakeObserver,
  ResizeObserver: FakeObserver,
  HTMLElement: FakeNode,
  HTMLIFrameElement: class {},
  getComputedStyle: () => ({ animationName: "none", display: "block" }),
  requestAnimationFrame: (run: () => void) => setImmediate(run),
  cancelAnimationFrame: (frame: NodeJS.Immediate) => clearImmediate(frame),
  matchMedia: () => ({
    matches: false,
    addEventListener() {},
    removeEventListener() {},
  }),
  addEventListener: events.addEventListener.bind(events),
  removeEventListener: events.removeEventListener.bind(events),
  dispatchEvent: events.dispatchEvent.bind(events),
});
Object.defineProperty(globalThis, "sessionStorage", {
  configurable: true,
  value: storage,
});

export type ScreenNode = FakeNode;

type Act = <T>(run: () => T | Promise<T>) => Promise<T>;
const { act } = webRequire("react") as { act: Act };
export { act };

/** 화면이 옮겨 간 주소다. `push`, `replace` 를 부른 순서대로 쌓인다. 테스트가 비운다. */
export const moves: string[] = [];
const router = {
  push: (href: string) => void moves.push(href),
  replace: (href: string) => void moves.push(href),
  refresh() {},
  prefetch() {},
};

/** 열렸을 때만 안의 것을 그리는 창이다. 실제 창은 문서의 body 에 붙어 초점과 배치를 다루므로 브라우저 테스트가 본다. */
const Root = ({ open, children }: { open?: boolean; children?: ReactNode }) =>
  open ? children : null;
const box =
  (tag: string, role?: string) =>
  ({ children, ...props }: Record<string, unknown>) =>
    createElement(
      tag,
      {
        role,
        "data-testid": props["data-testid"],
        "aria-label": props["aria-label"],
      },
      children as ReactNode,
    );
const Pass = ({ children }: { children?: ReactNode }) => children;
const windowOf = (name: string, role: string) => ({
  [name]: Root,
  [`${name}Content`]: box("div", role),
  [`${name}Header`]: box("div"),
  [`${name}Footer`]: box("div"),
  [`${name}Title`]: box("h2"),
  [`${name}Description`]: box("p"),
  [`${name}Trigger`]: Pass,
  [`${name}Close`]: Pass,
  [`${name}Cancel`]: Pass,
  [`${name}Action`]: Pass,
});
const WINDOWS = {
  sheet: windowOf("Sheet", "dialog"),
  dialog: windowOf("Dialog", "dialog"),
  "alert-dialog": windowOf("AlertDialog", "alertdialog"),
};

/** `web/` 아래의 화면 파일을 읽는다. 주소 옮기기와 링크, 창만 대역이고 나머지는 화면이 쓰는 코드 그대로다. */
export function loadMounted<T>(
  file: string,
  stubs: Record<string, unknown> = {},
): T {
  const windows = Object.entries(WINDOWS).flatMap(([name, value]) =>
    [`@/components/ui/${name}`, `../ui/${name}.tsx`, `./${name}.tsx`].map(
      (key) => [key, value],
    ),
  );
  return loadScreenModule<T>(join(WEB, file), {
    "next/navigation": {
      useRouter: () => router,
      usePathname: () => "/",
      useSearchParams: () => new URLSearchParams(),
    },
    "next/link": {
      __esModule: true,
      default: (props: Record<string, unknown>) =>
        createElement("a", { ...props, prefetch: undefined }),
    },
    ...Object.fromEntries(windows),
    ...stubs,
  });
}

/** 화면이 보낸 요청이다. */
export type Asked = { method: string; path: string; body: unknown };

/** 화면이 부르는 요청을 받아 답한다. 답이 `Response` 가 아니면 JSON 으로 준다. 테스트가 끝나면 되돌린다. */
export function answerRequests(
  t: { after(run: () => void): void },
  answer: (asked: Asked) => unknown,
): Asked[] {
  const original = globalThis.fetch;
  const all: Asked[] = [];
  globalThis.fetch = async (input, init) => {
    const asked = {
      method: init?.method ?? "GET",
      path: String(input),
      body: init?.body ? (JSON.parse(String(init.body)) as unknown) : null,
    };
    all.push(asked);
    const result = await answer(asked);
    return result instanceof Response ? result : Response.json(result);
  };
  t.after(() => {
    globalThis.fetch = original;
  });
  return all;
}

/** 밀린 약속과 그리기를 모두 마친다. 가짜 시계의 시간은 가지 않는다. */
export async function settle(): Promise<void> {
  await act(async () => {
    for (let turn = 0; turn < 20; turn += 1)
      await new Promise((done) => setImmediate(done));
  });
}

/** 띄운 화면에서 찾고 누른다. 보이는 글은 화면이 그린 순서대로 이어 붙인 것이다. */
export class Screen {
  readonly root: FakeNode;
  constructor(root: FakeNode) {
    this.root = root;
  }
  all(match: string | ((node: FakeNode) => boolean)): Screen[] {
    const test =
      typeof match === "string"
        ? (node: FakeNode) => node.getAttribute("data-testid") === match
        : match;
    return descendants(this.root)
      .filter((node) => node.nodeType === 1 && test(node))
      .map((node) => new Screen(node));
  }
  one(match: string | ((node: FakeNode) => boolean)): Screen {
    const found = this.all(match);
    if (found.length !== 1)
      throw new Error(
        `${String(match)} 가 하나가 아니라 ${found.length}개다: ${this.text}`,
      );
    return found[0]!;
  }
  tags(name: string): Screen[] {
    return this.all((node) => node.nodeName === name.toUpperCase());
  }
  role(name: string): Screen[] {
    return this.all((node) => node.getAttribute("role") === name);
  }
  buttons(text?: string | RegExp): Screen[] {
    return this.tags("button").filter(
      (button) =>
        text === undefined ||
        (typeof text === "string"
          ? button.text === text
          : text.test(button.text)),
    );
  }
  links(text: string): Screen[] {
    return this.tags("a").filter((link) => link.text === text);
  }
  get text(): string {
    return this.root.textContent.replace(/\s+/g, " ").trim();
  }
  get disabled(): boolean {
    return this.root.attributes.has("disabled");
  }
  attr(name: string): string | null {
    return this.root.getAttribute(name);
  }
  /** 누르고 그 결과가 다 그려질 때까지 기다린다. */
  async click(text?: string | RegExp): Promise<void> {
    if (text !== undefined) {
      const found = this.buttons(text);
      if (found.length !== 1)
        throw new Error(`「${text}」 단추가 ${found.length}개다: ${this.text}`);
      return found[0]!.click();
    }
    if (this.disabled) throw new Error(`「${this.text}」 단추가 꺼져 있다`);
    const key = Object.keys(this.root).find((name) =>
      name.startsWith("__reactProps$"),
    )!;
    const { onClick, onMouseDown } = (
      this.root as unknown as Record<
        string,
        Partial<Record<"onClick" | "onMouseDown", (event: object) => void>>
      >
    )[key]!;
    // 탭은 눌러 내리는 순간 바뀐다.
    const press = onClick ?? onMouseDown;
    if (!press) throw new Error(`「${this.text}」 은 누를 수 없다`);
    await act(() =>
      press({
        button: 0,
        ctrlKey: false,
        preventDefault() {},
        stopPropagation() {},
      }),
    );
    await settle();
  }
  /** 하나뿐인 양식을 `times` 번 잇달아 보내고 그 결과가 다 그려질 때까지 기다린다. */
  async submit(times = 1): Promise<void> {
    const form = this.one((node) => node.nodeName === "FORM").root;
    const key = Object.keys(form).find((name) =>
      name.startsWith("__reactProps$"),
    )!;
    const { onSubmit } = (
      form as unknown as Record<string, { onSubmit(event: object): void }>
    )[key]!;
    await act(() => {
      for (let press = 0; press < times; press += 1)
        onSubmit({ preventDefault() {}, currentTarget: null });
    });
    await settle();
  }
}

/** 부품을 띄우고 첫 요청의 답까지 그린다. 테스트가 끝나면 치운다. */
export async function mount(
  t: { after(run: () => Promise<void>): void },
  node: ReactNode,
): Promise<Screen & { again(next: ReactNode): Promise<void> }> {
  const { createRoot } = webRequire("react-dom/client") as {
    createRoot(at: FakeNode): {
      render(node: ReactNode): void;
      unmount(): void;
    };
  };
  const at = new FakeNode(1, "DIV");
  const root = createRoot(at);
  await act(() => root.render(node));
  await settle();
  t.after(() => act(() => root.unmount()));
  return Object.assign(new Screen(at), {
    async again(next: ReactNode) {
      await act(() => root.render(next));
      await settle();
    },
  });
}

/** 화면 밖에서 온 사건을 알리고 다시 그린다. */
export async function announce(
  name: string,
  target: "window" | "document" = "window",
) {
  await act(() => {
    (target === "window" ? events : page).dispatchEvent(new Event(name));
  });
  await settle();
}

/** 다른 앱이나 탭으로 가려졌는지다. */
export async function setVisible(visible: boolean) {
  page.visibilityState = visible ? "visible" : "hidden";
  await announce("visibilitychange", "document");
}

/** 가짜 시계를 앞당기고 그 사이 온 답까지 그린다. */
export async function pass(
  t: { mock: { timers: { tick(ms: number): void } } },
  ms: number,
) {
  await act(() => t.mock.timers.tick(ms));
  await settle();
}
