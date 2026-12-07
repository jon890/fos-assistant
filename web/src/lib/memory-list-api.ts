import { memoryRequest, type MemoryApiResult } from "@/lib/memory-api";
import type { components } from "@/lib/contracts/generated/control-plane";

/** 한 목록 화면이 부르는 이력, 보관과 되살리기, 출처별 지우기 요청이다. 오류를 보이는 일은 화면이 맡는다. */

export type MemoryRevision = components["schemas"]["RevisionView"];
export type ForgetProvenanceKind =
  components["schemas"]["ForgetProvenanceKind"];
export type ForgetByProvenance =
  components["schemas"]["ForgetByProvenanceView"];

export function readRevisions(
  id: number,
): Promise<MemoryApiResult<readonly MemoryRevision[]>> {
  return memoryRequest(
    `/api/memories/${id}/revisions`,
    "이력을 읽지 못했어요.",
  );
}

/** 보관하거나 되살린다. 꺼내는 방식만 바뀌고 글은 그대로다. */
export function placeMemory(
  id: number,
  archived: boolean,
): Promise<MemoryApiResult<components["schemas"]["MemoryView"]>> {
  return memoryRequest(
    `/api/memories/${id}/${archived ? "archive" : "restore"}`,
    archived ? "보관하지 못했어요." : "되살리지 못했어요.",
    { method: "POST" },
  );
}

/** 출처별로 지운 뒤 아직 되돌릴 수 있는 줄이다. 화면을 다시 열어도 되돌리기 줄을 보이는 데 쓴다. */
export function readUndoableForgets(): Promise<
  MemoryApiResult<ForgetByProvenance>
> {
  return memoryRequest(
    "/api/memories/forget-by-provenance",
    "지운 기억을 읽지 못했어요.",
  );
}

export function forgetByProvenance(
  kind: ForgetProvenanceKind,
): Promise<MemoryApiResult<ForgetByProvenance>> {
  return memoryRequest(
    "/api/memories/forget-by-provenance",
    "지우지 못했어요. 잠시 뒤 다시 시도해 주세요.",
    { method: "POST", body: { kind } },
  );
}

export function undoForgetByProvenance(
  ids: readonly number[],
): Promise<MemoryApiResult<ForgetByProvenance>> {
  return memoryRequest(
    "/api/memories/forget-by-provenance/undo",
    "되돌리지 못했어요. 잠시 뒤 다시 시도해 주세요.",
    { method: "POST", body: { ids } },
  );
}
