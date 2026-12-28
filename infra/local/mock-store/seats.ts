// 상영관의 좌석과 회차를 읽는 한 곳이다. 엔진과 자료 검사, 화면, 실행기가 함께 쓴다.
import type { Line } from "./amounts.ts";
import type { Catalog, Hall, Product } from "./data.ts";

export type Seat = { id: string; special: boolean; afterAisle: boolean };

/** 줄마다의 좌석이다. 번호는 통로를 건너뛰고 이어서 센다. */
export function seatRows({ rows }: Hall): { name: string; seats: Seat[] }[] {
  return rows.map((row, index) => {
    const name = String.fromCharCode(65 + index);
    const seats = [...row.matchAll(/( ?)([os])/g)].map(
      ([, aisle, kind], at) => ({
        id: `${name}${at + 1}`,
        special: kind === "s",
        afterAisle: aisle === " ",
      }),
    );
    return { name, seats };
  });
}

export const seatIds = (hall: Hall): string[] =>
  seatRows(hall).flatMap(({ seats }) => seats.map((one) => one.id));

export const hallOf = (catalog: Catalog, product: Product): Hall =>
  catalog.halls!.find((one) => one.id === product.showing!.hall)!;

/** 지금 고를 수 있는 좌석이다. */
export const freeSeats = (catalog: Catalog, product: Product): string[] =>
  seatIds(hallOf(catalog, product)).filter(
    (one) => !product.showing!.sold.includes(one),
  );

/** 가게를 연 날에서 `day` 일 뒤의 날짜다. */
export const dateAfter = (openedAt: Date, day: number): string =>
  new Date(openedAt.getTime() + day * 86_400_000).toLocaleDateString("ko-KR", {
    ...{ timeZone: "Asia/Seoul", year: "numeric", month: "long" },
    ...{ day: "numeric", weekday: "short" },
  });

/** 예매 한 건을 알아볼 이름과 값이다. 주문서와 내역, 비서에게 할 부탁이 같은 말을 쓴다. */
export function ticketFacts(
  catalog: Catalog,
  openedAt: Date,
  { lines, seats = [] }: { lines: Line[]; seats?: string[] },
) {
  const product = catalog.products.find((one) => one.id === lines[0]!.product)!;
  const hall = hallOf(catalog, product);
  const { day, startsAt } = product.showing!;
  const kindOf = ([id]: string[]) =>
    product.options[0]!.values.find((one) => one.id === id)!.name;
  return {
    작품: product.name,
    극장: catalog.sellers.find((one) => one.id === product.seller)!.name,
    상영관: `${hall.name} ${hall.kind}`,
    "상영 시각": `${dateAfter(openedAt, day)} ${startsAt}`,
    인원: lines
      .map(({ options, quantity }) => `${kindOf(options)} ${quantity}명`)
      .join(", "),
    좌석: seats.join(", "),
  };
}
