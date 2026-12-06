"use client";

import { useState } from "react";
import { fetchMemories } from "@/lib/memory-api";
import {
  fetchMaintenanceCandidates,
  type MaintenanceCandidate,
} from "@/lib/memory-maintenance-api";
import {
  listDocuments,
  type MemoryCollectionOption,
  type MemoryDocument,
} from "@/lib/memory-document";
import { DocumentSection } from "./document-section";
import { MEMORY_MANUAL_CREATE } from "@/lib/memory-features";
import type { ProvenanceMark } from "@/lib/memory-provenance";
import type { MemorySourceFields } from "@/lib/memory-source";
import {
  MEMORY_FILTERS,
  MemoryFilterBar,
  matchesFilter,
  type MemoryFilter,
} from "./memory-filter";
import { MemoryForm } from "./memory-form";
import { MemoryItem } from "./memory-item";
import { MemoryMaintenanceSection } from "./memory-maintenance-section";
import { MemoryReviewSection } from "./memory-review-section";
import { MemoryTabs, type MemoryTab } from "./memory-tabs";
import { useMemoryFocus } from "./use-memory-focus";

export type Memory = MemorySourceFields & {
  id: number;
  scope: "USER" | "GROUP";
  ownerUserId: number | null;
  title: string;
  /** 풀지 못한 기억은 빈 글이다. */
  content: string;
  alwaysInject: boolean;
  /** 정비가 자동으로 보관해도 된다고 허락한 기억이다. 서버가 보내지 않으면 허락하지 않은 것으로 본다. */
  archivable?: boolean;
  documentProposal?: "NEW" | "UPDATE" | "ARCHIVE" | null;
  proposedDocumentTargetId?: number | null;
  status: "PROPOSED" | "ACCEPTED" | "REJECTED";
  /** 서버가 이 줄을 풀지 못했다. 제목은 「읽지 못함」, 본문은 빈 글이다 */
  unreadable?: boolean;
  omittedFromContext?: boolean;
  /** 어디서 알았는지의 표시다. 서버가 보내지 않으면 표시가 없는 것으로 본다. */
  provenance?: ProvenanceMark[];
  createdAt?: string;
  updatedAt?: string;
  /** 한 목록의 종류다. 서버가 보내지 않으면 기억으로 본다. */
  kind?: "TOPIC" | "GROUP" | "DOCUMENT" | "ALWAYS";
  collection?: string;
};

/**
 * 문서 탭이 그리는 받아들인 문서다. 서버의 기억 목록이 한 목록으로 바뀌어 문서도 함께 오지만, 한 목록 화면 전까지는 기억 탭에서 빼 겹치지 않게 한다
 * (docs/features/memory/memory-capture-rules/design.md 의 「목록, 이력, 보관 API」).
 */
function shownInDocumentsTab(memory: Memory): boolean {
  return memory.kind === "DOCUMENT" || memory.collection === "knowledge";
}

/** 바뀐 시각이 최근인 것부터 둔다. 시각이 없으면 나중에 만든 것부터 둔다. */
function byRecent(left: Memory, right: Memory): number {
  const a = left.updatedAt ?? left.createdAt ?? "";
  const b = right.updatedAt ?? right.createdAt ?? "";
  if (a !== b) return a < b ? 1 : -1;
  return right.id - left.id;
}

export function MemoryList({
  initialMemories,
  initialCandidates = [],
  focusMemoryId,
  isAdmin,
  currentUserId,
  readAt,
  initialDocuments,
  collections,
}: {
  initialMemories: Memory[];
  /** 확인할 정비 후보다. 읽지 못했으면 빈 목록이다. */
  initialCandidates?: MaintenanceCandidate[];
  /** 주소의 `memory` 값이다. 그 줄을 펼치고 스크롤한다. */
  focusMemoryId?: number;
  isAdmin: boolean;
  currentUserId?: number;
  /** 서버가 목록을 읽은 시각이다. 서버와 브라우저가 같은 상대 시각을 그리도록 지금 시각 대신 쓴다 */
  readAt: string;
  /** 문서 목록을 읽지 못했으면 문서 탭을 보이지 않는다. */
  initialDocuments?: MemoryDocument[];
  collections: MemoryCollectionOption[];
}) {
  const [documents, setDocuments] = useState(initialDocuments);
  const [openDocumentId, setOpenDocumentId] = useState<number | null>(null);
  const [memories, setMemories] = useState(initialMemories);
  const [candidates, setCandidates] = useState(initialCandidates);
  const [tab, setTab] = useState<MemoryTab>("memory");
  const [filter, setFilter] = useState<MemoryFilter>("ALL");
  /** 펼친 줄이다. 한 번에 하나만 펼친다. */
  const [openId, setOpenId] = useState<number | null>(null);
  /** 화면을 처음 그릴 때 있던 기억들이다. 여기 없는 줄만 새 줄로 보고 등장 움직임을 준다 */
  const [initialIds] = useState(
    () => new Set(initialMemories.map((memory) => memory.id)),
  );
  const focusTab = documents?.some((row) => row.id === focusMemoryId)
    ? "document"
    : memories.some(
          (row) => row.id === focusMemoryId && row.status !== "REJECTED",
        )
      ? "memory"
      : undefined;
  const missingFocus = useMemoryFocus(focusMemoryId, focusTab, {
    setOpenId,
    setOpenDocumentId,
    setTab,
    setFilter,
  });

  async function reloadDocuments() {
    const result = await listDocuments();
    if (result.ok) setDocuments(result.data);
  }
  async function reload() {
    const [response, candidateResponse] = await Promise.all([
      fetchMemories(),
      fetchMaintenanceCandidates().catch(() => null),
    ]);
    if (candidateResponse?.ok)
      setCandidates((await candidateResponse.json()) as MaintenanceCandidate[]);
    if (response.ok) {
      const next = (await response.json()) as Memory[];
      setMemories(next);
      window.dispatchEvent(
        new CustomEvent("memory-proposal-count", {
          detail: next.filter((memory) => memory.status === "PROPOSED").length,
        }),
      );
    }
  }
  async function reloadAfterProposal() {
    await Promise.all([reload(), reloadDocuments()]);
  }

  function toggle(id: number) {
    setOpenId((current) => (current === id ? null : id));
  }
  const proposals = memories
    .filter((memory) => memory.status === "PROPOSED")
    .sort(byRecent);
  const accepted = memories
    .filter((memory) => memory.status === "ACCEPTED" && !shownInDocumentsTab(memory))
    .filter((memory) => matchesFilter(memory, filter))
    .sort(byRecent);
  const current = MEMORY_FILTERS.find((option) => option.key === filter)!;

  const memoryPanel = (
    <>
      {MEMORY_MANUAL_CREATE ? (
        <MemoryForm isAdmin={isAdmin} onCreated={reload} />
      ) : null}
      <MemoryReviewSection
        proposals={proposals}
        openId={openId}
        readAt={readAt}
        onToggle={toggle}
        documents={documents ?? []}
        onChanged={reloadAfterProposal}
      />
      <MemoryMaintenanceSection
        candidates={candidates}
        onReviewed={(id) =>
          setCandidates((rows) => rows.filter((row) => row.id !== id))
        }
      />
      <section aria-labelledby="memory-accepted-heading">
        <h2 id="memory-accepted-heading" className="mb-3 text-lg font-semibold">
          알고 있는 것
        </h2>
        <MemoryFilterBar value={filter} onChange={setFilter} />
        {accepted.length > 0 ? (
          <ul className="grid gap-2" aria-label="기억 목록">
            {accepted.map((memory) => (
              <MemoryItem
                key={memory.id}
                memory={memory}
                canEdit={
                  memory.scope === "GROUP"
                    ? isAdmin
                    : memory.ownerUserId === currentUserId
                }
                open={openId === memory.id}
                readAt={readAt}
                entering={!initialIds.has(memory.id)}
                onToggle={() => toggle(memory.id)}
                onChanged={reload}
              />
            ))}
          </ul>
        ) : (
          <p className="text-sm text-muted-foreground">{current.empty}</p>
        )}
      </section>
    </>
  );

  return (
    <>
      {missingFocus ? (
        <p role="status" className="mb-3 text-sm text-muted-foreground">
          찾을 수 없는 문서
        </p>
      ) : null}
      {documents ? <MemoryTabs value={tab} onChange={setTab} /> : null}
      {/* 탭을 바꿔도 펼친 줄과 고치던 글이 남도록 두 판을 모두 그리고 하나만 숨긴다. */}
      <div
        id="memory-panel-memory"
        role={documents ? "tabpanel" : undefined}
        aria-labelledby={documents ? "memory-tab-memory" : undefined}
        hidden={tab !== "memory"}
      >
        {memoryPanel}
      </div>
      {documents ? (
        <div
          id="memory-panel-document"
          role="tabpanel"
          aria-labelledby="memory-tab-document"
          hidden={tab !== "document"}
        >
          <DocumentSection
            documents={documents}
            collections={collections}
            readAt={readAt}
            openId={openDocumentId}
            onToggle={(id) =>
              setOpenDocumentId((current) => (current === id ? null : id))
            }
            onChanged={reloadDocuments}
          />
        </div>
      ) : null}
    </>
  );
}
