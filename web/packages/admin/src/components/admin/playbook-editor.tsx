"use client";

import { useEffect, useState } from "react";
import { cleanupReasonText } from "@fos/shared/lib/task-knowledge-cleanup.ts";
import { Button } from "@fos/shared/components/ui/button.tsx";
import { EmptyState } from "@fos/shared/components/ui/empty-state.tsx";
import { NativeSelect } from "@fos/shared/components/ui/native-select.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import {
  readPlaybookSites,
  type PlaybookSite,
} from "../../lib/playbook-api.ts";

import { FileEditor } from "./playbook-file-editor.tsx";

export function PlaybookEditor({ refresh = 0 }: { refresh?: number }) {
  const [sites, setSites] = useState<PlaybookSite[]>();
  const [selected, setSelected] = useState({ site: "", path: "" });
  const [blocked, setBlocked] = useState(false);
  const [error, setError] = useState<string>();
  const [attempt, setAttempt] = useState(0);
  const [updates, setUpdates] = useState(0);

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

  return (
    <div className="grid min-w-0 gap-5 lg:grid-cols-[14rem_minmax(0,1fr)]">
      {candidates.length > 0 ? (
        <section aria-label="정리 후보" className="space-y-2 lg:col-span-2">
          <h2 className="font-semibold">정리 후보</h2>
          <ul className="space-y-1 rounded-md border border-border p-3">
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
              </li>
            ))}
          </ul>
        </section>
      ) : null}
      {error ? (
        <LoadFailure message={error} onRetry={() => setAttempt(attempt + 1)} />
      ) : null}
      <aside
        className="space-y-3 lg:border-r lg:border-border lg:pr-5"
        aria-label="사이트와 파일 선택"
      >
        <label className="block space-y-1.5 text-sm font-medium">
          <span>사이트</span>
          <NativeSelect
            disabled={blocked}
            value={selected.site}
            onChange={(event) => {
              const next = sites.find(
                (item) => item.site === event.target.value,
              );
              if (next)
                setSelected({ site: next.site, path: next.paths[0] ?? "" });
            }}
          >
            {sites.map((item) => (
              <option key={item.site} value={item.site}>
                {item.title}
              </option>
            ))}
          </NativeSelect>
        </label>
        <label className="block space-y-1.5 text-sm font-medium">
          <span>파일</span>
          <NativeSelect
            disabled={blocked}
            value={selected.path}
            onChange={(event) =>
              setSelected({ ...selected, path: event.target.value })
            }
          >
            {site?.paths.map((path) => (
              <option key={path}>{path}</option>
            ))}
          </NativeSelect>
        </label>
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
