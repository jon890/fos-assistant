import { type FakeHermesState, type ConnectorCall } from "./state.ts";
import { createMcp } from "./mcp.ts";
import {
  ARTIFACT_PROBE,
  lastParagraph,
  IMAGE_GENERATE_PROBE,
  IMAGE_GENERATE_TITLE,
  IMAGE_GENERATE_PROMPT,
  ONE_PIXEL_PNG,
  writeArtifactDraft,
  ARTIFACT_SAME_NAME_PROBE,
  writeSameNameArtifacts,
  ARTIFACT_WRITE_PROBE,
  SUBAGENT_MEMORY_PROBE,
  MEMORY_READ_PROBE,
  FOLLOW_UP_PROPOSE_PROBE,
  FILE_SPACE_PUT_PROBE,
  FILE_SPACE_READ_PROBE,
  FILE_SPACE_TITLE,
  FILE_SPACE_FACT,
  CONNECTOR_TOOL_PROBE,
  withoutAskGuide,
  withoutTurnDate,
  withoutTaskStepsGuide,
  withoutOpenWork,
  withoutAssistantName,
  withoutDelegationTargets,
  withoutResponseGuide,
  specialOutputFor,
  ASK_AGAIN_MARK,
  EMPTY_ANSWER_TWICE_PROBE,
} from "./scenario-fixtures.ts";
/**
 * 실행을 받은 모델의 역할이다. 입력에 맞는 도구를 부르고 답 글을 정한다.
 *
 * <p>검사 입력을 더할 때 고치는 자리다. 실행을 접수하고 기록하는 규칙은 `run-submission.ts` 가 갖는다.
 */
export function createRunAnswer(
  state: FakeHermesState,
  {
    writeArtifactViaMcp,
    uploadGeneratedImage,
    registerSubagent,
    readMemoryViaMcp,
    callControlPlaneToolViaMcp,
    judgeConnectorCalls,
  }: ReturnType<typeof createMcp>,
) {
  /** 가계부 HTML 을 결과물 폴더에 쓰고 「내 파일」 에 넣는다. 넣기 결과의 text 를 돌려준다. */
  const putFileSpaceViaMcp = async (
    conversationId: string,
    sessionId: string | undefined,
  ): Promise<string> => {
    const html = `<!doctype html><title>${FILE_SPACE_TITLE}</title><h1>${FILE_SPACE_TITLE}</h1><p>${FILE_SPACE_FACT}</p>`;
    await callControlPlaneToolViaMcp(
      "artifact_write",
      {
        conversation_id: conversationId,
        path: "budget/index.html",
        content: html,
      },
      sessionId,
    );
    return callControlPlaneToolViaMcp(
      "file_space_put",
      { path: "budget/index.html", title: FILE_SPACE_TITLE },
      sessionId,
    );
  };

  /** 낱말로 찾아 첫 link 를 읽는다. 찾지 못하면 찾기 결과의 text 를 돌려준다. */
  const readFileSpaceViaMcp = async (
    query: string,
    sessionId: string | undefined,
  ): Promise<string> => {
    const found = await callControlPlaneToolViaMcp(
      "file_space_search",
      { query },
      sessionId,
    );
    const link = /\/files\?item=\d+/.exec(found)?.[0];
    return link === undefined
      ? found
      : callControlPlaneToolViaMcp("file_space_read", { link }, sessionId);
  };

  /** 입력이 정한 도구를 부른다. `output` 은 답이 될 도구 결과이고, 답으로 쓸 결과가 없으면 비어 있다. */
  const callTools = async ({
    profile,
    input,
    sessionId,
    artifactFolder,
    conversationId,
  }: {
    profile: string;
    input: string;
    sessionId: string | undefined;
    artifactFolder: string | undefined;
    conversationId: string | undefined;
  }): Promise<{
    output: string | undefined;
    connectorCalls: ConnectorCall[];
  }> => {
    if (lastParagraph(input) === ARTIFACT_PROBE && artifactFolder !== undefined)
      writeArtifactDraft(artifactFolder);
    if (
      lastParagraph(input) === ARTIFACT_SAME_NAME_PROBE &&
      artifactFolder !== undefined
    )
      writeSameNameArtifacts(artifactFolder);
    if (
      lastParagraph(input) === ARTIFACT_WRITE_PROBE &&
      conversationId !== undefined
    )
      await writeArtifactViaMcp(conversationId, sessionId);
    if (lastParagraph(input) === IMAGE_GENERATE_PROBE) {
      await uploadGeneratedImage(
        sessionId,
        IMAGE_GENERATE_TITLE,
        IMAGE_GENERATE_PROMPT,
        ONE_PIXEL_PNG,
      );
    }
    const registeredChild = input.startsWith(SUBAGENT_MEMORY_PROBE)
      ? await registerSubagent(sessionId)
      : undefined;
    const memoryReadPrefix = `${MEMORY_READ_PROBE} `;
    const memoryReadOutput = input.startsWith(memoryReadPrefix)
      ? await readMemoryViaMcp(
          Number(input.slice(memoryReadPrefix.length)),
          sessionId,
        )
      : undefined;
    const followUpProposePrefix = `${FOLLOW_UP_PROPOSE_PROBE} `;
    const followUpProposeOutput = input.startsWith(followUpProposePrefix)
      ? await callControlPlaneToolViaMcp(
          "follow_up_propose",
          JSON.parse(input.slice(followUpProposePrefix.length)) as Record<
            string,
            unknown
          >,
          sessionId,
        )
      : undefined;
    const fileSpaceOutput =
      lastParagraph(input) === FILE_SPACE_PUT_PROBE &&
      conversationId !== undefined
        ? await putFileSpaceViaMcp(conversationId, sessionId)
        : input.startsWith(`${FILE_SPACE_READ_PROBE} `)
          ? await readFileSpaceViaMcp(
              input.slice(FILE_SPACE_READ_PROBE.length + 1),
              sessionId,
            )
          : undefined;
    const rememberCall = state.memoryRememberCalls.get(input);
    const rememberOutput =
      rememberCall !== undefined
        ? await callControlPlaneToolViaMcp(
            "memory_remember",
            rememberCall,
            sessionId,
          )
        : undefined;
    const connectorCalls: ConnectorCall[] = [];
    const connectorOutput = input.startsWith(CONNECTOR_TOOL_PROBE)
      ? await judgeConnectorCalls(
          profile,
          state.profiles.get(profile)?.MCP_FOS_ASSISTANT_API_KEY,
          sessionId,
          input
            .split("\n")
            .slice(1)
            .map((line) => line.trim())
            .filter((line) => line.length > 0),
          `connector-call-${state.submitCount}`,
          connectorCalls,
        )
      : undefined;
    return {
      output:
        memoryReadOutput ??
        followUpProposeOutput ??
        fileSpaceOutput ??
        rememberOutput ??
        connectorOutput ??
        (registeredChild === undefined
          ? undefined
          : `하위 에이전트 session: ${registeredChild}`),
      connectorCalls,
    };
  };

  /** 답 글을 정한다. 정해 둔 답이 없으면 받은 지침과 입력을 되돌려 준다. */
  const composeOutput = ({
    profile,
    input,
    sessionId,
    instructions,
    proactiveOutput,
    toolOutput,
  }: {
    profile: string;
    input: string;
    sessionId: string | undefined;
    instructions: string | undefined;
    proactiveOutput: string | undefined;
    toolOutput: string | undefined;
  }): string => {
    const echoed = withoutAssistantName(
      withoutDelegationTargets(
        withoutAskGuide(
          withoutResponseGuide(
            withoutTaskStepsGuide(
              withoutOpenWork(withoutTurnDate(instructions ?? "")),
            ),
          ),
        ),
      ),
    );
    const instructionsEcho =
      echoed.length > 0 ? ` [instructions: ${echoed}]` : "";
    // 다시 묻는 run 은 같은 세션의 앞 run 이 「빈 답 두 번」 이면 다시 빈 답이다
    const askedAgainEmpty =
      input.startsWith(ASK_AGAIN_MARK) &&
      sessionId !== undefined &&
      [...state.runs.values()]
        .filter((run) => run.session_id === sessionId)
        .at(-1)?.input === EMPTY_ANSWER_TWICE_PROBE
        ? " "
        : undefined;
    return (
      askedAgainEmpty ??
      proactiveOutput ??
      toolOutput ??
      state.scripts.get(input)?.output ??
      specialOutputFor(input) ??
      `[${state.who} on profile ${profile}]${instructionsEcho} ${input}`
    );
  };

  return { callTools, composeOutput };
}
