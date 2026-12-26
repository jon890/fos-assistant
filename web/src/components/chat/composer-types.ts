import type { Conversation } from "@/lib/conversation";
import { type ModelTierCode } from "@/lib/model-tiers";
import type { MessageAttachment } from "./message-types";
import type { ReplyTarget } from "@/lib/reply";
import type { OutgoingMessage } from "./composer-attachment-utils";

/** 보내는 도중에 입력창이 알아야 할 일이다. */
export type SendNotices = {
  /** 하루 정리로 지운 첨부를 빼고 다시 보냈다. 뺀 번호를 준다 */
  onAttachmentsGone(ids: number[]): void;
  /** 하루 한도를 다 써 거절됐고 글은 입력창에 되돌렸다. 첨부도 입력창에 되돌린다 */
  onReturned(): void;
};

export type Props = {
  value: string;
  disabled: boolean;
  onChange(value: string): void;
  /**
   * 메시지가 받아들여졌는지 돌려준다. 거절되면 내 메시지에서 다시 보낼 수 있게 남긴다.
   * 도중에 뺀 첨부와 입력창으로 되돌린 것은 `notices` 로 알린다.
   */
  onSend(
    attachmentIds: number[],
    text?: string,
    attachments?: MessageAttachment[],
    reply?: ReplyTarget,
    notices?: SendNotices,
  ): Promise<boolean>;
  onOutgoingChange(message: OutgoingMessage | null): void;
  /** 대화가 아직 없으면 null. 사진을 고르면 이 값이 없는 채로 첫 사진을 올릴 수 없다 */
  conversationId: string | null;
  agentCode: string;
  /** 이 에이전트의 대화에 사진을 붙일 수 있다. 거짓이면 더하기 메뉴에 사진과 파일을 그리지 않는다 */
  acceptsAttachments: boolean;
  ensureConversation(): Promise<string | null>;
  /** 답을 만드는 중이다. 참이면 보내기 옆에 중지를 함께 보인다. */
  running: boolean;
  /** 답을 만드는 중에도 보내기를 받을 수 있다. 거짓이면 그동안 보내기와 Enter 를 막는다. */
  canQueue: boolean;
  /** `started` 사건 뒤, 아직 중지를 누르지 않았을 때 참이다. */
  canStop: boolean;
  onStop(): void;
  /** 답장으로 집은 것이다. 입력창 위에 작게 보이고 닫기를 받는다(스펙 chat-reference REQ4) */
  reply?: { target: ReplyTarget; onClear(): void };
  /**
   * 입력칸 맨 앞에 `/` 를 치면 이 스킬 이름 목록을 띄운다. 비었으면 스킬이 없다고 알린다.
   * 목록을 아직 읽지 못했으면 주지 않고, 그때는 목록을 띄우지 않는다.
   */
  skillNames?: string[];
  /** `/` 목록 줄마다 이름 아래 한 줄로 보일 스킬 설명이다. 목록의 이름을 키로 둔다. 없거나 빈 글이면 이름만 보인다 */
  skillDescriptions?: Readonly<Record<string, string>>;
  /**
   * 보내기를 막는 일이 도는지 알린다. 빈 대화를 만드는 요청이나 끝나지 않은 첨부가 그렇다.
   * 입력창을 거치지 않고 보내는 추천 질문도 이 동안은 막아야 대화가 둘 생기지 않는다.
   */
  onBlockingChange?(blocking: boolean): void;
  /**
   * 대화는 있는데 그 대화에 적힌 모델 선택을 아직 모른다. 대화 목록이 오기 전이 그렇다.
   * 이때 고르게 하면 적힌 칸을 모르는 채 처음 위치를 잡는다. 그래서 더하기 메뉴의 「모델」 줄을 막는다.
   */
  modelChoiceUnknown: boolean;
  modelSelectionMode: "TIER" | null;
  modelTier: ModelTierCode | null;
  /** 모델 선택을 저장한 뒤 서버가 돌려준 대화 한 줄을 알린다 */
  onModelChoiceSaved(conversation: Conversation): void;
};
