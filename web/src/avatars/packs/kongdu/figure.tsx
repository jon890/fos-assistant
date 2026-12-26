import { useId } from "react";
import {
  AvatarCanvas,
  type AvatarFigureProps,
} from "@/components/agent/avatar-canvas";

/** 뒷다리와 몸통, 등의 돌기, 배와 부풀리는 턱이다 */
function Torso() {
  return (
    <>
      <path
        d="M22 92C4 92 2 108 12 110H36ZM98 92C116 92 118 108 108 110H84Z"
        fill="var(--kongdu-deep)"
      />
      <path
        d="M13 86C11 60 30 47 60 47C90 47 109 60 107 86C105 103 88 110 60 110C32 110 15 103 13 86Z"
        fill="var(--kongdu-fill)"
      />
      <g fill="var(--kongdu-deep)" opacity="0.75">
        <circle cx="60" cy="54" r="3.4" />
        <circle cx="50" cy="59" r="2.2" />
        <circle cx="70" cy="59" r="2.6" />
        <circle cx="20" cy="76" r="3" />
        <circle cx="100" cy="77" r="3.2" />
        <circle cx="25" cy="86" r="2" />
        <circle cx="96" cy="87" r="2" />
      </g>
      <path
        d="M27 78Q60 96 93 78C94 100 80 110 60 110C40 110 26 100 27 78Z"
        fill="var(--kongdu-pale)"
      />
      <path
        d="M31 105.5C39 108.5 50 109 60 109C70 109 81 108.5 89 105.5"
        stroke="var(--kongdu-deep)"
        strokeWidth="3.4"
        fill="none"
        strokeLinecap="round"
      />
      <ellipse
        className="kongdu-chin"
        cx="60"
        cy="94"
        rx="25"
        ry="12"
        fill="var(--kongdu-pale)"
        stroke="var(--kongdu-deep)"
        strokeWidth="2"
        strokeOpacity="0.65"
      />
    </>
  );
}

/** 머리 위로 솟은 눈과 넓은 입이다 */
function Face() {
  return (
    <>
      <circle cx="35" cy="43" r="17" fill="var(--kongdu-fill)" />
      <circle cx="85" cy="43" r="17" fill="var(--kongdu-fill)" />
      <g className="kongdu-not-done">
        <circle cx="35" cy="42" r="11.5" fill="var(--kongdu-eye-white)" />
        <circle cx="85" cy="42" r="11.5" fill="var(--kongdu-eye-white)" />
        <g className="kongdu-eyes">
          <rect
            className="kongdu-eye"
            x="28"
            y="37.4"
            width="14"
            height="9.2"
            rx="4.6"
            fill="var(--kongdu-ink)"
          />
          <rect
            className="kongdu-eye"
            x="78"
            y="37.4"
            width="14"
            height="9.2"
            rx="4.6"
            fill="var(--kongdu-ink)"
          />
          <circle cx="38" cy="40" r="1.8" fill="var(--kongdu-eye-white)" />
          <circle cx="88" cy="40" r="1.8" fill="var(--kongdu-eye-white)" />
        </g>
      </g>
      <path
        className="kongdu-when-done"
        d="M25 45q10-13 20 0M75 45q10-13 20 0"
        stroke="var(--kongdu-ink)"
        strokeWidth="4.4"
        fill="none"
        strokeLinecap="round"
      />
      <g className="kongdu-when-failed" fill="var(--kongdu-deep)">
        <path d="M23 42a12 12 0 0 1 24 0z" />
        <path d="M73 42a12 12 0 0 1 24 0z" />
      </g>
      <path
        className="kongdu-not-done kongdu-not-failed"
        d="M27 74Q60 91 93 74"
        stroke="var(--kongdu-line)"
        strokeWidth="3.4"
        fill="none"
        strokeLinecap="round"
      />
      <path
        className="kongdu-when-done"
        d="M27 72Q60 80 93 72Q86 96 60 96Q34 96 27 72Z"
        fill="var(--kongdu-mouth)"
      />
      <path
        className="kongdu-when-done"
        d="M44 92q16-12 32 0q-16 6-32 0z"
        fill="var(--kongdu-tongue)"
      />
      <path
        className="kongdu-when-failed"
        d="M30 82Q60 72 90 82"
        stroke="var(--kongdu-line)"
        strokeWidth="3.4"
        fill="none"
        strokeLinecap="round"
      />
      <circle cx="55" cy="67" r="1.5" fill="var(--kongdu-line)" />
      <circle cx="65" cy="67" r="1.5" fill="var(--kongdu-line)" />
    </>
  );
}

/** 길게 뻗은 혀로 낚은 편지다 */
function Tongue() {
  return (
    <g className="kongdu-when-tool kongdu-tongue">
      <path
        d="M62 82C92 104 122 84 108 40"
        stroke="var(--kongdu-tongue)"
        strokeWidth="7"
        fill="none"
        strokeLinecap="round"
      />
      <g transform="translate(9 8) rotate(-14 97 22)">
        <rect
          x="83"
          y="10"
          width="28"
          height="20"
          rx="3"
          fill="var(--kongdu-paper)"
          stroke="var(--kongdu-outline)"
          strokeWidth="2.2"
        />
        <path
          d="M83 13l14 10 14-10"
          fill="none"
          stroke="var(--kongdu-outline)"
          strokeWidth="2"
        />
      </g>
    </g>
  );
}

/** 두 앞발로 붙든 화면이다. 줄이 위로 흐른다 */
function Screen({ screen }: { screen: string }) {
  return (
    <g className="kongdu-when-browser">
      <rect
        x="26"
        y="74"
        width="68"
        height="38"
        rx="4"
        fill="var(--kongdu-paper)"
        stroke="var(--kongdu-outline)"
        strokeWidth="2.4"
      />
      <path d="M26 81h68" stroke="var(--kongdu-outline)" strokeWidth="2" />
      <circle cx="31" cy="77.6" r="1.4" fill="var(--kongdu-outline)" />
      <clipPath id={screen}>
        <rect x="28" y="83" width="64" height="27" />
      </clipPath>
      <g clipPath={`url(#${screen})`}>
        <g transform="translate(28 83)">
          <g
            className="kongdu-scroll"
            stroke="var(--kongdu-outline)"
            strokeWidth="2"
            strokeLinecap="round"
            opacity="0.7"
          >
            <path d="M4 4h47.6" />
            <path d="M4 10h34" />
            <path d="M4 16h42.16" />
            <path d="M4 22h24.48" />
            <path d="M4 28h47.6" />
            <path d="M4 34h34" />
            <path d="M4 40h42.16" />
            <path d="M4 46h24.48" />
          </g>
        </g>
      </g>
      <path
        d="M20 90q8-4 12 2M100 90q-8-4-12 2"
        stroke="var(--kongdu-deep)"
        strokeWidth="6"
        strokeLinecap="round"
        fill="none"
      />
    </g>
  );
}

/** 물음표 팻말이다 */
function Sign() {
  return (
    <g className="kongdu-when-waiting kongdu-bob">
      <path
        d="M102 100.5V38.5"
        stroke="var(--kongdu-wood)"
        strokeWidth="4"
        strokeLinecap="round"
      />
      <rect
        x="86"
        y="6.5"
        width="32"
        height="34"
        rx="6"
        fill="var(--kongdu-paper)"
        stroke="var(--kongdu-outline)"
        strokeWidth="2.4"
      />
      <g transform="translate(102 24.5) scale(1.2)">
        <path
          d="M-4 -4 Q-4 -9 0 -9 Q4.6 -9 4.6 -4.6 Q4.6 -1.4 0 0 L0 2.4"
          fill="none"
          stroke="var(--kongdu-outline)"
          strokeWidth="2.8"
          strokeLinecap="round"
        />
        <circle cy="7" r="1.8" fill="var(--kongdu-outline)" />
      </g>
    </g>
  );
}

/** 실패의 땀방울과 끝남의 반짝임이다 */
function Marks() {
  return (
    <>
      <g className="kongdu-when-failed kongdu-fall">
        <path d="M108 40q9 12 0 17q-9-5 0-17z" fill="var(--kongdu-drop)" />
      </g>
      <g className="kongdu-when-done">
        <path
          className="kongdu-spark"
          d="M0 -8 L2 -2 L8 0 L2 2 L0 8 L-2 2 L-8 0 L-2 -2Z"
          transform="translate(60 20)"
          fill="var(--kongdu-spark)"
        />
        <path
          className="kongdu-spark"
          d="M0 -8 L2 -2 L8 0 L2 2 L0 8 L-2 2 L-8 0 L-2 -2Z"
          transform="translate(12 34) scale(0.7)"
          fill="var(--kongdu-spark)"
        />
        <path
          className="kongdu-spark"
          d="M0 -8 L2 -2 L8 0 L2 2 L0 8 L-2 2 L-8 0 L-2 -2Z"
          transform="translate(110 30) scale(0.8)"
          fill="var(--kongdu-spark)"
        />
      </g>
    </>
  );
}

/**
 * 깨진 독을 막아 준 옛이야기의 두꺼비 콩두다. 생각할 때 턱을 부풀리고, 도구를 쓸 때 혀를 뻗고, 끝나면 뛰고, 실패하면 납작하게 퍼진다.
 *
 * <p>일곱 상태의 표정과 소품을 SVG 하나에 모두 그리고, 무엇을 보이고 어떻게 움직일지는 `data-mood` 와 `data-motion` 을 보고
 * 같은 폴더의 `figure.css` 가 정한다. 안쪽 좌표는 가로 128, 세로 132 로 그린 원본의 것이고 바깥 `g` 가 64×64 자리에 맞춘다.
 */
export function Figure(props: AvatarFigureProps) {
  // useId 의 값에는 SVG 주소 조각에 쓰기 어려운 글자가 들어 있어 영문과 숫자만 남긴다.
  const screen = `kongdu${useId().replace(/[^a-zA-Z0-9]/g, "")}`;
  return (
    <AvatarCanvas pack="kongdu" {...props}>
      <g transform="translate(-1 -5) scale(0.55)">
        <g className="kongdu-seat">
          <ellipse
            className="kongdu-shadow"
            fill="var(--kongdu-shadow)"
            cx="60"
            cy="112"
            rx="46"
            ry="4"
          />
          <g className="kongdu-body">
            <Torso />
            <Face />
            <path
              className="kongdu-not-browser"
              d="M28 110q-4-10 4-12q9 1 7 12zM92 110q4-10-4-12q-9 1-7 12z"
              fill="var(--kongdu-deep)"
            />
          </g>
          <Tongue />
          <Screen screen={screen} />
          <Sign />
          <Marks />
        </g>
      </g>
    </AvatarCanvas>
  );
}
