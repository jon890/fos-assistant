// 평가를 이 머신에서 한 번에 한 건만 돌게 줄을 세운다.
import { acquireLockInTurn } from "../../../infra/local/local-stack.ts";
import {
  EVAL_LOCK,
  SLOT,
  SOURCE_ROOT as ROOT,
} from "../../../infra/local/shared/config.ts";

/**
 * 평가 한 건을 이 머신에서 혼자 돌린다. 워크트리와 슬롯이 달라도 앞의 평가가 끝나기를 기다린다.
 * 반복 사이의 쉬는 시간과 사람 단계에는 잡지 않는다. 수십 분을 쥐면 다른 작업의 평가가 모두 멈춘다.
 * 스택을 다시 띄우는 일도 이 잠금 밖에서 한다. 무거운 검사 대기열이 길면 그동안 다른 평가가 모두 멈춘다.
 */
export async function withEvalLock<T>(
  label: string,
  work: () => Promise<T>,
  lock: string = EVAL_LOCK,
): Promise<T> {
  const release = await acquireLockInTurn(
    "평가",
    lock,
    () =>
      `슬롯 ${SLOT.name}, ${label}, ${new Date().toTimeString().slice(0, 5)} 시작, pid ${process.pid}, ${ROOT}`,
  );
  try {
    return await work();
  } finally {
    release();
  }
}
