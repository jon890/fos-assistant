import { expect, test } from "bun:test";
import { ORDER_SHEET_ITEMS } from "../src/expressions.ts";
import { ORDER_SHEET } from "../src/fields.ts";
import { clickApprovedPayment } from "../src/payment-click.ts";
import {
  naverPaymentLayout,
  PAYMENT_SHEET,
  READ_PAYMENT_BUTTON,
} from "../src/payment-layout.ts";
import {
  submitApprovedPayment,
  type PaymentEvidence,
} from "../src/purchase-payment.ts";
import type { Page } from "../src/tab.ts";

/**
 * 합성 주문서. 실제 네이버 화면이 아니고 값은 모두 지어낸 것이다. 칸의 구조만 2026-12-09 와 2026-12-10 실측을 따른다.
 * 요소는 자기가 맞는 선택자 글 목록(`matches`)으로만 찾힌다.
 */
type Node = {
  matches: string[];
  text?: string;
  /** 글 마디. 없으면 `text` 하나다. 가린 안내 글은 자식 요소로 둔다. */
  own?: string;
  attrs?: Record<string, string>;
  id?: string;
  className?: string;
  checked?: boolean;
  hidden?: boolean;
  clicks?: number;
  /** 누르면 주문서가 어떻게 바뀌는지. 카드 라벨에만 둔다. */
  onClick?: () => void;
  /** 라벨이 가리키는 요소(`label.control`) */
  control?: Node;
  children?: Node[];
  parent?: Node;
};

function node(
  matches: string[],
  spec: Partial<Node> = {},
  children: Node[] = [],
): Node {
  const made: Node = { matches, clicks: 0, ...spec, children };
  for (const child of children) child.parent = made;
  return made;
}

const ITEM_OPTION = "화이트";
const CARDS = [
  {
    id: "가짜카드-0000-aaaa",
    name: "가짜 카드",
    digits: "1234",
    checked: true,
  },
  {
    id: "다른카드-0000-bbbb",
    name: "다른 카드",
    digits: "5678",
    checked: false,
  },
];

/** 고칠 칸만 바꿔 합성 주문서를 만든다. */
function sheet(
  change: {
    option?: string;
    quantity?: string;
    total?: string;
    summary?: string;
    paid?: string;
    points?: string;
    payLater?: boolean;
    items?: number;
    dialog?: boolean;
    consent?: boolean;
    cards?: typeof CARDS;
    /** 고른 카드의 할부 단추 글 */
    installment?: string;
    /** 카드 라벨을 누를 때 하는 일. 기본은 그 카드를 고르고 나머지를 푼다 */
    choose?: "select" | "ignore" | "discount" | "dialog";
    /** 둘째 카드의 라벨이 그 카드 라디오가 아닌 첫 카드 라디오를 가리킨다 */
    strayLabel?: boolean;
    host?: string;
    buttonClass?: string;
    nestedRow?: boolean;
  } = {},
) {
  const item = () =>
    node(
      [ORDER_SHEET.item],
      { attrs: { "data-nlog-params": '{"chnl_product_no":"1000001"}' } },
      [
        node([ORDER_SHEET.itemTitle], { own: "가짜 상품" }, [
          node([".blind"], { text: "상품명" }),
        ]),
        // 클래스 이름이 상품 줄 선택자에 함께 걸리는 안쪽 요소. 상품 번호 칸이 없어 줄로 세지 않는다
        ...(change.nestedRow ? [node([ORDER_SHEET.item], {})] : []),
        node([ORDER_SHEET.itemOptionRow], {}, [
          node([ORDER_SHEET.itemOption], {
            text: change.option ?? ITEM_OPTION,
          }),
          node([ORDER_SHEET.itemQuantity], { text: change.quantity ?? "2개" }),
        ]),
      ],
    );
  const radios: Node[] = [];
  const amounts: Node[] = [];
  const choose = (radio: Node) => () => {
    if (change.choose === "ignore") return;
    for (const each of radios) each.checked = each === radio;
    if (change.choose === "discount")
      for (const each of amounts)
        each.text = each.text!.includes("원") ? "12,000원" : "12000";
    if (change.choose === "dialog")
      root.children!.push(
        node(['[role="dialog"], [aria-modal="true"], input[type="password"]']),
      );
  };
  const plates = (change.cards ?? CARDS).map((card, at) => {
    const radio = node([PAYMENT_SHEET.card], {
      id: card.id,
      checked: card.checked,
    });
    radios.push(radio);
    return node([PAYMENT_SHEET.cardPlate], {}, [
      radio,
      node([PAYMENT_SHEET.cardLabel], {
        onClick: choose(radio),
        control: change.strayLabel && at === 1 ? radios[0] : radio,
      }),
      node([PAYMENT_SHEET.cardName], { own: card.name }, [
        node([".blind"], { text: "카드" }),
      ]),
      node([PAYMENT_SHEET.cardInfo], { own: "신용" }),
      node([PAYMENT_SHEET.cardInfo], { own: card.digits }, [
        node([".blind"], { text: "카드 번호" }),
      ]),
      node([PAYMENT_SHEET.cardInstallment], {
        own: change.installment ?? "일시불",
      }),
    ]);
  });
  const paid = node([".blind"], { text: change.paid ?? "12300" });
  const total = node([ORDER_SHEET.total], {
    text: change.total ?? "12,300원",
  });
  const summary = node([ORDER_SHEET.methodSummary], {
    text: change.summary ?? "12,300원",
  });
  amounts.push(paid, total, summary);
  const button = node(
    [PAYMENT_SHEET.button],
    { className: change.buttonClass ?? "SubmitButton_button-pay__abc12" },
    [paid],
  );
  const agreement = node(
    [PAYMENT_SHEET.agreement],
    {},
    change.consent
      ? [node(['input[type="checkbox"]'], { checked: false })]
      : [],
  );
  const root = node([], {}, [
    ...Array.from({ length: change.items ?? 1 }, item),
    total,
    summary,
    node([PAYMENT_SHEET.points], { text: change.points ?? "0원" }),
    node([PAYMENT_SHEET.payLater], { checked: change.payLater ?? false }),
    node([PAYMENT_SHEET.easyCard], { checked: true }),
    ...plates,
    agreement,
    button,
    ...(change.dialog
      ? [node(['[role="dialog"], [aria-modal="true"], input[type="password"]'])]
      : []),
  ]);
  return { root, button, radios, host: change.host ?? ORDER_SHEET.host };
}

function all(from: Node): Node[] {
  return (from.children ?? []).flatMap((child) => [child, ...all(child)]);
}

/** 합성 요소를 식이 쓰는 DOM 모양으로 감싼다. */
const wrapped = new WeakMap<object, WeakMap<Node, any>>();

/** 같은 합성 요소는 늘 같은 객체로 감싼다. 식이 `label.control === radio` 처럼 요소를 비교한다. */
function wrap(item: Node, doc: object): any {
  let cache = wrapped.get(doc);
  if (!cache) wrapped.set(doc, (cache = new WeakMap()));
  const known = cache.get(item);
  if (known) return known;
  const view = (each: Node) => wrap(each, doc);
  const made = {
    get control() {
      return item.control ? view(item.control) : null;
    },
    get id() {
      return item.id ?? "";
    },
    get className() {
      return item.className ?? "";
    },
    get checked() {
      return item.checked === true;
    },
    disabled: false,
    isConnected: true,
    ownerDocument: doc,
    get textContent() {
      return item.text ?? item.own ?? "";
    },
    get childNodes() {
      return [
        { nodeType: 3, textContent: item.own ?? item.text ?? "" },
        ...(item.children ?? []).map((child) => ({
          nodeType: 1,
          textContent: child.text ?? "",
        })),
      ];
    },
    getAttribute: (name: string) => item.attrs?.[name] ?? null,
    getClientRects: () => (item.hidden ? [] : [{}]),
    querySelector: (selector: string) => {
      const found = all(item).find((each) => each.matches.includes(selector));
      return found ? view(found) : null;
    },
    querySelectorAll: (selector: string) =>
      all(item)
        .filter((each) => each.matches.includes(selector))
        .map(view),
    closest: (selector: string) => {
      for (let at = item.parent; at; at = at.parent)
        if (at.matches.includes(selector)) return view(at);
      return null;
    },
    click: () => {
      item.clicks = (item.clicks ?? 0) + 1;
      item.onClick?.();
    },
  };
  cache.set(item, made);
  return made;
}

/** 합성 주문서를 띄운 탭. 식은 `window`, `location`, `document`, `performance` 만 본다. */
function tab(built: ReturnType<typeof sheet>): Page {
  const doc: Record<string, unknown> = { readyState: "complete" };
  const root = wrap(built.root, doc);
  doc.querySelector = root.querySelector;
  doc.querySelectorAll = root.querySelectorAll;
  const browser: { top?: unknown } = {};
  browser.top = browser;
  const evaluate = async (source: string) =>
    Function(
      "window",
      "location",
      "document",
      "performance",
      `return ${source}`,
    )(
      browser,
      {
        protocol: "https:",
        host: built.host,
        hostname: built.host,
        pathname: "/ordersheet/seller/SHEETREF-1",
      },
      doc,
      { timeOrigin: 1_700_000_000_000.5 },
    );
  return {
    id: "TAB1",
    evaluate,
    remaining: () => 60_000,
    optionWaitMs: 0,
    apiWaitMs: 0,
    response: async () => null,
    setViewport: async () => {},
    watchResponses: async () => {},
    keep: () => {},
    navigate: async () => undefined,
    close: () => {},
  };
}

const layout = naverPaymentLayout(1, 5);
const expect1 = { tab: "TAB1", options: [ITEM_OPTION] };

test("합성 주문서에서 승인 카드에 쓸 상품, 옵션, 수량, 금액, 포인트, 등록 카드 전부와 미리 고른 카드를 읽는다", async () => {
  const read = await layout.readSheet(tab(sheet()), expect1);
  expect(read).toMatchObject({
    tab: "TAB1",
    checkoutRef: "SHEETREF-1",
    button: "SubmitButton_button-pay__abc12",
    product: "1000001",
    title: "가짜 상품",
    options: [ITEM_OPTION],
    quantity: 2,
    currency: "KRW",
    orderTotalKrw: 12_300,
    usablePointsKrw: 0,
    allAvailable: true,
    noneAvailable: true,
    requiresConsent: false,
    // 등록 카드는 모두 승인 후보다. 이름 뒤에는 번호 끝 두 자리만 남긴다
    cards: [
      { ref: "가짜카드-0000-aaaa", label: "가짜 카드 ••34" },
      { ref: "다른카드-0000-bbbb", label: "다른 카드 ••78" },
    ],
    // 주문서가 미리 고른 카드가 승인 카드의 기본값이다
    lastCardRef: "가짜카드-0000-aaaa",
  });
  expect(read?.document).toMatch(/^[a-z0-9]+$/);
});

test("옵션 글이 「이름: 값」 을 「/」 로 이은 꼴이면 고른 옵션과 차례대로 맞춰 고른 옵션 그대로 낸다", async () => {
  const read = await layout.readSheet(
    tab(sheet({ option: "색상: 블랙 / 사이즈: L" })),
    { tab: "TAB1", options: ["블랙", "L"] },
  );
  expect(read?.options).toEqual(["블랙", "L"]);
  // 「XL」 은 「L」 이 아니다. 화면 글을 그대로 내 준비가 고른 옵션과 다르다고 본다
  const other = await layout.readSheet(
    tab(sheet({ option: "색상: 블랙 / 사이즈: XL" })),
    { tab: "TAB1", options: ["블랙", "L"] },
  );
  expect(other?.options).toEqual(["색상: 블랙", "사이즈: XL"]);
});

test.each([
  ["포인트 잔액이 있음(쓰는 칸을 재지 못했다)", { points: "1,000원" }],
  ["주문 상품 줄이 둘", { items: 2 }],
  ["총 주문금액과 결제수단 머리 금액이 다름", { summary: "12,000원" }],
  ["결제 단추의 금액이 다름", { paid: "12000" }],
  ["후불결제가 켜짐", { payLater: true }],
  ["대화상자나 비밀번호 칸이 보임", { dialog: true }],
  ["수량 글을 읽지 못함", { quantity: "두 개" }],
  [
    "고른 카드가 없음",
    { cards: CARDS.map((card) => ({ ...card, checked: false })) },
  ],
  ["주문서 주소가 아님", { host: "example.test" }],
  ["고른 카드가 할부", { installment: "3개월" }],
  [
    "고른 카드가 둘",
    { cards: CARDS.map((card) => ({ ...card, checked: true })) },
  ],
  [
    "미리 고른 카드의 번호 끝자리를 읽지 못함",
    { cards: [{ ...CARDS[0]!, digits: "" }, CARDS[1]!] },
  ],
  [
    "미리 고른 카드와 이름이 겹치는 카드가 있음",
    { cards: [CARDS[0]!, { ...CARDS[1]!, name: "가짜 카드", digits: "9934" }] },
  ],
])(
  "읽지 못한 칸이 있으면 주문서를 읽지 않은 것으로 본다: %s",
  async (_, change) => {
    expect(await layout.readSheet(tab(sheet(change)), expect1)).toBeNull();
  },
);

test.each([
  [
    "번호 끝자리를 읽지 못한 카드",
    [CARDS[0]!, { ...CARDS[1]!, digits: "" }],
    {},
  ],
  [
    "이름이 서로 겹치는 두 카드",
    [
      CARDS[0]!,
      CARDS[1]!,
      { ...CARDS[1]!, id: "다른카드-0000-cccc", digits: "0078" },
    ],
    {},
  ],
  [
    "서버가 거절하는 숫자 많은 이름의 카드",
    [CARDS[0]!, { ...CARDS[1]!, name: "카드 123" }],
    {},
  ],
  ["라벨이 다른 라디오를 가리키는 카드", CARDS, { strayLabel: true }],
])(
  "쓸 수 없는 카드는 그 카드만 후보에서 빼고 미리 고른 카드로 주문서를 읽는다: %s",
  async (_, cards, change) => {
    const read = await layout.readSheet(
      tab(sheet({ cards, ...change })),
      expect1,
    );
    expect(read?.cards).toEqual([
      { ref: "가짜카드-0000-aaaa", label: "가짜 카드 ••34" },
    ]);
    expect(read?.lastCardRef).toBe("가짜카드-0000-aaaa");
  },
);

test("라벨이 다른 라디오를 가리키는 카드를 승인했으면 라벨을 누르지 않고 넘긴다", async () => {
  const built = sheet({ strayLabel: true });
  const { result, claims } = await run(built, await otherCard(tab(sheet())));
  expect(result).toEqual({ status: "HANDOFF" });
  expect(claims).toEqual([]);
  expect(built.radios.map((radio) => radio.checked)).toEqual([true, false]);
  expect(built.button.clicks).toBe(0);
});

test("동의 칸이 비어 있으면 동의가 필요하다고 읽어 승인 카드를 만들지 않게 한다", async () => {
  expect(
    (await layout.readSheet(tab(sheet({ consent: true })), expect1))
      ?.requiresConsent,
  ).toBe(true);
});

test("결제 단추 클래스가 여럿이면 클래스 이름들을 이어 한 낱말의 단추 지문으로 읽는다", async () => {
  const read = await layout.readSheet(
    tab(sheet({ buttonClass: " SubmitButton_button-pay__abc12  is-active " })),
    expect1,
  );
  expect(read?.button).toBe("SubmitButton_button-pay__abc12--is-active");
  // 공백 말고 다른 글자가 든 클래스는 지문으로 쓰지 않고 읽지 않은 것으로 본다
  expect(
    await layout.readSheet(
      tab(sheet({ buttonClass: "SubmitButton_button-pay__abc12 a:b" })),
      expect1,
    ),
  ).toBeNull();
});

test("상품 줄 선택자에 안쪽 요소가 함께 걸려도 상품 번호 칸이 있는 줄만 센다", async () => {
  expect(
    (await layout.readSheet(tab(sheet({ nestedRow: true })), expect1))?.product,
  ).toBe("1000001");
  expect(
    await tab(sheet({ nestedRow: true })).evaluate(ORDER_SHEET_ITEMS),
  ).toEqual([{ product: "1000001", options: ITEM_OPTION, quantity: 2 }]);
});

/** 합성 주문서 탭에서 결제 레이아웃 그대로 결제 직전 단계를 돈다. `executePayment` 가 묶는 방법과 같다. */
function payment(page: Page, approved: PaymentEvidence) {
  const expect2 = { tab: approved.tab, options: approved.options };
  return {
    sheet: () => layout.readSheet(page, expect2),
    apply: (points: number, card: string | null) =>
      layout.apply(page, expect2, points, card),
    evidence: () => layout.evidence(page, approved),
    submit: (proof: PaymentEvidence, expires: number) =>
      clickApprovedPayment(
        page,
        layout.readButton,
        proof,
        expires,
        ORDER_SHEET,
      ),
    result: () => layout.result(page, approved.document, approved.checkoutRef),
  };
}

async function approvedFor(page: Page): Promise<PaymentEvidence> {
  const read = await layout.readSheet(page, expect1);
  const {
    title: _title,
    usablePointsKrw: _usablePointsKrw,
    allAvailable: _allAvailable,
    noneAvailable: _noneAvailable,
    requiresConsent: _requiresConsent,
    cards,
    lastCardRef: _lastCardRef,
    shipping: _shipping,
    ...rest
  } = read!;
  return {
    ...rest,
    pointsKrw: 0,
    chargeKrw: rest.orderTotalKrw,
    cardRef: cards[0]!.ref,
  };
}

test("승인 조건과 주문서가 같으면 결제 단추를 한 번 누르고 결제 비밀번호 화면은 사람에게 넘긴다", async () => {
  const built = sheet();
  const page = tab(built);
  const approved = await approvedFor(page);
  const claims: PaymentEvidence[] = [];
  const result = await submitApprovedPayment(
    payment(page, approved),
    approved,
    async (proof) => {
      claims.push(proof);
    },
    Date.now() + 60_000,
  );
  expect(result).toEqual({ status: "AUTH_REQUIRED" });
  expect(claims).toEqual([approved]);
  expect(built.button.clicks).toBe(1);
});

/** 다른 카드를 승인한 값. 주문서는 처음 카드가 골라진 채다. */
async function otherCard(page: Page): Promise<PaymentEvidence> {
  return { ...(await approvedFor(page)), cardRef: "다른카드-0000-bbbb" };
}

async function run(built: ReturnType<typeof sheet>, approved: PaymentEvidence) {
  const claims: PaymentEvidence[] = [];
  const result = await submitApprovedPayment(
    payment(tab(built), approved),
    approved,
    async (proof) => {
      claims.push(proof);
    },
    Date.now() + 60_000,
  );
  return { result, claims };
}

test("다른 카드를 승인했으면 그 카드 칸을 한 번 눌러 고르고, 그 카드로 다시 읽힌 뒤에만 결제 단추를 한 번 누른다", async () => {
  const built = sheet();
  const approved = await otherCard(tab(sheet()));
  const { result, claims } = await run(built, approved);
  expect(result).toEqual({ status: "AUTH_REQUIRED" });
  expect(claims).toEqual([approved]);
  expect(built.radios.map((radio) => radio.checked)).toEqual([false, true]);
  expect(built.button.clicks).toBe(1);
});

test.each([
  ["카드 칸을 눌러도 고른 카드가 바뀌지 않음", "ignore" as const],
  ["카드를 고르자 대화상자가 뜸", "dialog" as const],
])(
  "다른 카드를 고르지 못하면 결제수단을 건드렸다고 알리고 누르지 않은 채 넘긴다: %s",
  async (_, choose) => {
    const built = sheet({ choose });
    const { result, claims } = await run(built, await otherCard(tab(sheet())));
    expect(result).toEqual({ status: "HANDOFF", paymentOptionsTouched: true });
    expect(claims).toEqual([]);
    expect(built.button.clicks).toBe(0);
  },
);

test("다른 카드를 고르자 금액이 바뀌면 바뀐 금액을 알리고 결제 단추를 누르지 않는다", async () => {
  const built = sheet({ choose: "discount" });
  const { result, claims } = await run(built, await otherCard(tab(sheet())));
  expect(result).toEqual({
    status: "CHANGED",
    paymentOptionsTouched: true,
    orderTotalKrw: 12_000,
    chargeKrw: 12_000,
  });
  expect(claims).toEqual([]);
  expect(built.button.clicks).toBe(0);
});

test("등록 카드에 없는 카드를 승인했으면 카드 칸을 누르지 않고 넘긴다", async () => {
  const built = sheet();
  const approved = {
    ...(await approvedFor(tab(sheet()))),
    cardRef: "없는카드",
  };
  const { result, claims } = await run(built, approved);
  expect(result).toEqual({ status: "HANDOFF" });
  expect(claims).toEqual([]);
  expect(built.radios.map((radio) => radio.checked)).toEqual([true, false]);
  expect(built.button.clicks).toBe(0);
});

test("결제 단추 식은 승인한 카드와 지금 고른 카드가 다르면 누르지 않는다", async () => {
  const built = sheet();
  expect(
    await clickApprovedPayment(
      tab(built),
      READ_PAYMENT_BUTTON,
      await otherCard(tab(sheet())),
      Date.now() + 60_000,
      ORDER_SHEET,
    ),
  ).toBe(false);
  expect(built.button.clicks).toBe(0);
});

test("주문서의 칸을 읽지 못하면 결제 단추를 누르지 않고 넘긴다", async () => {
  const page = tab(sheet());
  const approved = await approvedFor(page);
  const broken = sheet({ points: "1,000원" });
  let claimed = false;
  const result = await submitApprovedPayment(
    payment(tab(broken), approved),
    approved,
    async () => {
      claimed = true;
    },
    Date.now() + 60_000,
  );
  expect(result).toEqual({ status: "HANDOFF" });
  expect(claimed).toBe(false);
  expect(broken.button.clicks).toBe(0);
});

test("claim 뒤 누르기 직전에 금액이 바뀌면 결제 단추 식이 누르지 않는다", async () => {
  const page = tab(sheet());
  const approved = await approvedFor(page);
  const changed = sheet({
    paid: "12000",
    total: "12,000원",
    summary: "12,000원",
  });
  expect(
    await clickApprovedPayment(
      tab(changed),
      READ_PAYMENT_BUTTON,
      approved,
      Date.now() + 60_000,
      ORDER_SHEET,
    ),
  ).toBe(false);
  expect(changed.button.clicks).toBe(0);
});

test("첫 확인 뒤 필수 동의 칸이 생기면 결제 직전 증거도 단추 식도 결제하지 않는다", async () => {
  const page = tab(sheet());
  const approved = await approvedFor(page);
  const consent = sheet({ consent: true });
  expect(await layout.evidence(tab(consent), approved)).toBeNull();
  expect(
    await clickApprovedPayment(
      tab(consent),
      READ_PAYMENT_BUTTON,
      approved,
      Date.now() + 60_000,
      ORDER_SHEET,
    ),
  ).toBe(false);
  expect(consent.button.clicks).toBe(0);
});

test("채우기의 주문 상품 줄 읽기도 실측한 칸에서 상품 번호, 옵션 글, 수량을 읽는다", async () => {
  expect(await tab(sheet()).evaluate(ORDER_SHEET_ITEMS)).toEqual([
    { product: "1000001", options: ITEM_OPTION, quantity: 2 },
  ]);
});
