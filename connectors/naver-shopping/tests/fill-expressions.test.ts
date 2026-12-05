import { expect, test } from "bun:test";
import {
  EXPRESSIONS,
  OPEN_OPTION_LISTS,
  ORDER_SHEET_AMOUNT,
} from "../src/expressions.ts";
import { ORDER_SHEET, PRODUCT_OPTION_BUTTON } from "../src/fields.ts";

/** 합성 요소. 실제 네이버 화면이 아니다. 고르는 선택자 글로만 찾는다. */
type El = {
  text?: string;
  hidden?: boolean;
  matches: string[];
  disabled?: boolean;
  value?: string;
  clicked?: number;
  children?: El[];
  /** `aria-controls` 값. 이 id 로 `getElementById` 가 찾는다. */
  controls?: string;
  id?: string;
  /** 부모 요소. `parentElement` 로 올라간다. */
  parent?: El;
  /** 그 밖의 속성(`alt`, `aria-checked`). */
  attrs?: Record<string, string>;
  /** `disabled` 속성. */
  blocked?: boolean;
  /** 누르면 `aria-checked="true"` 가 된다(radio 칩). */
  checkOnClick?: boolean;
};

function el(spec: Partial<El> & { matches: string[] }): El {
  return { clicked: 0, children: [], ...spec };
}

/** 합성 `document`, `location` 으로 식이나 함수 선언을 돌린다. */
function run(
  source: string,
  page: { host: string; path?: string; elements: El[] },
  args: unknown[] = [],
) {
  const wrap = (e: El): any => ({
    textContent: e.text ?? "",
    getBoundingClientRect: () => ({
      width: e.hidden ? 0 : 10,
      height: e.hidden ? 0 : 10,
    }),
    get disabled() {
      return e.blocked === true;
    },
    getAttribute: (name: string) =>
      e.attrs?.[name] !== undefined
        ? e.attrs[name]
        : name === "aria-disabled" && e.disabled
          ? "true"
          : name === "aria-controls"
            ? (e.controls ?? null)
            : null,
    querySelector: (selector: string) => {
      const found = (e.children ?? []).find((c) =>
        c.matches.includes(selector),
      );
      return found ? wrap(found) : null;
    },
    click: () => {
      e.clicked = (e.clicked ?? 0) + 1;
      if (e.checkOnClick) e.attrs = { ...e.attrs, "aria-checked": "true" };
    },
    get parentElement() {
      return e.parent ? wrap(e.parent) : null;
    },
    closest: (selector: string) => {
      // 자기와 조상 가운데 선택자에 맞는 가장 가까운 것.
      for (let a: El | undefined = e; a; a = a.parent)
        if (a.matches.includes(selector)) return wrap(a);
      return null;
    },
    // 후손 전체에서 찾는다(실제 DOM 과 같다).
    querySelectorAll: (selector: string) => {
      const out: El[] = [];
      const walk = (n: El) => {
        for (const c of n.children ?? []) {
          if (c.matches.includes(selector)) out.push(c);
          walk(c);
        }
      };
      walk(e);
      return out.map(wrap);
    },
    get value() {
      return e.value ?? "";
    },
    set value(v: string) {
      e.value = v;
    },
    dispatchEvent: () => true,
    _el: e,
  });
  const document = {
    querySelectorAll: (selector: string) =>
      page.elements.filter((e) => e.matches.includes(selector)).map(wrap),
    querySelector: (selector: string) => {
      const found = page.elements.find((e) => e.matches.includes(selector));
      return found ? wrap(found) : null;
    },
    getElementById: (id: string) => {
      const found = page.elements.find((e) => e.id === id);
      return found ? wrap(found) : null;
    },
  };
  const location = { hostname: page.host, pathname: page.path ?? "/" };
  const getComputedStyle = () => ({ visibility: "visible" });
  class HTMLInputElement {}
  Object.defineProperty(HTMLInputElement.prototype, "value", {
    set(this: { value: string }, v: string) {
      (this as any)._el.value = v;
    },
  });
  class Event {
    constructor(readonly type: string) {}
  }
  const body = `return ${source};`;
  return new Function(
    "document",
    "location",
    "getComputedStyle",
    "HTMLInputElement",
    "Event",
    "innerWidth",
    "innerHeight",
    "args",
    body,
  )(
    document,
    location,
    getComputedStyle,
    HTMLInputElement,
    Event,
    390,
    700,
    args,
  );
}

const STORE = "smartstore.naver.com";
const BUTTONS = "button, a[role=button]";
test("모든 식은 문법이 맞다", () => {
  for (const source of EXPRESSIONS)
    expect(() => new Function(`return ${source};`)).not.toThrow();
});

test("옵션 드롭다운 열기는 class 와 상관없이 보이는 단추가 하나면 그것만 누르고, 스토어가 아닌 화면에서는 누르지 않는다", () => {
  // 2026-11-16 실측: 해시 class 단추 하나. 선택자에 class 조건이 없어야 맞는다.
  expect(PRODUCT_OPTION_BUTTON).not.toContain("class");
  const hidden = el({ matches: [PRODUCT_OPTION_BUTTON], hidden: true });
  const only = el({ matches: [PRODUCT_OPTION_BUTTON] });
  expect(
    run(OPEN_OPTION_LISTS, { host: STORE, elements: [hidden, only] }),
  ).toBe(true);
  expect([hidden.clicked, only.clicked]).toEqual([0, 1]);
  expect(
    run(OPEN_OPTION_LISTS, {
      host: "search.shopping.naver.com",
      elements: [only],
    }),
  ).toBe(false);
  expect(only.clicked).toBe(1);
});

test("보이는 드롭다운이 둘 이상이면 「구매하기」 와 같은 구매 상자 안의 것만 누르고, 「구매하기」 가 없으면 누르지 않는다", () => {
  const sort = el({ matches: [PRODUCT_OPTION_BUTTON] });
  const option = el({ matches: [PRODUCT_OPTION_BUTTON] });
  const buy = el({ matches: [BUTTONS], text: "구매하기" });
  const box = el({ matches: [], children: [option, buy] });
  const page = el({ matches: [], children: [sort, box] });
  option.parent = box;
  buy.parent = box;
  box.parent = page;
  sort.parent = page;
  // 문서 차례로는 정렬 단추가 먼저다.
  expect(
    run(OPEN_OPTION_LISTS, { host: STORE, elements: [sort, option, buy] }),
  ).toBe(true);
  expect([sort.clicked, option.clicked]).toEqual([0, 1]);
  expect(
    run(OPEN_OPTION_LISTS, { host: STORE, elements: [sort, option] }),
  ).toBe(false);
  expect([sort.clicked, option.clicked]).toEqual([0, 1]);
});

test("「구매하기」 에서 가장 가까운, 단추가 든 조상에 단추가 둘 이상이면 어느 것도 누르지 않는다", () => {
  // 구매 상자에 옵션 단추가 없어 페이지 래퍼까지 올라간 경우. 래퍼 안에는 다른 드롭다운 둘이 있다.
  const sort = el({ matches: [PRODUCT_OPTION_BUTTON] });
  const filter = el({ matches: [PRODUCT_OPTION_BUTTON] });
  const buy = el({ matches: [BUTTONS], text: "구매하기" });
  const box = el({ matches: [], children: [buy] });
  const wrapper = el({ matches: [], children: [sort, filter, box] });
  buy.parent = box;
  box.parent = wrapper;
  sort.parent = wrapper;
  filter.parent = wrapper;
  expect(
    run(OPEN_OPTION_LISTS, { host: STORE, elements: [sort, filter, buy] }),
  ).toBe(false);
  expect([sort.clicked, filter.clicked]).toEqual([0, 0]);
});

test("주문서 금액 식은 주문서 주소에서만 두 자리의 금액 정수를 준다", () => {
  const total = el({ matches: [ORDER_SHEET.total], text: "3,300원" });
  const summary = el({ matches: [ORDER_SHEET.methodSummary], text: "3,300원" });
  const sheet = {
    host: ORDER_SHEET.host,
    path: "/ordersheet/seller/x",
    elements: [total, summary],
  };
  expect(run(ORDER_SHEET_AMOUNT, sheet)).toEqual({
    total: 3300,
    summary: 3300,
  });
  expect(run(ORDER_SHEET_AMOUNT, { ...sheet, elements: [total] })).toEqual({
    total: 3300,
    summary: null,
  });
  expect(run(ORDER_SHEET_AMOUNT, { ...sheet, path: "/other" })).toBeNull();
  expect(run(ORDER_SHEET_AMOUNT, { ...sheet, host: STORE })).toBeNull();
});
