import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered } from "@/lib/contract-fields";
import { ASK_CLOSE, ASK_OPEN } from "./ask.ts";
import { readAttributes, unescape } from "./block-text.ts";
import { RESULT_CLOSE, RESULT_OPEN } from "./result-block.ts";
import { roomResultText, roomTransferOf } from "./room.ts";
import { readSuggestionStart, startText } from "./use-cases.ts";
import type { PlanEdit } from "./work-plan.ts";

/** 답장 상자의 작은 그림 하나다. `ChatDtos.ReplyImageView` 를 그대로 받는다 */
export type ReplyImage = {
  kind: "GENERATED" | "ATTACHMENT";
  path: string | null;
  attachmentId: number | null;
  deleted: boolean;
};

/** 보낸 답장 위의 상자다. `ChatDtos.ReplyView` 를 그대로 받는다(스펙 chat-reference REQ6) */
export type ReplyView = {
  messageId: number;
  /** `SYSTEM` 은 기본 대화의 옮긴 줄이나 결과 메시지다. 집을 수 있는 알림 줄은 그것뿐이다 */
  role: "USER" | "ASSISTANT" | "SYSTEM" | null;
  excerpt: string;
  available: boolean;
  images: ReplyImage[];
};

/** 입력창 위에 놓인 집은 것이다. 보내면 `reply` 요청이 되고 보낸 줄의 상자가 된다(스펙 chat-reference REQ1, REQ4) */
export type ReplyTarget = ReplyView & {
  attachmentId: number | null;
  imagePath: string | null;
  /** 지난 선택 카드의 답이다. 서버가 바쁘다고 거절하면 대기 줄로 넘긴다(open-ask-cards 설계) */
  cardAnswer?: boolean;
  /**
   * 계획 카드의 「고칠게요」 로 집은 답이다. 보낼 때 그 계획의 일 번호와 카드에서 고르던 조건을 읽어 실행 입력에만 넣는다. 누른 뒤 칩을 바꿔도 보낼 때의 값이 간다.
   * 지난 선택 카드의 답처럼 답이 도는 중이면 대기 줄로 보낸다(plan-preview design 「계획 고치기」)
   */
  planEdit?: () => PlanEdit;
};

type PickableMessage = {
  id: number | string;
  role: "USER" | "ASSISTANT" | "SYSTEM";
  content: string;
  attachments?: { id: number; visible: boolean }[];
  artifacts?: { path: string; deleted: boolean; kind?: string }[];
  steer?: unknown;
};

/**
 * 답이 도는 동안 대기 줄로 보낼 수 있는 답장인가. 집은 것이 없거나 계획 카드의 「고칠게요」 답장이면 된다. 그 밖의 답장은 대기 줄이 글만 받아
 * 붙일 수 없다(스펙 chat-reference DECISION18, plan-preview design 「계획 고치기」)
 */
export function queueableReply(target: ReplyTarget | null): boolean {
  return target === null || target.planEdit !== undefined;
}

/** 상자 줄마다 상한이다. 서버의 `ReplyViews.LINE_LIMIT` 와 같다 */
const LINE_LIMIT = 200;

/**
 * 빈 줄이 아닌 앞 두 줄이다. 서버의 `ReplyViews.excerpt` 와 같게 자른다.
 *
 * 답 안의 `<ask>` 블록은 빼고 `<result>` 블록은 제목 한 줄로 바꾼다. 블록을 뺀 뒤 남는 글이 없으면 첫 질문의 이름표나
 * 묻는 문장을 쓴다(warm-companion 설계 "답장 인용과 복사"). 줄 단위 규칙이라 서버와 똑같이 펜스를 따로 보지 않는다.
 */
export function excerptOf(text: string): string {
  const lines = withoutBlocks(text.split(/\r?\n/).map((line) => line.trim()));
  return lines
    .filter((line) => line.length > 0)
    .slice(0, 2)
    .map((line) =>
      line.length > LINE_LIMIT ? `${line.slice(0, LINE_LIMIT)}…` : line,
    )
    .join("\n");
}

/** `<ask>` 블록을 빼고 `<result>` 블록을 제목 줄로 바꾼다. 남는 글이 없으면 첫 질문 한 줄이다 */
function withoutBlocks(lines: string[]): string[] {
  const kept: string[] = [];
  let closing: string | null = null;
  let question: string | null = null;
  for (const line of lines) {
    if (closing !== null) {
      if (line === closing) closing = null;
      else if (question === null) question = questionOf(line);
      continue;
    }
    if (line === ASK_OPEN) {
      closing = ASK_CLOSE;
      continue;
    }
    const result = RESULT_OPEN.exec(line);
    if (result) {
      closing = RESULT_CLOSE;
      const title = readAttributes(result[1]).title?.trim();
      if (title) kept.push(title);
      continue;
    }
    kept.push(line);
  }
  if (question !== null && kept.every((line) => line.length === 0))
    return [question];
  return kept;
}

function questionOf(line: string): string | null {
  const question =
    /^<question((?:\s+[a-z]+="[^"]*")*)\s*>(.*)<\/question>$/.exec(line);
  if (!question) return null;
  return (
    readAttributes(question[1]).header?.trim() ||
    unescape(question[2]).trim() ||
    null
  );
}

/**
 * 상자의 앞부분을 만들 글이다. 결과 메시지는 JSON 대신 읽을 수 있는 글이고, 비서의 제안으로 시작한 내 글은 머리와 근거를 뗀 목표 글부터다.
 * 서버의 `ReplyViews` 와 같다. 비서에게 넘기는 글은 서버가 원문에서 만들어 여기서 바뀌지 않는다.
 */
function quotedText({ role, content }: PickableMessage): string {
  if (role === "SYSTEM") return roomResultText(content) ?? content;
  const start = role === "USER" ? readSuggestionStart(content) : null;
  return start === null ? content : startText(start.goal, start.steps);
}

/**
 * 메시지에서 집은 것을 만든다. `pick` 이 없으면 메시지 전체(그 안의 사진과 그림 포함)다. 저장되지 않은 줄, 알림 줄, steer 말풍선은
 * 집지 않는다(스펙 DECISION14). 알림 줄 가운데 기본 대화의 옮긴 줄과 결과 메시지만 집는다(single-chat-ui 설계 DECISION3).
 */
export function replyTargetOf(
  message: PickableMessage,
  pick?: { attachmentId?: number; imagePath?: string },
): ReplyTarget | null {
  if (
    typeof message.id !== "number" ||
    (message.role === "SYSTEM" &&
      roomTransferOf(message.content) === null &&
      roomResultText(message.content) === null) ||
    (message.steer !== undefined && message.steer !== null)
  )
    return null;
  // 그림 한 장을 집었으면 사진은 담지 않는다.
  const photos: ReplyImage[] = (
    pick?.imagePath === undefined ? (message.attachments ?? []) : []
  )
    .filter(
      (it) => pick?.attachmentId === undefined || it.id === pick.attachmentId,
    )
    .map((it) => ({
      kind: "ATTACHMENT",
      path: null,
      attachmentId: it.id,
      deleted: !it.visible,
    }));
  const images: ReplyImage[] = (message.artifacts ?? [])
    .filter((it) => it.kind === "IMAGE" && pick?.attachmentId === undefined)
    .filter((it) => pick?.imagePath === undefined || it.path === pick.imagePath)
    .map((it) => ({
      kind: "GENERATED",
      path: it.path,
      attachmentId: null,
      deleted: it.deleted,
    }));
  return {
    messageId: message.id,
    role: message.role,
    excerpt: excerptOf(quotedText(message)),
    available: true,
    images: [...photos, ...images],
    attachmentId: pick?.attachmentId ?? null,
    imagePath: pick?.imagePath ?? null,
  };
}

/** 보내기 요청의 `reply` 칸이다 */
export function replyRequestOf(target: ReplyTarget) {
  return {
    messageId: target.messageId,
    attachmentId: target.attachmentId,
    imagePath: target.imagePath,
  };
}

/**
 * 그 메시지가 다시 만든 답의 이전 버전이면 그 버전 묶음의 첫 번호와 자리다. 버전이 하나뿐이거나 찾지 못하면 null 이다
 * (설계 chat-reference DECISION19). 묶음은 `message-versions.ts` 처럼 `replacesMessageId` 로 잇는다.
 */
export function versionOf(
  messages: { id: number | string; replacesMessageId?: number | null }[],
  messageId: number,
): { slotId: number; index: number } | null {
  const byId = new Map(messages.map((message) => [message.id, message]));
  let slotId = messageId;
  for (
    let current = byId.get(messageId);
    current?.replacesMessageId != null;
    current = byId.get(current.replacesMessageId)
  )
    slotId = current.replacesMessageId;
  const chain: number[] = [slotId];
  for (let next = true; next;) {
    const last = chain[chain.length - 1];
    const following = messages.find(
      (message) => message.replacesMessageId === last,
    );
    next = typeof following?.id === "number";
    if (next) chain.push(following!.id as number);
  }
  return chain.length > 1 ? { slotId, index: chain.indexOf(messageId) } : null;
}

/** 위 화면 타입이 계약의 답장 상자 칸을 모두 받는지 타입 검사가 본다 */
export const REPLY_CONTRACT_FIELDS: [
  ContractFieldsCovered<components["schemas"]["ReplyView"], ReplyView>,
  ContractFieldsCovered<components["schemas"]["ReplyImageView"], ReplyImage>,
] = [{}, {}];
