import type { AvatarFigureProps } from "@/components/agent/avatar-canvas";
import { PlushFigure, type PlushPlaces } from "@/avatars/plush/plush-figure";
import { Bulk, Part, usePlushId } from "@/avatars/plush/plush-parts";
import { ellipse } from "@/avatars/plush/shapes";

const PLACES: PlushPlaces = {
  face: { y: 122, gap: 22, scale: 0.98 },
  arms: {
    left: 53,
    right: 147,
    y: 134,
    length: 28,
    width: 17,
    tone: "butter",
  },
  tablet: 149,
  tones: ["main", "butter"],
};

/** 갈색 모자를 쓴 도토리 토리다 */
export function Figure(props: AvatarFigureProps) {
  const id = usePlushId();
  return (
    <PlushFigure
      id={id}
      pack="tori"
      places={PLACES}
      body={
        <>
          <Part id={id} tone="main" d={ellipse(84, 180, 14, 8)} />
          <Part id={id} tone="main" d={ellipse(116, 180, 14, 8)} />
          <Bulk
            id={id}
            tone="butter"
            d="M46 92C44 150 74 179 100 179C126 179 156 150 154 92Z"
            depth={22}
            shade={0.42}
          />
        </>
      }
      front={
        <>
          <Part
            id={id}
            tone="main"
            d="M97 44Q92 28 100 19Q108 15 111 21Q104 28 107 44Z"
          />
          <Bulk
            id={id}
            tone="main"
            d="M34 92C32 56 66 37 100 37C134 37 168 56 166 92C164 104 136 101 100 101C64 101 36 104 34 92Z"
            depth={22}
          />
          <path
            d="M48 80Q100 58 152 80M58 64Q100 46 142 64M66 92Q70 62 92 42M134 92Q130 62 108 42M100 96V46"
            fill="none"
            stroke="var(--plush-main-deep)"
            strokeWidth="2.6"
            strokeLinecap="round"
            opacity="0.28"
          />
        </>
      }
      {...props}
    />
  );
}
