import { diagnosticCode, logDiagnostic, ToolError } from "./errors.ts";
import type { OptionGroup } from "./parse-product.ts";
import type { Env } from "./session.ts";
import { readInTab } from "./tab.ts";
import { productDetail, type ToolDeps } from "./tools.ts";
import { classifyUrl, URL_MAX } from "./urls.ts";

/** 상품 고르기 카드를 띄우는 도구의 이름. `assistant.json` 의 `execution_guard.offer_tool` 과 같다. */
export const OFFER_TOOL = "prepare_offer";
/** 카드 하나의 바로 사는 판매처 수. 화면 한 장에 단추가 넘치지 않게 하는 카드의 모양 한도다(purchase-flow 설계 DECISION9). */
export const OFFER_SELLERS_MAX = 8;
/** 가격과 링크만 보이는 판매처 수의 상한. 결과 크기를 묶는다. */
export const OFFER_OTHERS_MAX = 40;
/** 카드에 넣는 옵션 묶음과 값의 상한. 넘으면 그 판매처는 옵션을 모르는 판매처로 보이고 단추가 없다. */
export const OFFER_GROUPS_MAX = 3;
export const OFFER_VALUES_MAX = 50;
/**
 * 판매처를 읽는 시간 예산. 대시보드 준비 경로(20초), Control Plane(22초), fos-ctx 판정 대기(25초) 안에 들도록 이 시간이 지나면
 * 남은 판매처를 읽지 않고 읽은 곳까지만 카드에 넣는다. 읽는 중인 화면도 남은 예산까지만 기다린다.
 * 바로 사는 판매처를 하나도 읽지 못했으면 `OFFER_READ_LIMIT_MS` 까지 계속 읽는다.
 */
export const OFFER_READ_BUDGET_MS = 14_000;
/** 판매처를 하나도 읽지 못했을 때 읽기를 멈추는 한도. 대시보드의 20초 안에 답을 내도록 남긴다. */
export const OFFER_READ_LIMIT_MS = 18_000;
const TITLE_MAX = 100;
const PAID_AT_MAX = 40;
const QUANTITY_MAX = 99;
const AMOUNT_BOUND = 1_000_000_000;

export type OfferInput = {
  v: 1;
  title: string;
  sellers: string[];
  compare_url?: string;
  last_purchase?: { amount_krw: number; paid_at: string };
  defaults?: { options: string[]; quantity: number };
};

/** 바로 사는 판매처 한 곳. 금액은 모두 이 도구가 상품 화면을 다시 읽은 값이다. */
type OfferSeller = {
  store: string;
  url: string;
  price_krw: number;
  options: OptionGroup[];
  options_unknown: boolean;
  shipping: { fee_krw: number | null; free_over_krw: number | null };
  regional_extra: boolean;
};

type OtherSeller = { store: string; price_krw: number; url: string };

const oneLine = (value: unknown, max: number) =>
  typeof value === "string" &&
  value.trim().length > 0 &&
  [...value].length <= max &&
  !/[\u0000-\u001f\u007f-\u009f]/.test(value);

const amount = (value: unknown) =>
  Number.isSafeInteger(value) &&
  (value as number) >= 0 &&
  (value as number) < AMOUNT_BOUND;

/** 가격비교 주소와 다른 쇼핑몰 주소는 판매처 자리에 오지 않는다. 네이버 짧은 주소는 읽을 때 풀어 다시 본다. */
function notSellerUrl(target: ReturnType<typeof classifyUrl>) {
  return (
    target?.kind === "catalog" ||
    (target?.kind === "external" && !target.url.startsWith("https://naver.me/"))
  );
}

/** 모델이 준 입력을 검사한다. 지난 구매와 미리 고른 값은 화면에 보이기만 하고 금액 계산에 쓰지 않는다. */
export function checkOfferInput(input: OfferInput) {
  const sellers = Array.isArray(input.sellers) ? input.sellers : [];
  const lastPurchase = input.last_purchase;
  const defaults = input.defaults;
  if (
    input.v !== 1 ||
    !oneLine(input.title, TITLE_MAX) ||
    sellers.length < 1 ||
    sellers.length > OFFER_SELLERS_MAX ||
    sellers.some(
      (url) =>
        typeof url !== "string" ||
        url.length > URL_MAX ||
        notSellerUrl(classifyUrl(url)),
    ) ||
    (input.compare_url !== undefined &&
      (typeof input.compare_url !== "string" ||
        classifyUrl(input.compare_url)?.kind !== "catalog")) ||
    (lastPurchase !== undefined &&
      (!amount(lastPurchase.amount_krw) ||
        !oneLine(lastPurchase.paid_at, PAID_AT_MAX))) ||
    (defaults !== undefined &&
      (!Array.isArray(defaults.options) ||
        defaults.options.length > OFFER_GROUPS_MAX ||
        defaults.options.some((option) => !oneLine(option, 100)) ||
        !Number.isSafeInteger(defaults.quantity) ||
        defaults.quantity < 1 ||
        defaults.quantity > QUANTITY_MAX))
  )
    throw new ToolError("NAVER_SHOPPING_INVALID_INPUT");
  return input;
}

/** 옵션 묶음이 카드의 상한 안이면 그대로, 넘으면 `null`(옵션을 모름)이다. */
function cardOptions(groups: OptionGroup[]) {
  if (
    groups.length > OFFER_GROUPS_MAX ||
    groups.some((group) => group.values.length > OFFER_VALUES_MAX)
  )
    return null;
  return groups.map((group) => ({
    name: group.name,
    values: group.values.map((value) => ({
      label: value.label,
      extra_krw: value.extra_krw,
      sold_out: value.sold_out,
    })),
  }));
}

/**
 * 상품 고르기 카드의 원문. 판매처 주소마다 상품 화면을 다시 읽어 가격, 옵션, 배송비를 담고, 가격비교 주소가 있으면 그 화면의
 * 판매처를 가격과 링크로만 담는다. 결과는 모델이 아니라 대시보드의 준비 경로가 받고 Control Plane 이 카드 줄로 남긴다
 * (purchase-flow 설계 「PR3 상품 고르기 카드」). 사람이 해야 하는 화면은 그 탭을 남긴 채 넘기기 칸 없는 오류로 끝낸다.
 */
export async function prepareOffer(
  env: Env,
  request: OfferInput,
  deps?: ToolDeps,
  budgetMs = OFFER_READ_BUDGET_MS,
  limitMs = OFFER_READ_LIMIT_MS,
) {
  const started = Date.now();
  const late = () => Date.now() - started > budgetMs;
  /**
   * 화면 하나를 남은 시간까지만 읽는다. 시간이 다 되면 `null` 이다. 읽은 판매처가 없으면 한도까지 기다리고, 그래도 못 읽으면
   * 일시 장애로 끝낸다.
   */
  const readWithin = async (url: string, until: number) => {
    const left = until - (Date.now() - started);
    if (left <= 0) return null;
    const base = deps ?? { read: readInTab };
    try {
      return await productDetail(env, url, {
        ...base,
        tab: { ...base.tab, timeoutMs: left },
      });
    } catch (error) {
      if (
        error instanceof ToolError &&
        error.code === "NAVER_SHOPPING_UNAVAILABLE" &&
        Date.now() - started >= until
      )
        return null;
      throw error;
    }
  };
  try {
    const input = checkOfferInput(request);
    const sellers: OfferSeller[] = [];
    const others: OtherSeller[] = [];
    const seen = new Set<string>();
    let title: string | null = null;
    let image: string | null = null;
    for (const raw of input.sellers) {
      if (sellers.length > 0 && late()) break;
      const read = await readWithin(
        raw,
        sellers.length > 0 ? budgetMs : limitMs,
      );
      if (read === null) {
        if (sellers.length > 0) break;
        throw new ToolError("NAVER_SHOPPING_UNAVAILABLE");
      }
      if (read.kind !== "store")
        throw new ToolError("NAVER_SHOPPING_INVALID_INPUT");
      if (seen.has(read.url)) continue;
      seen.add(read.url);
      image ??= read.image_url ?? null;
      if (read.store === null || read.price_krw === null) continue;
      if (!read.naver_pay_buy) {
        others.push({
          store: read.store,
          price_krw: read.price_krw,
          url: read.url,
        });
        continue;
      }
      title ??= read.title;
      const options =
        read.options_unknown || read.options_truncated
          ? null
          : cardOptions(read.options);
      sellers.push({
        store: read.store,
        url: read.url,
        price_krw: read.price_krw,
        options: options ?? [],
        options_unknown: options === null,
        shipping: {
          fee_krw: read.shipping.fee_krw,
          free_over_krw: read.shipping.free_over_krw,
        },
        regional_extra: read.shipping.regional_extra,
      });
    }
    if (sellers.length === 0) throw new ToolError("NAVER_SHOPPING_NOT_BUYABLE");
    let compareUrl: string | null = null;
    if (input.compare_url !== undefined && !late()) {
      const catalog = await readWithin(input.compare_url, budgetMs);
      if (catalog?.kind === "catalog") {
        compareUrl = catalog.url;
        image ??= catalog.image_url ?? null;
        for (const seller of catalog.sellers) {
          if (seen.has(seller.url) || others.length >= OFFER_OTHERS_MAX)
            continue;
          seen.add(seller.url);
          others.push({
            store: seller.store,
            price_krw: seller.price_krw,
            url: seller.url,
          });
        }
      }
    }
    logDiagnostic(OFFER_TOOL, "done");
    return {
      v: 1,
      title: title ?? input.title,
      image_url: image,
      last_purchase: input.last_purchase ?? null,
      compare_url: compareUrl,
      sellers,
      others: others.slice(0, OFFER_OTHERS_MAX),
      defaults: input.defaults ?? null,
    };
  } catch (error) {
    logDiagnostic(OFFER_TOOL, "failed", [], diagnosticCode(error));
    if (error instanceof ToolError && error.handoff)
      throw new ToolError(error.code);
    throw error;
  }
}
