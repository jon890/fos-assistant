"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { withRunWrites, type RunWrites } from "@/lib/run-writes";
import { fetchRunWrites } from "@/lib/task-api";
import type { Turn } from "./message-types";

/** 예약 작업의 답마다 그 발화가 한 일을 읽어 붙인다. 발화 하나는 한 번만 읽고, 읽지 못한 것은 `retry` 로 다시 읽는다 */
export function useRunWrites(turns: Turn[]): {
  turns: Turn[];
  retry(runId: string): void;
} {
  const [read, setRead] = useState<Record<string, RunWrites>>({});
  const asked = useRef(new Set<string>());
  const load = useCallback((runId: string) => {
    asked.current.add(runId);
    void readRunWrites(runId).then((writes) =>
      setRead((previous) => ({ ...previous, [runId]: writes })),
    );
  }, []);
  const runIds = turns
    .flatMap((turn) => (turn.taskRunId ? [turn.taskRunId] : []))
    .join(",");
  useEffect(() => {
    for (const runId of runIds.split(","))
      if (runId !== "" && !asked.current.has(runId)) load(runId);
  }, [runIds, load]);
  return {
    turns: useMemo(() => withRunWrites(turns, read), [turns, read]),
    retry: load,
  };
}

async function readRunWrites(runId: string): Promise<RunWrites> {
  try {
    const response = await fetchRunWrites(runId);
    if (!response.ok) return "failed";
    return ((await response.json()) as { writes: Exclude<RunWrites, "failed"> })
      .writes;
  } catch {
    return "failed";
  }
}
