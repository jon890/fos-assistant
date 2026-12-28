import { randomFrom } from "@/avatars/name-seed";

/** 점의 생김새다. 구슬, 십자수, 타일, 쌀알이다 */
const STITCHES = ["bead", "cross", "tile", "grain"] as const;
const HOMES = [
  "round",
  "bun",
  "drop",
  "clover",
  "cloud",
  "ears",
  "house",
  "gourd",
  "star",
  "leaf",
] as const;
/** 밝은 점을 심는 규칙이다 */
const RULES = ["core", "sky", "slant", "rows", "patch", "rim", "half"] as const;
const EYES = ["tall", "round", "wide", "small", "big"] as const;
const MOUTHS = ["smile", "dash", "o", "cat", "side", "none"] as const;
/** 색이 다른 점 하나(마음점)의 자리다 */
const HEARTS = ["cheekL", "cheekR", "nose", "brow", "float", "temple"] as const;
/** 색 조합의 수다. 색은 figure.css 의 `.dots-thread-<번호>` 가 갖는다 */
const THREADS = 12;

export type Home = (typeof HOMES)[number];

/** 이름 하나에서 고른 모습이다 */
export type Traits = {
  thread: number;
  stitch: (typeof STITCHES)[number];
  home: Home;
  rule: (typeof RULES)[number];
  eye: (typeof EYES)[number];
  /** 두 눈의 사이를 벌리는 정도다 */
  gap: number;
  mouth: (typeof MOUTHS)[number];
  heart: (typeof HEARTS)[number];
  side: 1 | -1;
  phase: number;
};

function hash(text: string): number {
  let value = 2166136261;
  for (let at = 0; at < text.length; at++)
    value = Math.imul(value ^ text.charCodeAt(at), 16777619);
  return value;
}

/** 이름에서 모습을 고른다. 고르는 순서나 목록을 바꾸면 이미 쓰는 비서의 모습이 바뀐다. */
export function traitsOf(seed: string): Traits {
  const random = randomFrom(hash(`dots604/${seed}`));
  for (let at = 0; at < 6; at++) random();
  const pick = <Value>(values: readonly Value[]) =>
    values[Math.floor(random() * values.length)];
  return {
    thread: Math.floor(random() * THREADS),
    stitch: pick(STITCHES),
    home: pick(HOMES),
    rule: pick(RULES),
    eye: pick(EYES),
    gap: random() < 0.5 ? 0 : 1,
    mouth: pick(MOUTHS),
    heart: pick(HEARTS),
    side: random() < 0.5 ? -1 : 1,
    phase: random() * 10,
  };
}
