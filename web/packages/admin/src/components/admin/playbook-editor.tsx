"use client";

import { useEffect, useState } from "react";
import { cleanupReasonText } from "@fos/shared/lib/task-knowledge-cleanup.ts";
import { Button } from "@fos/shared/components/ui/button.tsx";
import { EmptyState } from "@fos/shared/components/ui/empty-state.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import {
  readPlaybookSites,
  type PlaybookSite,
} from "../../lib/playbook-api.ts";
import { readTaskProposals } from "../../lib/task-proposal-api.ts";
import { PlaybookDelete } from "./playbook-delete.tsx";
import { PlaybookFileTree } from "./playbook-file-tree.tsx";

import { FileEditor } from "./playbook-file-editor.tsx";

export function PlaybookEditor({
  refresh = 0,
  proposalRefresh = 0,
}: {
  refresh?: number;
  proposalRefresh?: number;
}) {
  const [sites, setSites] = useState<PlaybookSite[]>();
  const [selected, setSelected] = useState({ site: "", path: "" });
  const [blocked, setBlocked] = useState(false);
  const [error, setError] = useState<string>();
  const [attempt, setAttempt] = useState(0);
  const [updates, setUpdates] = useState(0);
  const [deleted, setDeleted] = useState<string>();
  const [proposalCounts, setProposalCounts] = useState<
    ReadonlyMap<string, number>
  >(new Map());

  // 공용 제안이 가리키는 파일마다 기다리는 제안 수를 센다. 못 읽으면 표시만 뺀다.
  useEffect(() => {
    const controller = new AbortController();
    void readTaskProposals(controller.signal).then((result) => {
      if (controller.signal.aborted || !result.ok) return;
      const counts = new Map<string, number>();
      for (const proposal of result.data) {
        if (!proposal.filePath) continue;
        const key = `${proposal.site}/${proposal.filePath}`;
        counts.set(key, (counts.get(key) ?? 0) + 1);
      }
      setProposalCounts(counts);
    });
    return () => controller.abort();
  }, [attempt, refresh, proposalRefresh]);

  useEffect(() => {
    const controller = new AbortController();
    void readPlaybookSites(controller.signal).then((result) => {
      if (controller.signal.aborted) return;
      if (!result.ok) {
        setError(result.message);
        return;
      }
      setError(undefined);
      const first = result.data[0];
      setSites(result.data);
      if (first)
        setSelected((current) =>
          result.data.some((site) => site.site === current.site)
            ? current
            : { site: first.site, path: first.paths[0] ?? "" },
        );
    });
    return () => controller.abort();
  }, [attempt, refresh, updates]);

  if (error && !sites)
    return (
      <LoadFailure
        message={error}
        onRetry={() => {
          setError(undefined);
          setAttempt(attempt + 1);
        }}
      />
    );
  if (!sites) return <ListSkeleton />;
  if (!sites.length)
    return (
      <EmptyState
        title="공용 작업 지식이 없어요"
        description="읽거나 편집할 파일이 아직 없어요."
      />
    );

  const site = sites.find((item) => item.site === selected.site);
  const candidates = sites.flatMap((item) =>
    (item.cleanupCandidates ?? []).map((candidate) => ({
      ...candidate,
      site: item.site,
      title: item.title,
    })),
  );
  const selectedCandidate = site?.cleanupCandidates?.find(
    (candidate) => candidate.path === selected.path,
  );

  function removeSite(removed: PlaybookSite) {
    const rest = sites?.filter((item) => item.site !== removed.site) ?? [];
    setSites(rest);
    setSelected({
      site: rest[0]?.site ?? "",
      path: rest[0]?.paths[0] ?? "",
    });
    setDeleted(removed.title);
    setUpdates((value) => value + 1);
  }

  return (
    <div className="grid min-w-0 gap-5 lg:grid-cols-[16rem_minmax(0,1fr)]">
      {candidates.length > 0 ? (
        <section aria-label="정리 후보" className="space-y-2 lg:col-span-2">
          <h2 className="font-semibold">정리 후보</h2>
          <ul className="space-y-1 rounded-md border border-border bg-card p-3">
            {candidates.map((item) => (
              <li
                key={`${item.site}/${item.path}`}
                className="flex flex-wrap items-center gap-x-2 text-sm"
              >
                <Button
                  variant="link"
                  className="h-auto max-w-full whitespace-normal px-0 text-left"
                  disabled={blocked}
                  onClick={() =>
                    setSelected({ site: item.site, path: item.path })
                  }
                >
                  {item.title} · {item.path}
                </Button>
                <span className="text-muted-foreground">
                  {cleanupReasonText(item.reasons)}
                </span>
                {item.overlapLines?.length ? (
                  <ul className="w-full list-disc space-y-0.5 pl-5 text-xs text-muted-foreground">
                    {item.overlapLines.map((line) => (
                      <li key={line} className="break-words">
                        {line}
                      </li>
                    ))}
                  </ul>
                ) : null}
              </li>
            ))}
          </ul>
        </section>
      ) : null}
      {error ? (
        <LoadFailure message={error} onRetry={() => setAttempt(attempt + 1)} />
      ) : null}
      <aside
        className="min-w-0 lg:border-r lg:border-border lg:pr-5"
        aria-label="공용 파일 선택"
      >
        <PlaybookFileTree
          sites={sites}
          selected={selected}
          blocked={blocked}
          proposalCounts={proposalCounts}
          onSelect={(next) => {
            setDeleted(undefined);
            setSelected(next);
          }}
        />
        {site && !site.common ? (
          <PlaybookDelete
            key={site.site}
            site={site}
            disabled={blocked}
            onDeleted={() => removeSite(site)}
          />
        ) : null}
        {deleted ? (
          <p role="status" className="mt-3 text-sm text-muted-foreground">
            {deleted} 작업 지식을 삭제했어요.
          </p>
        ) : null}
      </aside>
      {selected.path ? (
        <FileEditor
          key={`${selected.site}/${selected.path}`}
          {...selected}
          onBlocked={setBlocked}
          cleanupCandidate={!!selectedCandidate}
          onChanged={() => setUpdates((value) => value + 1)}
        />
      ) : null}
    </div>
  );
}
