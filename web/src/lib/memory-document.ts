import { memoryRequest, type MemoryApiResult } from "@/lib/memory-api";
import type { ProvenanceMark } from "@/lib/memory-provenance";

export type DocumentResult<T> = MemoryApiResult<T>;

/** 목록의 문서다. 본문은 싣지 않는다. 본문은 사용자가 문서를 열 때 따로 받는다. */
export type MemoryDocument = {
  id: number;
  collection: string;
  documentKey: string | null;
  title: string;
  revision: number;
  updatedAt: string;
  archived: boolean;
  /** 어디서 알았는지의 표시다. 목록에서만 대화 링크가 풀린다. */
  provenance?: ProvenanceMark[];
};

/** 문서 하나다. 열었을 때만 받으므로 본문은 화면의 상태에서만 산다. */
export type MemoryDocumentDetail = MemoryDocument & { content: string };

export type MemoryCollectionOption = { key: string; displayName: string };

export type NewMemoryDocument = {
  collection: string;
  documentKey: string;
  title: string;
  content: string;
};

export type DocumentChange = {
  content: string;
  /** 화면이 읽은 판 번호다. 그사이 판이 올랐으면 거절된다. */
  expectedRevision: number;
};

export function listDocuments(): Promise<DocumentResult<MemoryDocument[]>> {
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
