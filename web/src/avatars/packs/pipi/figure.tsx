import type { AvatarFigureProps } from "@/components/agent/avatar-canvas";
import { PlushFigure, type PlushPlaces } from "@/avatars/plush/plush-figure";
import { Bulk, Part, usePlushId } from "@/avatars/plush/plush-parts";
import { ellipse, softRect, squircle } from "@/avatars/plush/shapes";

const PLACES: PlushPlaces = {
  face: { y: 86, gap: 21, scale: 0.98, glow: true },
  arms: { left: 64, right: 136, y: 142, length: 34, width: 17, tone: "white" },
  tablet: 128,
  tones: ["main", "white", "dark"],
};

/** 얼굴이 화면인 꼬마 로봇 삐삐다. 눈과 입이 화면 속에서 빛난다 */
export function Figure(props: AvatarFigureProps) {
  const id = usePlushId();
  return (
    <PlushFigure
      id={id}
      pack="pipi"
      places={PLACES}
      body={
        <>
          <path
            d="M100 44V25"
            stroke="var(--plush-white-deep)"
            strokeWidth="5"
            strokeLinecap="round"
          />
          <Part id={id} tone="main" d={ellipse(100, 20, 9)} />
          <circle className="pipi-glow" cx="100" cy="20" r="9" />
          <Part id={id} tone="main" d={ellipse(82, 177, 14, 9)} />
          <Part id={id} tone="main" d={ellipse(118, 177, 14, 9)} />
          <Bulk
            id={id}
            tone="white"
            d={squircle([100, 150], [36, 28], 2.8)}
            depth={14}
          />
          <Part id={id} tone="main" d={softRect(27, 66, 24, 40, 11.9)} />
          <Part id={id} tone="main" d={softRect(149, 66, 24, 40, 11.9)} />
          <Bulk
            id={id}
            tone="white"
            d={squircle([100, 86], [64, 47], 2.9)}
            depth={20}
            shade={0.45}
          />
          <Part id={id} tone="dark" d={squircle([100, 87], [51, 34], 3)} />
          <path
            d="M62 70Q68 60 82 59"
            stroke="var(--plush-shine)"
            strokeWidth="5"
            strokeLinecap="round"
            fill="none"
            opacity="0.28"
          />
          <path
            d="M100 161C88 152 91 143 96.5 143C99 143 100 146 100 146C100 146 101 143 103.5 143C109 143 112 152 100 161Z"
            fill="var(--plush-cheek)"
          />
        </>
      }
      {...props}
    />
  );
}
