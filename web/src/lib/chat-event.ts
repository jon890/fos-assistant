import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered } from "@/lib/contract-fields";
import type { NotificationView } from "@/lib/notification";
import type { DelegationLine } from "@/lib/delegation";
import type { ConnectorToolName } from "@/lib/tool-label";
import type { ActivityUse } from "@/lib/tool-kind";

/**
 * Control Plane 이 대화 스트림으로 보내는 사건이다.
 *
 * <p>`system` 은 대화에 알림 줄이 저장됐다는 사건이다. 글은 `text` 에, 저장된 메시지 번호는 `messageId` 에 온다.
 *
 * <p>`user` 는 대기 메시지를 합쳐 사용자 메시지로 저장했다는 사건이고 `system` 과 같은 칸을 쓴다. `pending` 은
 * 대기 줄이 바뀌었다는 사건이다. 바뀐 내용은 싣지 않으므로 받은 쪽이 대기 줄을 다시 읽는다.
 *
 * <p>`delegation` 은 대화의 turn 이 바로 맡긴 위임이 시작했거나 끝났다는 사건이다. 맡긴 줄이 `delegation` 에 온다.
 *
 * <p>`approval` 은 승인 줄이 생겼다는 사건이다. 요청 번호만 `detail` 에 오므로 받은 쪽이 승인 줄을 다시 읽는다.
 *
 * <p>`steer` 는 도는 실행에 끼워 넣은 사용자 글의 말풍선이 생겼거나 상태가 바뀌었다는 사건이다. 말풍선 번호는
 * `messageId`, 글은 `text`, 끼운 turn 의 루트 실행은 `executionId`, 상태와 자식 종류는 `steer` 에 온다
 * (ADR-20261116 / run-steer).
 *
 * <p>`image` 는 비서가 만든 그림을 대화 폴더에 저장했다는 사건이다. 결과물 폴더 안의 경로가 `detail` 에 온다. 사건의 순서는
 * 저장 순서와 다를 수 있어 받은 쪽이 묶이지 않은 그림 목록을 다시 읽는다(generated-image 설계의 PR7).
 */
export type ChatEvent = {
  type:
    | "started"
    | "delta"
    | "interim"
    | "tool"
    | "subagent"
    | "switched"
    | "reset"
    | "done"
    | "stopped"
    | "error"
    | "system"
    | "user"
    | "pending"
    | "approval"
    | "delegation"
    | "delegation_activity"
    | "task_progress"
    | "steer"
    | "image";
  text?: string | null;
  alreadyStreamed?: boolean | null;
  streamedPrefixLength?: number | null;
  interimId?: string | null;
  toolName?: string | null;
  /** 플러그인 도구의 `tool` 사건이 싣는 서비스 이름과 도구 제목이다 */
  connector?: ConnectorToolName | null;
  /** 실행 트리에서 옮긴 `agent_delegate` 도구 사건의 맡은 에이전트 이름이다. Control Plane 이 맡긴 실행에서 정한다 */
  delegatedAgentName?: string | null;
  /** 실행 트리에서 옮긴 도구 사건의 Hermes 도구 호출 id 다. 기억 줄을 「참고한 기억」 과 연결하는 데 쓴다. 흐르는 사건에는 없다 */
  toolCallId?: string | null;
  /** 실행 트리에서 옮긴 `tool_call` 사건이 실제로 부른 도구의 등록 이름이다. 흐르는 사건에는 없다 */
  calledToolName?: string | null;
  detail?: string | null;
  /** 도구 사건의 작업 과정 줄에 붙일 덧붙임이다. 서버가 역할과 상관없이 고르고 가린 값이라 명령 원문이 들어 있지 않다 */
  shownDetail?: string | null;
  /** `browser_turn_wait` 끝 사건의 기다리는 까닭이다. `browser_held` 면 붙잡은 대화의 링크를 붙인다 */
  detailKind?: string | null;
  /** `browser_held` 일 때 브라우저를 붙잡은 대화의 공개 번호다. 열 수 없는 대화면 비어 온다 */
  detailConversationId?: string | null;
  /** 진행 중 기다림의 열 수 있는 대화 제목. 같은 공개 번호와 함께만 온다. */
  detailConversationTitle?: string | null;
  conversationId?: string | null;
  messageId?: number | null;
  executionId?: number | null;
  /** `error` 사건의 오류 코드다. 도구 끝 사건이면 Control Plane 이 막아 실행하지 않은 호출일 때만 `blocked` 다 */
  code?: string | null;
  message?: string | null;
  /** 하루 정리로 지워 보내지 못한 첨부 번호다. `ATTACHMENT_GONE` 의 `error` 사건에만 있다 */
  goneAttachmentIds?: number[] | null;
  phase?: "started" | "completed" | null;
  durationMs?: number | null;
  failed?: boolean | null;
  subagentId?: string | null;
  goal?: string | null;
  model?: string | null;
  inputTokens?: number | null;
  outputTokens?: number | null;
  /** `delegation` 사건의 맡긴 줄이다. `delegation_activity`(맡긴 실행의 도구 사건 하나)는 맡은 에이전트의 이름표를 여기 넣고 `executionId` 가 맡은 실행이다 */
  delegation?: DelegationLine | null;
  /** 위임 결과 알림 줄의 `system` 사건이 싣는 그 줄이 전한 결과다 */
  deliveredResults?: DelegationLine[] | null;
  /** Hermes 내장 위임 결과 알림 줄의 `system` 사건이 싣는 결과 상태다 */
  nativeResult?: NativeResult | null;
  /** `steer` 사건의 말풍선 상태와 받은 순간 돈 자식의 종류다 */
  steer?: SteerInfo | null;
  /** 기본 대화의 알림 줄인 `system` 사건이 싣는 그 알림의 종류와 갈 곳이다. `RoomNoticeLink` 를 그대로 받는다 */
  notice?: Pick<NotificationView, "kind" | "targetType" | "targetId"> | null;
  /** 대기 글로 연 turn 의 `user` 사건이 싣는 글마다의 경계다(instant-bubble 설계) */
  parts?: SentPart[] | null;
  /** 로그인을 마치고 이어 가는 turn 의 `started` 사건이 담는 이어 간 답의 번호다(multi-task-card 설계 "비서의 먼저 로그인(PR4)") */
  continuesMessageId?: number | null;
  /** `started` 사건이 담는, 이 차례가 적용한 스킬 이름이다. 답이 도는 동안에도 말풍선에 스킬 표시를 그린다 */
  appliedSkillName?: string | null;
};

/** 대기 줄에서 합쳐 저장한 사용자 메시지의 글 하나의 경계다. `ChatDtos.MessageView.parts` 와 `user` 사건이 같은 꼴로 싣는다 */
export type SentPart = {
  /** 그 글의 대기 번호다. 대기 말풍선과 행 말풍선을 같은 글로 알아보는 열쇠다 */
  pendingId: number;
  /** 그 글의 UTF-16 길이다. 화면의 `string.length` 와 같다 */
  length: number;
  /** 서버가 그 글을 받은 시각이다 */
  sentAt: string;
  /** 그 글이 가리킨 메시지 번호다. 지난 선택 카드에 한 답이면 그 카드가 든 답이다(open-ask-cards 설계). 가리킨 메시지가 없으면 없다 */
  replyMessageId?: number | null;
  /** 서버가 질문 카드의 답으로 확인한 글이면 그 카드가 든 답의 번호다. 답장이 아닌 답에도 있다. 아니면 없다 */
  askMessageId?: number | null;
  /** 질문 카드의 답으로 보낸 글이다. 서버가 열린 카드의 답으로 확인하지 못했어도 있다 */
  cardAnswer?: boolean | null;
  /** [이어 하기] 로 보낸 글이면 그 브리핑 답의 항목이나 할 일 보드 대기 카드의 멈춘 일이다. 아니면 없다 */
  resume?: components["schemas"]["ResumeRef"];
  /** 답 중 글 판단을 거쳐 이 차례로 온 글의 한 줄이다. `CARRIED_OVER` 나 `STOPPED`, 아니면 없다(mid-turn-message 설계) */
  line?: "CARRIED_OVER" | "STOPPED" | null;
  /** 카드 단추가 만든 이어 가기 글이다. 말풍선을 그리지 않는다. 바로 보낸 글이면 `pendingId` 는 0 이다 */
  card?: boolean | null;
  /** 제안의 「시작하기」 나 승인 카드의 「다시 시도」 처럼 단추가 대신 넣은 글이다. 말풍선은 다른 글처럼 그린다 */
  button?: boolean | null;
};

/** Hermes 내장 위임 결과 알림 줄의 상태다(ADR-20261117 / native-delegation-wake) */
export type NativeResult = { status: "SUCCEEDED" | "FAILED" };

/** steer 말풍선의 상태다. `ChatDtos.MessageView.steer` 와 `steer` 사건이 같은 꼴로 싣는다 */
export type SteerInfo = {
  /** 앞으로 값이 더해질 수 있다(계약 `SteerView.state`). 모르는 값은 상태 글을 그리지 않는다 */
  state:
    | "DELIVERED"
    | "CARRIED_OVER"
    | "UNCONFIRMED"
    | "NOT_DELIVERED"
    | "RESENT"
    | "STOPPED"
    | "ALREADY_DONE";
  child: "SUBAGENT" | "DELEGATION" | null;
};

export type ActivitySummary = {
  toolCount: number;
  subagentCount: number;
  durationMs: number | null;
  /** 쓴 도구와 도우미를 처음 쓴 차례로 한 번씩 */
  uses: ActivityUse[];
};

type Schemas = components["schemas"];

/** 위 화면 타입이 계약의 대화 SSE 사건과 그 안의 값의 칸을 모두 받는지 타입 검사가 본다 */
export const CHAT_EVENT_CONTRACT_FIELDS: [
  ContractFieldsCovered<Schemas["ChatStreamEvent"], ChatEvent>,
  ContractFieldsCovered<Schemas["Part"], SentPart>,
  ContractFieldsCovered<Schemas["SteerView"], SteerInfo>,
  ContractFieldsCovered<Schemas["NativeResultView"], NativeResult>,
  ContractFieldsCovered<Schemas["ActivitySummary"], ActivitySummary>,
] = [{}, {}, {}, {}, {}];
