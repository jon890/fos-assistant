"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { formatRelative } from "@/lib/format";
import {
  deleteTaskKnowledge,
  proposeTaskKnowledge,
  readTaskKnowledgeRevisions,
  updateTaskKnowledge,
  type TaskKnowledgeGroup,
  type TaskKnowledgeItem,
  type TaskKnowledgeRevision,
} from "@/lib/task-knowledge";
import { DeleteConfirm } from "./delete-confirm";
import { ExpandableRow } from "./expandable-row";
import { ProvenanceBadges, ProvenanceList } from "./memory-provenance";

export function TaskKnowledgeList({
  initialGroups,
  focusId,
  readAt,
}: {
  initialGroups: TaskKnowledgeGroup[];
  focusId?: number;
  readAt: string;
}) {
  const [groups, setGroups] = useState(initialGroups);
  const [openId, setOpenId] = useState(focusId);
  useEffect(() => {
    if (focusId != null)
      document
        .getElementById(`task-knowledge-${focusId}`)
        ?.scrollIntoView({ block: "nearest" });
  }, [focusId]);

  function change(id: number, item?: TaskKnowledgeItem) {
    setGroups((current) =>
      current
        .map((group) => ({
          ...group,
          items: group.items.flatMap((row) =>
            row.id === id ? (item ? [item] : []) : [row],
          ),
        }))
        .filter((group) => group.items.length > 0),
    );
  }

  if (groups.length === 0)
    return (
      <p className="text-sm text-muted-foreground">
        남겨 둔 작업 요령이 없어요.
      </p>
    );

  return (
    <div className="space-y-5">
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
                    <span>{item.shared ? "공용 파일" : "개인 요령"}</span>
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
                  canPropose={group.site !== null && !item.shared}
                  readAt={readAt}
                  onChange={(updated) => change(item.id, updated)}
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
  readAt,
  onChange,
}: {
  item: TaskKnowledgeItem;
  canPropose: boolean;
  readAt: string;
  onChange(item?: TaskKnowledgeItem): void;
}) {
  const [draft, setDraft] = useState<string>();
  const [history, setHistory] = useState<TaskKnowledgeRevision[]>();
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [busy, setBusy] = useState(false);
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
        draft={draft}
        onChange={setDraft}
      />
      <div className="mt-3 flex flex-wrap gap-2">
        {draft === undefined ? (
          <>
            {item.shared ? null : (
              <Button
                size="xs"
                variant="outline"
                disabled={busy}
                onClick={() => setDraft(item.content)}
              >
                고치기
              </Button>
            )}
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
            {item.shared ? null : (
              <Button
                size="xs"
                variant="outline"
                disabled={busy}
                onClick={() => setConfirmDelete(true)}
              >
                지우기
              </Button>
            )}
          </>
        ) : (
          <>
            <Button
              size="xs"
              disabled={busy || draft.trim().length === 0}
              onClick={() =>
                void run(
                  () => updateTaskKnowledge(item.id, item.revision, draft),
                  (updated) => {
                    onChange(updated);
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
        <p className="whitespace-pre-wrap break-words text-sm">
          {item.content}
        </p>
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
  history: TaskKnowledgeRevision[];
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
