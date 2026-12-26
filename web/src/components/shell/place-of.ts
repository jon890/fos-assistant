/**
 * 떠 있는 메뉴의 네 곳 가운데 지금 화면이 어느 곳인지 정한다(docs/features/platform/ui-redesign/spec.md 의 REQ8).
 *
 * <p>Node 테스트가 읽으므로 아이콘을 import 하지 않는다. 아이콘과 이름은 `places.tsx` 가 붙인다.
 */
export type PlaceKey = "chat" | "todo" | "archive" | "connections";

/** 작업 기록의 주소다. 설정 아래 주소지만 할 일에서 연다 */
export const WORK_LOG_PATH = "/settings/work-log";

/** 곳마다 그 자리에서 여는 화면의 주소다. 아래 주소까지 같은 곳이다. 화면을 옮겨도 주소는 전과 같다 */
const AREAS: readonly { key: PlaceKey; hrefs: readonly string[] }[] = [
  { key: "todo", hrefs: ["/todo", "/tasks", WORK_LOG_PATH] },
  { key: "archive", hrefs: ["/files", "/memory"] },
  { key: "connections", hrefs: ["/connections", "/agents"] },
];

/** 경로가 그 주소이거나 그 아래 주소인지 본다. */
export function under(pathname: string, href: string): boolean {
  return pathname === href || pathname.startsWith(`${href}/`);
}

/** 네 곳 어디에도 들지 않는 화면(설정, 실행 상세)은 null 이다. */
export function placeOf(pathname: string): PlaceKey | null {
  if (pathname === "/" || pathname.startsWith("/chat/")) return "chat";
  return (
    AREAS.find((area) => area.hrefs.some((href) => under(pathname, href)))
      ?.key ?? null
  );
}
