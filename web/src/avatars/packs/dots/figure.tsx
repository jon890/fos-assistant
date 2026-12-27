import type { ReactNode } from "react";
import { avatarSeed, remember } from "@/avatars/name-seed";
import {
  AvatarCanvas,
  type AvatarFigureProps,
} from "@/components/agent/avatar-canvas";
import type { AvatarMood } from "@/lib/avatar-look";
import { type Dot, type Eye, type Scene, sceneOf } from "./scene";
import { type Traits, traitsOf } from "./traits";

/** 작은 자리와 큰 자리에서 한 줄에 놓는 점의 수다. 어느 쪽을 보일지는 figure.css 가 자리의 크기로 고른다 */
const COUNTS = { small: 9, big: 17 };
/** 상태가 바뀔 때 서로 다른 곳에서 모여드는 무리의 수다 */
const FLOCKS = 3;

type Stitch = Traits["stitch"];

const round = (value: number) => Number(value.toFixed(2));

/** 점 하나의 선이다. 점마다 요소를 만들지 않고 선 하나에 이어 붙인다. 구슬과 타일은 길이가 거의 없는 선의 끝 모양이다 */
function dotPath(stitch: Stitch, x: number, y: number, size: number): string {
  const move = (left: number, up: number) =>
    `M${round(x + left)} ${round(y + up)}`;
  if (stitch === "cross") {
    const arm = round(0.33 * size);
    const line = arm * 2;
    return `${move(-arm, -arm)}l${line} ${line}${move(arm, -arm)}l${-line} ${line}`;
  }
  if (stitch === "grain")
    return `${move(-0.17 * size, 0.13 * size)}l${round(0.34 * size)} ${round(-0.26 * size)}`;
  return `${move(0, 0)}h.01`;
}

const STITCH_WIDTH = { bead: 0.94, tile: 0.84, grain: 0.68, cross: 0.32 };

function strokeOf(stitch: Stitch, size: number) {
  return {
    strokeWidth: round(STITCH_WIDTH[stitch] * size),
    strokeLinecap: stitch === "tile" ? ("square" as const) : ("round" as const),
  };
}

/** 색과 크기가 같은 점을 선 하나로 모은다. 점이 백 개를 넘어도 요소는 몇 개뿐이다 */
function Dots({ dots, stitch }: { dots: Dot[]; stitch: Stitch }) {
  const paths = new Map<string, { pale: boolean; size: number; d: string }>();
  for (const dot of dots) {
    const size = Math.max(1, Math.round(dot.size * 5)) / 5;
    const key = `${dot.pale}/${size}`;
    const path = paths.get(key) ?? { pale: dot.pale, size, d: "" };
    path.d += dotPath(stitch, dot.x, dot.y, size);
    paths.set(key, path);
  }
  return [...paths].map(([key, { pale, size, d }]) => (
    <path
      key={key}
      d={d}
      stroke={pale ? "var(--dots-pale)" : "var(--dots-fill)"}
      {...strokeOf(stitch, size)}
    />
  ));
}

/** 색이 다른 점이다. 십자수는 별처럼 한 번 더 겹친다 */
function Heart({ size, stitch }: { size: number; stitch: Stitch }) {
  const plus = round(0.47 * size);
  const star =
    stitch === "cross" ? `M${-plus} 0h${plus * 2}M0 ${-plus}v${plus * 2}` : "";
  return (
    <path
      className="dots-heart"
      d={dotPath(stitch, 0, 0, size) + star}
      stroke="var(--dots-heart)"
      {...strokeOf(stitch, size)}
    />
  );
}

function EyeShape({
  eye: { x, y, rx, ry, look },
  square,
}: {
  eye: Eye;
  square: boolean;
}) {
  if (look === "lid")
    return (
      <path
        d={`M${round(x - rx)} ${round(y - ry * 0.4)}q${round(rx)} ${round(ry * 1.9)} ${round(rx * 2)} 0`}
        stroke="var(--dots-eye)"
        strokeWidth={round(rx * 0.55)}
        strokeLinecap="round"
      />
    );
  const oval = (share: number, fill: string, left = 0, up = 0) => (
    <rect
      x={round(x + rx * left - rx * share)}
      y={round(y + ry * up - ry * share)}
      width={round(rx * share * 2)}
      height={round(ry * share * 2)}
      rx={round(rx * share * (square ? 0.4 : 1))}
      ry={round((square ? rx * 0.4 : ry) * share)}
      fill={fill}
    />
  );
  return (
    <g className="dots-eye">
      {oval(1, "var(--dots-eye)")}
      {oval(0.68, "var(--dots-pupil)", 0.08, 0.05)}
      {oval(0.3, "var(--dots-glint)", 0.34, -0.4)}
    </g>
  );
}

function Mouth({ points, width }: { points: Scene["mouth"]; width: number }) {
  if (points.length === 0) return null;
  const [[x, y], ...rest] = points;
  const line = rest.map(([left, up]) => `L${round(left)} ${round(up)}`);
  return (
    <path
      d={`M${round(x)} ${round(y)}${line.join("") || "h.01"}`}
      stroke="var(--dots-eye)"
      strokeWidth={round(width)}
      strokeLinecap="round"
      strokeLinejoin="round"
    />
  );
}

/** 머리 위를 도는 점들이다. 가로와 세로로 따로 오가는 두 움직임이 겹쳐 납작한 원을 그린다 */
function Orbit({
  orbit,
  size,
  stitch,
}: {
  orbit: NonNullable<Scene["orbit"]>;
  size: number;
  stitch: Stitch;
}) {
  return (
    <g transform={`translate(0 ${round(orbit.y)})`}>
      {orbit.angles.map((angle, at) => (
        <g
          key={angle}
          className={`dots-orbit-across dots-late-${at}`}
          transform={`translate(${round(Math.cos(angle) * orbit.rx)} 0)`}
        >
          <g
            className={`dots-orbit-down dots-late-${at}`}
            transform={`translate(0 ${round(Math.sin(angle) * orbit.ry)})`}
          >
            {at === 0 ? (
              <Heart size={size} stitch={stitch} />
            ) : (
              <Dots
                stitch={stitch}
                dots={[
                  { x: 0, y: 0, size: 1.2 - at * 0.15, pale: at % 2 === 0 },
                ]}
              />
            )}
          </g>
        </g>
      ))}
    </g>
  );
}

function Layer({
  size,
  traits,
  mood,
  moving,
}: {
  size: keyof typeof COUNTS;
  traits: Traits;
  mood: AvatarMood;
  moving: boolean;
}) {
  const count = COUNTS[size];
  const scene = sceneOf(traits, mood, count);
  const { stitch } = traits;
  const { heart, orbit } = scene;
  // 멈춘 그림은 모여들지 않으므로 무리를 나누지 않는다. 지난 대화의 그림은 대부분 멈춰 있다.
  const flocks = moving ? FLOCKS : 1;
  return (
    <g
      className={`dots-${size}`}
      transform={`translate(32 32) scale(${round(64 / (count + 0.3))})`}
    >
      <g className="dots-body">
        {Array.from({ length: flocks }, (_, flock) => (
          <g key={flock} className={`dots-flock-${flock}`}>
            <Dots
              stitch={stitch}
              dots={scene.dots.filter(
                (_dot, at) => (at * 7) % flocks === flock,
              )}
            />
          </g>
        ))}
        {scene.eyes.map((eye) => (
          <EyeShape key={eye.x} eye={eye} square={stitch === "tile"} />
        ))}
        <Mouth points={scene.mouth} width={scene.mouthWidth} />
        {orbit ? null : (
          <g transform={`translate(${round(heart.x)} ${round(heart.y)})`}>
            <Heart size={heart.size} stitch={stitch} />
          </g>
        )}
      </g>
      {orbit ? <Orbit orbit={orbit} size={heart.size} stitch={stitch} /> : null}
    </g>
  );
}

const drawing = remember(
  (key: `${AvatarMood}/${"still" | "moving"}`, seed): ReactNode => {
    const [mood, motion] = key.split("/") as [AvatarMood, string];
    const traits = traitsOf(seed);
    const shared = { traits, mood, moving: motion === "moving" };
    return (
      // 상태가 바뀌면 새로 그려 점들이 다시 모여든다.
      <g
        key={key}
        className={`dots-thread dots-thread-${traits.thread}`}
        fill="none"
      >
        <Layer size="small" {...shared} />
        <Layer size="big" {...shared} />
      </g>
    );
  },
);

/**
 * 점들이 모여 사는 술래다. 이름마다 점의 생김새, 모인 모양, 색, 얼굴이 다르고, 색이 다른 점 하나가 어느 상태에나 있다.
 *
 * <p>상태마다 점들이 얼굴, 불꽃, 돋보기, 모래시계, 체크 표시, 무너진 더미로 모인다. 그 상태의 점만 그리고, 색과 움직임은 같은 폴더의
 * `figure.css` 가 정한다.
 */
export function Figure({ name, ...props }: AvatarFigureProps) {
  const motion = props.motion === "still" ? "still" : "moving";
  return (
    <AvatarCanvas pack="dots" {...props}>
      {drawing(`${props.mood}/${motion}`, avatarSeed(name))}
    </AvatarCanvas>
  );
}
