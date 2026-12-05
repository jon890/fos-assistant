import { cn } from "cn";
import type { ServiceMark } from "@/lib/service-marks";

/**
 * 서비스 색 바탕에 글자를 넣은 단순 아이콘이다. 실제 로고가 아니다(스펙 DECISION96). 이름은 옆 글이 읽으므로 그림은 화면 읽기에서 감춘다.
 */
export function ServiceIcon({
  mark,
  className,
}: {
  mark: ServiceMark;
  className?: string;
}) {
  const size = mark.letter.length > 1 ? 17 : 21;
  return (
    <svg
      viewBox="0 0 40 40"
      aria-hidden="true"
      data-testid="service-icon"
      // 글자가 없으면 카드 상태를 읽는 중이라 빈 자리를 깜빡인다
      className={cn(
        "size-10 shrink-0",
        !mark.letter && "animate-pulse motion-reduce:animate-none",
        className,
      )}
    >
      <rect
        x="1"
        y="1"
        width="38"
        height="38"
        rx="10"
        strokeWidth={mark.outlined ? 1.5 : 0}
        // 서비스 색은 표마다 다른 값이라 클래스로 만들 수 없다. 표에 없는 사이트는 테마 토큰이 들어온다
        style={{ fill: mark.color, stroke: "var(--border)" }}
      />
      <text
        x="20"
        y="20"
        dy="0.36em"
        textAnchor="middle"
        fontSize={size}
        fontWeight={800}
        fontFamily="Arial, Helvetica, sans-serif"
        // 글자 색도 서비스마다 다른 값이다
        style={{ fill: mark.letterColor }}
      >
        {mark.letter}
      </text>
    </svg>
  );
}
