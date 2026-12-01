/**
 * 상태에 옵션 칸이 없는 상품의 화면 드롭다운(`PRODUCT_SCREEN_OPTIONS`, 2026-11-29 브랜드스토어 실측)을 옵션 묶음으로 바꾼다.
 * 고른 값을 맞추는 일은 `parse-product.ts` 의 `chooseOption` 이 한다.
 */
import {
  OPTION_GROUPS_MAX,
  OPTION_LABEL_MAX,
  OPTION_VALUES_MAX,
  type OptionGroup,
  type OptionValue,
  type parseStoreProduct,
} from "./parse-product.ts";
import { list, pick, text, type Json } from "./values.ts";

/** 화면 값 글 끝의 추가 금액 표시(「(+12,900원)」, 「(-1,000원)」). 2026-11-29 실측. */
const SCREEN_EXTRA = /^(.*?)\s*\(\s*([+-])\s*([0-9][0-9,]*)\s*원\s*\)$/;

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

/** 화면 드롭다운의 추가 옵션만 읽는다. 값이 빈 묶음은 뺀다. 필수 옵션을 상품 요청 응답에서 읽었을 때 쓴다. */
export function parseScreenSupplements(raw: Json): OptionGroup[] {
  return (screenGroups(pick(raw, ["supplements"]))?.groups ?? []).filter(
    (group) => group.values.length > 0,
  );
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
