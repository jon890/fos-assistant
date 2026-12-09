/**
 * 「외부 서비스 연결」 화면의 필터다(chat-service-connection spec DECISION94, DECISION95). 값은 주소의 `filter` 에 남기고,
 * 모르는 값이나 빈 값은 전체로 읽는다.
 */
export const CONNECTION_FILTERS = [
  { value: null, label: "전체" },
  { value: "connected", label: "연결함" },
  { value: "not_connected", label: "연결 안 함" },
] as const;

export type ConnectionFilter = (typeof CONNECTION_FILTERS)[number]["value"];

/** 주소의 `filter` 값을 읽는다. 여러 개이거나 모르는 값이면 전체(`null`)다. */
export function connectionFilterOf(raw: unknown): ConnectionFilter {
  return raw === "connected" || raw === "not_connected" ? raw : null;
}

/** 필터를 고른 화면의 주소다. 전체는 검색어 없이 둔다. */
export function connectionFilterHref(filter: ConnectionFilter): string {
  return filter ? `/connections?filter=${filter}` : "/connections";
}

/**
 * 플러그인 줄이 필터를 통과하는지 본다. 「연결함」 은 확인을 기다리거나 다시 연결이 필요한 것까지 연결이 있는 줄이고,
 * 「연결 안 함」 은 연결할 수 있는데 아직 연결하지 않은 줄만이다.
 */
export function pluginShown(
  filter: ConnectionFilter,
  plugin: { myStatus: string; available: boolean },
): boolean {
  if (filter === "connected") return plugin.myStatus !== "DISCONNECTED";
  if (filter === "not_connected")
    return plugin.myStatus === "DISCONNECTED" && plugin.available;
  return true;
}

/** 저장한 로그인은 「연결함」 쪽이다. 「연결 안 함」 에는 보이지 않는다. */
export function savedLoginsShown(filter: ConnectionFilter): boolean {
  return filter !== "not_connected";
}

/** 「지운 로그인의 기록」 은 연결이 아니므로 전체에서만 보인다. */
export function deletedLoginsShown(filter: ConnectionFilter): boolean {
  return filter === null;
}

/** 「연결하기」 가 대화에 보내는 글이다(chat-service-connection spec DECISION16). */
export function connectRequestText(title: string): string {
  return `${title} 연결해 줘`;
}
