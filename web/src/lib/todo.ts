import type { Ask } from "./ask.ts";
import { splitAnswer } from "./answer-blocks.ts";
import { foldVersions, isLatestView } from "./message-versions.ts";

/** 「할 일」 탭이 묻는 카드를 고르는 데 쓰는 메시지 모양이다. 저장 전 줄은 번호가 문자열이다. */
type TodoTurn = {
  id: number | string;
  role: "USER" | "ASSISTANT" | "SYSTEM";
  content: string;
  replacesMessageId?: number | null;
  createdAt?: string;
};

/**
 * 지금 누를 수 있는 묻는 카드다. 없으면 null 이다.
 *
 * <p>답 안의 카드와 같은 조건이다. 마지막으로 보이는 줄이 에이전트 답이고, 최신 버전을 보고 있고, 돌고 있는 turn 이
 * 없어야 한다. 저장 전 줄(문자열 번호)이 있으면 보내는 중이거나 막 끝난 답이라 없다고 본다. 한 답에 카드가 여럿이면
 * 마지막 것이다. 동작은 `docs/features/browser/user-browser/design.md` 의 「묻는 카드」 가 갖는다.
 */
export function activeAsk(
  turns: readonly TodoTurn[],
  selectedVersions: Record<number, number>,
  sending: boolean,
): Ask | null {
  return activeAskAnswer(turns, selectedVersions, sending)?.ask ?? null;
}

/**
 * `activeAsk` 와 같고 그 카드가 든 답의 저장 시각을 함께 낸다. 부르는 쪽이 하루 기한이 지난 카드를 세지 않는다
 * (open-ask-cards 스펙 DECISION15).
 */
export function activeAskAnswer(
  turns: readonly TodoTurn[],
  selectedVersions: Record<number, number>,
  sending: boolean,
): { ask: Ask; createdAt: string | undefined } | null {
  if (sending || turns.some((turn) => typeof turn.id === "string")) return null;
  const persisted = turns.map((turn) => ({
    ...turn,
    id: turn.id as number,
    replacesMessageId: turn.replacesMessageId ?? null,
  }));
  const folded = foldVersions(persisted, selectedVersions);
  if (!isLatestView(folded)) return null;
  const answer = folded.at(-1)?.answers.at(-1)?.message;
  if (!answer || answer.role !== "ASSISTANT") return null;
  const last = splitAnswer(answer.content).findLast(
    (segment) => segment.kind === "ask",
  );
  return last?.kind === "ask"
    ? { ask: last.ask, createdAt: answer.createdAt }
    : null;
}

/** 위 막대 한 줄을 세는 원본이다 */
export type ProgressCounts = {
  /** 진행 중인 맡긴 일 카드의 열쇠(`taskCardKey`)다 */
  running: readonly string[];
  /**
   * 확인 필요인 맡긴 일 카드의 열쇠다. 큰 작업 카드는 사람 손을 기다리는 하위 작업마다 그 카드 열쇠를 한 번씩 넣는다
   * (multi-task-card spec REQ9, DECISION16)
   */
  needing: readonly string[];
  /** 카드에 딸리지 않은 묻는 카드, 넘기기, 승인과 다른 대화에서 기다리는 승인과 넘기기의 수다 */
  loose: number;
};

/** 위 막대 "확인할 일 N건" 의 N 이다. 비서 얼굴도 이 셈으로 사람을 기다리는지 정한다(agent-avatar 스펙 DECISION5) */
export function needsCount(counts: ProgressCounts): number {
  return counts.needing.length + counts.loose;
}

/**
 * 위 막대 한 줄이다(single-chat-ui spec REQ6, DECISION25, DECISION45). 확인 필요가 있으면 「확인할 일 N건」, 없고 진행 중이
 * 있으면 「맡긴 일 N건 진행 중」 이다. 둘 다 없으면 null 이다.
 *
 * <p>`card` 는 누르면 갈 카드다. 센 것이 모두 이 대화의 한 카드(확인 필요 줄이 여럿인 큰 작업 카드 포함)면 그 카드, 아니면 null 이고 옆
 * 패널을 연다.
 */
export function progressLine(
  counts: ProgressCounts,
): { text: string; card: string | null } | null {
  const needs = needsCount(counts);
  if (needs > 0)
    return {
      text: `확인할 일 ${needs}건`,
      card:
        counts.loose === 0 && new Set(counts.needing).size === 1
          ? counts.needing[0]
          : null,
    };
  const running = counts.running.length;
  if (running === 0) return null;
  return {
    text: `맡긴 일 ${running}건 진행 중`,
    card: running === 1 ? counts.running[0] : null,
  };
}
