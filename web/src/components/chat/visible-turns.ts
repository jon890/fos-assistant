import {
  foldVersions,
  isLatestView,
  type VersionSlot,
} from "../../lib/message-versions.ts";
import {
  isRoomInterjection,
  quietScheduledLine,
  SCHEDULED_SILENT,
  scheduledStartOf,
} from "../../lib/room.ts";
import type { Turn } from "./message-types";
import { splitByRanges, type PageRange } from "../../lib/message-pages.ts";
import { isSteerTurn } from "./steer.ts";

/** 아직 저장되지 않고 흐르는 답 줄이다. 저장되기 전의 줄은 임시 문자열 id 를 갖는다 */
export function isPendingAnswer(turn: Turn): boolean {
  return typeof turn.id === "string" && turn.id.startsWith("assistant-");
}

/** 대화 목록에 그릴 줄 하나와 그 줄에 붙는 판 정보다. */
export type VisibleTurn = {
  turn: Turn;
  userVersion?: VersionSlot;
  answerVersion?: VersionSlot;
  /**
   * 사용자 질문 없이 연 자동 turn 의 답이다. 알림 줄 뒤의 답, 알림 줄 없이 다른 답 뒤에 온 결과 답, 전달 묶음(`delivery`)이 붙은 결과 답이다.
   * 앞 사람 turn 이 답 없이 실패하면 결과 답 바로 앞이 사용자 글이라 묶음으로 가린다. 다시 만들 질문이 없어 다시 생성 단추를 두지 않는다.
   * 서버의 `ChatTurnRouting.regenerableQuestion` 과 같은 규칙이다
   */
  afterSystem?: boolean;
  /** 이 답 앞에 steer 말풍선이 있다. 서버가 다시 생성을 거절하므로 단추를 두지 않는다(ADR-20261116 / run-steer) */
  afterSteer?: boolean;
  /** 기본 대화에 turn 잠금 없이 끼어든 옮긴 줄이나 알림 줄이다. 마지막 답 판정에서 뺀다 */
  interjected?: boolean;
  /**
   * 로그인을 마친 뒤 이어 간 답이고 바로 앞에 그 앞 답이 보인다. 이름표와 이름 없이 앞 답에 붙여 그린다.
   * 사이에 낀 알림 줄은 건너뛰고 본다(multi-task-card 설계 「비서의 먼저 로그인(PR4)」)
   */
  continued?: boolean;
};

/**
 * 저장된 줄을 판으로 접고 아직 저장되지 않은 줄을 뒤에 붙여 그릴 순서를 정한다.
 *
 * <p>한 turn 안에서 steer 말풍선과 답은 행 번호로 섞는다. 답의 순서는 그 판 사슬의 마지막 행 번호로 정해 어느 판을
 * 고르든 말풍선이 같은 답 위에 남는다. 다시 생성하는 중이면 마지막 답을 숨긴다. 그 자리는 새로 흐르는 답이 채운다.
 */
export function visibleTurns(
  turns: Turn[],
  selectedVersions: Record<number, number>,
): { visible: VisibleTurn[]; latestView: boolean } {
  const persisted = turns
    .filter(
      (turn): turn is Turn & { id: number } => typeof turn.id === "number",
    )
    .map((turn) => ({
      ...turn,
      replacesMessageId: turn.replacesMessageId ?? null,
    }));
  // 끼어든 줄은 질문과 답 사이에 들어와도 묶음을 나누지 않게 따로 두고, 그 뒤에 열리는 묶음 앞에 놓는다(single-chat-ui 설계 DECISION29)
  const interjections = persisted.filter(isRoomInterjection);
  const folded = foldVersions(
    persisted.filter((turn) => !isRoomInterjection(turn)),
    selectedVersions,
  );
  const unsaved = turns.filter(
    (turn): turn is Turn & { id: string } => typeof turn.id === "string",
  );
  const regenerating = unsaved.some((turn) =>
    turn.id.startsWith("assistant-regenerate-"),
  );
  const foldedVisible = folded.flatMap((fold, turnIndex): VisibleTurn[] => {
    const lastFold = turnIndex === folded.length - 1;
    const answers = fold.answers
      .filter(
        (_answer, answerIndex) =>
          !(
            regenerating &&
            lastFold &&
            answerIndex === fold.answers.length - 1
          ),
      )
      .map((answer, answerIndex) => ({
        order: answer.latestId,
        line: {
          turn: answer.message,
          answerVersion: answer.version,
          afterSystem:
            fold.user.role === "SYSTEM" ||
            answerIndex > 0 ||
            Boolean(answer.message.delivery),
          afterSteer: fold.steers.some((steer) => steer.id < answer.latestId),
        } satisfies VisibleTurn,
      }));
    const steers = fold.steers.map((steer) => ({
      order: steer.id,
      line: { turn: steer } satisfies VisibleTurn,
    }));
    const nextHead = folded[turnIndex + 1]?.user.id ?? Infinity;
    const placed = interjections
      .filter((line) => line.id > fold.user.id && line.id < nextHead)
      .map((line): VisibleTurn => ({ turn: line, interjected: true }));
    const before =
      turnIndex === 0
        ? interjections
            .filter((line) => line.id < fold.user.id)
            .map((line): VisibleTurn => ({ turn: line, interjected: true }))
        : [];
    return [
      ...before,
      {
        turn: fold.user,
        userVersion: fold.user.role === "SYSTEM" ? undefined : fold.userVersion,
      },
      ...[...steers, ...answers]
        .sort((left, right) => left.order - right.order)
        .map(({ line }) => line),
      ...placed,
    ];
  });
  const shown =
    folded.length === 0
      ? interjections.map((line): VisibleTurn => ({
          turn: line,
          interjected: true,
        }))
      : quietScheduled(foldedVisible);
  let steeredUnsaved = false;
  const pendingVisible = unsaved.map((turn): VisibleTurn => {
    if (turn.role === "USER") steeredUnsaved = isSteerTurn(turn);
    return turn.role === "ASSISTANT" && steeredUnsaved
      ? { turn, afterSteer: true }
      : { turn };
  });
  return {
    // 흐르는 답도 `started` 에서 받은 이어 간 답 번호로 처음부터 앞 답에 붙인다
    visible: markContinued([...shown, ...pendingVisible]),
    latestView: isLatestView(folded),
  };
}

/**
 * 이어 간 답(`continuesMessageId`)을 앞 답에 붙일지 정한다. 알림 줄을 건너뛴 바로 앞 줄이 그 앞 답일 때만 붙인다.
 * 사이에 질문이나 다른 답이 끼었거나 앞 답이 다른 판이면 보통 답으로 그린다.
 */
function markContinued(lines: VisibleTurn[]): VisibleTurn[] {
  let previous: VisibleTurn | undefined;
  return lines.map((line) => {
    const before = previous;
    if (line.turn.role !== "SYSTEM") previous = line;
    const target = line.turn.continuesMessageId;
    return line.turn.role === "ASSISTANT" &&
      typeof target === "number" &&
      before?.turn.role === "ASSISTANT" &&
      before.turn.id === target
      ? { ...line, continued: true }
      : line;
  });
}

/** 빈 구간의 위 끝(`after`)과 아래 끝(`before`)의 단위 번호다. */
export type PageGapEdges = { after: number; before: number };

/**
 * 받은 범위마다 따로 줄을 배치해 순서대로 붙인다. 끼어든 줄의 자리와 다시 생성 판정이 빈 구간 건너편 질문을
 * 기준으로 삼지 않게 한다(chat-paging 설계 「웹 상태」). `gapAfter` 는 빈 구간을 그릴 자리로, 키는 그 앞 줄의
 * `visible` 자리다. 앞 줄이 없으면 -1 이다.
 */
export function pagedVisibleTurns(
  turns: Turn[],
  ranges: PageRange[],
  selectedVersions: Record<number, number>,
): {
  visible: VisibleTurn[];
  latestView: boolean;
  gapAfter: Map<number, PageGapEdges[]>;
} {
  const segments = splitByRanges(turns, ranges);
  const visible: VisibleTurn[] = [];
  const gapAfter = new Map<number, PageGapEdges[]>();
  let latestView = true;
  segments.forEach((segment, index) => {
    const result = visibleTurns(segment, selectedVersions);
    visible.push(...result.visible);
    latestView = result.latestView;
    const next = ranges[index + 1];
    if (next === undefined || index + 1 >= segments.length) return;
    const at = visible.length - 1;
    gapAfter.set(at, [
      ...(gapAfter.get(at) ?? []),
      { after: ranges[index].high, before: next.low },
    ]);
  });
  return { visible, latestView, gapAfter };
}

/**
 * 예약 작업이 알릴 것 없이 끝난 묶음(시작 알림 줄, 지시, `[SILENT]` 답)을 시작 알림 줄 한 줄로 접는다. 알아보는 근거는 메시지 글이다
 * (single-chat-ui 설계 DECISION5). 서버는 그 대화를 숨기지 않는다.
 */
function quietScheduled(lines: VisibleTurn[]): VisibleTurn[] {
  const out: VisibleTurn[] = [];
  for (let index = 0; index < lines.length; index++) {
    const start = lines[index];
    const instruction = lines[index + 1];
    const answer = lines[index + 2];
    const title =
      start.turn.role === "SYSTEM"
        ? scheduledStartOf(start.turn.content)
        : null;
    if (
      title !== null &&
      instruction?.turn.role === "USER" &&
      answer?.turn.role === "ASSISTANT" &&
      answer.turn.content.trim() === SCHEDULED_SILENT &&
      // 서버도 중지하거나 실패한 발화는 알릴 것 없음으로 보지 않는다. 그 답은 그대로 보인다
      answer.turn.status !== "CANCELLED" &&
      answer.turn.status !== "FAILED" &&
      lines[index + 3]?.turn.role !== "ASSISTANT"
    ) {
      out.push({ turn: { ...start.turn, content: quietScheduledLine(title) } });
      index += 2;
      continue;
    }
    out.push(start);
  }
  return out;
}
