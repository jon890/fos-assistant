/**
 * 탭에서 `Runtime.evaluate` 로 부르는 식은 이 파일의 상수뿐이다. 모델이나 인자가 식을 정하지 못한다.
 * 식은 모델이 판단할 재료(상태 JSON 의 칸, 화면 분류 신호)와 안전 경계(주문서 금액과 주문 상품 줄)를 읽는다.
 * 누르기는 읽기 도구가 옵션 드롭다운을 여는 `OPEN_OPTION_LISTS` 하나다(화면의 옵션을 읽는 `PRODUCT_SCREEN_OPTIONS` 는 누르지 않는다).
 * 「구매하기」 부터 주문서까지 가는 누르기는 사이트마다 다른 화면 조작이라 두지 않고 비서가 화면 도구로 한다. 채우기만 쓰는 식은 `FILL_EXPRESSIONS` 로 따로 묶는다.
 * 이동, 내리기 식과 결제 단추를 누르는 식은 두지 않는다. 테스트가 탭에 보낸 식이 모두 이 집합 안인지 본다.
 */
import { CAPTCHA_SELECTOR, PASSWORD_SELECTOR } from "./classify.ts";
import {
  ORDER_HISTORY,
  ORDER_RAW_MAX,
  PURCHASE_HISTORY,
  ORDER_SHEET,
  BUY_AREA,
  PRODUCT_OPTION_BUTTON,
  PRODUCT_STATE_PATH,
  BUY_LABEL,
  SCREEN_OPTIONS,
} from "./fields.ts";
import { STORE_HOSTS } from "./urls.ts";

/** 경로를 따라 내려가는 식 조각. 경로는 이 저장소의 상수라 글자를 그대로 싣는다. */
function walk(root: string, path: string[]) {
  return path.reduce(
    (expression, key) => `${expression}?.[${JSON.stringify(key)}]`,
    root,
  );
}

export const READY_STATE = "document.readyState";

/**
 * 그려진 요소만 센다. 크기 0(`script`, `style`, `display:none` 포함)과 `visibility:hidden` 은 보이지 않는다.
 * 보안 확인이 아닌 정상 화면에도 숨은 captcha 스크립트나 틀이 있어 요소의 존재만으로는 오판한다.
 */
const VISIBLE = `(e) => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0 && getComputedStyle(e).visibility !== "hidden"; }`;

/**
 * 화면 분류의 재료. 주소와 보이는 비밀번호 칸, 보이는 캡차 요소의 있고 없음만 준다. 화면 글은 돌려주지 않는다.
 * 사이트의 로그인 주소 규칙을 두지 않고 구조 신호로 본다(`classify.ts`).
 */
export const PAGE_PROBE = `(() => { const visible = ${VISIBLE}; const seen = (selector) => [...document.querySelectorAll(selector)].some(visible); return { href: location.href, login_form: seen(${JSON.stringify(PASSWORD_SELECTOR)}), captcha: seen(${JSON.stringify(CAPTCHA_SELECTOR)}) }; })()`;

/**
 * App Router 화면(검색, 가격비교)의 조각에서 객체를 꺼내는 식을 만든다(2026-11-13 실측). `__NEXT_DATA__` 는 없고 데이터는
 * `self.__next_f.push([1,"<조각>"])` 로 시작하는 스크립트들의 둘째 값(문자열)에 흩어져 있다. `window.__next_f` 는
 * hydration 뒤 일부만 남아 쓰지 않는다. 조각을 이어야 객체가 완성되는 경우가 있어 이은 글 하나를 훑는다.
 * 이은 글은 줄마다 JSON 한 값이라 줄이 바뀌면 문자열과 괄호 상태를 버린다. 텍스트 행(`<id>:T<16진 길이>,<글>`)은 줄바꿈 없이
 * 길이(UTF-8 바이트)로 끝나므로, 행 첫머리에서 그 머리를 알아보면 그 길이만큼 통째로 건너뛴다(글 안의 짝 없는 따옴표와 괄호가 뒤 행을 망가뜨리지 못하게).
 * `keys` 를 모두 직접 가진 가장 안쪽 객체를 찾아 `pick` 이 고른 칸만 담아 `found` 에 모은다. `limit` 개를 모으면 멈춘다.
 * 조각 스크립트가 하나도 없으면 `null` 을 돌려준다. 읽기만 하고 화면을 바꾸지 않는다. `keys` 와 `limit`, `pick` 은 이 저장소의 상수다.
 */
function fragmentScan(keys: string[], limit: number, pick: string) {
  return `(() => { try {
  const PREFIX = "self.__next_f.push(";
  let text = "";
  for (const script of document.scripts) {
    const source = (script.textContent ?? "").trimStart();
    if (!source.startsWith(PREFIX)) continue;
    const end = source.lastIndexOf(")");
    if (end < PREFIX.length) continue;
    try {
      const chunk = JSON.parse(source.slice(PREFIX.length, end));
      if (Array.isArray(chunk) && chunk[0] === 1 && typeof chunk[1] === "string") text += chunk[1];
    } catch {}
  }
  if (!text) return null;
  const KEYS = ${JSON.stringify(keys)};
  const found = [];
  const TEXT_ROW = /[0-9a-f]+:T([0-9a-f]+),/y;
  let stack = [];
  let rowStart = true;
  for (let i = 0; i < text.length && found.length < ${limit}; i++) {
    if (rowStart) {
      rowStart = false;
      TEXT_ROW.lastIndex = i;
      const head = TEXT_ROW.exec(text);
      if (head) {
        let bytes = parseInt(head[1], 16);
        let k = i + head[0].length;
        while (bytes > 0 && k < text.length) {
          const cp = text.codePointAt(k);
          bytes -= cp < 0x80 ? 1 : cp < 0x800 ? 2 : cp < 0x10000 ? 3 : 4;
          k += cp > 0xffff ? 2 : 1;
        }
        stack = [];
        rowStart = true;
        i = k - 1;
        continue;
      }
    }
    const c = text[i];
    if (c === "\\n") { stack = []; rowStart = true; continue; }
    if (c === '"') {
      let j = i + 1;
      while (j < text.length && text[j] !== '"' && text[j] !== "\\n") j += text[j] === "\\\\" ? 2 : 1;
      if (stack.length) {
        for (const key of KEYS) {
          if (text.startsWith(key + '"', i + 1) && text[i + key.length + 2] === ":") stack[stack.length - 1].seen.add(key);
        }
      }
      i = text[j] === "\\n" ? j - 1 : j;
    } else if (c === "{") {
      stack.push({ start: i, seen: new Set() });
    } else if (c === "}") {
      const frame = stack.pop();
      if (!frame || frame.seen.size < KEYS.length) continue;
      try {
        const o = JSON.parse(text.slice(frame.start, i + 1));
        ${pick}
      } catch {}
    }
  }
  return found;
} catch { return null; } })()`;
}

/** 고정 식이 한 번에 돌려주는 상품 객체의 상한. 한 화면은 48개였다. 한 번 더 걸러 40개로 자르는 것은 `parse-search.ts` 다. */
export const SEARCH_RAW_MAX = 200;

/**
 * 검색 화면의 상품을 꺼낸다(2026-11-13 실측). `"productName"` 칸을 직접 가진 가장 안쪽 객체를 상품으로 보고 필요한 칸만 담아
 * JSON 글로 준다. 조각 스크립트가 하나도 없으면 `null`, 있는데 상품이 없으면 `[]` 다.
 */
export const SEARCH_STATE = `(() => { const r = ${fragmentScan(
  ["productName"],
  SEARCH_RAW_MAX,
  `if (typeof o.productName !== "string") continue;
        const url = o.productUrl;
        found.push({
          productName: o.productName,
          salePrice: o.salePrice,
          discountedSalePrice: o.discountedSalePrice,
          mallName: o.mallName,
          productUrl: url && typeof url === "object" ? { pcUrl: url.pcUrl } : undefined,
          nvMid: o.nvMid,
          adId: o.adId,
          cardType: o.cardType,
        });`,
)}; return r === null ? null : JSON.stringify(r); })()`;

/**
 * 가격비교 화면의 묶음 정보를 꺼낸다(2026-11-13 실측, 판매처 목록 제외). `"nCatalogId"` 와 `"lowestPrice"` 를 함께 직접 가진
 * 가장 안쪽 객체들에서 필요한 칸만 담아 JSON 배열 글로 준다. 같은 조각의 광고·추천 상품 객체는 이 두 칸이 없어 걸리지 않는다.
 * 비교·추천 묶음이 앞서 실릴 수 있고 고정 식은 연 주소를 모르므로, 연 주소의 번호와 같은 묶음을 고르는 일은 `parse-product.ts` 가 한다.
 * 조각 스크립트가 없으면 `null`, 있는데 묶음 객체가 없으면 `[]` 다.
 */
export const CATALOG_RAW_MAX = 20;

export const CATALOG_STATE = `(() => { const r = ${fragmentScan(
  ["nCatalogId", "lowestPrice"],
  CATALOG_RAW_MAX,
  `found.push({
          nCatalogId: o.nCatalogId,
          productName: o.productName,
          lowestPrice: o.lowestPrice,
          deliveryFee: o.deliveryFee,
          lowestPriceWithFee: o.lowestPriceWithFee,
          differentialDeliveryFeeContent: o.differentialDeliveryFeeContent,
          categoryId: o.categoryId,
          imageUrl: o.imageUrl,
          productImageUrl: o.productImageUrl,
        });`,
)}; return r === null ? null : JSON.stringify(r); })()`;

/** 상품을 찾지 못했을 때 진단 재료로 주는 상태 최상위 칸 이름과 상품 후보 칸 이름의 최대 수. */
export const PRODUCT_STATE_KEYS_MAX = 40;
export const PRODUCT_STATE_CANDIDATES_MAX = 10;

/**
 * 상품 화면은 상태가 있는지(`present`)와 상품 칸(`value`)을 함께 준다. 상태는 있는데 상품이 없으면 없는 상품이다.
 * 상품이 없을 때만 진단 재료로 상태 최상위 칸 이름(`keys`)과, 바로 아래나 한 단계 아래 객체에 `salePrice` 칸을 가진 칸의 이름(`candidates`)을 함께 준다.
 * 칸 이름만 주고 값은 주지 않는다. 상품 칸이 다른 이름으로 옮겨 갔을 때 운영 진단 줄에서 그 이름을 보려는 것이다.
 */
export const PRODUCT_STATE = `(() => { try { const s = window.__PRELOADED_STATE__; if (!s || typeof s !== "object") return null; const v = ${walk("s", PRODUCT_STATE_PATH)}; if (v !== undefined && v !== null) return JSON.stringify({ present: true, value: v }); const isObj = (o) => o !== null && typeof o === "object" && !Array.isArray(o); const has = (o) => isObj(o) && Object.prototype.hasOwnProperty.call(o, "salePrice"); const candidates = []; for (const k of Object.keys(s)) { if (candidates.length >= ${PRODUCT_STATE_CANDIDATES_MAX}) break; const o = s[k]; if (has(o)) { candidates.push(k); continue; } if (!isObj(o)) continue; for (const c of Object.keys(o)) { if (candidates.length >= ${PRODUCT_STATE_CANDIDATES_MAX}) break; if (has(o[c])) candidates.push(k + "." + c); } } return JSON.stringify({ present: true, value: null, keys: Object.keys(s).slice(0, ${PRODUCT_STATE_KEYS_MAX}), candidates }); } catch { return null; } })()`;

/**
 * 결제 내역 화면의 결제 목록에서 항목마다 칸 표 `item` 의 칸만 골라 JSON 배열 글로 주는 식을 만든다(2026-11-16, 2026-12-01 실측).
 * `amounts` 는 후보마다 값을 배열로, 나머지는 후보 가운데 처음 있는 값을 준다. 칸 표에 없는 칸은 꺼내지 않는다.
 * `__NEXT_DATA__` 가 없거나 `PAYMENT_LIST` 줄이 없거나 `pages` 가 배열이 아니면 `null` 이다. 읽기만 하고 화면을 바꾸지 않는다.
 */
function historyState(item: Record<string, string[][]>) {
  return `(() => { try {
  const node = document.getElementById("__NEXT_DATA__");
  if (!node) return null;
  const data = JSON.parse(node.textContent ?? "");
  const at = (value, path) => path.reduce((o, k) => (o && typeof o === "object" ? o[k] : undefined), value);
  const queries = at(data, ${JSON.stringify(ORDER_HISTORY.queriesPath)});
  if (!Array.isArray(queries)) return null;
  const query = queries.find((q) => Array.isArray(q?.queryKey) && q.queryKey[0] === ${JSON.stringify(ORDER_HISTORY.queryName)});
  const pages = query ? at(query, ${JSON.stringify(ORDER_HISTORY.pagesPath)}) : undefined;
  if (!Array.isArray(pages)) return null;
  const FIELDS = ${JSON.stringify(item)};
  const first = (item, paths) => { for (const p of paths) { const v = at(item, p); if (v !== undefined && v !== null && v !== "") return v; } return null; };
  const found = [];
  for (const page of pages) {
    for (const item of Array.isArray(page?.items) ? page.items : []) {
      if (found.length >= ${ORDER_RAW_MAX}) break;
      const picked = {};
      for (const [key, paths] of Object.entries(FIELDS)) picked[key] = key === "amounts" ? paths.map((p) => at(item, p) ?? null) : first(item, paths);
      found.push(picked);
    }
  }
  return JSON.stringify(found);
} catch { return null; } })()`;
}

/** 주문 확인의 식. 이름, 주소, 상품명, 판매처 같은 칸은 꺼내지 않는다. */
export const ORDER_HISTORY_STATE = historyState(ORDER_HISTORY.item);

/** 구매 내역 도구의 식. 상품명과 판매처까지 꺼내고 주문번호, 결제 수단, 받는 사람, 주소는 꺼내지 않는다. */
export const PURCHASE_HISTORY_STATE = historyState(PURCHASE_HISTORY.item);

/**
 * 상품 화면에 그려진 옵션 드롭다운을 누르지 않고 읽는다(`SCREEN_OPTIONS`, 2026-11-29 실측). 필수 옵션과 추가 옵션을 따로
 * `[{name, values}]` 로 모아 JSON 글로 준다. 드롭다운 단추에서 위로 올라가 처음 값이 든 조상을 그 묶음으로 보고, 그 조상에 같은
 * 갈래의 단추가 둘 이상이면 어느 값이 어느 단추의 것인지 모르므로 그 갈래를 `null` 로 둔다. 값 목록이 없는 단추는 빈 값이다.
 * 이름과 값이 같은 묶음(두 벌 그린 것)은 한 번만 넣는다. 스마트스토어·브랜드스토어 주소가 아니면 `null` 이다.
 */
export const PRODUCT_SCREEN_OPTIONS = `(() => { try { if (!${JSON.stringify([...STORE_HOSTS])}.includes(location.hostname.toLowerCase())) return null; const norm = (e) => (e?.textContent ?? "").replace(/\\s+/g, " ").trim(); const read = (area) => { const button = ${JSON.stringify(SCREEN_OPTIONS.button)} + '[data-shp-area-id="' + area + '"]'; const option = ${JSON.stringify(SCREEN_OPTIONS.option)} + '[data-shp-area-id="' + area + '"]'; const groups = []; const seen = new Set(); for (const b of document.querySelectorAll(button)) { let box = b.parentElement; while (box && box !== document.body && box.querySelector(option) === null) box = box.parentElement; let values = []; if (box && box !== document.body) { if (box.querySelectorAll(button).length !== 1) return null; values = [...box.querySelectorAll(option)].map(norm).filter(Boolean); } const group = { name: norm(b), values }; const key = JSON.stringify(group); if (seen.has(key)) continue; seen.add(key); groups.push(group); } return groups; }; return JSON.stringify({ required: read(${JSON.stringify(SCREEN_OPTIONS.requiredArea)}), supplements: read(${JSON.stringify(SCREEN_OPTIONS.supplementArea)}) }); } catch { return null; } })()`;

/** 누르는 식의 머리. 지금 주소가 스마트스토어·브랜드스토어가 아니면 누르지 않는다. 주문서 화면에서는 아무것도 누르지 않는다. */
const ON_STORE = `if (!${JSON.stringify([...STORE_HOSTS])}.includes(location.hostname.toLowerCase())) return false;`;

/** 보이는 단추 가운데 글(빈칸을 하나로 줄인 것)이 `label` 과 정확히 같은 첫 단추. */
const BUTTON_BY_LABEL = `(label) => [...document.querySelectorAll("button, a[role=button]")].find((e) => visible(e) && (e.textContent ?? "").replace(/\\s+/g, " ").trim() === label) ?? null`;

const HELPERS = `const visible = ${VISIBLE}; const byLabel = ${BUTTON_BY_LABEL};`;

/**
 * 상품 화면의 옵션 드롭다운 단추 하나만 누른다(사용자 결정 2026-11-13). 값을 고르거나 구매하기·장바구니를 누르지 않는다.
 * 고르는 범위는 `PRODUCT_OPTION_BUTTON` 의 설명이 갖는다(보이는 단추가 하나면 그것, 아니면 「구매하기」 의 가장 가까운 조상 안에 단추가 하나일 때만 그것).
 * 넓은 모양의 필수 옵션 드롭다운(`BUY_AREA.optionButton`, 2026-12-01 실측)이 보이면 그 첫 것을 누른다. 두 벌이 같은 묶음이다.
 * 읽기 도구(`get_product_detail`, `prepare_checkout`)가 부르는 유일한 누르기다. 누르면 참이다.
 */
export const OPEN_OPTION_LISTS = `(() => { try { ${ON_STORE} ${HELPERS} const area = [...document.querySelectorAll(${JSON.stringify(BUY_AREA.optionButton)})].filter(visible); if (area.length > 0) { area[0].click(); return true; } const selector = ${JSON.stringify(PRODUCT_OPTION_BUTTON)}; const all = [...document.querySelectorAll(selector)].filter(visible); let b = all.length === 1 ? all[0] : null; if (!b && all.length > 1) { const buy = byLabel(${JSON.stringify(BUY_LABEL)}); for (let a = buy?.parentElement; a && a !== document.body; a = a.parentElement) { const inside = [...a.querySelectorAll(selector)].filter(visible); if (inside.length === 0) continue; if (inside.length === 1) b = inside[0]; break; } } if (!b) return false; b.click(); return true; } catch { return false; } })()`;

/**
 * 상품 읽기가 구매 상자를 그렸는지 본다. 누르지 않는다. 글이 아니라 구매 단추의 `data-shp-area-id`(`BUY_AREA`)로 찾고,
 * 없으면 「구매하기」 글로 찾는다. 좁은 모양의 단추 글은 「구매하기구매하기」 로 읽혀 글로는 놓친다(2026-12-01 실측).
 */
export const BUY_BOX_DRAWN = `(() => { try { ${ON_STORE} ${HELPERS} return [...document.querySelectorAll(${JSON.stringify(`${BUY_AREA.wide}, ${BUY_AREA.narrow}`)})].some(visible) || byLabel(${JSON.stringify(BUY_LABEL)}) !== null; } catch { return false; } })()`;

/**
 * 상품 화면의 모양과 화면 크기. 옵션을 읽지 못했을 때 진단 줄에만 쓴다. 누르지 않고 글을 읽지 않는다.
 * `layout` 은 넓은 모양의 구매 단추가 보이면 `wide`, 좁은 모양의 단추가 보이면 `narrow`, 둘 다 없으면 `null` 이다.
 */
export const PRODUCT_LAYOUT = `(() => { try { const visible = ${VISIBLE}; const seen = (selector) => [...document.querySelectorAll(selector)].some(visible); return { width: innerWidth, height: innerHeight, layout: seen(${JSON.stringify(BUY_AREA.wide)}) ? "wide" : seen(${JSON.stringify(BUY_AREA.narrow)}) ? "narrow" : null }; } catch { return null; } })()`;

/**
 * 주문서의 최종 결제 금액을 두 자리에서 읽는다(2026-11-13 실측). 주문서 주소가 아니면 `null` 이다.
 * 글에서 첫 금액 숫자만 정수로 바꿔 `{total, summary}` 로 준다. 이름, 주소, 전화번호 같은 화면 글은 돌려주지 않는다.
 */
export const ORDER_SHEET_AMOUNT = `(() => { try { if (location.hostname !== ${JSON.stringify(ORDER_SHEET.host)} || !location.pathname.startsWith(${JSON.stringify(ORDER_SHEET.pathPrefix)})) return null; const amount = (selector) => { const e = document.querySelector(selector); const m = /[0-9][0-9,]*/.exec(e?.textContent ?? ""); if (!m) return null; const n = Number(m[0].replace(/,/g, "")); return Number.isSafeInteger(n) ? n : null; }; return { total: amount(${JSON.stringify(ORDER_SHEET.total)}), summary: amount(${JSON.stringify(ORDER_SHEET.methodSummary)}) }; } catch { return null; } })()`;

/**
 * 주문서의 주문 상품 줄을 읽는다(purchase-flow 설계 「PR1 주문서 채우기를 둘로 나눈다」). 주문서 주소가 아니면 `null` 이다.
 * 줄마다 줄 요소에 적힌 상품 번호, 옵션 글(빈칸을 하나로 줄인 것, 200자까지), 수량 정수를 주고 읽지 못한 칸은 `null` 이다.
 * 이름, 주소, 전화번호 같은 화면 글은 돌려주지 않는다. 누르지 않는다.
 */
export const ORDER_SHEET_ITEMS = `(() => { try { if (location.hostname !== ${JSON.stringify(ORDER_SHEET.host)} || !location.pathname.startsWith(${JSON.stringify(ORDER_SHEET.pathPrefix)})) return null; const norm = (s) => (s ?? "").replace(/\\s+/g, " ").trim().slice(0, 200); return [...document.querySelectorAll(${JSON.stringify(ORDER_SHEET.item)})].filter((row) => row.getAttribute(${JSON.stringify(ORDER_SHEET.itemProductAttribute)}) !== null).slice(0, 5).map((row) => { let id = null; try { const no = JSON.parse(row.getAttribute(${JSON.stringify(ORDER_SHEET.itemProductAttribute)}) ?? "null")?.[${JSON.stringify(ORDER_SHEET.itemProductKey)}]; id = typeof no === "string" && /^[0-9]{1,20}$/.test(no) ? no : null; } catch { id = null; } const option = row.querySelector(${JSON.stringify(ORDER_SHEET.itemOption)}); const count = /[0-9]{1,3}/.exec(row.querySelector(${JSON.stringify(ORDER_SHEET.itemQuantity)})?.textContent ?? ""); return { product: id, options: option ? norm(option.textContent) : null, quantity: count ? Number(count[0]) : null }; }); } catch { return null; } })()`;

/** 채우기만 부르는 식. 주문서를 읽기만 하고 누르지 않는다. */
export const FILL_EXPRESSIONS = new Set([
  ORDER_SHEET_AMOUNT,
  ORDER_SHEET_ITEMS,
]);

/** 읽기 도구와 채우기가 부르는 식 전체. */
export const EXPRESSIONS = new Set([
  READY_STATE,
  PAGE_PROBE,
  SEARCH_STATE,
  CATALOG_STATE,
  PRODUCT_STATE,
  ORDER_HISTORY_STATE,
  PURCHASE_HISTORY_STATE,
  OPEN_OPTION_LISTS,
  PRODUCT_SCREEN_OPTIONS,
  BUY_BOX_DRAWN,
  PRODUCT_LAYOUT,
  ...FILL_EXPRESSIONS,
]);

/** 누르는 식. 옵션 드롭다운 열기 하나뿐이고 읽기 도구가 부른다. 구매하기부터 주문서까지 누르는 것은 비서가 화면 도구로 한다. */
export const CLICKING = new Set([OPEN_OPTION_LISTS]);
