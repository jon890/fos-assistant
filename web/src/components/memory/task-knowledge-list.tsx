"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState, useTransition } from "react";
import { cleanupReasonText } from "@fos/shared/lib/task-knowledge-cleanup.ts";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { formatRelative } from "@/lib/format";
import {
  deleteTaskKnowledge,
  proposeTaskKnowledge,
  readTaskKnowledgeRevisions,
  reviewTaskKnowledge,
  updateTaskKnowledge,
  type TaskKnowledgeGroup,
  type TaskKnowledgeItem,
  type TaskKnowledgeRevision,
} from "@/lib/task-knowledge";
import { DeleteConfirm } from "./delete-confirm";
import { ExpandableRow } from "./expandable-row";
import { KnowledgeMarkdown } from "./knowledge-markdown";
import { TaskKnowledgeReviewActions } from "./task-knowledge-review-actions";
import { ProvenanceBadges, ProvenanceList } from "./memory-provenance";

export function TaskKnowledgeList({
  groups,
  focusId,
  readAt,
}: {
  groups: readonly TaskKnowledgeGroup[];
  focusId?: number;
  readAt: string;
}) {
  const router = useRouter();
  const [refreshing, startRefresh] = useTransition();
  const [openId, setOpenId] = useState(focusId);
  useEffect(() => {
    if (focusId != null)
      document
        .getElementById(`task-knowledge-${focusId}`)
        ?.scrollIntoView({ block: "nearest" });
  }, [focusId]);

  const candidates = groups
    .flatMap((group) => group.items)
    .filter((item) => item.cleanupReasons?.length > 0);

  function openCandidate(id: number) {
    setOpenId(id);
    document
      .getElementById(`task-knowledge-${id}`)
      ?.scrollIntoView({ block: "nearest" });
  }

  if (groups.length === 0)
    return (
      <p className="text-sm text-muted-foreground">
        남겨 둔 작업 요령이 없어요.
      </p>
    );

  return (
    <div className="space-y-5">
      {candidates.length > 0 ? (
        <section aria-label="정리 후보" className="space-y-2">
          <h2 className="font-semibold">정리 후보</h2>
          <ul className="space-y-1 rounded-md border border-border p-3">
            {candidates.map((item) => (
              <li
                key={item.id}
                className="flex flex-wrap items-center gap-x-2 text-sm"
              >
                <Button
                  variant="link"
                  className="h-auto max-w-full whitespace-normal px-0 text-left"
                  onClick={() => openCandidate(item.id)}
                >
                  {item.title}
                </Button>
                <span className="text-muted-foreground">
                  {cleanupReasonText(item.cleanupReasons)}
                </span>
              </li>
            ))}
          </ul>
        </section>
      ) : null}
      {groups.map((group) => (
        <section key={group.site ?? ""} aria-label={group.title}>
          <h2 className="mb-2 break-words font-semibold">{group.title}</h2>
          <ul className="space-y-2">
            {group.items.map((item) => (
              <ExpandableRow
                key={item.id}
                anchorId={`task-knowledge-${item.id}`}
                title={item.title}
                meta={
                  <>
                    <span>{item.archived ? "보관됨" : "개인 요령"}</span>
                    {item.lastUsedOn ? (
                      <span>마지막으로 쓴 날 {item.lastUsedOn}</span>
                    ) : null}
                    <ProvenanceBadges marks={item.provenance} />
                  </>
                }
                open={openId === item.id}
                onToggle={() =>
                  setOpenId(openId === item.id ? undefined : item.id)
                }
              >
                <TipDetails
                  item={item}
                  canPropose={group.site !== null && !item.archived}
                  mergeTargets={
                    group.site === null
                      ? []
                      : group.items.filter(
                          (other) => other.id !== item.id && !other.archived,
                        )
                  }
                  refreshing={refreshing}
                  readAt={readAt}
                  onChange={() => startRefresh(() => router.refresh())}
                />
              </ExpandableRow>
            ))}
          </ul>
        </section>
      ))}
    </div>
  );
}

function TipDetails({
  item,
  canPropose,
  mergeTargets,
  refreshing,
  readAt,
  onChange,
}: {
  item: TaskKnowledgeItem;
  canPropose: boolean;
  mergeTargets: readonly TaskKnowledgeItem[];
  refreshing: boolean;
  readAt: string;
  onChange(): void;
}) {
  const [draft, setDraft] = useState<{ content: string; revision: number }>();
  const [history, setHistory] = useState<TaskKnowledgeRevision[]>();
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [submitting, setBusy] = useState(false);
  const busy = submitting || refreshing;
  const [error, setError] = useState<string>();
  const [notice, setNotice] = useState<string>();

  async function run<T>(
    action: () => Promise<
      { ok: true; data: T } | { ok: false; message: string }
    >,
    done: (data: T) => void,
  ) {
    setBusy(true);
    setError(undefined);
    setNotice(undefined);
    const result = await action();
    setBusy(false);
    if (result.ok) done(result.data);
    else setError(result.message);
  }

  return (
    <>
      <TipContent
        item={item}
        readAt={readAt}
        draft={draft?.content}
        onChange={(content) =>
          setDraft((current) => current && { ...current, content })
        }
      />
      <div className="mt-3 flex flex-wrap gap-x-2 gap-y-3">
        {draft === undefined ? (
          <>
            <Button
              size="xs"
              variant="outline"
              disabled={busy}
              onClick={() =>
                setDraft({ content: item.content, revision: item.revision })
              }
            >
              고치기
            </Button>
            <Button
              size="xs"
              variant="outline"
              disabled={busy}
              onClick={() =>
                history
                  ? setHistory(undefined)
                  : void run(
                      () => readTaskKnowledgeRevisions(item.id),
                      setHistory,
                    )
              }
            >
              {history ? "이력 닫기" : "이력 보기"}
            </Button>
            {canPropose ? (
              <Button
                size="xs"
                variant="outline"
                disabled={busy}
                onClick={() =>
                  void run(
                    () => proposeTaskKnowledge(item.id),
                    () => {
                      setNotice("공용 제안을 올렸어요. 관리자가 검토해요.");
                    },
                  )
                }
              >
                공용으로 제안
              </Button>
            ) : null}
            <Button
              size="xs"
              variant="outline"
              disabled={busy}
              onClick={() => setConfirmDelete(true)}
            >
              지우기
            </Button>
          </>
        ) : (
          <>
            <Button
              size="xs"
              disabled={busy || draft.content.trim().length === 0}
              onClick={() =>
                void run(
                  () =>
                    updateTaskKnowledge(item.id, draft.revision, draft.content),
                  () => {
                    onChange();
                    setDraft(undefined);
                    setHistory(undefined);
                  },
                )
              }
            >
              저장
            </Button>
            <Button
              size="xs"
              variant="outline"
              disabled={busy}
              onClick={() => setDraft(undefined)}
            >
              취소
            </Button>
          </>
        )}
      </div>
      {draft === undefined && item.cleanupReasons?.length > 0 ? (
        <TaskKnowledgeReviewActions
          options={mergeTargets}
          busy={busy}
          submit={(revision, review, done) =>
            void run(
              () => reviewTaskKnowledge(item.id, revision, review),
              () => {
                onChange();
                setHistory(undefined);
                done();
              },
            )
          }
          source={item}
        />
      ) : null}
      {error ? (
        <p role="alert" className="mt-2 text-xs text-destructive">
          {error}
        </p>
      ) : null}
      {notice ? (
        <p role="status" className="mt-2 text-xs text-muted-foreground">
          {notice}
        </p>
      ) : null}
      {history ? <TipHistory history={history} readAt={readAt} /> : null}
      {confirmDelete ? (
        <DeleteConfirm
          title="이 요령을 지울까요?"
          description={item.title}
          busy={busy}
          onClose={() => setConfirmDelete(false)}
          onConfirm={() => {
            void run(
              () => deleteTaskKnowledge(item.id),
              () => onChange(),
            ).finally(() => setConfirmDelete(false));
          }}
        />
      ) : null}
    </>
  );
}

function TipContent({
  item,
  readAt,
  draft,
  onChange,
}: {
  item: TaskKnowledgeItem;
  readAt: string;
  draft?: string;
  onChange: (value: string) => void;
}) {
  return (
    <>
      {draft === undefined ? (
        <KnowledgeMarkdown content={item.content} />
      ) : (
        <Textarea
          aria-label="요령 내용"
          maxLength={2000}
          value={draft}
          onChange={(event) => onChange(event.target.value)}
        />
      )}
      {item.conversationId ? (
        <Link
          href={`/chat/${item.conversationId}`}
          prefetch={false}
          className="text-sm text-primary underline"
        >
          남긴 대화 보기
        </Link>
      ) : null}
      <ProvenanceList marks={item.provenance} readAt={readAt} />
    </>
  );
}

function TipHistory({
  history,
  readAt,
}: {
  history: readonly TaskKnowledgeRevision[];
  readAt: string;
}) {
  return (
    <div aria-label="이전 버전" className="mt-3 space-y-2 text-sm">
      {history.length === 0 ? (
        <p>이전 버전이 없어요.</p>
      ) : (
        history.map((entry) => (
          <details key={entry.revision}>
            <summary>
              버전 {entry.revision}
              {entry.changedBy ? <> · {entry.changedBy}</> : null} ·{" "}
              <time dateTime={entry.changedAt}>
                {formatRelative(entry.changedAt, new Date(readAt))}
              </time>
            </summary>
            <p className="whitespace-pre-wrap break-words">{entry.content}</p>
          </details>
        ))
      )}
    </div>
  );
}
