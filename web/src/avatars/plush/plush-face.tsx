/** 얼굴의 자리다. `y` 는 눈높이, `gap` 은 가운데에서 눈까지의 거리, `scale` 은 눈과 입의 크기다 */
export type FacePlace = {
  y: number;
  gap: number;
  scale: number;
  /** 입을 더 내릴 만큼이다. 주둥이가 있는 얼굴이 쓴다 */
  mouthDrop?: number;
  /** 화면 속에서 빛나는 얼굴이다. 눈의 흰 점이 없고 모두 한 색이다 */
  glow?: boolean;
};

function Eye({ x, glow }: { x: number; glow: boolean }) {
  return (
    <g transform={`translate(${x} 0)`}>
      <g className="plush-eye">
        <ellipse rx="7.4" ry="9.6" fill="var(--plush-ink)" />
        {glow ? null : (
          <g fill="var(--plush-shine)">
            <circle cx="2.4" cy="-3.6" r="2.9" />
            <circle cx="-2.3" cy="3.8" r="1.4" opacity="0.85" />
          </g>
        )}
      </g>
    </g>
  );
}

function Mouths({ glow }: { glow: boolean }) {
  return (
    <>
      <path
        className="plush-line plush-not-waiting plush-not-done plush-not-failed"
        d="M-6 0Q0 6.5 6 0"
      />
      <path className="plush-line plush-when-failed" d="M-6 5Q0 -1 6 5" />
      <ellipse
        className="plush-when-waiting"
        cy="3"
        rx="3.4"
        ry="4"
        fill={glow ? "var(--plush-ink)" : "var(--plush-mouth-edge)"}
      />
      <path
        className="plush-when-done"
        d="M-9 -1H9Q7 12 0 12Q-7 12 -9 -1Z"
        fill={glow ? "var(--plush-ink)" : "var(--plush-mouth)"}
        stroke={glow ? "var(--plush-ink)" : "var(--plush-mouth-edge)"}
        strokeWidth="2"
        strokeLinejoin="round"
      />
    </>
  );
}

/** 큰 두 눈과 볼, 입이다. 상태마다의 표정을 모두 그려 둔다 */
export function Face({
  y,
  gap,
  scale,
  mouthDrop = 0,
  glow = false,
}: FacePlace) {
  const eye = gap / scale;
  return (
    <g
      className={glow ? "plush-glow" : undefined}
      transform={`translate(100 ${y}) scale(${scale})`}
    >
      <g fill="var(--plush-cheek)" opacity="0.5">
        <ellipse cx={-eye - 12} cy="13" rx="8.5" ry="5.2" />
        <ellipse cx={eye + 12} cy="13" rx="8.5" ry="5.2" />
      </g>
      <g className="plush-look">
        <g className="plush-not-done">
          <Eye x={-eye} glow={glow} />
          <Eye x={eye} glow={glow} />
        </g>
        <path
          className="plush-line plush-thick plush-when-done"
          d={`M${-eye - 8} 3Q${-eye} -9 ${-eye + 8} 3M${eye - 8} 3Q${eye} -9 ${eye + 8} 3`}
        />
        <path
          className="plush-line plush-when-failed"
          d={`M${-eye - 8} -10L${-eye + 8} -14M${eye + 8} -10L${eye - 8} -14`}
        />
      </g>
      <g transform={`translate(0 ${12 + mouthDrop / scale})`}>
        <g className="plush-mouth">
          <Mouths glow={glow} />
        </g>
      </g>
    </g>
  );
}
