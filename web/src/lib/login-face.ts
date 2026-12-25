import type { LoginCardState, LoginProvider } from "./handoff-login.ts";

/**
 * 로그인 카드가 사이트를 부르는 표시(이름, 도메인, 그림)를 한 곳에서 고른다. 규칙은 `docs/features/browser/in-chat-login/design.md` 의
 * 「로그인 카드의 사이트 표시」 가 갖는다. 표시는 화면에만 쓰고 로그인 판단이나 값을 넣을 곳을 고르는 데 쓰지 않는다.
 */

/** 사이트 하나를 부르는 데 쓰는 응답 칸이다. 원래 사이트와 간편 로그인의 계정 사이트가 같은 모양이다. */
type LoginSite = Pick<
  LoginProvider,
  "site" | "siteName" | "publicSiteName" | "faviconDataUri"
>;

/** 표시를 고르는 데 필요한 카드 상태의 칸이다. */
export type LoginFaceState = LoginSite &
  Pick<LoginCardState, "markSite"> & { provider: LoginSite | null };

export type LoginFace = {
  /** 카드가 부르는 이름이다. 사이트를 모르면 빈 글이다 */
  name: string;
  /** 이름 아래에 보일 등록 도메인(ASCII)이다. 이름과 같거나 사이트를 모르면 `null` 이다 */
  domain: string | null;
  /** 문장 안에서 부르는 `이름 (주소)` 다. 이름과 주소가 같으면 주소만이다. 서버의 `LoginSites.withAddress` 와 같은 꼴이다 */
  address: string;
  /** 서비스 색을 찾을 등록 도메인이다 */
  markSite: string;
  favicon: string | null;
};

const NO_FACE: LoginFace = {
  name: "",
  domain: null,
  address: "",
  markSite: "",
  favicon: null,
};

/** 보이는 이름의 코드 포인트 상한이다. Control Plane 이 자르는 길이와 같다. */
const NAME_LENGTH = 64;
/** 이어진 글자 사이에 점이 있어 주소로 읽히는 글이다. */
const HOST_LIKE = /[\p{L}\p{N}-]+(?:\.[\p{L}\p{N}-]+)+/gu;
/** 점처럼 보이는 글자다. 둘레 공백도 점에 붙여 "kakao . com" 을 주소로 본다. 글자 목록은 서버의 `LoginSites` 와 같다. */
const DOT_SHAPES =
  / *[.\u3002\u00b7\u02d9\u0660\u06f0\u0701\u0702\u16eb\u2022\u2027\u2219\u22c5\u2e31\u2e33\u30fb\ua4f8\ua78f][ .\u3002\u00b7\u02d9\u0660\u06f0\u0701\u0702\u16eb\u2022\u2027\u2219\u22c5\u2e31\u2e33\u30fb\ua4f8\ua78f]*/g;
/** 지운 뒤에도 남아 눈에 보이지 않거나 다른 글자에 겹치는 글자다. */
const HIDDEN = /[\p{M}\p{Cn}\p{Co}\p{Cs}\u115f\u1160\u2800]/u;

/** 지금 카드가 값을 받는 사이트다. 간편 로그인의 계정 화면이면 계정 사이트다. 보이는 도메인과 제출할 때 보내는 사이트가 함께 읽는다. */
export function loginTarget<S extends { provider: unknown }>(
  state: S,
): S | NonNullable<S["provider"]> {
  return state.provider ?? state;
}

/** 카드의 표시를 고른다. 이름은 공개 이름, 이름표, 등록 도메인 순이다. 계정 화면이면 제공자의 표시이고 돌아오면 원래 사이트의 표시다. */
export function loginFace(state: LoginFaceState | null): LoginFace {
  if (!state) return NO_FACE;
  const target: LoginSite = loginTarget(state);
  const address = asciiDomain(target.site);
  const label = plainText(target.siteName);
  const chosen = publicName(target.publicSiteName, address) || label;
  // 이름이 비었거나 주소를 다르게 적은 글이면 주소로 부른다
  const name = !chosen || asciiDomain(chosen) === address ? address : chosen;
  const domain = address && name !== address ? address : null;
  return {
    name: name || label,
    domain,
    address: domain ? `${name} (${domain})` : name || label,
    markSite: state.provider ? target.site : (state.markSite ?? state.site),
    favicon: target.faviconDataUri ?? null,
  };
}

/**
 * 사이트가 밝힌 이름을 다듬는다. 서버가 이미 거르지만 값을 넣을 곳을 속이는 이름이 카드에 오르지 않게 웹도 다시 본다. 다른 주소처럼 보이거나
 * 괄호, 보이지 않는 글자가 있으면 버려 다음 이름을 쓴다. 다른 사이트의 이름표를 흉내 내는 이름은 이름표를 가진 서버(`LoginSites`)만 거른다.
 */
function publicName(raw: string | undefined, address: string): string {
  const name = plainText(raw ?? "");
  if (HIDDEN.test(name) || /:\/\/|[[\]()<>]/.test(name)) return "";
  const hosts = name.replace(DOT_SHAPES, ".").match(HOST_LIKE) ?? [];
  const elsewhere = hosts.some((host) => {
    const ascii = asciiDomain(host);
    return ascii !== address && !ascii.endsWith(`.${address}`);
  });
  if (elsewhere) return "";
  return Array.from(name).slice(0, NAME_LENGTH).join("").trimEnd();
}

/** 여러 공백을 하나로 줄이고 제어 문자와 글 방향을 바꾸는 문자를 지운다. */
function plainText(raw: string): string {
  return raw
    .normalize("NFKC")
    .replace(/\s+/g, " ")
    .replace(/[\p{Cc}\p{Cf}]/gu, "")
    .trim();
}

/** 국제화 도메인을 ASCII(punycode)로 바꾼다. 도메인으로 읽을 수 없는 글은 그대로 둔다. */
function asciiDomain(domain: string): string {
  try {
    const url = new URL(`https://${domain}`);
    // 경로나 계정이 섞인 글은 도메인이 아니다
    return url.href === `https://${url.host}/` ? url.host : domain;
  } catch {
    return domain;
  }
}
