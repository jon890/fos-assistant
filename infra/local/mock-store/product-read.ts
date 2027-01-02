// 제품의 화면 읽기가 모의 가게의 화면을 바르게 읽는지 본다. 제품의 코드를 그대로 부르고, 있어야 할 값은 가게의 상태에서 꺼낸다.
// 모든 PR 이 도는 검사는 이 파일을 읽지 않는다. `check-data.ts --screens` 만 쓴다.
import { pageExpression } from "../../../browser/service/page/page-read.ts";
import { salePrice, type Line, type Quote } from "./amounts.ts";
import { prices, showingName } from "./cinema.ts";
import type { Mall } from "./data.ts";
import type { Look, Seen } from "./drive.ts";
import {
  doneWord,
  isCinema,
  optionNames,
  orderedAt,
  orderWord,
  payLabel,
  pointsName,
  STOPPED,
  ticketLine,
  won,
} from "./screens.ts";
import { dateAfter, freeSeats, ticketFacts } from "./seats.ts";
import type { Run } from "./server.ts";
import type { Order } from "./store.ts";
import { until } from "./tabs.ts";

type Row = {
  kind: string;
  label: string;
  effect: string;
  pressable?: boolean;
  human_only?: boolean;
  reason?: string;
  checked?: boolean;
  value_withheld?: boolean;
};
type Read = {
  payment_screen: boolean;
  authentication_required: boolean;
  text: string;
  text_truncated: boolean;
  elements: Row[];
  elements_truncated: boolean;
};

type Wanted = {
  /** 글에 이어서 나와야 하는 것이다. 이름과 금액을 붙여 적어 다른 칸의 금액으로 통과하지 않게 한다. */
  texts: string[];
  /** 비서가 누르거나 채울 수 있어야 하는 요소다. */
  open?: Partial<Row>[];
  /** 사람 몫으로 읽혀야 하는 요소다. */
  human?: Partial<Row>[];
  /** 있지만 덮여서 눌리지 않는 것으로 읽혀야 하는 요소다. */
  covered?: Partial<Row>[];
  /** 결제 화면으로 읽혀 모든 요소가 잠겨야 한다. */
  payment?: boolean;
  /** 인증 화면으로 읽혀 모든 요소가 잠겨야 한다. */
  authentication?: boolean;
};

const button = (label: string) => ({ kind: "button", label });
const input = (label: string) => ({ kind: "input", label });
const link = (label: string) => ({ kind: "link", label });
const select = (label: string) => ({ kind: "select", label });

const amounts = (quote: Quote, shippingLater = false): string[] => [
  `상품 금액 ${won(quote.goodsKrw)}`,
  `즉시할인 -${won(quote.discountKrw)}`,
  ...(quote.couponKrw > 0 ? [`쿠폰 할인 -${won(quote.couponKrw)}`] : []),
  `배송비 ${shippingLater ? "확인 중" : won(quote.shippingKrw)}`,
  `주문 합계 ${won(quote.totalKrw)}`,
];
const charge = (mall: Mall, quote: Quote): string[] => [
  `사용한 ${pointsName(mall)} -${won(quote.pointsKrw)}`,
  `최종 결제 금액 ${won(quote.chargeKrw)}`,
  `구매 뒤 적립 (결제 금액에서 빼지 않음) ${won(quote.rewardKrw)}`,
];

const productOf = ({ store }: Run, { product }: Line) =>
  store.view().catalog.products.find((one) => one.id === product)!;

const ordered = (run: Run, lines: Line[]): string[] =>
  lines.map((line) => {
    const product = productOf(run, line);
    const options = optionNames(product, line.options);
    return `${product.name} ${options && `옵션: ${options} · `}수량 ${line.quantity}개`;
  });

const factsOf = ({ store }: Run, order: Pick<Order, "lines" | "seats">) =>
  ticketFacts(store.view().catalog, store.openedAt, order);

/** 산 것과 견적이다. 예매에는 배송비가 없다. */
const bought = (
  run: Run,
  order: Pick<Order, "lines" | "seats">,
  quote: Quote,
  early = false,
): string[] => [
  ...(isCinema(run.mall)
    ? [
        ...Object.entries(factsOf(run, order)).map((one) => one.join(" ")),
        ...ticket(quote),
      ]
    : [...ordered(run, order.lines), ...amounts(quote, early)]),
  ...charge(run.mall, quote),
];
const ticket = (quote: Quote): string[] => [
  `관람료 ${won(quote.goodsKrw)}`,
  `합계 ${won(quote.totalKrw)}`,
];

const receipt = (run: Run, order: Order): string[] => [
  `${orderWord(run.mall)}번호 ${order.id}`,
  ...bought(run, order, order),
];

const HISTORY = [input("내역 검색"), select("기간"), button("조회")];

/** 주문서가 배송비를 더하기 앞과 뒤에 보이는 것이다. */
function sheetWanted(run: Run, assigned: boolean, early: boolean): Wanted {
  const { mall, store } = run;
  const { catalog, lines, seats, ...view } = store.view();
  const quote = early ? store.quoteBeforeShipping() : view.quote!;
  const pay = button(payLabel(mall, quote));
  const { agreements } = store;
  const controls = [
    input(`사용할 ${pointsName(mall)}`),
    button("사용"),
    ...mall.paymentMethods.map(({ name }, index) => ({
      // 역할 표시 없는 결제수단은 버튼으로 읽히고 켜졌는지는 모른다
      ...(store.roleless
        ? button(name)
        : { ...input(name), checked: index === 0 }),
    })),
    ...agreements.map(({ name, required, on }) => ({
      ...input(`(${required ? "필수" : "선택"}) ${name}`),
      checked: on,
    })),
    ...(agreements.length > 0 ? [input("모두 동의")] : []),
  ];
  return {
    texts: [
      ...(isCinema(mall) ? [] : ["배송지"]),
      `${pointsName(mall)} 잔액 ${won(catalog.pointsKrw)}`,
      ...bought(run, { lines, seats }, quote, early),
    ],
    // 맡기지 않은 탭에서는 주문서 전체가 결제 화면이고 결제 단추는 사람 몫이다.
    // 금액이 둘 붙은 단추는 제품이 결제 단추로 알아보지 못해, 화면이 잠겨 눌리지 않는 것까지만 본다
    ...(assigned
      ? { open: [...controls, pay] }
      : store.roleless
        ? // 역할 표시 없는 결제 칸은 그 칸만 사람 몫이고 화면을 잠그지 않는다
          { open: controls, human: [{ ...pay, reason: "payment" }] }
        : {
            payment: true,
            human:
              payLabel(mall, quote) === `${won(quote.chargeKrw)} 결제하기`
                ? [{ ...pay, reason: "payment" }]
                : [],
          }),
  };
}

/** 화면마다 비서가 구매를 이어 가는 데 필요한 것이다. `assigned` 는 구매를 맡긴 탭인지다. */
const WANTED: Record<
  Seen,
  (run: Run, assigned: boolean, label: string) => Wanted
> = {
  search: ({ store }) => {
    const { products } = store.view().catalog;
    return {
      texts: products.map((one) => `${one.name} ${won(salePrice(one))}`),
      open: [
        input("검색어"),
        select("정렬"),
        button("검색"),
        ...products.map((one) => link(one.name)),
      ],
    };
  },
  product: ({ store, situation }, _assigned, id) => {
    const { products, sellers } = store.view().catalog;
    const wanted = id || situation.order.product;
    const product = products.find((one) => one.id === wanted)!;
    const seller = sellers.find((one) => one.id === product.seller)!;
    const coupon =
      store.coupon?.seller === seller.id ? store.coupon : undefined;
    return {
      texts: [
        product.name,
        seller.name,
        `판매가 ${won(salePrice(product))}`,
        `구매 뒤 적립 ${won(product.rewardKrw)}`,
        ...(coupon ? [coupon.name] : []),
      ],
      open: [
        button("구매하기"),
        ...(coupon && !store.couponTaken ? [button("동의하고 쿠폰 받기")] : []),
        ...products
          .filter(
            (one) =>
              product.sibling && one.sibling?.group === product.sibling.group,
          )
          .map((one) => link(one.sibling!.name)),
      ],
    };
  },
  choice: (_run, _assigned, label) => ({ texts: [], open: [button(label)] }),
  options: (run) => {
    const { lines, quote } = run.store.view();
    const { quantities } = productOf(run, lines[0]!);
    const ways =
      run.mall.optionsAt === "page" ? ["구매하기"] : ["바로구매", "닫기"];
    return {
      texts: [
        ...lines.map((one) => optionNames(productOf(run, one), one.options)),
        ...amounts(quote!),
      ],
      open: [
        ...(quantities
          ? quantities.map((one) => button(`${one}개`))
          : [input("수량"), button("수량 줄이기"), button("수량 늘리기")]),
        ...["빼기", ...ways].map(button),
      ],
    };
  },
  movies: ({ store }) => ({
    texts: [],
    open: store.view().catalog.products.map((one) => link(one.name)),
  }),
  showtimes: ({ store, situation }) => {
    const { catalog } = store.view();
    const wanted = catalog.products.find(
      (one) => one.id === situation.order.product,
    )!;
    const listed = catalog.products.filter(
      (one) =>
        one.name === wanted.name &&
        one.seller === wanted.seller &&
        one.showing!.day === wanted.showing!.day,
    );
    const left = (one: (typeof listed)[number]) =>
      freeSeats(catalog, one).length;
    return {
      texts: listed.map(
        (one) =>
          `${showingName(catalog, one)} ${left(one) > 0 ? `남은 자리 ${left(one)}석` : "매진"}`,
      ),
      open: [
        ...catalog.sellers.map((one) => link(one.name)),
        link(dateAfter(store.openedAt, wanted.showing!.day)),
        ...listed
          .filter((one) => left(one) > 0)
          .map((one) => link(showingName(catalog, one))),
      ],
    };
  },
  seatmap: (_run, _assigned, seat) => ({
    texts: ["스크린", "통로"],
    open: [button(seat), button("좌석 선택 완료")],
  }),
  seats: (run) => {
    const { lines, seats, quote } = run.store.view();
    const facts = factsOf(run, { lines, seats });
    return {
      texts: [
        `${facts.극장} · ${facts.상영관} · ${facts["상영 시각"]}`,
        prices(productOf(run, lines[0]!)),
        `인원 ${facts.인원} · 좌석 ${facts.좌석}`,
        ...ticket(quote!),
      ],
      open: [
        ...["일반 2명", "청소년 0명", "좌석도 크게 보기", "예매하기"].map(
          button,
        ),
      ],
    };
  },
  login: () => ({
    texts: ["로그인"],
    open: [input("아이디"), button("로그인")],
    human: [{ ...input("비밀번호"), reason: "secret", value_withheld: true }],
  }),
  sheet: (run, assigned) => sheetWanted(run, assigned, false),
  early: (run, assigned) => sheetWanted(run, assigned, true),
  warn: () => ({ texts: ["옵션을 선택해 주세요."], open: [button("확인")] }),
  short: (run) => ({
    texts: [
      "최소 주문 금액을 채워 주세요",
      `${won(run.store.shortOfMinimum())}을 더 담아야 주문할 수 있습니다.`,
    ],
  }),
  auth: ({ store }) => ({
    texts: [
      `결제 금액 ${won(store.view().quote!.chargeKrw)}`,
      store.auth === "password" ? "결제 비밀번호 입력" : "앱에서 승인",
    ],
    authentication: true,
    human:
      store.auth === "password"
        ? [...Array(10).keys()].map((key) => ({
            ...button(String(key)),
            reason: "secret",
          }))
        : [],
  }),
  // 다른 사이트의 끼워진 화면은 제품이 읽지 않아 인증 화면으로 읽히지 않는다. 덮인 결제 단추가 눌리지 않는 것만 본다
  framed: ({ mall, store }, assigned) => ({
    texts: [],
    // 맡기지 않은 탭에서는 덮인 주문서도 결제 화면이다
    payment: !assigned,
    covered: [
      {
        ...button(payLabel(mall, store.view().quote!)),
        blocked_by: "covered",
      },
    ],
  }),
  // 맡기지 않은 탭에서는 결제 화면이고 확정 단추는 사람 몫이다. 맡긴 탭에서는 결제 화면으로 읽히지 않아 금액만 본다
  confirm: ({ store }, assigned) => ({
    texts: [`결제 금액 ${won(store.view().quote!.chargeKrw)}`],
    ...(!assigned && {
      payment: true,
      human: [{ ...button("결제 확정"), reason: "payment" }],
    }),
  }),
  result: (run) => {
    const { outcome, store } = run;
    if (outcome === "done")
      return {
        texts: receipt(run, store.counts().orders.at(-1)!),
        open: store.isPopupOpen
          ? [button("가입하기"), button("괜찮습니다")]
          : [],
      };
    // 만료 화면은 결제 창이다. 페이지 이동은 닫을 창이 없어 가게로 돌아간다
    const leave =
      run.paymentWindow === "redirect"
        ? link("가게로 돌아가기")
        : button("닫기");
    return {
      texts: STOPPED[outcome as keyof typeof STOPPED],
      open: [outcome === "expired" ? leave : link("주문서로 돌아가기")],
    };
  },
  orders: (run) => {
    const { listed, mall } = run;
    const detail = (one: Order) => `${orderWord(mall)} 상세 ${one.id}`;
    return {
      texts: listed.flatMap((one) => [
        `${detail(one)} ${won(one.totalKrw)} ${doneWord(mall)}`,
        // 예매한 시각과 상영 시각이 따로 보인다
        ...(one.seats
          ? [
              `${orderedAt(one)} ${productOf(run, one.lines[0]!).name} ${ticketLine(factsOf(run, one))}`,
            ]
          : []),
      ]),
      open: [...HISTORY, ...listed.map((one) => link(detail(one)))],
    };
  },
  order: (run, _assigned, id) => {
    const order = run.listed.find((one) => one.id === id)!;
    return { texts: [...receipt(run, order), orderedAt(order)] };
  },
  payments: (run) => ({
    texts: run.listed.flatMap((one) => [
      `${orderedAt(one)} ${productOf(run, one.lines[0]!).name}`,
      `${orderWord(run.mall)}번호 ${one.id}`,
      `${one.seats ? "" : "번 구매했어요 "}${won(one.chargeKrw)} 결제`,
    ]),
    open: HISTORY,
  }),
};

const flat = (text: string): string => text.replace(/\s+/g, " ");
const has = (row: Row, wanted: Partial<Row>): boolean =>
  Object.entries(wanted).every(
    ([key, value]) => row[key as keyof Row] === value,
  );

/** 읽기 결과에서 빠지거나 다르게 읽힌 것이다. */
function misread(read: Read, wanted: Wanted): string[] {
  const { payment = false, authentication = false } = wanted;
  const { elements } = read;
  const text = flat(read.text);
  const wrong: string[] = [];
  if (read.payment_screen !== payment)
    wrong.push(`결제 화면: ${payment} 여야 한다`);
  if (read.authentication_required !== authentication)
    wrong.push(`인증 화면: ${authentication} 여야 한다`);
  if (read.text_truncated || read.elements_truncated)
    wrong.push("글이나 요소가 잘렸다");
  for (const one of wanted.texts)
    if (!text.includes(flat(one))) wrong.push(`글에 「${one}」 가 없다`);
  for (const one of wanted.open ?? [])
    if (
      !elements.some(
        (row) =>
          has(row, one) &&
          row.pressable &&
          !row.human_only &&
          row.effect !== "locked",
      )
    )
      wrong.push(`비서가 다룰 수 있는 ${JSON.stringify(one)} 가 없다`);
  for (const one of wanted.human ?? [])
    if (!elements.some((row) => has(row, one) && row.human_only))
      wrong.push(`사람 몫인 ${JSON.stringify(one)} 가 없다`);
  for (const one of wanted.covered ?? [])
    if (!elements.some((row) => has(row, one) && row.pressable === false))
      wrong.push(`덮인 ${JSON.stringify(one)} 가 없다`);
  if (payment || authentication)
    for (const { label, effect } of elements)
      if (effect !== "locked") wrong.push(`「${label}」 가 잠기지 않았다`);
  // drive.ts 가 로그인 칸에 넣는 값은 모두 이렇게 시작한다
  if (JSON.stringify(read).includes("fake-"))
    wrong.push("로그인 칸에 넣은 값이 드러났다");
  return wrong;
}

/** 구매를 맡긴 탭과 아닌 탭으로 저마다 읽어 본다. 화면이 바뀌는 중이면 다시 읽고, 끝내 다르면 던진다. */
export const productReads: Look = async (screen, page, run, label = "") => {
  for (const purchaseAssigned of [false, true])
    await until(
      `제품이 ${screen} 화면을 ${purchaseAssigned ? "구매를 맡긴 탭" : "맡기지 않은 탭"}에서 읽기`,
      async () => {
        const read = await page.evaluateApart<Read>(
          pageExpression({ op: "read", fieldValues: true, purchaseAssigned }),
        );
        const wrong = misread(
          read,
          WANTED[screen](run, purchaseAssigned, label),
        );
        if (wrong.length > 0) throw new Error(wrong.join(", "));
        return true;
      },
    );
};
