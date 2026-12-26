/** 상태를 알리는 소품이다. 모든 인형이 같은 것을 쓰고 보일 때는 plush.css 가 정한다. */

const PAGE_LINES = [48, 34, 54, 26, 48, 34, 54, 26];

/** 두 팔로 든 태블릿이다. 줄이 위로 흐른다 */
export function Tablet({ clip, y }: { clip: string; y: number }) {
  return (
    <g className="plush-when-browser" transform={`translate(61 ${y})`}>
      <rect width="78" height="46" rx="9" fill="var(--plush-frame)" />
      <rect
        x="5"
        y="5"
        width="68"
        height="36"
        rx="5"
        fill="var(--plush-paper)"
      />
      <clipPath id={clip}>
        <rect x="7" y="6" width="64" height="34" rx="4" />
      </clipPath>
      <g clipPath={`url(#${clip})`}>
        <g className="plush-scroll">
          {PAGE_LINES.map((width, index) => (
            <rect
              key={index}
              x="11"
              y={11 + index * 9}
              width={width}
              height="4.4"
              rx="2.2"
              fill={
                index % 4 === 0
                  ? "var(--plush-accent)"
                  : "var(--plush-page-line)"
              }
            />
          ))}
        </g>
      </g>
    </g>
  );
}

/** 팔 끝에 든 돋보기다. `reach` 는 어깨에서 손끝까지의 길이다 */
export function Lens({ reach }: { reach: number }) {
  return (
    <g className="plush-when-tool" transform={`translate(0 ${reach})`}>
      <g className="plush-lens">
        <path
          d="M0 -8V11"
          stroke="var(--plush-handle)"
          strokeWidth="7"
          strokeLinecap="round"
        />
        <circle
          cy="25"
          r="15"
          fill="var(--plush-glass)"
          fillOpacity="0.85"
          stroke="var(--plush-accent)"
          strokeWidth="6"
        />
        <path
          d="M-7 22a8 8 0 0 1 6 -6"
          stroke="var(--plush-shine)"
          strokeWidth="3"
          fill="none"
          strokeLinecap="round"
        />
      </g>
    </g>
  );
}

function Bubble({
  when,
  children,
}: {
  when: string;
  children: React.ReactNode;
}) {
  return (
    <g className={when}>
      <g className="plush-bubble">
        <path
          d="M150 12H178Q190 12 190 24V36Q190 48 178 48H168L158 58L158 48H150Q138 48 138 36V24Q138 12 150 12Z"
          fill="var(--plush-paper)"
          stroke="var(--plush-paper-edge)"
          strokeWidth="2"
        />
        {children}
      </g>
    </g>
  );
}

/** 생각 중의 점 셋과 답 기다림의 물음표를 담은 말풍선이다 */
export function Bubbles() {
  return (
    <>
      <Bubble when="plush-when-thinking">
        <g className="plush-dots" fill="var(--plush-dot)">
          <circle cx="152" cy="30" r="4.2" />
          <circle cx="164" cy="30" r="4.2" />
          <circle cx="176" cy="30" r="4.2" />
        </g>
      </Bubble>
      <Bubble when="plush-when-waiting">
        <path
          d="M158 25Q158 18.5 164.5 18.5Q171 18.5 171 24.5Q171 29 164.5 31V34"
          fill="none"
          stroke="var(--plush-ask)"
          strokeWidth="4.6"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
        <circle cx="164.5" cy="41" r="2.8" fill="var(--plush-ask)" />
      </Bubble>
    </>
  );
}

const STARS = [
  { x: 30, y: 52, size: 1.3, color: "var(--plush-star)" },
  { x: 172, y: 40, size: 1.6, color: "var(--plush-star)" },
  { x: 182, y: 84, size: 0.8, color: "var(--plush-star-pink)" },
  { x: 20, y: 92, size: 0.8, color: "var(--plush-star-blue)" },
];

/** 끝남의 반짝임과 실패의 물방울이다 */
export function Marks() {
  return (
    <>
      <g className="plush-when-done">
        {STARS.map(({ x, y, size, color }) => (
          <g key={color + x} transform={`translate(${x} ${y}) scale(${size})`}>
            <g className="plush-star">
              <path
                className="plush-spark"
                d="M0 -10Q1.8 -1.8 10 0Q1.8 1.8 0 10Q-1.8 1.8 -10 0Q-1.8 -1.8 0 -10Z"
                fill={color}
              />
            </g>
          </g>
        ))}
      </g>
      <g className="plush-when-failed">
        <path
          className="plush-drop"
          d="M170 50Q182 68 170 75Q158 68 170 50Z"
          fill="var(--plush-drop)"
          stroke="var(--plush-paper)"
          strokeWidth="2"
        />
      </g>
    </>
  );
}
