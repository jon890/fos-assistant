/**
 * 상품 화면이 따로 부르는 상품 요청과 혜택 요청의 응답을 읽는다(2026-12-01 실측, 구조만).
 * 탭이 받아 둔 응답 본문(`Page.response`)만 읽고, 요청을 새로 보내지 않는다. 칸 이름은 `fields.ts` 의 `STORE_API`, `BENEFIT` 가 갖는다.
 */
import { BENEFIT, STORE_API } from "./fields.ts";
import { STORE_HOSTS } from "./urls.ts";
import { pick, won, type Json } from "./values.ts";

/** 탭이 받아 둘 응답인가. 스마트스토어·브랜드스토어의 상품 요청과 혜택 요청만이다. */
export function isStoreApi(url: URL) {
  return (
    url.protocol === "https:" &&
    STORE_HOSTS.has(url.hostname.toLowerCase()) &&
    (STORE_API.product.test(url.pathname) ||
      STORE_API.benefits.test(url.pathname))
  );
}

/** 상품 주소의 `/products/<번호>`. 없으면 `null`. */
export function productNumber(url: string) {
  try {
    return /\/products\/([0-9]+)/.exec(new URL(url).pathname)?.[1] ?? null;
  } catch {
    return null;
  }
}

/** 그 상품 번호의 상품 요청 응답인가. 같은 화면이 다른 상품을 부르는 요청은 고르지 않는다. */
export const productApi = (no: string) => (url: URL) =>
  isStoreApi(url) && STORE_API.product.exec(url.pathname)?.[1] === no;

/** 그 상품 번호의 혜택 요청 응답인가. */
export const benefitsApi = (no: string) => (url: URL) =>
  isStoreApi(url) && STORE_API.benefits.exec(url.pathname)?.[1] === no;

/**
 * 상태의 상품 칸에 상품 응답의 옵션 칸(`STORE_API.optionKeys`)을 덮는다. 응답이 객체가 아니면 그대로 둔다.
 * 응답의 다른 칸(이름, 가격, 배송)은 덮지 않는다. 그 칸은 상태로 실측했다.
 */
export function withApiOptions(value: Json, api: Json): Json {
  if (
    api === null ||
    typeof api !== "object" ||
    Array.isArray(api) ||
    value === null ||
    typeof value !== "object"
  )
    return value;
  const merged: Record<string, Json> = { ...(value as Record<string, Json>) };
  for (const key of STORE_API.optionKeys)
    if ((api as Record<string, Json>)[key] !== undefined)
      merged[key] = (api as Record<string, Json>)[key];
  return merged;
}

/** 적립 하나. 금액을 모르면 `amount_krw` 가 `null` 이고 % 만 있을 수 있다. */
export type PointEntry = {
  kind:
    | "naver_pay_purchase"
    | "seller_purchase"
    | "membership"
    | "review"
    | "card"
    | "voucher"
    | "pay_money"
    | "bankbook";
  amount_krw: number | null;
  rate_percent: number | null;
};

/** 조건부 적립 하나와 그 조건. */
export type ConditionalPoint = PointEntry & { condition: string };

/**
 * 상품 상세의 적립 묶음(사용자 결정 2026-12-01).
 * - `sure`: 꼭 받는 적립. 네이버페이 구매 기본 적립과 판매자 구매 적립, 로그인한 사용자가 멤버십 회원이면 멤버십 적립
 * - `conditional`: 리뷰, 카드, 바우처, 페이머니·통장 적립과 비회원의 멤버십 적립. 조건을 함께 싣는다
 * - `max_points_krw`: 화면의 「최대 적립 포인트」 와 같은 값
 */
export type Benefits = {
  sure_points_krw: number;
  sure: PointEntry[];
  conditional: ConditionalPoint[];
  max_points_krw: number | null;
  /** 로그인한 사용자가 멤버십 회원인가. 응답에서 읽지 못하면 `null` 이다. */
  membership: boolean | null;
};

/** 조건부 적립의 조건 글. 고정 글이라 화면 글을 싣지 않는다. */
const CONDITIONS = {
  review: "리뷰를 쓰면 받는다",
  card: "네이버 현대카드로 결제하면 받는다",
  voucher: "바우처를 등록하면 받는다",
  pay_money: "네이버페이 머니로 결제하면 받는다",
  bankbook: "네이버페이 통장으로 결제하면 받는다",
  membership: "네이버플러스 멤버십 회원이면 받는다",
  membership_unknown:
    "네이버플러스 멤버십 회원이면 받는다(회원인지 확인하지 못했다)",
} as const;

/** 0 이상의 % 값. 소수도 받는다. */
function rate(value: Json) {
  return typeof value === "number" && Number.isFinite(value) && value >= 0
    ? value
    : null;
}

/** 적립 칸 하나를 금액과 % 로 읽는다. 둘 다 없거나 둘 다 0 이면 `null` 이다. */
function entry(
  point: Json,
  kind: PointEntry["kind"],
  maxAmount = false,
): PointEntry | null {
  if (point === null || typeof point !== "object") return null;
  const amount =
    won(pick(point, BENEFIT.amount)) ??
    (maxAmount ? won(pick(point, BENEFIT.maxAmount)) : null);
  const percent = rate(pick(point, BENEFIT.rate));
  if ((amount ?? 0) === 0 && (percent ?? 0) === 0) return null;
  return { kind, amount_krw: amount, rate_percent: percent };
}

/**
 * 혜택 응답 본문을 적립 묶음으로 읽는다. 적립 결과나 기본 구매 적립 금액을 읽지 못하면 `null` 이다.
 * 꼭 받는 적립의 합은 금액을 아는 항목만 더한다. 페이머니·통장 적립은 최대 적립에 들지 않는 조건부 적립이다.
 */
export function parseBenefits(raw: Json): Benefits | null {
  const result = pick(raw, BENEFIT.result);
  if (result === undefined || typeof result !== "object") return null;
  const base = entry(pick(result, BENEFIT.basePurchase), "naver_pay_purchase");
  const baseAmount = won(
    pick(pick(result, BENEFIT.basePurchase), BENEFIT.amount),
  );
  if (baseAmount === null) return null;
  const memberFlag =
    pick(result, BENEFIT.isMember) ?? pick(raw, BENEFIT.isMember);
  const membership = typeof memberFlag === "boolean" ? memberFlag : null;
  const sure: PointEntry[] = [];
  const conditional: ConditionalPoint[] = [];
  if (base) sure.push(base);
  const seller = entry(pick(result, BENEFIT.sellerPurchase), "seller_purchase");
  if (seller) sure.push(seller);
  const member = entry(pick(result, BENEFIT.membership), "membership");
  if (member && membership === true) sure.push(member);
  else if (member)
    conditional.push({
      ...member,
      condition:
        membership === false
          ? CONDITIONS.membership
          : CONDITIONS.membership_unknown,
    });
  const reviews = [
    won(pick(result, BENEFIT.adminReview)),
    won(pick(result, BENEFIT.sellerReview)),
  ].filter((amount): amount is number => amount !== null);
  const review = reviews.reduce((sum, amount) => sum + amount, 0);
  if (review > 0)
    conditional.push({
      kind: "review",
      amount_krw: review,
      rate_percent: null,
      condition: CONDITIONS.review,
    });
  for (const [kind, keys, max] of [
    ["card", BENEFIT.card, true],
    ["voucher", BENEFIT.voucher, false],
    ["pay_money", BENEFIT.payMoney, false],
    ["bankbook", BENEFIT.bankbook, false],
  ] as const) {
    const found = entry(pick(result, keys), kind, max);
    if (found) conditional.push({ ...found, condition: CONDITIONS[kind] });
  }
  return {
    sure_points_krw: sure.reduce(
      (sum, point) => sum + (point.amount_krw ?? 0),
      0,
    ),
    sure,
    conditional,
    max_points_krw: won(pick(result, BENEFIT.total)),
    membership,
  };
}
