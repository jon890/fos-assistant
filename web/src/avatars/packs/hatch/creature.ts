import type { AvatarMood } from "@/lib/avatar-look";
import {
  backMarks,
  crownMarks,
  halftoneMarks,
  patternMarks,
  wearMarks,
} from "./coat.ts";
import { faceMarks } from "./face.ts";
import { type Frame, frameOf, GROUND, type Leg } from "./pose.ts";
import {
  band,
  fill,
  type Mark,
  mix,
  movable,
  oval,
  place,
  skin,
} from "./print.ts";
import {
  askMarks,
  burstMarks,
  hammerMarks,
  itemMarks,
  pageMarks,
  pegMarks,
} from "./props.ts";
import type { Traits } from "./traits.ts";

/** 이름 하나와 상태 하나의 생물을 색판의 조각으로 그린다. */

/** 다리의 위와 아래 굵기다 */
const LEG_WIDTH = { stick: [2.9, 2.1], stout: [5.4, 4.6], taper: [5.6, 2.4] };

function legMarks(traits: Traits, { far, hip, foot, bend }: Leg): Mark[] {
  const [top, low] = LEG_WIDTH[traits.leg];
  const [x, y] = foot;
  const half: [number, number] = [
    mix(hip[0], x, 0.5) + bend,
    mix(hip[1], y, 0.5),
  ];
  const wide = low * (traits.leg === "stick" ? 2.2 : 1.45);
  const shoe = oval(x - wide * 0.4, y + low * 0.4, wide, low * 0.85);
  const ink = far ? "dark" : "body";
  const marks = [
    fill(
      ink,
      band(
        [
          [...hip, top],
          [...half, (top + low) / 2],
          [x, y, low],
        ],
        4,
      ) + shoe,
    ),
  ];
  if (traits.wear === "socks")
    marks.push(
      fill(
        "point",
        band(
          [
            [x + bend / 4, y - 3.5, low * 1.1],
            [x, y, low * 1.1],
          ],
          1,
        ) + shoe,
      ),
    );
  return marks;
}

function tailMarks({ tail }: Frame): Mark[] {
  return [fill("body", skin(tail))];
}

/** 꼬리 끝에 쥔 것이다. 상태는 쥔 것으로도 구분된다 */
function heldMarks(frame: Frame, traits: Traits): Mark[] {
  const { prop, lean } = frame.pose;
  const { x, y } = frame.tail[frame.tail.length - 1];
  if (prop === "item") return [place(x, y, lean, 1.3, itemMarks(traits.item))];
  if (prop === "ask") return [place(x, y, lean, 1.12, askMarks())];
  if (prop === "hammer")
    return [
      place(x, y, lean, 1.2, [
        { kind: "group", moves: "hatch-hammer", marks: hammerMarks() },
      ]),
    ];
  return [];
}

/** 머리 위에 차례로 커지는 점 셋이다 */
function thoughtMarks({ head, tail }: Frame): Mark[] {
  const tip = tail[tail.length - 1];
  return [0, 1, 2].map((at) => {
    const size = 4.6 + at * 1.5;
    return place(head.x + 2 + at * 15, tip.y - 14 - at * 3, 0, 1, [
      {
        kind: "group",
        moves: `hatch-thought hatch-late-${at}`,
        marks: [fill(at === 1 ? "dark" : "point", oval(0, 0, size))],
      },
    ]);
  });
}

function frontMarks(frame: Frame): Mark[] {
  const { pose, head, rump } = frame;
  if (pose.prop === "page")
    return [
      place(
        head.x + 6,
        Math.min(head.y + head.r * 0.5 + 16, GROUND - 14),
        -0.05,
        1,
        pageMarks(),
      ),
    ];
  if (pose.prop === "hammer")
    return [place(rump.x + rump.r + 14, GROUND, 0, 1.1, pegMarks())];
  if (pose.prop === "thought") return thoughtMarks(frame);
  return [];
}

/** 꼬리 끝 위로 솟는 소품의 높이다 */
const HELD_HEIGHT: Record<Frame["pose"]["prop"], number> = {
  item: 24,
  ask: 34,
  hammer: 29,
  thought: 27,
  page: 0,
  none: 0,
};

/** 자리 위로 나가도 되는 높이다 */
const OVER = 7;

/** 그림을 100×100 자리에 맞춘다. 높이 든 소품이 있어도 몸이 가운데를 덮어 작은 자리에서 윤곽이 보인다 */
function fitted(frame: Frame, marks: Mark[]): Mark {
  const [left, top, right, bottom] = frame.box;
  const tail = Math.max(...frame.tail.map(({ x }) => x + 4));
  const tip = frame.tail[frame.tail.length - 1];
  const high = Math.min(top - 8, tip.y - HELD_HEIGHT[frame.pose.prop]);
  const low = Math.max(bottom, GROUND - frame.pose.jump * 0.5);
  const near = left - frame.head.r * 0.5;
  const size = Math.min(100 / (tail - near), 100 / (low - high), 1.5) * 1.17;
  const centerX = mix((left + right) / 2, (near + tail) / 2, 0.1);
  // 위 막대에서 잘리지 않게 자리 위로는 조금만 나간다.
  const y = Math.max(50 - ((top + bottom) / 2) * size, -OVER - high * size);
  return place(50 - centerX * size, y, 0, size, marks);
}

export function creatureOf(traits: Traits, mood: AvatarMood): Mark[] {
  const frame = frameOf(traits, mood);
  const { spine, rump, legs, box, pose } = frame;
  const legsOn = (far: boolean) =>
    legs
      .filter((leg) => leg.far === far)
      .flatMap((leg) => legMarks(traits, leg));
  const reading = pose.prop === "page";
  const tail = movable(
    "hatch-tail",
    [rump.x, rump.y],
    [...tailMarks(frame), ...heldMarks(frame, traits)],
  );
  const creature = movable(
    "hatch-body",
    [50, GROUND],
    [
      ...legsOn(true),
      tail,
      ...backMarks(frame, traits),
      ...legsOn(false),
      ...crownMarks(frame, traits),
      fill("body", skin(spine)),
      { kind: "group", moves: "hatch-fine", marks: halftoneMarks(frame) },
      ...patternMarks(frame, traits),
      ...wearMarks(frame, traits),
      ...faceMarks(frame, traits),
      ...(reading ? [] : frontMarks(frame)),
    ],
  );
  const center = [(box[0] + box[2]) / 2 + 2, (box[1] + box[3]) / 2] as const;
  return [
    fitted(frame, [
      ...(mood === "done"
        ? [
            place(...center, 0, 1, [
              { kind: "group", moves: "hatch-burst", marks: burstMarks() },
            ]),
          ]
        : []),
      creature,
      ...(reading ? frontMarks(frame) : []),
    ]),
  ];
}
