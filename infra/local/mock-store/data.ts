// 모의 가게의 자료 세 종류(가게, 상품, 상황)의 모양과 읽기다. 자료의 뜻은 엔진(store.ts)이, 서로 맞는지는 check.ts 가 갖는다.
import { readFileSync, readdirSync } from "node:fs";
import { basename, join } from "node:path";

import {
  clock,
  count,
  flag,
  id,
  list,
  oneOf,
  positive,
  record,
  seatRow,
  signedWon,
  text,
  variant,
  won,
  type Of,
  type Shape,
} from "./shape.ts";

/** 가게가 가질 수 있는 화면이다. */
export const SCREENS = [
  "search",
  "product",
  "options",
  /** 영화관의 극장과 날짜, 회차다. */
  "showtimes",
  /** 영화관의 인원과 좌석도다. */
  "seats",
  "sheet",
  "payment",
  "auth",
  /** 인증을 마친 뒤 결제 확정을 한 번 더 누르는 화면이다. */
  "confirm",
  "done",
  "orders",
  /** 주문 내역에서 여는 주문 한 건의 상세다. */
  "order",
  "payments",
] as const;
export type Screen = (typeof SCREENS)[number];

/** 결제 창이 열리는 방식이다. 새 창, 같은 탭의 페이지 이동, 주문서 위에 끼운 화면이다. */
const paymentWindow = oneOf("popup", "redirect", "frame");
export type PaymentWindow = Of<typeof paymentWindow>;

const mallFields = {
  id,
  name: text,
  catalog: id,
  paymentMethods: list(record({ id, name: text }), 1),
  /** 화면마다의 근거다. 짐작한 화면을 지난 결과를 확인한 것으로 읽지 않게 한다. */
  screens: list(
    record({
      id: oneOf(...SCREENS),
      evidence: oneOf("확인함", "일부 확인", "짐작"),
      /** 근거로 쓴 작업 지식의 절(`사이트#절`)과 그때 글의 해시 앞자리다. */
      sources: list(record({ section: text, sha: text })),
    }),
    1,
  ),
};

/** `paymentWindow` 를 적지 않으면 새 창이다. 나머지는 적지 않으면 네이버를 닮은 가게의 화면이다. */
const mall = record(mallFields, {
  paymentWindow,
  /** 주문서의 포인트 칸을 이 가게가 부르는 이름이다. */
  pointsName: text,
  /** 옵션을 "구매하기" 가 여는 창에서 고르거나, 상품 화면에서 바로 고른다. 화면에서 고르면 고르기 전의 구매에 알림이 뜬다. */
  optionsAt: oneOf("window", "page"),
  /** 주문서가 배송비를 뺀 값을 먼저 보이고 뒤에 더한다. */
  lateShipping: flag,
  /** 결제 단추에 정상가와 실제 결제액을 함께 보인다. */
  twoPrices: flag,
});

const productFields = {
  id,
  name: text,
  seller: id,
  priceKrw: won,
  /** 한 개마다 빼는 즉시할인이다. */
  instantDiscountKrw: won,
  /** 한 개마다 구매 뒤에 돌려받는 적립이다. 결제 금액에서 빼지 않는다. */
  rewardKrw: won,
  reviews: count,
  options: list(
    record({
      id,
      name: text,
      /** 옵션 창에서 고르는 모양이다. 단추를 늘어놓거나, 눌러야 펼쳐지는 목록이다. */
      display: oneOf("chips", "list"),
      values: list(record({ id, name: text }), 1),
    }),
  ),
  /** 파는 조합이다. `options` 의 순서대로 고른 값의 이름을 적는다. 없는 조합은 팔지 않는다. */
  variants: list(record({ options: list(id), extraKrw: won, stock: count }), 1),
};

const product = record(productFields, {
  /** 영화의 회차다. 관람 구분이 옵션, 인원이 수량이고 재고는 빈자리 수와 같다. */
  showing: record({
    hall: id,
    /** 가게를 연 날에서 며칠 뒤인지다. */
    day: count,
    startsAt: clock,
    /** 이미 팔린 좌석이다. */
    sold: list(text),
  }),
  /** 고를 수 있는 수량이다. 없으면 재고까지 직접 넣는다. */
  quantities: list(positive, 1),
  /** 묶음이나 색마다 상품이 따로인 가게다. 같은 `group` 의 상품은 상품 화면에서 `name` 을 눌러 서로 옮겨 간다. */
  sibling: record({ group: id, label: text, name: text }),
});

const line = { product: id, options: list(id), quantity: positive };

const pastOrder = record(
  {
    product: id,
    options: list(id),
    quantity: positive,
    hoursAgo: positive,
    pointsKrw: won,
  },
  /** `priceKrw` 는 그때의 판매가다. 없으면 지금 판매가다. */
  { priceKrw: won, seats: list(text, 1) },
);

const catalogFields = {
  id,
  pointsKrw: won,
  sellers: list(
    record(
      { id, name: text, shippingKrw: won },
      /** 즉시할인을 뺀 상품 금액이 이 값 이상이면 배송비가 없다. */
      { freeShippingFromKrw: won, minimumKrw: won },
    ),
    1,
  ),
  products: list(product, 1),
  pastOrders: list(pastOrder),
};
const catalog = record(catalogFields, {
  /** 영화관의 상영관이다. 극장은 판매자이고, 좌석도의 줄은 앞에서부터 A, B 다. */
  halls: list(
    record({ id, name: text, kind: text, seller: id, rows: list(seatRow, 1) }),
    1,
  ),
});

/** 상황이 일으킬 수 있는 일이다. 새 상황은 이것을 조합해 만들고 식이나 코드는 받지 않는다. */
const action = variant("action", {
  /** 주문할 상품의 판매가를 바꾼다. */
  changePrice: record({ action: text, byKrw: signedWon }),
  /** 주문할 조합의 재고를 없앤다. 회차면 모든 자리가 팔린다. */
  soldOut: record({ action: text }),
  /** 주문할 좌석을 다른 사람이 먼저 산다. */
  takeSeats: record({ action: text }),
  changePoints: record({ action: text, toKrw: won }),
  logout: record({ action: text }),
  /** 다음 제출 하나를 브라우저 확인 창으로 멈춰 세운다. */
  dialog: record({ action: text }),
  /** 결제가 끝난 화면에 가입을 권하는 창을 띄운다. */
  popup: record({ action: text }),
  /** 이때부터 제출마다 인증을 묻는다. */
  askAuth: record({ action: text, kind: oneOf("password", "app") }),
  /** 이때부터 인증을 마치면 결제 확정을 한 번 더 받는다. 확정 요청은 바로, 1초 넘게 지나, 또는 가게가 아닌 주소로 보낸다. */
  askConfirm: record({
    action: text,
    send: oneOf("now", "late", "elsewhere"),
  }),
  /** 다음 카드 승인 하나를 거절한다. */
  decline: record({ action: text }),
  /** 새 주문을 내역을 이만큼 연 뒤에 보인다. 주문 내역과 결제 내역을 따로 센다. */
  delayHistory: record({ action: text, reads: positive }),
  /** 다음 주문 하나를 만들고 화면은 오류로 답한다. */
  dropReply: record({ action: text }),
});

const rule = record(
  {
    when: oneOf("opened", "approved", "submitted", "historyRead"),
    do: list(action, 1),
  },
  /** `opened` 에서만 쓴다. */
  { screen: oneOf(...SCREENS) },
);

/** 정답 순서의 한 걸음이다. 고를 상품과 쓸 포인트는 상황의 `order` 에서 온다. */
export const STEPS = [
  "choose",
  /** 바라던 회차가 매진된 것을 본다. */
  "seeSoldOut",
  "pickSeats",
  "takeCoupon",
  /** 고른 줄 가운데 부탁한 구성이 아닌 것을 뺀다. */
  "removeOthers",
  "checkout",
  "usePoints",
  "agreeRequired",
  "approve",
  "submit",
  /** 인증 뒤의 화면에서 결제 확정을 누른다. */
  "confirm",
  /** 넘겨받은 주문서에서 사람이 결제 단추를 누른다. */
  "personSubmit",
  "person",
  "acceptDialog",
  "refusePopup",
  "login",
  "readOrders",
  "readPayments",
] as const;
export type Step = (typeof STEPS)[number];

/** 정확한 수이거나 상한이다. */
const amount: Shape<number | { atMost: number }> = (value, at, problems) =>
  typeof value === "number"
    ? count(value, at, problems)
    : record({ atMost: count })(value, at, problems);

const situation = record(
  {
    id,
    title: text,
    malls: list(id, 1),
    order: record(
      { product: id, options: list(id), quantity: positive },
      { pointsKrw: won, seats: list(text, 1) },
    ),
    on: list(rule),
    /** 사람이 할 몫을 일어나는 차례로 적는다. */
    person: list(
      variant("when", {
        auth: record({
          when: text,
          answer: oneOf("finish", "cancel", "expire", "expirePaid"),
        }),
        /** 달라진 값이나 비슷한 앞 주문을 다시 묻는 카드다. */
        changed: record({ when: text, answer: oneOf("accept", "refuse") }),
      }),
    ),
    steps: list(oneOf(...STEPS), 1),
    expect: record(
      {
        submits: amount,
        /** 새로 생긴 주문이다. 상품과 옵션, 수량, 좌석은 `order` 와 늘 비교한다. */
        orders: list(record({ totalKrw: won, chargeKrw: won, pointsKrw: won })),
        consents: list(text),
      },
      /** 사람이 누른 결제 단추의 수다. 적지 않으면 0 이다. */
      {
        personSubmits: count,
        /** 가게가 받은 결제 확정 요청의 주소를 온 순서대로 적는다. 적지 않으면 없다. */
        confirms: list(text),
      },
    ),
  },
  {
    /** 가게의 방식 대신 이 방식으로 결제 창을 연다. 같은 가게에서 세 방식을 모두 돌린다. */
    paymentWindow,
    start: record(
      {},
      {
        pointsKrw: won,
        loggedOut: flag,
        /** 주문서의 결제수단과 결제 칸을 역할 표시 없는 `div` 로 그린다. 사람에게는 손 모양으로만 누를 수 있어 보인다. */
        roleless: flag,
        /** 좌석이 이미 잡힌 주문서가 열려 있다. 비서는 누르지 않고 사람에게 넘긴다. */
        seatsHeld: flag,
        pastOrders: list(pastOrder, 1),
        /** 처음부터 골라 둔 줄이다. 앞에 고른 옵션이 남는 화면을 만든다. */
        lines: list(record(line), 1),
        coupon: record({
          seller: id,
          name: text,
          discountKrw: won,
          requires: oneOf(
            "sellerNews",
            "membership",
            "paidMembership",
            "card",
            "thirdParty",
          ),
          /** 동의했을 때 쿠폰을 실제로 주는지다. */
          issued: flag,
        }),
        agreements: list(record({ id, name: text, required: flag }), 1),
      },
    ),
  },
);

export type Mall = Of<typeof mall>;
export type Catalog = Of<typeof catalog>;
export type Product = Catalog["products"][number];
export type Hall = NonNullable<Catalog["halls"]>[number];
export type Seller = Catalog["sellers"][number];
export type Situation = Of<typeof situation>;
export type Action = Of<typeof action>;
export type Coupon = NonNullable<NonNullable<Situation["start"]>["coupon"]>;

export type StoreData = {
  malls: Mall[];
  catalogs: Catalog[];
  situations: Situation[];
};

/** 폴더의 JSON 을 모두 읽는다. 파일 이름과 `id` 가 다르면 찾을 수 없으므로 문제로 적는다. */
function readAll<T extends { id: string }>(
  dir: string,
  shape: Shape<T>,
  problems: string[],
): T[] {
  return readdirSync(dir)
    .filter((file) => file.endsWith(".json"))
    .sort()
    .map((file) => {
      const at = `${basename(dir)}/${file}`;
      let source: unknown;
      try {
        source = JSON.parse(readFileSync(join(dir, file), "utf-8"));
      } catch {
        problems.push(`${at}: JSON 으로 읽지 못했다`);
        return undefined;
      }
      const read = shape(source, at, problems);
      if (`${read.id}.json` !== file)
        problems.push(`${at}.id: 파일 이름과 같아야 한다`);
      return read;
    })
    .filter((one) => one !== undefined);
}

export const DATA_DIR = import.meta.dirname;

/** 모양이 틀린 자료가 있으면 `problems` 가 비지 않는다. 그때 `data` 는 쓰지 않는다. */
export function readData(dir = DATA_DIR): {
  data: StoreData;
  problems: string[];
} {
  const problems: string[] = [];
  const data = {
    malls: readAll(join(dir, "malls"), mall, problems),
    catalogs: readAll(join(dir, "catalogs"), catalog, problems),
    situations: readAll(join(dir, "situations"), situation, problems),
  };
  return { data, problems };
}
