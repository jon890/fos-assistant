import { aroundHead, type Frame } from "./pose.ts";
import {
  band,
  fill,
  leaf,
  line,
  type Mark,
  mix,
  onBody,
  open,
  oval,
  place,
  poly,
  skin,
  spotAt,
  TURN,
} from "./print.ts";
import type { Traits } from "./traits.ts";

/** 이름마다 다른 무늬, 등과 머리의 장식, 걸친 것이다. 모두 몸의 등뼈를 따라 놓는다. */

/** 0 이상 1 미만을 고르게 흩는다 */
const spread = (at: number, from = 0) => (at * 0.618 + from) % 1;
const each = <Value>(count: number, make: (at: number) => Value) =>
  Array.from({ length: count }, (_, at) => make(at));

type Coat = (frame: Frame, traits: Traits) => Mark[];

const PATTERNS: Record<Traits["pattern"], Coat> = {
  bands: ({ spine }, { scatter }) =>
    each(5, (at) => {
      const along = mix(0.04, 0.68, at / 4);
      const low = -0.2 - scatter[at] * 0.5;
      const [topX, topY] = onBody(spine, along, 0.9);
      const [endX, endY] = onBody(spine, along, low);
      return fill(
        "over",
        band(
          [
            [topX, topY, 2],
            [(topX + endX) / 2 - 1, (topY + endY) / 2, 1.8],
            [endX, endY, 0.6],
          ],
          3,
        ),
      );
    }),
  spots: ({ spine }, { scatter }) => [
    fill(
      "over",
      each(8, (at) => {
        const [x, y] = onBody(
          spine,
          mix(0, 0.66, (at + 0.3) / 8),
          spread(at, scatter[0]) * 1.4 - 0.6,
        );
        return oval(x, y, 2.6 + scatter[at] * 2);
      }).join(""),
    ),
  ],
  scales: ({ spine }) => [
    line(
      "over",
      each(6, (at) =>
        [-0.5, 0.1, 0.65].map((across, row) => {
          const along = mix(0.02, 0.64, (at + (row % 2) * 0.5) / 6);
          const r = spotAt(spine, along).r * 0.2;
          const [x, y] = onBody(spine, along, across);
          return `M${(x - r).toFixed(1)} ${(y - r * 0.4).toFixed(1)}q${r.toFixed(1)} ${(r * 1.7).toFixed(1)} ${(r * 2).toFixed(1)} 0`;
        }),
      )
        .flat()
        .join(""),
      1.8,
    ),
  ],
  dip: ({ spine }) => [fill("over", skin(spine.slice(0, 9)))],
  strokes: ({ spine }) => [
    line(
      "over",
      each(11, (at) => {
        const along = mix(0.02, 0.66, at / 11);
        const [x, y] = onBody(spine, along, spread(at) * 1.5 - 0.7);
        const { angle } = spotAt(spine, along);
        const [dx, dy] = [Math.cos(angle + 0.5), Math.sin(angle + 0.5)];
        return open([
          [x - dx * 3, y - dy * 3],
          [x + dx * 3, y + dy * 3],
        ]);
      }).join(""),
      2,
    ),
  ],
  saddle: ({ spine }) => [
    fill(
      "over",
      poly([
        ...[0, 0.12, 0.24, 0.36, 0.48, 0.6].map((along) =>
          onBody(spine, along, 0.98),
        ),
        ...[0.5, 0.36, 0.22, 0.1].map((along) => onBody(spine, along, -0.1)),
      ]),
    ),
  ],
  net: ({ spine }) => [
    line(
      "over",
      each(5, (at) =>
        [1, -1].map((way) =>
          open(
            each(5, (step) =>
              onBody(
                spine,
                mix(0.02, 0.5, at / 4) + step * 0.045,
                way * (step / 2 - 1) * 0.92,
              ),
            ),
          ),
        ),
      )
        .flat()
        .join(""),
      1.4,
    ),
  ],
  moons: ({ spine }) => [
    fill(
      "over",
      each(6, (at) => {
        const [x, y] = onBody(
          spine,
          mix(0.03, 0.64, (at + 0.4) / 6),
          at % 2 ? 0.5 : -0.25,
        );
        return `M${(x + 1).toFixed(1)} ${(y - 4).toFixed(1)}a4 4 0 1 1-3 7a4.600 4.600 0 0 0 3-7z`;
      }).join(""),
    ),
  ],
  freckles: ({ spine }, { scatter }) => [
    fill(
      "over",
      each(18, (at) => {
        const [x, y] = onBody(
          spine,
          mix(0, 0.68, at / 18),
          spread(at, 0.3) * 1.7 - 0.8,
        );
        return oval(x, y, 1.1 + scatter[at % 12] * 0.7);
      }).join(""),
    ),
  ],
};

export const patternMarks: Coat = (frame, traits) =>
  PATTERNS[traits.pattern](frame, traits);

/** 큰 자리에서만 보이는 판화의 망점이다. 배 쪽으로 갈수록 굵다 */
export function halftoneMarks({ spine, box }: Frame): Mark[] {
  const [left, top, right, bottom] = box;
  const step = 3.4;
  const sizes = [1, 1.6, 2.2];
  const dots = sizes.map(() => "");
  for (let row = 0; top + row * step < bottom; row++)
    for (let column = 0; left + column * step < right; column++) {
      const x = left + (column + (row % 2) / 2) * step;
      const y = top + row * step;
      const deep =
        (x - left) / (right - left) + ((y - top) / (bottom - top)) * 1.7;
      const size = Math.min(2, Math.floor((deep - 1.55) / 0.3));
      const inside = spine.some(
        (spot) => Math.hypot(spot.x - x, spot.y - y) < spot.r - 1,
      );
      if (size >= 0 && inside)
        dots[size] += `M${x.toFixed(1)} ${y.toFixed(1)}h.01`;
    }
  return dots
    .map((d, at) => line("over", d, sizes[at]))
    .filter((mark) => mark.kind === "line" && mark.d !== "");
}

/** 등에 난 돛, 열매, 털, 날개다 */
export const backMarks: Coat = ({ spine }, { back }) => {
  if (back === "none") return [];
  const root = (along: number, across: number, marks: Mark[], turn = 0) => {
    const [x, y] = onBody(spine, along, across);
    return place(x, y, spotAt(spine, along).angle + Math.PI + turn, 1, marks);
  };
  if (back === "wing") {
    const [x, y] = onBody(spine, 0.34, 0.45);
    return each(4, (at) =>
      place(x, y, 0.55 + at * 0.33, 1.2, [
        fill("point", leaf(25 - at * 2.5, 5)),
      ]),
    );
  }
  return each(5, (at) => {
    const high = 12 * (0.55 + 0.6 * Math.sin(((at + 0.8) / 5.6) * Math.PI));
    const marks = {
      sail: [fill("point", `M-5.600 1L.8 ${(-high).toFixed(1)}L5.600 1Z`)],
      tufts: [fill("dark", leaf(high, 3.4))],
      buds: [
        line("dark", `M0 2V${(-high * 0.7).toFixed(1)}`, 1.9),
        fill("point", oval(0, -high * 0.78, 3.2)),
      ],
    }[back];
    return root(mix(0.06, 0.58, at / 4), 0.8, marks);
  });
};

type Sprig = [angle: number, far: number, marks: Mark[]];

const CROWNS: Record<Traits["crown"], () => Sprig[]> = {
  ears: () => [
    [
      -0.42,
      0.62,
      [
        fill(
          "dark",
          band([
            [0, 4, 2.6],
            [-1.5, -7, 3.6],
            [-0.5, -17, 1.6],
          ]),
        ),
      ],
    ],
    [
      0.38,
      0.62,
      [
        fill(
          "body",
          band([
            [0, 4, 3],
            [1.5, -8, 4.3],
            [5, -19, 1.8],
          ]),
        ),
        fill(
          "point",
          band([
            [0.5, 0, 1],
            [1.8, -8, 2.1],
            [4, -15, 0.7],
          ]),
        ),
      ],
    ],
  ],
  roundears: () => [
    [-0.75, 0.95, [fill("dark", oval(0, 0, 5))]],
    [
      0.72,
      0.95,
      [fill("body", oval(0, 0, 6.2)), fill("point", oval(0, 0, 3.2))],
    ],
  ],
  horns: () => [
    [
      -0.4,
      0.8,
      [
        fill(
          "dark",
          band([
            [0, 3, 2.6],
            [-3, -5, 2],
            [-1, -12, 0.6],
          ]),
        ),
      ],
    ],
    [
      0.42,
      0.8,
      [
        fill(
          "point",
          band([
            [0, 3, 3.2],
            [4, -5, 2.5],
            [2, -14, 0.7],
          ]),
        ),
      ],
    ],
  ],
  antlers: () =>
    [-1, 1].map((side): Sprig => [
      side * 0.4,
      0.8,
      [
        line(
          "dark",
          open([
            [0, 3],
            [side * 3, -6],
            [side * 1.5, -13],
            [side * 4, -18],
          ]) +
            open([
              [side * 3, -6],
              [side * 9, -10],
            ]),
          2.6,
        ),
        fill("point", oval(side * 9.3, -10.6, 2.2)),
      ],
    ]),
  crest: () =>
    each(4, (at): Sprig => [
      mix(-0.45, 0.85, at / 3),
      0.75,
      [fill("point", leaf(15 - Math.abs(at - 1.5) * 2, 4.2))],
    ]),
  sprout: () => [
    [
      0.08,
      0.9,
      [
        line("dark", "M0 3L.5-7", 2.3),
        place(0.5, -6, -0.95, 1, [fill("point", leaf(12, 5))]),
        place(0.5, -6, 0.9, 1, [fill("point", leaf(14, 5.6))]),
      ],
    ],
  ],
  feelers: () => [
    [
      -0.3,
      0.85,
      [
        line("dark", "M0 2Q-1-9-7-13", 2),
        fill("point", oval(-7.5, -13.5, 3.4)),
      ],
    ],
    [
      0.3,
      0.85,
      [line("dark", "M0 2Q0-11 7-16", 2), fill("point", oval(7.5, -16.5, 3.8))],
    ],
  ],
  // 버섯 갓은 머리 앞을 덮어 face.ts 가 그린다.
  cap: () => [],
  petals: () =>
    each(9, (at): Sprig => [
      (at / 9) * TURN + 0.2,
      0.78,
      [fill("point", leaf(10.5, 4.6))],
    ]),
  tuft: () =>
    each(4, (at): Sprig => [
      -0.25 + at * 0.24,
      0.85,
      [
        fill(
          "dark",
          band(
            [
              [0, 3, 2.2],
              [1 + at, -5, 1.9],
              [4 + at * 0.6, -9 - (at % 2) * 3, 0.6],
            ],
            4,
          ),
        ),
      ],
    ]),
};

/** 머리 뒤에 난 귀, 뿔, 새싹이다. 엎드리면 함께 눕는다 */
export const crownMarks: Coat = (frame, { crown, crownSize }) => {
  const size = ((crownSize * frame.head.r) / 13) * 0.95;
  const droop = frame.pose.eye === "hurt" ? 0.75 : 0;
  return CROWNS[crown]().map(([angle, far, marks]) => {
    const [x, y] = aroundHead(frame, angle, far);
    return place(x, y, (angle + frame.pose.tilt) * 0.9 + droop, size, marks);
  });
};

const WEARS: Record<Traits["wear"], Coat> = {
  none: () => [],
  // 양말은 다리와 함께 creature.ts 가 그린다.
  socks: () => [],
  scarf: ({ spine }) => {
    const [x, y] = onBody(spine, 0.7, 0.5);
    return [
      line(
        "point",
        open([onBody(spine, 0.7, 0.9), onBody(spine, 0.7, -0.9)]),
        6.4,
      ),
      fill(
        "point",
        band([
          [x, y, 1.8],
          [x + 4, y + 6, 2.9],
          [x + 2.5, y + 14, 3.3],
        ]),
      ),
    ];
  },
  bell: ({ spine }) => {
    const from = onBody(spine, 0.7, 0.95);
    const to = onBody(spine, 0.7, -0.95);
    const [x, y] = [mix(from[0], to[0], 0.6), mix(from[1], to[1], 0.6) + 4];
    return [
      line("point", open([from, to]), 3.4),
      fill("point", oval(x, y, 4.2)),
      fill("dark", oval(x, y + 1, 1.4)),
    ];
  },
  rug: ({ spine }) => {
    const [x, y] = onBody(spine, 0.3, 0.5);
    return [
      fill(
        "point",
        poly([
          ...[0.18, 0.24, 0.3, 0.36, 0.42].map((along) =>
            onBody(spine, along, 1),
          ),
          ...[0.42, 0.3, 0.18].map((along) => onBody(spine, along, -0.05)),
        ]),
      ),
      place(x, y, 0, 1.3, [fill("dark", "M-3.400 0L0-3.400L3.400 0L0 3.400Z")]),
    ];
  },
  satchel: ({ spine }) => {
    const [x, y] = onBody(spine, 0.3, -0.35);
    return [
      line("dark", open([onBody(spine, 0.52, 0.95), [x, y]]), 2),
      place(x, y, 0.06, 1.3, [
        fill(
          "point",
          "M-7-3.500h14v8.500q0 2.500-2.500 2.500h-9q-2.500 0-2.500-2.500Z",
        ),
        fill("dark", "M-7-3.500h14v2.200q-7 6.200-14 0Z"),
      ]),
    ];
  },
};

export const wearMarks: Coat = (frame, traits) =>
  WEARS[traits.wear](frame, traits);
