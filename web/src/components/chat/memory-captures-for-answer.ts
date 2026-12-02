import type { MemoryCapture } from "@/lib/memory-capture-api";

/** 옛 서버 응답은 기록을 남긴 실행 번호로 카드를 붙인다. */
export function memoryCapturesForAnswer(
  captures: readonly MemoryCapture[],
  executionId: number,
): MemoryCapture[] {
  return captures.filter(
    (capture) =>
      (capture.answerExecutionId ?? capture.executionId) === executionId,
  );
}
