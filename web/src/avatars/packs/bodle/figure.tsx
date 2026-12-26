import type { AvatarFigureProps } from "@/components/agent/avatar-canvas";
import { PlushFigure, type PlushPlaces } from "@/avatars/plush/plush-figure";
import { Bulk, usePlushId } from "@/avatars/plush/plush-parts";

const PLACES: PlushPlaces = {
  face: { y: 88, gap: 24, scale: 1.15 },
  arms: { left: 47, right: 153, y: 112, length: 28, width: 19 },
  tablet: 118,
  tones: ["main"],
  floating: true,
};

/** 떠다니는 꼬마 유령 보들이다 */
export function Figure(props: AvatarFigureProps) {
  const id = usePlushId();
  return (
    <PlushFigure
      id={id}
      pack="bodle"
      places={PLACES}
      body={
        <Bulk
          id={id}
          tone="main"
          d="M44 104C44 58 68 32 98 32C104 32 104 20 114 17C122 15 124 23 119 27C115 30 118 35 122 38C143 48 156 74 156 106L158 152C158 165 144 167 138 157C132 148 124 148 119 157C113 168 97 168 91 157C86 148 78 148 72 157C65 168 42 166 43 151Z"
          depth={28}
          shade={0.42}
        />
      }
      {...props}
    />
  );
}
