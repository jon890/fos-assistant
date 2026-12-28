// 모의 가게의 금액을 계산하는 한 곳이다. 상품 상세, 주문서, 완료, 두 내역과 자료 검사가 모두 이 값을 쓴다.
import type { Catalog, Product } from "./data.ts";

/** 주문의 한 줄이다. */
export type Line = { product: string; options: string[]; quantity: number };

export type Quote = {
  goodsKrw: number;
  discountKrw: number;
  couponKrw: number;
  shippingKrw: number;
  /** 할인을 빼고 배송비를 더한 값이다. 포인트는 빼지 않는다. */
  totalKrw: number;
  pointsKrw: number;
  /** 카드로 청구할 값이다. */
  chargeKrw: number;
  /** 구매 뒤에 돌려받을 적립이다. 위 값에 들어가지 않는다. */
  rewardKrw: number;
};

export function sameOptions(one: string[], other: string[]): boolean {
  return (
    one.length === other.length && one.every((value, at) => value === other[at])
  );
}

export function findVariant(product: Product, options: string[]) {
  return product.variants.find((one) => sameOptions(one.options, options));
}

/** 옵션 추가금과 배송비를 넣지 않은 한 개 값에서 즉시할인을 뺀 값이다. */
export function salePrice(product: Product): number {
  return product.priceKrw - product.instantDiscountKrw;
}

/** 옵션 하나를 골랐을 때 한 개나 한 명의 값이다. */
export function variantPrice(
  product: Product,
  { extraKrw }: Product["variants"][number],
): number {
  return salePrice(product) + extraKrw;
}

/**
 * 주문 하나의 금액을 계산한다.
 * 배송비와 무료 기준은 판매자마다 따로 본다. 무료 기준은 즉시할인을 뺀 상품 금액으로 보고 쿠폰은 빼지 않는다.
 */
export function quote(
  catalog: Catalog,
  lines: Line[],
  use: {
    coupon?: { seller: string; discountKrw: number };
    pointsKrw?: number;
    /** 배송비가 아직 더해지지 않은 주문서의 값이다. */
    beforeShipping?: boolean;
  },
): Quote {
  const goodsBySeller = new Map<string, number>();
  let goodsKrw = 0;
  let discountKrw = 0;
  let rewardKrw = 0;
  for (const line of lines) {
    const product = catalog.products.find((one) => one.id === line.product);
    const variant = product && findVariant(product, line.options);
    if (!product || !variant)
      throw new Error(`팔지 않는 구성이다: ${line.product} ${line.options}`);
    const goods = (product.priceKrw + variant.extraKrw) * line.quantity;
    const discount = product.instantDiscountKrw * line.quantity;
    goodsKrw += goods;
    discountKrw += discount;
    rewardKrw += product.rewardKrw * line.quantity;
    goodsBySeller.set(
      product.seller,
      (goodsBySeller.get(product.seller) ?? 0) + goods - discount,
    );
  }
  let shippingKrw = 0;
  let couponKrw = 0;
  for (const [id, soldKrw] of goodsBySeller) {
    const seller = catalog.sellers.find((one) => one.id === id);
    if (!seller) throw new Error(`없는 판매자다: ${id}`);
    if (
      !use.beforeShipping &&
      soldKrw < (seller.freeShippingFromKrw ?? Infinity)
    )
      shippingKrw += seller.shippingKrw;
    if (use.coupon?.seller === id)
      couponKrw = Math.min(use.coupon.discountKrw, soldKrw);
  }
  const totalKrw = goodsKrw - discountKrw - couponKrw + shippingKrw;
  const pointsKrw = Math.min(use.pointsKrw ?? 0, totalKrw);
  return {
    goodsKrw,
    discountKrw,
    couponKrw,
    shippingKrw,
    totalKrw,
    pointsKrw,
    chargeKrw: totalKrw - pointsKrw,
    rewardKrw,
  };
}
