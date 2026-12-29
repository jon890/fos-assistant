// 영화관에만 있는 화면이다. 영화와 극장, 회차, 인원과 좌석도를 그린다. 주문서부터 내역까지는 screens.ts 가 쇼핑몰과 함께 그린다.
import { variantPrice } from "./amounts.ts";
import type { Catalog, Mall, Product } from "./data.ts";
import { at, html, page, ticketAmounts, won, type Html } from "./screens.ts";
import {
  dateAfter,
  freeSeats,
  hallOf,
  seatIds,
  seatRows,
  ticketFacts,
} from "./seats.ts";
import type { Store } from "./store.ts";

/** 작업 지식이 극장별 예매라고 적은 주소와 같은 경로다. */
export const THEATERS = "/cnm/movieBook/cinema";
/** 관람 구분마다 고를 수 있는 가장 많은 인원이다. */
const MOST = 4;

export function moviesScreen(mall: Mall, { products }: Catalog): string {
  const names = [...new Set(products.map((one) => one.name))];
  return page(
    mall,
    "영화 목록",
    html`<ul>
        ${names.map(
          (name) =>
            html`<li>
              <a href="${THEATERS}?movie=${encodeURIComponent(name)}"
                >${name}</a
              >
            </li>`,
        )}
      </ul>
      <p><a href="${THEATERS}">극장별 예매</a></p>`,
  );
}

/** 극장을 고르면 날짜가, 날짜마다 상영관별 회차가 보인다. */
export function showtimesScreen(
  mall: Mall,
  store: Store,
  query: URLSearchParams,
): string {
  const { catalog } = store.view();
  const movie = query.get("movie") ?? "";
  const theater = query.get("theater") ?? "";
  const day = Number(query.get("day") ?? 0);
  const shown = catalog.products.filter((one) => one.name.includes(movie));
  const to = (one: Record<string, string>) =>
    `${THEATERS}?${new URLSearchParams({ ...(movie && { movie }), ...one })}`;
  const tab = (href: string, name: string, on: boolean) =>
    html`<a href="${href}" aria-current="${on ? "true" : "false"}">${name}</a>`;
  const last = Math.max(...catalog.products.map((one) => one.showing!.day));
  const listed = shown
    .filter((one) => one.seller === theater && one.showing!.day === day)
    .sort((one, other) =>
      one.showing!.startsAt.localeCompare(other.showing!.startsAt),
    );
  return page(
    mall,
    movie || "극장별 예매",
    html`<nav aria-label="극장">
        ${catalog.sellers.map((one) =>
          tab(to({ theater: one.id }), one.name, one.id === theater),
        )}
      </nav>
      ${
        theater
          ? html`<nav aria-label="날짜">
                ${[...Array(last + 1).keys()].map((one) =>
                  tab(
                    to({ theater, day: String(one) }),
                    dateAfter(store.openedAt, one),
                    one === day,
                  ),
                )}
              </nav>
              <ul>
                ${listed.map((one) => showingRow(catalog, one))}
              </ul>
              ${listed.length === 0 && html`<p>예매할 수 있는 회차가 없습니다.</p>`}`
          : html`<p>극장을 고르면 날짜와 회차가 보입니다.</p>`
      }`,
  );
}

export const showingName = (catalog: Catalog, product: Product): string => {
  const { name, kind } = hallOf(catalog, product);
  return `${product.showing!.startsAt} ${name} ${kind}`;
};

export const prices = (product: Product): string =>
  product.variants
    .map((one) => {
      const kind = product.options[0]!.values.find(
        ({ id }) => id === one.options[0],
      )!;
      return `${kind.name} ${won(variantPrice(product, one))}`;
    })
    .join(" · ");

function showingRow(catalog: Catalog, product: Product): Html {
  const name = showingName(catalog, product);
  const free = freeSeats(catalog, product).length;
  const all = seatIds(hallOf(catalog, product)).length;
  return html`<li>
    ${product.name}<br />
    ${free > 0 ? html`<a href="/products/${product.id}">${name}</a>` : name}<br />
    ${free > 0 ? `남은 자리 ${free}석 / 전체 ${all}석` : "매진"} ·
    ${prices(product)}
  </li>`;
}

export function seatsScreen(
  mall: Mall,
  store: Store,
  product: Product,
): string {
  const { catalog } = store.view();
  const facts = ticketFacts(catalog, store.openedAt, {
    lines: [
      {
        product: product.id,
        options: product.variants[0]!.options,
        quantity: 1,
      },
    ],
  });
  const hall = hallOf(catalog, product);
  const free = freeSeats(catalog, product);
  const map = (seat: (id: string, special: boolean) => Html) =>
    html`<span class="screen">스크린</span>${seatRows(hall).map(
        ({ name, seats }) =>
          html`<span class="row"
            ><span>${name}줄</span>${seats.map(
              ({ id, special, afterAisle }) => [
                afterAisle && html`<span class="aisle">통로</span>`,
                seat(id, special),
              ],
            )}</span
          >`,
      )}`;
  return page(
    mall,
    product.name,
    html`<p>${facts.극장} · ${facts.상영관} · ${facts["상영 시각"]}</p>
      <p>${prices(product)}</p>
      <div data-seating="${product.id}">
        ${product.options[0]!.values.map(
          ({ id, name }) =>
            html`<fieldset>
              <legend>${name}</legend>
              ${[...Array(MOST + 1).keys()].map(
                (count) =>
                  html`<button
                    type="button"
                    data-people="${id}"
                    value="${count}"
                    aria-label="${name} ${count}명"
                  >
                    ${count}명
                  </button>`,
              )}
            </fieldset>`,
        )}
        <h2>좌석</h2>
        <button
          type="button"
          class="map"
          data-small
          aria-label="좌석도 크게 보기"
        >
          ${map((id) => html`<i data-spot="${id}" class="${!free.includes(id) && "sold"}">${id}</i>`)}
        </button>
        <div data-picked>${pickedPart(store, product.id)}</div>
        <button
          type="button"
          class="primary"
          data-order="${at("order", "/sheet")}"
        >
          예매하기
        </button>
        <dialog class="map" aria-label="좌석 선택">
          <h2>좌석 선택</h2>
          <p>특별석은 이름에 적혀 있고, 팔린 자리는 누를 수 없습니다.</p>
          ${map(
            (id, special) =>
              html`<button
                type="button"
                data-seat="${id}"
                aria-label="${id}${special && " 특별석"}${!free.includes(id) && " 팔림"}"
                class="${special && "special"}"
                ${!free.includes(id) && "disabled"}
              >
                ${id}
              </button>`,
          )}
          <p role="alert"></p>
          <button type="button" class="primary" data-close>
            좌석 선택 완료
          </button>
        </dialog>
      </div>`,
  );
}

/** 고른 인원과 좌석, 합계다. `data-state` 는 서버가 받은 것이고 단추의 눌림을 이것으로 그린다. */
export function pickedPart(store: Store, id: string): Html {
  const { catalog, lines, seats, quote } = store.view();
  const own = lines.filter((one) => one.product === id);
  const people = own.reduce((sum, { quantity }) => sum + quantity, 0);
  const picked = own.length > 0 ? seats : [];
  const state = {
    people: Object.fromEntries(
      own.map(({ options, quantity }) => [options[0], quantity]),
    ),
    seats: picked,
    ready: people > 0 && picked.length === people,
  };
  if (!quote || own.length === 0)
    return html`<div data-state="${JSON.stringify(state)}"></div>`;
  const facts = ticketFacts(catalog, store.openedAt, { lines: own, seats });
  return html`<div data-state="${JSON.stringify(state)}">
    <p>인원 ${facts.인원} · 좌석 ${facts.좌석 || "고르지 않음"}</p>
    ${ticketAmounts(quote)}
  </div>`;
}
