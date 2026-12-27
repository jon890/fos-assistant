import assert from "node:assert/strict";
import { join } from "node:path";
import test, { type TestContext } from "node:test";
import type { ReactNode } from "react";
import type { ConversationSessionProps } from "../../src/components/chat/conversation-session-types.ts";
import type { Turn } from "../../src/components/chat/message-types.ts";
import type { PendingQueue } from "../../src/lib/pending-messages.ts";
import {
  elementsOf,
  loadLiveScreen,
  mountScreen,
  settle,
} from "../node/live-screen.ts";

/**
 * 보내기 응답을 잃거나 거절당했을 때 대화 화면이 무엇을 요청하고 무엇을 남기는지 본다(docs/features/chat/mid-turn-message/design.md
 * 의 「화면(화면 PR)」 의 보내기 경로 포함). 화면이 hook 을 잇는 자리까지 실제 코드이고 네트워크만 바꾼다.
 * 실제 서버에서 도는 실행을 이어 보는 것은 chat-send-network-safety.spec.ts 가 본다.
 */

const CHAT = join(import.meta.dirname, "../../src/components/chat");
const ID = "room";
const STREAM = "POST /api/chat/stream";
const BUSY_RUN = { running: true, executionId: 71, startedAt: null };
const IDLE = { running: false, executionId: null, startedAt: null };
const QUESTION = { id: 501, role: "USER", content: "질문", senderName: null };
const ANSWER = {
  id: 502,
  role: "ASSISTANT",
  content: "저장된 답",
  senderName: null,
  executionId: 71,
};

function View(): ReactNode {
  return null;
}

/** 화면이 그리는 부품에 넘기는 값 가운데 이 테스트가 읽고 부르는 것이다. */
type Shown = {
  turns: Turn[];
  draft: string;
  sending: boolean;
  executionId: number | null;
  observing: { conversationId: string; sentHere: boolean } | null;
  error: string | null;
  turnError: string | null;
  pending: { queue: PendingQueue; reload(): Promise<void> };
  setDraft(text: string): void;
  submit(attachmentIds: number[]): Promise<boolean>;
};

const { ConversationSession } = loadLiveScreen<{
  ConversationSession: (props: ConversationSessionProps) => ReactNode;
}>(join(CHAT, "conversation-session.tsx"), {
  "./conversation-session-view": { ConversationSessionView: View },
  "@/components/shell/app-shell": {
    useShellDisplayName: () => "검사 사용자",
    useShellTitle: () => {},
  },
});

type Answer = (path: string, body: unknown) => Response | Promise<Response>;

/** 대화를 열고, 보낸 요청과 지금 화면에 넘긴 값을 읽는 함수를 돌려준다. */
function openChat(t: TestContext, answers: Record<string, Answer>) {
  const posts: string[] = [];
  t.mock.method(
    globalThis,
    "fetch",
    async (path: string, init?: RequestInit) => {
      const asked = `${init?.method ?? "GET"} ${path}`;
      if (init?.method === "POST") posts.push(asked);
      const answer = answers[asked];
      if (answer === undefined) throw new Error(`정하지 않은 요청: ${asked}`);
      return answer(path, init?.body ? JSON.parse(String(init.body)) : null);
    },
  );
  const drawn = mountScreen(ConversationSession, {
    initialConversationId: ID,
    conversationId: ID,
    onConversationIdChange: () => {},
    agents: [],
    agentsLoading: false,
    agentsError: false,
    onRetryAgents: () => {},
    agentCode: "browser",
    currentConversation: undefined,
    refresh: async () => {},
    replace: () => {},
  });
  const shown = () =>
    elementsOf(drawn(), ({ type }) => type === View)[0]!
      .props as unknown as Shown;
  const send = async (text: string) => {
    shown().setDraft(text);
    await settle();
    const accepted = await shown().submit([]);
    await settle();
    return accepted;
  };
  return { posts, shown, send };
}

const RUNNING = `GET /api/chat/conversations/${ID}/running`;
const HISTORY = `GET /api/chat/conversations/${ID}/messages/page`;
const PENDING = `/api/chat/conversations/${ID}/pending`;

const history = (...messages: unknown[]) =>
  Response.json({ messages, hasOlder: false, hasNewer: false });

const lost = () => {
  throw new TypeError("시험의 연결 유실");
};

/** 머리글은 왔지만 `events` 를 흘린 뒤 끊기는 본문이다. */
const cut = (...events: object[]) => {
  const chunks = events.map((event) => `data: ${JSON.stringify(event)}\n\n`);
  return new Response(
    new ReadableStream<Uint8Array>({
      pull(controller) {
        const next = chunks.shift();
        if (next === undefined) controller.error(new TypeError("본문 유실"));
        else controller.enqueue(new TextEncoder().encode(next));
      },
    }),
  );
};
const STARTED = { type: "started", conversationId: ID, executionId: 71 };

const rejected = (status: number) =>
  status === 502
    ? Response.json(
        { code: "INTERNAL_ERROR", message: "서버 오류예요." },
        { status },
      )
    : Response.json({}, { status });
const STATUSES = [404, 405, 415, 501, 502];

test("서버가 받기 전에 잃은 보내기는 다시 보내지 않고 글을 입력창에 되돌린다", async (t) => {
  const failures: [string, () => Response, RegExp][] = [
    ["연결 실패", lost, /응답 연결이 끊겼어요/],
    ...STATUSES.map((status): [string, () => Response, RegExp] => [
      `HTTP ${status}`,
      () => rejected(status),
      status === 502 ? /서버 오류예요\./ : /응답 연결이 끊겼어요/,
    ]),
  ];
  for (const [name, stream, message] of failures) {
    const chat = openChat(t, {
      [STREAM]: stream,
      [RUNNING]: () => Response.json(IDLE),
      [HISTORY]: () => history(),
    });
    assert.equal(await chat.send("질문"), false, name);
    const { turns, draft, sending, error, observing } = chat.shown();
    assert.deepEqual(chat.posts, [STREAM], name);
    assert.deepEqual(turns, [], name);
    assert.equal(draft, "질문", name);
    assert.equal(sending, false, name);
    assert.equal(observing, null, name);
    assert.match(error ?? "", message, name);
    t.mock.restoreAll();
  }
});

test("서버가 받은 뒤 잃은 보내기는 다시 보내지 않고 도는 실행을 이어 본다", async (t) => {
  const losses: [string, () => Response][] = [
    ["응답 유실", lost],
    ["본문만 유실", () => cut()],
    ["started 뒤 유실", () => cut(STARTED)],
    ...STATUSES.map((status): [string, () => Response] => [
      `HTTP ${status}`,
      () => rejected(status),
    ]),
  ];
  for (const [name, stream] of losses) {
    const chat = openChat(t, {
      [STREAM]: stream,
      [RUNNING]: () => Response.json(BUSY_RUN),
      [HISTORY]: () => history(QUESTION),
    });
    assert.equal(await chat.send("질문"), true, name);
    const shown = chat.shown();
    assert.deepEqual(chat.posts, [STREAM], name);
    assert.deepEqual(
      shown.turns.map(({ id }) => id),
      [QUESTION.id],
      name,
    );
    assert.equal(shown.draft, "", name);
    // 입력창의 중지가 이 실행 번호로 멈추고, 끝은 보는 중 상태의 폴링이 알린다.
    assert.equal(shown.sending, true, name);
    assert.equal(shown.executionId, BUSY_RUN.executionId, name);
    assert.equal(shown.observing?.sentHere, true, name);
    assert.equal(shown.error ?? shown.turnError, null, name);
    t.mock.restoreAll();
  }
});

test("잃은 사이 답까지 저장됐으면 다시 보내지 않고 그 답을 보인다", async (t) => {
  const chat = openChat(t, {
    [STREAM]: lost,
    [RUNNING]: () => Response.json(IDLE),
    [HISTORY]: () => history(QUESTION, ANSWER),
  });
  assert.equal(await chat.send("질문"), true);
  const shown = chat.shown();
  assert.deepEqual(chat.posts, [STREAM]);
  assert.deepEqual(
    shown.turns.map(({ id }) => id),
    [QUESTION.id, ANSWER.id],
  );
  assert.equal(shown.sending, false);
  assert.equal(shown.error ?? shown.turnError, null);
});

test("멈춰 둔 대기 줄이 있으면 입력창의 새 글을 대기 줄에 더하고 줄을 푼다", async (t) => {
  const waiting = { id: 11, text: "창가로", createdAt: "2026-12-26T00:00:00Z" };
  const added = { ...waiting, id: 12, text: "이어 붙인 글" };
  const sent: unknown[] = [];
  const chat = openChat(t, {
    [`GET ${PENDING}`]: () => Response.json({ held: true, items: [waiting] }),
    [`POST ${PENDING}`]: (_, body) => {
      sent.push(body);
      return Response.json(
        { held: true, items: [waiting, added], added },
        { status: 201 },
      );
    },
    [`POST ${PENDING}/send`]: () => Response.json({ held: false, items: [] }),
  });
  await chat.shown().pending.reload();
  await settle();
  assert.equal(chat.shown().pending.queue.held, true);

  assert.equal(await chat.send(added.text), true);
  // 새 글만 먼저 차례를 열면 멈춰 둔 글이 뒤로 밀린다. 보통 보내기를 쓰지 않는다.
  assert.deepEqual(chat.posts, [`POST ${PENDING}`, `POST ${PENDING}/send`]);
  assert.deepEqual(sent, [{ text: added.text, steer: true }]);
  assert.equal(chat.shown().draft, "");
  assert.equal(chat.shown().pending.queue.held, false);
});

test("대기 줄에 더하지 못하면 까닭을 알리고 글을 입력창에 남긴다", async (t) => {
  const waiting = { id: 11, text: "창가로", createdAt: "2026-12-26T00:00:00Z" };
  for (const [code, message] of [
    ["PENDING_QUEUE_FULL", /대기 중인 메시지가 가득 찼어요/],
    ["CONVERSATION_BUSY", /이 대화는 답이 끝난 뒤 보낼 수 있어요/],
  ] as const) {
    const chat = openChat(t, {
      [`GET ${PENDING}`]: () => Response.json({ held: true, items: [waiting] }),
      [`POST ${PENDING}`]: () =>
        Response.json({ code, message: "받지 못했다" }, { status: 409 }),
    });
    await chat.shown().pending.reload();
    await settle();
    assert.equal(await chat.send("받지 않는 글"), false, code);
    assert.match(chat.shown().error ?? "", message, code);
    assert.equal(chat.shown().draft, "받지 않는 글", code);
    assert.equal(chat.shown().pending.queue.items.length, 1, code);
    assert.deepEqual(chat.posts, [`POST ${PENDING}`], code);
    t.mock.restoreAll();
  }
});
