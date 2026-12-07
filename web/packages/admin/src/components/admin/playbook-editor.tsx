"use client";

import { useEffect, useState } from "react";
import { Button } from "@fos/shared/components/ui/button.tsx";
import { EmptyState } from "@fos/shared/components/ui/empty-state.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import { Textarea } from "@fos/shared/components/ui/textarea.tsx";
import { SERVICE_TIME_ZONE } from "@fos/shared/lib/service-time.ts";
import {
  changePlaybook,
  readPlaybookFile,
  readPlaybookSites,
  type PlaybookFile,
  type PlaybookRevision,
  type PlaybookSite,
  type ReadResult,
} from "../../lib/playbook-api.ts";
import { readTaskProposals } from "../../lib/task-proposal-api.ts";
import { PlaybookFileTree } from "./playbook-file-tree.tsx";

import { PlaybookConflictNotice } from "./playbook-conflict-notice.tsx";

const DATE = new Intl.DateTimeFormat("ko-KR", {
  dateStyle: "medium",
  timeStyle: "short",
  timeZone: SERVICE_TIME_ZONE,
});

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
  }, [attempt, refresh]);

  if (error)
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

  return (
    <div className="grid min-w-0 gap-5 lg:grid-cols-[16rem_minmax(0,1fr)]">
      <aside
        className="min-w-0 lg:border-r lg:border-border lg:pr-5"
        aria-label="공용 파일 선택"
      >
        <PlaybookFileTree
          sites={sites}
          selected={selected}
          blocked={blocked}
          proposalCounts={proposalCounts}
          onSelect={setSelected}
        />
      </aside>
      {selected.path ? (
        <FileEditor
          key={`${selected.site}/${selected.path}`}
          {...selected}
          onBlocked={setBlocked}
        />
      ) : null}
    </div>
  );
}

export function FileEditor({
  site,
  path,
  onBlocked,
  applyProposal,
  reviewBusy = false,
}: {
  site: string;
  path: string;
  onBlocked: (blocked: boolean) => void;
  applyProposal?: (
    revision: number,
    content: string,
  ) => Promise<ReadResult<null>>;
  reviewBusy?: boolean;
}) {
  const [file, setFile] = useState<PlaybookFile>();
  const [draft, setDraft] = useState("");
  const [conflict, setConflict] = useState<PlaybookFile>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const [notice, setNotice] = useState<string>();
  const [attempt, setAttempt] = useState(0);
  const dirty = file !== undefined && draft !== file.content;

  useEffect(() => {
    const controller = new AbortController();
    void readPlaybookFile(site, path, controller.signal).then((result) => {
      if (controller.signal.aborted) return;
      if (!result.ok) {
        setError(result.message);
        return;
      }
      setFile(result.data);
      setDraft(result.data.content);
    });
    return () => controller.abort();
  }, [site, path, attempt]);

  useEffect(
    () => onBlocked(dirty || busy || conflict !== undefined),
    [busy, conflict, dirty, onBlocked],
  );

  async function save(restore?: PlaybookRevision) {
    if (!file || busy || reviewBusy || conflict) return;
    setBusy(true);
    setError(undefined);
    setNotice(undefined);
    if (applyProposal) {
      const result = await applyProposal(file.revision, draft);
      setBusy(false);
      if (!result.ok) {
        if (result.current) setConflict(result.current);
        else setError(result.message);
      }
      return;
    }
    const result = await changePlaybook(
      site,
      path,
      file.revision,
      restore ? { restoreRevision: restore.revision } : { content: draft },
    );
    setBusy(false);
    if (result.ok) {
      setFile(result.data);
      setDraft(result.data.content);
      setNotice(
        restore ? "이전 원문을 새 버전으로 저장했어요." : "파일을 저장했어요.",
      );
    } else if (result.current) {
      setConflict(result.current);
      if (restore) setDraft(restore.content);
    } else {
      setError(result.message);
    }
  }

  if (!file && error)
    return (
      <LoadFailure
        message={error}
        onRetry={() => {
          setError(undefined);
          setAttempt(attempt + 1);
        }}
      />
    );
  if (!file) return <ListSkeleton />;

  function discard() {
    setDraft((conflict ?? file)?.content ?? "");
    setFile(conflict ?? file);
    setConflict(undefined);
    setError(undefined);
  }

  return (
    <section className="min-w-0 space-y-4" aria-label="공용 파일 편집">
      <FileEditorHeading
        file={file}
        conflict={conflict}
        onConfirm={(latest) => {
          setFile(latest);
          setConflict(undefined);
        }}
      />
      <Textarea
        aria-label="Markdown 원문"
        value={draft}
        readOnly={busy || reviewBusy}
        maxLength={65536}
        spellCheck={false}
        onChange={(event) => {
          setDraft(event.target.value);
          setNotice(undefined);
        }}
        className="h-72 min-h-56 resize-y font-mono leading-relaxed lg:h-[27rem]"
      />
      <div className="flex flex-wrap items-center gap-2">
        <Button
          disabled={
            (!applyProposal && !dirty) ||
            !draft.trim() ||
            busy ||
            reviewBusy ||
            !!conflict
          }
          onClick={() => void save()}
        >
          {applyProposal ? "반영하고 저장" : "저장"}
        </Button>
        {dirty || conflict ? (
          <Button variant="outline" disabled={busy} onClick={discard}>
            편집 취소
          </Button>
        ) : null}
        {notice ? (
          <span role="status" className="text-sm text-muted-foreground">
            {notice}
          </span>
        ) : null}
      </div>
      {error ? (
        <p role="alert" className="text-sm text-destructive">
          {error}
        </p>
      ) : null}
      <FileRevisions
        file={file}
        reviewing={!!applyProposal}
        disabled={busy || dirty || !!conflict}
        onRestore={(entry) => void save(entry)}
      />
    </section>
  );
}

function FileEditorHeading({
  file,
  conflict,
  onConfirm,
}: {
  file: PlaybookFile;
  conflict?: PlaybookFile;
  onConfirm: (latest: PlaybookFile) => void;
}) {
  return (
    <>
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 className="break-all font-mono text-base font-semibold">
          {file.path}
        </h2>
        <span className="shrink-0 text-sm text-muted-foreground">
          버전 {file.revision}
        </span>
      </div>
      {conflict ? (
        <PlaybookConflictNotice
          current={conflict}
          onConfirm={() => onConfirm(conflict)}
        />
      ) : null}
    </>
  );
}

function FileRevisions({
  file,
  reviewing,
  disabled,
  onRestore,
}: {
  file: PlaybookFile;
  reviewing: boolean;
  disabled: boolean;
  onRestore: (entry: PlaybookRevision) => void;
}) {
  if (reviewing)
    return (
      <details className="text-sm">
        <summary className="cursor-pointer">편집 전 원문</summary>
        <pre className="mt-2 max-h-64 overflow-auto whitespace-pre-wrap break-words">
          {file.content}
        </pre>
      </details>
    );
  const { revisions } = file;
  return (
    <section
      className="space-y-2 border-t border-border pt-4"
      aria-label="파일 이력"
    >
      <h3 className="text-sm font-semibold">파일 이력</h3>
      {!revisions.length ? (
        <p className="text-sm text-muted-foreground">이전 버전이 없어요.</p>
      ) : null}
      {revisions.map((entry) => (
        <details
          key={entry.revision}
          data-revision={entry.revision}
          className="rounded-md border border-border px-3 py-2"
        >
          <summary className="cursor-pointer text-sm">
            버전 {entry.revision}{" "}
            {entry.changedBy ? ` · ${entry.changedBy}` : ""} ·{" "}
            {DATE.format(new Date(entry.changedAt))}
          </summary>
          <pre className="my-2 max-h-64 overflow-auto whitespace-pre-wrap break-words text-sm">
            {entry.content}
          </pre>
          <Button
            size="sm"
            variant="outline"
            disabled={disabled}
            onClick={() => onRestore(entry)}
          >
            이 원문으로 되돌리기
          </Button>
        </details>
      ))}
    </section>
  );
}
