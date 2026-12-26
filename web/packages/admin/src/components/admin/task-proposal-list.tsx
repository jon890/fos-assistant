"use client";

import { useEffect, useState } from "react";
import { Button } from "@fos/shared/components/ui/button.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import { Textarea } from "@fos/shared/components/ui/textarea.tsx";
import { type PlaybookFile, readPlaybookFile } from "../../lib/playbook-api.ts";
import {
  decideTaskProposal,
  readTaskProposals,
  type TaskProposal,
} from "../../lib/task-proposal-api.ts";
import { FileEditor } from "./playbook-file-editor.tsx";
import { PlaybookConflictNotice } from "./playbook-conflict-notice.tsx";

const KIND = {
  FIX: "파일 고침",
  NEW_PLAYBOOK: "새 사이트",
  BLOCKED: "막힘",
};

const FILES = [
  "PLAYBOOK.md",
  "references/access.md",
  "references/flow.md",
  "references/blocks.md",
  "references/handoff.md",
];

export function TaskProposalList({
  onApplied,
  onClosed,
}: {
  onApplied: () => void;
  // 반영, 거절, 막힘 확인 중 무엇으로든 제안 하나를 처리하면 부른다.
  onClosed: () => void;
}) {
  const [proposals, setProposals] = useState<TaskProposal[]>();
  const [selected, setSelected] = useState<number>();
  const [attempt, setAttempt] = useState(0);
  const [error, setError] = useState<string>();
  const [notice, setNotice] = useState<string>();
  const [blocked, setBlocked] = useState(false);

  function reload() {
    setError(undefined);
    setBlocked(false);
    setSelected(undefined);
    setAttempt((value) => value + 1);
  }

  useEffect(() => {
    const controller = new AbortController();
    void readTaskProposals(controller.signal).then((result) => {
      if (controller.signal.aborted) return;
      if (result.ok) setProposals(result.data);
      else setError(result.message);
    });
    return () => controller.abort();
  }, [attempt]);

  if (error) return <LoadFailure message={error} onRetry={reload} />;
  if (!proposals) return <ListSkeleton />;

  const current = proposals.find((proposal) => proposal.id === selected);
  const sites = Map.groupBy(proposals, (proposal) => proposal.site);

  return (
    <div className="min-w-0 space-y-4">
      {notice ? (
        <p role="status" className="text-sm">
          {notice}
        </p>
      ) : null}
      {!proposals.length ? (
        <p className="text-sm text-muted-foreground">
          검토할 공용 제안이 없어요.
        </p>
      ) : null}
      <div className="grid min-w-0 gap-5 lg:grid-cols-[14rem_minmax(0,1fr)]">
        <aside aria-label="사이트별 공용 제안" className="space-y-4">
          {Array.from(sites, ([site, group]) => (
            <section key={site} aria-label={site}>
              <h2 className="mb-2 break-all text-sm font-semibold">{site}</h2>
              <ul className="space-y-2">
                {group.map((proposal) => (
                  <li key={proposal.id}>
                    <Button
                      variant={
                        proposal.id === selected ? "secondary" : "outline"
                      }
                      className="h-auto w-full flex-col items-start gap-0 whitespace-normal text-left"
                      aria-pressed={proposal.id === selected}
                      disabled={blocked && proposal.id !== selected}
                      onClick={() => setSelected(proposal.id)}
                    >
                      <span className="break-all">{proposal.section}</span>
                      <span className="text-xs text-muted-foreground">
                        {KIND[proposal.kind]} · {proposal.proposerCount}명
                      </span>
                      {proposal.sectionChanged ? (
                        <span className="text-xs text-destructive">
                          대상 절이 바뀜
                        </span>
                      ) : null}
                      {proposal.includesHeard ? (
                        <span className="text-xs text-muted-foreground">
                          화면 미확인
                        </span>
                      ) : null}
                    </Button>
                  </li>
                ))}
              </ul>
            </section>
          ))}
          <Button
            size="sm"
            variant="outline"
            disabled={blocked}
            onClick={reload}
          >
            목록 다시 읽기
          </Button>
        </aside>
        {current ? (
          <ProposalDetails
            key={current.id}
            proposal={current}
            onBlocked={setBlocked}
            onReload={reload}
            onClosed={(rejected) => {
              setProposals((items) =>
                items?.filter((item) => item.id !== current.id),
              );
              setSelected(undefined);
              setBlocked(false);
              setNotice(
                rejected
                  ? "제안을 버렸어요."
                  : current.kind === "BLOCKED"
                    ? "막힘을 확인했어요."
                    : "공용 파일에 반영했어요.",
              );
              if (!rejected && current.kind !== "BLOCKED") onApplied();
              onClosed();
            }}
          />
        ) : null}
      </div>
    </div>
  );
}

function ProposalDetails({
  proposal,
  onClosed,
  onBlocked,
  onReload,
}: {
  proposal: TaskProposal;
  onClosed: (rejected: boolean) => void;
  onBlocked: (blocked: boolean) => void;
  onReload: () => void;
}) {
  const [busy, setBusy] = useState(false);
  const [editing, setEditing] = useState(false);
  const [reason, setReason] = useState<string>();
  const [error, setError] = useState<string>();
  const [conflict, setConflict] = useState<PlaybookFile>();

  useEffect(
    () => onBlocked(busy || editing || reason !== undefined),
    [busy, editing, onBlocked, reason],
  );

  async function decide(change: Parameters<typeof decideTaskProposal>[1]) {
    setBusy(true);
    setError(undefined);
    const result = await decideTaskProposal(proposal, change);
    setBusy(false);
    if (result.ok) onClosed(change !== null && "reason" in change);
    return result;
  }

  async function submit(
    change: { files: Record<string, string> } | { reason: string } | null,
  ) {
    const result = await decide(change);
    if (!result.ok) {
      if (result.current) setConflict(result.current);
      else setError(result.message);
    }
  }

  return (
    <section className="min-w-0 space-y-4" aria-label="공용 제안 검토">
      <div className="space-y-2 rounded-md border border-border bg-card p-4">
        <h2 className="break-all font-semibold">
          {KIND[proposal.kind]} · {proposal.section}
        </h2>
        {proposal.rejectedBefore ? (
          <p className="break-words text-sm text-muted-foreground">
            이전에 버린 제안이에요. {proposal.rejectedReason}
          </p>
        ) : null}
        {proposal.sectionChanged ? (
          <p className="break-words text-sm text-destructive">
            제안한 뒤 대상 절이 바뀌었어요. 지금 원문과 견줘 반영하거나 버려
            주세요.
          </p>
        ) : null}
        {proposal.includesHeard ? (
          <p className="break-words text-sm text-muted-foreground">
            비서가 화면에서 직접 확인하지 않은 내용이 들어 있을 수 있어요.
            사용자가 말로 알려 준 내용인지 살펴 주세요.
          </p>
        ) : null}
        <h3 className="text-sm font-medium">제안 원문</h3>
        <pre className="max-h-64 overflow-auto whitespace-pre-wrap break-words text-sm">
          {proposal.content}
        </pre>
      </div>
      {proposal.kind === "FIX" && proposal.filePath ? (
        <FileEditor
          site={proposal.site}
          path={proposal.filePath}
          onBlocked={setEditing}
          reviewBusy={busy || reason !== undefined}
          applyProposal={(expectedRevision, content) =>
            decide({ path: proposal.filePath!, expectedRevision, content })
          }
        />
      ) : null}
      {proposal.kind === "NEW_PLAYBOOK" ? (
        <>
          {conflict ? (
            <PlaybookConflictNotice
              current={conflict}
              confirmDisabled={editing}
              onConfirm={onReload}
            />
          ) : null}
          <NewPlaybookFiles
            site={proposal.site}
            busy={busy || reason !== undefined}
            submitBlocked={!!conflict}
            onEditingChange={setEditing}
            onSubmit={(files) => void submit({ files })}
          />
        </>
      ) : null}
      {proposal.kind === "BLOCKED" ? (
        <>
          {proposal.filePath ? (
            <BlockedFile site={proposal.site} path={proposal.filePath} />
          ) : null}
          <Button
            disabled={busy || reason !== undefined}
            onClick={() => void submit(null)}
          >
            막힘 확인
          </Button>
        </>
      ) : null}
      {reason === undefined ? (
        <Button
          variant="outline"
          disabled={busy || editing}
          onClick={() => setReason("")}
        >
          제안 버리기
        </Button>
      ) : (
        <div className="space-y-2">
          <Textarea
            aria-label="버리는 까닭"
            maxLength={500}
            value={reason}
            readOnly={busy}
            onChange={(event) => setReason(event.target.value)}
          />
          <div className="flex flex-wrap gap-x-2 gap-y-3">
            <Button
              variant="destructive"
              disabled={!reason.trim() || busy}
              onClick={() => void submit({ reason })}
            >
              버리기
            </Button>
            <Button
              variant="outline"
              disabled={busy}
              onClick={() => setReason(undefined)}
            >
              취소
            </Button>
          </div>
        </div>
      )}
      {error ? (
        <p role="alert" className="text-sm text-destructive">
          {error}
        </p>
      ) : null}
    </section>
  );
}

function NewPlaybookFiles({
  site,
  busy,
  submitBlocked,
  onEditingChange,
  onSubmit,
}: {
  site: string;
  busy: boolean;
  submitBlocked: boolean;
  onEditingChange: (editing: boolean) => void;
  onSubmit: (files: Record<string, string>) => void;
}) {
  const initialFiles: Record<string, string> = {
    "PLAYBOOK.md": `---\nsite: ${site}\ntitle: \ndomains: []\n---\n`,
  };
  const [files, setFiles] = useState(initialFiles);
  const editing = FILES.some(
    (path) => (files[path] ?? "") !== (initialFiles[path] ?? ""),
  );

  useEffect(() => onEditingChange(editing), [editing, onEditingChange]);

  return (
    <section className="space-y-3" aria-label="새 사이트의 공용 파일">
      {FILES.map((path) => (
        <label key={path} className="block space-y-1 text-sm">
          <span className="font-mono">{path}</span>
          <Textarea
            className="min-h-28 font-mono"
            maxLength={65536}
            spellCheck={false}
            readOnly={busy}
            value={files[path] ?? ""}
            onChange={(event) =>
              setFiles({ ...files, [path]: event.target.value })
            }
          />
        </label>
      ))}
      <div className="flex flex-wrap gap-x-2 gap-y-3">
        <Button
          disabled={
            busy || submitBlocked || FILES.some((path) => !files[path]?.trim())
          }
          onClick={() => onSubmit(files)}
        >
          사이트 만들고 반영
        </Button>
        {editing ? (
          <Button
            variant="outline"
            disabled={busy}
            onClick={() => setFiles(initialFiles)}
          >
            편집 취소
          </Button>
        ) : null}
      </div>
    </section>
  );
}

function BlockedFile({ site, path }: { site: string; path: string }) {
  const [file, setFile] = useState<PlaybookFile>();
  const [error, setError] = useState<string>();
  useEffect(() => {
    const controller = new AbortController();
    void readPlaybookFile(site, path, controller.signal).then((result) => {
      if (controller.signal.aborted) return;
      if (result.ok) setFile(result.data);
      else setError(result.message);
    });
    return () => controller.abort();
  }, [site, path]);
  if (error)
    return (
      <p role="alert" className="text-sm text-destructive">
        {error}
      </p>
    );
  if (!file) return <ListSkeleton />;
  return (
    <details className="text-sm">
      <summary className="touch-area cursor-pointer">
        {path} · 현재 원문 (버전 {file.revision})
      </summary>
      <pre className="mt-2 max-h-64 overflow-auto whitespace-pre-wrap break-words">
        {file.content}
      </pre>
    </details>
  );
}
