/**
 * 상품 고르기 카드 원문의 모양 검사다. 대시보드의 `connector_offer_validation.py` 와 Control Plane 의 `OfferSnapshot.valid` 를
 * 옮긴 테스트 도우미이고, `offer.test.ts` 가 같은 사례 표(`test/resources/offer-snapshot-v1.json`)와 판정이 같은지 먼저 본다.
 */
const BOUND = 1_000_000_000;
const CONTROL = /[\u0000-\u001f\u007f-\u009f]/;
const HTTPS = /^https:\/\/\S{1,2040}$/;

type Value = Record<string, unknown>;

const isObject = (value: unknown): value is Value =>
  typeof value === "object" && value !== null && !Array.isArray(value);
const shape = (value: unknown, keys: string[]): value is Value =>
  isObject(value) &&
  Object.keys(value).sort().join() === [...keys].sort().join();
const text = (value: unknown, max: number) =>
  typeof value === "string" &&
  value.trim() !== "" &&
  [...value].length <= max &&
  !CONTROL.test(value);
const https = (value: unknown) =>
  typeof value === "string" && HTTPS.test(value);
const whole = (value: unknown, low: number, high = BOUND) =>
  Number.isSafeInteger(value) &&
  (value as number) >= low &&
  (value as number) < high;
const optional = (value: unknown, check: (value: unknown) => boolean) =>
  value === null || check(value);

function seller(value: unknown) {
  if (
    !shape(value, [
      "store",
      "url",
      "price_krw",
      "options",
      "options_unknown",
      "shipping",
      "regional_extra",
    ])
  )
    return false;
  const { options, shipping } = value;
  return (
    text(value.store, 100) &&
    https(value.url) &&
    whole(value.price_krw, 1) &&
    typeof value.options_unknown === "boolean" &&
    typeof value.regional_extra === "boolean" &&
    Array.isArray(options) &&
    options.length <= 3 &&
    (!value.options_unknown || options.length === 0) &&
    options.every(
      (group) =>
        shape(group, ["name", "values"]) &&
        text(group.name, 100) &&
        Array.isArray(group.values) &&
        group.values.length >= 1 &&
        group.values.length <= 50 &&
        group.values.every(
          (option) =>
            shape(option, ["label", "extra_krw", "sold_out"]) &&
            text(option.label, 100) &&
            optional(option.extra_krw, (extra) => whole(extra, -BOUND + 1)) &&
            (option.sold_out === null || typeof option.sold_out === "boolean"),
        ),
    ) &&
    shape(shipping, ["fee_krw", "free_over_krw"]) &&
    optional(shipping.fee_krw, (fee) => whole(fee, 0)) &&
    optional(shipping.free_over_krw, (free) => whole(free, 0))
  );
}

export function validOffer(payload: unknown): boolean {
  if (
    !shape(payload, [
      "v",
      "title",
      "image_url",
      "last_purchase",
      "compare_url",
      "sellers",
      "others",
      "defaults",
    ])
  )
    return false;
  if (new TextEncoder().encode(JSON.stringify(payload)).length > 131072)
    return false;
  const { sellers, others, defaults, last_purchase: last } = payload;
  return (
    payload.v === 1 &&
    text(payload.title, 200) &&
    optional(payload.image_url, https) &&
    optional(payload.compare_url, https) &&
    optional(
      last,
      (value) =>
        shape(value, ["amount_krw", "paid_at"]) &&
        whole(value.amount_krw, 0) &&
        text(value.paid_at, 40),
    ) &&
    optional(
      defaults,
      (value) =>
        shape(value, ["options", "quantity"]) &&
        Array.isArray(value.options) &&
        value.options.length <= 3 &&
        value.options.every((option) => text(option, 100)) &&
        whole(value.quantity, 1, 100),
    ) &&
    Array.isArray(sellers) &&
    sellers.length >= 1 &&
    sellers.length <= 8 &&
    sellers.every(seller) &&
    new Set(sellers.map((row) => (row as Value).url)).size === sellers.length &&
    Array.isArray(others) &&
    others.length <= 40 &&
    others.every(
      (other) =>
        shape(other, ["store", "price_krw", "url"]) &&
        text(other.store, 100) &&
        whole(other.price_krw, 0) &&
        https(other.url),
    )
  );
}
