import { type FakeHermesState, type Run } from "./state.ts";
import { createLifecycle, send, readBody } from "./lifecycle.ts";
import { createMcp } from "./mcp.ts";
import { createRunSubmission } from "./run-submission.ts";
import { type IncomingMessage, type ServerResponse } from "node:http";
import {
  RUN_STOP_PATH,
  RUN_STEER_PATH,
  RUN_RESOLVE_UNKNOWN_PATH,
  RUN_PATH,
  RUN_STATUS_PATH,
} from "./runtime-fixtures.ts";
import { acceptsSteer } from "./scenario-fixtures.ts";
/** 실행 경로를 처리한다. 접수는 `run-submission.ts` 에 맡기고, 접수한 실행의 조회, 중지, 끼우기, 잃은 실행 해제는 여기서 한다. */
export function createRunRoutes(
  state: FakeHermesState,
  {
    authorized,
    runNotFound,
    releaseHeldRun,
  }: ReturnType<typeof createLifecycle>,
  mcp: ReturnType<typeof createMcp>,
) {
  const submit = createRunSubmission(state, mcp);

  const stop = (response: ServerResponse, run: Run): void => {
    // v0.23 은 잃은 실행을 멈추지 못하고 409 로 답한다(`api_server_authority_runs.py` 의 `stop_run`).
    if (run.status === "unknown") {
      return send(response, 409, {
        error: { message: "unknown_execution", code: "unknown_execution" },
      });
    }
    run.status = "cancelled";
    // 운영 Hermes(2026-11-17 실측)는 중지한 실행에도 넣지 못한 steer 글을 `pending_steer` 로 돌려준다.
    if (run.steerSlot !== undefined && run.steerSlot.length > 0)
      run.pending_steer = run.steerSlot.join("\n");
    run.steerSlot = [];
    run.output = "";
    state.emptyUntilStopped.get(run.run_id)?.end();
    state.emptyUntilStopped.delete(run.run_id);
    state.stoppedRuns.push(run.run_id);
    if (state.heldRunId === run.run_id) releaseHeldRun();
    state.batchRuns.delete(run.run_id);
    return send(response, 200, { status: "stopping" });
  };

  const resolveUnknown = async (
    request: IncomingMessage,
    response: ServerResponse,
    run: Run,
  ): Promise<void> => {
    const body = JSON.parse(await readBody(request)) as {
      admission_id?: unknown;
      execution_generation?: unknown;
    };
    if (
      body.admission_id !== admissionOf(run.run_id) ||
      body.execution_generation !== 1
    ) {
      // 실제 Hermes 는 기록 번호나 세대가 어긋나면 409 를 준다(`api_server_authority_runs.py` 의 `_STORE_ERROR_STATUS`).
      return send(response, 409, {
        error: { message: "stale_generation", code: "stale_generation" },
      });
    }
    // 이미 해제한 같은 실행을 다시 보내도 200 이다. 해제한 실행은 결과가 interrupted 라 조회에서 cancelled 로 보인다.
    if (run.status === "unknown") run.status = "cancelled";
    state.resolvedRuns.push(run.run_id);
    return send(response, 200, {
      run_id: run.run_id,
      admission_id: admissionOf(run.run_id),
    });
  };

  const steer = async (
    request: IncomingMessage,
    response: ServerResponse,
    run: Run,
  ): Promise<void> => {
    const raw = await readBody(request);
    const body = (raw.length > 0 ? JSON.parse(raw) : {}) as Record<
      string,
      unknown
    >;
    // 실제 Hermes 는 `input`, `message`, `text` 중 처음으로 찬 글을 읽는다.
    const text = [body.input, body.message, body.text].find(
      (value): value is string =>
        typeof value === "string" && value.trim().length > 0,
    );
    if (text === undefined) {
      return send(response, 400, {
        error: {
          message: "steer input is empty",
          code: "invalid_steer_input",
        },
      });
    }
    if (run.status !== "running" || !acceptsSteer(run.input)) {
      return send(response, 409, {
        error: {
          message: `Run ${run.run_id} is not accepting steer`,
          code: "run_not_accepting_steer",
        },
      });
    }
    run.steerSlot = [...(run.steerSlot ?? []), text];
    state.steerInputs.push({ runId: run.run_id, input: text });
    return send(response, 200, {
      object: "hermes.run.steer",
      run_id: run.run_id,
      accepted: true,
    });
  };

  return async (
    request: IncomingMessage,
    response: ServerResponse,
    path: string,
  ): Promise<void> => {
    /** 경로가 가리킨 실행이다. key 가 틀리거나 모르는 실행이면 그 응답을 보내고 비워 돌려준다. */
    const findRun = ([, profile, runId]: RegExpExecArray): Run | undefined => {
      if (!authorized(request, profile!)) {
        send(response, 401, { error: "bad key for this profile" });
        return undefined;
      }
      const run = state.runs.get(runId!);
      if (!run) send(response, 404, runNotFound(runId!));
      return run;
    };

    if (request.method === "POST") {
      const stopMatch = RUN_STOP_PATH.exec(path);
      if (stopMatch) {
        const run = findRun(stopMatch);
        return run && stop(response, run);
      }
      const resolveMatch = RUN_RESOLVE_UNKNOWN_PATH.exec(path);
      if (resolveMatch) {
        const run = findRun(resolveMatch);
        return run && resolveUnknown(request, response, run);
      }
      const steerMatch = RUN_STEER_PATH.exec(path);
      if (steerMatch) {
        const run = findRun(steerMatch);
        return run && steer(request, response, run);
      }
      const submitMatch = RUN_PATH.exec(path);
      if (!submitMatch) return send(response, 404, { error: "not found" });
      const profile = submitMatch[1]!;
      if (!authorized(request, profile))
        return send(response, 401, { error: "bad key for this profile" });
      return submit(request, response, profile);
    }

    const statusMatch = RUN_STATUS_PATH.exec(path);
    if (!statusMatch) return send(response, 404, { error: "not found" });
    const run = findRun(statusMatch);
    return run && send(response, 200, sessionProjection(state, run));
  };
}

/** v0.23 의 실행 기록 번호다. 실행마다 하나이고 세대는 늘 1 이다. */
function admissionOf(runId: string): string {
  return `adm-${runId}`;
}

/**
 * v0.23.2 의 실행 조회 모양이다(`api_server_authority_runs.py` 의 `run_projection`). `error` 와 `pending_steer` 를 주지 않고
 * 기록 번호를 싣는다. 같은 session 에 잃은 실행이 있으면 뒤 실행은 `queued` 로 머문다.
 */
function sessionProjection(
  state: FakeHermesState,
  run: Run,
): Record<string, unknown> {
  const { error: _error, pending_steer: _pending, ...rest } = run;
  // 해제 전까지 뒤 실행은 끝나지 않는다. 대역의 사건 스트림이 상태를 completed 로 바꿨어도 대기로 답해, 해제가 빠지면 turn 이 끝나지 않게 한다.
  const runs = [...state.runs.values()];
  const blocked =
    run.status !== "cancelled" &&
    runs
      .slice(0, runs.indexOf(run))
      .some(
        (other) =>
          other.session_id === run.session_id && other.status === "unknown",
      );
  return {
    ...rest,
    object: "hermes.run",
    status: blocked
      ? "queued"
      : run.status === "interrupted"
        ? "cancelled"
        : run.status,
    admission_id: admissionOf(run.run_id),
    execution_generation: 1,
    pending_controls: [],
  };
}
