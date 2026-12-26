// 평가를 같은 슬롯에서는 한 건씩, 이 머신 전체에서는 정한 자리 수까지 함께 돌게 줄을 세운다.
import { join } from "node:path";

import { acquireLockInTurn } from "../../../infra/local/local-stack.ts";
import {
  EVAL_LOCK_ROOT,
  EVAL_SEATS,
  SLOT,
  SOURCE_ROOT as ROOT,
} from "../../../infra/local/shared/config.ts";

/**
 * 평가 한 건을 돌린다. 같은 슬롯의 앞 평가가 끝나기를 기다린 뒤, 이 머신의 자리(EVAL_SEATS) 하나가 비기를 기다린다.
 * 모두 슬롯을 먼저 잡고 자리를 나중에 잡는다. 자리를 쥔 쪽은 더 기다릴 잠금이 없어 서로 기다리는 일이 없고,
 * 같은 슬롯의 차례를 기다리는 평가가 자리를 차지해 다른 슬롯을 막는 일도 없다.
 * 반복 사이의 쉬는 시간과 사람 단계에는 잡지 않는다. 수십 분을 쥐면 다른 작업의 평가가 자리를 얻지 못한다.
 * 스택을 다시 띄우는 일도 이 잠금 밖에서 한다. 무거운 검사 대기열이 길면 그동안 자리가 묶인다.
 */
export async function withEvalLock<T>(
  label: string,
  work: () => Promise<T>,
  root: string = EVAL_LOCK_ROOT,
  slot: string = SLOT.name,
): Promise<T> {
  const holder = () =>
    `슬롯 ${slot}, ${label}, ${new Date().toTimeString().slice(0, 5)} 부터, pid ${process.pid}, ${ROOT}`;
  const releaseSlot = await acquireLockInTurn(
    `슬롯 ${slot} 의 평가`,
    join(root, `slot-${slot}.lock`),
    holder,
  );
  try {
    const releaseSeat = await acquireLockInTurn(
      `이 머신의 평가 자리 ${EVAL_SEATS}개의`,
      join(root, "seat.lock"),
      holder,
      EVAL_SEATS,
    );
    try {
      return await work();
    } finally {
      releaseSeat();
    }
  } finally {
    releaseSlot();
  }
}
