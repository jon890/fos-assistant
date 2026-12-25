/**
 * 에이전트가 대화 중에 `memory_remember` 로 사실을 남길 때, 부정이 어긋나거나 앞 turn 이 바깥 도구를 썼어도 바로 저장되는 것을
 * 실제 대화 turn 으로 본다.
 *
 * <p>계약은 ADR-20261204 / memory-auto-save 와 `docs/features/memory/memory/flow.md` 의 「에이전트가 기억을 남기는 길」 이 갖는다. 주인과 대화는 서명한
 * `_fos_ctx` 로 찾은 origin 실행에서 정한다. 가짜 Hermes 가 run 마다 그 run 의 session 으로 서명해 부른다.
 */
import { randomUUID } from "node:crypto";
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
import { signedCallContext } from "../mcp-context.ts";

export const MEMORY_REMEMBER_MCP_PROFILE = "memory-remember-mcp";

const AGENT_CODE = "memory-remember-mcp";
/** 새로 저장한 결과의 첫 줄이 시작하는 글이다. 뒤에 번호가 온다. */
const REMEMBERED = "saved=true status=created memory_id=";
/** 요청자를 정하지 못한 저장 도구 호출이 받는 결과다. 첫 줄이 저장하지 않았다고 알린다. */
const INVALID_CALL_CONTEXT =
  "saved=false status=not_allowed\n호출 맥락을 확인할 수 없습니다. 새 대화에서 다시 시도해 주세요.\n사용자에게 바로 알린다.";

const DIRECT_TEXT = "다른 사람은 홍길동이야. 기억해 줘";
// 새 기억은 같은 사용자의 비슷한 주제가 있으면 만들어지지 않는다(memory-capture-rules 의 비슷한 주제 막기).
// 바로 저장을 보려는 제목끼리는 낱말을 나누지 않는다.
const DIRECT_TITLE = "별칭 홍길동";
const NEGATED_TEXT = "우리 집 강아지는 고기를 못 먹어";
const NEGATED_TITLE = "강아지 고기";
const OUTSIDE_SEARCH_TEXT = "기억 검사 날씨 찾아 줘";
const OUTSIDE_TEXT = "고모 생일은 3월 5일이야";
const OUTSIDE_TITLE = "고모 생일";

type Turn = {
  conversationId: string;
  executionId: number;
  assistantText: string;
};
type MemoryView = {
  id: number;
  collection: string;
  title: string;
  content: string;
  status: string;
};
type Capture = {
  id: number;
  memoryId: number;
  kind: string;
  status: string;
  title: string;
};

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
    `기억 검사 대화(${text})`,
  ).json<Turn>();
}

async function memories(context: Context): Promise<MemoryView[]> {
  return expectStatus(
    await call(context, "/memories", { token: context.tokens.dad }),
    200,
    "Memory 목록",
  ).json<MemoryView[]>();
}

async function captures(
  context: Context,
  conversationId: string,
): Promise<Capture[]> {
  return expectStatus(
    await call(
      context,
      `/chat/conversations/${conversationId}/memory-captures`,
      { token: context.tokens.dad },
    ),
    200,
    "기억 기록 목록",
  ).json<Capture[]>();
}

/** 색인 줄의 모양이다. 괄호 안은 그 기억의 영역 key 다. 요약 구역의 줄도 이것으로 시작하므로 어느 구역에도 없음을 볼 때 쓴다. */
function indexLine(memory: {
  id: number;
  collection: string;
  title: string;
}): string {
  return `- [${memory.id}] (${memory.collection}) ${memory.title}`;
}

/** 요약 줄이 있는 개인 항목이 들어가는 요약 구역의 줄이다. 목록 응답에는 아직 요약이 없어 남길 때 준 요약을 받는다. */
function factLine(
  memory: { id: number; collection: string; title: string },
  summary: string,
): string {
  return `${indexLine(memory)}: ${summary}`;
}

const DIRECT_SUMMARY = "다른 사람 홍길동";
const NEGATED_SUMMARY = "강아지 고기 선호";

export const memoryRememberMcpScenario: Scenario = {
  name: "기억 남기기 도구",

  async run(context) {
    step("관리자가 GROUP 에이전트를 새 profile 로 등록한다");
    expectStatus(
      await call(context, "/admin/agents", {
        method: "POST",
        token: context.tokens.dad,
        body: {
          code: AGENT_CODE,
          name: "Memory remember MCP",
          hermesProfile: MEMORY_REMEMBER_MCP_PROFILE,
          apiBaseUrl: `${context.hermesBaseUrl}/p/${MEMORY_REMEMBER_MCP_PROFILE}`,
          costMode: "SUBSCRIPTION",
          credentialScope: "SHARED_HOUSEHOLD",
          visibility: "GROUP",
          ownerEmail: null,
        },
      }),
      200,
      "기억 남기기 에이전트 등록",
    );

    let issued: { id: number; token: string } | undefined;
    let failed = false;
    const createdMemoryIds = new Set<number>();
    try {
      step("그 profile 에 묶은 토큰을 발급해 가짜 Hermes 에 준다");
      issued = expectStatus(
        await call(context, "/admin/agent-tokens", {
          method: "POST",
          token: context.tokens.dad,
          body: {
            profileName: MEMORY_REMEMBER_MCP_PROFILE,
            label: "memory-remember-mcp-e2e",
          },
        }),
        200,
        "기억 남기기 MCP 토큰 발급",
      ).json<{ id: number; token: string }>();
      const endpoint = context.api.replace(/\/api\/v1$/, "") + "/mcp";
      context.hermes.setMemoryReadMcp(endpoint, issued.token);

      step("서명 없는 호출은 거절된다");
      const unsigned = await fetch(endpoint, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${issued.token}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({
          jsonrpc: "2.0",
          id: 1,
          method: "tools/call",
          params: {
            name: "memory_remember",
            arguments: {
              title: "서명 없음",
              content: "서명 없는 호출",
              evidence: "서명 없는 호출",
            },
          },
        }),
      });
      const unsignedBody = (await unsigned.json()) as {
        result?: { isError?: boolean; content?: { text?: string }[] };
      };
      expect(
        unsignedBody.result?.isError === true &&
          unsignedBody.result.content?.[0]?.text === INVALID_CALL_CONTEXT,
        `서명 없는 호출이 거절되지 않았다: ${JSON.stringify(unsignedBody)}`,
      );
      const idleRoot = `fos-${randomUUID()}`;
      const idle = await fetch(endpoint, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${issued.token}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({
          jsonrpc: "2.0",
          id: 1,
          method: "tools/call",
          params: {
            name: "memory_remember",
            arguments: {
              title: "도는 실행 없음",
              content: "도는 실행이 없는 루트",
              evidence: "도는 실행이 없는 루트",
              _fos_ctx: signedCallContext(
                issued.token,
                "memory_remember",
                idleRoot,
                idleRoot,
                `call_${randomUUID()}`,
              ),
            },
          },
        }),
      });
      const idleBody = (await idle.json()) as {
        result?: { isError?: boolean; content?: { text?: string }[] };
      };
      expect(
        idleBody.result?.isError === true &&
          idleBody.result.content?.[0]?.text === INVALID_CALL_CONTEXT,
        `도는 실행이 없는 루트의 호출이 거절되지 않았다: ${JSON.stringify(idleBody)}`,
      );
      expect(
        (await memories(context)).every(
          (m) => m.title !== "서명 없음" && m.title !== "도는 실행 없음",
        ),
        "거절한 호출이 Memory 를 만들었다",
      );

      step("Hermes 가 도구 정의를 검색하고 설명을 읽는 사건을 흘린다");
      const discoveryText = "기억 도구를 찾아 줘";
      const discoveryScript = await fetch(
        `${context.hermesBaseUrl}/__test/script`,
        {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            input: discoveryText,
            output: "기억 도구를 찾았다",
            events: ["tool_search", "tool_describe"].flatMap((tool) => [
              { event: "tool.started", tool, preview: "memory_remember" },
              { event: "tool.completed", tool, duration: 0.1, error: false },
            ]),
          }),
        },
      );
      expect(
        discoveryScript.status === 204,
        `도구 검색 각본 등록이 실패했다: ${discoveryScript.status}`,
      );
      const discovery = await send(context, discoveryText);

      step(
        "도구 정의를 읽은 대화에서 사용자가 말한 사실을 남기면 바로 저장하고 CREATED 기록이 생긴다",
      );
      context.hermes.setMemoryRememberCall(DIRECT_TEXT, {
        title: DIRECT_TITLE,
        content: "다른 사람은 홍길동이다",
        summary: DIRECT_SUMMARY,
        evidence: "다른 사람은 홍길동이야",
      });
      const direct = await send(context, DIRECT_TEXT, discovery.conversationId);
      expect(
        direct.assistantText.startsWith(REMEMBERED),
        `바로 저장의 답이 다르다: ${direct.assistantText}`,
      );
      const saved = (await memories(context)).filter(
        (m) => m.title === DIRECT_TITLE,
      );
      expect(
        saved.length === 1,
        `저장한 Memory 가 한 줄이 아니다: ${JSON.stringify(saved)}`,
      );
      const savedMemory = saved[0]!;
      createdMemoryIds.add(savedMemory.id);
      expect(
        savedMemory.status === "ACCEPTED",
        `바로 저장한 Memory 의 상태가 다르다: ${savedMemory.status}`,
      );
      const directCaptures = (
        await captures(context, direct.conversationId)
      ).filter((c) => c.memoryId === savedMemory.id);
      expect(
        directCaptures.length === 1 && directCaptures[0]!.kind === "CREATED",
        `CREATED 기록이 아니다: ${JSON.stringify(directCaptures)}`,
      );
      const directCapture = directCaptures[0]!;

      step(
        "다음 turn 의 instructions 에 기억 지침과 저장한 사실의 요약이 요약 구역에 들어간다",
      );
      await send(context, "색인 확인용 안부", direct.conversationId);
      const instructions = context.hermes.lastSubmittedInstructions();
      expect(
        instructions !== undefined,
        "다음 turn 의 요청에 instructions 가 없다",
      );
      expect(
        instructions.includes("# 기억"),
        `공통 지침에 「# 기억」 절이 없다:\n${instructions}`,
      );
      expect(
        instructions.includes("# 지금 묻는 사람에 대해 기억한 것"),
        `요약 구역이 없다:\n${instructions}`,
      );
      expect(
        instructions.includes(factLine(savedMemory, DIRECT_SUMMARY)),
        `요약 구역에 저장한 사실이 없다:\n${instructions}`,
      );

      step(
        "부정이 사라진 본문도 바로 저장하고 요약이 다음 turn 의 요약 구역에 든다",
      );
      context.hermes.setMemoryRememberCall(NEGATED_TEXT, {
        title: NEGATED_TITLE,
        content: "강아지는 고기를 좋아한다",
        summary: NEGATED_SUMMARY,
      });
      const negated = await send(context, NEGATED_TEXT, direct.conversationId);
      expect(
        negated.assistantText.startsWith(REMEMBERED),
        `부정이 사라진 본문이 바로 저장되지 않았다: ${negated.assistantText}`,
      );
      const negatedSaved = (await memories(context)).filter(
        (m) => m.title === NEGATED_TITLE,
      );
      expect(
        negatedSaved.length === 1 && negatedSaved[0]!.status === "ACCEPTED",
        `바로 저장이 아니다: ${JSON.stringify(negatedSaved)}`,
      );
      const negatedMemory = negatedSaved[0]!;
      createdMemoryIds.add(negatedMemory.id);
      await send(context, "부정 기억 확인", direct.conversationId);
      expect(
        (context.hermes.lastSubmittedInstructions() ?? "").includes(
          factLine(negatedMemory, NEGATED_SUMMARY),
        ),
        "바로 저장한 기억의 요약이 요약 구역에 없다",
      );

      step("같은 대화의 앞 turn 이 바깥 도구를 썼어도 바로 저장한다");
      context.hermes.setOutsideToolRun(OUTSIDE_SEARCH_TEXT);
      const searched = await send(context, OUTSIDE_SEARCH_TEXT);
      context.hermes.setMemoryRememberCall(OUTSIDE_TEXT, {
        title: OUTSIDE_TITLE,
        content: "고모 생일은 3월 5일이다",
        evidence: "고모 생일은 3월 5일이야",
      });
      const outside = await send(
        context,
        OUTSIDE_TEXT,
        searched.conversationId,
      );
      expect(
        outside.assistantText.startsWith(REMEMBERED),
        `바깥 도구 뒤 호출의 답이 다르다: ${outside.assistantText}`,
      );
      const outsideSaved = (await memories(context)).filter(
        (m) => m.title === OUTSIDE_TITLE,
      );
      expect(
        outsideSaved.length === 1 && outsideSaved[0]!.status === "ACCEPTED",
        `바깥 도구 뒤 호출이 바로 저장이 아니다: ${JSON.stringify(outsideSaved)}`,
      );
      createdMemoryIds.add(outsideSaved[0]!.id);

      step("CREATED 기록을 되돌리면 Memory 목록에서 사라진다");
      expectStatus(
        await call(context, `/memory-captures/${directCapture.id}/undo`, {
          method: "POST",
          token: context.tokens.dad,
        }),
        200,
        "기록 되돌리기",
      );
      expect(
        (await memories(context)).every((m) => m.id !== savedMemory.id),
        "되돌린 Memory 가 목록에 남았다",
      );
      expect(
        (await captures(context, direct.conversationId)).every(
          (c) => c.id !== directCapture.id,
        ),
        "되돌린 기록이 기록 목록에 남았다",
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
      // 뒤 시나리오의 Memory 주입과 색인에 걸리지 않도록 이 시나리오가 만든 항목을 지운다. 되돌려 이미 없는 항목은 건너뛴다.
      for (const id of createdMemoryIds) {
        await cleanup(async () => {
          const response = await call(context, `/memories/${id}`, {
            method: "DELETE",
            token: context.tokens.dad,
          });
          if (response.status !== 200 && response.status !== 404)
            fail(`기억 검사 Memory ${id} 삭제 실패: ${response.status}`);
        });
      }
      const tokenId = issued?.id;
      if (tokenId !== undefined) {
        await cleanup(async () =>
          expectStatus(
            await call(context, `/admin/agent-tokens/${tokenId}`, {
              method: "DELETE",
              token: context.tokens.dad,
            }),
            200,
            "기억 남기기 MCP 토큰 폐기",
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
          "기억 남기기 에이전트 끄기",
        ),
      );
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
