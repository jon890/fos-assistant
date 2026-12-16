import { PICKERS, type OfferPicker } from "./offer-state.ts";
import {
  safePurchaseApproval,
  type PurchaseApproval,
} from "./purchase-approval.ts";
import { safeLastChoice, type LastChoice } from "./last-choice.ts";

export {
  offerExpired,
  offerLive,
  offerPickerText,
  type OfferPicker,
} from "./offer-state.ts";

/**
 * 상품 고르기 카드다(docs/features/connectors/purchase-flow/design.md 의 「PR3 상품 고르기 카드」).
 * 카드는 플러그인이 낸 원문만으로 그리고 서비스 이름을 모른다.
 *
 * <p>예상 합계 식은 Control Plane 의 `OfferSnapshot` 과 같고 둘 다 `test/resources/offer-total-v1.json` 으로 검사한다.
 * 화면은 그리기만 하고, 판매처 단추를 누르면 서버가 원문으로 다시 계산한다.
 */

export const OFFER_STATUSES = [
  "OPEN",
  "CHOSEN",
  "CANCELLED",
  "EXPIRED",
  "FOLDED",
  "RETRIED",
] as const;
export type OfferStatus = (typeof OFFER_STATUSES)[number];
export const OFFER_QUANTITY_MAX = 99;
const AMOUNT_BOUND = 1_000_000_000;
const SELLERS_MAX = 8;
const OTHERS_MAX = 40;
const GROUPS_MAX = 3;
const VALUES_MAX = 50;
const UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

export type OfferOptionValue = {
  label: string;
  extra_krw: number | null;
  sold_out: boolean | null;
};
export type OfferOptionGroup = { name: string; values: OfferOptionValue[] };
export type OfferSeller = {
  store: string;
  url: string;
  price_krw: number;
  options: OfferOptionGroup[];
  options_unknown: boolean;
  shipping: { fee_krw: number | null; free_over_krw: number | null };
  regional_extra: boolean;
};
export type OfferOther = { store: string; price_krw: number; url: string };
export type OfferSnapshot = {
  title: string;
  image_url: string | null;
  last_purchase: { amount_krw: number; paid_at: string } | null;
  compare_url: string | null;
  sellers: OfferSeller[];
  others: OfferOther[];
  defaults: { options: string[]; quantity: number } | null;
};
/** 고른 값 가운데 화면이 보이는 칸이다. */
export type OfferChosen = {
  store: string;
  total_krw: number;
  quantity: number;
  by: OfferPicker;
};
export type ProductOffer = {
  offerId: string;
  status: OfferStatus;
  expiresAt: string;
  rootExecutionId: number | null;
  snapshot: OfferSnapshot;
  choice: OfferChosen | null;
  actionId: string | null;
  /** 주문서를 읽은 뒤의 최종 구매 승인 카드다. 없으면 `null` 이다 */
  purchaseApproval: PurchaseApproval | null;
  /**
   * 맡긴 구매의 마지막 선택 카드다(`last-choice.ts`). 있으면 `snapshot` 은 제목만 든 빈 원문이고 `choice` 와 `purchaseApproval` 은
   * 없다. 없으면 이전 방식의 판매처 고르기 카드다
   */
  lastChoice?: LastChoice;
};

/** 묶음 이름마다 고른 값 글이다. */
export type OfferOptions = Record<string, string>;

/**
 * 그 판매처를 고른 값의 예상 합계다. `(판매가 + 고른 옵션 추가 금액 합) × 수량 + 기본 배송비` 이고, 무료 조건 금액이 있고
 * 상품 금액이 그 이상이면 배송비는 0 이다. 읽지 못한 추가 금액은 0 으로 본다. 그 판매처에서 고를 수 없으면 `null` 이다.
 * 그 판매처에 없는 묶음의 고른 값은 보지 않는다.
 */
export function offerTotal(
  seller: OfferSeller,
  options: OfferOptions,
  quantity: number,
): number | null {
  if (
    !Number.isInteger(quantity) ||
    quantity < 1 ||
    quantity > OFFER_QUANTITY_MAX ||
    seller.options_unknown ||
    seller.shipping.fee_krw === null
  )
    return null;
  let extra = 0;
  for (const group of seller.options) {
    const chosen = Object.hasOwn(options, group.name)
      ? options[group.name]
      : undefined;
    const value = group.values.findLast(
      (candidate) => candidate.label === chosen,
    );
    if (!value || value.sold_out === true) return null;
    extra += value.extra_krw ?? 0;
  }
  const item = (seller.price_krw + extra) * quantity;
  const freeOver = seller.shipping.free_over_krw;
  const shipping =
    freeOver !== null && item >= freeOver ? 0 : seller.shipping.fee_krw;
  const total = item + shipping;
  if (item <= 0 || total >= AMOUNT_BOUND) return null;
  return total;
}

/** 고른 값 가운데 추가 금액을 읽지 못한 것이 있으면 참이다. 카드가 「옵션 추가 금액은 주문서에서 확인돼요」 를 보인다. */
export function unknownExtra(seller: OfferSeller, options: OfferOptions) {
  return seller.options.some((group) =>
    group.values.some(
      (value) =>
        value.label === options[group.name] && value.extra_krw === null,
    ),
  );
}

/**
 * 판매처들의 옵션 묶음을 이름별로 합치고 값은 글별로 합친다(설계 「옵션 칸 모양」). 차례는 처음 나온 차례다.
 * 옵션을 모르는 판매처는 넣지 않는다.
 */
export function mergedGroups(sellers: OfferSeller[]) {
  const groups = new Map<string, string[]>();
  for (const seller of sellers) {
    if (seller.options_unknown) continue;
    for (const group of seller.options) {
      const labels = groups.get(group.name) ?? [];
      for (const value of group.values)
        if (!labels.includes(value.label)) labels.push(value.label);
      groups.set(group.name, labels);
    }
  }
  return [...groups].map(([name, labels]) => ({ name, labels }));
}

/** 처음 고른 값이다. 미리 고른 값 글이 그 묶음에 있으면 그것을, 없으면 묶음의 첫 값을 고른다. 수량은 미리 고른 값이나 1 이다. */
export function initialChoice(snapshot: OfferSnapshot) {
  const defaults = snapshot.defaults?.options ?? [];
  const options: OfferOptions = {};
  for (const group of mergedGroups(snapshot.sellers))
    options[group.name] =
      group.labels.find((label) => defaults.includes(label)) ?? group.labels[0];
  return { options, quantity: snapshot.defaults?.quantity ?? 1 };
}

export function isOfferId(value: string) {
  return UUID_PATTERN.test(value);
}

/**
 * 판매처 단추가 보낸 본문이다. 모양이 틀리면 `null` 이다. 서버 라우트가 계약 칸만 옮긴다.
 */
export function safeOfferChoice(value: unknown) {
  const body = object(value);
  if (!body) return null;
  const options = object(body.options);
  if (
    !Number.isInteger(body.seller) ||
    (body.seller as number) < 0 ||
    (body.seller as number) >= SELLERS_MAX ||
    !Number.isInteger(body.quantity) ||
    (body.quantity as number) < 1 ||
    (body.quantity as number) > OFFER_QUANTITY_MAX ||
    !options ||
    Object.keys(options).length > GROUPS_MAX ||
    Object.entries(options).some(
      ([name, label]) => !text(name, 100) || !text(label, 100),
    )
  )
    return null;
  return {
    seller: body.seller as number,
    options: Object.fromEntries(Object.entries(options)) as OfferOptions,
    quantity: body.quantity as number,
  };
}

/**
 * Control Plane 이 준 카드 한 장에서 계약 칸만 옮긴다. 모양이 틀리면 던진다. 목록은 틀린 카드만 뺀다.
 */
export function safeProductOffer(value: unknown): ProductOffer {
  const item = need(object(value));
  const offerId = need(text(item.offerId, 36));
  const actionId = item.actionId == null ? null : need(text(item.actionId, 36));
  if (!isOfferId(offerId) || (actionId !== null && !isOfferId(actionId)))
    throw new Error();
  if (!OFFER_STATUSES.includes(item.status as OfferStatus)) throw new Error();
  const expiresAt = need(text(item.expiresAt, 64));
  if (Number.isNaN(Date.parse(expiresAt))) throw new Error();
  const root = item.rootExecutionId;
  const rootExecutionId =
    typeof root === "number" && Number.isSafeInteger(root) ? root : null;
  if (item.lastChoice != null)
    return {
      offerId,
      status: item.status as OfferStatus,
      expiresAt,
      rootExecutionId,
      snapshot: titleOnly(item.snapshot),
      choice: null,
      actionId,
      purchaseApproval: null,
      lastChoice: safeLastChoice(item.lastChoice),
    };
  return {
    offerId,
    status: item.status as OfferStatus,
    expiresAt,
    rootExecutionId,
    snapshot: safeSnapshot(item.snapshot),
    // 고르기 전에 시간이 지난 카드의 다시 찾기는 choice 에 누른 시각(`retried_at`)만 적는다. 고른 값이 아니므로 고르지 않은 카드로 읽는다.
    choice:
      item.choice == null || retriedOnly(item.status, item.choice)
        ? null
        : safeChosen(item.choice),
    actionId,
    purchaseApproval:
      item.purchaseApproval == null
        ? null
        : safePurchaseApproval(item.purchaseApproval),
  };
}

export function safeProductOffers(value: unknown): ProductOffer[] {
  if (!Array.isArray(value)) throw new Error();
  return value.flatMap((item) => {
    try {
      return [safeProductOffer(item)];
    } catch {
      return [];
    }
  });
}

function safeSnapshot(value: unknown): OfferSnapshot {
  const item = need(object(value));
  const last =
    item.last_purchase == null ? null : need(object(item.last_purchase));
  const defaults = item.defaults == null ? null : need(object(item.defaults));
  const sellers = list(item.sellers, SELLERS_MAX).map(safeSeller);
  if (sellers.length === 0) throw new Error();
  return {
    title: need(text(item.title, 200)),
    image_url: nullableHttps(item.image_url),
    last_purchase: last && {
      amount_krw: need(amount(last.amount_krw)),
      paid_at: need(text(last.paid_at, 40)),
    },
    compare_url: nullableHttps(item.compare_url),
    sellers,
    others: list(item.others, OTHERS_MAX).map((other) => {
      const row = need(object(other));
      return {
        store: need(text(row.store, 100)),
        price_krw: need(amount(row.price_krw)),
        url: need(https(row.url)),
      };
    }),
    defaults: defaults && {
      options: list(defaults.options, GROUPS_MAX).map((option) =>
        need(text(option, 100)),
      ),
      quantity: need(quantity(defaults.quantity)),
    },
  };
}

/** 마지막 선택 카드의 원문은 제목뿐이다. 후보는 `lastChoice` 에 있다 */
function titleOnly(value: unknown): OfferSnapshot {
  return {
    title: need(text(need(object(value)).title, 200)),
    image_url: null,
    last_purchase: null,
    compare_url: null,
    sellers: [],
    others: [],
    defaults: null,
  };
}

function safeSeller(value: unknown): OfferSeller {
  const item = need(object(value));
  const shipping = need(object(item.shipping));
  if (
    typeof item.options_unknown !== "boolean" ||
    typeof item.regional_extra !== "boolean"
  )
    throw new Error();
  return {
    store: need(text(item.store, 100)),
    url: need(https(item.url)),
    price_krw: need(amount(item.price_krw)),
    options: list(item.options, GROUPS_MAX).map((group) => {
      const row = need(object(group));
      return {
        name: need(text(row.name, 100)),
        values: list(row.values, VALUES_MAX).map((option) => {
          const entry = need(object(option));
          if (
            entry.extra_krw !== null &&
            !(
              Number.isSafeInteger(entry.extra_krw) &&
              Math.abs(entry.extra_krw as number) < AMOUNT_BOUND
            )
          )
            throw new Error();
          if (entry.sold_out !== null && typeof entry.sold_out !== "boolean")
            throw new Error();
          return {
            label: need(text(entry.label, 100)),
            extra_krw: entry.extra_krw as number | null,
            sold_out: entry.sold_out as boolean | null,
          };
        }),
      };
    }),
    options_unknown: item.options_unknown,
    shipping: {
      fee_krw:
        shipping.fee_krw === null ? null : need(amount(shipping.fee_krw)),
      free_over_krw:
        shipping.free_over_krw === null
          ? null
          : need(amount(shipping.free_over_krw)),
    },
    regional_extra: item.regional_extra,
  };
}

/** 다시 찾기의 누른 시각만 든 choice 다. 판매처를 고른 뒤의 다시 찾기는 고른 값을 함께 두므로 그대로 읽는다 */
function retriedOnly(status: unknown, choice: unknown): boolean {
  const row = object(choice);
  return status === "RETRIED" && row !== null && !Object.hasOwn(row, "store");
}

function safeChosen(value: unknown): OfferChosen {
  const item = need(object(value));
  return {
    store: need(text(item.store, 100)),
    total_krw: need(amount(item.total_krw)),
    quantity: need(quantity(item.quantity)),
    by: PICKERS.includes(item.by as OfferPicker)
      ? (item.by as OfferPicker)
      : "USER",
  };
}

function need<T>(value: T | null): T {
  if (value === null) throw new Error();
  return value;
}

function object(value: unknown): Record<string, unknown> | null {
  return value !== null && typeof value === "object" && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : null;
}

function list(value: unknown, max: number): unknown[] {
  if (!Array.isArray(value) || value.length > max) throw new Error();
  return value;
}

/** 공백이 아닌 한 줄 글이다. */
function text(value: unknown, max: number): string | null {
  return typeof value === "string" &&
    value.trim().length > 0 &&
    [...value].length <= max &&
    !/[\u0000-\u001f\u007f-\u009f]/.test(value)
    ? value
    : null;
}

function amount(value: unknown): number | null {
  return Number.isSafeInteger(value) &&
    (value as number) >= 0 &&
    (value as number) < AMOUNT_BOUND
    ? (value as number)
    : null;
}

function quantity(value: unknown): number | null {
  return Number.isInteger(value) &&
    (value as number) >= 1 &&
    (value as number) <= OFFER_QUANTITY_MAX
    ? (value as number)
    : null;
}

/** 링크와 사진은 https 주소만 그린다. */
function https(value: unknown): string | null {
  return typeof value === "string" && /^https:\/\/\S{1,2040}$/.test(value)
    ? value
    : null;
}

function nullableHttps(value: unknown): string | null {
  return value == null ? null : need(https(value));
}
