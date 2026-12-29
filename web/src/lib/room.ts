import { splitAnswer } from "./answer-blocks.ts";
import { isPublicId } from "./conversation-id.ts";

/**
 * 대화방이 날이 바뀐 첫 메시지에서 앞 맥락을 요약했을 때 남기는 알림 줄의 첫 줄이다.
 *
 * <p>Control Plane 의 `RoomContext.NOTICE_TITLE` 과 같은 글이다. `test/repo/room-notice.test.ts` 가 두 글자를 대조한다.
 */
export const ROOM_SUMMARY_TITLE = "어제까지 이야기를 요약해 이어요";

/** 알림 줄이 대화방의 요약 줄이면 요약 글을, 아니면 null 을 돌려준다. 요약 줄은 첫 줄, 빈 줄, 요약 차례다. */
export function roomSummaryOf(content: string): string | null {
  const head = `${ROOM_SUMMARY_TITLE}\n\n`;
  return content.startsWith(head) ? content.slice(head.length) : null;
}

/**
 * 기본 대화의 옮긴 줄 머리다. 점검 대화와 지난 대화에 사람 없이 남은 답을 기본 대화에 다시 적은 알림 줄이다.
 *
 * <p>Control Plane 의 `RoomLines.TRANSFER_HEAD` 와 같은 글이다. `test/repo/room-notice.test.ts` 가 두 글자를 대조한다.
 */
export const ROOM_TRANSFER_HEAD = "[옮긴 결과] ";

/** 옮긴 줄이면 첫 줄과 답 전문을, 아니면 null 을 돌려준다. 옮긴 줄은 머리와 첫 줄, 빈 줄, 답 전문 차례다. */
export function roomTransferOf(
  content: string,
): { title: string; body: string } | null {
  if (!content.startsWith(ROOM_TRANSFER_HEAD)) return null;
  const rest = content.slice(ROOM_TRANSFER_HEAD.length);
  const gap = rest.indexOf("\n\n");
  return gap < 0
    ? { title: rest, body: "" }
    : { title: rest.slice(0, gap), body: rest.slice(gap + 2) };
}

/**
 * 기본 대화의 결과 메시지 머리다. 그 뒤에 버전 번호가 붙은 JSON 이 온다(check-result-message 설계 "결과 메시지의 저장 모양").
 *
 * <p>Control Plane 의 `RoomLines.RESULT_HEAD` 와 같은 글이다. `test/repo/room-notice.test.ts` 가 두 글자를 대조한다.
 */
export const ROOM_RESULT_HEAD = "[결과 메시지] ";

/** 모르는 버전이나 읽지 못한 JSON 을 대신하는 글이다. Control Plane 의 `RoomResults.UNREADABLE` 과 같다 */
export const ROOM_RESULT_UNREADABLE = "결과를 보이지 못했어요";

export type RoomResultLine = {
  type: string;
  text: string;
  source?: { kind: string; connectorId?: string; title?: string } | null;
  link?: { kind: string; url?: string; conversationId?: string } | null;
};

export type RoomResult = {
  v: 1;
  kind: string;
  agent: {
    code: string | null;
    name: string;
    icon?: string | null;
    color?: string | null;
  };
  lines: RoomResultLine[];
  rootExecutionId: number | null;
  detail: string;
  /** 지켜보기 결과의 작업이다. 다른 종류는 없다 */
  watch?: { taskId: string; halted: boolean } | null;
};

/** 지켜보기 결과의 단추가 쓸 값이다. 작업 번호가 틀리면 단추를 그리지 않는다 */
function watchOf(raw: unknown): RoomResult["watch"] {
  if (typeof raw !== "object" || raw === null) return null;
  const { taskId, halted } = raw as Record<string, unknown>;
  return typeof taskId === "string" && isPublicId(taskId)
    ? { taskId, halted: halted === true }
    : null;
}

/**
 * 결과 메시지면 그 값을, 머리는 있지만 읽지 못했거나 모르는 버전이면 `{ unreadable: true }` 를, 결과 메시지가 아니면 null 을 돌려준다.
 * 줄의 모양이 틀리면 그 줄만 뺀다.
 */
export function roomResultOf(
  content: string,
): RoomResult | { unreadable: true } | null {
  if (!content.startsWith(ROOM_RESULT_HEAD)) return null;
  let raw: unknown;
  try {
    raw = JSON.parse(content.slice(ROOM_RESULT_HEAD.length));
  } catch {
    return { unreadable: true };
  }
  if (typeof raw !== "object" || raw === null) return { unreadable: true };
  const value = raw as Record<string, unknown>;
  if (value.v !== 1) return { unreadable: true };
  const agent = (value.agent ?? {}) as Record<string, unknown>;
  const name =
    typeof agent.name === "string" && agent.name.trim() ? agent.name : "비서";
  const lines = Array.isArray(value.lines)
    ? value.lines.filter(
        (line): line is RoomResultLine =>
          typeof line === "object" &&
          line !== null &&
          typeof (line as RoomResultLine).type === "string" &&
          typeof (line as RoomResultLine).text === "string",
      )
    : [];
  return {
    v: 1,
    kind: typeof value.kind === "string" ? value.kind : "CHECK",
    agent: {
      name,
      code: typeof agent.code === "string" ? agent.code : null,
      icon: typeof agent.icon === "string" ? agent.icon : null,
      color: typeof agent.color === "string" ? agent.color : null,
    },
    lines,
    rootExecutionId:
      typeof value.rootExecutionId === "number" ? value.rootExecutionId : null,
    detail: typeof value.detail === "string" ? value.detail : "",
    watch: watchOf(value.watch),
  };
}

/**
 * 결과 메시지의 읽을 수 있는 글이다. 첫 줄 "이름의 결과", 줄마다의 글, 빈 줄, 자세히 보기 차례다. Control Plane 의
 * `RoomResults.readable` 과 같은 규칙이고 `test/repo/room-notice.test.ts` 가 같은 표본으로 대조한다. 결과 메시지가 아니면 null 이다.
 */
export function roomResultText(content: string): string | null {
  const result = roomResultOf(content);
  if (result === null) return null;
  if ("unreadable" in result) return ROOM_RESULT_UNREADABLE;
  const name = result.agent.name;
  const hangul = /[가-힣]$/.test(name);
  const rows = [
    `${name}${hangul ? "" : " "}의 결과`,
    ...result.lines
      .map((line) => line.text)
      .filter((text) => text.trim().length > 0),
  ];
  const detail = result.detail.trim();
  return detail ? `${rows.join("\n")}\n\n${detail}` : rows.join("\n");
}

/** 승인 뒤 점검 자리에서 이어진 답에 결과 블록이 없거나 블록에 요약만 있을 때의 결과 메시지 종류다. 줄이 비고 자세히 보기가 답 글이나 요약이다 */
export const ROOM_RESULT_CHECK_ANSWER = "CHECK_ANSWER";

/**
 * 바로 보일 앞부분이다(check-result-message 스펙 DECISION29). `CHECK_ANSWER` 의 자세히 보기에서 첫 선택 카드나 결과 카드 앞까지의
 * Markdown 이고, 화면이 세 줄 높이로 자른다. 카드로 시작하거나 `CHECK_ANSWER` 가 아니면 빈 글이다.
 */
export function roomResultExcerpt(result: RoomResult): string {
  if (result.kind !== ROOM_RESULT_CHECK_ANSWER) return "";
  const parts: string[] = [];
  for (const segment of splitAnswer(result.detail)) {
    if (segment.kind !== "markdown") break;
    parts.push(segment.text);
  }
  return parts.join("\n").trim();
}

/** 결과 메시지 줄 끝에 그릴 링크다. 정해진 종류(원문, 연결 화면, 승인, 실행 기록)만 주소를 주고, 모르는 종류와 모양이 틀린 링크는 null 이라 글만 그린다 */
export function roomResultLinkKind(
  line: RoomResultLine,
): "ORIGINAL" | "CONNECTIONS" | "APPROVAL" | "EXECUTION" | null {
  const link = line.link;
  if (!link) return null;
  if (link.kind === "ORIGINAL")
    return typeof link.url === "string" && /^https?:\/\//i.test(link.url)
      ? "ORIGINAL"
      : null;
  if (link.kind === "CONNECTIONS") return "CONNECTIONS";
  if (link.kind === "EXECUTION") return "EXECUTION";
  if (link.kind === "APPROVAL")
    return typeof link.conversationId === "string" &&
      isPublicId(link.conversationId)
      ? "APPROVAL"
      : null;
  return null;
}

/** 기본 대화에 turn 잠금 없이 끼어든 줄(옮긴 줄, 결과 메시지, 알림 줄)인가. 질문과 답 묶음에서 뺀다 */
export function isRoomInterjection(turn: {
  role: string;
  content: string;
  notice?: unknown;
}): boolean {
  return (
    turn.role === "SYSTEM" &&
    ((turn.notice !== undefined && turn.notice !== null) ||
      roomTransferOf(turn.content) !== null ||
      turn.content.startsWith(ROOM_RESULT_HEAD))
  );
}

/**
 * 예약 작업이 기본 대화에 남기는 시작 알림 줄이다. Control Plane 의 `TaskRunStarter` 가 같은 꼴로 남긴다.
 * 종료일까지의 마지막 실행이면 다음에는 하지 않는다는 말이 붙는다. `test/repo/room-notice.test.ts` 가 두 글을 대조한다.
 */
const SCHEDULED_START =
  /^예약 작업 「(.+)」 (?:을 시작했어요|의 마지막 실행을 시작했어요\. (.+))$/;

/** 예약 작업이 알릴 것이 없을 때 답하는 표시다. Control Plane 의 `TaskRunStarter.NOTHING_TO_REPORT` 와 같다 */
export const SCHEDULED_SILENT = "[SILENT]";

/** 예약 작업의 시작 알림 줄이면 작업 이름을, 아니면 null 을 돌려준다 */
export function scheduledStartOf(content: string): string | null {
  return SCHEDULED_START.exec(content)?.[1] ?? null;
}

/**
 * 시작 알림 줄과 지시, `[SILENT]` 답 묶음을 접은 한 줄의 글이다. 마지막 실행이면 다음에는 하지 않는다는 말을 남긴다
 *
 * @param start 시작 알림 줄이다
 */
export function quietScheduledLine(start: string): string {
  const [, title, last] = SCHEDULED_START.exec(start) ?? [];
  return `예약 작업 「${title}」 · 알릴 것이 없어 조용히 끝났어요${last ? `. ${last}` : ""}`;
}
