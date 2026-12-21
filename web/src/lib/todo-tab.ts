/**
 * 할 일 화면의 두 탭이다(task-catalog spec REQ30, DECISION59, design 「할 일 화면의 두 탭(PR9)」). 고른 탭은 주소 질의 `tab` 에 남고, 없거나
 * 모르는 값이면 「진행 상황」 이다. 메뉴의 「할 일」 은 질의 없는 `/todo` 라 늘 「진행 상황」 이 열린다.
 * Node 테스트가 읽는 런타임 모듈이라 import 하지 않는다.
 */
export type TodoTab = "progress" | "recommend";

export function todoTabOf(raw: unknown): TodoTab {
  return raw === "recommend" ? "recommend" : "progress";
}

export function todoTabHref(tab: TodoTab): string {
  return tab === "recommend" ? "/todo?tab=recommend" : "/todo";
}
