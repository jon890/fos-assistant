import type { AvatarMood } from "@/lib/avatar-look";
import { clamp, EYE_HEIGHT, homeEdge, isPale, mix } from "./shapes.ts";
import type { Traits } from "./traits.ts";

/** 상태마다 점이 모이는 자리다. 단위는 격자의 칸이고 가운데가 0 이다. */

export type Dot = {
  x: number;
  y: number;
  /** 크기다. 1 이면 칸을 거의 채운다 */
  size: number;
  pale: boolean;
};
export type Eye = {
  x: number;
  y: number;
  rx: number;
  ry: number;
  look: "open" | "lid";
};
type Point = [number, number];
export type Scene = {
  dots: Dot[];
  eyes: Eye[];
  /** 입이 꺾이는 자리다. 동그란 입은 점 하나다 */
  mouth: Point[];
  mouthWidth: number;
  /** 색이 다른 점이다. 어느 상태에나 있다 */
  heart: { x: number; y: number; size: number };
  /** 생각할 때 머리 위를 도는 점들의 길이다. 첫 점은 마음점이다 */
  orbit?: { rx: number; ry: number; y: number; angles: number[] };
};

type Grid = {
  traits: Traits;
  /** 한 줄의 칸 수다 */
  count: number;
  /** 가운데에서 끝 칸까지다 */
  half: number;
  radius: number;
  small: boolean;
  /** 눈과 입을 칸 수에 맞추는 배수다 */
  face: number;
};

const NO_FACE = { eyes: [], mouth: [], mouthWidth: 0 };

/** 큰 점이 들어오면 둘레의 점이 옆으로 비켜난다 */
function part(dots: Dot[], small: boolean, hole: Omit<Eye, "look">): Dot[] {
  const wide = hole.rx + 0.42;
  const high = hole.ry + 0.42;
  const cut = small ? 0.62 : 0.55;
  return dots.flatMap((dot) => {
    const u = (dot.x - hole.x) / wide;
    const v = (dot.y - hole.y) / high;
    const far = Math.hypot(u, v);
    if (far >= 1.7) return [dot];
    if (far < cut) return [];
    const share = (far - cut) / (1.7 - cut);
    const push = mix(1.04, 1.7, share) / far;
    return [
      {
        ...dot,
        x: hole.x + u * push * wide,
        y: hole.y + v * push * high,
        size: dot.size * mix(small ? 0.55 : 0.42, 1, share ** 0.8),
      },
    ];
  });
}

/** 눈, 입, 마음점의 둘레를 비운다 */
function clearAround(grid: Grid, scene: Scene): Scene {
  const mouth = scene.mouth.length === 1 ? scene.mouthWidth / 2 : 0.4;
  const heart = 0.47 * scene.heart.size;
  const holes = [
    ...scene.eyes,
    ...scene.mouth.map(([x, y]) => ({ x, y, rx: mouth, ry: mouth })),
    ...(scene.orbit
      ? []
      : [{ x: scene.heart.x, y: scene.heart.y, rx: heart, ry: heart }]),
  ];
  return {
    ...scene,
    dots: holes.reduce(
      (dots, hole) => part(dots, grid.small, hole),
      scene.dots,
    ),
  };
}

/** 격자의 모든 칸에서 크기를 물어 보일 만한 점만 둔다 */
function fill(
  { traits, count, half, radius }: Grid,
  size: (x: number, y: number) => number,
  pale = (x: number, y: number) => isPale(traits, x / radius, y / radius, x, y),
): Dot[] {
  return Array.from({ length: count * count }, (_, at) => {
    const x = (at % count) - half;
    const y = Math.floor(at / count) - half;
    return { x, y, size: size(x, y), pale: pale(x, y) };
  }).filter((dot) => dot.size > 0.15);
}

const EYE_SIZE = {
  tall: [1.35, 2.35],
  round: [1.85, 1.95],
  wide: [2.2, 1.7],
  small: [1.25, 1.3],
  big: [2.3, 2.75],
};

/** 눈의 크기와 자리다. 집의 너비 안에 들어가게 맞춘다 */
function eyePlace({ traits, radius, small, face }: Grid) {
  const y = (EYE_HEIGHT[traits.home] - 0.02) * radius;
  const [wide, high] = EYE_SIZE[traits.eye];
  const rx = Math.max(wide * face, small ? 0.75 : 0);
  const ry = Math.max(high * face, small ? 0.85 : 0);
  let room = 0;
  for (let x = 0; x < radius; x += 0.1)
    if (homeEdge(traits.home, x / radius, y / radius) < 0) room = x;
  const want =
    (3.7 + traits.gap * 1.5) * (small ? 0.42 : face) +
    (rx - 1.35 * face) * 0.55;
  const least = rx + 0.45;
  const most = Math.max(least, room - rx - (small ? 0.5 : 1.3));
  return { y, rx, ry, dx: clamp(want, least, most), room };
}

function heartPlace(grid: Grid, eye: ReturnType<typeof eyePlace>): Point {
  const { traits, radius, small, face } = grid;
  const cheek = Math.min(eye.dx + eye.rx * 0.9 + 0.7 * face, eye.room - 0.9);
  const low = eye.y + eye.ry + 1.5 * face;
  switch (traits.heart) {
    case "cheekL":
      return [-cheek, low];
    case "cheekR":
      return [cheek, low];
    case "nose":
      return [0, eye.y + eye.ry * 0.62];
    case "brow":
      return [0, eye.y - eye.ry - 1.7 * face];
    case "temple":
      return [
        traits.side * eye.dx * 0.9,
        eye.y - eye.ry - (small ? 1 : 1.7 * face),
      ];
    default:
      // 왼쪽 위는 이모지 배지의 자리라 떠 있는 점은 늘 오른쪽에 둔다.
      return [radius * 0.52, -radius + (small ? 0.55 : 1.2)];
  }
}

/** 입이 꺾이는 자리다. `step` 은 한 마디의 너비다 */
function mouthPoints(
  mouth: Traits["mouth"] | "frown",
  side: number,
  step: number,
): Point[] {
  const line = (heights: number[], from = (heights.length - 1) / 2) =>
    heights.map((height, at): Point => [(at - from) * step, height * step]);
  switch (mouth) {
    case "smile":
      return line([0, 0.86, 1.15, 0.86, 0]);
    case "frown":
      return line([0.55, 0, 0.55]);
    case "cat":
      return line([0, 0.75, 0.05, 0.75, 0]);
    case "dash":
      return line([0, 0, 0]);
    case "side":
      return line([0, -0.1, -0.4, -1], 0.6).map(([x, y]) => [x * side, y]);
    case "o":
      return [[0, 0]];
    default:
      return [];
  }
}

const heartSize = (small: boolean) => (small ? 1.4 : 1.7);

/** 점으로 채운 집에 눈, 입, 마음점을 넣는다. 작은 칸에서는 입이 뭉개져 넣지 않는다 */
function face(grid: Grid, { scale = 1, down = 0, gaze = [0, 0] } = {}): Scene {
  const { traits, radius, small } = grid;
  const eye = eyePlace(grid);
  const eyes = [-1, 1].map((side): Eye => ({
    x: side * eye.dx * scale + gaze[0],
    y: eye.y * scale + down + gaze[1],
    rx: eye.rx * scale,
    ry: eye.ry * scale,
    look: "open",
  }));
  const mouthY = (eye.y + eye.ry + 2.5 * grid.face) * scale + down;
  const mouth = small
    ? []
    : mouthPoints(traits.mouth, traits.side, 0.98 * grid.face * scale);
  const [heartX, heartY] = heartPlace(grid, eye);
  // 집의 크기를 바꿔도 칸은 그대로라, 칸의 자리를 집의 좌표로 되돌려 묻는다.
  const inHome = (x: number, y: number): Point => [
    x / scale / radius,
    (y - down) / scale / radius,
  ];
  const size = (x: number, y: number) => {
    const far = homeEdge(traits.home, ...inHome(x, y)) * radius * scale;
    if (!small) return clamp(0.66 - far * 0.66, 0, 0.96);
    return far < 0.12 ? 1 : far < 0.4 ? 0.66 : 0;
  };
  return {
    dots: fill(grid, size, (x, y) => isPale(traits, ...inHome(x, y), x, y)),
    eyes,
    mouth: mouth.map(([x, y]) => [x, y + mouthY]),
    mouthWidth: (traits.mouth === "o" ? 1.9 : 0.78) * grid.face,
    heart: {
      x: heartX * scale,
      y: heartY * scale + down,
      size: heartSize(small),
    },
  };
}

function thinking(grid: Grid): Scene {
  const { half, small, radius, traits } = grid;
  const angles = small ? [-0.1, -0.9, -1.4] : [-0.1, -0.65, -1, -1.3, -1.57];
  return {
    ...face(grid, {
      // 작은 칸에서는 얼굴을 덜 줄여 가운데를 덮는다.
      scale: small ? 0.94 : 0.78,
      down: half * (small ? 0.12 : 0.27),
      gaze: [traits.side * radius * 0.05, -radius * 0.07],
    }),
    heart: { x: 0, y: 0, size: heartSize(small) },
    orbit: {
      rx: half * 0.94,
      ry: small ? 0.7 : half * 0.2,
      y: small ? 0.7 - half : -0.8 * half,
      angles,
    },
  };
}

/** 불길 하나의 가장자리까지의 거리다. 아래는 둥글고 끝이 뾰족하다 */
function flame(
  x: number,
  y: number,
  [cx, cy, r, tipX, tipY]: readonly number[],
): number {
  if (y >= cy) return Math.hypot(x - cx, (y - cy) * 0.92) - r;
  const share = (y - tipY) / (cy - tipY);
  if (share < 0) return 1;
  return (
    Math.abs(x - mix(tipX, cx, share ** 0.7)) -
    r * share ** 1.25 * (1.32 - 0.32 * share)
  );
}

/** 도구를 쓸 때는 불꽃이 된다 */
function tool(grid: Grid): Scene {
  const { radius, small, traits } = grid;
  const { side } = traits;
  const tongues = [
    [0, 0.42, 0.47, 0.1 * side, -1.05],
    [0.52 * side, 0.5, 0.3, 0.86 * side, small ? -0.85 : -0.5],
    [-0.52 * side, 0.54, 0.28, -0.88 * side, small ? -0.6 : -0.16],
  ];
  const size = (x: number, y: number) => {
    const edges = tongues.map((tongue) =>
      flame(x / radius, y / radius, tongue),
    );
    return clamp(
      (small ? 0.8 : 0.62) - Math.min(...edges) * radius * 0.8,
      0,
      1,
    );
  };
  const core = (x: number, y: number) => {
    const high = y / radius - 0.5;
    return Math.hypot(x / radius / 0.34, high / (high > 0 ? 0.34 : 0.62)) < 1;
  };
  return {
    dots: fill(grid, size, core),
    ...NO_FACE,
    heart: { x: 0, y: 0.46 * radius, size: small ? 1.7 : 2.7 },
  };
}

/** 화면을 볼 때는 눈이 든 돋보기가 된다 */
function browser(grid: Grid): Scene {
  const { radius, small, half, traits } = grid;
  const center = -radius * 0.13;
  const ring = radius * 0.7;
  const eye: Eye = {
    x: center + ring * 0.12,
    y: center + ring * 0.05,
    rx: small ? 1.05 : ring * 0.32,
    ry: small ? 1.3 : ring * 0.42,
    look: "open",
  };
  const glass = (x: number, y: number) =>
    !small && Math.hypot(x - center, y - center) < ring - 1.05 ? 0.6 : 0;
  const count = Math.round((2 * Math.PI * ring) / 1.03);
  const rim = Array.from({ length: count }, (_, at): Dot => {
    const angle = (at / count) * 2 * Math.PI + Math.PI / 4;
    const [x, y] = [Math.cos(angle), Math.sin(angle)];
    return {
      x: center + x * ring,
      y: center + y * ring,
      size: small ? 1.2 : 1.05,
      pale: isPale(traits, x, y, at, at >> 1),
    };
  });
  const start = center + ring * Math.SQRT1_2;
  const steps = small ? 1 : 3;
  const handle = Array.from({ length: steps }, (_, step) => {
    const at = mix(start, half, (step + 0.75) / (steps + 0.4));
    return (small ? [0] : [-0.5, 0.5]).map((off): Dot => ({
      x: at - off,
      y: at + off,
      size: 1.05,
      pale: false,
    }));
  }).flat();
  return {
    ...NO_FACE,
    dots: [
      ...part(
        fill(grid, glass, () => true),
        small,
        eye,
      ),
      ...rim,
      ...handle,
    ],
    eyes: [eye],
    heart: { x: half, y: half, size: heartSize(small) },
  };
}

/** 답을 기다릴 때는 틀에 든 모래시계가 된다 */
function waiting(grid: Grid): Scene {
  const { radius, half, small, traits } = grid;
  const wall = (y: number) => {
    const high = clamp((Math.abs(y) / half - 0.05) / 0.7, 0, 1);
    return (0.06 + 0.72 * high ** 0.75) * half;
  };
  // 양옆의 기둥이다. 허리가 가늘어도 윤곽이 비지 않는다.
  const post = (x: number) => Math.abs(x) > half - 0.5;
  const size = (x: number, y: number) => {
    const wide = Math.abs(x);
    if (Math.abs(y) > half - (small ? 0.5 : 1.5)) return 1.05;
    if (post(x)) return small ? 0.8 : 0.36;
    if (Math.abs(wide - wall(y)) < 0.58) return 0.95;
    const sand = y > 0 ? y > half * 0.45 : y > -half * 0.5;
    return sand && wide < wall(y) ? 0.9 : 0;
  };
  return {
    dots: fill(grid, size, (x, y) =>
      post(x)
        ? isPale(traits, x / radius, y / radius, x, y)
        : Math.abs(x) < wall(y) - 0.5,
    ),
    ...NO_FACE,
    heart: { x: 0, y: 0, size: small ? 1.5 : 2 },
  };
}

/** 점에서 선분까지의 거리다 */
function toLine([x, y]: Point, [ax, ay]: Point, [bx, by]: Point): number {
  const [dx, dy] = [bx - ax, by - ay];
  const share = ((x - ax) * dx + (y - ay) * dy) / (dx * dx + dy * dy);
  const along = clamp(share, 0, 1);
  return Math.hypot(x - ax - dx * along, y - ay - dy * along);
}

/** 끝나면 큰 점이 체크 표시를 이루고, 나머지는 작은 점으로 물러난다 */
function done(grid: Grid): Scene {
  const { radius, small, traits } = grid;
  const left: Point = [-0.66, 0.08];
  const turn: Point = [-0.2, 0.54];
  const right: Point = [0.66, -0.5];
  const mark = (x: number, y: number) => {
    const at: Point = [x / radius, y / radius];
    return Math.min(toLine(at, left, turn), toLine(at, turn, right)) * radius;
  };
  const wide = small ? 0.72 : radius * 0.2;
  const size = (x: number, y: number) => {
    const far = mark(x, y);
    if (far < wide) return 1.15;
    if (far < wide + 0.7) return 0;
    return Math.hypot(x, y) < radius ? (small ? 0.6 : 0.4) : 0;
  };
  return {
    dots: fill(
      grid,
      size,
      (x, y) =>
        mark(x, y) < wide && isPale(traits, x / radius, y / radius, x, y),
    ),
    ...NO_FACE,
    heart: {
      x: right[0] * radius,
      y: right[1] * radius,
      size: small ? 1.7 : 2.7,
    },
  };
}

/** 실패하면 무너져 납작한 더미가 되고 눈을 감는다. 마음점은 옆으로 굴러떨어진다 */
function failed(grid: Grid): Scene {
  const { radius, half, small, traits } = grid;
  const floor = half * 0.72;
  const top = (x: number) =>
    floor - half * 1.32 * Math.sqrt(Math.max(0, 1 - (x / half / 1.04) ** 2));
  const rx = small ? 1.05 : 1.75 * grid.face;
  const y = half * 0.18;
  const mouth = small ? [] : mouthPoints("frown", 1, 1.1 * grid.face);
  return {
    dots: fill(
      grid,
      (column, row) =>
        row > floor + 0.5 ? 0 : clamp(0.9 - (top(column) - row) * 0.9, 0, 0.98),
      (column, row) =>
        isPale(traits, column / radius, row / radius, column, row),
    ),
    eyes: [-1, 1].map((side): Eye => ({
      x: side * half * 0.38,
      y,
      rx,
      ry: rx * 0.6,
      look: "lid",
    })),
    mouth: mouth.map(([x, high]) => [x, high + y + 2.4 * grid.face]),
    mouthWidth: 0.8 * grid.face,
    heart: { x: half * 0.94, y: floor - 0.1, size: heartSize(small) },
  };
}

const SCENES: Record<AvatarMood, (grid: Grid) => Scene> = {
  idle: (grid) => face(grid),
  thinking,
  tool,
  browser,
  waiting,
  done,
  failed,
};

/** 한 줄이 `count` 칸인 격자에서 그 상태의 점을 모은다 */
export function sceneOf(
  traits: Traits,
  mood: AvatarMood,
  count: number,
): Scene {
  const small = count < 12;
  const grid = {
    traits,
    count,
    half: (count - 1) / 2,
    radius: count / 2,
    small,
    face: small ? 0.47 : 0.84,
  };
  return clearAround(grid, SCENES[mood](grid));
}
