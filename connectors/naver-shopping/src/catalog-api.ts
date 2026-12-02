/**
 * 가격비교 화면이 따로 부르는 판매처 목록 요청의 응답을 읽는다. 칸 위치는 `fields.ts` 의 `CATALOG_SELLERS_API` 가 갖고, 아직 가설이다.
 * 탭이 받아 둔 응답 본문(`Page.response`)만 읽고, 요청을 새로 보내지 않는다.
 */
import { CATALOG_SELLERS_API } from "./fields.ts";
import { STORE_MAX } from "./parse-search.ts";
import { CATALOG_HOSTS, classifyUrl, URL_MAX } from "./urls.ts";
import { list, pick, text, won, type Json } from "./values.ts";

/** 결과에 넣는 판매처 수의 상한. 비교 범위는 모델이 정하고, 이 값은 응답 하나가 결과를 부풀리지 않게 하는 상한이다. */
export const SELLERS_MAX = 40;
/** 배송 표시 글의 길이 상한. */
export const BADGE_MAX = 30;

export type Seller = {
  store: string;
  price_krw: number;
  /** 읽지 못하면 `null`. 0 이면 무료다. */
  shipping_fee_krw: number | null;
  /** 주소가 스마트스토어·브랜드스토어 상품일 때만 참이다. 그 밖의 판매처는 가격과 링크만 보인다. */
  naver_pay_buy: boolean;
  /** 화면에 보인 배송 표시(예: 오늘 도착). 없거나 읽지 못하면 `null`. */
  delivery_badge: string | null;
  url: string;
};

/** 응답 주소가 가리키는 묶음 번호. 경로에 없으면 조회 칸(`idParams`)을 본다. 판매처 요청이 아니면 `null`. */
function sellersApiId(url: URL): string | null {
  if (
    url.protocol !== "https:" ||
    !CATALOG_HOSTS.has(url.hostname.toLowerCase())
  )
    return null;
  const matched = CATALOG_SELLERS_API.path.exec(url.pathname);
  if (!matched) return null;
  if (matched[1]) return matched[1];
  for (const name of CATALOG_SELLERS_API.idParams) {
    const value = url.searchParams.get(name);
    if (value && /^[0-9]{1,20}$/.test(value)) return value;
  }
  return null;
}

/** 탭이 받아 둘 응답인가. 가격비교 화면의 판매처 목록 요청만이다. */
export function isCatalogSellersApi(url: URL) {
  return sellersApiId(url) !== null;
}

/** 그 묶음 번호의 판매처 목록 응답인가. 같은 화면이 다른 묶음(추천)을 부르는 요청은 고르지 않는다. */
export const catalogSellersApi = (id: string) => (url: URL) =>
  sellersApiId(url) === id;

/** 가격비교 주소의 `/catalog/<번호>`. 없으면 `null`. */
export function catalogNumber(url: string) {
  return /\/catalog\/([0-9]+)$/.exec(url)?.[1] ?? null;
}

/** 판매처 상품 주소. `https` 이고 길이 안일 때만이다. 네이버 상품 주소는 조회 글을 뗀 주소로 준다. */
function sellerUrl(value: Json) {
  if (typeof value !== "string" || value.length > URL_MAX) return null;
  const target = classifyUrl(value);
  if (target === null) return null;
  return target;
}

/**
 * 판매처 목록 응답을 판매처 배열로 바꾼다. 판매처 이름, 가격, 주소 가운데 하나라도 읽지 못한 항목은 지어내지 않고 뺀다.
 * 배송비와 배송 표시는 읽지 못하면 `null` 이다. 응답이 아니거나 배열을 찾지 못하면 빈 배열이다.
 */
export function parseSellers(body: Json): Seller[] {
  if (body === null || typeof body !== "object") return [];
  const rows = list(pick(body, CATALOG_SELLERS_API.list));
  const sellers: Seller[] = [];
  for (const row of rows) {
    const item = CATALOG_SELLERS_API.item;
    const store = text(pick(row, item.store), STORE_MAX);
    const price = won(pick(row, item.price));
    const target = sellerUrl(pick(row, item.url));
    if (store === null || price === null || price === 0 || target === null)
      continue;
    sellers.push({
      store,
      price_krw: price,
      shipping_fee_krw: won(pick(row, item.shippingFee)),
      naver_pay_buy: target.kind === "store",
      delivery_badge: text(pick(row, item.deliveryBadge), BADGE_MAX),
      url: target.url,
    });
    if (sellers.length >= SELLERS_MAX) break;
  }
  return sellers;
}
