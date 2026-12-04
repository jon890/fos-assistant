"use client";

import { useCallback, useEffect, useState } from "react";
import { ATTENTION_CHANGED_EVENT } from "@/lib/follow-up-api";
import type { MemoryApiResult } from "@/lib/memory-api";

export type Loaded<T> =
  | { status: "loading" }
  | { status: "failed"; message: string }
  | { status: "ready"; data: T };

/**
 * 「할 일」 화면의 한 절을 읽는다. 처음과 할 일을 바꾼 사건(`ATTENTION_CHANGED_EVENT`)에 다시 읽는다. 다시 읽는 동안에는 앞 목록을 두어
 * 줄이 깜빡이지 않게 한다. `retry` 는 실패한 절의 「다시 읽기」 다.
 */
export function useReload<T>(
  read: () => Promise<MemoryApiResult<T>>,
  onReady?: (data: T) => void,
) {
  const [loaded, setLoaded] = useState<Loaded<T>>({ status: "loading" });
  const [changes, setChanges] = useState(0);

  useEffect(() => {
    const bump = () => setChanges((count) => count + 1);
    window.addEventListener(ATTENTION_CHANGED_EVENT, bump);
    return () => window.removeEventListener(ATTENTION_CHANGED_EVENT, bump);
  }, []);

  useEffect(() => {
    let stale = false;
    void read().then((result) => {
      if (stale) return;
      if (!result.ok) {
        setLoaded({ status: "failed", message: result.message });
        return;
      }
      const data = result.data as T;
      setLoaded({ status: "ready", data });
      onReady?.(data);
    });
    return () => {
      stale = true;
    };
  }, [read, onReady, changes]);

  const retry = useCallback(() => {
    setLoaded({ status: "loading" });
    setChanges((count) => count + 1);
  }, []);
  return { loaded, retry };
}
