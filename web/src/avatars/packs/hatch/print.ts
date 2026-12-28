import type { Joint } from "./traits.ts";

/** 알콩을 찍는 색판과 모양 도구다. 자리는 가로와 세로 100 이고 발이 닿는 바닥이 90 이다. */

/** 색판이다. `over` 는 몸 위에 어두운 색을 겹쳐 찍은 색이다 */
export type Ink = "body" | "dark" | "point" | "paper" | "over";

/** 그림 조각 하나다. 묶음은 자리(`at`)나 움직임(`moves`)을 갖는다 */
export type Mark =
  | { kind: "fill"; ink: Ink; d: string }
  | { kind: "line"; ink: Ink; d: string; width: number }
  | { kind: "group"; at?: string; moves?: string; marks: Mark[] };

export type Spot = {
  x: number;
  y: number;
  r: number;
  /** 나아가는 방향이다 */
  angle: number;
};

export const TURN = Math.PI * 2;
export const mix = (from: number, to: number, share: number) =>
  from + (to - from) * share;
const n = (value: number) => Number(value.toFixed(2));

export const fill = (ink: Ink, d: string): Mark => ({ kind: "fill", ink, d });
export const line = (ink: Ink, d: string, width: number): Mark => ({
  kind: "line",
  ink,
  d,
  width,
});

/** 옮기고, 돌리고, 키운 묶음이다 */
export function place(
  x: number,
  y: number,
  angle: number,
  size: number,
  marks: Mark[],
): Mark {
  const turn = angle ? ` rotate(${n((angle * 180) / Math.PI)})` : "";
  const scale = size === 1 ? "" : ` scale(${Number(size.toFixed(2))})`;
  return {
    kind: "group",
    at: `translate(${n(x)} ${n(y)})${turn}${scale}`,
    marks,
  };
}

/** 한 점을 중심으로 움직이는 묶음이다. 안쪽 조각은 제자리의 좌표를 그대로 쓴다 */
export function movable(
  moves: string,
  [x, y]: readonly [number, number],
  marks: Mark[],
): Mark {
  return place(x, y, 0, 1, [
    { kind: "group", moves, marks: [place(-x, -y, 0, 1, marks)] },
  ]);
}

export function oval(x: number, y: number, rx: number, ry = rx): string {
  return `M${n(x - rx)} ${n(y)}a${n(rx)} ${n(ry)} 0 1 1 ${n(rx * 2)} 0a${n(rx)} ${n(ry)} 0 1 1 ${n(-rx * 2)} 0z`;
}

export function open(points: readonly (readonly number[])[]): string {
  return points
    .map(([x, y], at) => `${at ? "L" : "M"}${n(x)} ${n(y)}`)
    .join("");
}
export const poly = (points: readonly (readonly number[])[]) =>
  `${open(points)}z`;

/** 뿌리가 0, 0 이고 위로 자라는 잎이다 */
export function leaf(length: number, width: number): string {
  return `M0 0C${n(-width)} ${n(-length * 0.3)} ${n(-width * 0.8)} ${n(-length * 0.75)} 0 ${n(-length)}C${n(width * 0.8)} ${n(-length * 0.75)} ${n(width)} ${n(-length * 0.3)} 0 0z`;
}

function curve(points: readonly Joint[], at: number, axis: 0 | 1 | 2): number {
  const from = Math.min(points.length - 2, Math.floor(at));
  const t = at - from;
  const value = (index: number) =>
    points[Math.min(points.length - 1, Math.max(0, index))][axis];
  const [a, b, c, d] = [-1, 0, 1, 2].map((step) => value(from + step));
  return (
    0.5 *
    (2 * b +
      (c - a) * t +
      (2 * a - 5 * b + 4 * c - d) * t ** 2 +
      (3 * b - a - 3 * c + d) * t ** 3)
  );
}

/** 마디를 부드럽게 이은 끈이다. 몸, 꼬리, 다리, 귀를 모두 이것으로 만든다 */
export function ribbon(points: readonly Joint[], steps: number): Spot[] {
  const spots = Array.from({ length: steps + 1 }, (_, step) => {
    const at = (step / steps) * (points.length - 1);
    return {
      x: curve(points, at, 0),
      y: curve(points, at, 1),
      r: Math.max(0.3, curve(points, at, 2)),
    };
  });
  return spots.map((spot, step) => {
    const before = spots[Math.max(0, step - 1)];
    const after = spots[Math.min(steps, step + 1)];
    return {
      ...spot,
      angle: Math.atan2(after.y - before.y, after.x - before.x),
    };
  });
}

/** 끈의 살이다. 동그라미와 그 사이를 메우는 사각형을 같은 방향으로 그려 겹친 자리가 비지 않는다 */
export function skin(spots: readonly Spot[]): string {
  const bridges = spots.slice(1).map((to, at) => {
    const from = spots[at];
    const angle = Math.atan2(to.y - from.y, to.x - from.x) - Math.PI / 2;
    const [x, y] = [Math.cos(angle), Math.sin(angle)];
    return poly([
      [from.x + x * from.r, from.y + y * from.r],
      [to.x + x * to.r, to.y + y * to.r],
      [to.x - x * to.r, to.y - y * to.r],
      [from.x - x * from.r, from.y - y * from.r],
    ]);
  });
  return [...spots.map(({ x, y, r }) => oval(x, y, r)), ...bridges].join("");
}

export const band = (points: readonly Joint[], steps = 6) =>
  skin(ribbon(points, steps));

/** 등뼈에서 `along`(엉덩이 0, 머리 1)의 마디다 */
export function spotAt(spine: readonly Spot[], along: number): Spot {
  const share = Math.min(1, Math.max(0, along));
  return spine[Math.round(share * (spine.length - 1))];
}

/** 몸 위의 자리다. `across` 는 등이 1, 배가 -1 이다. 1 을 넘지 않으면 늘 몸 안이라 무늬를 잘라 낼 필요가 없다 */
export function onBody(
  spine: readonly Spot[],
  along: number,
  across: number,
): [number, number] {
  const { x, y, r, angle } = spotAt(spine, along);
  return [
    x + Math.cos(angle + Math.PI / 2) * r * across,
    y + Math.sin(angle + Math.PI / 2) * r * across,
  ];
}
