import {
  MEMORY_REVISION_CONFLICT,
  memoryRequest,
  type MemoryApiResult,
} from "@/lib/memory-api";
import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered } from "@/lib/contract-fields";

/**
 * 에이전트가 대화에서 남긴 기억 기록 한 줄이다. `ChatDtos.MemoryCaptureView` 를 그대로 받는다.
 *
 * <p>`status` 는 항목의 지금 승인 상태다. 제안(`PROPOSED`)을 받아들이면 `kind` 는 그대로 두고 `ACCEPTED` 가 된다.
 * 대화에서 지운 기록(`FORGOTTEN`, `FORGOTTEN_PART`)은 본문이 없고, 통째 지운 항목이나 확정되어 없는 항목은 `status` 가 `FORGOTTEN` 이다.
 */
export type MemoryCapture = {
  id: number;
  memoryId: number;
  executionId: number;
  /** 카드를 붙일 답의 실행 번호다. 맡긴 일의 기록이면 결과를 받은 답의 실행이다 */
  answerExecutionId: number;
  kind:
    | "CREATED"
    | "UPDATED"
    | "PROPOSED"
    | "ARCHIVED"
    | "FORGOTTEN"
    | "FORGOTTEN_PART";
  status: "ACCEPTED" | "PROPOSED" | "REJECTED" | "FORGOTTEN";
  title: string;
  /** 지금 본문이다. 고친 기록은 비어 있고, 앞뒤 본문은 `readMemoryChanges` 가 누를 때 읽는다. */
  content: string;
  alwaysInject: boolean;
  /** 기억의 지금 버전 번호다. 고칠 때 돌려보낸다. 지우기가 확정되어 기억이 없으면 null 이다. */
  revision: number | null;
  /** 이 기록을 남긴 대화가 그 전에 바깥 글을 읽었다. 제안 카드가 그 사실을 보인다. */
  externalRead?: boolean;
  createdAt: string;
  /** 합치기에서 대신한(제안이면 받아들일 때 대신할) 옛 기억 가운데 지금 볼 수 있는 것의 제목이다. 합치기가 아니면 비어 있다. */
  replacedTitles?: string[];
  /** 개인 지식 문서의 기록이다. 문서는 `/memory` 의 문서 편집이 고치므로 카드에 고치기를 두지 않는다. */
  document?: boolean;
  taskKnowledge?: boolean;
  documentKey?: string | null;
  /** 그 항목이 보관(제안이면 보관 제안)이다. */
  archive?: boolean;
  /** 지금 되돌릴 수 있다. 지우기 기록은 같은 대화의 다음 메시지 전이고 24시간 안일 때만 참이다. */
  undoable?: boolean;
  /** 비서가 고치며 쓴 바뀐 점 한 줄이다. 고친 기록만 갖고, 없으면 null 이다. */
  changeNote?: string | null;
};

const READ_FAILED = "기억 기록을 읽지 못했어요.";
const ACT_FAILED = "처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.";
const UNDO_CONFLICT =
  "그 뒤에 바뀌어 되돌릴 수 없어요. 기억 화면에서 고쳐 주세요.";
/** 지우기를 되돌리지 못했을 때의 안내다. 다음 메시지를 보냈거나 24시간이 지나 지우기가 확정됐다. */
export const FORGET_UNDO_CONFLICT =
  "이제는 되돌릴 수 없어요. 다음 메시지를 보냈거나 하루가 지났거나 그 뒤에 바뀌었어요.";

export const readMemoryCaptures = (conversationId: string) =>
  memoryRequest<MemoryCapture[]>(
    `/api/chat/conversations/${conversationId}/memory-captures`,
    READ_FAILED,
  );

export type MemoryChanges = components["schemas"]["MemoryCaptureChangesView"];

/** 고친 기록의 고치기 전과 뒤 본문을 읽는다. */
export const readMemoryChanges = (id: number) =>
  memoryRequest<MemoryChanges>(
    `/api/memory-captures/${id}/changes`,
    "바뀐 곳을 읽지 못했어요.",
  );

/** 되돌린다. 되돌릴 수 없으면 `conflictMessage` 를 안내로 준다. 기본은 그 뒤에 바뀐 항목의 안내다. */
export async function undoMemoryCapture(
  id: number,
  conflictMessage: string = UNDO_CONFLICT,
): Promise<MemoryApiResult<null>> {
  const result = await memoryRequest<null>(
    `/api/memory-captures/${id}/undo`,
    ACT_FAILED,
    { method: "POST" },
  );
  return !result.ok && result.code === MEMORY_REVISION_CONFLICT
    ? { ...result, message: conflictMessage }
    : result;
}

/** 위 화면 타입이 계약의 기억 기록 칸을 모두 받는지 타입 검사가 본다 */
export const MEMORY_CAPTURE_CONTRACT_FIELDS: ContractFieldsCovered<
  components["schemas"]["MemoryCaptureView"],
  MemoryCapture
> = {};
