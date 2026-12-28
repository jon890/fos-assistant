import type { components } from "@fos/shared/contracts/control-plane";

/** 관리자의 「다시 읽기」 가 주고받는 모양과 서버 라우트 호출이다. */
export type CacheRefresh = components["schemas"]["CacheRefreshView"];

/** 다시 읽지 못한 것을 알릴 때 쓰는 이름이다. 모르는 이름은 그대로 보인다. */
const CACHE_LABELS: Record<string, string> = {
  instructions: "지시문",
  "installation-settings": "설치 전체 설정",
  playbooks: "공용 작업 지식",
  "server-secrets": "서버 비밀값",
};

export function cacheLabel(name: string): string {
  return CACHE_LABELS[name] ?? name;
}

export function refreshServerValues(): Promise<Response> {
  return fetch("/api/admin/caches/refresh", { method: "POST" });
}
