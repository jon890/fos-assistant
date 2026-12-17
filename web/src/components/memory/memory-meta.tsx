import { Badge } from "@/components/ui/badge";
import { memorySourceLabel } from "@/lib/memory-source";
import type { Memory } from "./memory-list";
import { ProvenanceBadges } from "./memory-provenance";

/** 펼치기 전에 알아야 하는 합치기, 출처와 답에 넣지 않는 상태다. */
export function MemoryMeta({ memory }: { memory: Memory }) {
  return (
    <>
      {memory.merge ? <Badge variant="outline">합친 문서</Badge> : null}
      <ProvenanceBadges marks={memory.provenance} />
      {memory.omittedFromContext ? (
        <Badge variant="destructive" data-testid="memory-omitted">
          길어서 답에 포함되지 않음
        </Badge>
      ) : null}
    </>
  );
}

export function MemorySource({ memory }: { memory: Memory }) {
  return (
    <>
      <Badge variant="outline">
        {memory.scope === "GROUP" ? "그룹" : "나에 대해"}
      </Badge>
      <span data-testid="memory-source">{memorySourceLabel(memory)}</span>
    </>
  );
}
