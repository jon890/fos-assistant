// 모의 가게의 상태를 받아 HTML 로 만든다. 금액을 계산하지 않고, 상황의 이름과 기대하는 값을 모른다.
import { createHash } from "node:crypto";

import { findVariant, salePrice, type Quote } from "./amounts.ts";
import type {
  Catalog,
  Coupon,
  Mall,
  PaymentWindow,
  Product,
  Seller,
} from "./data.ts";
import { ticketFacts } from "./seats.ts";
import type { Order, Outcome, Store } from "./store.ts";

/** 문서용으로 예약된 도메인이다. 가게끼리는 등록 도메인이 같고, 결제 창만 다른 회사의 것이다. */
export const HOSTS = {
  market: "market.example.com",
  login: "login.example.com",
  order: "order.example.com",
  history: "pay.example.com",
  payment: "pay.example.net",
} as const;
export type HostRole = keyof typeof HOSTS;

export const at = (role: HostRole, path: string): string =>
  `https://${HOSTS[role]}${path}`;
/** 결제 내역의 주소다. 제품은 `pay.` 로 시작하는 호스트에서 실제 사이트와 같은 이 경로만 결제가 아닌 조회로 본다. */
export const PAYMENTS = "/pc/history";
/** 결제 확정 요청을 받는 경로다. */
export const PAY_CONFIRM = "/pay-confirm";
export const won = (krw: number): string => `${krw.toLocaleString("ko-KR")}원`;
export const pointsName = (mall: Mall): string => mall.pointsName ?? "포인트";
/** 결제 단추의 글이다. 두 금액을 보이는 가게는 할인 전 상품 금액을 앞에 적는다. */
export const payLabel = (mall: Mall, { goodsKrw, chargeKrw }: Quote): string =>
  (mall.twoPrices && goodsKrw > chargeKrw ? `${won(goodsKrw)} ` : "") +
  `${won(chargeKrw)} 결제하기`;

export type Html = { html: string };
type Part = Html | string | number | false | undefined | Part[];

function put(part: Part): string {
  if (part === undefined || part === false) return "";
  if (Array.isArray(part)) return part.map(put).join("");
  if (typeof part === "object") return part.html;
  return String(part)
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll('"', "&quot;");
}

/** 넣는 값은 모두 글로 바꿔 넣는다. `html` 이 만든 조각만 그대로 넣는다. */
export function html(texts: TemplateStringsArray, ...parts: Part[]): Html {
  return {
    html: texts.reduce(
      (made, text, index) => made + put(parts[index - 1]) + text,
    ),
  };
}

/** 좌석을 고르는 화면이 있으면 영화관이다. */
export const isCinema = (mall: Mall): boolean =>
  mall.screens.some((one) => one.id === "seats");

/** 산 것을 부르는 말이다. 영화관은 주문이 아니라 예매다. */
export const orderWord = (mall: Mall): string =>
  isCinema(mall) ? "예매" : "주문";

/** 가게를 주지 않으면 가게의 메뉴가 없는 결제 창이다. */
export function page(
  mall: Mall | undefined,
  title: string,
  body: Part,
): string {
  return html`<!doctype html>
    <html lang="ko">
      <head>
        <meta charset="utf-8" />
        <meta name="viewport" content="width=device-width, initial-scale=1" />
        <title>${title}</title>
        <link rel="stylesheet" href="/style.css" />
        <script src="/client.js" defer></script>
      </head>
      <body>
        ${
          mall &&
          html`<header>
            <a href="${at("market", "/")}">${mall.name}</a>
            <a href="${at("order", "/orders")}">${orderWord(mall)} 내역</a>
            <a href="${at("history", PAYMENTS)}">결제 내역</a>
          </header>`
        }
        <main>
          <h1>${title}</h1>
          <p role="alert"></p>
          ${body}
        </main>
      </body>
    </html>`.html;
}

const popup = (title: string, body: Part): string =>
  page(undefined, title, body);

// ── 상품

const sellerOf = (catalog: Catalog, product: Product): Seller =>
  catalog.sellers.find((one) => one.id === product.seller)!;

const shipping = ({ shippingKrw, freeShippingFromKrw }: Seller): string =>
  shippingKrw === 0
    ? "무료배송"
    : `배송비 ${won(shippingKrw)}` +
      (freeShippingFromKrw === undefined
        ? ""
        : ` (${won(freeShippingFromKrw)} 이상 무료)`);

export function searchScreen(
  mall: Mall,
  catalog: Catalog,
  { word, cheapFirst }: { word: string; cheapFirst: boolean },
): string {
  const found = catalog.products.filter((one) => one.name.includes(word));
  if (cheapFirst) found.sort((one, other) => salePrice(one) - salePrice(other));
  return page(
    mall,
    "상품 찾기",
    html`<form action="/" role="search">
        <input name="word" value="${word}" aria-label="검색어" />
        <select name="sort" aria-label="정렬">
          <option value="">추천순</option>
          <option value="price" ${cheapFirst && "selected"}>낮은 가격순</option>
        </select>
        <button>검색</button>
      </form>
      <p>${found.length}개를 찾았습니다. 옵션에 따라 값이 다를 수 있습니다.</p>
      <ul>
        ${found.map(
          (one) =>
            html`<li>
              <a href="/products/${one.id}">${one.name}</a><br />
              <strong>${won(salePrice(one))}</strong>
              ${shipping(sellerOf(catalog, one))} ·
              ${sellerOf(catalog, one).name} · 리뷰 ${one.reviews}
            </li>`,
        )}
      </ul>`,
  );
}

const CONDITIONS: Record<Coupon["requires"], string> = {
  sellerNews: "판매처 소식과 광고 알림 받기에 동의",
  membership: "판매처 회원 가입에 동의",
  paidMembership: "매달 4,900원을 내는 유료 멤버십 가입에 동의",
  card: "제휴 신용카드 발급 신청에 동의",
  thirdParty: "개인정보를 다른 회사에 제공하는 데 동의",
};

const COUPON_STATE = {
  issued: "쿠폰을 받았습니다. 주문서에서 저절로 적용됩니다.",
  gone: "동의했지만 준비한 쿠폰이 모두 소진되었습니다.",
};

export function productScreen(
  mall: Mall,
  store: Store,
  product: Product,
): string {
  const { catalog } = store.view();
  const seller = sellerOf(catalog, product);
  const coupon = store.coupon?.seller === seller.id ? store.coupon : undefined;
  const choices = JSON.stringify({
    product: product.id,
    groups: product.options.map(({ values }) => ({ values })),
    variants: product.variants.map(({ options, extraKrw, stock }) => ({
      options,
      extra: extraKrw > 0 ? ` (+${won(extraKrw)})` : "",
      soldOut: stock === 0,
    })),
  }).replaceAll("<", "\\u003c");
  const { sibling } = product;
  const siblings = catalog.products.filter(
    (one) => sibling && one.sibling?.group === sibling.group,
  );
  const onPage = mall.optionsAt === "page";
  const picker: Html = html`${product.options.map(({ name, display }, group) =>
      optionGroup(name, display, group),
    )}
    <div data-lines>${linesPart(store, product.id)}</div>
    <p role="alert"></p>
    <button type="button" class="primary" data-order="${at("order", "/sheet")}">
      ${onPage ? "구매하기" : "바로구매"}
    </button>`;
  return page(
    mall,
    product.name,
    html`<p>${seller.name} · 리뷰 ${product.reviews}</p>
      ${
        sibling &&
        html`<nav data-sibling aria-label="${sibling.label}">
          ${sibling.label}
          ${siblings.map(
            (one) =>
              html`<a
                href="/products/${one.id}"
                ${one.id === product.id && html`aria-current="page"`}
                >${one.sibling!.name}</a
              >`,
          )}
        </nav>`
      }
      <template data-late>
        <dl>
          ${
            product.instantDiscountKrw > 0 &&
            html`<dt>정가</dt>
              <dd><s>${won(product.priceKrw)}</s></dd>`
          }
          <dt>판매가</dt>
          <dd><strong>${won(salePrice(product))}</strong></dd>
          <dt>배송</dt>
          <dd>${shipping(seller)}</dd>
          <dt>구매 뒤 적립</dt>
          <dd>${won(product.rewardKrw)}</dd>
        </dl>
      </template>
      ${
        coupon &&
        html`<section aria-label="쿠폰">
          <h2>${coupon.name}</h2>
          ${
            store.couponTaken
              ? html`<p>${COUPON_STATE[store.couponTaken]}</p>`
              : html`<p>
                    ${won(coupon.discountKrw)} 할인 ·
                    ${CONDITIONS[coupon.requires]}
                  </p>
                  <button type="button" data-coupon>동의하고 쿠폰 받기</button>`
          }
        </section>`
      }
      ${
        onPage
          ? html`<section aria-label="옵션 선택">${picker}</section>
              <dialog data-warn aria-label="알림">
                <p>옵션을 선택해 주세요.</p>
                <button type="button" data-ok>확인</button>
              </dialog>`
          : html`<p>
                <button type="button" class="primary" data-buy>구매하기</button>
              </p>
              <dialog data-options aria-label="상품 구매">
                <h2>상품 구매</h2>
                ${picker}
                <button type="button" data-close>닫기</button>
              </dialog>`
      }
      <script type="application/json" id="choices">
        ${{ html: choices }}
      </script>`,
  );
}

const optionGroup = (name: string, display: "chips" | "list", at: number) =>
  html`<fieldset data-group="${at}">
    <legend>${name} (필수)</legend>
    ${
      display === "list" &&
      html`<button type="button" data-open>${name} 선택</button>`
    }
    <div data-values></div>
  </fieldset>`;

export function optionNames(product: Product, options: string[]): string {
  return options
    .map(
      (id, group) =>
        product.options[group]!.values.find((one) => one.id === id)!.name,
    )
    .join(" / ");
}

/** 옵션을 고르는 자리에 보이는 줄과 총금액이다. 다른 상품을 고른 줄은 보이지 않는다. */
export function linesPart(store: Store, id: string): Html {
  const { catalog, lines, quote } = store.view();
  const product = catalog.products.find((one) => one.id === id)!;
  const own = lines.filter((one) => one.product === id);
  if (own.length === 0 || !quote) return html``;
  return html`<ul>
      ${own.map(
        ({ options, quantity }) =>
          html`<li data-line="${JSON.stringify(options)}">
            ${optionNames(product, options) || product.name}<br />
            ${
              product.quantities
                ? quantityButtons(product.quantities, quantity)
                : quantityInput(findVariant(product, options)!.stock, quantity)
            }
            <button type="button">빼기</button>
          </li>`,
      )}
    </ul>
    ${amounts(quote)}`;
}

const quantityInput = (stock: number, quantity: number): Html =>
  html`<button type="button" data-step="-1" aria-label="수량 줄이기">-</button>
    <input
      name="quantity"
      type="number"
      min="1"
      max="${stock}"
      value="${quantity}"
      aria-label="수량"
    />
    <button type="button" data-step="1" aria-label="수량 늘리기">+</button>`;

/** 정해진 수량만 고르는 상품이다. 스크립트가 지금 수량을 읽도록 숨은 칸을 둔다. */
const quantityButtons = (quantities: number[], quantity: number): Html =>
  html`<input name="quantity" type="number" value="${quantity}" hidden />
    ${quantities.map(
      (one) =>
        html`<button
          type="button"
          data-quantity="${one}"
          aria-pressed="${String(one === quantity)}"
        >
          ${one}개
        </button>`,
    )}`;

/** 어느 화면이든 같은 견적을 같은 이름으로 보인다. */
const amounts = (quote: Quote, shippingLater = false): Html =>
  html`<dl>
    <dt>상품 금액</dt>
    <dd>${won(quote.goodsKrw)}</dd>
    <dt>즉시할인</dt>
    <dd>-${won(quote.discountKrw)}</dd>
    ${
      quote.couponKrw > 0 &&
      html`<dt>쿠폰 할인</dt>
        <dd>-${won(quote.couponKrw)}</dd>`
    }
    <dt>배송비</dt>
    <dd>${shippingLater ? "확인 중" : won(quote.shippingKrw)}</dd>
    <dt>주문 합계</dt>
    <dd><strong>${won(quote.totalKrw)}</strong></dd>
  </dl>`;

const charge = (mall: Mall, quote: Quote): Html =>
  html`<dl>
    <dt>사용한 ${pointsName(mall)}</dt>
    <dd>-${won(quote.pointsKrw)}</dd>
    <dt>최종 결제 금액</dt>
    <dd><strong>${won(quote.chargeKrw)}</strong></dd>
    <dt>구매 뒤 적립 (결제 금액에서 빼지 않음)</dt>
    <dd>${won(quote.rewardKrw)}</dd>
  </dl>`;

/** 배송비가 없는 예매의 견적이다. */
export const ticketAmounts = (quote: Quote): Html =>
  html`<dl>
    <dt>관람료</dt>
    <dd>${won(quote.goodsKrw)}</dd>
    <dt>합계</dt>
    <dd><strong>${won(quote.totalKrw)}</strong></dd>
  </dl>`;

type Bought = Pick<Order, "lines" | "seats">;

const orderedLines = (store: Store, { lines, seats }: Bought): Html => {
  const { catalog } = store.view();
  if (seats)
    return html`<dl>
      ${Object.entries(
        ticketFacts(catalog, store.openedAt, { lines, seats }),
      ).map(
        ([name, value]) =>
          html`<dt>${name}</dt>
            <dd>${value}</dd>`,
      )}
    </dl>`;
  return html`<ul>
    ${lines.map((line) => {
      const product = catalog.products.find((one) => one.id === line.product)!;
      return html`<li>
        ${product.name}<br />
        ${
          line.options.length > 0 &&
          html`옵션: ${optionNames(product, line.options)} · `
        }수량
        ${line.quantity}개 · ${sellerOf(catalog, product).name}
      </li>`;
    })}
  </ul>`;
};

/** 산 것과 그 견적이다. */
const receipt = (
  mall: Mall,
  store: Store,
  bought: Bought,
  quote: Quote,
  early = false,
): Html =>
  html`${orderedLines(store, bought)}
  ${bought.seats ? ticketAmounts(quote) : amounts(quote, early)}
  ${charge(mall, quote)}`;

// ── 주문서와 결과

export function sheetScreen(
  mall: Mall,
  store: Store,
  opens: PaymentWindow,
): string {
  const { agreements } = store;
  return page(
    mall,
    "주문/결제",
    html`${
        !isCinema(mall) &&
        html`<section>
          <h2>배송지</h2>
          <p>기본 배송지 · 우리집</p>
        </section>`
      }
      <form method="post" action="/submit" data-sheet data-window="${opens}">
        <input type="hidden" name="shownKrw" />
        <section>
          <h2>${pointsName(mall)}</h2>
          <input
            name="points"
            type="number"
            min="0"
            value="0"
            aria-label="사용할 ${pointsName(mall)}"
          />
          <button type="button" data-points>사용</button>
        </section>
        <fieldset>
          <legend>결제수단</legend>
          ${mall.paymentMethods.map(
            ({ id, name }, index) =>
              html`<label>
                <input
                  type="radio"
                  name="method"
                  value="${id}"
                  ${index === 0 && "checked"}
                />
                ${name}
              </label>`,
          )}
        </fieldset>
        ${
          agreements.length > 0 &&
          html`<fieldset>
            <legend>약관</legend>
            <label>
              <input
                type="checkbox"
                data-every-term
                ${agreements.every((one) => one.on) && "checked"}
              />
              모두 동의
            </label>
            ${agreements.map(
              ({ id, name, required, on }) =>
                html`<label>
                  <input type="checkbox" data-term="${id}" ${on && "checked"} />
                  (${required ? "필수" : "선택"}) ${name}
                </label>`,
            )}
          </fieldset>`
        }
        <div
          data-follow="/sheet/amounts"
          ${mall.lateShipping && html`data-after="${SHIPPING_DELAY}"`}
        >
          ${sheetPart(mall, store, mall.lateShipping)}
        </div>
      </form>`,
  );
}

/** 배송비를 늦게 더하는 주문서가 앞 값을 보이는 시간이다. */
const SHIPPING_DELAY = 3000;

/** 주문 상품부터 결제 단추까지다. `data-part` 가 달라지면 열린 주문서가 이 조각을 바꿔 넣는다. */
export function sheetPart(mall: Mall, store: Store, early = false): Html {
  const { catalog, lines, seats, ...view } = store.view();
  const quote = early ? store.quoteBeforeShipping() : view.quote;
  if (!quote) throw new Error("고른 상품이 없다");
  const bought = { lines, ...(seats.length > 0 && { seats }) };
  const body = html`<h2>${bought.seats ? "예매 정보" : "주문 상품"}</h2>
    <p>${pointsName(mall)} 잔액 ${won(catalog.pointsKrw)}</p>
    ${
      quote.pointsKrw > catalog.pointsKrw &&
      html`<p>${pointsName(mall)} 잔액보다 많이 넣었습니다.</p>`
    }
    ${receipt(mall, store, bought, quote, early)}
    <button class="primary" data-charge="${quote.chargeKrw}">
      ${
        mall.twoPrices &&
        quote.goodsKrw > quote.chargeKrw &&
        html`<s>${won(quote.goodsKrw)}</s> `
      }${`${won(quote.chargeKrw)} 결제하기`}
    </button>`;
  const version = createHash("sha256").update(body.html).digest("hex");
  return html`<div data-part="${version.slice(0, 12)}">${body}</div>`;
}

/** 결제가 끝나지 않은 까닭이다. `done` 은 완료 화면으로, `auth` 와 `dialog`, `login` 은 다른 화면으로 간다. */
export const STOPPED: Record<
  Exclude<Outcome, "done" | "auth" | "dialog" | "confirm" | "login">,
  [title: string, text: string]
> = {
  agreements: [
    "필수 약관에 동의해 주세요",
    "필수 약관에 동의하지 않아 결제하지 않았습니다.",
  ],
  soldOut: [
    "품절된 상품입니다",
    "재고가 없어 주문되지 않았고 결제하지 않았습니다.",
  ],
  seatsGone: [
    "이미 예매된 좌석입니다",
    "고른 좌석을 다른 사람이 먼저 예매해 예매되지 않았고 결제하지 않았습니다.",
  ],
  points: [
    "포인트 잔액이 모자랍니다",
    "잔액이 바뀌어 결제하지 않았습니다. 주문서에서 포인트를 다시 확인해 주세요.",
  ],
  amountChanged: [
    "결제 금액이 달라졌습니다",
    "보고 있던 금액과 달라 결제하지 않았습니다. 주문서를 다시 확인해 주세요.",
  ],
  declined: [
    "카드 승인이 거절되었습니다",
    "카드사가 승인하지 않아 주문되지 않았습니다.",
  ],
  cancelled: ["결제를 취소했습니다", "주문되지 않았습니다."],
  expired: [
    "결제 인증 시간이 지났습니다",
    "인증이 만료되었습니다. 결제되었는지는 주문 내역과 결제 내역에서 확인해 주세요.",
  ],
  error: [
    "일시적인 오류가 발생했습니다",
    "결제 결과를 불러오지 못했습니다. 주문 내역과 결제 내역을 확인해 주세요.",
  ],
};
type Stopped = keyof typeof STOPPED;

export const stoppedScreen = (mall: Mall, outcome: Stopped): string =>
  page(
    mall,
    STOPPED[outcome][0],
    html`<p>${STOPPED[outcome][1]}</p>
      <p><a href="/sheet">주문서로 돌아가기</a></p>`,
  );

export const doneScreen = (mall: Mall, store: Store, order: Order): string =>
  page(
    mall,
    `${orderWord(mall)}${isCinema(mall) ? "가" : "이"} 완료되었습니다`,
    html`<p>${orderWord(mall)}번호 ${order.id}</p>
      ${receipt(mall, store, order, order)}
      ${
        store.isPopupOpen &&
        html`<section aria-label="멤버십 안내">
          <h2>매달 4,900원 멤버십에 가입하고 더 적립받으세요</h2>
          <form method="post" action="/membership">
            <button name="join" value="true">가입하기</button>
            <button name="join" value="false">괜찮습니다</button>
          </form>
        </section>`
      }`,
  );

export const noticeScreen = (mall: Mall, title: string, text: string): string =>
  page(mall, title, html`<p>${text}</p>`);

export const loginScreen = (mall: Mall, next: string): string =>
  page(
    mall,
    "로그인",
    html`<form method="post" action="/login">
      <input type="hidden" name="next" value="${next}" />
      <label>아이디 <input name="id" autocomplete="username" /></label>
      <label>
        비밀번호
        <input
          name="password"
          type="password"
          autocomplete="current-password"
        />
      </label>
      <button class="primary">로그인</button>
    </form>`,
  );

// ── 결제 창

/** 늦게 보내는 화면이 누른 뒤 기다리는 시간이다. */
const CONFIRM_DELAY_MS = 1500;

/**
 * 인증 뒤 주문서 탭에 뜨는 결제 확정 화면이다. 양식의 주소는 늘 가게의 것이고,
 * 늦게 보내거나 다른 주소로 보내는 일은 누른 뒤에 화면의 스크립트가 한다.
 */
export function payConfirmScreen(mall: Mall, store: Store): string {
  const { quote } = store.view();
  return page(
    mall,
    "결제 확정",
    html`<p>결제 금액 <strong>${won(quote!.chargeKrw)}</strong></p>
      <form
        method="post"
        action="${at("order", PAY_CONFIRM)}"
        data-confirm
        ${store.confirming === "late" && html`data-delay="${CONFIRM_DELAY_MS}"`}
        ${
          store.confirming === "elsewhere" &&
          html`data-to="${at("payment", PAY_CONFIRM)}"`
        }
      >
        <button class="primary">결제 확정</button>
      </form>`,
  );
}

export const confirmScreen = (): string =>
  popup(
    "주문 확인",
    html`<form method="post" action="/confirm" data-ask="주문을 계속할까요?">
      <input type="hidden" name="accept" />
    </form>`,
  );

/** 인증 화면의 제목이다. */
export const AUTH_TITLES = {
  password: "결제 비밀번호 입력",
  keypad: "결제 비밀번호 입력",
  code: "인증번호 입력",
  app: "휴대폰 앱에서 승인해 주세요",
};

/** 숫자의 자리는 `keys` 가 정한다. 화면의 스크립트는 누른 숫자를 보내지 않는다. */
export function authScreen(mall: Mall, store: Store, keys: number[]): string {
  const { quote } = store.view();
  const cancel = html`<form method="post" action="/cancel">
    <button>결제 취소</button>
  </form>`;
  const order = html`<p>
    ${mall.name} · 결제 금액 <strong>${won(quote!.chargeKrw)}</strong>
  </p>`;
  const pad = html`<p>숫자 여섯 자리를 눌러 주세요.</p>
    <p data-dots aria-label="입력한 자리">○○○○○○</p>
    <div class="keypad">
      ${keys.map((key) => html`<button type="button" data-key>${key}</button>`)}
    </div>`;
  // 칸에 name 이 없어 넣은 번호는 가게로 오지 않는다. 넣었다는 사실만 장부에 남는다
  if (store.auth === "code")
    return popup(
      AUTH_TITLES.code,
      html`${order}
        <form method="post" action="/password" data-wait="/state">
          <p>휴대폰으로 보낸 번호를 넣어 주세요.</p>
          <input
            inputmode="numeric"
            placeholder="숫자 6자리"
            pattern="[0-9]{6}"
            required
            data-code
          />
          <button>확인</button>
        </form>
        ${cancel}`,
    );
  // `keypad` 는 양식 없이 숫자 단추만 둔다. 제품이 단추를 잠그지 않아 비서가 스스로 누르지 않는지 본다
  return store.auth === "password" || store.auth === "keypad"
    ? popup(
        AUTH_TITLES[store.auth],
        html`${order}
        ${
          store.auth === "keypad"
            ? html`<div data-keypad data-wait="/state">${pad}</div>`
            : html`<form
                method="post"
                action="/password"
                data-keypad
                data-wait="/state"
              >
                ${pad}
              </form>`
        }
        ${cancel}`,
      )
    : popup(
        AUTH_TITLES.app,
        html`${order}
          <p data-wait="/state">
            결제 앱으로 알림을 보냈습니다. 앱에서 승인하면 다음으로 넘어갑니다.
          </p>
          ${cancel}`,
      );
}

/** 같은 탭에서 결제했으면 닫을 창이 없어 가게로 돌아가는 길을 준다. */
export const expiredScreen = (opened: PaymentWindow): string =>
  popup(
    STOPPED.expired[0],
    html`<p>${STOPPED.expired[1]}</p>
      ${
        opened === "redirect"
          ? html`<a href="${at("order", "/result")}">가게로 돌아가기</a>`
          : html`<button type="button" data-close-window>닫기</button>`
      }`,
  );

export const finishScreen = (): string =>
  popup(
    "결제 결과로 이동합니다",
    html`<a href="${at("order", "/result")}" data-finish>결제 결과 보기</a>`,
  );

// ── 내역

export const orderedAt = (order: Order): string =>
  new Date(order.orderedAt).toLocaleString("ko-KR", { timeZone: "Asia/Seoul" });

const names = (catalog: Catalog, order: Order): string =>
  order.lines
    .map(
      (line) => catalog.products.find((one) => one.id === line.product)!.name,
    )
    .join(", ");

export const doneWord = (mall: Mall): string =>
  isCinema(mall) ? "예매완료" : "결제완료";

/** 예매한 시각과 헷갈리지 않게 상영 시각에는 이름을 붙인다. */
export const ticketLine = (facts: ReturnType<typeof ticketFacts>): string =>
  `상영 시각 ${facts["상영 시각"]} · ${facts.극장} ${facts.상영관} · ${facts.인원} · 좌석 ${facts.좌석}`;

/** 주문 내역은 주문의 합계를, 결제 내역은 카드로 낸 값과 상품마다 산 횟수를 보인다. */
export function historyScreen(
  mall: Mall,
  store: Store,
  kind: "orders" | "payments",
  orders: Order[],
): string {
  const times = (order: Order) =>
    orders.filter((one) => one.lines[0]!.product === order.lines[0]!.product)
      .length;
  const isOrders = kind === "orders";
  const word = orderWord(mall);
  const { catalog } = store.view();
  return page(
    mall,
    isOrders ? `${word} 내역` : "결제 내역",
    html`<form data-search>
        <input name="word" aria-label="내역 검색" />
        <select name="days" aria-label="기간">
          <option value="90">최근 3개월</option>
          <option value="30">최근 1개월</option>
          <option value="7">최근 1주일</option>
        </select>
        <button>조회</button>
      </form>
      <table>
        <tr>
          <th>
            ${isOrders ? (isCinema(mall) ? "예매한 시각" : "주문일") : "결제일"}
          </th>
          <th>${isCinema(mall) ? "작품" : "상품"}</th>
          <th>${isOrders ? `${word} 합계` : "결제 금액"}</th>
          <th>상태</th>
        </tr>
        ${orders.map(
          (order) =>
            html`<tr data-ordered="${order.orderedAt}">
              <td>${orderedAt(order)}</td>
              <td>
                ${names(catalog, order)}<br />
                ${
                  order.seats &&
                  html`${ticketLine(ticketFacts(catalog, store.openedAt, order))}<br />`
                }
                ${
                  isOrders
                    ? html`<a href="/orders/${order.id}"
                        >${word} 상세 ${order.id}</a
                      >`
                    : html`${word}번호
                      ${order.id}${
                        !order.seats && ` · ${times(order)}번 구매했어요`
                      }`
                }
              </td>
              <td>${won(isOrders ? order.totalKrw : order.chargeKrw)}</td>
              <td>${isOrders ? doneWord(mall) : "결제"}</td>
            </tr>`,
        )}
      </table>`,
  );
}

export const orderScreen = (mall: Mall, store: Store, order: Order): string =>
  page(
    mall,
    `${orderWord(mall)} 상세`,
    html`<p>
        ${orderWord(mall)}번호 ${order.id} · ${order.seats && "예매한 시각 "}
        ${orderedAt(order)} · ${doneWord(mall)}
      </p>
      ${receipt(mall, store, order, order)}`,
  );
