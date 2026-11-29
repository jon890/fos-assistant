/** 새 대화 화면의 주소다. `/` 는 기본 비서와 이어지는 대화방을 연다(docs/features/agent-team.md 의 「대화방」). */
export const NEW_CONVERSATION_PATH = "/new";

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

/** 기본 대화에 turn 잠금 없이 끼어든 줄(옮긴 줄, 알림 줄)인가. 질문과 답 묶음과 다시 생성 판정에서 뺀다 */
export function isRoomInterjection(turn: {
  role: string;
  content: string;
  notice?: unknown;
}): boolean {
  return (
    turn.role === "SYSTEM" &&
    ((turn.notice !== undefined && turn.notice !== null) ||
      roomTransferOf(turn.content) !== null)
  );
}

/**
 * 예약 작업이 기본 대화에 남기는 시작 알림 줄이다. Control Plane 의 `TaskRunStarter` 가 같은 꼴로 남긴다.
 * `test/repo/room-notice.test.ts` 가 두 글을 대조한다.
 */
const SCHEDULED_START = /^예약 작업 「(.+)」 을 시작했어요$/;

/** 예약 작업이 알릴 것이 없을 때 답하는 표시다. Control Plane 의 `TaskRunStarter.NOTHING_TO_REPORT` 와 같다 */
export const SCHEDULED_SILENT = "[SILENT]";

/** 예약 작업의 시작 알림 줄이면 작업 이름을, 아니면 null 을 돌려준다 */
export function scheduledStartOf(content: string): string | null {
  return SCHEDULED_START.exec(content)?.[1] ?? null;
}

/** 시작 알림 줄과 지시, `[SILENT]` 답 묶음을 접은 한 줄의 글이다 */
export function quietScheduledLine(title: string): string {
  return `예약 작업 「${title}」 · 알릴 것이 없어 조용히 끝났어요`;
}
