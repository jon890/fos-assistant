"use client";

import type {
  MemoryCollectionOption,
  MemoryDocument,
} from "@/lib/memory-document";
import { MEMORY_MANUAL_CREATE } from "@/lib/memory-features";
import { DocumentForm } from "./document-form";
import { DocumentItem } from "./document-item";

export function DocumentSection({
  documents,
  collections,
  readAt,
  openId,
  onToggle,
  onChanged,
}: {
  documents: readonly MemoryDocument[];
  collections: readonly MemoryCollectionOption[];
  readAt: string;
  openId: number | null;
  onToggle(id: number): void;
  onChanged(): Promise<void>;
}) {
  const names = new Map(
    collections.map((option) => [option.key, option.displayName]),
  );
  const knowledgeByKey = new Map(
    documents.flatMap((document) =>
      document.collection === "knowledge" && document.documentKey
        ? [[document.documentKey, document] as const]
        : [],
    ),
  );

  function rows(archived: boolean) {
    return documents
      .filter((document) => Boolean(document.archived) === archived)
      .map((document) => (
        <DocumentItem
          key={document.id}
          document={document}
          collectionName={names.get(document.collection) ?? document.collection}
          knowledgeByKey={knowledgeByKey}
          open={openId === document.id}
          readAt={readAt}
          onToggle={() => onToggle(document.id)}
          onChanged={onChanged}
        />
      ));
  }

  const active = rows(false);
  const archived = rows(true);
  return (
    <section className="mb-8" aria-labelledby="memory-documents-heading">
      <h2 id="memory-documents-heading" className="mb-1 text-lg font-semibold">
        문서
      </h2>
      <p className="mb-3 max-w-2xl text-sm leading-6 text-muted-foreground">
        길게 적어 두고 이름으로 찾는 글이에요. 눌러서 열면 내용을 보고 고치거나
        지울 수 있어요.
      </p>
      {MEMORY_MANUAL_CREATE ? (
        <DocumentForm collections={collections} onCreated={onChanged} />
      ) : null}
      {active.length > 0 ? (
        <ul className="grid gap-2" aria-label="문서 목록">
          {active}
        </ul>
      ) : (
        <p className="text-sm text-muted-foreground">아직 문서가 없어요.</p>
      )}
      {archived.length > 0 ? (
        <section className="mt-6" aria-labelledby="archived-documents-heading">
          <h3 id="archived-documents-heading" className="mb-2 font-semibold">
            보관한 문서
          </h3>
          <ul
            className="grid gap-2"
            aria-labelledby="archived-documents-heading"
          >
            {archived}
          </ul>
        </section>
      ) : null}
    </section>
  );
}
