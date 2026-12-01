/**
 * 결제 내역의 항목을 구매 내역 결과로 바꾸는 순수 함수다. 규칙은 docs/features/connectors/naver-shopping/design.md 의
 * 「PR5 지난 구매 내역(REQ15)」 이 갖는다. 결과에는 상품명, 판매처, 수량, 금액, 결제일, 상품 주소, 상태 코드만 넣는다.
 */
import { ORDER_SERVICE_TYPE } from "./fields.ts";
import { STORE_MAX, TITLE_MAX } from "./parse-search.ts";
import { classifyUrl } from "./urls.ts";
import { list, text, won, type Json } from "./values.ts";

/** 수량으로 받는 가장 큰 값. 주문서 준비의 수량 상한(99)보다 넉넉히 둔다. 그 밖은 읽지 못한 값이다. */
const QUANTITY_LIMIT = 9_999;
const STATUS_WORD = /^[A-Z_]{1,40}$/;

export type Purchase = {
  title: string;
  store: string | null;
  quantity: number | null;
  amount_krw: number | null;
  paid_at: string;
  /** 「주소 분류」 의 `store` 갈래일 때만 정리한 상품 주소다. 아니면 재구매로 잇지 못한다. */
  url: string | null;
  status: string | null;
};

/** 칸을 읽지 못해 결과를 낼 수 없다. 도구가 진단 줄을 남기고 `PAGE_CHANGED` 로 끝낸다. */
export class PurchasesChanged extends Error {
  constructor(readonly field: "purchases" | "purchase_item") {
    super(field);
  }
}

function quantityOf(value: Json): number | null {
  return typeof value === "number" &&
    Number.isSafeInteger(value) &&
    value >= 1 &&
    value <= QUANTITY_LIMIT
    ? value
    : null;
}

/**
 * 고정 식이 준 배열에서 `ORDER` 항목만 화면 차례대로 읽는다. 상품명이나 시각을 읽지 못한 항목은 뺀다.
 * 배열이 아니거나, 주문이 있는데 하나도 읽지 못했으면 칸 위치가 바뀐 것이라 지어내지 않고 실패한다. 빈 목록은 정상이다.
 */
export function parsePurchases(raw: Json): Purchase[] {
  if (!Array.isArray(raw)) throw new PurchasesChanged("purchases");
  let orders = 0;
  const read: Purchase[] = [];
  for (const value of raw) {
    if (value === null || typeof value !== "object" || Array.isArray(value))
      continue;
    const picked = value as Record<string, Json>;
    if (picked.serviceType !== ORDER_SERVICE_TYPE) continue;
    orders++;
    const title = text(picked.title, TITLE_MAX);
    const date = picked.date;
    if (
      title === null ||
      typeof date !== "number" ||
      !Number.isSafeInteger(date) ||
      date <= 0
    )
      continue;
    const target = classifyUrl(picked.productUrl);
    const amount =
      list(picked.amounts)
        .map(won)
        .find((candidate): candidate is number => candidate !== null) ?? null;
    read.push({
      title,
      store: text(picked.store, STORE_MAX),
      quantity: quantityOf(picked.quantity),
      amount_krw: amount,
      paid_at: new Date(date).toISOString(),
      url: target?.kind === "store" ? target.url : null,
      status:
        typeof picked.status === "string" && STATUS_WORD.test(picked.status)
          ? picked.status
          : null,
    });
  }
  if (orders > 0 && read.length === 0)
    throw new PurchasesChanged("purchase_item");
  return read;
}
