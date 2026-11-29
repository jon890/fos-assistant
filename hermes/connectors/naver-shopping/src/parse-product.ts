import { CATALOG, FREE_DELIVERY, PRODUCT, SALE_STATUS } from "./fields.ts";
import { STORE_MAX, TITLE_MAX } from "./parse-search.ts";
import { ToolError } from "./errors.ts";
import { list, pick, text, won, type Json } from "./values.ts";

export const OPTION_GROUPS_MAX = 20;
export const OPTION_VALUES_MAX = 100;
const OPTION_LABEL_MAX = 100;

type OptionValue = {
  label: string;
  extra_krw: number | null;
  sold_out: boolean | null;
};

/** 읽지 못한 필수 칸의 이름을 담아 던진다. 부르는 쪽이 진단 줄에 싣고 `PAGE_CHANGED` 로 끝낸다. */
export class MissingFields extends Error {
  constructor(readonly fields: string[]) {
    super("missing_fields");
  }
}

/**
 * 조합형 옵션을 묶음별 값 목록으로 바꾼다. 조합형으로 읽은 값이 없으면 표준옵션(`standardGroups`)을 본다. 첫 묶음은 값마다 추가 금액(그 값 조합의 가장 작은 추가 금액)과 품절(모든 조합의
 * 재고가 0)을 싣는다. 둘째 묶음부터는 값의 이름만 싣는다. 고른 조합의 금액과 재고는 주문서 준비가 다시 읽는다.
 */
function options(product: Json) {
  // 옵션을 쓰지 않는 상품(실측)은 옵션 칸이 아예 없다. true 인데 칸을 못 찾으면 지어내지 않고 빈 목록과 `unknown` 으로 둔다.
  // 옵션 목록은 사람이 드롭다운을 눌러야 실려 처음 상태에 없다(2026-11-13 실측).
  if (pick(product, PRODUCT.optionUsable) === false)
    return { options: [], truncated: false, unknown: false };
  const groups = list(pick(product, PRODUCT.optionGroups)).slice(
    0,
    OPTION_GROUPS_MAX,
  );
  const combinations = list(pick(product, PRODUCT.combinations));
  let truncated = false;
  const result = groups.map((group, index) => {
    const nameKey = PRODUCT.combinationNames[index];
    const byLabel = new Map<string, { extras: number[]; stocks: number[] }>();
    for (const combination of combinations) {
      const label = nameKey
        ? text(pick(combination, [nameKey]), OPTION_LABEL_MAX)
        : null;
      if (label === null) continue;
      const seen = byLabel.get(label) ?? { extras: [], stocks: [] };
      const extra = won(pick(combination, PRODUCT.combinationPrice));
      const stock = won(pick(combination, PRODUCT.combinationStock));
      if (extra !== null) seen.extras.push(extra);
      if (stock !== null) seen.stocks.push(stock);
      byLabel.set(label, seen);
    }
    if (byLabel.size > OPTION_VALUES_MAX) truncated = true;
    const values: OptionValue[] = [...byLabel]
      .slice(0, OPTION_VALUES_MAX)
      .map(([label, seen]) => ({
        label,
        extra_krw:
          index === 0 && seen.extras.length ? Math.min(...seen.extras) : null,
        sold_out:
          index === 0 && seen.stocks.length
            ? seen.stocks.every((stock) => stock === 0)
            : null,
      }));
    return {
      name:
        text(pick(group, PRODUCT.groupName), OPTION_LABEL_MAX) ??
        `옵션 ${index + 1}`,
      values,
    };
  });
  if (list(pick(product, PRODUCT.optionGroups)).length > OPTION_GROUPS_MAX)
    truncated = true;
  // 조합형 칸으로 읽은 값이 없을 때만 표준옵션을 본다. 조합형은 조합별 추가 금액과 재고가 있어 그쪽을 먼저 믿는다.
  if (result.every((group) => group.values.length === 0)) {
    const standard = standardGroups(product);
    if (standard.groups.length)
      return {
        options: standard.groups,
        truncated: standard.truncated,
        unknown: false,
      };
  }
  const unknown =
    pick(product, PRODUCT.optionUsable) === true &&
    result.every((group) => group.values.length === 0);
  return { options: result, truncated, unknown };
}

/**
 * 표준옵션(`optionStandards`, 2026-11-16 실측)을 그룹 이름별 값 목록으로 묶는다. 그룹과 값은 처음 나온 차례를 지킨다.
 * 항목에 가격·재고 칸이 없어 값마다 추가 금액과 품절은 지어내지 않고 `null` 로 둔다. 같은 그룹의 같은 값은 한 번만 싣는다.
 * 그룹 이름이나 값 글이 빈 항목은 건너뛴다.
 */
function standardGroups(product: Json) {
  const byGroup = new Map<string, string[]>();
  for (const item of list(pick(product, PRODUCT.standards))) {
    const group = text(pick(item, PRODUCT.standardGroup), OPTION_LABEL_MAX);
    const label = text(pick(item, PRODUCT.standardValue), OPTION_LABEL_MAX);
    if (group === null || label === null) continue;
    const labels = byGroup.get(group) ?? [];
    if (!labels.includes(label)) labels.push(label);
    byGroup.set(group, labels);
  }
  const entries = [...byGroup];
  const truncated =
    entries.length > OPTION_GROUPS_MAX ||
    entries.some(([, labels]) => labels.length > OPTION_VALUES_MAX);
  const groups = entries.slice(0, OPTION_GROUPS_MAX).map(([name, labels]) => ({
    name,
    values: labels.slice(0, OPTION_VALUES_MAX).map((label): OptionValue => ({
      label,
      extra_krw: null,
      sold_out: null,
    })),
  }));
  return { groups, truncated };
}

/** 조합형 칸이 비고 표준옵션으로 옵션을 읽은 상품인가. 준비가 조합 대신 묶음별 값으로 맞춘다. */
function usesStandards(value: Json) {
  return (
    list(pick(value, PRODUCT.combinations)).length === 0 &&
    standardGroups(value).groups.length > 0
  );
}

/** 화면 값 글 끝의 추가 금액 표시(「(+12,900원)」, 「(-1,000원)」). 2026-11-29 실측. */
const SCREEN_EXTRA = /^(.*?)\s*\(\s*([+-])\s*([0-9][0-9,]*)\s*원\s*\)$/;

type OptionGroup = { name: string; values: OptionValue[] };

/** 화면 값 글 하나를 값 이름과 추가 금액으로 나눈다. 표시가 없으면 0 원이다(`SCREEN_OPTIONS` 주석). */
function screenValue(raw: string): OptionValue | null {
  const found = SCREEN_EXTRA.exec(raw);
  const label = text(found ? found[1] : raw, OPTION_LABEL_MAX);
  if (label === null) return null;
  const amount = found ? Number(found[3]!.replace(/,/g, "")) : 0;
  if (!Number.isSafeInteger(amount)) return null;
  return {
    label,
    extra_krw: found?.[2] === "-" ? -amount : amount,
    sold_out: null,
  };
}

/** 화면 식이 준 갈래 하나(`[{name, values}]`)를 옵션 묶음으로 바꾼다. 모양이 틀리면 `null` 이다. */
function screenGroups(raw: Json) {
  if (!Array.isArray(raw)) return null;
  let truncated = raw.length > OPTION_GROUPS_MAX;
  const groups: OptionGroup[] = [];
  for (const [index, group] of raw.slice(0, OPTION_GROUPS_MAX).entries()) {
    const values = list(pick(group, ["values"]));
    if (values.length > OPTION_VALUES_MAX) truncated = true;
    const parsed = values
      .slice(0, OPTION_VALUES_MAX)
      .map((value) => (typeof value === "string" ? screenValue(value) : null))
      .filter((value): value is OptionValue => value !== null);
    groups.push({
      name:
        text(pick(group, ["name"]), OPTION_LABEL_MAX) ?? `옵션 ${index + 1}`,
      values: parsed,
    });
  }
  return { groups, truncated };
}

/**
 * 상태에 옵션이 없는 상품의 화면 드롭다운(`PRODUCT_SCREEN_OPTIONS`)을 읽는다. 필수 옵션은 `options`, 추가 옵션은 `supplements` 다.
 * 필수 옵션 묶음이 하나도 없거나 값이 빈 묶음이 있으면(다음 단계 값이 아직 그려지지 않은 여러 단계 옵션) `null` 이고 부르는 쪽은
 * 지금처럼 `options_unknown` 으로 둔다. 추가 옵션은 읽지 못해도 필수 옵션만 낸다.
 */
export function parseScreenOptions(raw: Json) {
  const required = screenGroups(pick(raw, ["required"]));
  if (
    required === null ||
    required.groups.length === 0 ||
    required.groups.some((group) => group.values.length === 0)
  )
    return null;
  const supplements = screenGroups(pick(raw, ["supplements"]));
  return {
    options: required.groups,
    truncated: required.truncated,
    supplements: (supplements?.groups ?? []).filter(
      (group) => group.values.length > 0,
    ),
  };
}

type StoreProduct = NonNullable<ReturnType<typeof parseStoreProduct>>;

/** 상태로 읽은 상품에 화면에서 읽은 옵션을 넣는다. `options_unknown` 을 떼고, 추가 옵션이 있으면 `supplements` 를 더한다. */
export function withScreenOptions(
  product: StoreProduct,
  screen: NonNullable<ReturnType<typeof parseScreenOptions>>,
): StoreProduct {
  const {
    options_unknown: _unknown,
    options_truncated: _cut,
    ...rest
  } = product;
  return {
    ...rest,
    options: screen.options,
    ...(screen.truncated ? { options_truncated: true as const } : {}),
    ...(screen.supplements.length ? { supplements: screen.supplements } : {}),
  };
}

/** 스마트스토어·브랜드스토어 상품. 상태는 있는데 상품이 없으면 `null` 이고 부르는 쪽이 `NOT_FOUND` 로 끝낸다. */
export function parseStoreProduct(product: Json, url: string) {
  if (product === null || product === undefined) return null;
  const title = text(pick(product, PRODUCT.title), TITLE_MAX);
  const salePrice = won(pick(product, PRODUCT.salePrice));
  const discounted = won(pick(product, PRODUCT.discountedPrice));
  const delivery = pick(product, PRODUCT.delivery);
  const missing = [
    ...(title === null ? ["title"] : []),
    ...(salePrice === null && discounted === null ? ["price"] : []),
    ...(delivery === undefined ? ["delivery"] : []),
  ];
  if (missing.length) throw new MissingFields(missing);
  const { options: groups, truncated, unknown } = options(product);
  const free = pick(delivery, PRODUCT.feeType) === FREE_DELIVERY;
  // 유료 배송의 기본 배송비가 비면 미확인으로 둔다. 0 으로 바꾸면 비교 가격을 실제보다 낮게 보인다.
  return {
    kind: "store" as const,
    url,
    title,
    store: text(pick(product, PRODUCT.store), STORE_MAX),
    price_krw: discounted ?? salePrice,
    options: groups,
    ...(truncated ? { options_truncated: true as const } : {}),
    ...(unknown ? { options_unknown: true as const } : {}),
    /** 추가 옵션(사용자가 말하지 않으면 고르지 않는다). 화면에서 읽었을 때만 있다. */
    supplements: undefined as OptionGroup[] | undefined,
    shipping: {
      fee_krw: free ? 0 : won(pick(delivery, PRODUCT.baseFee)),
      free_over_krw: free ? null : won(pick(delivery, PRODUCT.freeOver)),
      regional_extra: PRODUCT.regional.some(
        (key) => (won(pick(delivery, [key])) ?? 0) > 0,
      ),
    },
    naver_pay_buy: pick(product, PRODUCT.status) === SALE_STATUS,
  };
}

/**
 * 고정 식이 준 묶음 객체들에서 연 주소의 `/catalog/<번호>` 와 `nCatalogId` 가 같은 것을 고른다. 비교·추천 묶음이 앞서 실려도
 * 맞는 묶음을 찾고, 없으면 다른 상품의 값을 내지 않고 `catalog_id` 가 빠졌다고 알린다.
 */
export function selectCatalog(candidates: Json, url: string): Json {
  if (!Array.isArray(candidates) || candidates.length === 0)
    throw new MissingFields(["catalog"]);
  const urlId = /\/catalog\/([0-9]+)$/.exec(url)?.[1];
  const same = candidates.filter(
    (candidate) =>
      urlId !== undefined &&
      String(pick(candidate, CATALOG.catalogId) ?? "") === urlId,
  );
  if (same.length === 0) throw new MissingFields(["catalog_id"]);
  // 같은 번호의 값이 빈 사본이 앞서 실려도 이름과 최저가가 읽히는 묶음을 고른다. 모두 비었으면 첫 것을 넘겨 parse 가 빠진 칸을 알린다.
  return (
    same.find(
      (candidate) =>
        text(pick(candidate, CATALOG.title), TITLE_MAX) !== null &&
        won(pick(candidate, CATALOG.lowestPrice)) !== null,
    ) ?? same[0]
  );
}

/**
 * 가격비교 묶음(주소 번호와 같은 묶음은 `selectCatalog` 가 이미 골랐다). 이름, 최저가, 배송비만 읽는다. 판매처별 가격 목록은 읽는 칸을 가려내지 못해 지어내지 않고 빈 `sellers` 에
 * `offers_unknown: true` 를 실어, 담당이 판매처별 가격을 사용자의 「내 브라우저」 에서 확인하게 한다.
 */
export function parseCatalog(state: Json, url: string) {
  if (state === null || typeof state !== "object")
    throw new MissingFields(["catalog"]);
  const title = text(pick(state, CATALOG.title), TITLE_MAX);
  const lowest = won(pick(state, CATALOG.lowestPrice));
  if (title === null || lowest === null) {
    throw new MissingFields([
      ...(title === null ? ["title"] : []),
      ...(lowest === null ? ["lowest_price"] : []),
    ]);
  }
  return {
    kind: "catalog" as const,
    url,
    title,
    lowest_price_krw: lowest,
    delivery_fee_krw: won(pick(state, CATALOG.deliveryFee)),
    lowest_price_with_fee_krw: won(pick(state, CATALOG.lowestPriceWithFee)),
    regional_extra: text(pick(state, CATALOG.regionalNote), 200) !== null,
    sellers: [] as never[],
    offers_unknown: true as const,
  };
}

/** 고른 옵션 조합. `extra_krw` 는 그 조합의 추가 금액, `sold_out` 은 재고가 0 인지(재고 칸이 없으면 거짓)다. */
export type ChosenOption = {
  /** 화면의 옵션 값 글(옵션 단계 순서). 채우기가 층에서 이 글로 고른다. */
  labels: string[];
  /** 카드에 보일 `{name, value}`. 이름은 옵션 묶음 이름이다. */
  shown: { name: string; value: string }[];
  extra_krw: number;
  sold_out: boolean;
};

/**
 * 옵션 글을 상품 상태의 조합 하나로 맞춘다(design.md 「도구(PR3c)」). 옵션 없는 상품은 빈 글만 받는다.
 * 맞는 조합이 없거나 둘 이상이면 `NAVER_SHOPPING_OPTION_MISMATCH`, 옵션 목록을 읽지 못했으면 `NAVER_SHOPPING_OPTIONS_UNKNOWN` 이다.
 * 조합의 추가 금액 칸이 비면 지어내지 않고 바뀐 화면으로 본다. 단계는 `combinationNames` 의 수(셋)까지다.
 * 조합형 칸이 없고 표준옵션으로 읽은 상품은 `chooseStandard` 가 묶음마다 값 하나로 맞춘다.
 */
export function chooseOption(
  value: Json,
  product: NonNullable<ReturnType<typeof parseStoreProduct>>,
  wanted: string[],
  fromScreen = false,
): ChosenOption {
  if (product.options_unknown)
    throw new ToolError("NAVER_SHOPPING_OPTIONS_UNKNOWN");
  const groups = product.options;
  const labels = singleValues(groups, wanted).map((label) =>
    text(label, OPTION_LABEL_MAX),
  );
  if (labels.some((label) => label === null))
    throw new ToolError("NAVER_SHOPPING_OPTION_MISMATCH");
  if (groups.length === 0) {
    if (labels.length) throw new ToolError("NAVER_SHOPPING_OPTION_MISMATCH");
    return { labels: [], shown: [], extra_krw: 0, sold_out: false };
  }
  if (
    groups.length > PRODUCT.combinationNames.length ||
    labels.length !== groups.length
  )
    throw new ToolError("NAVER_SHOPPING_OPTION_MISMATCH");
  if (fromScreen) return chooseScreen(groups, labels as string[]);
  if (usesStandards(value))
    return chooseStandard(value, groups, labels as string[]);
  const matches = list(pick(value, PRODUCT.combinations)).filter(
    (combination) =>
      labels.every(
        (label, index) =>
          text(
            pick(combination, [PRODUCT.combinationNames[index]!]),
            OPTION_LABEL_MAX,
          ) === label,
      ),
  );
  if (matches.length !== 1)
    throw new ToolError("NAVER_SHOPPING_OPTION_MISMATCH");
  // 조합의 추가 금액은 음수(더 싼 옵션)일 수 있다.
  const rawExtra = pick(matches[0], PRODUCT.combinationPrice);
  const extra =
    typeof rawExtra === "number" && Number.isSafeInteger(rawExtra)
      ? rawExtra
      : null;
  if (extra === null) throw new MissingFields(["option_price"]);
  const stock = won(pick(matches[0], PRODUCT.combinationStock));
  return {
    labels: labels as string[],
    shown: groups.map((group, index) => ({
      name: group.name,
      value: labels[index]!,
    })),
    extra_krw: extra,
    sold_out: stock === 0,
  };
}

/**
 * 필수 옵션 묶음마다 값이 하나뿐이면 고를 것이 없다. 옵션 글이 비었거나, 그 묶음의 이름(화면 드롭다운 단추의 글)을 값처럼 주었으면
 * 그 하나뿐인 값으로 바꾼다(2026-11-29 운영: 사용자가 단추 글 「괴물 접착 클리어겔 1m」 을 옵션 이름으로 알려 주었고 값 글은 달랐다).
 * 값이 둘 이상인 묶음이 있으면 받은 글을 그대로 둔다.
 */
function singleValues(
  groups: { name: string; values: OptionValue[] }[],
  wanted: string[],
) {
  if (groups.length === 0 || groups.some((group) => group.values.length !== 1))
    return wanted;
  if (wanted.length === 0) return groups.map((group) => group.values[0]!.label);
  if (wanted.length !== groups.length) return wanted;
  return wanted.map((label, index) =>
    label === groups[index]!.name ? groups[index]!.values[0]!.label : label,
  );
}

/**
 * 화면 드롭다운에서 읽은 옵션(`PRODUCT_SCREEN_OPTIONS`)의 옵션 글을 묶음마다 값 하나로 맞춘다. 추가 금액은 값 글의 표시를 더한 것이다.
 * 표시를 못 읽은 금액이 있어도 승인보다 큰 주문서 금액은 결과 판정이 넘기지 않는다(표준옵션과 같다). 재고는 화면에 없어 품절로 보지 않는다.
 * 추가 옵션(`supplements`)은 여기서 고르지 않는다.
 */
function chooseScreen(
  groups: { name: string; values: OptionValue[] }[],
  labels: string[],
): ChosenOption {
  let extra = 0;
  for (const [index, label] of labels.entries()) {
    const hits = groups[index]!.values.filter((entry) => entry.label === label);
    if (hits.length !== 1)
      throw new ToolError("NAVER_SHOPPING_OPTION_MISMATCH");
    extra += hits[0]!.extra_krw ?? 0;
  }
  return {
    labels,
    shown: groups.map((group, index) => ({
      name: group.name,
      value: labels[index]!,
    })),
    extra_krw: extra,
    sold_out: false,
  };
}

/**
 * 표준옵션 상품의 옵션 글을 묶음마다 값 하나로 맞춘다(design.md 「표준옵션(색상·사이즈)」). 묶음 차례대로 글이 그 묶음의 값과
 * 같아야 한다. 잘린 묶음에 든 값은 확인하지 못했으므로 맞지 않는 것으로 본다.
 * 항목에 가격 칸이 없어 추가 금액은 0 으로 계산한다. 실제 추가 금액이 있으면 채우기가 읽은 주문서 금액이 승인한 예상 합계보다 커지고,
 * 결과 판정이 결제를 넘기지 않는다(`PURCHASE_AMOUNT_CHANGED`). 조합별 재고 칸도 없어 상품 전체 재고가 0 일 때만 품절이다.
 * 고른 조합만 품절이면 층의 값이 막혀 있어(`aria-disabled`) 채우기가 「바로구매」 전에 멈춘다.
 */
function chooseStandard(
  value: Json,
  groups: { name: string; values: OptionValue[] }[],
  labels: string[],
): ChosenOption {
  const fits = labels.every(
    (label, index) =>
      groups[index]!.values.filter((entry) => entry.label === label).length ===
      1,
  );
  if (!fits) throw new ToolError("NAVER_SHOPPING_OPTION_MISMATCH");
  return {
    labels,
    shown: groups.map((group, index) => ({
      name: group.name,
      value: labels[index]!,
    })),
    extra_krw: 0,
    sold_out: won(pick(value, PRODUCT.stock)) === 0,
  };
}
