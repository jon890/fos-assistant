"use server";

import { callContract } from "@/lib/control-plane";

/** 요청한 사용자의 알림을 모두 읽음으로 바꾼다. 사용자는 세션에서 정한다. 바꿨는지를 돌려준다. */
export async function markAllNotificationsRead(): Promise<boolean> {
  const result = await callContract(
    "post",
    "/api/v1/notifications/read-all",
  ).catch(() => null);
  return result?.ok ?? false;
}
