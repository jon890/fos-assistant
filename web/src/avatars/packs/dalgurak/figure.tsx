import { useId } from "react";
import {
  AvatarCanvas,
  type AvatarFigureProps,
} from "@/components/agent/avatar-canvas";

/** 끝났을 때 서랍장 위에 꽂는 꽃이다 */
function Flower() {
  return (
    <g className="dalgurak-when-done">
      <path d="M84 24V9" stroke="var(--dalgurak-stem)" strokeWidth="4.2" />
      <g transform="translate(84 4) scale(1.9)">
        <g fill="var(--dalgurak-petal)">
          <circle cy="-4.4" r="3.6" />
          <circle cx="-5" r="3.6" />
          <circle cx="5" r="3.6" />
          <circle cy="3.6" r="3.6" />
        </g>
        <circle r="2.6" fill="var(--dalgurak-pollen)" />
      </g>
    </g>
  );
}

/** 눈이 달린 작은 서랍 둘이다. 자개 테두리와 놋쇠 손잡이가 눈이 된다 */
function EyeDrawers({ pearl }: { pearl: string }) {
  return (
    <>
      <g className="dalgurak-drawer-left">
        <rect
          x="24"
          y="37"
          width="34"
          height="28"
          rx="4"
          fill="var(--dalgurak-fill)"
        />
        <rect
          x="27.5"
          y="40.5"
          width="27"
          height="21"
          rx="2.5"
          fill="none"
          stroke={`url(#${pearl})`}
          strokeWidth="1.5"
        />
        <circle cx="41" cy="51" r="8.4" fill="var(--dalgurak-brass)" />
        <circle
          className="dalgurak-eye dalgurak-pupil"
          cx="41"
          cy="51"
          r="4.6"
          fill="var(--dalgurak-ink)"
        />
        <circle
          className="dalgurak-pupil"
          cx="42.8"
          cy="49"
          r="1.5"
          fill="var(--dalgurak-paper)"
        />
      </g>
      <g className="dalgurak-drawer-right">
        <rect
          x="62"
          y="37"
          width="34"
          height="28"
          rx="4"
          fill="var(--dalgurak-fill)"
        />
        <rect
          x="65.5"
          y="40.5"
          width="27"
          height="21"
          rx="2.5"
          fill="none"
          stroke={`url(#${pearl})`}
          strokeWidth="1.5"
        />
        <circle cx="79" cy="51" r="8.4" fill="var(--dalgurak-brass)" />
        <circle
          className="dalgurak-eye dalgurak-pupil"
          cx="79"
          cy="51"
          r="4.6"
          fill="var(--dalgurak-ink)"
        />
        <circle
          className="dalgurak-pupil"
          cx="80.8"
          cy="49"
          r="1.5"
          fill="var(--dalgurak-paper)"
        />
      </g>
    </>
  );
}

/** 큰 서랍에서 올라오는 연장, 화면, 물음표 쪽지다. 큰 서랍의 앞판이 아래쪽을 가린다 */
function Contents() {
  return (
    <>
      <g className="dalgurak-when-tool dalgurak-rise">
        <path d="M36 92V56l5-6 5 6v36z" fill="var(--dalgurak-pencil)" />
        <path d="M37.6 54l3.4-4 3.4 4z" fill="var(--dalgurak-ink)" />
        <rect
          x="54"
          y="58"
          width="10"
          height="34"
          fill="var(--dalgurak-ruler)"
        />
        <path
          d="M54 64h5M54 70h5M54 76h5"
          stroke="var(--dalgurak-ink)"
          strokeWidth="1.6"
        />
        <path d="M78 92V66" stroke="var(--dalgurak-steel)" strokeWidth="5" />
        <path d="M71 56a8 8 0 1 0 14 0l-3 6h-8z" fill="var(--dalgurak-steel)" />
      </g>
      <g className="dalgurak-when-browser dalgurak-rise">
        <rect
          x="32"
          y="56"
          width="56"
          height="38"
          rx="4"
          fill="var(--dalgurak-paper)"
          stroke="var(--dalgurak-ink)"
          strokeWidth="2.4"
        />
        <path d="M32 64h56" stroke="var(--dalgurak-ink)" strokeWidth="2" />
        <path
          d="M39 70h34M39 76h24"
          stroke="var(--dalgurak-ink)"
          strokeWidth="2"
          strokeLinecap="round"
          opacity="0.7"
        />
      </g>
      <g className="dalgurak-when-waiting dalgurak-bob">
        <path
          d="M66 84V48l34-6v36z"
          fill="var(--dalgurak-paper)"
          stroke="var(--dalgurak-ink)"
          strokeWidth="2.2"
          strokeLinejoin="round"
        />
        <g transform="translate(83 62) scale(1.15)">
          <path
            d="M-4 -4 Q-4 -9 0 -9 Q4.6 -9 4.6 -4.6 Q4.6 -1.4 0 0 L0 2.4"
            fill="none"
            stroke="var(--dalgurak-ink)"
            strokeWidth="2.8"
            strokeLinecap="round"
          />
          <circle cy="7" r="1.8" fill="var(--dalgurak-ink)" />
        </g>
      </g>
    </>
  );
}

/** 입이 달린 큰 서랍의 앞판이다. 손잡이가 입이 된다 */
function BigDrawer({ pearl }: { pearl: string }) {
  return (
    <g className="dalgurak-drawer-big">
      <rect
        x="24"
        y="68"
        width="72"
        height="31"
        rx="4"
        fill="var(--dalgurak-fill)"
      />
      <rect
        x="27.5"
        y="71.5"
        width="65"
        height="24"
        rx="2.5"
        fill="none"
        stroke={`url(#${pearl})`}
        strokeWidth="1.5"
      />
      <g fill={`url(#${pearl})`}>
        <path
          d="M35 83q-5-6 0-8q5 2 0 8q6-5 8 0q-2 5-8 0q5 6 0 8q-5-2 0-8q-6 5-8 0q2-5 8 0z"
          transform="translate(35 83) scale(.75) translate(-35 -83)"
        />
        <path
          d="M85 83q-5-6 0-8q5 2 0 8q6-5 8 0q-2 5-8 0q5 6 0 8q-5-2 0-8q-6 5-8 0q2-5 8 0z"
          transform="translate(85 83) scale(.75) translate(-85 -83)"
        />
      </g>
      <g className="dalgurak-grip">
        <path
          d="M46 79Q60 95 74 79"
          stroke="var(--dalgurak-brass)"
          strokeWidth="5"
          fill="none"
          strokeLinecap="round"
        />
        <circle cx="46" cy="79" r="4" fill="var(--dalgurak-brass-deep)" />
        <circle cx="74" cy="79" r="4" fill="var(--dalgurak-brass-deep)" />
      </g>
    </g>
  );
}

/**
 * 자개를 박은 서랍장 달그락이다. 작은 서랍 둘이 눈, 큰 서랍의 손잡이가 입이다. 도구, 화면, 답 기다림은 큰 서랍이 내려가며 그 안에서 물건이 올라온다.
 *
 * <p>일곱 상태의 표정과 소품을 SVG 하나에 모두 그리고, 무엇을 보이고 어떻게 움직일지는 `data-mood` 와 `data-motion` 을 보고
 * 같은 폴더의 `figure.css` 가 정한다. 안쪽 좌표는 가로 128, 세로 132 로 그린 원본의 것이고 바깥 `g` 가 64×64 자리에 맞춘다.
 */
export function Figure(props: AvatarFigureProps) {
  // useId 의 값에는 SVG 주소 조각에 쓰기 어려운 글자가 들어 있어 영문과 숫자만 남긴다.
  const pearl = `dalgurak${useId().replace(/[^a-zA-Z0-9]/g, "")}`;
  return (
    <AvatarCanvas pack="dalgurak" {...props}>
      <g transform="translate(0.2 -1) scale(0.53)">
        <defs>
          <linearGradient id={pearl} x1="0" y1="0" x2="1" y2="1">
            <stop offset="0" stopColor="var(--dalgurak-pearl-mint)" />
            <stop offset="0.35" stopColor="var(--dalgurak-pearl-pink)" />
            <stop offset="0.65" stopColor="var(--dalgurak-pearl-blue)" />
            <stop offset="1" stopColor="var(--dalgurak-pearl-gold)" />
          </linearGradient>
        </defs>
        <ellipse
          className="dalgurak-shadow"
          fill="var(--dalgurak-shadow)"
          cx="60"
          cy="113"
          rx="42"
          ry="3.6"
        />
        <g className="dalgurak-body">
          <Flower />
          <path
            d="M27 100h11v9q-6 4-11 0zM82 100h11v9q-6 4-11 0z"
            fill="var(--dalgurak-deep)"
          />
          <rect
            x="19"
            y="28"
            width="82"
            height="75"
            rx="8"
            fill="var(--dalgurak-deep)"
          />
          <rect
            x="14"
            y="22"
            width="92"
            height="11"
            rx="5"
            fill="var(--dalgurak-fill)"
          />
          <path
            d="M22 27.5h76"
            stroke={`url(#${pearl})`}
            strokeWidth="2"
            strokeDasharray="9 4 2 4"
            strokeLinecap="round"
          />
          <rect
            x="24"
            y="37"
            width="34"
            height="28"
            rx="4"
            fill="var(--dalgurak-ink)"
            opacity="0.55"
          />
          <rect
            x="62"
            y="37"
            width="34"
            height="28"
            rx="4"
            fill="var(--dalgurak-ink)"
            opacity="0.55"
          />
          <rect
            x="24"
            y="68"
            width="72"
            height="31"
            rx="4"
            fill="var(--dalgurak-ink)"
            opacity="0.75"
          />
          <EyeDrawers pearl={pearl} />
          <g className="dalgurak-when-failed" fill="var(--dalgurak-brass-deep)">
            <path d="M32.6 51a8.4 8.4 0 0 1 16.8 0z" />
            <path d="M70.6 51a8.4 8.4 0 0 1 16.8 0z" />
          </g>
          <Contents />
          <BigDrawer pearl={pearl} />
        </g>
      </g>
    </AvatarCanvas>
  );
}
