import {
  BUY_BOX_DRAWN,
  OPEN_OPTION_LISTS,
  PRODUCT_LAYOUT,
  PRODUCT_SCREEN_OPTIONS,
  PRODUCT_STATE,
} from "./expressions.ts";
import { logDiagnostic, ToolError } from "./errors.ts";
import { PRODUCT_STATE_PATH } from "./fields.ts";
import { MissingFields, parseStoreProduct } from "./parse-product.ts";
import {
  parseScreenOptions,
  parseScreenSupplements,
  withScreenOptions,
} from "./screen-options.ts";
import {
  benefitsApi,
  parseBenefits,
  productApi,
  productNumber,
  withApiOptions,
  type Benefits,
} from "./store-api.ts";
import type { Page } from "./tab.ts";
import { parseJson, type Json } from "./values.ts";

/** 화면이 그려지기를, 옵션 드롭다운을 연 뒤 상태를 다시 묻는 간격. 기다리는 시간은 탭 설정(`optionWaitMs`)이다. */
const OPTION_POLL_MS = 250;

/** 상품 식이 준 글에서 상품 칸을 꺼낸다. 상태가 없으면 바뀐 화면, 상품이 없으면 `null` 이다. */
function productValue(raw: unknown): Json {
  const wrapped = parseJson(raw) as
    | { present?: unknown; value?: unknown }
    | undefined;
  if (wrapped?.present !== true) throw new MissingFields(["preloaded_state"]);
  return wrapped.value;
}

/** 진단 줄 한 줄에 넣는 칸 이름 수. `logDiagnostic` 이 `missing` 을 이만큼만 받는다. */
const DIAGNOSTIC_CHUNK = 10;

/**
 * 칸 이름을 진단 줄의 낱말 꼴(영문 소문자, 숫자, `_`, `.`)로 바꾼다. `simpleProductForDetailPage` 는 `simple_product_for_detail_page` 가 된다.
 * 바꾼 뒤에도 꼴에 맞지 않으면(빈 이름, 60자 넘음) `logDiagnostic` 이 버린다.
 */
export function diagnosticKey(key: string) {
  return key
    .replace(/([a-z0-9])([A-Z])/g, "$1_$2")
    .toLowerCase()
    .replace(/[^a-z0-9_.]/g, "_");
}

/**
 * 상태는 있는데 상품이 없을 때 상품 식이 준 칸 이름을 진단 줄로 남기고 `NAVER_SHOPPING_NOT_FOUND` 를 던진다. 값은 남기지 않는다.
 * `parse.not_found` 줄이 찾던 칸과 상품 후보 칸(`candidate.<이름>`)을, `parse.not_found.keys` 줄들이 상태 최상위 칸 이름을 10개씩 남긴다.
 */
function notFound(raw: unknown, tool: string): never {
  const wrapped = parseJson(raw) as
    | { keys?: unknown; candidates?: unknown }
    | undefined;
  const words = (value: unknown) =>
    Array.isArray(value)
      ? value
          .filter((v): v is string => typeof v === "string")
          .map(diagnosticKey)
          // 영문과 숫자가 하나도 없는 이름(한글 이름 등)은 밑줄만 남아 뜻이 없으니 뺀다.
          .filter((word) => /[a-z0-9]/.test(word))
      : [];
  const keys = words(wrapped?.keys);
  logDiagnostic(
    tool,
    "parse.not_found",
    [
      ...PRODUCT_STATE_PATH.map(diagnosticKey),
      ...words(wrapped?.candidates).map((word) => `candidate.${word}`),
    ],
    undefined,
    { state_keys: String(keys.length) },
  );
  for (let i = 0; i < keys.length; i += DIAGNOSTIC_CHUNK)
    logDiagnostic(
      tool,
      "parse.not_found.keys",
      keys.slice(i, i + DIAGNOSTIC_CHUNK),
    );
  throw new ToolError("NAVER_SHOPPING_NOT_FOUND");
}

/**
 * 옵션을 읽지 못한 까닭의 고정 낱말. 진단 줄의 `missing` 에 넣는다(design.md 「준비 진단」). 화면 글은 담지 않는다.
 * - `api_not_loaded`: 기다리는 동안 상품 요청의 응답을 받지 못했거나 그 응답에도 옵션이 없었다
 * - `screen_not_drawn`: 기다리는 동안 화면 드롭다운도 「구매하기」 도 그려지지 않았다
 * - `screen_values_empty`: 화면 드롭다운은 있는데 값이 빈 묶음이 있다(여러 단계 옵션의 다음 단계)
 * - `no_option_button`: 열 옵션 드롭다운 단추를 찾지 못했다
 * - `options_not_loaded`: 드롭다운을 열었는데 기다리는 동안 상태에 옵션이 들어오지 않았다
 */
export type OptionsUnknownReason =
  | "api_not_loaded"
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
  /**
   * `options_unknown` 으로 끝난 까닭과 화면 모양(`layoutWords`). 탭 없이 읽었거나 옵션을 읽었으면 없다.
   * 진단 줄의 `missing` 에 그대로 넣는다.
   */
  unknownReasons?: string[];
};

/** 화면 식의 답에 필수 옵션 드롭다운이 하나라도 그려졌는가. 값이 비었어도 그려진 것이다. */
function screenDrawn(raw: Json) {
  const required = (raw as { required?: unknown } | null | undefined)?.required;
  return Array.isArray(required) && required.length > 0;
}

/**
 * 진단 줄에 넣을 화면 모양과 크기(`layout_wide`, `layout_narrow`, `layout_unknown`, `viewport_<폭>x<높이>`). 읽지 못하면 빈 목록이다.
 * 좁은 모양(1024px 이하)에는 옵션 드롭다운이 없어 옵션을 화면에서 읽지 못한다(2026-12-01 실측).
 */
export async function layoutWords(page: Page): Promise<string[]> {
  const raw = (await page.evaluate(PRODUCT_LAYOUT)) as {
    width?: unknown;
    height?: unknown;
    layout?: unknown;
  } | null;
  if (raw === null || typeof raw !== "object") return [];
  const size = (value: unknown) =>
    typeof value === "number" && Number.isSafeInteger(value) && value >= 0
      ? value
      : null;
  const width = size(raw.width);
  const height = size(raw.height);
  return [
    raw.layout === "wide" || raw.layout === "narrow"
      ? `layout_${raw.layout}`
      : "layout_unknown",
    ...(width !== null && height !== null
      ? [`viewport_${width}x${height}`]
      : []),
  ];
}

/**
 * 스마트스토어·브랜드스토어 상품을 읽는다. 상태에 상품이 없으면 탭이 받아 둔 상품 요청의 응답을 상품으로 읽는다(`apiProduct`).
 * 그 응답도 없으면 칸 이름 진단 줄(`tool` 이름으로)을 남기고 `NAVER_SHOPPING_NOT_FOUND` 다.
 * 옵션이 있는데(`optionUsable`) 상태에 옵션이 없고 탭이 열려 있으면 아래 차례로 읽는다. 앞에서 읽으면 거기서 끝낸다.
 * 1. 상품 화면이 따로 부른 상품 요청의 응답(조합, 가격, 재고. 2026-12-01 실측). 탭이 받아 둔 것을 기다려 읽고 요청을 새로 보내지 않는다
 * 2. 누르지 않고 화면에 그려진 드롭다운(`PRODUCT_SCREEN_OPTIONS`, 2026-11-29 브랜드스토어 실측). 준비 상태가 된 직후에는 구매 상자가
 *    아직 그려지지 않았을 수 있어(2026-11-16 실측: 1초쯤 늦다) 화면 드롭다운이나 구매 단추(`BUY_BOX_DRAWN`)가 보일 때까지 다시 묻는다
 * 3. 옵션 드롭다운을 한 번만 열고(`OPEN_OPTION_LISTS`) 상태를 다시 묻는다(design.md 「옵션 드롭다운 열기(PR3c)」)
 * 그래도 없으면 `options_unknown` 이 붙은 그대로이고 까닭과 화면 모양(`unknownReasons`)을 함께 준다.
 * 값을 고르거나 다른 단추를 누르지 않고, 닫는 식도 부르지 않는다. 읽기 탭은 정상으로 끝나면 탭째 닫힌다.
 * 브라우저 연결이 끊기면 식이 던진 연결 오류(`NAVER_SHOPPING_BROWSER_UNREACHABLE`)가 그대로 나간다. 옵션을 모르는 것으로 바꾸지 않는다.
 */
export async function readStore(
  raw: unknown,
  url: string,
  page?: Page,
  tool = "product_read",
): Promise<StoreRead> {
  const read = await readOptions(raw, url, tool, page);
  if (read.unknownReasons && page)
    return {
      ...read,
      unknownReasons: [...read.unknownReasons, ...(await layoutWords(page))],
    };
  return read;
}

async function readOptions(
  raw: unknown,
  url: string,
  tool: string,
  page?: Page,
): Promise<StoreRead> {
  let value = productValue(raw);
  let product = parseStoreProduct(value, url);
  // 상태에 상품이 없으면 화면이 받은 상품 요청의 응답이 상품이다(2026-12-13 실측). 응답도 없을 때만 NOT_FOUND 다.
  const fromApi = product === null;
  if (product === null) {
    const api = page ? await apiProduct(url, page) : null;
    if (api === null) notFound(raw, tool);
    ({ value, product } = api);
    // 응답에서 필수 옵션을 읽었으면 아래 응답 덮기 경로처럼 추가 옵션을 화면에서 함께 읽는다(PR #1837 리뷰).
    if (page && !product.options_unknown && product.options.length > 0)
      return { value, product: await withSupplements(product, page) };
  }
  if (!product.options_unknown || !page) return { value, product };
  const reasons: OptionsUnknownReason[] = [];
  const no = productNumber(url);
  // 응답으로 상품을 읽었으면 그 응답에도 옵션이 없던 것이다. 같은 응답을 다시 덮지 않고 화면으로 넘어간다.
  if (no !== null && !fromApi) {
    const body = await page.response(productApi(no), page.apiWaitMs);
    const merged = withApiOptions(value, parseJson(body));
    const parsed = parseStoreProduct(merged, url);
    if (parsed !== null && !parsed.options_unknown)
      return { value: merged, product: await withSupplements(parsed, page) };
  }
  reasons.push("api_not_loaded");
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
    // 구매 단추가 보이면 구매 상자를 그린 것이다. 화면 드롭다운이 없는 상품이라 드롭다운 열기로 넘어간다.
    if ((await page.evaluate(BUY_BOX_DRAWN)) === true) break;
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
    const rawAgain = await page.evaluate(PRODUCT_STATE);
    const again = productValue(rawAgain);
    const parsed = parseStoreProduct(again, url);
    // 응답으로 읽은 상품은 상태가 계속 비어 있다. 응답의 상품을 그대로 두고 기다린다.
    if (parsed === null && !fromApi) notFound(rawAgain, tool);
    if (parsed !== null) {
      value = again;
      product = parsed;
    }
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

/**
 * 필수 옵션을 상품 요청 응답에서 읽은 상품에 화면 드롭다운의 추가 옵션을 더한다. 누르지 않고 한 번 읽는다.
 * 추가 옵션은 응답 칸 꼴을 재지 않아 화면에서 읽는다(PR #1026 리뷰). 그려진 추가 옵션이 없으면 상품을 그대로 둔다.
 */
async function withSupplements(product: StoreRead["product"], page: Page) {
  const supplements = parseScreenSupplements(
    parseJson(await page.evaluate(PRODUCT_SCREEN_OPTIONS)),
  );
  return supplements.length ? { ...product, supplements } : product;
}

/**
 * 상태에 상품이 없을 때 탭이 받아 둔 그 상품 번호의 상품 요청 응답을 상품 칸으로 읽는다. 요청을 새로 보내지 않는다.
 * 응답의 칸 이름은 상태의 상품 칸과 같다(`PRODUCT`, 2026-12-13 실측). 받지 못했거나 객체가 아니면 `null` 이다.
 * 응답이 객체인데 필수 칸이 비면 `MissingFields` 가 그대로 나가 바뀐 화면으로 끝난다.
 */
async function apiProduct(url: string, page: Page) {
  const no = productNumber(url);
  if (no === null) return null;
  const value = parseJson(await page.response(productApi(no), page.apiWaitMs));
  if (value === null || typeof value !== "object" || Array.isArray(value))
    return null;
  const product = parseStoreProduct(value, url);
  return product === null ? null : { value, product };
}

/**
 * 상품 화면이 따로 부른 혜택 요청의 응답에서 적립 묶음을 읽는다(2026-12-01 실측). 탭이 받아 둔 것을 기다려 읽는다.
 * 받지 못했거나 읽지 못하면 `null` 이다. 상품 상세만 부르고, 주문서 준비와 채우기는 부르지 않는다(금액에 적립을 넣지 않는다).
 */
export async function readBenefits(
  url: string,
  page: Page,
): Promise<Benefits | null> {
  const no = productNumber(url);
  if (no === null) return null;
  return parseBenefits(
    parseJson(await page.response(benefitsApi(no), page.apiWaitMs)),
  );
}
