import {
  fill,
  leaf,
  line,
  type Mark,
  open,
  oval,
  place,
  poly,
  TURN,
} from "./print.ts";
import type { Traits } from "./traits.ts";

/** 꼬리로 쥐는 물건과 상태마다의 소품이다. 쥐는 자리가 0, 0 이고 위로 자란다. */

const stem = (top: number) =>
  line(
    "dark",
    open([
      [0, 3],
      [0, top],
    ]),
    1.8,
  );

const ITEMS: Record<Traits["item"], () => Mark[]> = {
  key: () => [
    line("point", oval(0, -13.5, 4), 3),
    line("point", "M0-9V4M0 3H4.500M0-1.500H3.600", 2.6),
  ],
  lantern: () => [
    line("dark", "M0 1Q8-2 8 5", 1.6),
    fill("point", "M4 5H12L14 9V15L12 19H4L2 15V9Z"),
    fill("dark", "M3.500 4h9v2.500h-9zM3.500 17.500h9V20h-9z"),
    fill("paper", oval(8, 12, 2, 3.2)),
  ],
  flower: () => [
    stem(-11),
    ...[0, 1, 2, 3, 4].map((at) =>
      place(0, -13, (at / 5) * TURN, 1, [fill("point", oval(0, -4.6, 3, 4))]),
    ),
    fill("dark", oval(0, -13, 2.6)),
    place(0, -3, 1, 1, [fill("dark", leaf(7, 2.6))]),
  ],
  cup: () => [
    line("point", "M7-8.500q5 0 4 3.500t-5.500 2.500", 2),
    fill("point", "M-8-11H8Q8-1 2.500-1H-2.500Q-8-1-8-11Z"),
    fill("dark", oval(0, -11, 8, 1.9)),
  ],
  umbrella: () => [
    line("dark", "M0 3V-15", 1.7),
    fill(
      "point",
      "M-13-11C-12-20-6-24 0-24S12-20 13-11Q9.700-14 6.500-11Q3.200-14 0-11Q-3.200-14-6.500-11Q-9.700-14-13-11Z",
    ),
    line("dark", "M0-24Q-6-19-6.500-11M0-24Q6-19 6.500-11", 1),
  ],
  moon: () => [
    stem(-6),
    place(0, -13, 0.3, 1, [
      fill(
        "point",
        "M3-8.500A8.800 8.800 0 1 0 8 4A7.200 7.200 0 0 1 3-8.500Z",
      ),
    ]),
  ],
  leaf: () => [
    place(0, 2, 0.2, 1, [
      fill("point", leaf(23, 9)),
      line("dark", "M0 2V-18M0-6L4.500-10M0-6L-4.500-10", 1.4),
    ]),
  ],
  candle: () => [
    fill("dark", "M-6 1H6L4.500 4H-4.500Z"),
    fill("body", "M-2.800-9H2.800V1H-2.800Z"),
    place(0, -9.5, 0, 1, [fill("point", leaf(10.5, 4))]),
  ],
  bird: () => [
    fill(
      "point",
      "M-9-7C-8-12-2-13 .5-9C4-8 8-6 11-9C10-1 4 2-1 1C-6 .5-7-3-6-6Z",
    ),
    fill("dark", oval(-3.6, -8.2, 1.4)),
    fill("dark", "M0-6C3-7 6-5 7-3C4-1 1-1.500 0-6Z"),
  ],
  fish: () => [
    line("dark", "M0 2V-6", 1.6),
    place(0, -11, 0, 1, [
      fill("point", "M-10 0C-6-7 3-7 6-1L11-5V5L6 1C3 7-6 7-10 0Z"),
      fill("dark", oval(-5.5, -1, 1.5)),
    ]),
  ],
  berry: () => [
    line("dark", "M0 2Q0-7 4-13M1-6Q-3-9-5-12", 1.7),
    fill("point", oval(5, -15, 4.6)),
    fill("point", oval(-5.5, -13.5, 3.8)),
    place(4, -9, 1.5, 1, [fill("dark", leaf(8, 2.8))]),
  ],
  kite: () => [
    line("dark", "M0 2Q-2-3 1-6", 1.6),
    place(2, -13, 0.35, 1, [
      fill("point", "M0-12L8-2L0 9L-8-2Z"),
      fill("dark", "M0-12L8-2H0Z"),
    ]),
  ],
};

export const itemMarks = (item: Traits["item"]) => ITEMS[item]();

export const hammerMarks = (): Mark[] => [
  fill("dark", "M-2 4.500V-17H2V4.500Z"),
  fill("point", "M-8-26H7Q11-26 13-19.500H7V-14.500H-8Z"),
  fill("dark", "M-9-26H-4.500V-14.500H-9Z"),
];

/** 망치로 두드리는 말뚝이다 */
export const pegMarks = (): Mark[] => [
  fill("point", "M-3-15H3L1.800-4H-1.800Z"),
  fill("dark", "M-10 0L-8.500-7H8.500L10 0Z"),
];

export const askMarks = (): Mark[] => [
  fill(
    "point",
    "M-13-25Q-13-31-6-31H7Q14-31 14-25V-14Q14-8 7-8H3L-.5-1L-3.500-8H-6Q-13-8-13-14Z",
  ),
  line(
    "dark",
    "M-3.800-22.200C-3.500-27.500 5-27.500 4.800-22.200C4.700-19 .5-19 .5-16.300",
    3.2,
  ),
  fill("dark", oval(0.5, -11.7, 2)),
];

/** 가운데가 0, 0 인 화면이다. 글줄은 화면을 보는 동안 위로 흐른다 */
export const pageMarks = (): Mark[] => [
  fill("paper", "M-22.500-16.500h45v33h-45z"),
  {
    kind: "group",
    moves: "hatch-scroll",
    marks: [
      fill("body", "M-17-3h14v11h-14z"),
      fill(
        "point",
        "M1-3h16v3.500h-16zM1 4.500h12v3.500h-12zM-17 11h30v3h-30z",
      ),
    ],
  },
  fill("dark", "M-22.500-16.500h45v9h-45z"),
  line("dark", "M-22.500-16.500h45v33h-45z", 2.4),
];

/** 등 뒤에서 터지는 햇살이다 */
export function burstMarks(): Mark[] {
  const rays = 11;
  const points = Array.from({ length: rays * 2 }, (_, at) => {
    const angle = (at / (rays * 2)) * TURN;
    const far = at % 2 ? 33 : 50;
    return [Math.cos(angle) * far, Math.sin(angle) * far];
  });
  return [fill("point", poly(points))];
}
