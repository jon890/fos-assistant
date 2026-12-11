/**
 * 비서가 「내 파일」 에 넣은 가계부를 새 대화에서 찾고 읽어 그 내용으로 답하는 차례를 실제 대화 turn 으로 본다(file-space-read 스펙 REQ1, REQ7).
 *
 * <p>가짜 Hermes 가 첫 대화에서 `artifact_write` 와 `file_space_put` 으로 가계부 HTML 을 넣고, 새 대화에서 `file_space_search` 로 받은 link 로
 * `file_space_read` 를 부른다. 읽기와 찾기는 요청자 혼자 쓰는 에이전트에서만 되므로 아빠가 주인인 비공개 에이전트로 등록한다. 모델이 실제로 이 차례를
 * 고르는지는 품질 묶음 `file-space-read` 가 본다.
 */
import {
  call,
  expect,
  expectStatus,
  fail,
  seedConversation,
  step,
  type Context,
  type Scenario,
} from "../harness.ts";
import {
  FILE_SPACE_FACT,
  FILE_SPACE_PUT_PROBE,
  FILE_SPACE_READ_PROBE,
  FILE_SPACE_TITLE,
} from "../fake-hermes.ts";

export const FILE_SPACE_READ_PROFILE = "file-space-read-mcp";

const AGENT_CODE = "file-space-read-mcp";

type Turn = { conversationId: string; assistantText: string };

async function send(
  context: Context,
  text: string,
  conversationId?: string,
): Promise<Turn> {
  return expectStatus(
    await call(context, "/chat/messages", {
      method: "POST",
      token: context.tokens.dad,
      // 새 대화는 기본 비서로만 열리므로 이 에이전트와의 지난 대화를 만들어 보낸다(스펙 assistant-hub REQ4).
      body: {
        conversationId:
          conversationId ??
          (await seedConversation(context, context.tokens.dad, AGENT_CODE)),
        text,
      },
    }),
    200,
    "내 파일 검사 대화",
  ).json<Turn>();
}

export const fileSpaceReadMcpScenario: Scenario = {
  name: "내 파일 읽기 도구",

  async run(context) {
    step("관리자가 아빠가 혼자 쓰는 에이전트를 새 profile 로 등록한다");
    expectStatus(
      await call(context, "/admin/agents", {
        method: "POST",
        token: context.tokens.dad,
        body: {
          code: AGENT_CODE,
          name: "File Space Read MCP",
          hermesProfile: FILE_SPACE_READ_PROFILE,
          apiBaseUrl: `${context.hermesBaseUrl}/p/${FILE_SPACE_READ_PROFILE}`,
          costMode: "SUBSCRIPTION",
          credentialScope: "SHARED_HOUSEHOLD",
          visibility: "PRIVATE",
          ownerEmail: "dad@example.com",
        },
      }),
      200,
      "내 파일 읽기 에이전트 등록",
    );

    // 에이전트를 등록한 뒤로는 어디서 실패해도 정리한다. 정리가 실패해도 원래 실패를 가리지 않는다.
    let issued: { id: number; token: string } | undefined;
    let failed = false;
    try {
      step("그 profile 에 묶은 토큰을 발급해 가짜 Hermes 에 준다");
      issued = expectStatus(
        await call(context, "/admin/agent-tokens", {
          method: "POST",
          token: context.tokens.dad,
          body: {
            profileName: FILE_SPACE_READ_PROFILE,
            label: "file-space-read-mcp-e2e",
          },
        }),
        200,
        "내 파일 읽기 MCP 토큰 발급",
      ).json<{ id: number; token: string }>();
      context.hermes.setMemoryReadMcp(
        context.api.replace(/\/api\/v1$/, "") + "/mcp",
        issued.token,
      );

      step("첫 대화에서 가계부 HTML 을 만들어 내 파일에 넣는다");
      const put = await send(context, FILE_SPACE_PUT_PROBE);
      expect(
        put.assistantText.includes('"saved":true'),
        `내 파일에 넣지 못했다: ${put.assistantText}`,
      );

      step(
        "새 대화에서 찾기로 받은 링크로 읽으면 답에 가계부의 보이는 글이 바깥 글로 감싸여 온다",
      );
      const read = await send(
        context,
        `${FILE_SPACE_READ_PROBE} ${FILE_SPACE_TITLE}`,
      );
      expect(
        read.conversationId !== put.conversationId,
        "읽기 검사가 넣은 대화와 같은 대화에서 돌았다",
      );
      expect(
        read.assistantText.includes(FILE_SPACE_FACT),
        `읽은 답에 가계부의 글이 없다: ${read.assistantText}`,
      );
      expect(
        read.assistantText.includes("<external-data>"),
        `읽은 글이 바깥 글로 감싸이지 않았다: ${read.assistantText}`,
      );
      expect(
        !read.assistantText.includes("<h1>"),
        `HTML 태그가 그대로 왔다: ${read.assistantText}`,
      );
      expect(
        read.assistantText.includes('"format":"html"'),
        `읽은 결과의 형식이 html 이 아니다: ${read.assistantText}`,
      );
    } catch (error) {
      failed = true;
      throw error;
    } finally {
      const cleanupErrors: unknown[] = [];
      const cleanup = async (action: () => Promise<unknown>) => {
        try {
          await action();
        } catch (error) {
          cleanupErrors.push(error);
        }
      };
      const tokenId = issued?.id;
      if (tokenId !== undefined) {
        await cleanup(async () =>
          expectStatus(
            await call(context, `/admin/agent-tokens/${tokenId}`, {
              method: "DELETE",
              token: context.tokens.dad,
            }),
            200,
            "내 파일 읽기 MCP 토큰 폐기",
          ),
        );
      }
      await cleanup(async () =>
        expectStatus(
          await call(context, `/admin/agents/${AGENT_CODE}`, {
            method: "PATCH",
            token: context.tokens.dad,
            body: { enabled: false, visibility: "GROUP", ownerEmail: null },
          }),
          200,
          "내 파일 읽기 에이전트 끄기",
        ),
      );
      // finally 에서 던지면 원래 실패가 사라지므로, 원래 실패가 없을 때만 정리 실패를 알린다.
      if (!failed && cleanupErrors.length > 0) {
        fail(
          cleanupErrors
            .map((error) =>
              error instanceof Error ? error.message : String(error),
            )
            .join("; "),
        );
      }
    }
  },
};
