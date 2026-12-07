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
import { Textarea } from "@fos/shared/components/ui/textarea.tsx";
import { SERVICE_TIME_ZONE } from "@fos/shared/lib/service-time.ts";
import {
  changePlaybook,
  keepPlaybook,
  readPlaybookFile,
  readPlaybookSites,
  type PlaybookFile,
  type PlaybookRevision,
  type PlaybookSite,
  type ReadResult,
} from "../../lib/playbook-api.ts";

import { PlaybookConflictNotice } from "./playbook-conflict-notice.tsx";

const DATE = new Intl.DateTimeFormat("ko-KR", {
  dateStyle: "medium",
  timeStyle: "short",
  timeZone: SERVICE_TIME_ZONE,
});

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

export function FileEditor({
  site,
  path,
  onBlocked,
  applyProposal,
  reviewBusy = false,
  cleanupCandidate = false,
  onChanged,
}: {
  site: string;
  path: string;
  onBlocked: (blocked: boolean) => void;
  applyProposal?: (
    revision: number,
    content: string,
  ) => Promise<ReadResult<null>>;
  reviewBusy?: boolean;
  cleanupCandidate?: boolean;
  onChanged?: () => void;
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
      onChanged?.();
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

  async function keep() {
    if (!file || busy || dirty || conflict) return;
    setBusy(true);
    setError(undefined);
    setNotice(undefined);
    const result = await keepPlaybook(site, path, file.revision);
    setBusy(false);
    if (result.ok) {
      setNotice("파일을 그대로 두었어요.");
      onChanged?.();
    } else {
      setError(result.message);
      setAttempt((value) => value + 1);
      onChanged?.();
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
        {cleanupCandidate ? (
          <Button
            variant="outline"
            disabled={busy || dirty || !!conflict}
            onClick={() => void keep()}
          >
            그대로 두기
          </Button>
        ) : null}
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
