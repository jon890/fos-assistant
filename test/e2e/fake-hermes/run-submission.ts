import { type FakeHermesState } from "./state.ts";
import { send, readBody, shortId } from "./lifecycle.ts";
import { createMcp } from "./mcp.ts";
import { createRunAnswer } from "./run-answer.ts";
import {
  type SubmittedRun,
  submittedImages,
  submittedText,
} from "./run-input.ts";
import { type IncomingMessage, type ServerResponse } from "node:http";
import {
  RATE_LIMITED,
  FAKE_USAGE,
  DEFAULT_RUNTIME,
} from "./runtime-fixtures.ts";
import {
  splitArtifactPreamble,
  ROOM_SUMMARY_MARK,
  STARTER_MARK,
  PROACTIVE_CHECK_CALL,
  defaultProactiveOutput,
  DEFAULT_PROACTIVE_TOOLS,
  actualModelFor,
  SESSION_MODEL_PROBE,
  judgeVerdictFor,
} from "./scenario-fixtures.ts";
/** 실행을 접수한다. 거절과 실패, 붙잡기를 정하고 받은 요청과 실행을 상태에 남긴다. */
export function createRunSubmission(
  state: FakeHermesState,
  mcp: ReturnType<typeof createMcp>,
) {
  const { callTools, composeOutput } = createRunAnswer(state, mcp);

  /** 접수는 되지만 모델을 부르지 못해 실패하는 실행의 오류 글이다. 돌 수 있으면 비어 있다. */
  const startError = ({ provider, model }: SubmittedRun) => {
    if (provider === undefined) return undefined;
    // 실제 Hermes 는 provider 만 받으면 config 의 모델 문자열을 그대로 써서 실패한다.
    if (model === undefined)
      return "No LLM provider configured. Run `hermes model` to select a provider.";
    // 그 provider 의 계정이 전부 막힌 상태다. 접수는 되고 나중에 failed 로 바뀐다.
    return state.blockedProviders.get(provider);
  };

  /** 보류 중인 묶음에 실행을 더하고, 나란히 돈 수의 최댓값을 남긴다. */
  const joinBatch = (runId: string, profile: string) => {
    state.batchRuns.set(runId, profile);
    state.maxTotalConcurrency = Math.max(
      state.maxTotalConcurrency,
      state.batchRuns.size,
    );
    const sameProfile = [...state.batchRuns.values()].filter(
      (name) => name === profile,
    ).length;
    state.maxProfileConcurrency.set(
      profile,
      Math.max(state.maxProfileConcurrency.get(profile) ?? 0, sameProfile),
    );
  };

  return async (
    request: IncomingMessage,
    response: ServerResponse,
    profile: string,
  ): Promise<void> => {
    const raw = await readBody(request);
    const submitted = (raw.length > 0 ? JSON.parse(raw) : {}) as SubmittedRun;
    if (submitted.session_id?.startsWith("mid-turn-judge-")) {
      // 답 중 판단은 대화 실행을 관찰하는 검사와 분리한다.
      const judgeInput = submittedText(submitted.input);
      state.judgeInputs.push(judgeInput);
      const judged = judgeVerdictFor(judgeInput);
      const judgeRunId = `run_${shortId()}`;
      state.runs.set(judgeRunId, {
        run_id: judgeRunId,
        status: judged === undefined ? "failed" : "completed",
        session_id: submitted.session_id ?? `sess_${shortId()}`,
        model: submitted.model ?? profile,
        provider: submitted.provider ?? null,
        ...(judged === undefined ? { error: "judge failed for the test" } : {}),
        output: judged ?? "",
        input: judgeInput,
        interruptEvents: false,
        usage: FAKE_USAGE,
      });
      return send(response, 200, { run_id: judgeRunId, status: "queued" });
    }
    state.submitCount += 1;
    // 한도에 닿은 gateway 는 본문을 읽기 전에 거절한다. 실행을 만들지 않는다.
    if (state.busy) return send(response, 429, RATE_LIMITED);

    const {
      folder: artifactFolder,
      conversationId,
      rest: input,
    } = splitArtifactPreamble(submittedText(submitted.input));
    // 추천을 만드는 실행은 Control Plane 이 새 대화 화면을 열 때마다, 어제 대화를 요약하는 실행은 검사 도중 자정을
    // 넘기면 끼어든다. 대화 실행을 관찰하려는 검사가 그 실행에 흔들리지 않도록 「마지막 제출」 기록을 덮어쓰지 않고
    // `holdNextRun` 도 가져가지 않는다.
    const sideRun =
      input.startsWith(STARTER_MARK) || input.startsWith(ROOM_SUMMARY_MARK);
    if (!sideRun) {
      state.lastSubmittedInstructions = submitted.instructions;
      // 되돌려 받는 쪽은 원문을 본다. 결과물 폴더 단락이 붙었는지 검사가 이것으로 안다.
      state.lastSubmittedInput = submittedText(submitted.input);
      state.lastSubmittedImages = submittedImages(submitted.input);
    }
    const tools = await callTools({
      profile,
      input,
      sessionId: submitted.session_id,
      artifactFolder,
      conversationId,
    });
    if (!sideRun) {
      state.lastSubmittedRuntime = {
        provider: submitted.provider,
        model: submitted.model,
        reasoningEffort: submitted.model_options?.reasoning?.effort,
      };
    }
    const runId = `run_${shortId()}`;
    const sessionId = submitted.session_id ?? `sess_${shortId()}`;

    const error = startError(submitted);
    if (error !== undefined) {
      state.runs.set(runId, {
        run_id: runId,
        status: "failed",
        session_id: sessionId,
        model: submitted.model ?? profile,
        provider: submitted.provider ?? null,
        error,
        output: "",
        input,
        interruptEvents: false,
        usage: FAKE_USAGE,
      });
      return send(response, 200, { run_id: runId, status: "queued" });
    }
    // 살펴보기 실행은 넣어 둔 각본 하나를 가져간다. 각본이 없으면 기본 답을 준다.
    const proactiveRun = !sideRun && input.includes(PROACTIVE_CHECK_CALL);
    const script = proactiveRun ? state.proactiveScript : undefined;
    if (proactiveRun) {
      state.proactiveScript = undefined;
      state.proactiveInputs.push({
        profile,
        input: submittedText(submitted.input),
      });
    }
    const output = composeOutput({
      profile,
      input,
      sessionId: submitted.session_id,
      instructions: submitted.instructions,
      proactiveOutput: proactiveRun
        ? (script?.output ?? defaultProactiveOutput())
        : undefined,
      toolOutput: tools.output,
    });
    if (!sideRun) state.lastSubmittedOutput = output;
    const heldByNext =
      state.holdNextRun &&
      !sideRun &&
      (state.holdNextRunInput === undefined ||
        input.startsWith(state.holdNextRunInput));
    if (heldByNext) state.holdNextRun = false;
    const held = heldByNext || script?.hold === true;
    const heldByBatch =
      !held &&
      !sideRun &&
      state.batchRunPrefix !== undefined &&
      input.startsWith(state.batchRunPrefix);
    const running = held || heldByBatch || state.outsideToolInputs.has(input);
    if (!running)
      await mcp.reportModelCalls(
        profile,
        sessionId,
        runId,
        tools.connectorCalls.length > 0 ? 2 : 1,
      );
    state.runs.set(runId, {
      run_id: runId,
      status: running ? "running" : "completed",
      session_id: sessionId,
      // 실제 Hermes 와 같이 요청 본문의 값을 그대로 되돌려 준다. 실제로 돈 모델이 아니다.
      model: submitted.model ?? profile,
      output,
      input,
      provider: submitted.provider ?? null,
      interruptEvents: input === "스트림 중단 검사",
      usage: FAKE_USAGE,
      connectorCalls: tools.connectorCalls,
      outsideTool: state.outsideToolInputs.has(input),
      proactive: proactiveRun
        ? {
            tools:
              script === undefined
                ? DEFAULT_PROACTIVE_TOOLS
                : (script.tools ?? []),
            gate:
              script?.waitBeforeEvents === true
                ? state.proactiveGate
                : undefined,
          }
        : undefined,
    });
    // 실제로 돈 모델은 세션 행과 v0.21.5 실행 조회의 runtime 에 남는다.
    // provider 와 모델을 빼고 온 실행은 profile 의 기본값으로 돈다.
    const served = {
      model: actualModelFor(input, submitted.model ?? DEFAULT_RUNTIME.model),
      provider:
        input === SESSION_MODEL_PROBE
          ? "nvidia"
          : (submitted.provider ?? DEFAULT_RUNTIME.provider),
    };
    state.sessions.set(sessionId, served);
    const stored = state.runs.get(runId);
    if (stored)
      stored.runtime = {
        provider: served.provider,
        model: served.model,
        route_source: "global",
      };
    if (held) {
      state.heldRunId = runId;
      state.heldRunWaiter?.();
    }
    if (heldByBatch) joinBatch(runId, profile);
    return send(response, 200, { run_id: runId, status: "queued" });
  };
}
