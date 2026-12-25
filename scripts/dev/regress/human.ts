// 사람 계정 칸을 돈다. 본인 대화로 글을 보내고, 사람이 할 단계를 묻고 기다린 뒤 본인 대화 판정으로 센다.
import type { createInterface } from "node:readline/promises";

import { BASE_URL, call } from "../../../infra/local/shared/api.ts";
import {
  emptyCell,
  executionFailure,
  PROVIDER_STOPS,
  trackFailure,
  type Cell,
  type FailureStreak,
} from "./cells.ts";
import { RegressError } from "./error.ts";
import type { RunRecord } from "./record.ts";
import { withRequestBlock } from "./request-block.ts";
import type { Scenario } from "./scenario.ts";

/** 사람 계정 실행기의 대화 한 차례 상한이다. 서버의 사람 기다림 실행 한도(5분)보다 넉넉히 둔다. */
const HUMAN_TURN_TIMEOUT_MS = 10 * 60_000;

/** 대화 보내기 응답에서 실행이 실패했다고 알려 주는 오류 코드다. */
const RUN_ERROR_CODES = new Set([
  ...Object.keys(PROVIDER_STOPS),
  "HERMES_RUN_FAILED",
  "HERMES_RUN_TIMEOUT",
  "HERMES_BUSY",
  "HERMES_UNAVAILABLE",
]);

class ExecutionFailed extends Error {
  code: string;
  constructor(code: string) {
    super(code);
    this.code = code;
  }
}

/**
 * 사람 계정 칸 하나를 돈다. 관리자 본인 계정으로 차례 글을 보내고, 사람 단계(로그인 값, 2차 인증, 결제 비밀번호)는
 * 멈춰서 사람이 로컬 web 에서 마치기를 기다린 뒤 본인 대화 판정 API 로 판정한다. 결제 비밀번호와 최종 결제 승인은 사람이 직접 한다.
 * 문항의 첫 글은 대화 번호 없이 보내므로 서버가 그 계정의 기본 대화로 보낸다. 새 대화를 만들지 않아
 * 앞 문항과 앞 반복의 글과 답이 뒤 문항에도 보인다.
 */
export async function runHuman(
  token: string,
  scenario: Scenario,
  round: number,
  repeat: number,
  prompt: ReturnType<typeof createInterface>,
  cells: Map<string, Cell>,
  streak: FailureStreak,
  record: RunRecord,
): Promise<string[]> {
  console.error(
    `[${scenario.name} ${round}/${repeat}] 사람이 할 단계:\n${scenario.humanSteps.map((step) => `  - ${step}`).join("\n")}`,
  );
  console.error(
    "이 확인이 보내는 글은 로그인한 계정의 기본 대화에 남고, 앞 문항의 답이 뒤 문항에도 보인다. 원하지 않으면 Ctrl+C 로 멈춘다.",
  );
  await prompt.question("시작 전에 할 단계를 마쳤으면 Enter 를 누른다: ");
  return withRequestBlock(scenario, round, record, async () => {
    const left = await askHuman(token, scenario, round, prompt, cells, streak);
    if (scenario.blockRequests.length > 0)
      await prompt.question(
        "비서가 하던 일이 모두 멈췄으면 Enter 를 누른다. 누르면 브라우저를 끄고 요청 막기를 끈다: ",
      );
    return left;
  });
}

/** 사람 계정 칸의 문항을 차례로 보내고 판정한다. 멈춰서 돌지 못한 문항을 돌려준다. */
async function askHuman(
  token: string,
  scenario: Scenario,
  round: number,
  prompt: ReturnType<typeof createInterface>,
  cells: Map<string, Cell>,
  streak: FailureStreak,
): Promise<string[]> {
  for (const [index, question] of scenario.questions.entries()) {
    if (streak.stop)
      return scenario.questions
        .slice(index)
        .map(
          (left) =>
            `${scenario.name}/${left.id}: ${round}번째 반복을 못 돌았다`,
        );
    const key = `${scenario.name}/${question.id}`;
    const cell = cells.get(key) ?? emptyCell(scenario.name, question.id);
    const since = new Date().toISOString();
    const started = Date.now();
    cell.runs += 1;
    try {
      let conversationId: string | undefined;
      for (const text of question.turns) {
        const response = await fetch(`${BASE_URL}/api/v1/chat/messages`, {
          method: "POST",
          headers: {
            Authorization: `Bearer ${token}`,
            "Content-Type": "application/json",
          },
          body: JSON.stringify({
            text,
            ...(conversationId ? { conversationId } : {}),
          }),
          signal: AbortSignal.timeout(HUMAN_TURN_TIMEOUT_MS),
        });
        if (!response.ok) {
          const { code } = (await response.json().catch(() => ({}))) as {
            code?: string;
          };
          if (code && RUN_ERROR_CODES.has(code))
            throw new ExecutionFailed(code);
          throw new RegressError(`글을 보내지 못했다: HTTP ${response.status}`);
        }
        conversationId = ((await response.json()) as { conversationId: string })
          .conversationId;
      }
      await prompt.question(
        `[${key}] 로컬 web 의 대화에서 카드와 사람 단계를 마치고, 이어 간 일이 끝나면 Enter 를 누른다(결제 비밀번호와 최종 결제 승인은 사람만 한다): `,
      );
      const judged = await call(token, "POST", "/admin/quality/self-judge", {
        conversation: conversationId,
        since,
        expect: question.expect,
      });
      if (judged.status === 404)
        throw new RegressError(
          "본인 대화 판정이 꺼져 있다. local-stack up 으로 띄운 스택에서 돌린다",
        );
      if (!judged.ok)
        throw new RegressError(`판정하지 못했다: HTTP ${judged.status}`);
      const verdict = (await judged.json()) as {
        passed: boolean;
        failures: string[];
      };
      trackFailure(streak, [], false);
      if (verdict.passed) cell.passed += 1;
      else cell.failures.push(verdict.failures.join(", ") || "RULES");
    } catch (error) {
      if (error instanceof ExecutionFailed) {
        trackFailure(streak, [error.code], true);
        cell.errored = (cell.errored ?? 0) + 1;
        cell.failures.push(executionFailure([error.code]));
      } else cell.failures.push((error as Error).message.split("\n")[0]);
    }
    cell.elapsedMs += Date.now() - started;
    cells.set(key, cell);
  }
  return [];
}
