import type { VisibleTurn } from "./visible-turns";
import type { PlanPlace } from "./plan-card";

/**
 * 계획 카드가 놓인 자리를 정한다(plan-preview design 「열린 계획」, spec REQ16).
 *
 * <p>이어 쓸 수 없는 대화, 이전 버전을 보는 중(`latestView` 거짓), 다시 만든 답의 이전 버전에 붙은 계획은 `readonly` 다. 그 판정은 지난 선택
 * 카드의 읽기 전용 자리와 같다. 계획이 붙은 답이 아직 흐르면 `streaming` 이라 단추를 막는다. 그 답의 turn 이 대화 잠금을 쥐고 있고, 사람이
 * 답을 다 읽기 전에 누르는 일도 막는다(design DECISION5).
 *
 * <p>`version` 은 판정이 바뀌면 바뀌는 글이다. 대화 목록이 카드를 다시 그릴지 정할 때 쓴다.
 */
export function planPlaceOf({
  visible,
  latestView,
  writable,
  liveExecutionId,
}: {
  visible: readonly VisibleTurn[];
  latestView: boolean;
  writable: boolean;
  /** 지금 흐르는 답의 실행 번호다. 흐르는 답이 없으면 null 이다 */
  liveExecutionId: number | null;
}): {
  place: (card: { answerExecutionId: number | null }) => PlanPlace;
  version: string;
} {
  // 다시 만든 답의 마지막 버전이 아닌 답이다. 보이는 답만 고를 수 있으므로 보이는 줄에서 찾는다.
  const older = new Set(
    visible.flatMap(({ turn, answerVersion }) =>
      turn.role === "ASSISTANT" &&
      typeof turn.executionId === "number" &&
      answerVersion !== undefined &&
      answerVersion.index !== answerVersion.count - 1
        ? [turn.executionId]
        : [],
    ),
  );
  const closed = !writable || !latestView;
  return {
    place: (card) => {
      if (closed) return "readonly";
      const answer = card.answerExecutionId;
      if (answer !== null && older.has(answer)) return "readonly";
      if (answer !== null && answer === liveExecutionId) return "streaming";
      return "open";
    },
    version: `${closed}:${[...older].join(".")}:${liveExecutionId ?? ""}`,
  };
}
