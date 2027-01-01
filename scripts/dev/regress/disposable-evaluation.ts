// 폐기 전용 슬롯의 평가 클라이언트다. 슬롯의 생성, 인증, 폐기는 검증한 드라이버만 맡는다.
// 일반 로컬 스택의 API 주소나 인증 환경을 읽지 않는다.
import {
  adminIdOf,
  evalView,
  receiptView,
  type EvalRequest,
  type EvalView,
} from "../run-eval.ts";
import {
  EvalJournal,
  fingerprint,
  type ReceiptKey,
} from "../run-eval-journal.ts";
import type { ModelPin } from "./evaluation.ts";

export type DisposableClosure = {
  kind: "EVAL_CLEANED";
  requestId: string;
  runId: string;
};

export type DisposableDriver = {
  // 번호는 이미 전용 보관함에 기록되었다. 다른 자원을 열거나 재사용하지 않는다.
  prepare(
    generation: string,
  ): Promise<{ request: EvalRequest; adminId: number }>;
  // 같은 세대의 시작 권한을 디스크에 남긴 뒤 돌려준다.
  authorize(generation: string): Promise<void>;
  // 시작 여부가 모호할 때는 조회만 한다. 주소/세대를 추정하지 않는다.
  inspect(generation: string): Promise<{
    closure?: DisposableClosure;
    request?: EvalRequest;
    adminId?: number;
  }>;
  // 슬롯 자체의 정확한 접수와 자원 소유권을 다시 확인해 폐기하고, 닫힌 기록을 남긴다.
  close(generation: string): Promise<void>;
};

export type DisposableRound = { bundleId: string; pin: ModelPin };

export class DisposablePendingError extends Error {
  constructor(cause?: unknown) {
    super(
      "폐기 전용 평가의 접수나 정리를 확인하지 못했다. 새 평가를 시작하지 않는다.",
      { cause },
    );
  }
}

function closed(
  key: ReceiptKey,
  observation: ReturnType<EvalJournal["observation"]>,
  closure?: DisposableClosure,
): boolean {
  return (
    observation?.status === 202 &&
    closure?.kind === "EVAL_CLEANED" &&
    closure.requestId === key.requestId &&
    closure.runId === observation.publicId
  );
}

/** 새 배치는 이전 세대가 정확히 닫혔을 때만 시작한다. 중단된 배치 복구는 GET 이며 새 결과로 세지 않는다. */
export async function runDisposableEvaluations(
  journal: EvalJournal,
  driver: DisposableDriver,
  rounds: readonly DisposableRound[],
  watch: (view: EvalView) => Promise<void>,
  wait: () => Promise<unknown>,
  maxWaitMs: number,
  completed: (view: EvalView) => Promise<void> = async () => {},
): Promise<EvalView[]> {
  try {
    if (!Number.isFinite(maxWaitMs) || maxWaitMs <= 0) throw new Error();
    let previous = journal.latest();
    if (previous) {
      const state = await driver.inspect(previous.requestId);
      const observation = journal.observation(previous);
      if (!closed(previous, observation, state.closure)) {
        if (
          state.request &&
          (await adminIdOf(state.request)) === state.adminId
        ) {
          const receipt = await receiptView(state.request, previous);
          if (!observation || observation.publicId === receipt.publicId)
            await watch(receipt);
        }
        throw new Error();
      }
    }
    const results: EvalView[] = [];
    for (const { bundleId, pin } of rounds) {
      const body = { bundles: [bundleId], ...pin };
      const key = journal.claim(previous, fingerprint(body));
      const { request, adminId } = await driver.prepare(key.requestId);
      if ((await adminIdOf(request)) !== adminId) throw new Error();
      await driver.authorize(key.requestId);
      const started = await request("POST", "/api/v1/admin/quality/evals", {
        ...body,
        requestId: key.requestId,
        expectedAdminId: adminId,
      });
      if (started.status !== 202 && started.status !== 200) throw new Error();
      const first = await evalView(started);
      const observation = {
        status: started.status as 202 | 200,
        publicId: first.publicId,
      };
      journal.rememberObservation(key, observation);
      // 200 은 앞서 돌고 있던 평가에 붙은 접수일 수 있다. 새 회차로 세거나 폐기하지 않는다.
      if (observation.status !== 202) throw new Error();
      const deadline = Date.now() + maxWaitMs;
      let view: EvalView;
      do {
        if (Date.now() >= deadline) throw new Error();
        view = await receiptView(request, key);
        if (view.publicId !== observation.publicId) throw new Error();
        await watch(view);
        if (view.status === "RUNNING" || !view.cleaned) await wait();
      } while (view.status === "RUNNING" || !view.cleaned);
      await driver.close(key.requestId);
      const state = await driver.inspect(key.requestId);
      if (!closed(key, observation, state.closure)) throw new Error();
      // 뒤 회차가 끊겨도 이미 닫힌 회차의 기록을 호출자가 남길 수 있다.
      await completed(view);
      results.push(view);
      previous = key;
    }
    return results;
  } catch (cause) {
    throw new DisposablePendingError(cause);
  }
}
