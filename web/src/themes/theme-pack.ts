/**
 * 테마 팩 하나가 가져야 하는 값의 종류다. 이름은 모두 CSS 변수 이름에서 `--` 를 뺀 것이다.
 *
 * <p>아래 목록이 타입과 생성기(`web/scripts/generate-theme-packs.mts`)의 확인 기준을 함께 정한다. 목록에 이름을 더하면
 * 값을 적지 않은 팩은 타입 검사와 생성기에서 실패한다.
 */

/** 밝기마다 다른 색이다. `#rrggbb` 로 적는다. */
export const PACK_COLORS = [
  "background",
  "foreground",
  "foreground-soft",
  "muted",
  "muted-foreground",
  "accent",
  "accent-foreground",
  "secondary",
  "secondary-foreground",
  "card",
  "card-foreground",
  "popover",
  "popover-foreground",
  "border",
  "input",
  "ring",
  "primary",
  "primary-foreground",
  "primary-strong",
  "primary-soft",
  "primary-soft-foreground",
  "signal",
  "pill",
  "pill-foreground",
  "destructive",
  "destructive-foreground",
  "destructive-soft",
  "success",
  "success-soft",
  "warning",
  "warning-soft",
  "info",
  "info-soft",
  "link",
  "link-underline",
  "code-keyword",
  "code-string",
  "code-number",
  "code-function",
  "code-type",
  "code-comment",
] as const;

/**
 * 밝기마다 다른 바탕의 물결 그림에 쓰는 색이다. `#rrggbb` 로 적는다. 화면 틀(`globals.css` 의 `.backdrop-waves`)이 바탕색 위에
 * 한 번만 그린다. 그림 위에 바로 놓이는 글자가 있어 대비 검사가 색마다 계산한다. 그림이 없는 팩은 화면 바탕색을 적는다.
 */
export const PACK_WAVES = ["wave-1", "wave-2", "wave-3"] as const;

/**
 * 밝기마다 다른 카드와 비서 말풍선의 불투명도(`88%`)다. 생성기가 `card` 의 색에 준다. 투명도를 줄이면 `card` 를 그대로 칠한다.
 * 카드는 흐리지 않으므로 스크롤하는 내용 위에 뜨는 면에는 `card` 대신 불투명한 `popover` 를 쓴다.
 */
export const PACK_CARD = ["card-opacity"] as const;

/** 밝기마다 다른 그림자다. `float-shadow` 는 입력창처럼 바탕 위에 떠 있는 상자에 쓴다. */
export const PACK_SHADOWS = ["card-shadow", "float-shadow"] as const;

/**
 * 밝기마다 다른 유리다. 내용 위에 떠서 뒤가 비칠 수 있는 면(`globals.css` 의 `.glass`)이 읽는다.
 *
 * <p>`glass` 는 `#rrggbb` 로 적는 면의 색이다. 흐림을 쓸 수 없거나 투명도를 줄이면 이 색을 그대로 칠한다.
 * `glass-opacity` 는 흐림을 쓸 때의 불투명도(`78%`), `glass-filter` 는 뒤를 흐리는 값(`blur(22px)`)이다. 비치지 않는 팩은
 * `100%` 와 `none` 을 적는다. `glass-border` 는 흐림을 쓸 때의 테두리 색이다.
 */
export const PACK_GLASS = [
  "glass",
  "glass-opacity",
  "glass-filter",
  "glass-border",
] as const;

/**
 * 두 밝기에서 같은 크기다. 브라우저의 글자 크기 설정을 따르도록 rem 으로 적는다.
 *
 * <p>`corner-*` 는 `rounded-*`, `text-size-*` 는 `text-*` 클래스가 읽는다. 글자의 줄 간격은 크기에 곱하는 비율이라
 * 팩이 갖지 않는다.
 */
export const PACK_SIZES = [
  "control-height",
  "corner-sm",
  "corner-md",
  "corner-lg",
  "corner-xl",
  "corner-2xl",
  "text-size-xs",
  "text-size-sm",
  "text-size-answer",
  "text-size-base",
  "text-size-lg",
  "text-size-xl",
  "text-size-2xl",
  "text-size-3xl",
] as const;

export type PackColor = (typeof PACK_COLORS)[number];
export type PackWave = (typeof PACK_WAVES)[number];
export type PackCard = (typeof PACK_CARD)[number];
export type PackShadow = (typeof PACK_SHADOWS)[number];
export type PackGlass = (typeof PACK_GLASS)[number];
export type PackSize = (typeof PACK_SIZES)[number];

/** 한 밝기의 값이다. */
export type ThemePackMode = Record<
  PackColor | PackWave | PackCard | PackShadow | PackGlass,
  string
>;

export type ThemePack = {
  /** 저장하는 이름이다. 파일 이름과 같고, 계정과 기기에 남으므로 나중에 바꾸지 않는다. */
  name: string;
  /** 화면에 보이는 이름이다. */
  label: string;
  /** 고르는 목록에서의 순서다. 작은 수가 앞이다. */
  order: number;
  sizes: Record<PackSize, string>;
  light: ThemePackMode;
  dark: ThemePackMode;
};
