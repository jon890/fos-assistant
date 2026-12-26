import { useId } from "react";
import {
  AvatarCanvas,
  type AvatarFigureProps,
} from "@/components/agent/avatar-canvas";

/** 매듭 사이로 꺼내는 연장과 화면이다 */
function Contents() {
  return (
    <>
      <g className="bori-when-tool bori-rise">
        <path d="M52 30V6l5-5 5 5v24z" fill="var(--bori-gold)" />
        <path d="M52 6l5-5 5 5z" fill="var(--bori-outline)" />
        <rect
          x="65"
          y="4"
          width="8"
          height="28"
          rx="1.5"
          fill="var(--bori-mint)"
        />
        <path
          d="M65 10h4M65 16h4M65 22h4"
          stroke="var(--bori-outline)"
          strokeWidth="1.6"
        />
      </g>
      <g className="bori-when-browser bori-rise">
        <rect
          x="37"
          y="-2"
          width="46"
          height="34"
          rx="4"
          fill="var(--bori-paper)"
          stroke="var(--bori-outline)"
          strokeWidth="2.4"
        />
        <path d="M37 6h46" stroke="var(--bori-outline)" strokeWidth="2" />
        <path
          d="M43 13h30M43 19h20M43 25h26"
          stroke="var(--bori-outline)"
          strokeWidth="2"
          strokeLinecap="round"
          opacity="0.7"
        />
      </g>
    </>
  );
}

/** 보자기의 매듭이면서 귀다 */
function KnotEars() {
  return (
    <>
      <g className="bori-ear-left">
        <path
          d="M57 42C46 13 21 6 18 22C16 37 38 46 57 44Z"
          fill="var(--bori-fill)"
        />
        <path
          d="M52 40C43 25 30 18 27 25C26 33 40 40 52 40Z"
          fill="var(--bori-deep)"
        />
      </g>
      <g className="bori-ear-right">
        <path
          d="M63 42C74 13 99 6 102 22C104 37 82 46 63 44Z"
          fill="var(--bori-fill)"
        />
        <path
          d="M68 40C77 25 90 18 93 25C94 33 80 40 68 40Z"
          fill="var(--bori-deep)"
        />
      </g>
    </>
  );
}

/** 조각보로 싼 몸과 앞의 매듭이다 */
function Bundle({ bundle }: { bundle: string }) {
  return (
    <>
      <g clipPath={`url(#${bundle})`}>
        <rect x="10" y="40" width="100" height="74" fill="var(--bori-fill)" />
        <path d="M0 36H44L36 92L30 120H0Z" fill="var(--bori-blue)" />
        <path d="M80 36H124V82L87 86Z" fill="var(--bori-gold)" />
        <path d="M87 86L124 82V120H78Z" fill="var(--bori-mint)" />
        <path d="M43 57L82 55L87 87L37 91Z" fill="var(--bori-face)" />
        <path
          d="M15 92C26 108 94 108 105 92V114H15Z"
          fill="var(--bori-shade)"
          opacity="0.1"
        />
        <path
          d="M44 42L36 92L30 112M80 42L87 86L78 112M43 57L82 55M37 91L87 87L106 84"
          fill="none"
          stroke="var(--bori-stitch)"
          strokeWidth="1.5"
          strokeDasharray="3.4 2.8"
          opacity="0.9"
        />
      </g>
      <path
        d="M52 46C44 50 38 57 30 55L44 41ZM68 46C76 50 82 57 90 55L76 41Z"
        fill="var(--bori-deep)"
      />
      <rect
        x="49"
        y="33"
        width="22"
        height="16"
        rx="7"
        fill="var(--bori-fill)"
      />
      <path
        d="M56 35q-2 6 0 12M64 35q2 6 0 12"
        stroke="var(--bori-deep)"
        strokeWidth="2"
        fill="none"
        strokeLinecap="round"
      />
    </>
  );
}

/** 눈과 입, 볼이다 */
function Face() {
  return (
    <>
      <g className="bori-eyes">
        <ellipse
          className="bori-eye"
          cx="53"
          cy="71"
          rx="3.4"
          ry="4.6"
          fill="var(--bori-face-ink)"
        />
        <ellipse
          className="bori-eye"
          cx="71"
          cy="70"
          rx="3.4"
          ry="4.6"
          fill="var(--bori-face-ink)"
        />
      </g>
      <path
        className="bori-not-done bori-not-failed"
        d="M58 78q2 2.6 4 0q2 2.6 4-.4"
        stroke="var(--bori-face-ink)"
        strokeWidth="2"
        fill="none"
        strokeLinecap="round"
      />
      <path
        className="bori-when-done"
        d="M55 76q7 9 14-.6z"
        fill="var(--bori-face-ink)"
      />
      <path
        className="bori-when-failed"
        d="M56 81q6-5 12-.6"
        stroke="var(--bori-face-ink)"
        strokeWidth="2"
        fill="none"
        strokeLinecap="round"
      />
      <circle cx="46" cy="78" r="3" fill="var(--bori-fill)" opacity="0.45" />
      <circle cx="79" cy="77" r="3" fill="var(--bori-fill)" opacity="0.45" />
    </>
  );
}

/** 매듭에 단 물음표 꼬리표다 */
function Tag() {
  return (
    <g className="bori-when-waiting bori-bob">
      <path
        d="M66 40Q84 34 94 44"
        stroke="var(--bori-outline)"
        strokeWidth="1.8"
        fill="none"
      />
      <path
        d="M88 46l8-7 18 4-2 24-20-3z"
        fill="var(--bori-paper)"
        stroke="var(--bori-outline)"
        strokeWidth="2.2"
        strokeLinejoin="round"
      />
      <g transform="translate(101 55) scale(0.9)">
        <path
          d="M-4 -4 Q-4 -9 0 -9 Q4.6 -9 4.6 -4.6 Q4.6 -1.4 0 0 L0 2.4"
          fill="none"
          stroke="var(--bori-outline)"
          strokeWidth="2.8"
          strokeLinecap="round"
        />
        <circle cy="7" r="1.8" fill="var(--bori-outline)" />
      </g>
    </g>
  );
}

/** 끝났을 때의 반짝임이다 */
function Sparks() {
  return (
    <g className="bori-when-done">
      <path
        className="bori-spark"
        d="M0 -8 L2 -2 L8 0 L2 2 L0 8 L-2 2 L-8 0 L-2 -2Z"
        transform="translate(16 48) scale(0.8)"
        fill="var(--bori-gold)"
      />
      <path
        className="bori-spark"
        d="M0 -8 L2 -2 L8 0 L2 2 L0 8 L-2 2 L-8 0 L-2 -2Z"
        transform="translate(107 44)"
        fill="var(--bori-gold)"
      />
    </g>
  );
}

/**
 * 조각보로 싼 보따리 보리다. 매듭이 귀라서 상태가 귀의 각도에 먼저 나타나고, 도구와 화면은 매듭 사이로 꺼낸다.
 *
 * <p>일곱 상태의 표정과 소품을 SVG 하나에 모두 그리고, 무엇을 보이고 어떻게 움직일지는 `data-mood` 와 `data-motion` 을 보고
 * 같은 폴더의 `figure.css` 가 정한다. 안쪽 좌표는 가로 128, 세로 132 로 그린 원본의 것이고 바깥 `g` 가 64×64 자리에 맞춘다.
 */
export function Figure(props: AvatarFigureProps) {
  // useId 의 값에는 SVG 주소 조각에 쓰기 어려운 글자가 들어 있어 영문과 숫자만 남긴다.
  const bundle = `bori${useId().replace(/[^a-zA-Z0-9]/g, "")}`;
  return (
    <AvatarCanvas pack="bori" {...props}>
      <g transform="translate(0.2 -0.8) scale(0.53)">
        <g className="bori-seat">
          <defs>
            <clipPath id={bundle}>
              <path d="M60 42C84 42 105 62 105 84C105 103 86 110 60 110C34 110 15 103 15 84C15 62 36 42 60 42Z" />
            </clipPath>
          </defs>
          <ellipse
            className="bori-shadow"
            fill="var(--bori-shadow)"
            cx="60"
            cy="111"
            rx="40"
            ry="4"
          />
          <g className="bori-body">
            <Contents />
            <KnotEars />
            <Bundle bundle={bundle} />
            <Face />
          </g>
          <Tag />
          <Sparks />
        </g>
      </g>
    </AvatarCanvas>
  );
}
