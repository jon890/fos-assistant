import type { AvatarFigureProps } from "@/components/agent/avatar-canvas";
import { PlushFigure, type PlushPlaces } from "@/avatars/plush/plush-figure";
import { Bulk, Fur, Part, usePlushId } from "@/avatars/plush/plush-parts";
import { cloud } from "@/avatars/plush/shapes";

const PLACES: PlushPlaces = {
  face: { y: 92, gap: 26, scale: 1.12 },
  arms: { left: 42, right: 158, y: 112, length: 30, width: 21 },
  tablet: 122,
  tones: ["main", "ribbon"],
  floating: true,
  furry: true,
};

const BODY = cloud([100, 98], [57, 49], 9, 0.23);

/** 나비넥타이를 맨 구름 집사 몽실이다. 바닥에 닿지 않고 떠 있다 */
export function Figure(props: AvatarFigureProps) {
  const id = usePlushId();
  return (
    <PlushFigure
      id={id}
      pack="mong"
      places={PLACES}
      body={
        <>
          <Fur d={BODY} />
          <Bulk id={id} tone="main" d={BODY} depth={30} shade={0.42} />
        </>
      }
      front={
        <>
          <Part
            id={id}
            tone="ribbon"
            d="M100 138C90 124 75 125 76 138C75 151 90 152 100 138C110 124 125 125 124 138C125 151 110 152 100 138Z"
          />
          <circle cx="100" cy="138" r="6.4" fill="var(--mong-knot)" />
          <circle
            cx="98.4"
            cy="136"
            r="1.8"
            fill="var(--plush-shine)"
            opacity="0.7"
          />
        </>
      }
      {...props}
    />
  );
}
