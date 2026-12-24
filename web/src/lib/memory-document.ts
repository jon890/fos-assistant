import { memoryRequest, type MemoryApiResult } from "@/lib/memory-api";
import type { components } from "@/lib/contracts/generated/control-plane";

export type DocumentResult<T> = MemoryApiResult<T>;

/** 목록의 문서다. 본문은 사용자가 문서를 열 때 따로 받는다. */
export type MemoryDocument = components["schemas"]["DocumentSummaryView"];
export type MemoryDocumentDetail = components["schemas"]["DocumentView"];
export type MemoryCollectionOption = components["schemas"]["CollectionView"];
export type NewMemoryDocument = components["schemas"]["CreateDocumentRequest"];
export type DocumentChange = components["schemas"]["UpdateDocumentRequest"];

export function openDocument(
  id: number,
): Promise<DocumentResult<MemoryDocumentDetail>> {
  return memoryRequest(`/api/memory-documents/${id}`, "문서를 열지 못했어요.");
}

export function createDocument(
  body: NewMemoryDocument,
): Promise<DocumentResult<MemoryDocumentDetail>> {
  return memoryRequest("/api/memory-documents", "문서를 저장하지 못했어요.", {
    method: "POST",
    body,
  });
}

export function updateDocument(
  id: number,
  body: DocumentChange,
): Promise<DocumentResult<MemoryDocumentDetail>> {
  return memoryRequest(
    `/api/memory-documents/${id}`,
    "문서를 고치지 못했어요.",
    {
      method: "PUT",
      body,
    },
  );
}
