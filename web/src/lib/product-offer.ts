import { callConnectorApi } from "./connector-action.ts";

/**
 * 상품 고르기 카드다. 서비스 이름을 모르고 플러그인이 낸 원문만으로 그린다.
 * 원문의 모양과 예상 합계는 `docs/features/connectors/purchase-flow/design.md` 의 「PR3 상품 고르기 카드」 가 갖는다.
 */
export type OfferValue = {
  label: string;
  extra_krw: number | null;
  sold_out: boolean | null;
};

export type OfferGroup = { name: string; values: OfferValue[] };

export type OfferSeller = {
  store: string;
  url: string;
  price_krw: number;
  options: OfferGroup[];
  options_unknown: boolean;
  shipping: { fee_krw: number | null; free_over_krw: number | null };
  regional_extra: boolean;
};

export type OfferOther = { store: string; price_krw: number; url: string };

export type OfferSnapshot = {
  v: 1;
  title: string;
  image_url: string | null;
  last_purchase: { amount_krw: number; paid_at: string } | null;
  compare_url: string | null;
  sellers: OfferSeller[];
  others: OfferOther[];
  defaults: { options: string[]; quantity: number } | null;
};

export type OfferStatus = "OPEN" | "CHOSEN" | "CANCELLED" | "EXPIRED";

export const OFFER_STATUSES: readonly OfferStatus[] = [
  "OPEN",
  "CHOSEN",
  "CANCELLED",
  "EXPIRED",
];

/** 서버가 적은 고른 값이다. 금액은 서버가 원문으로 다시 계산한 값이다. */
export type OfferChoiceView = {
  seller: number;
  store: string;
  options: string[];
  quantity: number;
  total_krw: number;
};

export type ProductOffer = {
  offerId: string;
  status: OfferStatus;
  expiresAt: string;
  /** 카드를 띄운 실행 트리의 루트. 그 답 아래에 그린다 */
  rootExecutionId: number | null;
  snapshot: OfferSnapshot;
  choice: OfferChoiceView | null;
  actionId: string | null;
};

/** 판매처 단추가 보내는 고른 값이다. 금액은 보내지 않는다. */
export type OfferChoice = {
  seller: number;
  options: Record<string, string>;
  quantity: number;
};

export const QUANTITY_MAX = 99;
const AMOUNT_BOUND = 1_000_000_000;

/**
 * 그 판매처를 고른 값의 예상 합계다. `(판매가 + 고른 옵션 추가 금액 합) × 수량 + 기본 배송비` 이고, 무료 조건 금액이 있고 상품
 * 금액이 그 이상이면 배송비는 0 이다. 읽지 못한 추가 금액은 0 으로 본다. 고를 수 없으면 `null` 이다.
 * Control Plane 의 `OfferSnapshot.price` 와 같은 식이고 같은 사례 표(`test/resources/offer-total-v1.json`)로 검사한다.
 */
export function offerTotal(
  seller: OfferSeller,
  options: Record<string, string>,
  quantity: number,
): number | null {
  if (
    !Number.isInteger(quantity) ||
    quantity < 1 ||
    quantity > QUANTITY_MAX ||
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
    if (value === undefined || value.sold_out === true) return null;
    extra += value.extra_krw ?? 0;
  }
  const item = (seller.price_krw + extra) * quantity;
  const free = seller.shipping.free_over_krw;
  const shipping = free !== null && item >= free ? 0 : seller.shipping.fee_krw;
  const total = item + shipping;
  if (item <= 0 || total >= AMOUNT_BOUND) return null;
  return total;
}

/** 단추를 둘 수 있는 판매처인가. 옵션이나 배송비를 모르면 가격과 링크만 보인다. */
export function sellerUsable(seller: OfferSeller): boolean {
  return !seller.options_unknown && seller.shipping.fee_krw !== null;
}

/**
 * 판매처들의 옵션 묶음을 이름별로 합친 칸이다. 값도 이름별로 합치고 처음 나온 차례를 지킨다.
 * 단추를 둘 수 없는 판매처의 묶음은 넣지 않는다.
 */
export function offerGroups(sellers: OfferSeller[]): OfferGroup[] {
  const groups: OfferGroup[] = [];
  for (const seller of sellers) {
    if (!sellerUsable(seller)) continue;
    for (const group of seller.options) {
      let merged = groups.find((item) => item.name === group.name);
      if (!merged) {
        merged = { name: group.name, values: [] };
        groups.push(merged);
      }
      for (const value of group.values)
        if (!merged.values.some((item) => item.label === value.label))
          merged.values.push(value);
    }
  }
  return groups;
}

/**
 * 처음 골라 둘 값이다. 미리 고른 값과 같은 글의 값이 있는 묶음은 그 값을, 값이 하나뿐인 묶음은 그 값을 고른다.
 * 나머지 묶음은 비워 두어 사용자가 고르기 전에는 단추가 꺼진다.
 */
export function initialChoice(snapshot: OfferSnapshot): {
  options: Record<string, string>;
  quantity: number;
} {
  const wanted = snapshot.defaults?.options ?? [];
  const options: Record<string, string> = {};
  for (const group of offerGroups(snapshot.sellers)) {
    const found = group.values.find((value) => wanted.includes(value.label));
    if (found) options[group.name] = found.label;
    else if (group.values.length === 1)
      options[group.name] = group.values[0].label;
  }
  return { options, quantity: snapshot.defaults?.quantity ?? 1 };
}

/**
 * 서버에 적힌 고른 값을 옵션 칸의 값으로 바꾼다. 고른 값의 옵션 글은 그 판매처 묶음 차례다. 고르지 않은 카드나 판매처 번호가
 * 원문에 없으면 `null` 이다. 이미 고른 카드는 이 값을 보인다.
 */
export function savedChoice(
  offer: ProductOffer,
): { options: Record<string, string>; quantity: number } | null {
  const chosen = offer.choice;
  const seller = chosen ? offer.snapshot.sellers[chosen.seller] : undefined;
  if (!chosen || !seller) return null;
  const options: Record<string, string> = {};
  seller.options.forEach((group, index) => {
    const label = chosen.options[index];
    if (label !== undefined) options[group.name] = label;
  });
  return { options, quantity: chosen.quantity };
}

/** 고른 값 가운데 추가 금액을 읽지 못한 값이 있는가. 카드가 「주문서에서 확인돼요」 를 보인다. */
export function unknownExtra(
  seller: OfferSeller,
  options: Record<string, string>,
): boolean {
  return seller.options.some((group) =>
    group.values.some(
      (value) =>
        value.label === options[group.name] && value.extra_krw === null,
    ),
  );
}

/** 지금 누를 수 있는 카드인가. 수명은 서버 시각 `expiresAt` 이다. */
export function offerOpen(offer: ProductOffer, now: number): boolean {
  return offer.status === "OPEN" && now < Date.parse(offer.expiresAt);
}

export const readProductOffers = (conversationId: string) =>
  callConnectorApi<ProductOffer[]>(
    `/api/chat/conversations/${conversationId}/product-offers`,
  );

export const chooseProductOffer = (offerId: string, choice: OfferChoice) =>
  callConnectorApi<ProductOffer>(`/api/product-offers/${offerId}/choose`, {
    method: "POST",
    body: choice,
  });

export const cancelProductOffer = (offerId: string) =>
  callConnectorApi<ProductOffer>(`/api/product-offers/${offerId}/cancel`, {
    method: "POST",
  });
