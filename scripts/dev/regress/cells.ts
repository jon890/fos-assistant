// 평가 결과를 칸(시나리오의 문항 하나)마다 세고, 실행 실패가 남은 반복을 멈출 일인지 정한다.
import type { EvalView, ItemUsage } from "../run-eval.ts";

/** 칸 하나(시나리오의 문항 하나)의 반복 결과다. */
export type Cell = {
  scenario: string;
  question: string;
  runs: number;
  passed: number;
  /** 실행이 실패해 답을 판정하지 않은 횟수다. `runs` 에는 들고 `passed` 에는 들지 않는다. 전 기록에는 없다 */
  errored?: number;
  failures: string[];
  elapsedMs: number;
  executions: number;
  toolCalls: number;
  inputTokens: number;
  outputTokens: number;
  models: string[];
};

/** 연이은 실행 실패를 세고, 남은 반복을 멈춰야 하면 그 까닭을 갖는다. */
export type FailureStreak = { count: number; stop: string | null };

/** `FAILED` 가 이만큼 연이어 나오면 멈춘다. 한도인 것을 알리지 못하고 `FAILED` 로 오는 실패도 있다. */
const STOP_STREAK = 3;

export const newStreak = (): FailureStreak => ({ count: 0, stop: null });

/** 다시 돌려도 같은 까닭으로 실패하는 제공자 쪽 오류 코드와 그 뜻이다. 한 번만 나와도 남은 반복을 멈춘다. */
export const PROVIDER_STOPS: Record<string, string> = {
  PROVIDER_BLOCKED: "모델 제공자의 계정이 모두 막혀",
  MODEL_QUOTA_EXHAUSTED: "고른 모델의 사용 한도가 차서",
};

/** 문항 한 번의 실행 오류 코드를 연이은 실패에 더한다. `errored` 가 거짓이면 연이음이 끊긴다. */
export function trackFailure(
  streak: FailureStreak,
  codes: string[],
  errored: boolean,
): void {
  const failed = codes.some((code) =>
    ["FAILED", "RUN_FAILED", "HERMES_RUN_FAILED"].includes(code),
  );
  streak.count = errored && failed ? streak.count + 1 : 0;
  const providerStop = codes.find((code) => code in PROVIDER_STOPS);
  if (providerStop)
    streak.stop ??= `${PROVIDER_STOPS[providerStop]}(${providerStop}) 멈췄다`;
  else if (streak.count >= STOP_STREAK)
    streak.stop ??=
      "실행이 연이어 실패해 멈췄다. 모델 제공자의 한도와 상태를 먼저 확인한다";
}

/** 답이 틀린 횟수다. 실행이 실패한 횟수는 넣지 않는다. */
export const wrongCount = (cell: Cell) =>
  cell.runs - cell.passed - (cell.errored ?? 0);

export const executionFailure = (codes: string[]) =>
  `실행 실패(${codes.join(", ")})`;

/** 판정 결과 없이 실패를 적을 칸이다. `failure` 를 주면 한 번 돈 실패 칸이다. */
export function emptyCell(
  scenario: string,
  question: string,
  failure?: string,
): Cell {
  return {
    scenario,
    question,
    runs: failure ? 1 : 0,
    passed: 0,
    failures: failure ? [failure] : [],
    elapsedMs: 0,
    executions: 0,
    toolCalls: 0,
    inputTokens: 0,
    outputTokens: 0,
    models: [],
  };
}

export const cellKey = (cell: { scenario: string; question: string }) =>
  `${cell.scenario}/${cell.question}`;

/** 평가 한 번의 문항들을 칸에 더한다. 건너뛴 문항은 세지 않는다. */
export function addEval(
  cells: Map<string, Cell>,
  scenario: string,
  view: Pick<EvalView, "items">,
  streak: FailureStreak = newStreak(),
  pinned = false,
): void {
  for (const item of view.items) {
    if (item.status === "SKIPPED") continue;
    const key = cellKey({ scenario, question: item.question });
    const cell = cells.get(key) ?? {
      scenario,
      question: item.question,
      runs: 0,
      passed: 0,
      failures: [],
      elapsedMs: 0,
      executions: 0,
      toolCalls: 0,
      inputTokens: 0,
      outputTokens: 0,
      models: [],
    };
    cell.runs += 1;
    const codes = [...(item.usage?.errorCodes ?? [])];
    // 고정 모델의 근거가 없으면 서버가 실행 오류 코드를 주지 않아도 판정에서 뺀다.
    const unjudged =
      ["RUN_FAILED", "BUSY"].includes(item.reasonCode!) ||
      (pinned && ["MODEL_MISMATCH", "JUDGE_FAILED"].includes(item.reasonCode!));
    if (codes.length === 0 && unjudged) codes.push(item.reasonCode!);
    // 서버가 답을 판정한 문항(자식 실행만 실패)은 한도일 수 있는 코드일 때만 실행 실패다. 그 밖은 답이 틀린 것이다
    const judged = item.failures.length > 0 && !unjudged;
    const errored =
      item.status !== "PASSED" &&
      codes.length > 0 &&
      (!judged || codes.some((c) => c === "FAILED" || c in PROVIDER_STOPS));
    trackFailure(streak, codes, errored);
    if (item.status === "PASSED") cell.passed += 1;
    else if (errored) {
      cell.errored = (cell.errored ?? 0) + 1;
      cell.failures.push(
        [
          executionFailure(codes),
          ...(judged ? [`판정 ${item.failures.join(", ")}`] : []),
          // 평가 환경이 끊긴 것처럼 서버가 따로 가른 까닭이 실행 오류 코드에 가려지지 않게 함께 남긴다
          ...(!judged &&
          item.reasonCode &&
          item.reasonCode !== "RUN_FAILED" &&
          !codes.includes(item.reasonCode)
            ? [`까닭 ${item.reasonCode}`]
            : []),
        ].join(", "),
      );
    } else {
      const reason =
        item.failures.length > 0
          ? item.failures.join(", ")
          : (item.reasonCode ?? item.status);
      cell.failures.push(
        codes.length > 0 ? `${reason}, 실행 오류(${codes.join(", ")})` : reason,
      );
    }
    cell.elapsedMs += item.elapsedMs;
    const usage: ItemUsage | null | undefined = item.usage;
    if (usage) {
      cell.executions += usage.executions;
      cell.toolCalls += usage.toolCalls;
      cell.inputTokens += usage.inputTokens;
      cell.outputTokens += usage.outputTokens;
      for (const served of usage.served ?? []) {
        if (!served) continue;
        const model = [served.provider, served.model].filter(Boolean).join("/");
        if (model && !cell.models.includes(model)) cell.models.push(model);
      }
    }
    cells.set(key, cell);
  }
}
