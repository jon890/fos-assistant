"use client";

import { useState } from "react";
import { FileText } from "lucide-react";
import { cn } from "cn";
import { formatRelative } from "@/lib/format";
import { memoryAreaColor } from "./memory-areas";
import { Button } from "@/components/ui/button";
import { useExit } from "@/components/ui/use-exit";
import { deleteMemory } from "@/lib/memory-api";
import { placeMemory } from "@/lib/memory-list-api";
import { DeleteConfirm } from "./delete-confirm";
import { DocumentRowEditor } from "./document-row-editor";
import { ExpandableRow } from "./expandable-row";
import { MemoryEditForm } from "./memory-edit-form";
import { MemoryMeta } from "./memory-meta";
import { ProfileMovingMarks } from "./profile-moving";
import { MemoryDetails } from "./memory-details";
import type { TopicTarget } from "@/lib/topic-links";
import type { Memory } from "./memory-list";

/** 목록을 다시 읽은 뒤 기다림을 푼다. 다시 읽기가 실패하면 안내를 보인다. */
async function reloadThenRelease(
  reload: () => Promise<void>,
  setError: (message: string) => void,
  release: () => void,
) {
  try {
    await reload();
  } catch {
    setError("목록을 다시 읽지 못했어요. 화면을 새로 고쳐 주세요.");
  } finally {
    release();
  }
}

/** 지우기 확인 창의 제목과 설명이다. */
const DELETE_TEXT = {
  document: {
    title: "이 문서를 지울까요?",
    description:
      "지운 문서는 에이전트와 외부 서비스가 더 이상 찾지 못하고 되살릴 수 없어요.",
  },
  memory: {
    title: "이 기억을 지울까요?",
    description: "지운 기억은 다음 대화부터 쓰이지 않고 되살릴 수 없어요.",
  },
};

/**
 * 한 목록의 한 줄이다. 기억과 문서를 함께 그린다. 누르면 펼쳐 요약과 본문, 출처, 이력을 보이고 고치거나 보관하거나 지운다.
 *
 * <p>고치기만 둘로 나뉜다. 기억은 본문과 꺼내는 방식을 고치고, 문서는 문서를 열어 판 번호와 함께 본문을 고친다.
 */
export function MemoryItem({
  memory,
  document,
  canEdit,
  canArchive,
  collectionName,
  topics,
  open,
  readAt,
  entering = false,
  onToggle,
  onChanged,
}: {
  memory: Memory;
  /** 문서 줄이다. 고치기에 문서 편집기를 쓴다. */
  document: boolean;
  canEdit: boolean;
  /** 주인의 개인 맥락 주제 문서다. 보관과 되살리기를 보인다. */
  canArchive: boolean;
  /** 문서와 기억 줄의 영역 이름이다. */
  collectionName?: string;
  topics: ReadonlyMap<string, TopicTarget>;
  open: boolean;
  readAt: string;
  /** 화면을 연 뒤에 생긴 줄이다. 등장 움직임을 준다 */
  entering?: boolean;
  onToggle(): void;
  onChanged(): Promise<void>;
}) {
  const { leaving, exit } = useExit();
  const [editing, setEditing] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [pending, setPending] = useState<"place" | "remove" | null>(null);
  const [error, setError] = useState<string>();
  const archived = memory.state === "ARCHIVED";

  async function remove() {
    setPending("remove");
    setError(undefined);
    let response: Response;
    try {
      response = await deleteMemory(memory.id);
    } catch {
      setError(
        document ? "문서를 지우지 못했어요." : "기억을 지우지 못했어요.",
      );
      setConfirming(false);
      return;
    } finally {
      setPending(null);
    }
    setConfirming(false);
    if (!response.ok) {
      setError(
        document ? "문서를 지우지 못했어요." : "기억을 지우지 못했어요.",
      );
      return;
    }
    // 요청이 성공한 뒤에만 줄을 흐리게 하고 목록을 다시 읽는다. 다시 읽기가 끝나야 줄의 흐림이 풀린다.
    exit(onChanged);
  }

  async function place() {
    setPending("place");
    setError(undefined);
    const result = await placeMemory(memory.id, !archived);
    if (!result.ok) {
      setPending(null);
      setError(result.message);
      return;
    }
    // 보관하면 줄이 다른 목록으로 옮겨 가므로 이 줄은 흐리게 빠진다. 목록 다시 읽기가 실패해 줄이 남아도 단추를 다시 쓸 수 있게 기다림을 푼다.
    exit(() => reloadThenRelease(onChanged, setError, () => setPending(null)));
  }

  async function saved() {
    setEditing(false);
    await onChanged();
  }

  // 풀지 못한 기억은 본문이 오지 않는다. 빈 칸으로 덮어쓰지 않게 고치기를 보이지 않는다.
  const editable = canEdit && !memory.unreadable;
  const changedAt = memory.updatedAt ?? memory.createdAt;
  const areaColor = memoryAreaColor(memory.collection ?? "");
  return (
    <ExpandableRow
      title={memory.title}
      anchorId={`memory-${memory.id}`}
      marks={<ProfileMovingMarks moving={memory.profileMoving} />}
      meta={<MemoryMeta memory={memory} />}
      preview={{
        icon: (
          <span
            aria-hidden
            className={cn(
              "grid size-10 shrink-0 place-items-center rounded-lg @min-[761px]:size-11",
              areaColor.surface,
              areaColor.ink,
            )}
          >
            <FileText className="size-5" />
          </span>
        ),
        label: collectionName ? (
          <span
            className={cn(
              "block truncate text-xs font-semibold",
              areaColor.ink,
            )}
          >
            {collectionName}
          </span>
        ) : null,
        summary:
          memory.unreadable || (open && memory.summary === memory.content)
            ? undefined
            : memory.summary || undefined,
        time: changedAt ? (
          <time
            dateTime={changedAt}
            className="hidden shrink-0 text-xs text-muted-foreground @min-[761px]:block"
          >
            {formatRelative(changedAt, new Date(readAt))}
          </time>
        ) : null,
      }}
      open={open}
      onToggle={() => {
        setEditing(false);
        setError(undefined);
        onToggle();
      }}
      leaving={leaving}
      entering={entering}
    >
      {error ? (
        <p role="alert" className="mb-2 text-sm text-destructive">
          {error}
        </p>
      ) : null}
      {editing && editable ? (
        document ? (
          <DocumentRowEditor
            id={memory.id}
            onCancel={() => setEditing(false)}
            onSaved={saved}
          />
        ) : (
          <MemoryEditForm
            memory={memory}
            onCancel={() => setEditing(false)}
            onSaved={saved}
          />
        )
      ) : (
        <>
          <MemoryDetails
            memory={memory}
            topics={topics}
            readAt={readAt}
            canUndoMerge={canEdit}
            showKey={document}
            onChanged={onChanged}
          />
          {canEdit ? (
            <MemoryActions
              canEditText={editable}
              canPlace={canArchive && !memory.unreadable}
              archived={archived}
              pending={pending}
              onEdit={() => {
                setError(undefined);
                setEditing(true);
              }}
              onPlace={() => void place()}
              onRemove={() => setConfirming(true)}
            />
          ) : null}
        </>
      )}
      {confirming ? (
        <DeleteConfirm
          {...DELETE_TEXT[document ? "document" : "memory"]}
          busy={pending === "remove"}
          onConfirm={() => void remove()}
          onClose={() => setConfirming(false)}
        />
      ) : null}
    </ExpandableRow>
  );
}

/** 펼친 줄 아래의 고치기, 보관이나 되살리기, 지우기 단추다. 고칠 수 있는 사람에게만 보인다. */
function MemoryActions({
  canEditText,
  canPlace,
  archived,
  pending,
  onEdit,
  onPlace,
  onRemove,
}: {
  canEditText: boolean;
  canPlace: boolean;
  archived: boolean;
  pending: "place" | "remove" | null;
  onEdit(): void;
  onPlace(): void;
  onRemove(): void;
}) {
  const busy = pending !== null;
  return (
    <div className="mt-3 flex flex-wrap gap-x-2 gap-y-3">
      {canEditText ? (
        <Button size="sm" variant="outline" disabled={busy} onClick={onEdit}>
          고치기
        </Button>
      ) : null}
      {canPlace ? (
        <Button
          size="sm"
          variant="outline"
          disabled={busy}
          loading={pending === "place"}
          onClick={onPlace}
        >
          {archived ? "되살리기" : "보관"}
        </Button>
      ) : null}
      <Button
        size="sm"
        variant="destructive"
        disabled={busy}
        onClick={onRemove}
      >
        지우기
      </Button>
    </div>
  );
}
