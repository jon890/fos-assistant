import type { components } from "@fos/shared/contracts/control-plane";
/** 관리자 「서버 비밀값」 화면이 주고받는 모양이다. 원문을 담는 칸은 없다(서버 비밀값 스펙 REQ2, REQ3). */

export type SecretUpdatedBy = components["schemas"]["UpdatedBy"];

export type VapidSecret = components["schemas"]["VapidView"];

export type ServerSecretOverview = components["schemas"]["OverviewView"];

export type VapidChanged = components["schemas"]["VapidChangedView"];

/** `expectedPublicKey` 는 화면이 읽은 공개 키다. 키가 없던 화면이면 null 이고, 서버는 지금 키가 다르면 거절한다. */
export function regenerateVapid(
  subject: string,
  expectedPublicKey: string | null,
): Promise<Response> {
  return fetch("/api/admin/secrets/vapid/regenerate", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      subject: subject.trim() || undefined,
      expectedPublicKey,
    }),
  });
}

export function deleteVapid(): Promise<Response> {
  return fetch("/api/admin/secrets/vapid", { method: "DELETE" });
}

/** VAPID 키를 바꾸거나 지울 때 확인 창의 설명이다(서버 비밀값 스펙 REQ6). */
export function vapidConfirmText(deviceCount: number): string {
  return `등록된 기기 ${deviceCount}대가 모두 해제되고 사용자마다 다시 등록해야 합니다.`;
}

export function fetchServerSecrets(): Promise<Response> {
  return fetch("/api/admin/secrets", { cache: "no-store" });
}
