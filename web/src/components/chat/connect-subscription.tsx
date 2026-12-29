"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { LINK_CLASS } from "@/lib/link-class";
import { AI_SUBSCRIPTION_PATH } from "@/components/shell/settings-area";
import {
  fetchAiSubscriptions,
  type AiSubscription,
} from "@/lib/ai-subscription";

/**
 * 하루 한도를 다 쓴 사용자가 자기 구독을 연결하러 가는 길이다(usage-daily-quota 스펙 REQ4, DECISION4).
 *
 * <p>관리자가 켰고 아직 쓸 토큰이 없는 구독이 있을 때만 보인다. 없거나 읽지 못하면 가도 할 일이 없으므로 그리지 않는다. 입력창에 되돌린
 * 글과 첨부는 이 화면에만 있어 새 탭으로 연다.
 */
export function ConnectSubscription({
  lead = "내 AI 구독을 연결하면 더 쓸 수 있어요.",
}: {
  /** 링크 앞에 둘 문장이다 */
  lead?: string;
}) {
  const [open, setOpen] = useState(false);
  useEffect(() => {
    let cancelled = false;
    const read = () =>
      fetchAiSubscriptions()
        .then((response) =>
          response.ok ? (response.json() as Promise<AiSubscription[]>) : null,
        )
        .then((rows) => {
          if (!cancelled && rows !== null)
            setOpen(
              rows.some(
                (row) => row.offered && row.credential?.state !== "ACTIVE",
              ),
            );
        })
        .catch(() => {
          // 처음부터 읽지 못하면 다시 채워지는 때만 알린다. 다시 읽기의 실패는 보이던 안내를 그대로 둔다.
        });
    // 링크는 새 탭으로 연다. 거기서 연결하고 돌아오면 다시 읽어, 넣을 구독이 없어진 안내를 거둔다.
    const visible = () => {
      if (document.visibilityState === "visible") void read();
    };
    void read();
    document.addEventListener("visibilitychange", visible);
    return () => {
      cancelled = true;
      document.removeEventListener("visibilitychange", visible);
    };
  }, []);
  if (!open) return null;
  return (
    <>
      {" "}
      {lead}{" "}
      <Link
        href={AI_SUBSCRIPTION_PATH}
        prefetch={false}
        target="_blank"
        className={LINK_CLASS}
      >
        AI 구독 연결
      </Link>
    </>
  );
}
