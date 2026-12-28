import type { Frame } from "./pose.ts";
import { band, fill, line, type Mark, open, oval, place } from "./print.ts";
import type { Traits } from "./traits.ts";

/** 얼굴이다. 머리의 가운데가 0, 0 이고 머리의 반지름이 10 이다. 왼쪽을 본다. */

const LINE = 1.7;

type Mood = Frame["pose"]["eye"];

/** 입꼬리다. 웃으면 깊게, 다치면 거꾸로 휜다 */
function mouth(x: number, y: number, width: number, mood: Mood): Mark {
  const curve = { open: 0.8, smile: 1.7, hurt: -0.8 }[mood] * width;
  return line(
    "over",
    `M${x - width} ${y}q${width} ${curve.toFixed(1)} ${width * 2} 0`,
    LINE,
  );
}

const MUZZLES: Record<Traits["muzzle"], (mood: Mood) => Mark[]> = {
  beak: (mood) => {
    const wide = mood === "smile" ? 1.6 : 0;
    return [
      fill(
        "dark",
        `M-6 4.800C-9 5.500-12 ${6 + wide}-14 ${6.2 + wide}C-11 ${8.5 + wide}-7.500 8.500-5 7Z`,
      ),
      fill(
        "point",
        "M-6.500 0C-10-.5-14 1-17.500 5C-13 5-9 5.500-5.500 5.500Z",
      ),
    ];
  },
  bill: () => [
    fill(
      "point",
      "M-5 .5C-9 2.500-13 3-17 2.200C-19.500 4.500-18.500 8-15 8.300C-11 8.700-7 8-4 6.500Z",
    ),
    line("dark", "M-17.500 5.400Q-11 6.500-5.500 4.200", LINE),
  ],
  snout: (mood) => [
    fill(
      "body",
      band([
        [-3, 3.5, 6],
        [-10, 4.3, 4.4],
        [-15, 4, 3.5],
      ]),
    ),
    fill("over", oval(-16.8, 2.3, 2.3, 1.9)),
    mouth(-11.5, 6, 3, mood),
  ],
  trunk: (mood) => {
    const end = { open: 12, smile: -2, hurt: 10 }[mood];
    return [
      fill(
        "body",
        band(
          [
            [-4, 2, 5.2],
            [-11, 3.5, 3.7],
            [-14.5, (3.5 + end) / 2, 2.8],
            [-17, end, 2.2],
          ],
          9,
        ),
      ),
      line("over", "M-11 .4L-10.300 6.600M-14 4.500L-11.800 7", 1.4),
    ];
  },
  puff: (mood) => [
    fill("paper", oval(-6.5, 4.2, 5.8, 4.4)),
    fill("dark", oval(-10.2, 1.8, 2.3, 1.7)),
    mouth(-8, 5, 2.4, mood),
  ],
  tiny: (mood) => [
    mouth(-6, 4.6, 2.6, mood),
    fill("point", oval(1.8, 4.5, 2.6)),
  ],
};

function eyeMarks(
  { pose }: Frame,
  { eye: scale, lid, eyes }: Traits,
  x: number,
  y: number,
  size: number,
): Mark[] {
  const r = size * scale * 1.3;
  if (pose.eye === "smile")
    return [
      line(
        "over",
        `M${(x - r * 0.75).toFixed(1)} ${(y + r * 0.2).toFixed(1)}q${(r * 0.75).toFixed(1)} ${(-r * 1.2).toFixed(1)} ${(r * 1.5).toFixed(1)} 0`,
        2.2,
      ),
    ];
  if (pose.eye === "hurt") {
    const side = x < -4 && eyes !== "one" ? 1 : -1;
    const d = r * 0.62;
    return [
      line(
        "over",
        open([
          [x - d * side, y - d],
          [x + d * 0.7 * side, y],
          [x - d * side, y + d],
        ]),
        2.1,
      ),
    ];
  }
  const [left, up] = pose.gaze;
  const pupil = oval(x + left * r * 0.36, y + up * r * 0.36, r * 0.6);
  const marks: Mark[] = [fill("paper", oval(x, y, r)), fill("over", pupil)];
  if (lid === "sleepy")
    marks.push(
      fill(
        "body",
        `M${(x - r * 1.05).toFixed(1)} ${y.toFixed(1)}a${(r * 1.05).toFixed(1)} ${(r * 1.05).toFixed(1)} 0 0 1 ${(r * 2.1).toFixed(1)} 0q${(-r * 1.05).toFixed(1)} ${(-r * 0.8).toFixed(1)} ${(-r * 2.1).toFixed(1)} 0z`,
      ),
    );
  if (lid === "lash")
    marks.push(
      line(
        "over",
        [-0.62, -0.1, 0.42]
          .map((angle) =>
            open(
              [1, 1.45].map((far) => [
                x + Math.sin(angle) * r * far,
                y - Math.cos(angle) * r * far,
              ]),
            ),
          )
          .join(""),
        1.1,
      ),
    );
  return [{ kind: "group", moves: "hatch-eye", marks }];
}

const EYES: Record<Traits["eyes"], [number, number, number][]> = {
  pair: [
    [-6.6, -0.3, 2.9],
    [0.3, 0, 3.7],
  ],
  one: [[-2.6, -0.2, 5]],
  three: [
    [-7.3, 0.6, 2.3],
    [-2.8, -2.6, 2.8],
    [2.6, -0.2, 2.9],
  ],
  stalk: [
    [-6, -8.5, 3.3],
    [2.8, -10, 3.9],
  ],
};

const CAP: Mark[] = [
  fill(
    "point",
    "M-12.500-3.500C-12-13-5-18 1.500-18C8.500-18 14-12 13.500-3.500C5-6.500-4-6.500-12.500-3.500Z",
  ),
  fill("dark", oval(-5, -10.5, 2.2) + oval(2.5, -14, 2) + oval(7.5, -8.5, 2.4)),
];

export function faceMarks(frame: Frame, traits: Traits): Mark[] {
  const { head, pose } = frame;
  const down = traits.crown === "cap" ? 1.1 : -1.6;
  const eyes = EYES[traits.eyes];
  const stalks =
    traits.eyes === "stalk"
      ? eyes.map(([x, y, r]) =>
          fill(
            "body",
            band(
              [
                [x * 0.6, -4, 2.6],
                [x, y, 2],
              ],
              2,
            ) + oval(x, y, r * traits.eye * 1.55),
          ),
        )
      : [];
  return [
    place(head.x, head.y, pose.tilt, head.r / 10, [
      ...(traits.crown === "cap"
        ? [place(0.4, -1, 0.06, traits.crownSize, CAP)]
        : []),
      ...MUZZLES[traits.muzzle](pose.eye),
      ...stalks,
      ...eyes.flatMap(([x, y, r]) =>
        eyeMarks(frame, traits, x, traits.eyes === "stalk" ? y : y + down, r),
      ),
    ]),
  ];
}
