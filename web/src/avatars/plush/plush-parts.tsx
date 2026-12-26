import { useId } from "react";

/** 덩어리의 색이다. `main` 은 팩의 본래 색이고 전문 에이전트에서는 고른 색이 된다. 나머지는 모든 팩이 같다 */
export type Tone =
  | "main"
  | "butter"
  | "white"
  | "dark"
  | "ribbon"
  | "gold"
  | "leaf";

type PartProps = {
  /** 그림 하나의 이름이다. `usePlushId` 가 준 값으로, 그라데이션을 자기 그림에서 찾는다 */
  id: string;
  tone: Tone;
  d: string;
};

/** 그림 하나 안에서만 쓰는 이름이다. SVG 주소 조각에 쓰기 어려운 글자를 뺀다 */
export function usePlushId(): string {
  return `plush${useId().replace(/[^a-zA-Z0-9]/g, "")}`;
}

/** 덩어리가 쓰는 그라데이션이다. 색마다 바탕과 그늘을, 모든 색이 함께 쓰는 빛을 하나 둔다 */
export function PlushGradients({
  id,
  tones,
}: {
  id: string;
  tones: readonly Tone[];
}) {
  return (
    <defs>
      {tones.map((tone) => (
        <radialGradient
          key={tone}
          id={`${id}-${tone}`}
          cx="36%"
          cy="24%"
          r="86%"
        >
          <stop offset="0" stopColor={`var(--plush-${tone}-light)`} />
          <stop offset="0.5" stopColor={`var(--plush-${tone}-fill)`} />
        </radialGradient>
      ))}
      {tones.map((tone) => (
        <radialGradient
          key={tone}
          id={`${id}-${tone}-shade`}
          cx="40%"
          cy="32%"
          r="74%"
        >
          <stop
            offset="0.5"
            stopColor={`var(--plush-${tone}-deep)`}
            stopOpacity="0"
          />
          <stop
            offset="1"
            stopColor={`var(--plush-${tone}-deep)`}
            stopOpacity="0.6"
          />
        </radialGradient>
      ))}
      <radialGradient id={`${id}-shine`} cx="60%" cy="66%" r="74%">
        <stop offset="0.62" stopColor="var(--plush-shine)" stopOpacity="0" />
        <stop offset="0.86" stopColor="var(--plush-shine)" stopOpacity="0.45" />
        <stop offset="1" stopColor="var(--plush-shine)" stopOpacity="0.1" />
      </radialGradient>
    </defs>
  );
}

/** 덩어리의 뒤에 그려 바깥쪽 절반만 보이는 테두리다. 밝은 몸을 밝은 바탕과 나누고, 굵기는 plush.css 가 크기에 맞춘다 */
function Edge({ tone, d }: Omit<PartProps, "id">) {
  return (
    <path
      className="plush-edge"
      d={d}
      stroke={`color-mix(in oklab, var(--plush-${tone}-deep) 62%, var(--plush-eye))`}
    />
  );
}

/** 귀, 발, 팔처럼 작은 덩어리다. 그늘과 빛을 그라데이션 두 겹으로 입힌다 */
export function Part({ id, tone, d }: PartProps) {
  return (
    <>
      <Edge tone={tone} d={d} />
      <path d={d} fill={`url(#${id}-${tone})`} />
      <path d={d} fill={`url(#${id}-${tone}-shade)`} />
      <path d={d} fill={`url(#${id}-shine)`} />
    </>
  );
}

/** 겹쳐 그리는 선의 굵기를 정하는 값이다. 겹이 늘어선 모양이 흐린 가장자리와 같아진다 */
const SHADE_STEPS = [-1.28, -0.52, 0, 0.52, 1.28];
const SHINE_STEPS = [-1.1, 0, 1.1];
const SHADE_BLUR = 6;
const SHINE_BLUR = 3;

/** 마크업이 길어지지 않게 소수 둘째 자리까지만 쓴다 */
function short(value: number): number {
  return Math.round(value * 100) / 100;
}

/**
 * 머리와 몸처럼 큰 덩어리다. 윤곽을 따라 도는 그늘과 빛으로 봉제 인형의 두께를 낸다.
 *
 * <p>흐림 필터는 움직일 때마다 다시 계산돼 쓰지 않는다. 대신 윤곽선을 안쪽으로 조금 옮기고 굵기를 달리해 옅게 겹친다.
 * `depth` 는 그늘이 안으로 들어오는 폭, `shade` 는 그늘의 짙기다.
 */
export function Bulk({
  id,
  tone,
  d,
  depth,
  shade = 0.5,
}: PartProps & { depth: number; shade?: number }) {
  const clip = usePlushId();
  return (
    <>
      <Edge tone={tone} d={d} />
      <path d={d} fill={`url(#${id}-${tone})`} />
      <clipPath id={clip}>
        <path d={d} />
      </clipPath>
      <g clipPath={`url(#${clip})`} fill="none" strokeLinejoin="round">
        <g
          stroke={`var(--plush-${tone}-deep)`}
          strokeOpacity={short(1 - (1 - shade) ** (1 / SHADE_STEPS.length))}
          transform={`translate(${short(-depth * 0.22)} ${short(-depth * 0.42)})`}
        >
          {SHADE_STEPS.map((step) => (
            <path
              key={step}
              d={d}
              strokeWidth={short(depth + 2 * SHADE_BLUR * step)}
            />
          ))}
        </g>
        <g
          stroke="var(--plush-shine)"
          strokeOpacity="0.27"
          transform={`translate(${short(depth * 0.13)} ${short(depth * 0.2)})`}
        >
          {SHINE_STEPS.map((step) => (
            <path
              key={step}
              d={d}
              strokeWidth={short(
                Math.max(0.5, depth * 0.34 + 2 * SHINE_BLUR * step),
              )}
            />
          ))}
        </g>
      </g>
    </>
  );
}

/** 덩어리의 뒤에 그려 가장자리로 삐져나오는 짧은 털이다 */
export function Fur({ d }: { d: string }) {
  return (
    <>
      <path className="plush-fur plush-fur-long" d={d} />
      <path className="plush-fur" d={d} />
    </>
  );
}
