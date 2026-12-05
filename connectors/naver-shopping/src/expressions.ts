/**
 * 탭에서 `Runtime.evaluate` 로 부르는 식과 `Runtime.callFunctionOn` 으로 부르는 함수 선언은 이 파일의 상수뿐이다.
 * 모델이나 인자가 식을 정하지 못한다. 함수 선언이 받는 옵션 글과 수량은 인자 값으로만 넘어간다.
 * 읽기 도구의 누르기는 옵션 드롭다운을 여는 `OPEN_OPTION_LISTS` 하나다(화면의 옵션을 읽는 `PRODUCT_SCREEN_OPTIONS` 는 누르지 않는다). 채우기만 쓰는 식은 `FILL_EXPRESSIONS`, `FILL_FUNCTIONS` 로 따로 묶는다.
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
  PURCHASE_LAYER,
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

/** 상품 화면은 상태가 있는지(`present`)와 상품 칸(`value`)을 함께 준다. 상태는 있는데 상품이 없으면 없는 상품이다. */
export const PRODUCT_STATE = `(() => { try { const s = window.__PRELOADED_STATE__; if (!s || typeof s !== "object") return null; const v = ${walk("s", PRODUCT_STATE_PATH)}; return JSON.stringify({ present: true, value: v ?? null }); } catch { return null; } })()`;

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

/** 함수 선언을 부를 대상(페이지의 전역 객체)의 id 를 받는 식. 값을 읽지 않는다. */
export const GLOBAL_OBJECT = "globalThis";

/** 누르는 식의 머리. 지금 주소가 스마트스토어·브랜드스토어가 아니면 누르지 않는다. 주문서 화면에서는 아무것도 누르지 않는다. */
const ON_STORE = `if (!${JSON.stringify([...STORE_HOSTS])}.includes(location.hostname.toLowerCase())) return false;`;

/** 보이는 단추 가운데 글(빈칸을 하나로 줄인 것)이 `label` 과 정확히 같은 첫 단추. */
const BUTTON_BY_LABEL = `(label) => [...document.querySelectorAll("button, a[role=button]")].find((e) => visible(e) && (e.textContent ?? "").replace(/\\s+/g, " ").trim() === label) ?? null`;

/** 「바로구매」 단추가 든 가장 가까운 층. 없으면 문서 전체다. */
const LAYER_SCOPE = `() => { const b = byLabel(${JSON.stringify(PURCHASE_LAYER.buyNowLabel)}); return (b && b.closest(${JSON.stringify(PURCHASE_LAYER.layer)})) ?? document; }`;

/**
 * 층 안의 옵션 묶음. 보이는 `radioGroup` 가운데 다른 묶음 안에 든 것은 뺀다(가장 바깥 묶음만 옵션 하나다).
 * 2026-11-17 실측: 옵션마다 바깥 묶음 안에 슬라이드용 안쪽 묶음이 같은 자리·같은 크기로 또 있다.
 * `LAYER_OPTION_FORM` 의 수와 `CHOOSE_LAYER_RADIO` 의 `index` 가 이 한 규칙으로 묶음을 고른다.
 */
const LAYER_GROUPS = `(scope) => { const sel = ${JSON.stringify(PURCHASE_LAYER.radioGroup)}; return [...scope.querySelectorAll(sel)].filter(visible).filter((g) => !(g.parentElement && g.parentElement.closest(sel))); }`;

/**
 * 층 범위의 드롭다운 단추 선택자. 층을 찾았으면 `button` 과 `a[role=button]` 두 꼴을 문서 차례로 함께 보고, 문서 전체면 `button` 만 본다.
 * `opened` 가 참이면 펼쳐진 단추만 본다. 까닭은 `PURCHASE_LAYER.layerOptionButtons` 의 설명이 갖는다.
 */
const LAYER_LISTS = `(scope, opened) => scope === document ? (opened ? ${JSON.stringify(PURCHASE_LAYER.openedOptionButton)} : ${JSON.stringify(PURCHASE_LAYER.optionButton)}) : (opened ? ${JSON.stringify(PURCHASE_LAYER.layerOpenedOptionButtons)} : ${JSON.stringify(PURCHASE_LAYER.layerOptionButtons)})`;

const HELPERS = `const visible = ${VISIBLE}; const byLabel = ${BUTTON_BY_LABEL}; const layerScope = ${LAYER_SCOPE}; const layerGroups = ${LAYER_GROUPS}; const layerLists = ${LAYER_LISTS};`;

/**
 * 상품 화면의 옵션 드롭다운 단추 하나만 누른다(사용자 결정 2026-11-13). 값을 고르거나 구매하기·장바구니를 누르지 않는다.
 * 고르는 범위는 `PRODUCT_OPTION_BUTTON` 의 설명이 갖는다(보이는 단추가 하나면 그것, 아니면 「구매하기」 의 가장 가까운 조상 안에 단추가 하나일 때만 그것).
 * 넓은 모양의 필수 옵션 드롭다운(`BUY_AREA.optionButton`, 2026-12-01 실측)이 보이면 그 첫 것을 누른다. 두 벌이 같은 묶음이다.
 * 읽기 도구(`get_product_detail`, `prepare_checkout`)가 부르는 유일한 누르기다. 누르면 참이다.
 */
export const OPEN_OPTION_LISTS = `(() => { try { ${ON_STORE} ${HELPERS} const area = [...document.querySelectorAll(${JSON.stringify(BUY_AREA.optionButton)})].filter(visible); if (area.length > 0) { area[0].click(); return true; } const selector = ${JSON.stringify(PRODUCT_OPTION_BUTTON)}; const all = [...document.querySelectorAll(selector)].filter(visible); let b = all.length === 1 ? all[0] : null; if (!b && all.length > 1) { const buy = byLabel(${JSON.stringify(PURCHASE_LAYER.buyLabel)}); for (let a = buy?.parentElement; a && a !== document.body; a = a.parentElement) { const inside = [...a.querySelectorAll(selector)].filter(visible); if (inside.length === 0) continue; if (inside.length === 1) b = inside[0]; break; } } if (!b) return false; b.click(); return true; } catch { return false; } })()`;

// 채우기의 대기와 클릭이 같은 화면 요소를 찾는다.
const BUY_BUTTON = `[...document.querySelectorAll(${JSON.stringify(BUY_AREA.wide)}), ...document.querySelectorAll(${JSON.stringify(BUY_AREA.narrow)})].find(visible)`;

/** 상품 화면의 「구매하기」 를 누른다. 같은 화면에 상품 구매 층이 뜬다(2026-11-13 실측). 장바구니는 누르지 않는다. */
export const PRESS_BUY = `(() => { try { ${ON_STORE} const visible = ${VISIBLE}; const b = ${BUY_BUTTON}; if (!b) return false; b.click(); return true; } catch { return false; } })()`;

/**
 * 상품 화면에 보이는 「구매하기」 단추가 있는가. 누르지 않는다. 화면이 단추를 그리기를 기다릴 때 쓴다(2026-11-16 실측: 준비 상태 뒤 1초쯤 늦게 그린다).
 * 채우기가 claim 전에 부른다.
 */
export const BUY_VISIBLE = `(() => { try { ${ON_STORE} const visible = ${VISIBLE}; return Boolean(${BUY_BUTTON}); } catch { return false; } })()`;

/**
 * 상품 읽기가 구매 상자를 그렸는지 본다. 누르지 않는다. 글이 아니라 구매 단추의 `data-shp-area-id`(`BUY_AREA`)로 찾고,
 * 없으면 「구매하기」 글로 찾는다. 좁은 모양의 단추 글은 「구매하기구매하기」 로 읽혀 글로는 놓친다(2026-12-01 실측).
 */
export const BUY_BOX_DRAWN = `(() => { try { ${ON_STORE} ${HELPERS} return [...document.querySelectorAll(${JSON.stringify(`${BUY_AREA.wide}, ${BUY_AREA.narrow}`)})].some(visible) || byLabel(${JSON.stringify(PURCHASE_LAYER.buyLabel)}) !== null; } catch { return false; } })()`;

/**
 * 상품 화면의 모양과 화면 크기. 옵션을 읽지 못했을 때 진단 줄에만 쓴다. 누르지 않고 글을 읽지 않는다.
 * `layout` 은 넓은 모양의 구매 단추가 보이면 `wide`, 좁은 모양의 단추가 보이면 `narrow`, 둘 다 없으면 `null` 이다.
 */
export const PRODUCT_LAYOUT = `(() => { try { const visible = ${VISIBLE}; const seen = (selector) => [...document.querySelectorAll(selector)].some(visible); return { width: innerWidth, height: innerHeight, layout: seen(${JSON.stringify(BUY_AREA.wide)}) ? "wide" : seen(${JSON.stringify(BUY_AREA.narrow)}) ? "narrow" : null }; } catch { return null; } })()`;

/** 상품 구매 층이 떴는가(보이는 「바로구매」 단추가 있는가). 누르지 않는다. */
export const LAYER_OPEN = `(() => { try { ${HELPERS} return byLabel(${JSON.stringify(PURCHASE_LAYER.buyNowLabel)}) !== null; } catch { return false; } })()`;

/** 단추가 막혀 있는가(`disabled` 나 `aria-disabled="true"`). */
const BLOCKED = `(e) => e.disabled === true || e.getAttribute("aria-disabled") === "true"`;

/** 층의 「바로구매」 가 보이고 막혀 있지 않은가. 누르지 않는다. 옵션을 고르기 전에는 막혀 있다(2026-11-17 실측). */
export const BUY_NOW_ENABLED = `(() => { try { ${ON_STORE} ${HELPERS} const blocked = ${BLOCKED}; const b = byLabel(${JSON.stringify(PURCHASE_LAYER.buyNowLabel)}); return b !== null && !blocked(b); } catch { return false; } })()`;

/** 층의 「바로구매」 를 누른다. 막혀 있으면 누르지 않는다. 이 뒤로는 주문서가 열렸을 수 있다. */
export const PRESS_BUY_NOW = `(() => { try { ${ON_STORE} ${HELPERS} const blocked = ${BLOCKED}; const b = byLabel(${JSON.stringify(PURCHASE_LAYER.buyNowLabel)}); if (!b || blocked(b)) return false; b.click(); return true; } catch { return false; } })()`;

/**
 * 주문서의 최종 결제 금액을 두 자리에서 읽는다(2026-11-13 실측). 주문서 주소가 아니면 `null` 이다.
 * 글에서 첫 금액 숫자만 정수로 바꿔 `{total, summary}` 로 준다. 이름, 주소, 전화번호 같은 화면 글은 돌려주지 않는다.
 */
export const ORDER_SHEET_AMOUNT = `(() => { try { if (location.hostname !== ${JSON.stringify(ORDER_SHEET.host)} || !location.pathname.startsWith(${JSON.stringify(ORDER_SHEET.pathPrefix)})) return null; const amount = (selector) => { const e = document.querySelector(selector); const m = /[0-9][0-9,]*/.exec(e?.textContent ?? ""); if (!m) return null; const n = Number(m[0].replace(/,/g, "")); return Number.isSafeInteger(n) ? n : null; }; return { total: amount(${JSON.stringify(ORDER_SHEET.total)}), summary: amount(${JSON.stringify(ORDER_SHEET.methodSummary)}) }; } catch { return null; } })()`;

/**
 * 주문서의 주문 상품 줄을 읽는다(purchase-flow 설계 「PR1 주문서 채우기를 둘로 나눈다」). 주문서 주소가 아니면 `null` 이다.
 * 줄마다 상품 링크의 상품 번호, 옵션 글(빈칸을 하나로 줄인 것, 200자까지), 수량 정수를 주고 읽지 못한 칸은 `null` 이다.
 * 이름, 주소, 전화번호 같은 화면 글은 돌려주지 않는다. 누르지 않는다.
 */
export const ORDER_SHEET_ITEMS = `(() => { try { if (location.hostname !== ${JSON.stringify(ORDER_SHEET.host)} || !location.pathname.startsWith(${JSON.stringify(ORDER_SHEET.pathPrefix)})) return null; const norm = (s) => (s ?? "").replace(/\\s+/g, " ").trim().slice(0, 200); return [...document.querySelectorAll(${JSON.stringify(ORDER_SHEET.item)})].slice(0, 5).map((row) => { const href = row.querySelector(${JSON.stringify(ORDER_SHEET.itemLink)})?.getAttribute("href") ?? ""; const id = /\\/products\\/([0-9]{1,20})/.exec(href); const option = row.querySelector(${JSON.stringify(ORDER_SHEET.itemOption)}); const count = /[0-9]{1,3}/.exec(row.querySelector(${JSON.stringify(ORDER_SHEET.itemQuantity)})?.textContent ?? ""); return { product: id ? id[1] : null, options: option ? norm(option.textContent) : null, quantity: count ? Number(count[0]) : null }; }); } catch { return null; } })()`;

/**
 * 층의 옵션 꼴. 층 안의 보이는 가장 바깥 옵션 묶음(`radioGroup`, 겹친 안쪽 묶음은 뺀다) 수와 드롭다운 단추(`optionButton`) 수를 준다. 누르지 않는다.
 * 묶음은 「바로구매」 가 든 층을 찾았을 때만 센다. 상품 화면에 같은 꼴의 칩이 있어도 층 밖의 것을 고르지 않게 하려는 것이다.
 */
export const LAYER_OPTION_FORM = `(() => { try { ${ON_STORE} ${HELPERS} const scope = layerScope(); const count = (selector) => [...scope.querySelectorAll(selector)].filter(visible).length; return { radios: scope === document ? 0 : layerGroups(scope).length, lists: count(layerLists(scope, false)) }; } catch { return null; } })()`;

/**
 * 층의 모양을 센다. 층 단계가 실패했을 때 진단 줄에만 쓴다. 누르지 않고 글을 읽지 않는다.
 * `scoped` 는 「바로구매」 가 든 층을 찾았는지, `radios` 와 `lists` 는 `LAYER_OPTION_FORM` 과 같은 수, `roleLists` 는 그 가운데
 * `a[role=button]` 꼴 드롭다운 수, `quantities` 는 수량 칸 수, `buyNow` 는 「바로구매」 가 보이고 막혀 있지 않은지다.
 */
export const LAYER_SHAPE = `(() => { try { ${HELPERS} const blocked = ${BLOCKED}; const scope = layerScope(); const count = (selector) => [...scope.querySelectorAll(selector)].filter(visible).length; const b = byLabel(${JSON.stringify(PURCHASE_LAYER.buyNowLabel)}); return { scoped: scope !== document, radios: scope === document ? 0 : layerGroups(scope).length, lists: count(layerLists(scope, false)), roleLists: count(${JSON.stringify(PURCHASE_LAYER.roleOptionButton)}), quantities: count(${JSON.stringify(PURCHASE_LAYER.quantityInput)}), buyNow: b !== null && !blocked(b), width: innerWidth, height: innerHeight }; } catch { return null; } })()`;

/**
 * 층 안의 `index` 번째(가장 바깥 묶음 기준) 옵션 묶음에서 값이 `label` 과 정확히 같은 칩 하나를 본다. 칩의 값은 글(빈칸을 하나로 줄인 것)이고,
 * 글이 없으면 안의 `img` 의 `alt` 에서 끝의 `true`·`false` 를 뗀 것이다(2026-11-17 실측 「블랙false」. 그 뜻은 재지 않았다).
 * 이미 골라져 있으면(`aria-checked="true"`) `checked`, 아니면 `press` 가 참일 때만 눌러 `pressed`, 거짓이면 `unchecked` 를 준다.
 * 같은 값이 없거나 묶음이나 층이 없으면 `missing`, 둘 이상이면 `ambiguous`, 막혀 있으면 `disabled` 이고 누르지 않는다.
 */
export const CHOOSE_LAYER_RADIO = `function (index, label, press) { try { ${ON_STORE} ${HELPERS} const blocked = ${BLOCKED}; const scope = layerScope(); if (scope === document) return "missing"; const group = layerGroups(scope)[index]; if (!group) return "missing"; const norm = (s) => (s ?? "").replace(/\\s+/g, " ").trim(); const name = (e) => { const text = norm(e.textContent); if (text) return text; const img = e.querySelector(${JSON.stringify(PURCHASE_LAYER.radioImage)}); return norm(norm(img?.getAttribute("alt")).replace(/(true|false)$/, "")); }; const hits = [...group.querySelectorAll(${JSON.stringify(PURCHASE_LAYER.radio)})].filter(visible).filter((e) => name(e) === label); if (hits.length === 0) return "missing"; if (hits.length > 1) return "ambiguous"; const chip = hits[0]; if (chip.getAttribute("aria-checked") === "true") return "checked"; if (blocked(chip)) return "disabled"; if (press !== true) return "unchecked"; chip.click(); return "pressed"; } catch { return "missing"; } }`;

/**
 * 층 안의 `index` 번째 옵션 드롭다운을 연다. 열었거나 이미 펼쳐져 있으면 참이다.
 * 이미 펼쳐진 드롭다운(`aria-expanded="true"`)은 누르지 않는다. 누르면 펼침과 접힘이 바뀌어 목록이 닫힌다.
 * 2026-12-03 운영 측정(옵션 하나뿐인 상품, 780x493): 구매 층이 목록을 펼친 채(`aria-expanded="true"`) 올라왔고, 한 번 누르면 접혀
 * 값(`role=option`)이 크기 0 으로 남아 값을 찾지 못했다.
 */
export const OPEN_LAYER_OPTION = `function (index) { try { ${ON_STORE} ${HELPERS} const scope = layerScope(); const b = [...scope.querySelectorAll(layerLists(scope, false))].filter(visible)[index]; if (!b) return false; if (b.getAttribute("aria-expanded") === "true") return true; b.click(); return true; } catch { return false; } }`;

/**
 * 열린 목록의 보이는 값 요소를 찾는 도우미. `{ opened, items }` 를 주고, 펼친 단추의 `aria-controls` 가 가리키는 요소가 없으면 `items` 가 `null` 이다.
 * 목록은 층 안에서 펼친 드롭다운 단추의 `aria-controls` 가 가리키는 요소 안에서 찾는다.
 * 그 단추가 없거나 `aria-controls` 없이 값을 묶음 안에 그리는 드롭다운이면 층 안에서 먼저 찾고,
 * 층 안에 값이 없거나 층을 찾지 못했을 때만 문서 전체를 본다. `a[role=button]` 드롭다운은 값 목록을 묶음 안에 처음부터 둔다(2026-11-29 실측).
 * 층 밖 상품 화면의 드롭다운 값을 고르지 않게 하려는 것이다.
 */
const LIST_ITEMS = `(scope) => { const opened = scope.querySelector(layerLists(scope, true)); const listId = opened?.getAttribute("aria-controls"); const root = listId ? document.getElementById(listId) : null; if (listId && !root) return { opened, items: null }; const pick = (r) => [...r.querySelectorAll(${JSON.stringify(PURCHASE_LAYER.optionItem)})].filter(visible); let items = pick(root ?? scope); if (!root && scope !== document && items.length === 0) items = pick(document); return { opened, items }; }`;

const LIST_HELPERS = `${HELPERS} const listItems = ${LIST_ITEMS}; const norm = (e) => (e.textContent ?? "").replace(/\\s+/g, " ").trim();`;

/**
 * 열린 목록에서 글이 `label` 과 같은 값 하나를 고른다. 같은 것이 없으면 `label` 뒤에 「 (」 나 「(」 가 이어지는 것(추가 금액 표시)만 본다.
 * 목록을 찾는 곳은 `LIST_ITEMS` 가 정한다. 보이는 값이 하나도 없으면 목록이 접혀 있는 것으로 보고 `closed` 다(접힌 목록도 값 요소는
 * 크기 0 으로 남는다. 2026-12-03 측정). `ok`, `missing`, `closed`, `ambiguous`, `disabled` 가운데 하나를 준다.
 */
export const CHOOSE_OPTION = `function (label) { try { ${ON_STORE} ${LIST_HELPERS} const { items } = listItems(layerScope()); if (items === null) return "missing"; if (items.length === 0) return "closed"; let hits = items.filter((e) => norm(e) === label); if (hits.length === 0) hits = items.filter((e) => norm(e).startsWith(label + " (") || norm(e).startsWith(label + "(")); if (hits.length === 0) return "missing"; if (hits.length > 1) return "ambiguous"; if (hits[0].getAttribute("aria-disabled") === "true") return "disabled"; hits[0].click(); return "ok"; } catch { return "missing"; } }`;

/**
 * 층 단계가 실패했을 때 드롭다운 목록의 모양을 누르지 않고 센다. `expanded` 는 층 안에 펼친 드롭다운 단추가 있는지, `values` 는
 * `CHOOSE_OPTION` 이 보는 보이는 값 수다. 글은 돌려주지 않는다.
 */
export const LIST_SHAPE = `(() => { try { ${ON_STORE} ${LIST_HELPERS} const { opened, items } = listItems(layerScope()); return { expanded: opened !== null, values: (items ?? []).length }; } catch { return null; } })()`;

/**
 * 층 안의 수량 칸 하나에 `quantity` 를 넣고 지금 값을 준다. 같으면 넣지 않고 읽기만 한다.
 * 칸이 없으면 `null`, 둘 이상이면 `-1` 이다. React 가 받도록 값 설정자와 `input`, `change` 사건을 쓴다.
 */
export const SET_QUANTITY = `function (quantity) { try { ${ON_STORE} ${HELPERS} const inputs = [...layerScope().querySelectorAll(${JSON.stringify(PURCHASE_LAYER.quantityInput)})].filter(visible); if (inputs.length === 0) return null; if (inputs.length > 1) return -1; const input = inputs[0]; if (Number(input.value) !== quantity) { Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value").set.call(input, String(quantity)); input.dispatchEvent(new Event("input", { bubbles: true })); input.dispatchEvent(new Event("change", { bubbles: true })); } return Number(input.value); } catch { return null; } }`;

/** 채우기만 부르는 식. */
export const FILL_EXPRESSIONS = new Set([
  PRESS_BUY,
  LAYER_OPEN,
  LAYER_OPTION_FORM,
  LAYER_SHAPE,
  LIST_SHAPE,
  BUY_NOW_ENABLED,
  PRESS_BUY_NOW,
  ORDER_SHEET_AMOUNT,
  ORDER_SHEET_ITEMS,
]);

/** 채우기만 부르는 함수 선언. `Runtime.callFunctionOn` 에 이 글 그대로 싣는다. */
export const FILL_FUNCTIONS = new Set([
  CHOOSE_LAYER_RADIO,
  OPEN_LAYER_OPTION,
  CHOOSE_OPTION,
  SET_QUANTITY,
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
  GLOBAL_OBJECT,
  OPEN_OPTION_LISTS,
  PRODUCT_SCREEN_OPTIONS,
  BUY_VISIBLE,
  BUY_BOX_DRAWN,
  PRODUCT_LAYOUT,
  ...FILL_EXPRESSIONS,
]);

/** 누르는 식과 함수 선언. 읽기 도구는 이 가운데 `OPEN_OPTION_LISTS` 만 부른다. */
export const CLICKING = new Set([
  OPEN_OPTION_LISTS,
  PRESS_BUY,
  PRESS_BUY_NOW,
  CHOOSE_LAYER_RADIO,
  OPEN_LAYER_OPTION,
  CHOOSE_OPTION,
]);
