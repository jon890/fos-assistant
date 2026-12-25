/*
 * 로그인 카드의 방법 고르기 칸의 모양과 검사다. 카드 상태 검사(`handoff-login.ts`)가 쓴다.
 * 흐름은 `docs/features/browser/in-chat-login/flow.md` 의 "로그인 방법 고르기" 가 갖는다.
 */

/** 방법과 카드 단추 번호의 모양이다. */
const WAY_ID_PATTERN = /^[0-9a-f]{8,64}$/;
/** 방법 이름의 글자 상한이다. Control Plane 의 상한과 같다. */
const WAY_NAME_LENGTH = 40;
/** 권하는 까닭의 글자 상한이다. Control Plane 이 자르는 길이와 같다. */
const WAY_WHY_LENGTH = 100;
const WAY_MAX = 8;
const WAY_KINDS = ["id", "code", "qr", "provider"] as const;

export type LoginWayKind = (typeof WAY_KINDS)[number];

/** 로그인 방법 하나다. `name` 은 화면의 글이고 없으면 종류의 기본 이름을 보인다. `site` 는 간편 로그인 제공자의 등록 도메인이다. */
export type LoginWay = {
  id: string;
  kind: LoginWayKind;
  name: string | null;
  site: string | null;
};

/** 고를 방법이다. 쉬운 차례이고 첫 번째를 권한다. `back` 은 "다른 방법" 의 번호이고 돌아갈 목록이 없으면 `null` 이다. */
export type LoginWays = {
  options: LoginWay[];
  why: string | null;
  back: string | null;
};

const isText = (value: unknown, max: number): value is string =>
  typeof value === "string" && value.length > 0 && value.length <= max;

export const isWayId = (value: unknown): value is string =>
  typeof value === "string" && WAY_ID_PATTERN.test(value);

function isWay(value: unknown): value is LoginWay {
  if (typeof value !== "object" || value === null) return false;
  const { id, kind, name, site } = value as Record<string, unknown>;
  return (
    isWayId(id) &&
    WAY_KINDS.includes(kind as LoginWayKind) &&
    (name === undefined || name === null || isText(name, WAY_NAME_LENGTH)) &&
    (site === undefined || site === null || isText(site, 253))
  );
}

/** 방법 고르기 칸의 모양을 본다. 없으면 `null`, 계약 밖이면 `undefined` 다. */
export function safeWays(value: unknown): LoginWays | null | undefined {
  if (value === undefined || value === null) return null;
  if (typeof value !== "object") return undefined;
  const { options, why, back } = value as Record<string, unknown>;
  if (
    !Array.isArray(options) ||
    options.length > WAY_MAX ||
    !options.every(isWay) ||
    (back !== undefined && back !== null && !isWayId(back))
  )
    return undefined;
  return {
    options: options.map(({ id, kind, name, site }) => ({
      id,
      kind,
      name: name ?? null,
      site: site ?? null,
    })),
    // 권하는 까닭은 덧붙이는 글이라 모양이 달라도 카드를 버리지 않는다
    why: isText(why, WAY_WHY_LENGTH) ? why : null,
    back: back ?? null,
  };
}

const WAY_NAMES: Record<LoginWayKind, string> = {
  id: "아이디로 로그인",
  code: "앱에 코드 넣기",
  qr: "QR 찍기",
  provider: "간편 로그인",
};

/** 단추에 쓸 방법 이름이다. 화면의 글을 먼저 쓴다. */
export function wayName(way: LoginWay): string {
  return way.name ?? WAY_NAMES[way.kind];
}
