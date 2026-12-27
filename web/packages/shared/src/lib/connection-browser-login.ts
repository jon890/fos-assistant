import type { components } from "../../build/contracts/control-plane.ts";

/** 연결을 해제한 뒤 그 서비스의 로그인이 비서 쪽에 남았는지다. 해제 응답에만 있다. */
export type RemainingBrowserLogin =
  components["schemas"]["RemainingBrowserLoginView"];

/** 응답에서 아는 칸만 옮긴다. 모르는 상태는 남았는지 모르는 것으로 읽고, 칸이 없으면 null 이다. */
export function safeBrowserLogin(value: unknown): RemainingBrowserLogin | null {
  if (!value || typeof value !== "object" || Array.isArray(value)) return null;
  const { status, siteNames, ...rest } = value as Record<string, unknown>;
  // 켜졌다고 답하지 않으면 브라우저 칸으로 안내하지 않는다. 칸이 없으면 링크가 갈 곳이 없다.
  const browserEnabled = rest.browserEnabled === true;
  if (status === "NONE") return { status, siteNames: [], browserEnabled };
  if (status !== "REMAINS")
    return { status: "UNKNOWN", siteNames: [], browserEnabled };
  return {
    status,
    siteNames: Array.isArray(siteNames)
      ? siteNames.filter((name) => typeof name === "string")
      : [],
    browserEnabled,
  };
}
