import type { ReactNode } from "react";
import { avatarSeed, remember } from "@/avatars/name-seed";
import {
  AvatarCanvas,
  type AvatarFigureProps,
} from "@/components/agent/avatar-canvas";
import type { AvatarMood } from "@/lib/avatar-look";
import { creatureOf } from "./creature";
import type { Mark } from "./print";
import { traitsOf } from "./traits";

function Marks({ marks }: { marks: Mark[] }) {
  return marks.map((mark, at) => {
    const key = `${mark.kind}-${at}`;
    if (mark.kind === "group")
      return (
        <g key={key} transform={mark.at} className={mark.moves}>
          <Marks marks={mark.marks} />
        </g>
      );
    const color = `var(--hatch-${mark.ink})`;
    return mark.kind === "fill" ? (
      <path key={key} d={mark.d} fill={color} />
    ) : (
      <path
        key={key}
        d={mark.d}
        fill="none"
        stroke={color}
        strokeWidth={mark.width}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    );
  });
}

const drawing = remember((mood: AvatarMood, seed): ReactNode => {
  const traits = traitsOf(seed);
  return (
    // 상태가 바뀌면 자세를 새로 그린다.
    <g
      key={mood}
      className={`hatch-ink hatch-ink-${traits.ink}`}
      transform="scale(0.64)"
    >
      <Marks marks={creatureOf(traits, mood)} />
    </g>
  );
});

/**
 * 이름에서 태어나는 판화 생물 알콩이다. 이름마다 몸, 무늬, 색, 얼굴, 꼬리로 쥔 물건이 다르고, 등뼈 하나에 다리와 긴 꼬리가 달린 것은
 * 모두 같다.
 *
 * <p>그 상태의 자세만 그리고, 색과 움직임은 같은 폴더의 `figure.css` 가 정한다. 안쪽 좌표는 가로와 세로 100 이고 바깥 `g` 가
 * 64×64 자리에 맞춘다.
 */
export function Figure({ name, ...props }: AvatarFigureProps) {
  return (
    <AvatarCanvas pack="hatch" {...props}>
      {drawing(props.mood, avatarSeed(name))}
    </AvatarCanvas>
  );
}
