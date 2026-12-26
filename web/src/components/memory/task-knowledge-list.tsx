"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState, useTransition } from "react";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { formatRelative } from "@/lib/format";
import {
  deleteTaskKnowledge,
  personalCleanupText,
  readTaskKnowledgeRevisions,
  reviewTaskKnowledge,
  updateTaskKnowledge,
  type TaskKnowledgeGroup,
  type TaskKnowledgeItem,
  type TaskKnowledgeOverlayLine,
  type TaskKnowledgeRevision,
} from "@/lib/task-knowledge";
import { DeleteConfirm } from "./delete-confirm";
import { ExpandableRow } from "./expandable-row";
import { KnowledgeMarkdown } from "./knowledge-markdown";
import { TaskKnowledgeReviewActions } from "./task-knowledge-review-actions";
import { TaskOverlayEditor, TaskOverlayLines } from "./task-overlay-lines";
import { TaskOwnProposal } from "./task-own-proposal";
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
  const [openKey, setOpenKey] = useState(() => rowKeyOf(groups, focusId));
  useEffect(() => {
    if (focusId != null)
      document
        .getElementById(`task-knowledge-${focusId}`)
        ?.scrollIntoView({ block: "nearest" });
  }, [focusId]);

  // overlay 는 펼친 사이트 줄 안에만 있어, 펼친 내용이 그려진 뒤에 옮긴다. 누를 때마다 새 객체라 같은 후보를 다시 눌러도 옮긴다.
  const [target, setTarget] = useState<{ id: number }>();
  useEffect(() => {
    if (target)
      document
        .getElementById(`task-knowledge-${target.id}`)
        ?.scrollIntoView({ block: "nearest" });
  }, [target]);

  const candidates = groups.flatMap((group) =>
    group.items
      .filter((item) => item.cleanupReasons?.length > 0)
      .map((item) => ({
        item,
        // 같은 절 이름을 여러 사이트가 쓰므로 어느 사이트의 것인지 함께 보인다.
        site: isSite(group) ? group.title : undefined,
      })),
  );

  function toggle(key: string) {
    setOpenKey(openKey === key ? undefined : key);
  }

  function openCandidate(id: number) {
    setOpenKey(rowKeyOf(groups, id));
    setTarget({ id });
  }

  const sites = groups.filter(isSite);
  const topics = groups.filter(
    (group) => !isSite(group) && group.items.length > 0,
  );
  const refresh = () => startRefresh(() => router.refresh());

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
            {candidates.map(({ item, site }) => (
              <li
                key={item.id}
                className="flex flex-wrap items-center gap-x-2 text-sm"
              >
                {site ? <span className="break-words">{site}</span> : null}
                <Button
                  variant="link"
                  className="h-auto max-w-full whitespace-normal px-0 text-left"
                  onClick={() => openCandidate(item.id)}
                >
                  {item.title}
                </Button>
                <span className="text-muted-foreground">
                  {personalCleanupText(item.cleanupReasons)}
                </span>
              </li>
            ))}
          </ul>
        </section>
      ) : null}
      {sites.length > 0 ? (
        <section aria-label="사이트">
          <h2 className="mb-2 font-semibold">사이트</h2>
          <ul className="space-y-2">
            {sites.map((group) => (
              <ExpandableRow
                key={group.site}
                title={group.title}
                meta={<SiteMeta group={group} />}
                open={openKey === siteKey(group.site)}
                onToggle={() => toggle(siteKey(group.site))}
              >
                <SiteSections
                  group={group}
                  refreshing={refreshing}
                  readAt={readAt}
                  onChange={refresh}
                />
              </ExpandableRow>
            ))}
          </ul>
        </section>
      ) : null}
      {topics.map((group) => (
        <section key={group.title} aria-label={group.title}>
          <h2 className="mb-2 break-words font-semibold">{group.title}</h2>
          <ul className="space-y-2">
            {group.items.map((item) => (
              <ExpandableRow
                key={item.id}
                anchorId={`task-knowledge-${item.id}`}
                title={item.title}
                meta={<ItemMeta item={item} />}
                open={openKey === itemKey(item.id)}
                onToggle={() => toggle(itemKey(item.id))}
              >
                <TipDetails
                  item={item}
                  refreshing={refreshing}
                  readAt={readAt}
                  onChange={refresh}
                />
              </ExpandableRow>
            ))}
          </ul>
        </section>
      ))}
    </div>
  );
}

type SiteGroup = TaskKnowledgeGroup & { site: string };

function isSite(group: TaskKnowledgeGroup): group is SiteGroup {
  return group.site !== null;
}

function siteKey(site: string) {
  return `site:${site}`;
}

function itemKey(id: number) {
  return `item:${id}`;
}

/** 그 요령을 보이는 줄이다. overlay 는 사이트 줄 안에 있다. */
function rowKeyOf(groups: readonly TaskKnowledgeGroup[], id?: number) {
  const group = groups.find((each) =>
    each.items.some((item) => item.id === id),
  );
  if (!group || id == null) return undefined;
  return isSite(group) ? siteKey(group.site) : itemKey(id);
}

function SiteMeta({ group }: { group: SiteGroup }) {
  return (
    <>
      <span>내 설정 {group.items.length}개</span>
      {group.proposals.length > 0 ? (
        <span>검토 전 제안 {group.proposals.length}개</span>
      ) : null}
    </>
  );
}

function ItemMeta({ item }: { item: TaskKnowledgeItem }) {
  return (
    <>
      <span>
        {item.archived ? "보관됨" : item.overlay ? "내 설정" : "개인 요령"}
      </span>
      {item.lastUsedOn ? <span>마지막으로 쓴 날 {item.lastUsedOn}</span> : null}
      <ProvenanceBadges marks={item.provenance} />
    </>
  );
}

/** 한 사이트의 절마다 내 설정과 검토 전 제안을 보인다. 공용 절의 원문은 관리자 화면에서만 본다. */
function SiteSections({
  group,
  refreshing,
  readAt,
  onChange,
}: {
  group: SiteGroup;
  refreshing: boolean;
  readAt: string;
  onChange(): void;
}) {
  const sections = new Map<string, string>();
  for (const { overlay } of group.items)
    if (overlay) sections.set(overlay.section, overlay.sectionTitle);
  for (const proposal of group.proposals)
    if (!sections.has(proposal.section))
      sections.set(proposal.section, proposal.sectionTitle);

  return (
    <div className="divide-y divide-border">
      {[...sections].map(([section, title]) => (
        <section
          key={section}
          aria-label={title}
          className="space-y-4 py-4 first:pt-0 last:pb-0"
        >
          <h4 className="break-words font-semibold">{title}</h4>
          {group.items
            .filter((item) => item.overlay?.section === section)
            .map((item) => (
              <div
                key={item.id}
                id={`task-knowledge-${item.id}`}
                className="scroll-mt-4"
              >
                <p className="mb-2 flex flex-wrap items-center gap-x-2 text-xs text-muted-foreground">
                  <ItemMeta item={item} />
                </p>
                <TipDetails
                  item={item}
                  refreshing={refreshing}
                  readAt={readAt}
                  onChange={onChange}
                />
              </div>
            ))}
          {group.proposals
            .filter((proposal) => proposal.section === section)
            .map((proposal) => (
              <TaskOwnProposal
                key={proposal.id}
                proposal={proposal}
                refreshing={refreshing}
                onChange={onChange}
              />
            ))}
        </section>
      ))}
    </div>
  );
}

/** 고치는 중인 값이다. 주제 요령은 본문을, overlay 는 줄을 고친다. */
type Draft = {
  revision: number;
  content: string;
  lines: readonly TaskKnowledgeOverlayLine[];
};

function savable(item: TaskKnowledgeItem, draft: Draft) {
  return item.overlay
    ? draft.lines.length > 0 &&
        draft.lines.every((line) => line.about.trim() && line.text.trim())
    : draft.content.trim().length > 0;
}

function TipDetails({
  item,
  refreshing,
  readAt,
  onChange,
}: {
  item: TaskKnowledgeItem;
  refreshing: boolean;
  readAt: string;
  onChange(): void;
}) {
  const [draft, setDraft] = useState<Draft>();
  const [history, setHistory] = useState<TaskKnowledgeRevision[]>();
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [submitting, setBusy] = useState(false);
  const busy = submitting || refreshing;
  const [error, setError] = useState<string>();

  async function run<T>(
    action: () => Promise<
      { ok: true; data: T } | { ok: false; message: string }
    >,
    done: (data: T) => void,
  ) {
    setBusy(true);
    setError(undefined);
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
        busy={busy}
        onChange={(change) =>
          setDraft((current) => current && { ...current, ...change })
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
                setDraft({
                  revision: item.revision,
                  content: item.content,
                  lines: item.overlay?.lines ?? [],
                })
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
          <DraftActions
            busy={busy}
            canSave={savable(item, draft)}
            onCancel={() => setDraft(undefined)}
            onSave={() =>
              void run(
                () =>
                  updateTaskKnowledge(
                    item.id,
                    draft.revision,
                    item.overlay
                      ? { lines: draft.lines }
                      : { content: draft.content },
                  ),
                () => {
                  onChange();
                  setDraft(undefined);
                  setHistory(undefined);
                },
              )
            }
          />
        )}
      </div>
      {draft === undefined && item.cleanupReasons?.length > 0 ? (
        <TaskKnowledgeReviewActions
          busy={busy}
          submit={(action) =>
            void run(
              () => reviewTaskKnowledge(item.id, item.revision, action),
              () => {
                onChange();
                setHistory(undefined);
              },
            )
          }
        />
      ) : null}
      {error ? (
        <p role="alert" className="mt-2 text-xs text-destructive">
          {error}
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

function DraftActions({
  busy,
  canSave,
  onSave,
  onCancel,
}: {
  busy: boolean;
  canSave: boolean;
  onSave(): void;
  onCancel(): void;
}) {
  return (
    <>
      <Button size="xs" disabled={busy || !canSave} onClick={onSave}>
        저장
      </Button>
      <Button size="xs" variant="outline" disabled={busy} onClick={onCancel}>
        취소
      </Button>
    </>
  );
}

function TipContent({
  item,
  readAt,
  draft,
  busy,
  onChange,
}: {
  item: TaskKnowledgeItem;
  readAt: string;
  draft?: Draft;
  busy: boolean;
  onChange(change: Partial<Draft>): void;
}) {
  return (
    <>
      {draft === undefined ? (
        item.overlay ? (
          <TaskOverlayLines lines={item.overlay.lines} />
        ) : (
          <KnowledgeMarkdown content={item.content} />
        )
      ) : item.overlay ? (
        <TaskOverlayEditor
          lines={draft.lines}
          busy={busy}
          onChange={(lines) => onChange({ lines })}
        />
      ) : (
        <Textarea
          aria-label="요령 내용"
          maxLength={2000}
          value={draft.content}
          onChange={(event) => onChange({ content: event.target.value })}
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
