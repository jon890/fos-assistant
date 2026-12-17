"use client";

import { useState } from "react";
import { useSearchParams } from "next/navigation";
import { fetchMemories } from "@/lib/memory-api";
import type { MemoryCollectionOption } from "@/lib/memory-document";
import { MEMORY_MANUAL_CREATE } from "@/lib/memory-features";
import type { ForgetProvenanceKind } from "@/lib/memory-list-api";
import type { components } from "@/lib/contracts/generated/control-plane";
import { DocumentForm } from "./document-form";
import { matchesFilter, type MemoryFilter } from "./memory-filter";
import { MemoryForm } from "./memory-form";
import { setMemoryAreaAddress } from "./memory-area-address";
import { MemoryItem } from "./memory-item";
import { MemoryResults } from "./memory-results";
import { ProvenanceForget, type Forgotten } from "./provenance-forget";
import { topicLinks } from "./topic-links";
import { useMemoryFocus } from "./use-memory-focus";

export type Memory = components["schemas"]["MemoryView"];

/** 문서 줄이다. 사람이 쓴 문서, 가져온 문서, 개인 지식 문서처럼 Markdown 문서인 항목이 여기 든다. 고치기에 문서 편집기를 쓴다. */
function isDocument(memory: Memory): boolean {
  return memory.entryType === "DOCUMENT";
}

/** 바뀐 시각이 최근인 것부터 둔다. 시각이 없으면 나중에 만든 것부터 둔다. */
function byRecent(left: Memory, right: Memory): number {
  const a = left.updatedAt ?? left.createdAt ?? "";
  const b = right.updatedAt ?? right.createdAt ?? "";
  if (a !== b) return a < b ? 1 : -1;
  return right.id - left.id;
}

/** 출처별 지우기 단추를 보일 종류다. 주인의 줄에 그 표시가 하나라도 있어야 한다. */
function forgetKinds(own: readonly Memory[]): ForgetProvenanceKind[] {
  const kinds = new Set(
    own.flatMap((memory) => memory.provenance ?? []).map((mark) => mark.kind),
  );
  return (["EXTERNAL", "UNATTENDED"] as const).filter((kind) =>
    kinds.has(kind),
  );
}

/**
 * `/memory` 의 한 목록이다. 기억과 문서를 `GET /api/memories` 하나로 읽어 「알고 있는 것」 과 「보관한 것」 으로 나눠 그린다
 * (docs/features/memory/memory-capture-rules/design.md 의 「화면」).
 */
export function MemoryList({
  initialMemories,
  isAdmin,
  currentUserId,
  readAt,
  collections,
  initialForgotten = null,
}: {
  initialMemories: readonly Memory[];
  isAdmin: boolean;
  currentUserId?: number;
  /** 서버가 목록을 읽은 시각이다. 서버와 브라우저가 같은 상대 시각을 그리도록 지금 시각 대신 쓴다 */
  readAt: string;
  /** 문서 줄의 영역 이름을 찾는다. 읽지 못했으면 빈 목록이고 영역 key 를 그대로 보인다. */
  collections: readonly MemoryCollectionOption[];
  /** 아직 되돌릴 수 있는 출처별 지우기다. 읽지 못했으면 null 이다. */
  initialForgotten?: Forgotten | null;
}) {
  const [memories, setMemories] = useState(initialMemories);
  const [filter, setFilter] = useState<MemoryFilter>("ALL");
  const [query, setQuery] = useState("");
  const params = useSearchParams();
  const focus = params.get("memory");
  const focusMemoryId =
    focus && /^\d+$/.test(focus) ? Number(focus) : undefined;
  const area = params.get("area") ?? "";
  /** 펼친 줄이다. 한 번에 하나만 펼친다. */
  const [openId, setOpenId] = useState<number | null>(null);
  /** 화면을 처음 그릴 때 있던 줄들이다. 여기 없는 줄만 새 줄로 보고 등장 움직임을 준다 */
  const [initialIds] = useState(
    () => new Set(initialMemories.map((memory) => memory.id)),
  );
  const accepted = memories.filter((memory) => memory.status === "ACCEPTED");
  const focusedMemory = accepted.find((row) => row.id === focusMemoryId);
  const missingFocus = useMemoryFocus(focusMemoryId, Boolean(focusedMemory), {
    open(id) {
      setOpenId(id);
      setFilter("ALL");
      setQuery("");
    },
  });

  async function reload() {
    const response = await fetchMemories();
    if (response.ok) {
      setMemories((await response.json()) as readonly Memory[]);
    }
  }

  const ownTopic = (memory: Memory) =>
    memory.scope === "USER" && memory.ownerUserId === currentUserId;
  const names = new Map(
    collections.map((option) => [option.key, option.displayName]),
  );
  const topics = topicLinks(accepted.filter(ownTopic));
  const kinds = forgetKinds(accepted.filter(ownTopic));
  const shown = accepted
    .filter((memory) => matchesFilter(memory, filter))
    .sort(byRecent);
  const active = shown.filter((memory) => memory.state !== "ARCHIVED");
  const counts = new Map<string, number>();
  for (const { collection } of active) {
    if (collection) counts.set(collection, (counts.get(collection) ?? 0) + 1);
  }
  // 아직 모르는 영역이거나 종류 조건으로 비어도 지금 고른 영역은 보인다.
  for (const key of counts.keys()) {
    if (!names.has(key)) names.set(key, key);
  }
  if (area && !names.has(area)) names.set(area, area);
  const areaName = names.get(area) ?? "모든 영역";
  const areas = [
    { key: "", label: "모든 영역", count: active.length },
    ...Array.from(names, ([key, label]) => ({
      key,
      label,
      count: counts.get(key) ?? 0,
    })).filter(({ key, count }) => key === area || count > 0),
  ];
  const needle = query.trim().toLocaleLowerCase();
  const results = shown.filter(
    (memory) =>
      (!area || memory.collection === area) &&
      (!needle ||
        [memory.title, memory.summary, memory.content].some((text) =>
          text?.toLocaleLowerCase().includes(needle),
        )),
  );

  function selectArea(key: string) {
    if (key === area) return;
    setMemoryAreaAddress(key);
    setOpenId(null);
  }

  function changeFilter(next: MemoryFilter) {
    setFilter(next);
    setOpenId(null);
  }

  function changeQuery(next: string) {
    setQuery(next);
    setOpenId(null);
  }

  function toggle(id: number) {
    // 다른 줄을 직접 열면 같은 연결을 다시 눌러도 그 번호를 새로 따라간다.
    if (focus && id !== openId) {
      setMemoryAreaAddress(area, true);
    }
    setOpenId(openId === id ? null : id);
  }

  function row(memory: Memory) {
    const document = isDocument(memory);
    return (
      <MemoryItem
        key={memory.id}
        memory={memory}
        document={document}
        canEdit={
          memory.scope === "GROUP"
            ? isAdmin
            : memory.ownerUserId === currentUserId
        }
        canArchive={
          ownTopic(memory) &&
          memory.kind !== "DOCUMENT" &&
          memory.kind !== "GROUP"
        }
        collectionName={
          memory.collection
            ? (names.get(memory.collection) ?? memory.collection)
            : undefined
        }
        topics={topics}
        open={openId === memory.id}
        readAt={readAt}
        entering={!initialIds.has(memory.id)}
        onToggle={() => toggle(memory.id)}
        onChanged={reload}
      />
    );
  }

  return (
    <>
      {missingFocus ? (
        <p role="status" className="mb-3 text-sm text-muted-foreground">
          찾을 수 없는 문서
        </p>
      ) : null}
      {MEMORY_MANUAL_CREATE ? (
        <>
          <MemoryForm isAdmin={isAdmin} onCreated={reload} />
          <DocumentForm collections={collections} onCreated={reload} />
        </>
      ) : null}
      <ProvenanceForget
        kinds={kinds}
        initialForgotten={initialForgotten}
        onChanged={reload}
      />
      <MemoryResults
        picker={{ areas, selected: area, onSelect: selectArea }}
        areaName={areaName}
        query={query}
        onQueryChange={changeQuery}
        filter={filter}
        onFilterChange={changeFilter}
        activeRows={results
          .filter((memory) => memory.state !== "ARCHIVED")
          .map(row)}
        archivedRows={results
          .filter((memory) => memory.state === "ARCHIVED")
          .map(row)}
        openedMerge={
          params.get("merged") === "1" &&
          Boolean(focusedMemory?.merge) &&
          focusMemoryId === openId
        }
      />
    </>
  );
}
