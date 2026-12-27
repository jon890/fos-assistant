import type { Home, Traits } from "./traits.ts";

/** 점이 모이는 집의 모양과 점마다의 색을 정하는 셈이다. 자리는 가운데가 0, 바깥 끝이 1 이다. */

export const clamp = (value: number, low: number, high: number) =>
  Math.min(high, Math.max(low, value));
export const mix = (from: number, to: number, share: number) =>
  from + (to - from) * share;

const circle = (x: number, y: number, cx: number, cy: number, r: number) =>
  Math.hypot(x - cx, y - cy) - r;

/** 두 모양을 부드럽게 이어 붙인다 */
function join(left: number, right: number, soft: number): number {
  const share = clamp(0.5 + (0.5 * (right - left)) / soft, 0, 1);
  return mix(right, left, share) - soft * share * (1 - share);
}

/** 집 가장자리까지의 거리다. 음수면 안쪽이다 */
const HOME_EDGE: Record<Home, (x: number, y: number) => number> = {
  round: (x, y) => Math.hypot(x, y) - 0.96,
  bun: (x, y) => {
    const high = (y - 0.25) / (y < 0.25 ? 1.02 : 0.52);
    const far = Math.abs(x / 0.98) ** 2.5 + Math.abs(high) ** 2.5;
    return far ** 0.4 - 0.96;
  },
  drop: (x, y) =>
    join(
      circle(x, y, 0, 0.24, 0.72),
      Math.max(Math.abs(x) * 0.88 + (-y - 0.95) * 0.48, y - 0.2),
      0.12,
    ),
  clover: (x, y) =>
    join(
      join(circle(x, y, -0.42, 0.2, 0.52), circle(x, y, 0.42, 0.2, 0.52), 0.1),
      join(circle(x, y, 0, -0.42, 0.52), circle(x, y, 0, 0.1, 0.5), 0.1),
      0.1,
    ),
  cloud: (x, y) =>
    join(
      join(
        circle(x, y, -0.48, 0.24, 0.46),
        circle(x, y, 0.5, 0.26, 0.44),
        0.08,
      ),
      join(
        circle(x, y, -0.1, -0.2, 0.6),
        Math.max(Math.abs(x) - 0.6, Math.abs(y - 0.35) - 0.36),
        0.1,
      ),
      0.08,
    ),
  ears: (x, y) =>
    Math.min(
      circle(x, y / 0.92, 0, 0.26, 0.76),
      Math.max(Math.abs(Math.abs(x) - 0.5) * 1.5 + (-y - 0.96) * 0.62, y),
    ),
  house: (x, y) =>
    Math.max(Math.abs(x) - 0.82, y - 0.9, Math.abs(x) * 0.62 - y * 0.78 - 0.76),
  gourd: (x, y) =>
    join(circle(x, y, 0, 0.32, 0.65), circle(x, y, 0, -0.5, 0.45), 0.12),
  star: (x, y) =>
    Math.hypot(x, y - 0.04) - 0.79 - 0.17 * Math.cos(Math.atan2(x, -y) * 5),
  leaf: (x, y) => {
    const along = (x + y) * Math.SQRT1_2;
    const across = (x - y) * Math.SQRT1_2;
    return Math.max(
      Math.hypot(along, across) - 0.98,
      Math.abs(across) + along * along * 0.32 - 0.8,
    );
  },
};

export const homeEdge = (home: Home, x: number, y: number) =>
  HOME_EDGE[home](x, y);

/** 집마다 눈을 두는 높이다. 위가 좁은 집은 눈을 내린다 */
export const EYE_HEIGHT: Record<Home, number> = {
  round: 0,
  bun: 0.12,
  drop: 0.26,
  clover: 0.12,
  cloud: 0.1,
  ears: 0.2,
  house: 0.12,
  gourd: 0.32,
  star: 0.02,
  leaf: 0,
};

const WEAVE = [0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5];
const wrap = (value: number, size: number) => ((value % size) + size) % size;

function lightness({ rule, side, phase }: Traits, x: number, y: number) {
  switch (rule) {
    case "sky":
      return 0.5 - y * 0.85;
    case "slant":
      return 0.5 - (x * side + y) * 0.6;
    case "patch":
      return (
        0.5 + 0.9 * Math.sin(x * 3.1 + phase) * Math.cos(y * 2.7 + phase * 1.7)
      );
    case "rim":
      return Math.hypot(x, y) > 0.7 ? 0.95 : 0.05;
    case "half":
      return x * side + y * 0.25 > 0 ? 1 : 0;
    default:
      return 1.12 - Math.hypot(x + 0.12, y + 0.2) * 1.15;
  }
}

/** 점 하나가 밝은 실인지다. 두 색을 섞지 않고 번갈아 심는다. `column` 과 `row` 는 격자의 칸이다 */
export function isPale(
  traits: Traits,
  x: number,
  y: number,
  column: number,
  row: number,
): boolean {
  if (traits.rule === "rows") return wrap(row, 3) === 0;
  const order = WEAVE[wrap(row, 4) * 4 + wrap(column, 4)];
  return lightness(traits, x, y) > (order + 0.5) / 16;
}
