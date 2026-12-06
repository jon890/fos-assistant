import { memoryRequest, type MemoryApiResult } from "@/lib/memory-api";
import type { components } from "@/lib/contracts/generated/control-plane";

export type DocumentResult<T> = MemoryApiResult<T>;

/** 목록의 문서다. 본문은 사용자가 문서를 열 때 따로 받는다. */
export type MemoryDocument = components["schemas"]["DocumentSummaryView"];
export type MemoryDocumentDetail = components["schemas"]["DocumentView"];
export type MemoryCollectionOption = components["schemas"]["CollectionView"];
export type NewMemoryDocument = components["schemas"]["CreateDocumentRequest"];
export type DocumentChange = components["schemas"]["UpdateDocumentRequest"];

export function listDocuments(): Promise<
  DocumentResult<readonly MemoryDocument[]>
> {
  return memoryRequest("/api/memory-documents", "문서 목록을 읽지 못했어요.");
}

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

/** 문서도 `Memory` 의 한 줄이라 지우는 길은 기억과 같다. */
export function deleteDocument(id: number): Promise<DocumentResult<null>> {
  return memoryRequest(`/api/memories/${id}`, "문서를 지우지 못했어요.", {
    method: "DELETE",
  });
}

export function placeDocument(
  id: number,
  expectedRevision: number,
  archived: boolean,
): Promise<DocumentResult<MemoryDocument>> {
  return memoryRequest(
    `/api/memory-documents/${id}/${archived ? "archive" : "restore"}`,
    "문서의 보관 상태를 바꾸지 못했어요.",
    { method: "POST", body: { expectedRevision } },
  );
}
