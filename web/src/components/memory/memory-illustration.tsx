import { cn } from "cn";

/** 시안의 자료 폴더 일러스트를 앱 테마 색으로 그린다. */
export function MemoryIllustration({ className }: { className?: string }) {
  return (
    <svg
      aria-hidden="true"
      viewBox="0 0 108 86"
      className={cn("shrink-0", className)}
    >
      <ellipse cx="49" cy="77" rx="43" ry="4" className="fill-border" />
      <g transform="rotate(-7 50 50)">
        <path
          d="M13 66V24Q13 18 19 18H39L48 27H85V68Z"
          className="fill-agent-orange"
        />
        <rect
          x="31"
          y="10"
          width="51"
          height="51"
          rx="5"
          transform="rotate(17 55 35)"
          className="fill-agent-teal"
        />
        <rect
          x="22"
          y="18"
          width="52"
          height="49"
          rx="4"
          className="fill-card stroke-border"
        />
        <path
          d="M30 26h24m-24 6h35"
          strokeWidth="3"
          strokeLinecap="round"
          className="stroke-muted-foreground"
        />
        <path
          d="M9 42Q8 37 15 37H89Q95 37 93 44L85 70Q84 74 79 74H20Q15 74 14 69Z"
          className="fill-agent-orange/55"
        />
        <rect
          x="41"
          y="49"
          width="22"
          height="10"
          rx="2"
          className="fill-card stroke-border"
        />
      </g>
      <path
        d="M91 4q0 12 11 12-11 0-11 12 0-12-11-12Q91 16 91 4"
        className="fill-agent-teal"
      />
    </svg>
  );
}
