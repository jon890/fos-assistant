/**
 * 주소 분류 표다. 탭을 여는 것은 `store` 와 `catalog` 뿐이라, 모델이 준 주소로 로그인된 브라우저가 아무 사이트나 열지 않는다.
 * 갈래와 까닭은 docs/features/connectors/naver-shopping/README.md 의 「주소 분류」 가 갖는다.
 */
export type UrlKind = "store" | "catalog" | "external";

export const URL_MAX = 2_048;
export const STORE_HOSTS = new Set([
  "smartstore.naver.com",
  "m.smartstore.naver.com",
  "brand.naver.com",
  "m.brand.naver.com",
]);
export const CATALOG_HOSTS = new Set([
  "search.shopping.naver.com",
  "m.search.shopping.naver.com",
]);
const STORE_PATH = /^\/[A-Za-z0-9_-]{1,100}\/products\/[0-9]{1,20}$/;
const CATALOG_PATH = /^\/catalog\/[0-9]{1,20}$/;

/** 거절이면 `null` 이다. 그 밖에는 갈래와 정리한 주소(조회 글과 조각을 뗀 상품 주소, 바깥 주소는 받은 그대로)를 돌려준다. */
export function classifyUrl(
  raw: unknown,
): { kind: UrlKind; url: string } | null {
  if (
    typeof raw !== "string" ||
    raw.length === 0 ||
    raw.length > URL_MAX ||
    /\s/.test(raw)
  )
    return null;
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    return null;
  }
  if (url.protocol !== "https:" || url.username || url.password || url.port)
    return null;
  const host = url.hostname.toLowerCase();
  const path = url.pathname.replace(/\/+$/, "");
  if (STORE_HOSTS.has(host) && STORE_PATH.test(path))
    return { kind: "store", url: `https://${host}${path}` };
  if (CATALOG_HOSTS.has(host) && CATALOG_PATH.test(path))
    return { kind: "catalog", url: `https://${host}${path}` };
  return { kind: "external", url: url.href };
}

/** 네이버 짧은 주소(2026-11-29 실측: 307 과 `Location` 으로 스토어 상품 주소를 준다). */
const SHORT_HOST = "naver.me";
const SHORT_PATH = /^\/[A-Za-z0-9]{1,32}$/;
const SHORT_TIMEOUT_MS = 5_000;

export type ShortResolver = (raw: unknown) => Promise<unknown>;

/**
 * `naver.me` 짧은 주소면 브라우저 없이 redirect 를 따르지 않는 요청 한 번으로 `Location` 만 읽어 돌려준다.
 * 로그인된 브라우저가 짧은 주소의 목적지를 확인 없이 열지 않게 하려는 것이다. 돌려준 주소도 `classifyUrl` 을 다시 지나므로
 * 스토어나 가격비교 상품이 아니면 탭을 열지 않는다. 짧은 주소가 아니거나 풀지 못하면 받은 그대로 돌려준다(바깥 링크로 끝난다).
 * 요청에는 쿠키나 인증 머리를 넣지 않고, 본문은 읽지 않는다.
 */
export async function resolveShortUrl(
  raw: unknown,
  fetchImpl: typeof fetch = fetch,
): Promise<unknown> {
  if (typeof raw !== "string" || raw.length > URL_MAX || /\s/.test(raw))
    return raw;
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    return raw;
  }
  if (
    url.protocol !== "https:" ||
    url.username ||
    url.password ||
    url.port ||
    url.hostname.toLowerCase() !== SHORT_HOST ||
    !SHORT_PATH.test(url.pathname)
  )
    return raw;
  try {
    const response = await fetchImpl(`https://${SHORT_HOST}${url.pathname}`, {
      method: "GET",
      redirect: "manual",
      signal: AbortSignal.timeout(SHORT_TIMEOUT_MS),
    });
    await response.body?.cancel();
    const location = response.headers.get("location");
    if (response.status < 300 || response.status >= 400 || !location)
      return raw;
    const resolved = new URL(location, url).href;
    return resolved.length > URL_MAX ? raw : resolved;
  } catch {
    return raw;
  }
}

export const SEARCH_SORTS = ["LOW_PRICE", "HIGH_PRICE", "REVIEW"] as const;
export type SearchSort = (typeof SEARCH_SORTS)[number];

/** 검색 주소. 검색어와 선택한 정렬로 첫 페이지만 연다. */
export function searchUrl(query: string, sort?: SearchSort) {
  const url = `https://search.shopping.naver.com/ns/search?query=${encodeURIComponent(query)}`;
  return sort === undefined ? url : `${url}&sort=${sort}`;
}

/** 네이버페이 결제 내역(2026-11-16 실측). 주문 확인이 여는 유일한 주소이고 모델이나 인자가 정하지 못한다. 첫 페이지만 연다. */
export const ORDER_HISTORY_URL = "https://pay.naver.com/pc/history";

/**
 * 구매 내역 도구가 여는 주소. 검색어가 있으면 결제 내역 화면의 검색 주소 첫 페이지(2026-12-01 실측: 새로 열면 검색 결과가
 * 상태 JSON 에 담긴다), 없으면 `ORDER_HISTORY_URL` 이다. 검색어는 부르는 쪽이 검사한 것만 받는다.
 */
export function purchaseHistoryUrl(query: string | null) {
  return query === null
    ? ORDER_HISTORY_URL
    : `${ORDER_HISTORY_URL}?keyword=${encodeURIComponent(query)}&page=1`;
}

/** 상품 주소에서 상품 번호를 꺼낸다. 「주소 분류」 의 `store` 갈래가 아니면 `null` 이다. */
export function storeProductNo(raw: unknown): string | null {
  const target = classifyUrl(raw);
  if (target?.kind !== "store") return null;
  return /\/products\/([0-9]{1,20})$/.exec(target.url)?.[1] ?? null;
}
