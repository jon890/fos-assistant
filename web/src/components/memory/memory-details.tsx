import { Badge } from "@/components/ui/badge";
import { formatFullTime } from "@/lib/format";
import { MemoryHistory } from "./memory-history";
import type { Memory } from "./memory-list";
import { MemoryMerge } from "./memory-merge";
import { ProvenanceList } from "./memory-provenance";
import { KnowledgeMarkdown } from "./knowledge-markdown";
import { MemoryText, type TopicLink } from "./memory-text";

/** 펼친 줄의 내용이다. 요약과 본문, 꺼내는 방식, 합치기 줄, 출처 표시, 이력을 보인다. */
export function MemoryDetails({
  memory,
  topics,
  readAt,
  canUndoMerge,
  showKey,
  onChanged,
}: {
  memory: Memory;
  topics: ReadonlyMap<string, TopicLink>;
  readAt: string;
  canUndoMerge: boolean;
  /** 문서 줄이면 다른 문서가 [[key]] 로 가리킬 때 쓰는 key 를 보인다. */
  showKey: boolean;
  onChanged(): Promise<void>;
}) {
  const archived = memory.state === "ARCHIVED";
  return (
    <>
      {showKey && memory.key ? (
        <p className="mb-2 break-all text-xs text-muted-foreground">
          {memory.key}
        </p>
      ) : null}
      {memory.unreadable ? (
        <p className="text-sm text-muted-foreground">
          이 기억은 지금 읽지 못해요.
        </p>
      ) : (
        <>
          {/* 짧은 본문은 요약과 같아 겹쳐 보이지 않게 한다. */}
          {memory.summary && memory.summary !== memory.content ? (
            <p
              className="mb-2 break-words text-sm text-muted-foreground"
              data-testid="memory-summary"
            >
              {memory.summary}
            </p>
          ) : null}
          {memory.collection === "knowledge" ? (
            <KnowledgeMarkdown content={memory.content} topics={topics} />
          ) : (
            <MemoryText content={memory.content} topics={topics} />
          )}
        </>
      )}
      <div className="mt-3 flex flex-wrap items-center gap-2">
        {archived ? (
          <Badge variant="outline">보관해서 답에 넣지 않음</Badge>
        ) : (
          <Badge variant="outline">
            {memory.alwaysInject
              ? "답을 만들 때 항상 함께 넣음"
              : "필요할 때 제목만 넣음"}
          </Badge>
        )}
        {memory.createdAt ? (
          <span
            className="text-xs text-muted-foreground"
            data-testid="memory-created-at"
          >
            {formatFullTime(memory.createdAt)}에 처음 저장
          </span>
        ) : null}
        {memory.updatedAt && memory.updatedAt !== memory.createdAt ? (
          <span
            className="text-xs text-muted-foreground"
            data-testid="memory-updated-at"
          >
            {formatFullTime(memory.updatedAt)}에 바뀜
          </span>
        ) : null}
      </div>
      {memory.merge ? (
        <MemoryMerge
          merge={memory.merge}
          canUndo={canUndoMerge}
          onUndone={onChanged}
        />
      ) : null}
      <ProvenanceList marks={memory.provenance} readAt={readAt} />
      <MemoryHistory memoryId={memory.id} />
    </>
  );
}
