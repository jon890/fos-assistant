/**
 * 로그인 카드가 그리는 서비스 표시(색과 글자 아이콘)다. 모양은 `docs/features/browser/in-chat-login/design.md` 의 「로그인 카드 모양(시안 B)」 이 갖는다.
 *
 * <p>표시는 화면 장식이라 로그인 판단에 쓰지 않는다. 사이트마다 코드를 나누지 않고 아래 표 하나에만 둔다. 표에 없는 사이트는 테마의 기본 색과 이름의 첫
 * 글자로 그린다. 로고 파일은 넣지 않는다(스펙 DECISION96).
 */

/** 그릴 표시 하나다. 색은 CSS 색 값이다. 표에 없는 사이트는 테마 토큰(`var(--primary)`)이다. */
export type ServiceMark = {
  /** 아이콘 바탕, 로그인 단추의 색이다 */
  color: string;
  /** `color` 위 글자 색이다 */
  fg: string;
  /** 머리 띠와 접힌 카드의 바탕이다. 정해 둔 서비스는 `color` 와 같다 */
  band: string;
  /** `band` 위 글자 색이다 */
  bandFg: string;
  /** 아이콘 글자다 */
  letter: string;
  /** 아이콘 글자의 색이다. 바탕이 흰 서비스(Google)는 글자에 서비스 색을 쓴다 */
  letterColor: string;
  /** 바탕이 흰 서비스면 아이콘에 테두리를 두른다 */
  outlined: boolean;
};

type Entry = {
  /** 등록 도메인이다. 카드의 `site` 와 같은 모양이다 */
  site: string;
  /** 간편 로그인 단추에서 뗀 이름으로 찾을 때 쓰는 이름이다. 대소문자를 가리지 않는다 */
  names: string[];
  color: string;
  fg: string;
  letter: string;
  letterColor?: string;
};

// 서비스의 브랜드 색은 테마와 상관없이 같아야 알아본다. 테마 토큰으로 바꿀 수 없어 이 표에만 hex 로 둔다(rule-56 의 예외).
const ENTRIES: readonly Entry[] = [
  {
    site: "naver.com",
    names: ["네이버", "naver"],
    color: "#03C75A",
    fg: "#ffffff",
    letter: "N",
  },
  {
    site: "kakao.com",
    names: ["카카오", "카카오톡", "kakao"],
    color: "#FEE500",
    fg: "#191600",
    letter: "K",
  },
  {
    site: "google.com",
    names: ["Google", "구글"],
    color: "#ffffff",
    fg: "#1f1f1f",
    letter: "G",
    letterColor: "#4285F4",
  },
  {
    site: "linkedin.com",
    names: ["LinkedIn", "링크드인"],
    color: "#0A66C2",
    fg: "#ffffff",
    letter: "in",
  },
  {
    site: "wanted.jobs",
    names: ["원티드", "Wanted"],
    color: "#3366FF",
    fg: "#ffffff",
    letter: "W",
  },
  {
    site: "apple.com",
    names: ["Apple", "애플"],
    color: "#000000",
    fg: "#ffffff",
    letter: "A",
  },
  {
    site: "facebook.com",
    names: ["Facebook", "페이스북"],
    color: "#1877F2",
    fg: "#ffffff",
    letter: "f",
  },
  {
    site: "coupang.com",
    names: ["쿠팡", "Coupang"],
    color: "#E33B2E",
    fg: "#ffffff",
    letter: "C",
  },
];

const WHITE = "#ffffff";

/** 이름의 첫 글자다. 로마자는 대문자로 바꾼다. 이름이 비었으면 물음표다. */
export function firstLetter(name: string): string {
  const first = Array.from(name.trim())[0];
  return first ? first.toLocaleUpperCase("en-US") : "?";
}

/**
 * 사이트(등록 도메인)나 이름으로 표시를 찾는다. 사이트가 먼저이고, 없으면 이름이 같은 줄을 찾는다. 둘 다 없으면 테마 색과 이름의 첫 글자다.
 * `name` 은 사이트 이름표나 간편 로그인 이름이다.
 */
export function serviceMark(
  site: string | null | undefined,
  name: string,
): ServiceMark {
  const key = name.trim().toLocaleLowerCase("en-US");
  const entry =
    ENTRIES.find((row) => site && row.site === site) ??
    ENTRIES.find(
      (row) =>
        key &&
        row.names.some((alias) => alias.toLocaleLowerCase("en-US") === key),
    );
  if (!entry)
    return {
      color: "var(--primary)",
      fg: "var(--primary-foreground)",
      band: "var(--primary-soft)",
      bandFg: "var(--primary-soft-foreground)",
      letter: firstLetter(name || site || ""),
      letterColor: "var(--primary-foreground)",
      outlined: false,
    };
  return {
    color: entry.color,
    fg: entry.fg,
    band: entry.color,
    bandFg: entry.fg,
    letter: entry.letter,
    letterColor: entry.letterColor ?? entry.fg,
    outlined: entry.color.toLowerCase() === WHITE,
  };
}

/** 카드에 둘 CSS 변수다. 머리 띠, 접힌 카드, 로그인 단추, 초점 테두리가 이 변수를 읽는다. */
export function serviceMarkVars(mark: ServiceMark): Record<string, string> {
  return {
    "--mark": mark.color,
    "--mark-fg": mark.fg,
    "--mark-band": mark.band,
    "--mark-band-fg": mark.bandFg,
    // 흰 바탕 서비스는 초점 테두리가 보이지 않으므로 아이콘 글자 색을 쓴다
    "--mark-ring": mark.outlined ? mark.letterColor : mark.color,
  };
}
