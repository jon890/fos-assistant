import {
  catalogNumber,
  catalogSellersApi,
  parseSellers,
  type Seller,
} from "./catalog-api.ts";
import { logDiagnostic, ToolError } from "./errors.ts";
import { CATALOG_STATE, PRODUCT_STATE, SEARCH_STATE } from "./expressions.ts";
import { MissingFields, parseCatalog, selectCatalog } from "./parse-product.ts";
import { readBenefits, readStore } from "./product-read.ts";
import type { Benefits } from "./store-api.ts";
import { parseSearch, searchLooksChanged } from "./parse-search.ts";
import { browserUrl, type Env } from "./session.ts";
import {
  readInTab,
  viewportDetails,
  type Page,
  type TabOptions,
} from "./tab.ts";
import {
  classifyUrl,
  resolveShortUrl,
  searchUrl,
  type SearchSort,
  type ShortResolver,
} from "./urls.ts";
import { parseJson } from "./values.ts";

export const QUERY_MAX = 100;

export type ToolDeps = {
  read: typeof readInTab;
  tab?: TabOptions;
  /** 짧은 주소 풀기. 테스트가 바꿔 끼운다. */
  resolve?: ShortResolver;
};
const DEFAULT_DEPS: ToolDeps = { read: readInTab };

/** 검색어는 한 줄의 1자에서 100자다. 제어 문자를 받지 않는다. */
export function checkQuery(query: string) {
  const trimmed = query.trim();
  if (
    !trimmed ||
    [...trimmed].length > QUERY_MAX ||
    /[\u0000-\u001f\u007f]/.test(trimmed)
  )
    throw new ToolError("NAVER_SHOPPING_INVALID_INPUT");
  return trimmed;
}

/** 검색어 하나로 첫 페이지 한 번만 읽는다. 다음 페이지와 내리기는 하지 않는다. */
export async function searchProducts(
  env: Env,
  query: string,
  deps: ToolDeps = DEFAULT_DEPS,
  sort?: SearchSort,
) {
  const cdpUrl = browserUrl(env);
  const checked = checkQuery(query);
  // 읽기는 탭 안에서 한다. 상품 목록을 읽지 못하면 일반 화면으로 확인하도록 안내한다.
  const products = await deps.read(
    cdpUrl,
    searchUrl(checked, sort),
    SEARCH_STATE,
    async (raw, page) => {
      const state = parseJson(raw);
      const found = parseSearch(state);
      if (found === null || searchLooksChanged(state, found)) {
        logDiagnostic(
          "search_products",
          "parse",
          found === null ? ["products"] : ["item"],
        );
        throw new ToolError(
          "NAVER_SHOPPING_SEARCH_READ_FAILED",
          null,
          null,
          page ? await viewportDetails(page) : undefined,
        );
      }
      return found;
    },
    deps.tab,
  );
  return { query: checked, count: products.length, products };
}

/**
 * 상품 상세에 적립 묶음과 실제 구매 체감가를 더한다(사용자 결정 2026-12-01).
 * 체감가는 「즉시할인 판매가 − 꼭 받는 적립」 이다. 옵션 추가금, 배송비, 쿠폰은 넣지 않는다. 적립이나 가격을 모르면 `null` 이다.
 */
export function withBenefits<T extends { price_krw: number | null }>(
  product: T,
  benefits: Benefits | null,
) {
  const effective =
    benefits !== null && product.price_krw !== null
      ? Math.max(0, product.price_krw - benefits.sure_points_krw)
      : null;
  return { ...product, benefits, effective_price_krw: effective };
}

/**
 * 가격비교 화면이 받은 판매처 목록 응답을 기다려 읽는다. 받지 못했거나 읽지 못하면 빈 목록이다. 요청을 새로 보내지 않는다.
 */
async function readSellers(url: string, page: Page): Promise<Seller[]> {
  const id = catalogNumber(url);
  if (id === null) return [];
  return parseSellers(
    parseJson(await page.response(catalogSellersApi(id), page.apiWaitMs)),
  );
}

/**
 * 주소 분류 표가 `store` 나 `catalog` 로 본 주소만 탭을 연다. `external` 은 탭 없이 링크만 돌려주고, 거절은 입력 오류다.
 * `naver.me` 짧은 주소는 먼저 풀어(`resolveShortUrl`) 그 목적지로 분류한다.
 */
export async function productDetail(
  env: Env,
  rawUrl: string,
  deps: ToolDeps = DEFAULT_DEPS,
) {
  const target = classifyUrl(await (deps.resolve ?? resolveShortUrl)(rawUrl));
  if (target === null) throw new ToolError("NAVER_SHOPPING_INVALID_INPUT");
  if (target.kind === "external")
    return { kind: "external" as const, url: target.url, buyable: false };
  const cdpUrl = browserUrl(env);
  const tool = "get_product_detail";
  const read = async (raw: unknown, page?: Page) => {
    try {
      if (target.kind === "catalog") {
        const state = parseJson(raw);
        if (state === undefined || state === null)
          throw new MissingFields(["catalog"]);
        const selected = selectCatalog(state, target.url);
        const sellers = page ? await readSellers(target.url, page) : [];
        const catalog = parseCatalog(selected, target.url, sellers);
        if (page && catalog.offers_unknown)
          logDiagnostic(tool, "parse.sellers", [
            sellers.length === 0
              ? "sellers_not_loaded"
              : "sellers_below_lowest",
          ]);
        return catalog;
      }
      const store = await readStore(raw, target.url, page, tool);
      // 옵션을 모르는 결과도 정상 결과로 돌려준다. 까닭은 진단 줄로만 남긴다.
      if (store.unknownReasons)
        logDiagnostic(tool, "parse.options", store.unknownReasons);
      const benefits = page ? await readBenefits(target.url, page) : null;
      if (page && benefits === null)
        logDiagnostic(tool, "parse.benefits", ["benefits_not_loaded"]);
      return withBenefits(store.product, benefits);
    } catch (error) {
      if (!(error instanceof MissingFields)) throw error;
      logDiagnostic(tool, `parse.${target.kind}`, error.fields);
      throw new ToolError(
        "NAVER_SHOPPING_PRODUCT_READ_FAILED",
        null,
        null,
        page ? await viewportDetails(page) : undefined,
      );
    }
  };
  // 읽기는 탭 안에서 한다. 칸을 읽지 못하면 화면 확인을 안내한다.
  return deps.read(
    cdpUrl,
    target.url,
    target.kind === "store" ? PRODUCT_STATE : CATALOG_STATE,
    read,
    deps.tab,
  );
}
