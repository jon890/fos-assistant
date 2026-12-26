import type { CSSProperties, ReactNode } from "react";
import {
  AvatarCanvas,
  type AvatarFigureProps,
} from "@/components/agent/avatar-canvas";
import { Face, type FacePlace } from "./plush-face";
import { Fur, Part, PlushGradients, type Tone } from "./plush-parts";
import { Bubbles, Lens, Marks, Tablet } from "./plush-props";
import { softRect } from "./shapes";

/** 양쪽 어깨의 자리와 팔의 크기다 */
export type ArmPlace = {
  left: number;
  right: number;
  y: number;
  length: number;
  width: number;
  tone?: Tone;
};

/** 인형마다 다른 자리다. 좌표는 200×200 자리의 것이다 */
export type PlushPlaces = {
  face: FacePlace;
  arms: ArmPlace;
  /** 태블릿을 드는 높이다 */
  tablet: number;
  /** 쓰는 색이다 */
  tones: readonly Tone[];
  /** 바닥에 서지 않고 떠 있다 */
  floating?: boolean;
  furry?: boolean;
};

function Arm({
  id,
  x,
  side,
  furry,
  place: { y, length, width, tone = "main" },
  children,
}: {
  id: string;
  x: number;
  side: "left" | "right";
  furry: boolean;
  place: ArmPlace;
  children?: ReactNode;
}) {
  const d = softRect(-width / 2, -width / 2, width, length, width / 2 - 0.1);
  return (
    <g transform={`translate(${x} ${y})`}>
      <g className={`plush-arm-${side}`}>
        {children}
        {furry ? <Fur d={d} /> : null}
        <Part id={id} tone={tone} d={d} />
      </g>
    </g>
  );
}

/**
 * 둥근 몸에 큰 두 눈과 짧은 팔이 있는 인형 모습 팩의 공용 그림이다(docs/features/chat/assistant-avatars/design.md 의 「인형 모습」).
 *
 * <p>팩은 몸(`body`)과 얼굴 위에 얹는 것(`front`), 자리(`places`)만 정한다. 표정과 팔, 소품, 상태마다의 움직임은 여기와 같은 폴더의
 * `plush.css` 가 갖는다. 안쪽 좌표는 200×200 이고 바깥 `g` 가 64×64 자리에 맞춘다.
 */
export function PlushFigure({
  id,
  pack,
  places,
  body,
  front,
  ...props
}: AvatarFigureProps & {
  /** `usePlushId` 가 준 값이다 */
  id: string;
  pack: string;
  places: PlushPlaces;
  body: ReactNode;
  front?: ReactNode;
}) {
  const { face, arms, tablet, tones, floating = false, furry = false } = places;
  // 팩의 색은 팩의 figure.css 가 팩 이름으로 시작하는 변수로 갖는다. 공용 스타일이 팩 이름을 보지 않게 여기서 이어 준다.
  const own = {
    "--plush-own-light": `var(--${pack}-light)`,
    "--plush-own-fill": `var(--${pack}-fill)`,
    "--plush-own-deep": `var(--${pack}-deep)`,
  } as CSSProperties;
  return (
    <AvatarCanvas pack={pack} {...props}>
      <g
        className={floating ? "plush plush-floating" : "plush"}
        style={own}
        transform="translate(-2.5 -2.6) scale(0.345)"
      >
        <PlushGradients id={id} tones={tones} />
        <ellipse
          className="plush-ground"
          cx="100"
          cy="187"
          rx={floating ? 34 : 46}
          ry="6"
        />
        <g className="plush-whole">
          <g className="plush-tilt">
            {body}
            <Face {...face} />
            {front}
            <Tablet clip={`${id}-page`} y={tablet} />
            <Arm id={id} x={arms.left} side="left" furry={furry} place={arms} />
            <Arm id={id} x={arms.right} side="right" furry={furry} place={arms}>
              <Lens reach={arms.length} />
            </Arm>
          </g>
        </g>
        <Bubbles />
        <Marks />
      </g>
    </AvatarCanvas>
  );
}
