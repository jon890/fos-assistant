import { randomFrom } from "@/avatars/name-seed";

/** 색 조합의 수다. 색은 figure.css 의 `.hatch-ink-<번호>` 가 갖는다 */
const INKS = 12;

/** 등뼈의 한 마디다. 가로, 세로, 굵기이고 세로 0 이 몸의 가운데다 */
export type Joint = [number, number, number];

/** 몸의 꼴이다. 등뼈는 엉덩이, 허리, 어깨, 목, 머리의 차례다 */
type Plan = { spine: Joint[]; legs: 2 | 4 | 6; leg: [number, number] };

const PLANS: Plan[] = [
  // 긴 허리
  {
    spine: [
      [70, 0, 11.5],
      [56, 0, 12],
      [41, -1, 13],
      [33, -12, 9],
      [27, -23, 13],
    ],
    legs: 4,
    leg: [9, 17],
  },
  // 긴 목
  {
    spine: [
      [64, 2, 12],
      [55, 1, 16],
      [44, -5, 12],
      [38, -23, 5.6],
      [32, -41, 10.5],
    ],
    legs: 2,
    leg: [14, 24],
  },
  // 조롱박
  {
    spine: [
      [56, 3, 18],
      [53, -2, 20],
      [48, -17, 15],
      [44, -27, 12.5],
      [40, -35, 13.5],
    ],
    legs: 2,
    leg: [7, 14],
  },
  // 큰 어깨
  {
    spine: [
      [70, 6, 9.5],
      [57, -1, 17],
      [43, -5, 20],
      [30, 0, 13],
      [22, 5, 11.5],
    ],
    legs: 4,
    leg: [10, 17],
  },
  // 꾸물이
  {
    spine: [
      [70, 1, 13],
      [60, -3, 20],
      [48, -2, 18],
      [37, -11, 11],
      [30, -24, 13.5],
    ],
    legs: 6,
    leg: [6, 10],
  },
  // 둥근 등
  {
    spine: [
      [60, 2, 17],
      [53, -2, 21],
      [46, -4, 20],
      [38, -8, 16],
      [32, -12, 14.5],
    ],
    legs: 2,
    leg: [9, 20],
  },
  // 굽은 등
  {
    spine: [
      [70, 9, 11],
      [61, -9, 13],
      [46, -14, 14],
      [33, -6, 10],
      [25, 1, 11.5],
    ],
    legs: 4,
    leg: [9, 15],
  },
];
const CROWNS = [
  "ears",
  "roundears",
  "horns",
  "antlers",
  "crest",
  "sprout",
  "feelers",
  "cap",
  "petals",
  "tuft",
] as const;
const BACKS = ["none", "sail", "wing", "tufts", "none", "buds"] as const;
const PATTERNS = [
  "bands",
  "spots",
  "scales",
  "dip",
  "strokes",
  "saddle",
  "net",
  "moons",
  "freckles",
] as const;
const MUZZLES = ["beak", "snout", "trunk", "bill", "puff", "tiny"] as const;
const EYES = ["pair", "pair", "one", "three", "stalk"] as const;
const LIDS = ["wide", "wide", "sleepy", "lash"] as const;
const LEGS = ["stick", "stout", "taper"] as const;
const WEARS = ["scarf", "socks", "bell", "rug", "none", "satchel"] as const;
const ITEMS = [
  "key",
  "lantern",
  "flower",
  "cup",
  "umbrella",
  "moon",
  "leaf",
  "candle",
  "bird",
  "fish",
  "berry",
  "kite",
] as const;

/** 이름 하나에서 고른 모습이다 */
export type Traits = {
  plan: Plan;
  ink: number;
  crown: (typeof CROWNS)[number];
  back: (typeof BACKS)[number];
  pattern: (typeof PATTERNS)[number];
  muzzle: (typeof MUZZLES)[number];
  eyes: (typeof EYES)[number];
  lid: (typeof LIDS)[number];
  leg: (typeof LEGS)[number];
  wear: (typeof WEARS)[number];
  /** 쉴 때 꼬리로 쥐는 물건이다 */
  item: (typeof ITEMS)[number];
  legLength: number;
  /** 몸, 목, 머리, 눈, 꼬리, 머리 장식의 크기 배수다 */
  fat: number;
  neck: number;
  head: number;
  eye: number;
  tail: number;
  crownSize: number;
  /** 무늬를 흩을 때 쓰는 수다 */
  scatter: number[];
};

function hash(text: string): number {
  let value = 1779033703 ^ text.length;
  for (let at = 0; at < text.length; at++) {
    value = Math.imul(value ^ text.charCodeAt(at), 3432918353);
    value = (value << 13) | (value >>> 19);
  }
  return value;
}

/** 이름에서 모습을 고른다. 고르는 순서나 목록을 바꾸면 이미 쓰는 비서의 모습이 바뀐다. */
export function traitsOf(seed: string): Traits {
  const random = randomFrom(hash(`hatch/${seed}`));
  for (let at = 0; at < 5; at++) random();
  const pick = <Value>(values: readonly Value[]) =>
    values[Math.floor(random() * values.length)];
  const between = (low: number, high: number) => low + random() * (high - low);
  const plan = pick(PLANS);
  const traits: Traits = {
    plan,
    ink: Math.floor(random() * INKS),
    crown: pick(CROWNS),
    back: pick(BACKS),
    pattern: pick(PATTERNS),
    muzzle: pick(MUZZLES),
    eyes: pick(EYES),
    lid: pick(LIDS),
    leg: pick(LEGS),
    wear: pick(WEARS),
    item: pick(ITEMS),
    legLength: between(...plan.leg),
    fat: between(0.9, 1.14),
    neck: between(0.86, 1.18),
    head: between(0.94, 1.2),
    eye: between(0.9, 1.15),
    tail: between(0.85, 1.15),
    crownSize: between(0.85, 1.2),
    scatter: Array.from({ length: 12 }, random),
  };
  // 한자리에 겹쳐 알아볼 수 없는 짝은 바꾼다.
  if (
    traits.eyes === "stalk" &&
    ["cap", "feelers", "petals"].includes(traits.crown)
  )
    traits.crown = "tuft";
  if (traits.muzzle === "beak" && traits.eyes === "three") traits.eyes = "pair";
  return traits;
}
