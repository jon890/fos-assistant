import type { LiveAvatar } from "./waiting-indicator";
import type { ReactNode } from "react";
import type { Turn } from "./message-bubble";
import type { DelegationLine } from "@/lib/delegation";
import type { ActivityState } from "./activity/activity-state";
import type { OutgoingMessage } from "./composer-attachment-utils";
import type { MemoryCapture } from "@/lib/memory-capture-api";
import type { MemoryUse } from "@/lib/memory-use-api";
import type { ReplyTarget } from "@/lib/reply";
import type { MessagePaging } from "./use-message-pages";
import type { QueuedBubblesProps } from "./queued-bubble";

/** 메시지 목록(`MessageList`)이 받는 값이다. */
export type Props = {
  turns: Turn[];
  outgoing?: OutgoingMessage | null;
  loading: boolean;
  sending: boolean;
  /** 서버가 답을 열었고 아직 `started` 를 받지 않은 질문의 메시지 번호다. 답이 없는 질문으로 그리지 않는다 */
  openedQuestionId?: number | null;
  activity: ActivityState | null;
  conversationId: string | null;
  /** 흐름이 오래 걸린다고 한 번 알렸는지 */
  liveExpanded: boolean;
  onLiveExpandedChange(value: boolean): void;
  expandedOnDone: { executionId: number; expanded: boolean } | null;
  turnError: string | null;
  onOpenSaved(executionId: number): void;
  onOpenLive(): void;
  /** 답을 받지 못한 마지막 질문을 다시 돌린다(「다시 시도」) */
  onRetry?(): void;
  selectedVersions: Record<number, number>;
  onVersionChange(slotId: number, index: number): void;
  /**
   * 선택 카드에 답한다. 고른 답을 글로 만들어 다음 메시지로 보낸다. `replyTo` 는 지난 카드면 그 카드가 든 답의 번호, 마지막 카드면 null 이다
   * (open-ask-cards 설계). 없으면 카드는 읽기만 된다
   */
  onAnswer?(
    text: string,
    replyTo: number | null,
    askMessageId: number | null,
  ): void;
  /** 답 아래 결과물 줄을 누르면 옆 패널에 그 파일을 연다 */
  onOpenArtifact(messageId: Turn["id"], path: string, name: string): void;
  /** 기본 비서와의 대화에서 기본 비서에게 지은 이름이다. 기다림 글이 쓴다(agent-avatar spec DECISION21). 없으면 "비서" 다 */
  assistantName?: string | null;
  /** 도는 답에서 비서가 하는 일과 답 자리가 보이는지 받을 곳이다. 기본 비서 대화만 주고, 주면 답 자리에 비서 캐릭터를 둔다(agent-avatar 스펙 REQ4, REQ5) */
  liveAvatar?: LiveAvatar;
  /** 실패하거나 중지한 결과 전달을 다시 전달한다 */
  onRetryDelivery?(deliveryId: number): void;
  /** 다시 전달을 보내는 중이다. 알림 줄의 단추를 막는다 */
  deliveryRetrying?: boolean;
  /** 이 대화에서 에이전트가 남긴 기억 기록이다. 각 답 아래에 그 답의 실행 것만 보인다 */
  memoryCaptures?: MemoryCapture[];
  /** 기억 기록을 처리했다. 되돌리거나 거절한 줄의 번호를 주면 그 줄을 먼저 뺀다 */
  onMemoryCapturesChanged?(removedId?: number): void;
  /** 이 대화의 답마다 그 실행이 본문을 받은 기억이다. 각 답 아래에 그 답의 실행 것만 접어 보인다 */
  memoryUses?: MemoryUse[];
  /** `delegation` 사건으로 받은 맡긴 줄이다. 이력의 줄과 합쳐 그 실행의 답 아래에 그린다 */
  liveDelegations?: DelegationLine[];
  /** 답이 끝나기 전에 받은 그림 경로다. 흐르는 답이나 기다림 줄에 그린다 */
  liveImages?: string[];
  /** 지금 도는 turn 의 실행 번호다. 아직 저장되지 않은 답과 기다림 줄이 이 번호의 맡긴 줄을 그린다 */
  liveExecutionId?: number | null;
  /** 기본 대화다. 기본 비서가 쓴 답의 이름표와 이름을 그리지 않는다(chat-service-connection spec REQ13) */
  room?: boolean;
  /** 메시지나 그림을 집어 입력창 위에 둔다(스펙 chat-reference REQ1) */
  onReply?(target: ReplyTarget): void;
  /** 답에 붙지 않은 로그인 카드와 승인 카드다. 대화 맨 아래에 그린다 */
  looseCards?: ReactNode[];
  /** 그 실행의 답 아래에 맡긴 일 카드를 그린다 */
  renderLogins?(executionId: number | null | undefined): ReactNode;
  renderTasks?(executionId: number | null | undefined): ReactNode;
  /** 답이 아닌 메시지 아래에 `/` 스킬로 맡긴 일 카드를 그린다. 그 메시지가 질문인 카드만 그린다 */
  renderQuestionTasks?(messageId: number | string): ReactNode;
  /** 그 메시지 아래로 옮겨 그릴 일 카드다. 사람 차례가 되어 맨 아래로 옮긴 카드다(work-in-view spec REQ1) */
  renderMovedTasks?(messageId: number | string): ReactNode;
  /** 옮긴 일 카드의 자리 신호다. 바뀌면 읽던 위치를 다시 맞춘다 */
  movedVersion?: string;
  /** 맡긴 일 목록이 바뀌면 바뀌는 값이다. 맨 아래 따라가기가 카드의 높이도 본다. 「새 메시지」 는 켜지 않는다 */
  tasksVersion?: string;
  /** 승인, 넘기기, 할 일 같은 다른 카드가 바뀌면 바뀌는 값이다. 맨 아래 따라가기와 「새 메시지」 가 본다 */
  cardsVersion?: string;
  /** 맡긴 일 응답에 함께 온 확인할 것의 열쇠를 쉼표로 이은 값이다(`waitingKeys`). 앞에 없던 열쇠가 생기면 「새 메시지」 를 켠다 */
  waitingVersion?: string;
  /** 나눠 받은 범위와 이어 받기, 받지 않은 줄 열기다(chat-paging 설계) */
  paging: MessagePaging;
  /** 그린 뒤 스크롤해 강조할 메시지 번호다 */
  jumpTarget: number | null;
  /**
   * 답이 도는 중 보낸 글의 대기 말풍선이다. `items` 는 화면이 아는 대기 글 전체이고 목록이 행 말풍선으로 보이는 글을 뺀다.
   * 대화 맨 아래, 도는 답과 턴 오류 줄 뒤에 그린다(instant-bubble 설계 「화면」)
   */
  queued?: Omit<QueuedBubblesProps, "readMarkerId">;
};
