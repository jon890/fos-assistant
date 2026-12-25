import type { Turn } from "./message-types";

type Row = Pick<Turn, "id" | "role" | "executionId">;

/** 저장된 답 가운데 가장 큰 번호다. 답이 없으면 0 이다. */
export function newestAnswerId(turns: Row[]): number {
  return savedAnswers(turns).reduce(
    (newest, answer) => Math.max(newest, answer.id),
    0,
  );
}

/**
 * 실패한 turn 이나 그 뒤에 연 turn 의 답이 저장됐는지다. 이 창이 놓쳤다가 늦게 받은 앞 turn 의 답은 세지 않는다.
 *
 * <p>한 대화의 turn 은 하나씩 차례로 돌고 저장된 답은 그것을 만든 실행의 번호를 갖는다. 그래서 실패한 실행보다 앞선 실행의 답은 앞 질문의
 * 답이다. 실행을 모르면 질문 뒤의 답을 보고, 둘 다 모르면 오류 뒤에 읽은 이력(`answeredUpTo`)보다 새 답을 본다.
 */
export function answersFailure(
  turns: Row[],
  {
    executionId,
    questionId,
    answeredUpTo,
  }: {
    executionId?: number | null;
    questionId?: number | null;
    answeredUpTo: number | null;
  },
): boolean {
  const answers = savedAnswers(turns);
  if (executionId != null)
    return answers.some((answer) => (answer.executionId ?? 0) >= executionId);
  const after = questionId ?? answeredUpTo;
  return after !== null && answers.some((answer) => answer.id > after);
}

function savedAnswers(turns: Row[]): (Row & { id: number })[] {
  return turns.filter(
    (turn): turn is Row & { id: number } =>
      turn.role === "ASSISTANT" && typeof turn.id === "number",
  );
}
