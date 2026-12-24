import type { MemoryCapture } from "@/lib/memory-capture-api";

/** 그 답의 실행에 붙일 기억 기록이다. 맡긴 일의 기록은 결과를 받은 답에 붙는다. */
export function memoryCapturesForAnswer(
  captures: readonly MemoryCapture[],
  executionId: number,
): MemoryCapture[] {
  return captures.filter(
    (capture) => capture.answerExecutionId === executionId,
  );
}
