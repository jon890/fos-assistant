import {
  PACK_COLORS,
  PACK_WAVES,
  type PackColor,
  type ThemePack,
  type ThemePackMode,
} from "../../src/themes/theme-pack.ts";
import { contrast, parseRgb } from "../browser/color.ts";

/**
 * 글자나 선, 그것이 놓이는 바탕, 넘어야 하는 대비다. 본문 글자는 7, 그 밖의 글자는 4.5, 입력칸 테두리와 초점 테두리는 3 이다.
 * 짝은 docs/features/chat/warm-companion/design.md 의 색 토큰 표가 정한다.
 */
const CONTRAST_PAIRS: {
  foregrounds: PackColor[];
  backgrounds: (PackColor | "glass")[];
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
      "warning-soft",
      "accent",
    ],
    minimum: 7,
  },
  {
    foregrounds: ["foreground-soft", "muted-foreground"],
    backgrounds: ["background", "card", "popover", "muted"],
    minimum: 4.5,
  },
  // 옅은 바탕(옅은 주색, 옅은 경고색, 알약, 마우스를 올린 자리) 위의 설명과 시각은 foreground-soft 로 쓴다.
  {
    foregrounds: ["foreground-soft"],
    backgrounds: ["primary-soft", "warning-soft", "pill", "accent"],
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
  // 답의 링크와 소제목, 굵은 글이다. 말풍선과 카드 밖에서는 화면 바탕의 물결 위에 바로 놓인다.
  {
    foregrounds: ["link", "primary"],
    backgrounds: ["background", "card", "popover", "muted", "glass"],
    minimum: 4.5,
  },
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
  // 유리는 불투명한 대체 면과 비치는 면을 모두 본다. 유리 위에도 상태와 안내의 글자를 쓴다.
  { foregrounds: ["foreground"], backgrounds: ["glass"], minimum: 7 },
  {
    foregrounds: [
      "foreground-soft",
      "muted-foreground",
      "success",
      "warning",
      "info",
      "destructive",
      "signal",
    ],
    backgrounds: ["glass"],
    minimum: 4.5,
  },
  { foregrounds: ["input", "ring"], backgrounds: ["glass"], minimum: 3 },
  // 코드 블록은 낮은 면 위에 그린다(code-block.tsx).
  {
    foregrounds: PACK_COLORS.filter((name) => name.startsWith("code-")),
    backgrounds: ["muted"],
    minimum: 4.5,
  },
];

/** `color` 를 `alpha` 만큼 불투명하게 `behind` 위에 칠한 색이다. */
function paintedOver(color: string, alpha: number, behind: number): string {
  const channels = parseRgb(color).map((channel) =>
    Math.round(channel * alpha + behind * (1 - alpha)),
  );
  return `rgb(${channels.join(", ")})`;
}

/**
 * 비치는 면 위 글자의 가장 낮은 대비다. 뒤에 무엇이 와도 면의 밝기는 뒤가 검정일 때와 흰색일 때의 사이다. 글자의 밝기가
 * 그 사이에 들면 글자와 같은 밝기의 면이 생길 수 있으므로 1 이다.
 */
function contrastOnClear(foreground: string, face: string, opacity: string) {
  const alpha = Number.parseFloat(opacity) / 100;
  const darkest = paintedOver(face, alpha, 0);
  const lightest = paintedOver(face, alpha, 255);
  const fromBlack = (color: string) => contrast(color, "#000000");
  const inside =
    fromBlack(foreground) >= fromBlack(darkest) &&
    fromBlack(foreground) <= fromBlack(lightest);
  return inside
    ? 1
    : Math.min(contrast(foreground, darkest), contrast(foreground, lightest));
}

/** 면 하나에서 볼 대비다. 화면 바탕은 물결의 색마다, 유리와 카드는 비칠 때도 본다. */
function ratiosOn(
  values: ThemePackMode,
  text: string,
  background: PackColor | "glass",
): [string, number][] {
  const solid: [string, number] = [
    background,
    contrast(text, values[background]),
  ];
  if (background === "background")
    return [
      solid,
      ...PACK_WAVES.map((wave): [string, number] => [
        wave,
        contrast(text, values[wave]),
      ]),
    ];
  if (background === "glass" || background === "card")
    return [
      solid,
      [
        `${background}(비침)`,
        contrastOnClear(
          text,
          values[background],
          values[`${background}-opacity`],
        ),
      ],
    ];
  return [solid];
}

/** 기준에 못 미치는 짝마다 팩, 밝기, 글자와 면의 이름을 적어 돌려준다. */
export function lowContrast(packs: ThemePack[]): string[] {
  return packs.flatMap((pack) =>
    (["light", "dark"] as const).flatMap((mode) =>
      CONTRAST_PAIRS.flatMap(({ foregrounds, backgrounds, minimum }) =>
        foregrounds.flatMap((foreground) =>
          backgrounds.flatMap((background) => {
            const values = pack[mode];
            return ratiosOn(values, values[foreground], background)
              .filter(([, ratio]) => ratio < minimum)
              .map(
                ([place, ratio]) =>
                  `${pack.name} ${mode}: ${foreground} / ${place} = ${ratio.toFixed(2)} (기준 ${minimum})`,
              );
          }),
        ),
      ),
    ),
  );
}
