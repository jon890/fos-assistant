import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered, SameValues } from "@/lib/contract-fields";
import type { AgentLabel, DelegationLine } from "@/lib/delegation";
import type { MentionDelegation } from "@/lib/mention";
import type { AutoVaultState } from "@/lib/artifact-vault-api";
import type {
  ActivitySummary,
  NativeResult,
  SentPart,
  SteerInfo,
} from "@/lib/chat-event";
import type { AnswerReveal } from "./answer-reveal";
import type { ReplyView } from "@/lib/reply";
import type { NotificationView } from "@/lib/notification";
import type { RunWrites } from "@/lib/run-writes";

/** 대화에 붙은 사진 한 장이나 문서 하나다. `contentType` 이 `image/` 로 시작하면 사진, 아니면 문서다 */
export type MessageAttachment = Schemas["AttachmentView"];

/** 답의 turn 이 결과물 폴더에 만든 HTML 하나나 비서가 만든 그림 하나다. `ChatDtos.ArtifactView` 를 그대로 받는다 */
export type MessageArtifact = {
  /** 대화 결과물 폴더 안의 상대 경로다 */
  path: string;
  byteSize: number;
  /** 보관 기간이 지나 파일이 지워졌다 */
  deleted: boolean;
  /** 자동 보관 상태다. 자동 보관 대상이 아니면 null 이다. 실행 중에 먼저 그린 그림에는 없다 */
  autoVault?: AutoVaultState | null;
  /** 자동 보관이 실패한 까닭의 오류 코드다 */
  autoVaultError?: string | null;
  /**
   * `IMAGE` 는 비서가 만든 그림, `HTML` 은 결과물 페이지, `FILE` 은 비서가 「내 파일」 에 넣은 파일이다. `FILE` 의 `path` 는 보관본의 경로이고 지웠으면 빈 글이다
   */
  kind: "IMAGE" | "HTML" | "FILE";
  /** 비서가 이미지 도구에 넘긴 그림 지시문이다. 그림이 아니면 null 이다 */
  prompt?: string | null;
  /** 그 그림이나 넣은 파일의 보관본 번호다. 없으면 null 이다 */
  vaultItemId?: number | null;
  /** `FILE` 의 제목이다. 없으면 null 이고 파일 이름을 보인다 */
  title?: string | null;
  /** 그림을 만들 때 참고한 링크 주소다. 쓴 순서다. 그림이 아니거나 없으면 빈 배열이고 실행 중에 먼저 그린 그림에는 없다 */
  sourceLinks?: string[];
  /** `sourceLinks` 가운데 비서가 웹에서 찾은 주소다. 같은 순서다. 화면이 「비서가 찾음」 을 붙인다. 실행 중에 먼저 그린 그림에는 없다 */
  foundSourceLinks?: string[];
};

/** 결과 전달 묶음의 상태다. `ChatDtos.DeliveryView` 를 그대로 받는다 */
export type MessageDelivery = {
  id: number;
  status: "DELIVERING" | "DELIVERED" | "FAILED" | "STOPPED";
};

export type SourceReadSummary = Schemas["SourceReadSummary"];

export type Turn = {
  id: number | string;
  /** 아직 저장되지 않은 답이 받은 글을 풀어 보이는 장치다. 저장된 메시지에는 없다 */
  reveal?: AnswerReveal;
  /** `SYSTEM` 은 대화에 남는 알림 줄이다. 위임 결과가 도착했거나 자동 turn 한도에 닿았을 때 생긴다 */
  role: "USER" | "ASSISTANT" | "SYSTEM";
  content: string;
  /** 커맨드로 적용한 스킬이다. 차례의 실행 기록으로 확인한다. */
  appliedSkillName?: string | null;
  senderName: string | null;
  createdAt?: string;
  executionId?: number | null;
  /** 이 답이 여러 실행으로 만들어졌는지 서버가 알려준다 */
  hasChildren?: boolean;
  /** 앞 provider 가 막혀 넘어갔으면 그 답을 만든 provider 와 모델. 아니면 null 이다 */
  switchedTo?: string | null;
  /** 이 메시지에 붙은 사진들. 지워진 것도 자리를 남기려고 담는다 */
  attachments?: MessageAttachment[];
  /** 이 답의 turn 이 만든 결과물 파일들. 보관 기간이 지난 것도 자리를 남기려고 담는다 */
  artifacts?: MessageArtifact[];
  activity?: ActivitySummary | null;
  status?: "SUCCEEDED" | "FAILED" | "CANCELLED" | "RUNNING" | null;
  replacesMessageId?: number | null;
  /** 로그인을 마친 뒤 이어 간 답이면 그 앞 답의 메시지 번호다. 그 밖의 줄은 null 이고 화면이 만든 임시 메시지에는 없다 */
  continuesMessageId?: number | null;
  /** 예약 작업의 발화가 만든 답이면 그 발화의 번호다. 그 밖의 줄은 null 이고 화면이 만든 임시 메시지에는 없다 */
  taskRunId?: string | null;
  /** 화면이 따로 읽어 붙인, 그 발화가 바깥 서비스에 한 일이다. 읽기 전이거나 한 일이 없으면 없다(`withRunWrites`) */
  runWrites?: RunWrites;
  /** 이 알림 줄이 결과 묶음의 마지막 알림 줄이면 그 묶음의 상태 */
  delivery?: MessageDelivery | null;
  sourceReads?: SourceReadSummary | null;
  /** 이 답의 실행이 바로 맡긴 위임이다. 화면이 만든 임시 메시지에는 없다 */
  delegations?: DelegationLine[];
  /** 이 위임 결과 알림 줄이 전한 결과다. 있으면 저장된 글 대신 결과마다 이름표 줄을 그린다 */
  deliveredResults?: DelegationLine[];
  /** Hermes 내장 위임 결과 알림 줄이면 그 상태다. 있으면 대화 에이전트의 이름표를 앞에 붙인다 */
  nativeResult?: NativeResult | null;
  /** 열어 둔 대화에서 `system` 사건으로 받은 알림 줄이다. 결과 줄의 캐릭터가 한 번 움직인다(agent-avatar 스펙 DECISION17) */
  arrivedLive?: boolean;
  /** `@` 로 맡긴 일의 답이면 맡은 에이전트의 이름표다. 대화의 에이전트가 쓴 답은 null 이다 */
  answeredBy?: AgentLabel | null;
  /** `@` 로 맡긴 질문이면 그 맡김이다. 질문 아래에 「나 → 쇼핑 담당에게 맡김」 줄을 그린다 */
  delegatedTo?: MentionDelegation | null;
  /** 도는 실행에 끼워 넣은 사용자 글이면 그 말풍선의 상태다. 보통 질문은 없다(ADR-20261116 / run-steer) */
  steer?: SteerInfo | null;
  /** 답장으로 보낸 내 메시지면 집은 것의 상자다(스펙 chat-reference REQ6). 화면이 만든 임시 메시지에는 없을 수 있다 */
  reply?: ReplyView | null;
  /** 기본 대화의 알림 줄이면 그 알림의 종류와 갈 곳이다. `ChatDtos.NoticeLink` 를 그대로 받는다. 화면이 만든 임시 메시지에는 없다 */
  notice?: Pick<NotificationView, "kind" | "targetType" | "targetId"> | null;
  /** 대기 줄에서 합쳐 저장한 사용자 메시지면 글마다의 경계다. 보낸 대로 말풍선을 나눈다. 다른 줄은 null 이고 화면이 만든 임시 메시지에는 없을 수 있다 */
  parts?: SentPart[] | null;
};

type Schemas = components["schemas"];

/** 위 화면 타입이 계약의 메시지 한 줄과 그 안의 값의 칸을 모두 받는지, 결과 전달 상태가 계약 값과 같은지 타입 검사가 본다 */
export const MESSAGE_CONTRACT_FIELDS: [
  ContractFieldsCovered<Schemas["MessageView"], Turn>,
  ContractFieldsCovered<Schemas["ArtifactView"], MessageArtifact>,
  ContractFieldsCovered<Schemas["DeliveryView"], MessageDelivery>,
  SameValues<Schemas["DeliveryStatus"], MessageDelivery["status"]>,
] = [{}, {}, {}, true];
