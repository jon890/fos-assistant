"use client";

import { useEffect, useState } from "react";
import { readFound } from "../../../lib/read-json.ts";

/** 도는 평가를 다시 읽는 간격이다(docs/features/admin/admin-eval-service/spec.md 의 REQ6). */
const POLL_MS = 5_000;

/** `readAt` 은 마지막으로 읽은 때, `stale` 은 그 뒤의 다시 읽기가 실패해 앞의 값을 보이는 중인가다. */
export type EvalRead<T> =
  | { kind: "loading" }
  | { kind: "missing" }
  | { kind: "failed" }
  | { kind: "ready"; value: T; readAt: number; stale: boolean };

const once = () => false;

/**
 * 평가 기록 하나를 읽는다. `keepReading` 이 참인 동안 5초마다 다시 읽고, 다시 읽기가 실패하면 앞의 값을 두고 다음 차례를 건다.
 *
 * <p>`version` 이 바뀌면 다시 읽는다. 읽는 대상이 바뀌면 부르는 쪽이 `key` 로 새로 그린다.
 */
export function useEvalRead<T>(
  read: () => Promise<Response>,
  keepReading: (value: T) => boolean = once,
  version: string | number = 0,
): [EvalRead<T>, () => void] {
  const [result, setResult] = useState<EvalRead<T>>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    let timer: ReturnType<typeof setTimeout> | undefined;
    let latest: T | null = null;
    async function next() {
      const found = await readFound<T>(read());
      if (cancelled) return;
      if (found.kind === "ready") {
        latest = found.value;
        setResult({ ...found, readAt: Date.now(), stale: false });
      } else if (latest === null) {
        setResult(found);
      } else {
        setResult((current) =>
          current.kind === "ready" ? { ...current, stale: true } : current,
        );
      }
      if (latest !== null && keepReading(latest))
        timer = setTimeout(() => void next(), POLL_MS);
    }
    void next();
    return () => {
      cancelled = true;
      clearTimeout(timer);
    };
  }, [read, keepReading, version, attempt]);

  function retry() {
    setResult({ kind: "loading" });
    setAttempt((value) => value + 1);
  }

  return [result, retry];
}
