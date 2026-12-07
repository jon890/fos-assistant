import { Badge } from "@/components/ui/badge";
import { formatRelative } from "@/lib/format";
import { memorySourceLabel } from "@/lib/memory-source";
import type { Memory } from "./memory-list";
import { ProvenanceBadges } from "./memory-provenance";

/** 기억 한 줄의 제목 아래 짧은 표시다. 범위, 문서의 영역, 합친 문서, 남긴 쪽, 바뀐 시각, 출처 표시와 주의할 상태를 보인다. */
export function MemoryMeta({
  memory,
  readAt,
  collectionName,
}: {
  memory: Memory;
  readAt: string;
  /** 문서 줄이면 영역 이름이다. */
  collectionName?: string;
}) {
  const changedAt = memory.updatedAt ?? memory.createdAt;
  return (
    <>
      <Badge variant="outline">
        {memory.scope === "GROUP" ? "그룹" : "나에 대해"}
      </Badge>
      {collectionName ? (
        <Badge variant="outline">{collectionName}</Badge>
      ) : null}
      {memory.merge ? <Badge variant="outline">합친 문서</Badge> : null}
      <span data-testid="memory-source">{memorySourceLabel(memory)}</span>
      {changedAt ? (
        <span>
          <span aria-hidden>· </span>
          {formatRelative(changedAt, new Date(readAt))}
        </span>
      ) : null}
      <ProvenanceBadges marks={memory.provenance} />
      {memory.archivable ? (
        <Badge variant="outline" data-testid="memory-archivable">
          자동 보관 허락
        </Badge>
      ) : null}
      {memory.omittedFromContext ? (
        <Badge variant="destructive" data-testid="memory-omitted">
          길어서 답에 포함되지 않음
        </Badge>
      ) : null}
    </>
  );
}
