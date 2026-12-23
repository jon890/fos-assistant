import {
  PACK_COLORS,
  type PackColor,
  type ThemePack,
} from "../../src/themes/theme-pack.ts";
import { contrast } from "../browser/color.ts";

/**
 * 글자나 선, 그것이 놓이는 바탕, 넘어야 하는 대비다. 본문 글자는 7, 그 밖의 글자는 4.5, 입력칸 테두리와 초점 테두리는 3 이다.
 * 짝은 docs/features/chat/warm-companion/design.md 의 색 토큰 표가 정한다.
 */
const CONTRAST_PAIRS: {
  foregrounds: PackColor[];
  backgrounds: PackColor[];
  minimum: number;
}[] = [
  {
    foregrounds: ["foreground"],
    backgrounds: [
      "background",
      "card",
      "popover",
      "muted",
      "primary-soft",
      "accent",
    ],
    minimum: 7,
  },
  {
    foregrounds: ["foreground-soft", "muted-foreground"],
    backgrounds: ["background", "card", "popover", "muted"],
    minimum: 4.5,
  },
  // 옅은 바탕(옅은 주색, 알약, 마우스를 올린 자리) 위의 설명과 시각은 foreground-soft 로 쓴다.
  {
    foregrounds: ["foreground-soft"],
    backgrounds: ["primary-soft", "pill", "accent"],
    minimum: 4.5,
  },
  {
    foregrounds: ["accent-foreground", "secondary-foreground"],
    backgrounds: ["accent", "secondary"],
    minimum: 4.5,
  },
  {
    foregrounds: ["primary-foreground"],
    backgrounds: ["primary", "primary-strong"],
    minimum: 4.5,
  },
  {
    foregrounds: ["destructive-foreground"],
    backgrounds: ["destructive"],
    minimum: 4.5,
  },
  {
    foregrounds: ["primary-soft-foreground"],
    backgrounds: ["primary-soft"],
    minimum: 4.5,
  },
  ...(["success", "warning", "info", "destructive"] as const).map((name) => ({
    foregrounds: [name],
    backgrounds: [`${name}-soft` as const, "background", "card", "popover"],
    minimum: 4.5,
  })),
  { foregrounds: ["pill-foreground"], backgrounds: ["pill"], minimum: 4.5 },
  // 보조색은 진행 중을 알리는 점과 회전 표시다. 바탕과 면 위에 그린다.
  {
    foregrounds: ["signal"],
    backgrounds: ["background", "card", "popover"],
    minimum: 4.5,
  },
  {
    foregrounds: ["input", "ring"],
    backgrounds: ["background", "card", "popover"],
    minimum: 3,
  },
  {
    foregrounds: ["card-foreground"],
    backgrounds: ["card"],
    minimum: 7,
  },
  {
    foregrounds: ["popover-foreground"],
    backgrounds: ["popover"],
    minimum: 7,
  },
  // 코드 블록은 낮은 면 위에 그린다(code-block.tsx).
  {
    foregrounds: PACK_COLORS.filter((name) => name.startsWith("code-")),
    backgrounds: ["muted"],
    minimum: 4.5,
  },
];

/** 기준에 못 미치는 짝마다 팩, 밝기, 글자와 면의 이름을 적어 돌려준다. */
export function lowContrast(packs: ThemePack[]): string[] {
  return packs.flatMap((pack) =>
    (["light", "dark"] as const).flatMap((mode) =>
      CONTRAST_PAIRS.flatMap(({ foregrounds, backgrounds, minimum }) =>
        foregrounds.flatMap((foreground) =>
          backgrounds.flatMap((background) => {
            const ratio = contrast(
              pack[mode][foreground],
              pack[mode][background],
            );
            return ratio < minimum
              ? [
                  `${pack.name} ${mode}: ${foreground} / ${background} = ${ratio.toFixed(2)} (기준 ${minimum})`,
                ]
              : [];
          }),
        ),
      ),
    ),
  );
}
