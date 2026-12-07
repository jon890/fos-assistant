"use client";

import { useState } from "react";
import { fetchMemories } from "@/lib/memory-api";
import {
  fetchMaintenanceCandidates,
  type MaintenanceCandidate,
} from "@/lib/memory-maintenance-api";
import type { MemoryCollectionOption } from "@/lib/memory-document";
import { MEMORY_MANUAL_CREATE } from "@/lib/memory-features";
import type { ForgetProvenanceKind } from "@/lib/memory-list-api";
import type { components } from "@/lib/contracts/generated/control-plane";
import { DocumentForm } from "./document-form";
import {
  MEMORY_FILTERS,
  MemoryFilterBar,
  matchesFilter,
  type MemoryFilter,
} from "./memory-filter";
import { MemoryForm } from "./memory-form";
import { MemoryItem } from "./memory-item";
import { MemoryMaintenanceSection } from "./memory-maintenance-section";
import type { TopicLink } from "./memory-text";
import { ProvenanceForget, type Forgotten } from "./provenance-forget";
import { useMemoryFocus } from "./use-memory-focus";

export type Memory = components["schemas"]["MemoryView"];

/** 문서 줄이다. 주제 문서가 아닌 사람의 문서와 개인 지식 문서가 여기 든다. 고치기에 문서 편집기를 쓴다. */
function isDocument(memory: Memory): boolean {
  return memory.kind === "DOCUMENT" || memory.collection === "knowledge";
}

/** 바뀐 시각이 최근인 것부터 둔다. 시각이 없으면 나중에 만든 것부터 둔다. */
function byRecent(left: Memory, right: Memory): number {
  const a = left.updatedAt ?? left.createdAt ?? "";
  const b = right.updatedAt ?? right.createdAt ?? "";
  if (a !== b) return a < b ? 1 : -1;
  return right.id - left.id;
}

/**
 * 본문의 `[[key]]` 가 가리킬 수 있는 주제 문서다. 같은 주인의 것만 받고, 주제 문서가 아닌 사람의 문서는 뺀다.
 * 그 문서는 다른 영역에서 같은 key 를 쓸 수 있어 주제 문서의 링크를 덮어쓰면 엉뚱한 문서로 간다(서버 `MemoryTopics.personal` 과 같다).
 */
function topicLinks(own: readonly Memory[]): Map<string, TopicLink> {
  return new Map(
    own.flatMap((memory) =>
      memory.key && memory.kind !== "DOCUMENT"
        ? [[memory.key, { id: memory.id, title: memory.title }] as const]
        : [],
    ),
  );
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
  initialCandidates = [],
  focusMemoryId,
  isAdmin,
  currentUserId,
  readAt,
  collections,
  initialForgotten = null,
}: {
  initialMemories: readonly Memory[];
  /** 확인할 정비 후보다. 읽지 못했으면 빈 목록이다. */
  initialCandidates?: readonly MaintenanceCandidate[];
  /** 주소의 `memory` 값이다. 그 줄을 펼치고 스크롤한다. */
  focusMemoryId?: number;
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
  const [candidates, setCandidates] = useState(initialCandidates);
  const [filter, setFilter] = useState<MemoryFilter>("ALL");
  /** 펼친 줄이다. 한 번에 하나만 펼친다. */
  const [openId, setOpenId] = useState<number | null>(null);
  /** 화면을 처음 그릴 때 있던 줄들이다. 여기 없는 줄만 새 줄로 보고 등장 움직임을 준다 */
  const [initialIds] = useState(
    () => new Set(initialMemories.map((memory) => memory.id)),
  );
  const accepted = memories.filter((memory) => memory.status === "ACCEPTED");
  const missingFocus = useMemoryFocus(
    focusMemoryId,
    accepted.some((row) => row.id === focusMemoryId),
    { setOpenId, setFilter },
  );

  async function reload() {
    const [response, candidateResponse] = await Promise.all([
      fetchMemories(),
      fetchMaintenanceCandidates().catch(() => null),
    ]);
    if (candidateResponse?.ok)
      setCandidates(
        (await candidateResponse.json()) as readonly MaintenanceCandidate[],
      );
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
  const archived = shown.filter((memory) => memory.state === "ARCHIVED");
  const current = MEMORY_FILTERS.find((option) => option.key === filter)!;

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
          document
            ? (names.get(memory.collection ?? "") ?? memory.collection)
            : undefined
        }
        topics={topics}
        open={openId === memory.id}
        readAt={readAt}
        entering={!initialIds.has(memory.id)}
        onToggle={() =>
          setOpenId((current) => (current === memory.id ? null : memory.id))
        }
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
      <MemoryMaintenanceSection
        candidates={candidates}
        onReviewed={(id) =>
          setCandidates((rows) => rows.filter((row) => row.id !== id))
        }
      />
      <ProvenanceForget
        kinds={kinds}
        initialForgotten={initialForgotten}
        onChanged={reload}
      />
      <section aria-labelledby="memory-accepted-heading">
        <h2 id="memory-accepted-heading" className="mb-3 text-lg font-semibold">
          알고 있는 것
        </h2>
        <MemoryFilterBar value={filter} onChange={setFilter} />
        {active.length > 0 ? (
          <ul className="grid gap-2" aria-label="기억 목록">
            {active.map(row)}
          </ul>
        ) : (
          <p className="text-sm text-muted-foreground">{current.empty}</p>
        )}
      </section>
      {archived.length > 0 ? (
        <section className="mt-8" aria-labelledby="memory-archived-heading">
          <h2
            id="memory-archived-heading"
            className="mb-1 text-lg font-semibold"
          >
            보관한 것
          </h2>
          <p className="mb-3 max-w-2xl text-sm leading-6 text-muted-foreground">
            답을 만들 때 넣지 않아요. 되살리면 다시 넣어요.
          </p>
          <ul className="grid gap-2" aria-label="보관한 목록">
            {archived.map(row)}
          </ul>
        </section>
      ) : null}
    </>
  );
}
