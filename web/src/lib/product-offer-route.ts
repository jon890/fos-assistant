import { callControlPlane } from "@/lib/control-plane";
import type { ControlPlaneResult } from "@/lib/control-plane-result";
import { isPublicId } from "@/lib/conversation-id";
import {
  OFFER_STATUSES,
  type OfferChoiceView,
  type OfferGroup,
  type OfferOther,
  type OfferSeller,
  type OfferSnapshot,
  type OfferStatus,
  type ProductOffer,
} from "@/lib/product-offer";

/**
 * 상품 고르기 카드의 서버 라우트 도우미다. Control Plane 응답에서 계약의 칸만 옮기고, 카드 원문의 모양을 다시 본다.
 * 모양은 Control Plane 의 `OfferSnapshot.valid` 와 같다. 어긋난 카드는 목록에서 빼고, 한 장짜리 응답이면 오류로 돌린다.
 */
const AMOUNT_BOUND = 1_000_000_000;
const CONTROL = /[\u0000-\u001f\u007f-\u009f]/;
const HTTPS = /^https:\/\/\S{1,2040}$/;

class Shape extends Error {}

function fail(): never {
  throw new Shape();
}

function record(value: unknown, keys?: string[]): Record<string, unknown> {
  if (!value || typeof value !== "object" || Array.isArray(value)) fail();
  const item = value as Record<string, unknown>;
  if (keys && !keys.every((key) => key in item)) fail();
  return item;
}

/** 카드 원문의 객체는 칸이 정확히 이것뿐이어야 한다. Control Plane 과 대시보드도 모르는 칸이 있으면 거절한다. */
function exact(value: unknown, keys: string[]): Record<string, unknown> {
  const item = record(value, keys);
  if (Object.keys(item).length !== keys.length) fail();
  return item;
}

function list(value: unknown, min: number, max: number): unknown[] {
  if (!Array.isArray(value) || value.length < min || value.length > max) fail();
  return value;
}

function line(value: unknown, max: number): string {
  if (
    typeof value !== "string" ||
    value.trim() === "" ||
    [...value].length > max ||
    CONTROL.test(value)
  )
    fail();
  return value;
}

function https(value: unknown): string {
  if (typeof value !== "string" || !HTTPS.test(value)) fail();
  return value;
}

function whole(value: unknown, low: number, high = AMOUNT_BOUND): number {
  if (
    !Number.isSafeInteger(value) ||
    (value as number) < low ||
    (value as number) >= high
  )
    fail();
  return value as number;
}

function bool(value: unknown): boolean {
  if (typeof value !== "boolean") fail();
  return value;
}

function nullable<T>(value: unknown, read: (value: unknown) => T): T | null {
  return value === null || value === undefined ? null : read(value);
}

function group(value: unknown): OfferGroup {
  const item = exact(value, ["name", "values"]);
  return {
    name: line(item.name, 100),
    values: list(item.values, 1, 50).map((raw) => {
      const option = exact(raw, ["label", "extra_krw", "sold_out"]);
      return {
        label: line(option.label, 100),
        extra_krw: nullable(option.extra_krw, (extra) =>
          whole(extra, -AMOUNT_BOUND + 1),
        ),
        sold_out: nullable(option.sold_out, bool),
      };
    }),
  };
}

function seller(value: unknown): OfferSeller {
  const item = exact(value, [
    "store",
    "url",
    "price_krw",
    "options",
    "options_unknown",
    "shipping",
    "regional_extra",
  ]);
  const shipping = exact(item.shipping, ["fee_krw", "free_over_krw"]);
  const unknown = bool(item.options_unknown);
  const options = list(item.options, 0, 3).map(group);
  if (unknown && options.length > 0) fail();
  return {
    store: line(item.store, 100),
    url: https(item.url),
    price_krw: whole(item.price_krw, 1),
    options,
    options_unknown: unknown,
    shipping: {
      fee_krw: nullable(shipping.fee_krw, (fee) => whole(fee, 0)),
      free_over_krw: nullable(shipping.free_over_krw, (free) => whole(free, 0)),
    },
    regional_extra: bool(item.regional_extra),
  };
}

function other(value: unknown): OfferOther {
  const item = exact(value, ["store", "price_krw", "url"]);
  return {
    store: line(item.store, 100),
    price_krw: whole(item.price_krw, 0),
    url: https(item.url),
  };
}

/** 카드 원문의 칸만 옮긴다. 모양이 어긋나면 던진다. */
export function safeSnapshot(value: unknown): OfferSnapshot {
  const item = exact(value, [
    "v",
    "title",
    "image_url",
    "last_purchase",
    "compare_url",
    "sellers",
    "others",
    "defaults",
  ]);
  if (item.v !== 1) fail();
  const sellers = list(item.sellers, 1, 8).map(seller);
  if (new Set(sellers.map((row) => row.url)).size !== sellers.length) fail();
  return {
    v: 1,
    title: line(item.title, 200),
    image_url: item.image_url === null ? null : https(item.image_url),
    last_purchase: nullable(item.last_purchase, (raw) => {
      const last = exact(raw, ["amount_krw", "paid_at"]);
      return {
        amount_krw: whole(last.amount_krw, 0),
        paid_at: line(last.paid_at, 40),
      };
    }),
    compare_url: item.compare_url === null ? null : https(item.compare_url),
    sellers,
    others: list(item.others, 0, 40).map(other),
    defaults: nullable(item.defaults, (raw) => {
      const defaults = exact(raw, ["options", "quantity"]);
      return {
        options: list(defaults.options, 0, 3).map((option) =>
          line(option, 100),
        ),
        quantity: whole(defaults.quantity, 1, 100),
      };
    }),
  };
}

function choice(value: unknown, snapshot: OfferSnapshot): OfferChoiceView {
  const item = record(value, [
    "seller",
    "store",
    "options",
    "quantity",
    "total_krw",
  ]);
  const index = whole(item.seller, 0, snapshot.sellers.length);
  return {
    seller: index,
    store: line(item.store, 100),
    options: list(item.options, 0, 3).map((option) => line(option, 100)),
    quantity: whole(item.quantity, 1, 100),
    total_krw: whole(item.total_krw, 1),
  };
}

/** 카드 한 장의 계약 칸만 옮긴다. 모양이 어긋나면 던진다. */
export function safeOffer(value: unknown): ProductOffer {
  const item = record(value, ["offerId", "status", "expiresAt", "snapshot"]);
  const offerId = line(item.offerId, 36);
  if (!isPublicId(offerId)) fail();
  const status = line(item.status, 20) as OfferStatus;
  if (!OFFER_STATUSES.includes(status)) fail();
  const expiresAt = line(item.expiresAt, 64);
  if (Number.isNaN(Date.parse(expiresAt))) fail();
  const snapshot = safeSnapshot(item.snapshot);
  const actionId = nullable(item.actionId, (raw) => line(raw, 36));
  if (actionId !== null && !isPublicId(actionId)) fail();
  return {
    offerId,
    status,
    expiresAt,
    rootExecutionId: nullable(item.rootExecutionId, (raw) =>
      whole(raw, 1, Number.MAX_SAFE_INTEGER),
    ),
    snapshot,
    choice: nullable(item.choice, (raw) => choice(raw, snapshot)),
    actionId,
  };
}

/** 목록은 모양이 맞는 카드만 남긴다. 한 장이 어긋나도 나머지 카드는 그린다. */
export function safeOffers(value: unknown): ProductOffer[] {
  if (!Array.isArray(value)) fail();
  return value.flatMap((row) => {
    try {
      return [safeOffer(row)];
    } catch (error) {
      if (error instanceof Shape) return [];
      throw error;
    }
  });
}

/** Control Plane 을 부르고 응답을 계약 칸으로 옮긴다. 응답 모양이 틀리면 고정 오류다. */
export async function productOfferCall<T>(
  path: string,
  read: (value: unknown) => T,
  init: { method?: string; body?: unknown } = {},
): Promise<ControlPlaneResult<T>> {
  try {
    const result = await callControlPlane<unknown>(path, init);
    if (!result.ok) return result;
    return { ...result, data: read(result.data) };
  } catch {
    return { ok: false, status: 502, code: "INTERNAL_ERROR", message: "" };
  }
}

/** 고르기 본문에서 계약 칸만 꺼낸다. 금액은 받지 않는다. 모양이 틀리면 `null` 이다. */
export function safeChoiceBody(body: Record<string, unknown>) {
  try {
    const options = record(body.options);
    const entries = Object.entries(options);
    if (entries.length > 3) fail();
    return {
      seller: whole(body.seller, 0, 8),
      options: Object.fromEntries(
        entries.map(([name, label]) => [line(name, 100), line(label, 100)]),
      ),
      quantity: whole(body.quantity, 1, 100),
    };
  } catch (error) {
    if (error instanceof Shape) return null;
    throw error;
  }
}
