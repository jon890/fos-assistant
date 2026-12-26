import type { AvatarFigureProps } from "@/components/agent/avatar-canvas";
import { PlushFigure, type PlushPlaces } from "@/avatars/plush/plush-figure";
import { Bulk, Fur, Part, usePlushId } from "@/avatars/plush/plush-parts";
import { ellipse, softRect, squircle } from "@/avatars/plush/shapes";

const PLACES: PlushPlaces = {
  face: { y: 92, gap: 28, scale: 1.02, mouthDrop: 5 },
  arms: { left: 67, right: 133, y: 142, length: 34, width: 20 },
  tablet: 134,
  tones: ["main", "gold"],
  furry: true,
};

const TRUNK = ellipse(100, 152, 40, 31);
const HEAD = squircle([100, 90], [66, 52], 2.25);
const SMALL = [
  ellipse(81, 176, 17, 11),
  ellipse(119, 176, 17, 11),
  ellipse(54, 50, 19),
  ellipse(146, 50, 19),
];

function Headset({ id }: { id: string }) {
  return (
    <>
      <g fill="none" stroke="var(--plush-frame)" strokeLinecap="round">
        <path d="M36 88C36 16 164 16 164 88" strokeWidth="7" />
        <path d="M164 98Q162 126.7 137 119.5" strokeWidth="4" />
      </g>
      <circle cx="136" cy="119.5" r="5" fill="var(--komi-mic)" />
      <Part id={id} tone="gold" d={softRect(26, 73, 19, 32, 9.4)} />
      <Part id={id} tone="gold" d={softRect(155, 73, 19, 32, 9.4)} />
    </>
  );
}

/** 헤드셋을 낀 아기곰 꼬미다 */
export function Figure(props: AvatarFigureProps) {
  const id = usePlushId();
  return (
    <PlushFigure
      id={id}
      pack="komi"
      places={PLACES}
      body={
        <>
          {SMALL.map((d) => (
            <g key={d}>
              <Fur d={d} />
              <Part id={id} tone="main" d={d} />
            </g>
          ))}
          <Fur d={TRUNK} />
          <Bulk id={id} tone="main" d={TRUNK} depth={16} />
          <ellipse
            cx="100"
            cy="157"
            rx="23"
            ry="19"
            fill="var(--komi-belly)"
            opacity="0.85"
          />
          <circle cx="55" cy="52" r="10" fill="var(--komi-ear)" />
          <circle cx="145" cy="52" r="10" fill="var(--komi-ear)" />
          <Fur d={HEAD} />
          <Bulk id={id} tone="main" d={HEAD} depth={24} />
          <ellipse
            cx="100"
            cy="109"
            rx="19"
            ry="14.5"
            fill="var(--komi-belly)"
          />
          <path
            d="M93 101Q100 97 107 101Q106 108 100 109Q94 108 93 101Z"
            fill="var(--komi-nose)"
          />
          <Headset id={id} />
        </>
      }
      {...props}
    />
  );
}
