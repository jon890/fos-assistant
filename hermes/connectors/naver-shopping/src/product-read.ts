import {
  BUY_VISIBLE,
  OPEN_OPTION_LISTS,
  PRODUCT_SCREEN_OPTIONS,
  PRODUCT_STATE,
} from "./expressions.ts";
import { ToolError } from "./errors.ts";
import { MissingFields, parseStoreProduct } from "./parse-product.ts";
import { parseScreenOptions, withScreenOptions } from "./screen-options.ts";
import type { Page } from "./tab.ts";
import { parseJson, type Json } from "./values.ts";

/** 화면이 그려지기를, 옵션 드롭다운을 연 뒤 상태를 다시 묻는 간격. 기다리는 시간은 탭 설정(`optionWaitMs`)이다. */
const OPTION_POLL_MS = 250;

/** 상품 식이 준 글에서 상품 칸을 꺼낸다. 상태가 없으면 바뀐 화면, 상품이 없으면 `null` 이다. */
function productValue(raw: unknown): Json {
  const wrapped = parseJson(raw) as
    { present?: unknown; value?: unknown } | undefined;
  if (wrapped?.present !== true) throw new MissingFields(["preloaded_state"]);
  return wrapped.value;
}

/**
 * 옵션을 읽지 못한 까닭의 고정 낱말. 진단 줄의 `missing` 에 넣는다(design.md 「준비 진단」). 화면 글은 담지 않는다.
 * - `screen_not_drawn`: 기다리는 동안 화면 드롭다운도 「구매하기」 도 그려지지 않았다
 * - `screen_values_empty`: 화면 드롭다운은 있는데 값이 빈 묶음이 있다(여러 단계 옵션의 다음 단계)
 * - `no_option_button`: 열 옵션 드롭다운 단추를 찾지 못했다
 * - `options_not_loaded`: 드롭다운을 열었는데 기다리는 동안 상태에 옵션이 들어오지 않았다
 */
export type OptionsUnknownReason =
  | "screen_not_drawn"
  | "screen_values_empty"
  | "no_option_button"
  | "options_not_loaded";

/** 상품 상태 칸과 그것을 바꾼 결과. 주문서 준비와 채우기가 옵션 조합을 다시 볼 때 상태 칸을 쓴다. */
export type StoreRead = {
  value: Json;
  product: NonNullable<ReturnType<typeof parseStoreProduct>>;
  /** 옵션을 상태가 아니라 화면 드롭다운에서 읽었다. 준비가 조합 대신 묶음별 값으로 맞춘다. */
  fromScreen?: true;
  /** `options_unknown` 으로 끝난 까닭. 탭 없이 읽었거나 옵션을 읽었으면 없다. */
  unknownReasons?: OptionsUnknownReason[];
};

/** 화면 식의 답에 필수 옵션 드롭다운이 하나라도 그려졌는가. 값이 비었어도 그려진 것이다. */
function screenDrawn(raw: Json) {
  const required = (raw as { required?: unknown } | null | undefined)?.required;
  return Array.isArray(required) && required.length > 0;
}

/**
 * 스마트스토어·브랜드스토어 상품을 읽는다. 상품이 없으면 `NAVER_SHOPPING_NOT_FOUND` 다.
 * 옵션이 있는데(`optionUsable`) 상태에 옵션이 없고 탭이 열려 있으면 먼저 누르지 않고 화면에 그려진 드롭다운(`PRODUCT_SCREEN_OPTIONS`,
 * 2026-11-29 브랜드스토어 실측)을 읽는다. 준비 상태가 된 직후에는 구매 상자가 아직 그려지지 않았을 수 있어(2026-11-16 실측: 1초쯤 늦다)
 * 화면 드롭다운이나 「구매하기」 가 보일 때까지 다시 묻는다(design.md 「화면 드롭다운 옵션」). 필수 옵션을 읽으면 그것으로 끝낸다.
 * 못 읽으면 옵션 드롭다운을 한 번만 열고(`OPEN_OPTION_LISTS`) 상태를 다시 묻는다(design.md 「옵션 드롭다운 열기(PR3c)」).
 * 그래도 없으면 `options_unknown` 이 붙은 그대로이고 까닭(`unknownReasons`)을 함께 준다.
 * 값을 고르거나 다른 단추를 누르지 않고, 닫는 식도 부르지 않는다. 읽기 탭은 정상으로 끝나면 탭째 닫힌다.
 * 브라우저 연결이 끊기면 식이 던진 연결 오류(`NAVER_SHOPPING_BROWSER_UNREACHABLE`)가 그대로 나간다. 옵션을 모르는 것으로 바꾸지 않는다.
 */
export async function readStore(
  raw: unknown,
  url: string,
  page?: Page,
): Promise<StoreRead> {
  let value = productValue(raw);
  let product = parseStoreProduct(value, url);
  if (product === null) throw new ToolError("NAVER_SHOPPING_NOT_FOUND");
  if (!product.options_unknown || !page) return { value, product };
  const reasons: OptionsUnknownReason[] = [];
  const drawnBy = Date.now() + Math.min(page.optionWaitMs, page.remaining());
  while (true) {
    const rawScreen = parseJson(await page.evaluate(PRODUCT_SCREEN_OPTIONS));
    const screen = parseScreenOptions(rawScreen);
    if (screen !== null)
      return {
        value,
        product: withScreenOptions(product, screen),
        fromScreen: true,
      };
    if (screenDrawn(rawScreen)) {
      reasons.push("screen_values_empty");
      break;
    }
    // 「구매하기」 가 보이면 구매 상자를 그린 것이다. 화면 드롭다운이 없는 상품이라 드롭다운 열기로 넘어간다.
    if ((await page.evaluate(BUY_VISIBLE)) === true) break;
    if (Date.now() >= drawnBy) {
      reasons.push("screen_not_drawn");
      break;
    }
    await Bun.sleep(
      Math.min(OPTION_POLL_MS, Math.max(1, drawnBy - Date.now())),
    );
  }
  if ((await page.evaluate(OPEN_OPTION_LISTS)) !== true)
    return {
      value,
      product,
      unknownReasons: [...reasons, "no_option_button"],
    };
  const until = Date.now() + Math.min(page.optionWaitMs, page.remaining());
  while (true) {
    const again = productValue(await page.evaluate(PRODUCT_STATE));
    const parsed = parseStoreProduct(again, url);
    if (parsed === null) throw new ToolError("NAVER_SHOPPING_NOT_FOUND");
    value = again;
    product = parsed;
    if (!product.options_unknown) return { value, product };
    if (Date.now() >= until)
      return {
        value,
        product,
        unknownReasons: [...reasons, "options_not_loaded"],
      };
    await Bun.sleep(Math.min(OPTION_POLL_MS, Math.max(1, until - Date.now())));
  }
}
