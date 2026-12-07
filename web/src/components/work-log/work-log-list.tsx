"use client";

import { useEffect, useState } from "react";
import { Button } from "@/components/ui/button";
import {
  readWorkLogPage,
  WORK_LOG_KINDS,
  type WorkLogAgent,
  type WorkLogPage,
} from "@/lib/work-log-api";
import { WorkLogRow } from "./work-log-row";

const selectClass =
  "min-h-11 min-w-0 rounded-md border border-border bg-card px-3 text-sm";

export function WorkLogList() {
  const [agentId, setAgentId] = useState("");
  const [kind, setKind] = useState("");
  const [agents, setAgents] = useState<readonly WorkLogAgent[]>([]);

  return (
    <div className="space-y-4">
      <div className="grid grid-cols-2 gap-3 sm:flex">
        <label className="grid min-w-0 gap-1 text-sm font-medium">
          에이전트
          <select
            className={selectClass}
            value={agentId}
            onChange={(event) => setAgentId(event.target.value)}
          >
            <option value="">모든 에이전트</option>
            {agents.map((agent) => (
              <option key={agent.id} value={agent.id}>
                {agent.name ?? "이름 없는 에이전트"}
              </option>
            ))}
          </select>
        </label>
        <label className="grid min-w-0 gap-1 text-sm font-medium">
          종류
          <select
            className={selectClass}
            value={kind}
            onChange={(event) => setKind(event.target.value)}
          >
            <option value="">모든 종류</option>
            {Object.entries(WORK_LOG_KINDS).map(([value, label]) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </select>
        </label>
      </div>
      <WorkLogResults
        key={`${agentId}:${kind}`}
        agentId={agentId}
        kind={kind}
        onAgents={setAgents}
      />
    </div>
  );
}

function WorkLogResults({
  agentId,
  kind,
  onAgents,
}: {
  agentId: string;
  kind: string;
  onAgents: (agents: readonly WorkLogAgent[]) => void;
}) {
  const [page, setPage] = useState<WorkLogPage | null>(null);
  const [error, setError] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    void readWorkLogPage({ agentId, kind }, controller.signal).then(
      (result) => {
        if (!controller.signal.aborted) {
          setPage(result);
          onAgents(result.agents);
        }
      },
      () => {
        if (!controller.signal.aborted) setError(true);
      },
    );
    return () => controller.abort();
  }, [agentId, kind, onAgents, attempt]);

  async function loadMore() {
    if (!page?.nextCursor || loadingMore) return;
    setLoadingMore(true);
    setError(false);
    try {
      const next = await readWorkLogPage({
        agentId,
        kind,
        cursor: page.nextCursor,
      });
      setPage({ ...next, items: [...page.items, ...next.items] });
    } catch {
      setError(true);
    } finally {
      setLoadingMore(false);
    }
  }

  function retry() {
    setError(false);
    setAttempt((value) => value + 1);
  }

  return (
    <section
      aria-label="작업 기록 목록"
      aria-busy={(!page && !error) || loadingMore}
    >
      {!page && !error && (
        <p role="status" className="text-sm text-muted-foreground">
          작업 기록을 읽고 있어요.
        </p>
      )}
      {page?.items.length === 0 && (
        <p className="text-sm text-muted-foreground">
          조건에 맞는 작업 기록이 없어요.
        </p>
      )}
      {page && page.items.length > 0 && (
        <ul className="divide-y divide-border rounded-lg border border-border bg-card">
          {page.items.map((entry) => (
            <li key={entry.publicId}>
              <WorkLogRow entry={entry} />
            </li>
          ))}
        </ul>
      )}
      {error && (
        <p role="alert" className="mt-3 text-sm">
          작업 기록을 읽지 못했어요.
        </p>
      )}
      {!page && error && (
        <Button
          type="button"
          variant="outline"
          className="mt-3"
          onClick={retry}
        >
          다시 시도
        </Button>
      )}
      {page?.nextCursor && (
        <Button
          type="button"
          variant="outline"
          className="mt-3"
          disabled={loadingMore}
          onClick={() => void loadMore()}
        >
          {loadingMore ? "읽는 중" : "더 보기"}
        </Button>
      )}
    </section>
  );
}
