import { diagnosticCode, logDiagnostic, ToolError } from "./errors.ts";
import { PRODUCT_STATE } from "./expressions.ts";
import { MissingFields, type OptionGroup } from "./parse-product.ts";
import { readStore, type StoreRead } from "./product-read.ts";
import { browserUrl, type Env } from "./session.ts";
import { readInTab, type TabOptions } from "./tab.ts";
import { productDetail } from "./tools.ts";
import { classifyUrl } from "./urls.ts";

/**
 * 상품 고르기 카드 도구다(docs/features/connectors/purchase-flow/design.md 의 「PR3 상품 고르기 카드」).
 * `assistant.json` 의 `execution_guard.offer_tool` 과 같다. 모델이 부르면 Control Plane 이 대시보드 준비 경로로 이 도구를
 * 모델 인자 그대로 한 번 부르고, 결과를 카드 줄로 남긴다. 결과의 모양은 `test/resources/offer-snapshot-v1.json` 이 갖는다.
 */
export const OFFER_TOOL = "prepare_offer";
/** 카드 하나의 바로 사는 판매처 수(설계 DECISION9). */
export const OFFER_SELLERS_MAX = 8;
/** 카드 원문의 옵션 묶음 수와 값 수, 다른 판매처 수의 상한. 대시보드와 Control Plane 의 모양 검사와 같다. */
const GROUPS_MAX = 3;
const VALUES_MAX = 50;
const OTHERS_MAX = 40;
const AMOUNT_BOUND = 1_000_000_000;
/** 이 시간이 지나면 남은 판매처와 가격비교 화면을 읽지 않는다(설계 「시간 제한」). */
const READ_BUDGET_MS = 14_000;
/** 탭 읽기 하나가 끝나야 하는 때. 대시보드의 준비 한도(20초)에서 서버 기동과 탭 닫기 몫을 남긴다. */
const READ_LIMIT_MS = 17_000;
/** 남은 시간이 이보다 짧으면 탭을 새로 열지 않는다. */
const READ_MIN_MS = 1_000;

export type OfferInput = {
  title: string;
  sellers: string[];
  compare_url?: string | null;
  last_purchase?: { amount_krw: number; paid_at: string } | null;
  defaults?: { options: string[]; quantity: number } | null;
};

export type OfferSeller = {
  store: string;
  url: string;
  price_krw: number;
  options: OptionGroup[];
  options_unknown: boolean;
  shipping: { fee_krw: number | null; free_over_krw: number | null };
  regional_extra: boolean;
};

export type OfferOther = { store: string; price_krw: number; url: string };

export type OfferDeps = {
  read: typeof readInTab;
  tab?: TabOptions;
  /** 가격비교 화면 읽기. 테스트가 바꿔 끼운다. */
  detail?: typeof productDetail;
  /** 시간 예산과 한도. 테스트가 줄인다. */
  budgetMs?: number;
  limitMs?: number;
};

/** 한 줄 글이다. 제어 문자를 받지 않는다. */
function line(value: unknown, max: number): value is string {
  return (
    typeof value === "string" &&
    value.trim() !== "" &&
    [...value].length <= max &&
    !/[\u0000-\u001f\u007f-\u009f]/.test(value)
  );
}

const whole = (value: unknown, low: number, high: number) =>
  Number.isSafeInteger(value) &&
  (value as number) >= low &&
  (value as number) < high;

/**
 * 입력을 검사한다. 판매처는 「주소 분류」 의 `store` 주소 1~8곳(같은 주소는 하나로), 가격비교 주소는 `catalog` 주소다.
 * 지난 구매와 미리 고른 값은 화면에 보이기만 하고 금액 계산에 쓰지 않는다. 어기면 `NAVER_SHOPPING_INVALID_INPUT` 이다.
 */
export function checkOfferInput(input: OfferInput) {
  const invalid = () => new ToolError("NAVER_SHOPPING_INVALID_INPUT");
  if (!line(input.title, 200) || !Array.isArray(input.sellers)) throw invalid();
  const urls: string[] = [];
  for (const raw of input.sellers) {
    const target = typeof raw === "string" ? classifyUrl(raw) : null;
    if (target?.kind !== "store") throw invalid();
    if (!urls.includes(target.url)) urls.push(target.url);
  }
  if (urls.length < 1 || urls.length > OFFER_SELLERS_MAX) throw invalid();
  let compare: string | null = null;
  if (input.compare_url != null) {
    const target =
      typeof input.compare_url === "string"
        ? classifyUrl(input.compare_url)
        : null;
    if (target?.kind !== "catalog") throw invalid();
    compare = target.url;
  }
  const last = input.last_purchase ?? null;
  if (
    last !== null &&
    !(whole(last.amount_krw, 0, AMOUNT_BOUND) && line(last.paid_at, 40))
  )
    throw invalid();
  const defaults = input.defaults ?? null;
  if (
    defaults !== null &&
    !(
      Array.isArray(defaults.options) &&
      defaults.options.length <= GROUPS_MAX &&
      defaults.options.every((option) => line(option, 100)) &&
      whole(defaults.quantity, 1, 100)
    )
  )
    throw invalid();
  return {
    title: input.title.trim(),
    sellers: urls,
    compare_url: compare,
    last_purchase: last && {
      amount_krw: last.amount_krw,
      paid_at: last.paid_at,
    },
    defaults: defaults && {
      options: [...defaults.options],
      quantity: defaults.quantity,
    },
  };
}

/**
 * 옵션 묶음을 카드 원문 꼴로 바꾼다. 옵션을 읽지 못했거나, 묶음이 3개를 넘거나, 값이 빈 묶음이 있거나, 묶음 이름이 겹치면
 * 고를 수 없는 판매처다. 고른 값은 묶음 이름으로 보내므로 이름이 겹치면 두 묶음을 가리지 못한다.
 * 값이 50개를 넘으면 앞 50개만 둔다.
 */
function offerOptions(read: StoreRead) {
  const groups = read.product.options;
  if (
    read.product.options_unknown ||
    groups.length > GROUPS_MAX ||
    groups.some((group) => group.values.length === 0) ||
    new Set(groups.map((group) => group.name)).size !== groups.length
  )
    return { options: [] as OptionGroup[], options_unknown: true };
  return {
    options: groups.map((group) => ({
      name: group.name,
      values: group.values.slice(0, VALUES_MAX).map((value) => ({
        label: value.label,
        extra_krw: value.extra_krw,
        sold_out: value.sold_out,
      })),
    })),
    options_unknown: false,
  };
}

/**
 * 다시 읽은 상품 하나를 판매처 칸으로 바꾼다. 네이버페이로 바로 살 수 없으면 가격과 링크만 보일 다른 판매처다.
 * 판매처 이름이나 가격을 읽지 못하면 지어내지 않고 `MissingFields` 로 던진다.
 */
export function offerSeller(
  read: StoreRead,
  url: string,
): { buy: OfferSeller } | { other: OfferOther } {
  const { product } = read;
  const missing = [
    ...(product.store === null ? ["store"] : []),
    ...(product.price_krw === null || product.price_krw < 1 ? ["price"] : []),
  ];
  if (missing.length) throw new MissingFields(missing);
  const store = product.store as string;
  const price = product.price_krw as number;
  if (!product.naver_pay_buy)
    return { other: { store, price_krw: price, url } };
  return {
    buy: {
      store,
      url,
      price_krw: price,
      ...offerOptions(read),
      shipping: {
        fee_krw: product.shipping.fee_krw,
        free_over_krw: product.shipping.free_over_krw,
      },
      regional_extra: product.shipping.regional_extra,
    },
  };
}

/** 사람이 풀어야 하는 화면이나 브라우저 문제라 다음 판매처도 읽지 못하는 오류인가. */
function stopsReading(error: unknown) {
  if (!(error instanceof ToolError)) return false;
  if (error.code === "NAVER_SHOPPING_BROWSER_UNREACHABLE") return true;
  return error.handoff !== null && error.handoff.need !== "unexpected_page";
}

/**
 * 판매처마다 상품 화면을 차례로 다시 읽어 카드 원문을 만든다. 금액과 옵션은 모두 다시 읽은 값이고, 모델이 준 값은 지난 구매와
 * 미리 고른 값뿐이다. 14초가 지나면 남은 판매처를 읽지 않고 읽은 판매처까지만 넣는다. 시간이 남으면 가격비교 화면을 읽어 제목,
 * 사진, 나머지 판매처를 채운다. 바로 살 판매처를 한 곳도 읽지 못하면 첫 오류 코드로 거절한다.
 * 결과는 모델이 아니라 대시보드 준비 경로가 받으므로, 사람이 해야 하는 화면은 그 탭을 남긴 채 넘기기 칸 없는 오류로 끝낸다.
 */
export async function prepareOffer(
  env: Env,
  raw: OfferInput,
  deps: OfferDeps = { read: readInTab },
) {
  const started = Date.now();
  const budget = deps.budgetMs ?? READ_BUDGET_MS;
  const limit = deps.limitMs ?? READ_LIMIT_MS;
  const left = () => limit - (Date.now() - started);
  const inBudget = () => Date.now() - started < budget && left() >= READ_MIN_MS;
  let stage = "input";
  try {
    const input = checkOfferInput(raw);
    const cdpUrl = browserUrl(env);
    stage = "sellers";
    const sellers: OfferSeller[] = [];
    const others: OfferOther[] = [];
    const missing = new Set<string>();
    let firstError: unknown = null;
    // 사람이 풀 화면을 만났으면 가격비교 화면도 열지 않는다. 새 탭을 열면 사람에게 남긴 탭이 닫힌다.
    let stopped = false;
    let title: string | null = null;
    let image: string | null = null;
    for (const url of input.sellers) {
      if (!inBudget()) {
        missing.add("budget");
        break;
      }
      try {
        const read = await deps.read(
          cdpUrl,
          url,
          PRODUCT_STATE,
          (state, page) => readStore(state, url, page),
          { ...deps.tab, timeoutMs: left() },
        );
        const seller = offerSeller(read, url);
        if ("other" in seller) others.push(seller.other);
        else sellers.push(seller.buy);
        title ??= read.product.title;
        image ??= read.product.image_url ?? null;
      } catch (error) {
        if (error instanceof MissingFields)
          error.fields.forEach((field) => missing.add(field));
        else missing.add(diagnosticCode(error));
        firstError ??=
          error instanceof MissingFields
            ? new ToolError("NAVER_SHOPPING_PAGE_CHANGED")
            : error;
        if (stopsReading(error)) {
          stopped = true;
          break;
        }
      }
    }
    stage = "compare";
    if (
      input.compare_url !== null &&
      sellers.length > 0 &&
      !stopped &&
      inBudget()
    ) {
      try {
        const catalog = await (deps.detail ?? productDetail)(
          env,
          input.compare_url,
          {
            read: deps.read,
            tab: { ...deps.tab, timeoutMs: left() },
            resolve: async (url) => url,
          },
        );
        if (catalog.kind === "catalog") {
          title = catalog.title;
          image = catalog.image_url ?? image;
          const taken = new Set([
            ...sellers.map((seller) => seller.url),
            ...others.map((other) => other.url),
          ]);
          for (const seller of catalog.sellers)
            if (!taken.has(seller.url) && seller.url.startsWith("https://"))
              others.push({
                store: seller.store,
                price_krw: seller.price_krw,
                url: seller.url,
              });
        }
      } catch (error) {
        // 가격비교 화면은 카드의 제목과 다른 판매처만 채운다. 읽지 못해도 다시 읽은 판매처로 카드를 만든다.
        missing.add(`compare.${diagnosticCode(error)}`);
      }
    }
    stage = "result";
    if (sellers.length === 0) {
      if (firstError instanceof ToolError) throw new ToolError(firstError.code);
      if (firstError !== null) throw firstError;
      throw new ToolError("NAVER_SHOPPING_NOT_BUYABLE");
    }
    logDiagnostic(OFFER_TOOL, "done", [...missing]);
    return {
      v: 1,
      title: title ?? input.title,
      image_url: image,
      last_purchase: input.last_purchase,
      compare_url: input.compare_url,
      sellers,
      others: others.slice(0, OTHERS_MAX),
      defaults: input.defaults,
    };
  } catch (error) {
    logDiagnostic(OFFER_TOOL, `${stage}.failed`, [], diagnosticCode(error));
    if (error instanceof ToolError && error.handoff)
      throw new ToolError(error.code);
    throw error;
  }
}
