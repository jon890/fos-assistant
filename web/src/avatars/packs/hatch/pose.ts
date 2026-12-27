import type { AvatarMood } from "@/lib/avatar-look";
import { mix, ribbon, type Spot, TURN } from "./print.ts";
import type { Joint, Traits } from "./traits.ts";

/** 상태마다의 자세다. 멈춘 그림이 이 자세이고, 움직임은 figure.css 가 여기에 더한다. */

/** 발이 닿는 바닥의 높이다 */
export const GROUND = 90;

type Pose = {
  /** 머리를 옮기는 만큼과 기울기다 */
  head: [number, number];
  tilt: number;
  /** 다리를 펴는 정도다 */
  legs: number;
  jump: number;
  /** 꼬리 끝의 자리(엉덩이에서), 휘는 폭, 쥔 물건의 기울기다 */
  tail: [number, number];
  sweep: number;
  lean: number;
  /** 눈길이다 */
  gaze: [number, number];
  eye: "open" | "smile" | "hurt";
  prop: "item" | "thought" | "hammer" | "page" | "ask" | "none";
};

const IDLE: Pose = {
  head: [0, 1],
  tilt: 0,
  legs: 1,
  jump: 0,
  tail: [16.5, -30],
  sweep: 9,
  lean: 0.16,
  gaze: [-0.25, 0],
  eye: "open",
  prop: "item",
};

const POSES: Record<AvatarMood, Pose> = {
  idle: IDLE,
  thinking: {
    ...IDLE,
    head: [2.5, -3],
    tilt: 0.18,
    sweep: 16,
    gaze: [0.45, -0.7],
    prop: "thought",
  },
  tool: {
    ...IDLE,
    head: [1, -1],
    tail: [13, -24],
    lean: 0.5,
    gaze: [0.7, -0.2],
    prop: "hammer",
  },
  browser: { ...IDLE, legs: 0.7, gaze: [-0.2, 0.75], prop: "page" },
  waiting: {
    ...IDLE,
    head: [0, -2],
    tilt: -0.1,
    legs: 0.4,
    tail: [13, -25],
    lean: 0.09,
    gaze: [0, -0.1],
    prop: "ask",
  },
  done: { ...IDLE, head: [0, -2.5], jump: 6, eye: "smile", prop: "none" },
  failed: {
    ...IDLE,
    head: [-3, 0],
    legs: 0.28,
    tail: [20, 0],
    eye: "hurt",
    prop: "none",
  },
};

export type Leg = {
  far: boolean;
  hip: [number, number];
  foot: [number, number];
  bend: number;
};

/** 이름과 상태로 정한 뼈대다 */
export type Frame = {
  pose: Pose;
  spine: Spot[];
  head: { x: number; y: number; r: number };
  rump: Spot;
  legs: Leg[];
  tail: Spot[];
  /** 몸통을 둘러싼 상자다. 왼쪽, 위, 오른쪽, 아래의 차례다 */
  box: [number, number, number, number];
};

/** 작은 자리에서도 표정이 보이게 머리를 원본보다 키우고 목과 다리를 줄인다 */
const HEAD = 1.3;
const NECK = 0.84;
const LEG = 0.72;
/** 몸통의 가장 가는 굵기다. 더 가늘면 작은 자리에서 몸이 선처럼 보인다 */
const SLIM = 17;

function standing(traits: Traits, pose: Pose): Joint[] {
  const joints = traits.plan.spine.map(([x, y, r], at): Joint => {
    const [shoulderX, shoulderY] = traits.plan.spine[2];
    if (at < 3) return [x, y, Math.max(r * traits.fat, SLIM)];
    const high = shoulderY + (y - shoulderY) * traits.neck * NECK;
    const far = shoulderX + (x - shoulderX) * mix(1, traits.neck, 0.6);
    return at === 3
      ? [far + pose.head[0] / 2, high + pose.head[1] / 2, r * 1.25]
      : [far + pose.head[0], high + pose.head[1], r * traits.head * HEAD];
  });
  const belly = Math.max(...joints.slice(0, 3).map(([, y, r]) => y + r));
  const lift = GROUND - traits.legLength * LEG * pose.legs - belly - pose.jump;
  return joints.map(([x, y, r]) => [x, y + lift, r]);
}

/** 화면을 볼 때는 머리를 가슴 앞으로 숙인다 */
function reading(joints: Joint[]): Joint[] {
  const [rump, waist, shoulder, neck, head] = joints;
  const x = shoulder[0] - 14;
  const y = Math.max(shoulder[1] - 24, Math.min(head[1] + 8, 43));
  return [
    rump,
    waist,
    shoulder,
    [(shoulder[0] + x) / 2, (shoulder[1] + y) / 2 - 3, neck[2]],
    [x, y, head[2]],
  ];
}

/** 실패하면 바닥에 엎드린다. 머리는 몸 앞에 내려놓는다 */
function lying(joints: Joint[]): Joint[] {
  const flat = joints.map(([x, , r], at): Joint => {
    const thick = at < 3 ? Math.max(r * 1.1, at === 1 ? 21 : 18) : r;
    return [50 + (x - 50) * 0.8, GROUND - thick, thick];
  });
  const [, , shoulder, , head] = flat;
  head[0] = Math.min(head[0], shoulder[0] - shoulder[2] * 0.5 - head[2] * 0.8);
  flat[3] = [(shoulder[0] + head[0]) / 2, flat[3][1], flat[3][2]];
  return flat;
}

const LEG_PLACES = {
  2: [0.2, 0.36],
  4: [0.05, 0.13, 0.46, 0.55],
  6: [0.02, 0.12, 0.23, 0.33, 0.45, 0.55],
};

function legsOf(traits: Traits, pose: Pose, spine: Spot[]): Leg[] {
  const { legs: count } = traits.plan;
  return LEG_PLACES[count].map((along, at) => {
    const hip = spine[Math.round(along * (spine.length - 1))];
    const far = at % 2 === 1;
    const y = hip.y + hip.r * 0.55;
    const step = count === 2 ? (far ? -6 : 4) : far ? -3.5 : 1.5;
    const splay = pose.eye === "hurt" ? (along < 0.3 ? 12 : -9) : 0;
    const kick = pose.jump > 2 ? (far ? -3 : 3) : 0;
    return {
      far,
      hip: [hip.x, y],
      foot: [
        hip.x + step + splay + kick,
        Math.max(y + 1, GROUND - pose.jump * 0.55 - 3),
      ],
      bend: (1 - Math.min(1, pose.legs)) * 6,
    };
  });
}

function tailOf(
  traits: Traits,
  { tail, sweep, prop, eye }: Pose,
  rump: Spot,
  head: Frame["head"],
): Spot[] {
  const tip =
    prop === "thought"
      ? [head.x + head.r * 0.55, head.y - head.r * 1.02]
      : [rump.x + tail[0] * traits.tail, rump.y + tail[1] * traits.tail];
  if (eye === "hurt")
    return ribbon(
      [
        [rump.x, rump.y, 5.5],
        [rump.x + 9, rump.y + 2, 4.4],
        [rump.x + 16, GROUND - 6, 3.6],
        [tip[0], GROUND - 3, 3],
      ],
      10,
    );
  const right = Math.max(rump.x + rump.r + 7, tip[0] + sweep);
  const over = prop === "thought" ? -7 : 3;
  return ribbon(
    [
      [rump.x, rump.y + 1, 6],
      [rump.x + rump.r * 0.7 + 4, rump.y + 1, 4.8],
      [right, mix(rump.y, tip[1], 0.52), 3.9],
      [mix(tip[0], right, 0.4), tip[1] + over, 3.5],
      [tip[0], tip[1], 3],
    ],
    24,
  );
}

export function frameOf(traits: Traits, mood: AvatarMood): Frame {
  const pose = POSES[mood];
  const stood = standing(traits, pose);
  const joints =
    mood === "browser"
      ? reading(stood)
      : mood === "failed"
        ? lying(stood)
        : stood;
  const spine = ribbon(joints, 28);
  const [x, y, r] = joints[4];
  const head = { x, y, r };
  const rump = spine[0];
  return {
    pose,
    spine,
    head,
    rump,
    legs: legsOf(traits, pose, spine),
    tail: tailOf(traits, pose, rump, head),
    box: [
      Math.min(...spine.map((spot) => spot.x - spot.r)),
      Math.min(...spine.map((spot) => spot.y - spot.r)),
      Math.max(...spine.map((spot) => spot.x + spot.r)),
      Math.max(...spine.map((spot) => spot.y + spot.r)),
    ],
  };
}

/** 머리 둘레의 자리다. 0 이 정수리고 오른쪽이 양수다 */
export function aroundHead(
  { head, pose }: Frame,
  angle: number,
  far: number,
): [number, number] {
  const turned = (angle + pose.tilt) % TURN;
  return [
    head.x + Math.sin(turned) * head.r * far,
    head.y - Math.cos(turned) * head.r * far,
  ];
}
