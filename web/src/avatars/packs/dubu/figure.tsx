import type { AvatarFigureProps } from "@/components/agent/avatar-canvas";
import { PlushFigure, type PlushPlaces } from "@/avatars/plush/plush-figure";
import { Bulk, Part, usePlushId } from "@/avatars/plush/plush-parts";
import { softRect, squircle } from "@/avatars/plush/shapes";

const PLACES: PlushPlaces = {
  face: { y: 104, gap: 27, scale: 1.12 },
  arms: { left: 45, right: 155, y: 122, length: 28, width: 18 },
  tablet: 130,
  tones: ["main", "leaf"],
};

/** 머리에 새싹이 난 말랑한 두부다 */
export function Figure(props: AvatarFigureProps) {
  const id = usePlushId();
  return (
    <PlushFigure
      id={id}
      pack="dubu"
      places={PLACES}
      body={
        <>
          <Part id={id} tone="main" d={softRect(66, 156, 24, 27, 11)} />
          <Part id={id} tone="main" d={softRect(110, 156, 24, 27, 11)} />
          <Bulk
            id={id}
            tone="main"
            d={squircle([100, 111], [60, 56], 4.2, 0.05)}
            depth={26}
            shade={0.42}
          />
          <path
            d="M100 57Q98 45 100 38"
            stroke="var(--dubu-stem)"
            strokeWidth="5"
            fill="none"
            strokeLinecap="round"
          />
          <Part
            id={id}
            tone="leaf"
            d="M100 39C92 22 75 24 73 30C79 43 92 44 100 39Z"
          />
          <Part
            id={id}
            tone="leaf"
            d="M100 39C106 19 123 18 127 24C123 40 109 44 100 39Z"
          />
        </>
      }
      {...props}
    />
  );
}
