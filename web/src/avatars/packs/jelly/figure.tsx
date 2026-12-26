import { useId } from "react";
import {
  AvatarCanvas,
  type AvatarFigureProps,
} from "@/components/agent/avatar-canvas";

/** 젤리 몸의 윤곽이다. 그라데이션 몸과 얇은 윤곽선이 같은 경로를 쓴다 */
const BODY =
  "M32 11 C46 11 54 27 54 40 C54 50 44 54 32 54 C20 54 10 50 10 40 C10 27 18 11 32 11 Z";

/** 눈 하나다. 흰 점이 빛을 받은 쪽에 있다 */
function Eye({ x }: { x: number }) {
  return (
    <g className="jelly-eye">
      <circle className="jelly-ink" cx={x} cy={34} r={3.2} />
      <circle className="jelly-glint" cx={x + 1} cy={32.9} r={1.1} />
    </g>
  );
}

/**
 * 말랑 젤리다(docs/features/chat/agent-avatar/spec.md 의 DECISION3, design.md 의 「캐릭터 그림(PR2)」).
 *
 * <p>일곱 상태의 표정과 소품을 SVG 하나에 모두 그리고, 무엇을 보이고 어떻게 움직일지는 `data-mood` 와 `data-motion` 을 보고
 * 같은 폴더의 `figure.css` 가 정한다. 상태가 바뀌어도 같은 요소에서 속성만 바뀐다.
 */
export function Figure(props: AvatarFigureProps) {
  // useId 의 값에는 SVG 주소 조각에 쓰기 어려운 글자가 들어 있어 영문과 숫자만 남긴다.
  const id = `jelly${useId().replace(/[^a-zA-Z0-9]/g, "")}`;
  const fill = `${id}-fill`;
  const screen = `${id}-screen`;
  return (
    <AvatarCanvas pack="jelly" {...props}>
      <defs>
        <radialGradient id={fill} cx="36%" cy="30%" r="78%">
          <stop offset="0" className="jelly-stop-shine" />
          <stop offset="0.28" className="jelly-stop-fill" />
          <stop offset="1" className="jelly-stop-deep" />
        </radialGradient>
        <clipPath id={screen}>
          <rect x="16" y="46" width="32" height="13" />
        </clipPath>
      </defs>
      <ellipse className="jelly-shadow" cx="32" cy="57" rx="18" ry="3" />
      <g className="jelly-body">
        <g className="jelly-jig">
          <path d={BODY} fill={`url(#${fill})`} />
          <path className="jelly-line jelly-thin" d={BODY} />
          <ellipse
            className="jelly-shine"
            cx="23"
            cy="20"
            rx="6"
            ry="3.4"
            transform="rotate(-28 23 20)"
          />
          <ellipse className="jelly-blush" cx="20" cy="41" rx="3.5" ry="2" />
          <ellipse className="jelly-blush" cx="44" cy="41" rx="3.5" ry="2" />
          <g className="jelly-eyes">
            <Eye x={25} />
            <Eye x={39} />
          </g>
          <g className="jelly-eyes-happy">
            <path className="jelly-line" d="M21 34 Q25 29 29 34" />
            <path className="jelly-line" d="M35 34 Q39 29 43 34" />
          </g>
          <path
            className="jelly-line jelly-mouth-smile"
            d="M29 41 Q32 44 35 41"
          />
          <circle
            className="jelly-line jelly-mouth-o"
            cx="33"
            cy="42"
            r="1.8"
          />
          <path className="jelly-line jelly-mouth-flat" d="M29 43 L35 43" />
          <path
            className="jelly-line jelly-mouth-grin"
            d="M26 40 Q32 47 38 40"
          />
          <path
            className="jelly-line jelly-mouth-wave"
            d="M27 45 Q30 42.5 32 45 Q34 47.5 37 45"
          />
        </g>
      </g>
      <g className="jelly-prop jelly-prop-thinking">
        <circle className="jelly-ink" cx="46" cy="11" r="2.2" />
        <circle className="jelly-ink" cx="53" cy="8" r="2.6" />
        <circle className="jelly-ink" cx="60" cy="5" r="3" />
      </g>
      <g className="jelly-prop jelly-prop-tool">
        <circle className="jelly-line jelly-surface" cx="50" cy="49" r="6" />
        <path className="jelly-line" d="M54.5 53.5 L60 59" />
      </g>
      <g className="jelly-prop jelly-prop-browser">
        <rect
          className="jelly-line jelly-surface"
          x="14"
          y="40"
          width="36"
          height="21"
          rx="3"
        />
        <path className="jelly-line jelly-thin" d="M14 45 L50 45" />
        <g clipPath={`url(#${screen})`}>
          <g className="jelly-scroll">
            <path className="jelly-line jelly-thin" d="M19 50 L44 50" />
            <path className="jelly-line jelly-thin" d="M19 55 L37 55" />
            <path className="jelly-line jelly-thin" d="M19 60 L30 60" />
            <path className="jelly-line jelly-thin" d="M19 65 L44 65" />
            <path className="jelly-line jelly-thin" d="M19 70 L37 70" />
            <path className="jelly-line jelly-thin" d="M19 75 L30 75" />
          </g>
        </g>
      </g>
      <g className="jelly-prop jelly-prop-waiting">
        <circle className="jelly-line jelly-surface" cx="54" cy="12" r="8" />
        <path
          className="jelly-line"
          d="M51.5 9.5 Q51.5 6.5 54 6.5 Q56.5 6.5 56.5 9 Q56.5 11 54 12 L54 13.5"
        />
        <circle className="jelly-ink" cx="54" cy="16.6" r="1.2" />
      </g>
      <g className="jelly-prop jelly-prop-done">
        <path
          className="jelly-spark"
          d="M54 3 L56 9 L62 11 L56 13 L54 19 L52 13 L46 11 L52 9 Z"
        />
      </g>
      <g className="jelly-prop jelly-prop-failed">
        <path className="jelly-drop" d="M52 16 Q56 23 52 26 Q48 23 52 16 Z" />
      </g>
    </AvatarCanvas>
  );
}
