"use client";

import { useCallback, useEffect, useState } from "react";
import { NOTIFICATIONS_CHANGED_EVENT } from "@/components/notification/notifications-provider";
import { ATTENTION_CHANGED_EVENT } from "@/lib/follow-up-api";
import type { MemoryApiResult } from "@/lib/memory-api";

export type Loaded<T> =
  | { status: "loading" }
  | { status: "failed"; message: string }
  | { status: "ready"; data: T; refreshFailure?: string };

/**
 * 「할 일」 보드의 한 열을 읽는다. 처음, 할 일을 바꾼 사건(`ATTENTION_CHANGED_EVENT`), 새 알림 사건(`NOTIFICATIONS_CHANGED_EVENT`),
 * 화면이 다시 보일 때 다시 읽는다(work-tree 설계 「보드 화면(PR2)」 의 「다시 읽기」). 다시 읽는 동안에는 앞 목록을
 * 두어 줄이 깜빡이지 않게 한다. `refresh` 는 앞 목록을 둔 채 다시 읽고, `retry` 는 실패한 열의 「다시 읽기」 다.
 */
export function useReload<T>(
  read: () => Promise<MemoryApiResult<T>>,
  {
    onReady,
    keepOnRefreshFailure = false,
  }: {
    onReady?: (data: T) => void;
    keepOnRefreshFailure?: boolean;
  } = {},
) {
  const [loaded, setLoaded] = useState<Loaded<T>>({ status: "loading" });
  const [changes, setChanges] = useState(0);

  const refresh = useCallback(() => setChanges((count) => count + 1), []);

  useEffect(() => {
    const visible = () => {
      if (document.visibilityState === "visible") refresh();
    };
    window.addEventListener(ATTENTION_CHANGED_EVENT, refresh);
    window.addEventListener(NOTIFICATIONS_CHANGED_EVENT, refresh);
    document.addEventListener("visibilitychange", visible);
    return () => {
      window.removeEventListener(ATTENTION_CHANGED_EVENT, refresh);
      window.removeEventListener(NOTIFICATIONS_CHANGED_EVENT, refresh);
      document.removeEventListener("visibilitychange", visible);
    };
  }, [refresh]);

  useEffect(() => {
    let stale = false;
    void read().then((result) => {
      if (stale) return;
      if (!result.ok) {
        // 앞 목록을 둔 실패도 새 응답으로 알려 다음 조회를 예약하게 한다.
        setLoaded((previous) =>
          keepOnRefreshFailure && previous.status === "ready"
            ? { ...previous, refreshFailure: result.message }
            : { status: "failed", message: result.message },
        );
        return;
      }
      const data = result.data as T;
      setLoaded({ status: "ready", data });
      onReady?.(data);
    });
    return () => {
      stale = true;
    };
  }, [read, onReady, changes, keepOnRefreshFailure]);

  const retry = useCallback(() => {
    setLoaded({ status: "loading" });
    refresh();
  }, [refresh]);
  return { loaded, refresh, retry };
}
