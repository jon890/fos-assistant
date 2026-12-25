import type { Turn } from "./message-types";

/** 저장된 답 가운데 가장 큰 번호다. 오류를 알린 뒤 새 답이 왔는지 볼 때 쓴다. 답이 없으면 0 이다. */
export function newestAnswerId(turns: Pick<Turn, "id" | "role">[]): number {
  return turns.reduce(
    (newest, turn) =>
      turn.role === "ASSISTANT" && typeof turn.id === "number"
        ? Math.max(newest, turn.id)
        : newest,
    0,
  );
}
