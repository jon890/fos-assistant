/**
 * 아래 탭 바와 옆 막대의 다섯 곳 가운데 지금 화면이 어느 곳인지 정한다(single-chat-ui design 「화면 틀(PR1)」).
 *
 * <p>Node 테스트가 읽으므로 아이콘을 import 하지 않는다. 아이콘과 이름은 `places.ts` 가 붙인다.
 */
export type PlaceKey =
  "chat" | "todo" | "use-cases" | "connections" | "settings";

function under(pathname: string, href: string): boolean {
  return pathname === href || pathname.startsWith(`${href}/`);
}

/**
 * `inSettings` 는 설정 틀의 주소인지(`isSettingsArea`), `chatPurpose` 는 대화 화면이 알린 지금 대화의 목적이다. 목적을 아직 모르는
 * 대화는 「대화」 로 본다. 보관함 대화(기본 대화가 아닌 대화)는 「설정」 의 「지난 대화」 에서 들어오므로 「설정」 이다.
 * 다섯 곳 어디에도 들지 않는 화면(실행 상세)은 null 이다.
 */
export function placeOf(
  pathname: string,
  inSettings: boolean,
  chatPurpose: string | null,
): PlaceKey | null {
  if (pathname === "/" || pathname.startsWith("/chat/"))
    return chatPurpose === null || chatPurpose === "ROOM" ? "chat" : "settings";
  if (under(pathname, "/todo")) return "todo";
  if (under(pathname, "/use-cases")) return "use-cases";
  if (under(pathname, "/connections")) return "connections";
  if (inSettings) return "settings";
  return null;
}

/** 아래 탭 바를 숨기는 주소다. 원격 화면이 폭과 높이를 다 쓴다(spec DECISION19) */
export function hidesTabBar(pathname: string): boolean {
  return under(pathname, "/browser");
}
