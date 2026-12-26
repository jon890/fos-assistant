import { useId } from "react";
import {
  AvatarCanvas,
  type AvatarFigureProps,
} from "@/components/agent/avatar-canvas";

/** 실타래에 엇갈려 꽂은 뜨개바늘 둘이다 */
function Needles() {
  return (
    <g className="tarae-when-tool">
      <g className="tarae-needle-left">
        <path
          d="M12 22L104 108"
          stroke="var(--tarae-needle)"
          strokeWidth="5"
          strokeLinecap="round"
        />
        <circle cx="11" cy="20" r="6" fill="var(--tarae-bead-red)" />
      </g>
      <g className="tarae-needle-right">
        <path
          d="M98 22L6 108"
          stroke="var(--tarae-needle)"
          strokeWidth="5"
          strokeLinecap="round"
        />
        <circle cx="99" cy="20" r="6" fill="var(--tarae-bead-gold)" />
      </g>
    </g>
  );
}

/** 감긴 실의 결을 넣은 몸이다 */
function Ball({ ball }: { ball: string }) {
  return (
    <>
      <circle cx="54" cy="70" r="38" fill="var(--tarae-fill)" />
      <g
        clipPath={`url(#${ball})`}
        fill="none"
        strokeWidth="3"
        strokeLinecap="round"
      >
        <g stroke="var(--tarae-pale)" opacity="0.75">
          <path d="M10 46Q40 20 84 36M8 54Q42 27 92 46M10 62Q22 50 34 46" />
        </g>
        <g stroke="var(--tarae-deep)" opacity="0.85">
          <path d="M16 92Q50 112 94 82M14 84Q30 98 50 100M26 106Q60 116 92 92" />
        </g>
        <g stroke="var(--tarae-deep)" opacity="0.55">
          <path d="M78 34Q100 62 84 104M70 32Q94 60 78 106" />
        </g>
        <g stroke="var(--tarae-pale)" opacity="0.6">
          <path d="M28 36Q6 66 24 104M36 33Q14 58 18 78" />
        </g>
      </g>
    </>
  );
}

/** 눈과 입이다 */
function Face() {
  return (
    <>
      <g className="tarae-not-done">
        <circle cx="42" cy="68" r="10" fill="var(--tarae-eye-white)" />
        <circle cx="68" cy="68" r="10" fill="var(--tarae-eye-white)" />
        <g className="tarae-eyes">
          <circle
            className="tarae-eye"
            cx="43.4"
            cy="68.6"
            r="5.4"
            fill="var(--tarae-ink)"
          />
          <circle
            className="tarae-eye"
            cx="69.4"
            cy="68.6"
            r="5.4"
            fill="var(--tarae-ink)"
          />
          <circle cx="45.4" cy="66.4" r="1.8" fill="var(--tarae-eye-white)" />
          <circle cx="71.4" cy="66.4" r="1.8" fill="var(--tarae-eye-white)" />
        </g>
      </g>
      <path
        className="tarae-when-done"
        d="M33 70q9-11 18 0M59 70q9-11 18 0"
        stroke="var(--tarae-ink)"
        strokeWidth="4"
        fill="none"
        strokeLinecap="round"
      />
      <path
        className="tarae-not-done tarae-not-failed"
        d="M51 82q4 3.6 8 0"
        stroke="var(--tarae-ink)"
        strokeWidth="2.8"
        fill="none"
        strokeLinecap="round"
      />
      <path
        className="tarae-when-done"
        d="M46 80q9 11 18 0z"
        fill="var(--tarae-ink)"
      />
      <g className="tarae-when-failed">
        <path
          d="M31 66a11 11 0 0 1 22 0zM57 66a11 11 0 0 1 22 0z"
          fill="var(--tarae-deep)"
        />
        <path
          d="M49 86q6-5 12 0"
          stroke="var(--tarae-ink)"
          strokeWidth="2.8"
          fill="none"
          strokeLinecap="round"
        />
      </g>
    </>
  );
}

/** 풀려 나온 실 한 가닥이다. 상태마다 다른 모양을 그린다 */
function Yarn() {
  return (
    <g
      fill="none"
      stroke="var(--tarae-deep)"
      strokeWidth="4"
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      <path className="tarae-when-idle" d="M86 90Q92 108 102 104T116 108" />
      <path
        className="tarae-when-thinking tarae-draw"
        pathLength="100"
        d="M88 52C98 44 92 34 98 32C112 28 118 14 104 8C92 4 84 18 94 23C102 26 107 18 102 15"
      />
      <path className="tarae-when-tool" d="M88 92Q98 108 112 100" />
      <path
        className="tarae-when-waiting tarae-draw"
        pathLength="100"
        d="M90 60C98 58 104 54 104 46C104 34 118 32 116 18C114 4 94 4 94 18"
      />
      <circle
        className="tarae-when-waiting"
        cx="104"
        cy="62"
        r="3.4"
        fill="var(--tarae-deep)"
        stroke="none"
      />
      <path
        className="tarae-when-done tarae-draw"
        pathLength="100"
        d="M88 54C96 50 100 46 101 40C84 28 86 10 95 11C100 12 102 17 102 20C103 14 107 9 112 11C121 15 116 30 101 40"
      />
      <path
        className="tarae-when-failed"
        strokeWidth="3.4"
        d="M20 50C50 30 96 60 88 84C78 108 22 100 26 74C30 52 98 40 104 70C108 94 60 92 70 60C78 34 116 44 110 58M88 100Q104 92 100 108T116 104"
      />
    </g>
  );
}

/** 실로 테두리를 그린 화면이다 */
function YarnWindow() {
  return (
    <g className="tarae-when-browser">
      <rect
        x="50"
        y="68"
        width="66"
        height="42"
        rx="5"
        fill="var(--tarae-paper)"
      />
      <path
        className="tarae-draw"
        pathLength="100"
        d="M48 90V72Q48 66 54 66H112Q118 66 118 72V104Q118 110 112 110H54Q48 110 48 104V90M48 77H118"
        fill="none"
        stroke="var(--tarae-deep)"
        strokeWidth="4"
        strokeLinejoin="round"
      />
      <path
        d="M58 86h40M58 94h26M58 102h34"
        stroke="var(--tarae-deep)"
        strokeWidth="3"
        strokeLinecap="round"
        opacity="0.65"
      />
    </g>
  );
}

/**
 * 이야기를 감아 두는 실타래 타래다. 오른쪽으로 풀려 나온 실 한 가닥이 상태마다 소용돌이, 화면, 물음표, 하트를 그리고, 실패하면 몸 위로 엉킨다.
 *
 * <p>일곱 상태의 표정과 소품을 SVG 하나에 모두 그리고, 무엇을 보이고 어떻게 움직일지는 `data-mood` 와 `data-motion` 을 보고
 * 같은 폴더의 `figure.css` 가 정한다. 안쪽 좌표는 가로 128, 세로 132 로 그린 원본의 것이고 바깥 `g` 가 64×64 자리에 맞춘다.
 */
export function Figure(props: AvatarFigureProps) {
  // useId 의 값에는 SVG 주소 조각에 쓰기 어려운 글자가 들어 있어 영문과 숫자만 남긴다.
  const ball = `tarae${useId().replace(/[^a-zA-Z0-9]/g, "")}`;
  return (
    <AvatarCanvas pack="tarae" {...props}>
      <g transform="translate(0.2 -2) scale(0.53)">
        <defs>
          <clipPath id={ball}>
            <circle cx="54" cy="70" r="38" />
          </clipPath>
        </defs>
        <ellipse
          className="tarae-shadow"
          fill="var(--tarae-shadow)"
          cx="56"
          cy="111"
          rx="38"
          ry="4"
        />
        <Needles />
        <g className="tarae-body">
          <Ball ball={ball} />
          <Face />
        </g>
        <Yarn />
        <YarnWindow />
      </g>
    </AvatarCanvas>
  );
}
